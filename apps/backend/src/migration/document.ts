// V3-09 plan §2.2: the migration upload document. A chunk is an opaque byte slice; the joined bytes
// are one UTF-8 JSON document with the eight synced sections. Validation never includes a value or
// a client-supplied property name in an error: field paths name sections by their known wire name
// (or, for device-local sections, by their documented backup name) and rows by index.
import type { ProblemFieldError } from '../common/problem.js';
import { ProblemException } from '../common/problem.js';
import { catalog } from '../generated/planner-catalog.js';
import { evaluate } from '../planner/domain.js';
import { Rejection, validId, type Change, type Entity, type State, type Value } from '../planner/model.js';
import { validateRow } from '../planner/validation.js';
import { checkWireValue, ENTITY_ORDER, WIRE_ENTITIES, wireColumns, type WireEntity } from '../sync/wire.js';

export const UPLOAD_FORMAT = 'app.dayflow.upload';
export const UPLOAD_VERSION = 1;

/** The device-local backup sections (BACKUP_FORMAT.md): never uploaded (AC-MG18). */
export const DEVICE_LOCAL_SECTIONS: readonly string[] = [
  'legacyChecklistTrips', 'legacyChecklistTripItems', 'editorDraft', 'reminderDelivery', 'collapsedCategories', 'appPreferences',
];

const ORIGINS = ['user', 'generated', 'seed'] as const;
export type Origin = (typeof ORIGINS)[number];

export interface UploadRow {
  entity: WireEntity;
  id: string;
  values: Record<string, Value>;
  origin: Origin;
  untouched: boolean;
}

export type UploadSections = Record<WireEntity, UploadRow[]>;

/** The hard references of D-149 that must resolve inside the document: [child, column, parent, nullable]. */
const HARD_REFERENCES: readonly (readonly [WireEntity, string, WireEntity, boolean])[] = [
  ['task', 'category_id', 'category', false],
  ['task_series', 'category_id', 'category', false],
  ['task', 'goal_id', 'goal', true],
  ['task', 'series_id', 'task_series', true],
  ['task_checklist_item', 'task_id', 'task', false],
  ['series_checklist_item', 'series_id', 'task_series', false],
  ['list_item', 'list_id', 'list', false],
];

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function refuse(errors: ProblemFieldError[]): never {
  throw new ProblemException('invalid', undefined, errors.slice(0, 100));
}

/**
 * Parses and checks the joined document: UTF-8 JSON, the envelope, the eight sections and no other,
 * every row's shape and wire values, duplicate IDs and the hard references inside the document.
 * Throws 400 `invalid` with every error found (at most 100).
 */
export function parseDocument(bytes: Buffer): UploadSections {
  let document: unknown;
  try {
    document = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
  } catch {
    refuse([{ field: 'document', code: 'malformed' }]);
  }
  if (!isObject(document)) refuse([{ field: 'document', code: 'invalid_type' }]);
  const errors: ProblemFieldError[] = [];
  for (const key of Object.keys(document)) {
    if (!['format', 'version', 'sections'].includes(key)) errors.push({ field: 'document', code: 'unknown_field' });
  }
  if (document['format'] !== UPLOAD_FORMAT) errors.push({ field: 'format', code: 'unsupported' });
  if (document['version'] !== UPLOAD_VERSION) errors.push({ field: 'version', code: 'unsupported' });
  const sections = document['sections'];
  if (!isObject(sections)) refuse([...errors, { field: 'sections', code: 'required' }]);
  for (const key of Object.keys(sections)) {
    if (Object.hasOwn(WIRE_ENTITIES, key)) continue;
    // AC-MG18: synced sections only. A known device-local name is named; anything else is not.
    if (DEVICE_LOCAL_SECTIONS.includes(key)) errors.push({ field: `sections.${key}`, code: 'device_local_section' });
    else errors.push({ field: 'sections', code: 'unknown_section' });
  }
  const result = Object.fromEntries(ENTITY_ORDER.map(wire => [wire, [] as UploadRow[]])) as UploadSections;
  for (const wire of ENTITY_ORDER) {
    const section = sections[wire];
    if (!Array.isArray(section)) {
      errors.push({ field: `sections.${wire}`, code: section === undefined ? 'required' : 'invalid_type' });
      continue;
    }
    const entity = WIRE_ENTITIES[wire];
    const seen = new Set<string>();
    section.forEach((raw: unknown, index) => {
      const path = `sections.${wire}[${index}]`;
      const row = parseRow(wire, entity, raw, path, errors);
      if (!row) return;
      if (seen.has(row.id)) {
        errors.push({ field: `${path}.id`, code: 'duplicate' });
        return;
      }
      seen.add(row.id);
      result[wire].push(row);
    });
  }
  if (errors.length) refuse(errors);
  checkReferences(result, errors);
  if (errors.length) refuse(errors);
  return result;
}

function parseRow(wire: WireEntity, entity: Entity, raw: unknown, path: string, errors: ProblemFieldError[]): UploadRow | undefined {
  if (!isObject(raw)) {
    errors.push({ field: path, code: 'invalid_type' });
    return undefined;
  }
  const before = errors.length;
  for (const key of Object.keys(raw)) {
    if (!['id', 'values', 'origin', 'untouched'].includes(key)) errors.push({ field: path, code: 'unknown_field' });
  }
  const { id, values, origin = 'user', untouched = false } = raw;
  if (!validId(id, entity === 'categories')) errors.push({ field: `${path}.id`, code: 'invalid_format' });
  if (!ORIGINS.includes(origin as Origin)) errors.push({ field: `${path}.origin`, code: 'invalid_value' });
  if (typeof untouched !== 'boolean') errors.push({ field: `${path}.untouched`, code: 'invalid_type' });
  if (!isObject(values)) {
    errors.push({ field: `${path}.values`, code: 'required' });
    return undefined;
  }
  const columns = wireColumns(entity);
  const defaults: Record<string, Value> = catalog.entities[entity].defaults;
  for (const column of Object.keys(values)) {
    if (!columns.includes(column)) {
      errors.push({ field: `${path}.values`, code: 'unknown_field' });
      continue;
    }
    const code = checkWireValue(entity, column, values[column]);
    if (code) errors.push({ field: `${path}.values.${column}`, code });
  }
  for (const column of columns) {
    if (!Object.hasOwn(values, column) && !Object.hasOwn(defaults, column)) errors.push({ field: `${path}.values.${column}`, code: 'required' });
  }
  if (errors.length > before) return undefined;
  return { entity: wire, id: id as string, values: values as Record<string, Value>, origin: origin as Origin, untouched: untouched as boolean };
}

function checkReferences(sections: UploadSections, errors: ProblemFieldError[]): void {
  const ids = new Map(ENTITY_ORDER.map(wire => [wire, new Set(sections[wire].map(row => row.id))]));
  for (const [child, column, parent, nullable] of HARD_REFERENCES) {
    sections[child].forEach((row, index) => {
      const value = row.values[column] ?? null;
      if (value === null && nullable) return;
      if (typeof value !== 'string' || !ids.get(parent)?.has(value)) {
        errors.push({ field: `sections.${child}[${index}].values.${column}`, code: 'unknown_reference' });
      }
    });
  }

}

/**
 * Decision 005 *(choice)*: a `linked_task_id` naming no task that is live after the commit is stored
 * as null, the way the app reads a link to a missing task (C3 legacy); the item's other values are
 * kept. The database's foreign key list_items(account_id, linked_task_id) -> tasks cannot store a
 * dangling link. `live` is the set of task IDs live after the commit. Returns the values to write.
 */
export function unlinkDangling(row: UploadRow, live: ReadonlySet<string>): UploadRow['values'] {
  const link = row.values['linked_task_id'] ?? null;
  return typeof link === 'string' && !live.has(link) ? { ...row.values, linked_task_id: null } : row.values;
}

/** The row as the planner stores it: catalog defaults, then the uploaded values. */
export function plannerRow(row: UploadRow): { id: string } & Record<string, Value> {
  return { id: row.id, ...catalog.entities[WIRE_ENTITIES[row.entity]].defaults, ...row.values };
}

export function emptyState(): State {
  return {
    categories: [], goals: [], lists: [], task_series: [], series_checklist_items: [], tasks: [], task_checklist_items: [],
    list_items: [], tombstones: [],
  };
}

/**
 * Plan §2.2 for `initial` and `replace`: the whole document as one create group over an empty
 * state, with no generation cutoff, validated with the backup rule set (`tolerant`, decision 004). Every per-row rule is checked first so errors carry the row's
 * path; then the group rules (overlap, T6/T7, C1/C2, references). Any adjustment, for example a
 * duplicate category name, refuses the document (C14: valid v2 data cannot produce one, because
 * Room's `name_key` and the server's `nameKey` normalize alike). Returns the evaluated state.
 */
export function evaluateWhole(sections: UploadSections): State {
  const errors: ProblemFieldError[] = [];
  if (!sections.category.length) errors.push({ field: 'sections.category', code: 'C6' });
  const changes: Change[] = [];
  // Initial and replace: the uploaded tasks are exactly the live tasks after the commit.
  const tasks = new Set(sections.task.map(row => row.id));
  for (const wire of ENTITY_ORDER) {
    const entity = WIRE_ENTITIES[wire];
    sections[wire].forEach((row, index) => {
      const values = plannerRow(wire === 'list_item' ? { ...row, values: unlinkDangling(row, tasks) } : row);
      try {
        validateRow(entity, values, undefined, true);
      } catch (error) {
        if (!(error instanceof Rejection)) throw error;
        errors.push({ field: `sections.${wire}[${index}]`, code: error.rule ?? error.message });
      }
      const { id, ...rest } = values;
      changes.push({ entity, id, action: 'create', values: rest });
    });
  }
  if (errors.length) refuse(errors);
  if (!changes.length) refuse([{ field: 'sections.category', code: 'C6' }]);
  const result = evaluate(emptyState(), { kind: 'edit', changes }, { generationCutoff: () => null, tolerant: true });
  if (!result.ok) refuse([{ field: 'sections', code: result.rule ?? result.code }]);
  if (result.adjustments.length) {
    refuse(result.adjustments.slice(0, 100).map(adjustment => ({ field: `sections.${ENTITY_WIRE_OF[adjustment.entity]}`, code: adjustment.code })));
  }
  return result.after;
}

const ENTITY_WIRE_OF = Object.fromEntries(Object.entries(WIRE_ENTITIES).map(([wire, entity]) => [entity, wire])) as Record<Entity, WireEntity>;
