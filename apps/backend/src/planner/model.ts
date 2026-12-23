import { catalog } from '../generated/planner-catalog.js';

export type Entity = keyof typeof catalog.entities;
export type Rule = (typeof catalog.rules)[number];
export type Value = string | number | boolean | null;
export type Row = { id: string } & Record<string, Value>;
export type Tombstone = { entity: Entity; id: string; reason: 'deleted' | 'replaced'; replaced_by: string | null };
export type State = Record<Entity, Row[]> & { tombstones: Tombstone[] };

export interface Change {
  entity: Entity;
  id: string;
  action: 'create' | 'update' | 'delete';
  values?: Record<string, Value>;
  replaced_by?: string;
  generatedUntouched?: boolean;
}

export type Group =
  | { kind: 'convert'; sourceTaskId: string; changes: Change[] }
  | { kind: 'edit' | 'content' | 'schedule' | 'completion' | 'series' | 'delete'; changes: Change[] };

/**
 * Sync's batch-level view of the state (V3-07). `generationCutoff(seriesId)` returns the
 * `generated_through` that an untouched generated create is compared against: a date for a
 * series that existed before the batch, `null` for one created inside the batch (no cutoff),
 * `undefined` to use the series in the evaluated state (the V3-06 behavior).
 */
export interface EvaluateOptions {
  generationCutoff?: (seriesId: string) => string | null | undefined;
  /**
   * V3-09 migration only (SYNC_PROTOCOL §10, BACKUP_FORMAT "Strictness"): created rows are checked
   * with the backup rule set, so tolerated legacy values (T1, T2, T3, T5, C1, non-Monday weeks, an
   * occurrence date without a series, text lengths, unknown colors) are stored unchanged. Push never sets it.
   */
  tolerant?: boolean;
}

export type AdjustmentCode = 'category_replaced' | 'goal_deleted' | 'name_taken' | 'link_taken';

/** The column each adjustment rewrites (D-180, owner decision 9). */
export const ADJUSTMENT_FIELDS = {
  category_replaced: 'category_id',
  goal_deleted: 'goal_id',
  link_taken: 'linked_task_id',
  name_taken: 'name',
} as const satisfies Record<AdjustmentCode, string>;

/**
 * A server rewrite of one row (D-180). `field` names the rewritten column and `value` is its final
 * value in the evaluated state: the final category, null for a cleared goal, the kept link (or
 * null) and the final name. A device compares `value` with what it asked for, for example a
 * category delete's `replaced_by`, to tell an expected rewrite from an unexpected one.
 */
export type Adjustment = {
  [C in AdjustmentCode]: { entity: Entity; id: string; code: C; field: (typeof ADJUSTMENT_FIELDS)[C]; value: Value };
}[AdjustmentCode];

/** The adjustment `code` of `row`, with the row's current value of the rewritten column. */
export function adjustment(code: AdjustmentCode, entity: Entity, row: Row): Adjustment {
  const field = ADJUSTMENT_FIELDS[code];
  return { entity, id: row.id, code, field, value: row[field] ?? null } as Adjustment;
}
export type Result =
  | { ok: true; after: State; adjustments: Adjustment[] }
  | { ok: false; code: string; rule?: Rule; intent: Group; current: State };

export class Rejection extends Error {
  constructor(code: string, rule?: Rule) {
    super(code);
    this.rule = rule;
  }
  readonly rule?: Rule;
}

export function requireValid(condition: unknown, rule?: Rule): asserts condition {
  if (!condition) throw new Rejection(rule ? 'invariant_conflict' : 'invalid', rule);
}

export function validId(id: unknown, category = false): id is string {
  return typeof id === 'string' && (
    /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/.test(id) ||
    (category && catalog.vocabulary.seed.some((seed) => seed === id))
  );
}

export function changed(old: Row | undefined, row: Row, ...columns: string[]): boolean {
  return !old || columns.some((key) => old[key] !== row[key]);
}

// Protocol §10. An unchanged member of a supplied unit is still required, but
// never counts as a changed input to a rule just because the unit was supplied.
export function checkShape(change: Change): void {
  const { action, entity, id, values, replaced_by: replacement, generatedUntouched } = change;
  requireValid(Object.hasOwn(catalog.entities, entity) && validId(id, entity === 'categories'));
  requireValid(Object.keys(change).every((key) =>
    ['action', 'entity', 'id', 'values', 'replaced_by', 'generatedUntouched'].includes(key)));
  requireValid(generatedUntouched === undefined ||
    (typeof generatedUntouched === 'boolean' && action === 'create' &&
      (entity === 'tasks' || entity === 'task_checklist_items')));
  if (action === 'delete') {
    requireValid(values === undefined);
    if (entity === 'categories') requireValid(validId(replacement, true) && replacement !== id, 'C6');
    else requireValid(replacement === undefined);
    return;
  }
  requireValid(replacement === undefined && (action === 'update' || action === 'create'));
  requireValid(values && typeof values === 'object' && !Array.isArray(values));
  const spec = catalog.entities[entity];
  const units: readonly (readonly string[])[] = Object.values(spec.units);
  const fields: string[] = [...spec.independent, ...units.flat()];
  if (action === 'create') {
    fields.push(...spec.createOnly);
    requireValid(fields.every((key) => Object.hasOwn(values, key) || Object.hasOwn(spec.defaults, key)));
  } else {
    requireValid(Object.keys(values).length > 0);
    for (const unit of units) {
      if (unit.some((key) => Object.hasOwn(values, key))) requireValid(unit.every((key) => Object.hasOwn(values, key)));
    }
  }
  for (const [key, value] of Object.entries(values)) {
    requireValid(fields.includes(key));
    requireValid(value === null || typeof value === 'boolean' || Number.isSafeInteger(value) ||
      (typeof value === 'string' && value.isWellFormed() && !value.includes('\0')));
  }
}
