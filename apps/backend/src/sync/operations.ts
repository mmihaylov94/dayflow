import { isDeepStrictEqual } from 'node:util';

import type { ProblemFieldError } from '../common/problem.js';
import { withSavepoint, type DbFailure } from '../database/savepoint.js';
import { catalog } from '../generated/planner-catalog.js';
import type { Prisma } from '../generated/prisma/client.js';
import { validId, type Adjustment, type Change, type Entity, type EvaluateOptions, type Group, type Value } from '../planner/model.js';
import type { AfterImages, Applied, Planner, StoredRow, StoredTombstone, Written, WriteContext } from '../planner/planner.module.js';
import { DEFAULT_MAX_BATCH_WORK, FIXED_OP_COST, GROUP_LIMITS, oversizedGroup, WorkBudget, type GroupLimits } from './protocol.js';
import { capturedColumns, createAsUpdate, mergeDependent, mergeUnit, sameCaptured, unitColumns, type UnitOutcome, type UnitValue } from './merge.js';
import { checkWireValue, ENTITY_WIRE, toEntity, toWireRow, toWireTombstone, wireColumns, type SyncRow, type WireEntity } from './wire.js';

// Plan §2.4 to §2.8: evaluation of each operation and group of one push batch,
// in order, under the account lock. Updates merge by value per merge unit
// against the current rows; deletes, the generation cutoff and chain_changed
// use the batch-start snapshot. Only the `to` values of applied units reach
// the planner. Nothing here reads a device clock or logs planner content.

type Tx = Prisma.TransactionClient;

export interface WireOperation {
  opId: string;
  entity: string;
  kind: string;
  id: string;
  baseRevision?: number | null;
  fields?: Record<string, unknown>;
  values?: Record<string, unknown>;
  base?: Record<string, unknown>;
  origin?: string;
  untouched?: boolean;
}

export interface WireGroup {
  groupId: string;
  intent: { kind: string; type?: string; chainRevision?: number | null; sourceTaskId?: string };
  changes: WireOperation[];
}

export type WireChange = WireOperation | WireGroup;

export interface Conflict { field: string; server: unknown }
/** D-180: `field` and `value` name the rewritten column and its final value. */
export interface WireAdjustment { entity: WireEntity; id: string; code: string; field: string; value: Value }

export interface SyncOpResult {
  opId: string;
  status: 'applied' | 'noop' | 'conflict' | 'rejected' | 'adjusted';
  code?: string;
  revision?: number;
  previousRevision?: number | null;
  field?: string;
  server?: unknown;
  conflicts?: Conflict[];
  units?: Record<string, UnitOutcome>;
  row?: SyncRow;
  current?: SyncRow[];
  tombstone?: { reason: 'deleted' | 'replaced'; revision: number; replacedBy?: string };
  existingId?: string;
  rule?: string;
  adjustments?: WireAdjustment[];
  errors?: ProblemFieldError[];
}

export interface SyncGroupRow { entity: WireEntity; id: string; revision: number; previousRevision: number | null; deleted?: true }

export interface SyncGroupResult {
  groupId: string;
  status: 'applied' | 'adjusted' | 'rejected';
  code?: string;
  revision?: number;
  rows?: SyncGroupRow[];
  current?: SyncRow[];
  chain?: SyncRow[];
  rule?: string;
  adjustments?: WireAdjustment[];
  errors?: ProblemFieldError[];
}

export type SyncResult = SyncOpResult | SyncGroupResult;

const GROUP_KINDS = ['edit', 'content', 'convert', 'schedule', 'completion', 'series', 'delete'] as const;
type GroupKind = (typeof GROUP_KINDS)[number];
const ORIGINS = ['user', 'generated', 'seed'] as const;
type Origin = (typeof ORIGINS)[number];

interface UnitChange { unit: string; columns: readonly string[]; single: boolean; from: UnitValue; to: UnitValue }

type Parsed =
  | { kind: 'create'; entity: Entity; id: string; values: Record<string, Value>; base?: Record<string, Value>; origin: Origin; untouched: boolean }
  | { kind: 'update'; entity: Entity; id: string; units: UnitChange[]; dependent?: { from: Value; to: Value } }
  | { kind: 'delete'; entity: Entity; id: string; baseRevision: bigint | null; base?: Record<string, Value>; replacedBy?: string };

type Item =
  | { type: 'op'; opId: string; parsed?: Parsed; errors?: ProblemFieldError[] }
  | {
    type: 'group'; groupId: string; kind?: GroupKind; sourceTaskId?: string; chainRevision: bigint | null;
    members: Parsed[]; errors?: ProblemFieldError[];
  };

type Prep =
  | { type: 'reject'; code: 'not_found' | 'deleted' | 'changed'; tombstone?: StoredTombstone; row?: StoredRow }
  | { type: 'skip'; row?: StoredRow }
  | {
    type: 'change'; change?: Change; merged: boolean; units?: Record<string, UnitOutcome>; conflicts: Conflict[];
    row?: StoredRow;
  };

interface Entry { row?: StoredRow; tombstone?: StoredTombstone }

const keyOf = (entity: Entity, id: string) => entity + '/' + id;

/** The parent of each child entity and the column naming it (C2). */
const PARENTS: Partial<Record<Entity, readonly [Entity, string]>> = {
  task_checklist_items: ['tasks', 'task_id'],
  series_checklist_items: ['task_series', 'series_id'],
  list_items: ['lists', 'list_id'],
};

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isValue(value: unknown): value is Value {
  return value === null || typeof value === 'string' || typeof value === 'boolean' || typeof value === 'number';
}

function isGroup(change: WireChange): change is WireGroup {
  return Object.hasOwn(change, 'groupId');
}

// ---------------------------------------------------------------------------
// Parsing (per-op `invalid`, never a whole-batch 400 for operation content).
// Diagnostics name catalog columns only, never a client-supplied key or value.

class Errors {
  readonly list: ProblemFieldError[] = [];
  constructor(private readonly path: string) {}
  add(field: string, code: string): void {
    this.list.push({ field: field ? `${this.path}.${field}` : this.path, code });
  }
}

function parseValues(entity: Entity, input: unknown, field: string, errors: Errors, required: readonly string[]):
  Record<string, Value> | undefined {
  if (!isObject(input)) {
    errors.add(field, 'required');
    return undefined;
  }
  const values: Record<string, Value> = {};
  const columns = wireColumns(entity);
  for (const [column, value] of Object.entries(input)) {
    if (!columns.includes(column)) {
      errors.add(field, 'unknown_field');
      continue;
    }
    if (!isValue(value)) {
      errors.add(`${field}.${column}`, 'invalid_type');
      continue;
    }
    const problem = checkWireValue(entity, column, value);
    if (problem) errors.add(`${field}.${column}`, problem);
    else values[column] = value;
  }
  const defaults: Readonly<Record<string, unknown>> = catalogDefaults(entity);
  for (const column of required) {
    if (!Object.hasOwn(input, column) && !Object.hasOwn(defaults, column)) errors.add(`${field}.${column}`, 'required');
  }
  return values;
}

function catalogDefaults(entity: Entity): Readonly<Record<string, Value>> {
  return catalog.entities[entity].defaults;
}

function parseSide(entity: Entity, unit: UnitChange, input: unknown, field: string, errors: Errors): UnitValue | undefined {
  if (unit.single) {
    const column = unit.columns[0] ?? unit.unit;
    if (!isValue(input)) {
      errors.add(field, 'invalid_type');
      return undefined;
    }
    const problem = checkWireValue(entity, column, input);
    if (problem) {
      errors.add(field, problem);
      return undefined;
    }
    return { [column]: input };
  }
  if (!isObject(input)) {
    errors.add(field, 'invalid_type');
    return undefined;
  }
  if (Object.keys(input).some(column => !unit.columns.includes(column))) {
    errors.add(field, 'unknown_field');
    return undefined;
  }
  const value: UnitValue = {};
  for (const column of unit.columns) {
    if (!Object.hasOwn(input, column)) {
      errors.add(`${field}.${column}`, 'incomplete_unit');
      return undefined;
    }
    const item = input[column];
    if (!isValue(item)) {
      errors.add(`${field}.${column}`, 'invalid_type');
      return undefined;
    }
    const problem = checkWireValue(entity, column, item);
    if (problem) {
      errors.add(`${field}.${column}`, problem);
      return undefined;
    }
    value[column] = item;
  }
  return value;
}

function parseUpdate(entity: Entity, op: WireOperation, errors: Errors):
  { units: UnitChange[]; dependent?: { from: Value; to: Value } } | undefined {
  if (op.values !== undefined) errors.add('values', 'unexpected');
  if (op.base !== undefined) errors.add('base', 'unexpected');
  if (!isObject(op.fields) || Object.keys(op.fields).length === 0) {
    errors.add('fields', 'required');
    return undefined;
  }
  const units: UnitChange[] = [];
  let dependent: { from: Value; to: Value } | undefined;
  for (const [name, change] of Object.entries(op.fields)) {
    const columns = unitColumns(entity, name);
    if (!columns) {
      errors.add('fields', 'unknown_field');
      continue;
    }
    const field = `fields.${name}`;
    if (!isObject(change) || Object.keys(change).some(key => key !== 'from' && key !== 'to' && key !== 'dependent')) {
      errors.add(field, 'invalid');
      continue;
    }
    if (!Object.hasOwn(change, 'from') || !Object.hasOwn(change, 'to')) {
      errors.add(field, 'required');
      continue;
    }
    const unit: UnitChange = { unit: name, columns, single: columns.length === 1 && columns[0] === name, from: {}, to: {} };
    const from = parseSide(entity, unit, change.from, `${field}.from`, errors);
    const to = parseSide(entity, unit, change.to, `${field}.to`, errors);
    if (Object.hasOwn(change, 'dependent')) {
      // Only the derived reminder shift of a task's schedule unit, and never beside a reminder unit.
      const shift = isObject(change.dependent) ? change.dependent.reminder_at : undefined;
      const valid = entity === 'tasks' && name === 'schedule' && isObject(change.dependent) &&
        Object.keys(change.dependent).length === 1 && isObject(shift) &&
        Object.keys(shift).length === 2 && Object.hasOwn(shift, 'from') && Object.hasOwn(shift, 'to') &&
        !Object.hasOwn(op.fields, 'reminder_at');
      if (!valid || !isObject(shift)) {
        errors.add(`${field}.dependent`, 'invalid');
      } else {
        const fromValue = shift.from;
        const toValue = shift.to;
        if (!isValue(fromValue) || checkWireValue(entity, 'reminder_at', fromValue)) errors.add(`${field}.dependent.reminder_at.from`, 'invalid_format');
        else if (!isValue(toValue) || checkWireValue(entity, 'reminder_at', toValue)) errors.add(`${field}.dependent.reminder_at.to`, 'invalid_format');
        else dependent = { from: fromValue, to: toValue };
      }
    }
    if (from && to) units.push({ ...unit, from, to });
  }
  return dependent ? { units, dependent } : { units };
}

function parseOperation(op: WireOperation, path: string): { parsed?: Parsed; errors?: ProblemFieldError[] } {
  const errors = new Errors(path);
  const entity = toEntity(op.entity);
  if (!entity) errors.add('entity', 'unknown');
  if (op.kind !== 'create' && op.kind !== 'update' && op.kind !== 'delete') errors.add('kind', 'unsupported');
  if (!entity || errors.list.length) return { errors: errors.list };
  if (!validId(op.id, entity === 'categories')) errors.add('id', 'invalid');
  if (op.origin !== undefined && !ORIGINS.includes(op.origin as Origin)) errors.add('origin', 'unknown');
  if (op.untouched !== undefined && typeof op.untouched !== 'boolean') errors.add('untouched', 'invalid_type');
  const { id } = op;
  let parsed: Parsed | undefined;
  if (op.kind === 'create') {
    if (op.fields !== undefined) errors.add('fields', 'unexpected');
    const values = parseValues(entity, op.values, 'values', errors, wireColumns(entity));
    const base = op.base === undefined ? undefined : parseValues(entity, op.base, 'base', errors, capturedColumns(entity));
    const origin = (op.origin ?? 'user') as Origin;
    if (values) parsed = { kind: 'create', entity, id, values, ...(base && { base }), origin, untouched: op.untouched === true };
  } else if (op.kind === 'update') {
    const update = parseUpdate(entity, op, errors);
    if (update) parsed = { kind: 'update', entity, id, ...update };
  } else {
    if (op.fields !== undefined) errors.add('fields', 'unexpected');
    let replacedBy: string | undefined;
    // A category delete names its replacement (C6): `values: {replaced_by}`.
    if (op.values !== undefined) {
      const replacement = isObject(op.values) ? op.values.replaced_by : undefined;
      if (entity !== 'categories' || !isObject(op.values) || Object.keys(op.values).length !== 1 ||
        typeof replacement !== 'string' || !validId(replacement, true)) {
        errors.add('values', 'unexpected');
      } else {
        replacedBy = replacement;
      }
    }
    const revision = op.baseRevision;
    if (revision === undefined) {
      errors.add('baseRevision', 'required');
    } else if (revision === null) {
      if (op.base === undefined) errors.add('base', 'required');
      const base = op.base === undefined ? undefined : parseValues(entity, op.base, 'base', errors, capturedColumns(entity));
      if (base) parsed = { kind: 'delete', entity, id, baseRevision: null, base, ...(replacedBy && { replacedBy }) };
    } else if (Number.isSafeInteger(revision) && revision >= 0) {
      parsed = { kind: 'delete', entity, id, baseRevision: BigInt(revision), ...(replacedBy && { replacedBy }) };
    } else {
      errors.add('baseRevision', 'invalid');
    }
  }
  return errors.list.length ? { errors: errors.list } : { parsed };
}

function parseChange(change: WireChange, index: number, limits: GroupLimits): Item {
  const path = `changes[${index}]`;
  if (!isGroup(change)) {
    const { parsed, errors } = parseOperation(change, path);
    return { type: 'op', opId: change.opId, ...(parsed && { parsed }), ...(errors && { errors }) };
  }
  const { intent } = change;
  const kind = GROUP_KINDS.find(k => k === intent.kind);
  // D-173: a group over the member or intent limit is rejected alone and never parsed or evaluated.
  const oversized = oversizedGroup(change, limits);
  if (oversized) {
    return {
      type: 'group', groupId: change.groupId, ...(kind && { kind }), chainRevision: null, members: [],
      errors: oversized.map(error => ({ field: `${path}.${error.field}`, code: error.code })),
    };
  }
  const errors: ProblemFieldError[] = [];
  if (!kind) errors.push({ field: `${path}.intent.kind`, code: 'unsupported' });
  if (kind === 'convert' && (typeof intent.sourceTaskId !== 'string' || !validId(intent.sourceTaskId))) {
    errors.push({ field: `${path}.intent.sourceTaskId`, code: 'required' });
  }
  const revision = intent.chainRevision;
  if (revision !== undefined && revision !== null && !(Number.isSafeInteger(revision) && revision >= 0)) {
    errors.push({ field: `${path}.intent.chainRevision`, code: 'invalid' });
  }
  const members: Parsed[] = [];
  change.changes.forEach((op, member) => {
    const result = parseOperation(op, `${path}.changes[${member}]`);
    if (result.errors) errors.push(...result.errors);
    if (result.parsed) members.push(result.parsed);
  });
  return {
    type: 'group', groupId: change.groupId, ...(kind && { kind }),
    ...(kind === 'convert' && typeof intent.sourceTaskId === 'string' && { sourceTaskId: intent.sourceTaskId }),
    chainRevision: typeof revision === 'number' && Number.isSafeInteger(revision) ? BigInt(revision) : null,
    members, ...(errors.length && { errors }),
  };
}

function wireTombstone(tombstone: StoredTombstone): NonNullable<SyncOpResult['tombstone']> {
  const result: NonNullable<SyncOpResult['tombstone']> = { reason: tombstone.reason, revision: Number(tombstone.revision) };
  if (tombstone.replaced_by !== null) result.replacedBy = tombstone.replaced_by;
  return result;
}

function wireAdjustments(adjustments: readonly Adjustment[]): WireAdjustment[] {
  // The rewritten columns hold IDs, names or null, whose wire form is the stored value.
  return adjustments.map(({ entity, id, code, field, value }) => ({ entity: ENTITY_WIRE[entity], id, code, field, value }));
}

// ---------------------------------------------------------------------------

export interface BatchDependencies {
  tx: Tx;
  planner: Planner;
  context: WriteContext;
  /** Deterministic database rejections: logged with the request ID and SQLSTATE only. */
  onDbFailure: (failure: DbFailure) => void;
  /** Per-group limits (D-173); {@link GROUP_LIMITS} when omitted. */
  groupLimits?: GroupLimits;
  /** The work budget of the batch (`syncMaxBatchWork`, plan 028 §A3); {@link DEFAULT_MAX_BATCH_WORK} when omitted. */
  maxBatchWork?: number;
  /**
   * Test mode (F002 P1): after every kept savepoint, re-read what it wrote and fail the batch
   * unless the after-images equal the database. Never enabled in production.
   */
  checkAfterImages?: boolean;
  /** V3-09 migration merge only: creates use the backup rule set (`EvaluateOptions.tolerant`). Push never sets it. */
  tolerant?: boolean;
}

/** One push batch. `run` evaluates every change in order; `wrote` says whether `commitRevision` is due. */
export class Batch {
  private readonly initial = new Map<string, Entry>();
  private readonly current = new Map<string, Entry>();
  private chainOf = new Map<string, string>();
  private chainLatest = new Map<string, bigint>();
  /** Results of task creates, for checklist-item creates of the same batch (§9). */
  private readonly taskCreates = new Map<string, { status: string; code?: string; generated: boolean }>();
  private savepoints = 0;
  /** Rows loaded and written by the current item's applies (`Applied.cost`), for the work budget. */
  private work = 0;
  /** Whether the category catalog was charged to the budget yet (once per batch, D-173 F1). */
  private catalogCharged = false;
  /** {@link workSpent}. */
  private workUnits = 0;
  private maxOpUnits = 0;
  private readonly options: EvaluateOptions;
  wrote = false;

  constructor(private readonly deps: BatchDependencies) {
    // Plan §2.5: the stored value for a series that existed before the batch,
    // and no cutoff for a series created inside it.
    this.options = {
      generationCutoff: seriesId => {
        const entry = this.initial.get(keyOf('task_series', seriesId));
        if (!entry) return undefined;
        const value = entry.row?.values.generated_through;
        return typeof value === 'string' ? value : null;
      },
      ...(deps.tolerant === true && { tolerant: true }),
    };
  }

  private get accountId(): string {
    return this.deps.context.accountId;
  }

  async run(changes: readonly WireChange[]): Promise<SyncResult[]> {
    const limits = this.deps.groupLimits ?? GROUP_LIMITS;
    const items = changes.map((change, index) => parseChange(change, index, limits));
    await this.snapshot(items);
    // Plan 028 §A3 with the D-173 floor: once at least MIN_MAX_CHANGES changes ran and the budget is
    // spent, the next change throws 413 batch_too_complex, which rolls the whole transaction back
    // (no record, no revision).
    const budget = new WorkBudget(this.deps.maxBatchWork ?? DEFAULT_MAX_BATCH_WORK);
    const results: SyncResult[] = [];
    for (const item of items) {
      budget.admit();
      this.work = 0;
      results.push(item.type === 'op' ? await this.operation(item) : await this.group(item));
      budget.charge(item.type === 'op' ? 1 : item.members.length, this.work);
      if (item.type === 'op') this.maxOpUnits = Math.max(this.maxOpUnits, FIXED_OP_COST + this.work);
    }
    this.workUnits = budget.spent;
    return results;
  }

  /**
   * The work units of the batch after `run` (D-173): all of them, and the most one ordinary
   * top-level operation cost, which the budget invariant bounds by FIXED_OP_COST + MAX_ORDINARY_ROWS.
   */
  get workSpent(): { units: number; maxOpUnits: number } {
    return { units: this.workUnits, maxOpUnits: this.maxOpUnits };
  }

  // -- state ----------------------------------------------------------------

  /** Batch-start snapshot of every target, every series named by a task create and every series-group chain. */
  private async snapshot(items: readonly Item[]): Promise<void> {
    const refs: { entity: Entity; id: string }[] = [];
    const seriesIds: string[] = [];
    const chainIds: string[] = [];
    const visit = (parsed: Parsed, series: boolean) => {
      refs.push({ entity: parsed.entity, id: parsed.id });
      if (parsed.kind === 'create' && parsed.entity === 'tasks' && typeof parsed.values.series_id === 'string') {
        refs.push({ entity: 'task_series', id: parsed.values.series_id });
      }
      if (!series) return;
      if (parsed.entity === 'task_series') seriesIds.push(parsed.id);
      if (parsed.kind === 'create' && parsed.entity === 'task_series' && typeof parsed.values.chain_id === 'string') {
        chainIds.push(parsed.values.chain_id);
      }
    };
    for (const item of items) {
      if (item.type === 'op') {
        if (item.parsed) visit(item.parsed, false);
      } else if (!item.errors) {
        for (const member of item.members) visit(member, item.kind === 'series');
      }
    }
    await this.load(refs, true);
    if (seriesIds.length || chainIds.length) {
      const { chainOf, latest } = await this.deps.planner.chains(this.deps.tx, this.accountId, { seriesIds, chainIds });
      this.chainOf = chainOf;
      this.chainLatest = latest;
    }
  }

  private async load(refs: ReadonlyArray<{ entity: Entity; id: string }>, initial: boolean): Promise<void> {
    const wanted = new Map<string, { entity: Entity; id: string }>();
    for (const ref of refs) {
      const key = keyOf(ref.entity, ref.id);
      if (initial || !this.current.has(key)) wanted.set(key, ref);
    }
    if (!wanted.size) return;
    const { rows, tombstones } = await this.deps.planner.snapshot(this.deps.tx, this.accountId, [...wanted.values()]);
    const entries = new Map<string, Entry>([...wanted.keys()].map(key => [key, {}]));
    for (const row of rows) entries.set(keyOf(row.entity, row.id), { ...entries.get(keyOf(row.entity, row.id)), row });
    for (const tombstone of tombstones) {
      const key = keyOf(tombstone.entity, tombstone.id);
      entries.set(key, { ...entries.get(key), tombstone });
    }
    for (const [key, entry] of entries) {
      // A key never loaded was never written in this batch, so it is also its batch-start state.
      if (!this.initial.has(key)) this.initial.set(key, entry);
      this.current.set(key, entry);
    }
  }

  /**
   * Advances the current state past a kept savepoint from its after-images (F002 P1), side effects
   * included, without re-reading. A written row (or tombstone) absent from the images no longer
   * exists; the half of an entry that was not written keeps its current value.
   */
  private async advance(written: readonly Written[], images: AfterImages): Promise<void> {
    const refs = new Map(written.map(w => [keyOf(w.entity, w.id), { entity: w.entity, id: w.id }]));
    const rowWritten = new Set(written.filter(w => w.kind === 'row').map(w => keyOf(w.entity, w.id)));
    const markerWritten = new Set(written.filter(w => w.kind === 'tombstone').map(w => keyOf(w.entity, w.id)));
    const rows = new Map(images.rows.map(row => [keyOf(row.entity, row.id), row]));
    const markers = new Map(images.tombstones.map(t => [keyOf(t.entity, t.id), t]));
    for (const key of refs.keys()) {
      // Rows outside the batch-start snapshot are only tracked for the current state.
      if (!this.initial.has(key)) this.initial.set(key, this.current.get(key) ?? {});
      const entry: Entry = { ...this.current.get(key) };
      if (rowWritten.has(key)) {
        const row = rows.get(key);
        if (row) entry.row = row;
        else delete entry.row;
      }
      if (markerWritten.has(key)) {
        const tombstone = markers.get(key);
        if (tombstone) entry.tombstone = tombstone;
        else delete entry.tombstone;
      }
      this.current.set(key, entry);
    }
    if (this.deps.checkAfterImages) await this.checkImages([...refs.values()]);
  }

  /** Test mode: the current state of `refs` must equal a database re-read (rows and tombstones). */
  private async checkImages(refs: ReadonlyArray<{ entity: Entity; id: string }>): Promise<void> {
    const { rows, tombstones } = await this.deps.planner.snapshot(this.deps.tx, this.accountId, refs);
    const stored = new Map<string, Entry>(refs.map(ref => [keyOf(ref.entity, ref.id), {}]));
    for (const row of rows) stored.set(keyOf(row.entity, row.id), { ...stored.get(keyOf(row.entity, row.id)), row });
    for (const tombstone of tombstones) {
      const key = keyOf(tombstone.entity, tombstone.id);
      stored.set(key, { ...stored.get(key), tombstone });
    }
    const differences: string[] = [];
    for (const [key, entry] of stored) {
      const image = this.current.get(key) ?? {};
      if (isDeepStrictEqual(image, entry)) continue;
      // Names only: no planner values leave this check.
      const both = image.row && entry.row ? [image.row.values, entry.row.values] as const : undefined;
      const fields = both ? new Set([...Object.keys(both[0]), ...Object.keys(both[1])]) : new Set<string>();
      const changed = both ? [...fields].filter(f => !isDeepStrictEqual(both[0][f], both[1][f])) : [];
      const parts = [
        Boolean(image.row) !== Boolean(entry.row) ? `row ${image.row ? 'extra' : 'missing'}` : '',
        image.row && entry.row && image.row.revision !== entry.row.revision ? 'revision' : '',
        changed.length ? `values ${changed.join(',')}` : '',
        !isDeepStrictEqual(image.tombstone, entry.tombstone) ? 'tombstone' : '',
      ].filter(part => part !== '');
      differences.push(`${key}: ${parts.join('; ')}`);
    }
    if (differences.length) throw new Error(`After-images differ from the database: ${differences.join(' | ')}`);
  }

  private async entry(entity: Entity, id: string): Promise<Entry> {
    await this.load([{ entity, id }], false);
    return this.current.get(keyOf(entity, id)) ?? {};
  }

  private previousRevision(entity: Entity, id: string): number | null {
    const row = this.initial.get(keyOf(entity, id))?.row;
    return row ? Number(row.revision) : null;
  }

  private async apply(group: Group): Promise<{ ok: true; applied: Applied } | { ok: false; failure: DbFailure }> {
    const { tx, planner, context } = this.deps;
    const outcome = await withSavepoint(tx, this.savepoints++, async () => {
      // RH1: read a parent's children only when the change can affect a rule that reads them.
      const applied = await planner.applyIn(tx, context, group, this.options, 'needed');
      return { keep: applied.result.ok && applied.written.length > 0, value: applied };
    });
    if (!outcome.ok) {
      // Rolled back after it may have written: the cached category catalog may be stale (P2).
      planner.forgetCategories(tx);
      this.deps.onDbFailure(outcome.failure);
      return outcome;
    }
    const { result, written, images, cost, catalog } = outcome.value;
    this.work += cost;
    // D-173 F1: the category catalog is read once per transaction (cached), so the batch is charged
    // for it once, at its first apply; cache on or off gives the same count.
    if (!this.catalogCharged) {
      this.work += catalog;
      this.catalogCharged = true;
    }
    if (result.ok && written.length) {
      this.wrote = true;
      await this.advance(written, images);
    }
    return { ok: true, applied: outcome.value };
  }

  // -- merge ----------------------------------------------------------------

  private merge(entity: Entity, row: StoredRow, units: readonly UnitChange[], dependent?: { from: Value; to: Value }):
    { values: Record<string, Value>; outcomes: Record<string, UnitOutcome>; conflicts: Conflict[] } {
    const values: Record<string, Value> = {};
    const outcomes: Record<string, UnitOutcome> = {};
    const conflicts: Conflict[] = [];
    for (const unit of units) {
      const { outcome, value } = mergeUnit(entity, unit.unit, row.values, unit.from, unit.to);
      outcomes[unit.unit] = outcome;
      if (outcome === 'applied') Object.assign(values, value);
      if (outcome === 'conflict') conflicts.push({ field: unit.unit, server: unit.single ? value[unit.columns[0] ?? unit.unit] ?? null : value });
    }
    if (dependent) {
      const stored = row.values.reminder_at ?? null;
      const outcome = mergeDependent(outcomes.schedule ?? 'conflict', stored, dependent.from, dependent.to);
      if (outcome !== 'skipped') outcomes.reminder_at = outcome;
      if (outcome === 'applied') values.reminder_at = dependent.to;
      if (outcome === 'conflict') conflicts.push({ field: 'reminder_at', server: stored });
    }
    return { values, outcomes, conflicts };
  }

  private mergeChange(entity: Entity, row: StoredRow, units: readonly UnitChange[], merged: boolean,
    dependent?: { from: Value; to: Value }): Prep {
    const { values, outcomes, conflicts } = this.merge(entity, row, units, dependent);
    const change: Change | undefined = Object.keys(values).length
      ? { entity, id: row.id, action: 'update', values }
      : undefined;
    return { type: 'change', ...(change && { change }), merged, units: outcomes, conflicts, row };
  }

  /** One operation or group member against the current rows (plan §2.7). */
  private async prepare(parsed: Parsed): Promise<Prep> {
    const { entity, id } = parsed;
    const { row, tombstone } = await this.entry(entity, id);
    if (parsed.kind === 'create') {
      if (row) {
        if (!parsed.base) return { type: 'skip', row };
        // M7 with base: the units that differ from base merge as updates.
        const updates = Object.entries(createAsUpdate(entity, parsed.base, parsed.values));
        if (!updates.length) return { type: 'skip', row };
        const units = updates.map(([unit, { from, to }]): UnitChange => {
          const columns = unitColumns(entity, unit) ?? [unit];
          return { unit, columns, single: columns.length === 1 && columns[0] === unit, from, to };
        });
        return this.mergeChange(entity, row, units, true);
      }
      const change: Change = { entity, id, action: 'create', values: parsed.values };
      if ((entity === 'tasks' || entity === 'task_checklist_items') && parsed.origin === 'generated' && parsed.untouched) {
        change.generatedUntouched = true;
      }
      return { type: 'change', change, merged: false, conflicts: [] };
    }
    if (parsed.kind === 'update') {
      if (!row) {
        if (!tombstone) return { type: 'reject', code: 'not_found' };
        // M10: the position of a deleted row carries no user data.
        if (parsed.units.length === 1 && parsed.units[0]?.unit === 'sort_key' && !parsed.dependent) return { type: 'skip' };
        return { type: 'reject', code: 'deleted', tombstone };
      }
      return this.mergeChange(entity, row, parsed.units, false, parsed.dependent);
    }
    const remove: Change = { entity, id, action: 'delete', ...(parsed.replacedBy && { replaced_by: parsed.replacedBy }) };
    if (parsed.baseRevision !== null) {
      if (row) {
        // Compare with the row as stored before this batch: an earlier op of the batch is the device's own.
        const before = this.initial.get(keyOf(entity, id))?.row;
        if (before && before.revision > parsed.baseRevision) return { type: 'reject', code: 'changed', row };
        return { type: 'change', change: remove, merged: false, conflicts: [] };
      }
      if (tombstone?.reason === 'deleted') return { type: 'skip' };
      if (tombstone) return { type: 'change', change: remove, merged: false, conflicts: [] };
      return { type: 'reject', code: 'not_found' };
    }
    if (!row) {
      if (tombstone?.reason === 'deleted') return { type: 'skip' };
      return { type: 'change', change: remove, merged: false, conflicts: [] };
    }
    if (parsed.base && sameCaptured(entity, row.values, parsed.base)) return { type: 'change', change: remove, merged: false, conflicts: [] };
    return { type: 'reject', code: 'changed', row };
  }

  // -- ordinary operations ----------------------------------------------------

  private async operation(item: Extract<Item, { type: 'op' }>): Promise<SyncOpResult> {
    const { opId, parsed } = item;
    if (!parsed) return { opId, status: 'rejected', code: 'invalid', ...(item.errors?.length && { errors: item.errors }) };
    const result = await this.evaluateOperation(opId, parsed);
    if (parsed.kind === 'create' && parsed.entity === 'tasks') {
      this.taskCreates.set(parsed.id, { status: result.status, ...(result.code && { code: result.code }), generated: parsed.origin === 'generated' });
    }
    return result;
  }

  private async evaluateOperation(opId: string, parsed: Parsed): Promise<SyncOpResult> {
    if (parsed.kind === 'create' && parsed.entity === 'task_checklist_items') {
      // A checklist item takes its parent's result when the parent's create is in this batch (§9).
      const parent = this.taskCreates.get(String(parsed.values.task_id));
      if (parent?.status === 'rejected') {
        const result: SyncOpResult = { opId, status: 'rejected', ...(parent.code && { code: parent.code }) };
        // CI C5: a parent rejected `deleted` gives its child the parent's tombstone, as for a
        // parent tombstoned before the batch (§9; the device handles the child with the parent, M4).
        if (parent.code === 'deleted') {
          const [marker] = await this.parentTombstones([parsed]);
          if (marker) {
            result.tombstone = wireTombstone(marker);
            result.current = [toWireTombstone(marker)];
          }
        }
        return result;
      }
      if (parent?.status === 'noop' && parent.generated) {
        const { row } = await this.entry(parsed.entity, parsed.id);
        return { opId, status: 'noop', ...(row && { row: toWireRow(row) }) };
      }
    }
    const prep = await this.prepare(parsed);
    if (prep.type === 'reject') {
      return {
        opId, status: 'rejected', code: prep.code,
        ...(prep.tombstone && { tombstone: wireTombstone(prep.tombstone) }), ...(prep.row && { row: toWireRow(prep.row) }),
      };
    }
    if (prep.type === 'skip') return { opId, status: 'noop', ...(prep.row && { row: toWireRow(prep.row) }) };
    // `previousRevision` on every written row the operation targets: updates and merged creates
    // (§6), and deletes (CI C2), as for the written rows of a group. Null for a row the batch created.
    const update = parsed.kind === 'update' || parsed.kind === 'delete' || prep.merged;
    if (!prep.change) return this.merged(opId, parsed, prep, update, false, []);

    const outcome = await this.apply({ kind: 'edit', changes: [prep.change] });
    if (!outcome.ok) return this.rejection(opId, parsed, outcome.failure.code);
    const { result, written } = outcome.applied;
    if (!result.ok) return this.rejection(opId, parsed, result.code, result.rule);
    return this.merged(opId, parsed, prep, update, written.length > 0, wireAdjustments(result.adjustments));
  }

  /** Status precedence of plan §2.8: conflict, then adjusted, then applied, else noop. */
  private async merged(opId: string, parsed: Parsed, prep: Extract<Prep, { type: 'change' }>, update: boolean, wrote: boolean,
    adjustments: WireAdjustment[]): Promise<SyncOpResult> {
    const result: SyncOpResult = { opId, status: 'noop' };
    const [first] = prep.conflicts;
    if (first) {
      result.status = 'conflict';
      result.code = 'field_conflict';
      result.field = first.field;
      result.server = first.server;
      result.conflicts = prep.conflicts;
    } else if (adjustments.length) {
      result.status = 'adjusted';
      result.code = adjustments.find(a => a.id === parsed.id)?.code ?? adjustments[0]?.code ?? 'adjusted';
    } else if (wrote) {
      result.status = 'applied';
    }
    if (prep.units && (prep.conflicts.length || Object.keys(prep.units).length > 1)) result.units = prep.units;
    if (wrote) {
      result.revision = Number(this.deps.context.revision);
      if (update) result.previousRevision = this.previousRevision(parsed.entity, parsed.id);
    }
    if (adjustments.length) result.adjustments = adjustments;
    if (result.status !== 'applied' || prep.merged) {
      const { row, tombstone } = await this.entry(parsed.entity, parsed.id);
      if (row) result.row = toWireRow(row);
      else if (tombstone) result.row = toWireTombstone(tombstone);
    }
    return result;
  }

  private async rejection(opId: string, parsed: Parsed, code: string, rule?: string): Promise<SyncOpResult> {
    const result: SyncOpResult = { opId, status: 'rejected', code };
    if (code === 'natural_key_conflict') {
      const owner = await this.owner([parsed]);
      if (owner) {
        result.existingId = owner.id;
        result.row = toWireRow(owner);
      }
      return result;
    }
    if (rule) result.rule = rule;
    const { row, tombstone } = await this.entry(parsed.entity, parsed.id);
    if (code === 'invariant_conflict') {
      result.current = await this.currentRows([parsed]);
    } else if (tombstone && !row && (code === 'deleted' || code === 'not_found')) {
      result.tombstone = wireTombstone(tombstone);
    } else if (code === 'deleted') {
      // Review m3 (§9, M4): the row's parent is tombstoned. `tombstone` is the parent's, and
      // `current` names the parent as a deleted row; the device handles it as an edit of the parent.
      const [parent] = await this.parentTombstones([parsed]);
      if (parent) {
        result.tombstone = wireTombstone(parent);
        result.current = [toWireTombstone(parent)];
      }
      if (row) result.row = toWireRow(row);
    } else if (row && code !== 'invalid') {
      result.row = toWireRow(row);
    }
    return result;
  }

  /** Tombstones of the parents that rows of `members` name (a checklist item's task, a series item's series, a list item's list). */
  private async parentTombstones(members: readonly Parsed[]): Promise<StoredTombstone[]> {
    const found = new Map<string, StoredTombstone>();
    for (const parsed of members) {
      const link = PARENTS[parsed.entity];
      if (!link) continue;
      const [entity, column] = link;
      let parentId: Value | undefined;
      if (parsed.kind === 'create') parentId = parsed.values[column];
      else if (parsed.kind === 'update') parentId = parsed.units.find(u => u.unit === column)?.to[column];
      if (typeof parentId !== 'string') parentId = (await this.entry(parsed.entity, parsed.id)).row?.values[column];
      if (typeof parentId !== 'string') continue;
      const { row, tombstone } = await this.entry(entity, parentId);
      if (!row && tombstone) found.set(keyOf(entity, parentId), tombstone);
    }
    return [...found.values()];
  }

  /** The live task already holding the (series, occurrence date) of a create or update (T6, M28). */
  private async owner(members: readonly Parsed[]): Promise<StoredRow | undefined> {
    for (const parsed of members) {
      if (parsed.entity !== 'tasks') continue;
      let values: Record<string, Value> | undefined;
      if (parsed.kind === 'create') values = parsed.values;
      else if (parsed.kind === 'update') values = parsed.units.find(u => u.unit === 'series_link')?.to;
      const series = values?.series_id;
      const date = values?.occurrence_date;
      if (typeof series !== 'string' || typeof date !== 'string') continue;
      const owner = await this.deps.planner.occurrenceOwner(this.deps.tx, this.accountId, series, date);
      if (owner && owner.id !== parsed.id) return owner;
    }
    return undefined;
  }

  /** The current server state of every target: live rows, else tombstones. */
  private async currentRows(members: readonly Parsed[], extra: readonly StoredRow[] = []): Promise<SyncRow[]> {
    const rows = new Map<string, SyncRow>();
    for (const parsed of members) {
      const key = keyOf(parsed.entity, parsed.id);
      if (rows.has(key)) continue;
      const { row, tombstone } = await this.entry(parsed.entity, parsed.id);
      if (row) rows.set(key, toWireRow(row));
      else if (tombstone) rows.set(key, toWireTombstone(tombstone));
    }
    for (const row of extra) rows.set(keyOf(row.entity, row.id), toWireRow(row));
    return [...rows.values()];
  }

  // -- groups -----------------------------------------------------------------

  private chainIds(members: readonly Parsed[], current: boolean): string[] {
    const ids = new Set<string>();
    for (const parsed of members) {
      if (parsed.entity !== 'task_series') continue;
      const known = this.chainOf.get(parsed.id);
      if (known) ids.add(known);
      if (current) {
        const chain = this.current.get(keyOf('task_series', parsed.id))?.row?.values.chain_id;
        if (typeof chain === 'string') ids.add(chain);
      }
      if (parsed.kind === 'create' && typeof parsed.values.chain_id === 'string') ids.add(parsed.values.chain_id);
    }
    return [...ids];
  }

  private async rejectGroup(groupId: string, kind: GroupKind | undefined, members: readonly Parsed[], code: string,
    extra: { rule?: string; current?: SyncRow[]; errors?: ProblemFieldError[] } = {}): Promise<SyncGroupResult> {
    const result: SyncGroupResult = { groupId, status: 'rejected', code };
    if (extra.rule) result.rule = extra.rule;
    if (extra.errors) result.errors = extra.errors;
    result.current = extra.current ?? await this.currentRows(members);
    // Review m3: a member rejected because its parent is tombstoned shows that parent's tombstone.
    if (code === 'deleted') {
      for (const parent of await this.parentTombstones(members)) {
        const wire = toWireTombstone(parent);
        if (!result.current.some(row => row.entity === wire.entity && row.id === wire.id)) result.current.push(wire);
      }
    }
    // Every rejected series group returns its chain, read after the rollback (F4).
    if (kind === 'series') {
      const chain = await this.deps.planner.chain(this.deps.tx, this.accountId, this.chainIds(members, true));
      result.chain = chain.map(row => toWireRow(row));
    }
    return result;
  }

  /** A delete group's parents with their live children, and the children it does not delete (M5). */
  private async parentsAndChildren(members: readonly Parsed[]):
    Promise<{ families: { parent: StoredRow; children: StoredRow[] }[]; orphans: StoredRow[] }> {
    const deleted = new Set(members.filter(m => m.kind === 'delete').map(m => keyOf(m.entity, m.id)));
    const families: { parent: StoredRow; children: StoredRow[] }[] = [];
    const orphans: StoredRow[] = [];
    for (const parsed of members) {
      if (parsed.kind !== 'delete') continue;
      const { entity } = parsed;
      if (entity !== 'tasks' && entity !== 'task_series' && entity !== 'lists') continue;
      const { row } = await this.entry(entity, parsed.id);
      if (!row) continue;
      const children = await this.deps.planner.liveChildren(this.deps.tx, this.accountId, { entity, id: parsed.id });
      families.push({ parent: row, children });
      orphans.push(...children.filter(child => !deleted.has(keyOf(child.entity, child.id))));
    }
    return { families, orphans };
  }

  /**
   * D-178 (M5): a delete group that deletes a `task_series` row must cover every live occurrence of
   * it, by deleting the occurrence or by moving its `series_link` to another series or none. Returns
   * undefined when the group deletes no series. `rows` is the bounded `current` addition: the
   * series rows, their template items, the uncovered occurrences, and the checklist items of those
   * occurrences and of the stale ones. Never the chain.
   */
  private async seriesCoverage(members: readonly Parsed[], stale: ReadonlySet<string>):
    Promise<{ series: ReadonlySet<string>; uncovered: boolean; rows: StoredRow[] } | undefined> {
    const series = new Set(members.filter(m => m.kind === 'delete' && m.entity === 'task_series').map(m => m.id));
    if (!series.size) return undefined;
    const deleted = new Set(members.filter(m => m.kind === 'delete').map(m => keyOf(m.entity, m.id)));
    const detached = new Set(members.flatMap(m => {
      if (m.kind !== 'update' || m.entity !== 'tasks') return [];
      const to = m.units.find(u => u.unit === 'series_link')?.to.series_id;
      return to === undefined || (typeof to === 'string' && series.has(to)) ? [] : [m.id];
    }));
    const family = await this.deps.planner.seriesFamily(this.deps.tx, this.accountId, [...series]);
    const uncovered = family.occurrences.filter(task => !deleted.has(keyOf('tasks', task.id)) && !detached.has(task.id));
    const shown = new Set([...uncovered.map(task => task.id), ...family.occurrences.filter(task => stale.has(keyOf('tasks', task.id))).map(task => task.id)]);
    const rows: StoredRow[] = [];
    for (const id of series) {
      const { row } = await this.entry('task_series', id);
      if (row) rows.push(row);
    }
    rows.push(...family.templates, ...uncovered, ...family.items.filter(item => shown.has(String(item.values.task_id))));
    return { series, uncovered: uncovered.length > 0, rows };
  }

  /**
   * The conflicts of an update member that still stand inside its group. Puts into `values` what
   * the domain must still see (an M17 link, which it answers `link_taken`).
   */
  private async openConflicts(kind: GroupKind, parsed: Extract<Parsed, { kind: 'update' }>, stored: Record<string, Value>,
    conflicts: readonly Conflict[], deleting: { categories: ReadonlySet<string>; goals: ReadonlySet<string> },
    values: Record<string, Value>): Promise<Conflict[]> {
    if (kind === 'schedule' && typeof stored.linked_task_id === 'string') {
      await this.load([{ entity: 'tasks', id: stored.linked_task_id }], false);
    }
    return conflicts.filter(conflict => {
      const unit = parsed.units.find(u => u.unit === conflict.field);
      if (!unit) return true;
      // A reassignment away from a deleted category or goal that the server no longer points at.
      if (kind === 'delete' && conflict.field === 'category_id' && deleting.categories.has(String(unit.from.category_id)) &&
        stored.category_id !== unit.from.category_id) return false;
      if (kind === 'delete' && conflict.field === 'goal_id' && deleting.goals.has(String(unit.from.goal_id)) &&
        stored.goal_id !== unit.from.goal_id) return false;
      // M17: the stored link names another live task; the domain answers link_taken.
      if (kind === 'schedule' && parsed.entity === 'list_items' && conflict.field === 'link' &&
        typeof stored.linked_task_id === 'string' && stored.linked_task_id !== unit.to.linked_task_id &&
        this.current.get(keyOf('tasks', stored.linked_task_id))?.row !== undefined) {
        Object.assign(values, unit.to);
        return false;
      }
      return true;
    });
  }

  private async group(item: Extract<Item, { type: 'group' }>): Promise<SyncGroupResult> {
    const { groupId, kind, members } = item;
    // Review m2: `current` on every rejected group (the members that parsed), `chain` on series groups.
    const result = item.errors || !kind
      ? await this.rejectGroup(groupId, kind, members, 'invalid', item.errors?.length ? { errors: item.errors } : {})
      : await this.evaluateGroup(item, kind);
    for (const parsed of members) {
      if (parsed.kind === 'create' && parsed.entity === 'tasks') {
        this.taskCreates.set(parsed.id, { status: result.status, ...(result.code && { code: result.code }), generated: parsed.origin === 'generated' });
      }
    }
    return result;
  }

  /** F002 fix 1: whether every member of a group is already in effect, so that applying it would write nothing. */
  private async satisfied(kind: GroupKind, members: readonly Parsed[], preps: readonly (Prep | undefined)[],
    deleting: { categories: ReadonlySet<string>; goals: ReadonlySet<string> },
    rules: { convertSource: (parsed: Parsed, prep: Prep) => boolean; redundant: (parsed: Parsed, prep: Prep) => boolean }):
    Promise<boolean> {
    for (const [index, parsed] of members.entries()) {
      const prep = preps[index];
      if (!prep || prep.type === 'skip' || rules.convertSource(parsed, prep) || rules.redundant(parsed, prep)) continue;
      if (prep.type === 'reject' || prep.change) return false;
      if (!prep.conflicts.length) continue;
      if (parsed.kind !== 'update' || !prep.row) return false;
      const open = await this.openConflicts(kind, parsed, prep.row.values, prep.conflicts, deleting, {});
      if (open.length) return false;
    }
    return true;
  }

  private async evaluateGroup(item: Extract<Item, { type: 'group' }>, kind: GroupKind): Promise<SyncGroupResult> {
    const { groupId, members } = item;
    const deleting = {
      categories: new Set(members.filter(m => m.kind === 'delete' && m.entity === 'categories').map(m => m.id)),
      goals: new Set(members.filter(m => m.kind === 'delete' && m.entity === 'goals').map(m => m.id)),
      tasks: new Set(members.filter(m => m.kind === 'delete' && m.entity === 'tasks').map(m => m.id)),
      series: new Set(members.filter(m => m.kind === 'delete' && m.entity === 'task_series').map(m => m.id)),
    };
    const passCreates = kind === 'schedule' || kind === 'convert';
    // D-94 (review M3): the source delete of a conversion always reaches the domain, whose
    // checkGroup counts it and which leaves a source that is gone or moved alone, so the new
    // task is saved. Only a source edited in place under the same task stays a conflict (M5, D-179).
    const convertSource = (parsed: Parsed, prep: Prep) => kind === 'convert' && parsed.kind === 'delete' &&
      parsed.entity === 'task_checklist_items' && (prep.type === 'skip' || (prep.type === 'reject' &&
        (prep.code === 'not_found' || prep.row?.values.task_id !== item.sourceTaskId)));
    // D-177: a delete of a row absent everywhere has met its purpose. So has, in a delete group, an update of a row
    // already gone whose every unit only cleans up after a deletion in this group: a category_id away from a deleted
    // category; a goal_id from a deleted goal to null; a task's series_link from a deleted series to no series (the
    // D-178 detach); a list item's link from a deleted task to null, with checked_at null or, under D-46, the
    // task's completed_at as the batch holds it here (stored state plus the batch's earlier operations). Any other
    // unit is an edit the device must learn was lost, so it rejects the group.
    const unlinkedAt = (task: string, checkedAt: Value | undefined) => {
      const completedAt = this.current.get(keyOf('tasks', task))?.row?.values.completed_at;
      return checkedAt === null || (typeof completedAt === 'string' && checkedAt === completedAt);
    };
    const cleanUp = (parsed: Extract<Parsed, { kind: 'update' }>, unit: UnitChange) =>
      unit.unit === 'category_id' ? deleting.categories.has(String(unit.from.category_id))
      : unit.unit === 'goal_id' ? deleting.goals.has(String(unit.from.goal_id)) && unit.to.goal_id === null
      : parsed.entity === 'tasks' && unit.unit === 'series_link' ? deleting.series.has(String(unit.from.series_id)) &&
        unit.to.series_id === null && unit.to.occurrence_date === null
      : parsed.entity === 'list_items' && unit.unit === 'link' && deleting.tasks.has(String(unit.from.linked_task_id)) &&
        unit.to.linked_task_id === null && unlinkedAt(String(unit.from.linked_task_id), unit.to.checked_at);
    const redundant = (parsed: Parsed, prep: Prep) => prep.type === 'reject' &&
      ((prep.code === 'not_found' && parsed.kind === 'delete') ||
        (kind === 'delete' && parsed.kind === 'update' && (prep.code === 'deleted' || prep.code === 'not_found') && !parsed.dependent &&
          parsed.units.length > 0 && parsed.units.every(unit => cleanUp(parsed, unit))));

    // Every member against the current rows, once. A checklist-item create whose generated task
    // the server already has is left out (§9); it is undefined here.
    const preps: (Prep | undefined)[] = [];
    const noopTasks = new Set<string>();
    for (const parsed of members) {
      if (parsed.kind === 'create' && parsed.entity === 'task_checklist_items' && noopTasks.has(String(parsed.values.task_id))) {
        preps.push(undefined);
        continue;
      }
      const prep = await this.prepare(parsed);
      preps.push(prep);
      if (prep.type === 'skip' && parsed.kind === 'create' && parsed.entity === 'tasks' && parsed.origin === 'generated' &&
        !(passCreates && prep.row)) noopTasks.add(parsed.id);
    }

    // F002 fix 1 (§8 Operation identity and replay): a group whose every member is skipped,
    // merges to noop or only meets M17 has nothing left to do. It answers the no-change result
    // before the convert-source and chain checks, so a replay of a group that already applied
    // is never a spurious group_conflict or chain_changed. A delete without a base still writes
    // its tombstone (a `change`), so such a group is never satisfied here.
    if (await this.satisfied(kind, members, preps, deleting, { convertSource, redundant })) return { groupId, status: 'applied' };

    if (kind === 'series') {
      // Against the chain revisions as stored before the batch (M13, F3).
      const known = item.chainRevision ?? 0n;
      if (this.chainIds(members, false).some(id => (this.chainLatest.get(id) ?? 0n) > known)) {
        return this.rejectGroup(groupId, kind, members, 'chain_changed');
      }
    }
    const changes: Change[] = [];
    let failed = false;
    // Every member that fails the group (a rejection or an open conflict). A delete group keeps
    // evaluating after the first failure, so that its `current` holds every failed member (F2).
    const failedKeys = new Set<string>();
    const fail = (parsed: Parsed): boolean => {
      failed = true;
      failedKeys.add(keyOf(parsed.entity, parsed.id));
      return kind !== 'delete';
    };

    for (const [index, parsed] of members.entries()) {
      const prep = preps[index];
      if (!prep) continue;
      if (convertSource(parsed, prep)) {
        changes.push({ entity: parsed.entity, id: parsed.id, action: 'delete' });
        continue;
      }
      if (prep.type === 'reject') {
        if (redundant(parsed, prep)) continue;
        if (fail(parsed)) break;
        continue;
      }
      if (prep.type === 'skip') {
        if (parsed.kind === 'create' && passCreates && prep.row) {
          // The domain answers group_conflict for a target ID that already names a row.
          changes.push({ entity: parsed.entity, id: parsed.id, action: 'create', values: parsed.values });
        }
        continue;
      }
      let conflicts = prep.conflicts;
      const values: Record<string, Value> = { ...prep.change?.values };
      if (conflicts.length && parsed.kind === 'update' && prep.row) {
        conflicts = await this.openConflicts(kind, parsed, prep.row.values, conflicts, deleting, values);
      }
      if (conflicts.length) {
        if (fail(parsed)) break;
        continue;
      }
      // The domain's checkGroup counts these units (content: a content_mode change; schedule:
      // the item's link). A unit already holding its `to` (noop) is still forwarded, unchanged,
      // so the count holds and nothing is written for it.
      if (parsed.kind === 'update') {
        const counted = kind === 'content' ? ['content', 'series_content'] : kind === 'schedule' && parsed.entity === 'list_items' ? ['link'] : [];
        for (const unit of parsed.units) {
          if (counted.includes(unit.unit) && prep.units?.[unit.unit] === 'noop') Object.assign(values, unit.to);
        }
      }
      if (prep.change?.action === 'update') {
        if (Object.keys(values).length) changes.push({ ...prep.change, values });
      } else if (prep.change) {
        changes.push(prep.change);
      } else if (Object.keys(values).length) {
        changes.push({ entity: parsed.entity, id: parsed.id, action: 'update', values });
      }
    }

    if (kind === 'delete') {
      const family = await this.parentsAndChildren(members);
      // Members whose base is stale: their current rows are returned (M5).
      const stale = new Set(members.flatMap((parsed, index) => {
        const prep = preps[index];
        return prep?.type === 'reject' && prep.code === 'changed' ? [keyOf(parsed.entity, parsed.id)] : [];
      }));
      const coverage = await this.seriesCoverage(members, stale);
      if (failed || family.orphans.length || coverage?.uncovered) {
        let extra: StoredRow[];
        if (coverage) {
          // Scope (D-178): `current` holds every failed member (stale deletes and conflicting
          // updates, `failedKeys`), plus the families of other deleted parents, the uncovered live
          // occurrences with their items, and orphans. Covered occurrences are not repeated. There
          // is no separate cap: the group size limit bounds the members; the uncovered occurrences
          // are as many as the series has.
          const own = (row: StoredRow) => (row.entity === 'task_series' && coverage.series.has(row.id)) ||
            (row.entity === 'tasks' && typeof row.values.series_id === 'string' && coverage.series.has(row.values.series_id));
          extra = [
            ...family.families.filter(f => !own(f.parent)).flatMap(f => [f.parent, ...f.children]),
            ...coverage.rows, ...family.orphans,
          ];
        } else {
          extra = family.families.flatMap(f => [f.parent, ...f.children]);
        }
        // Every failed member's current row: stale deletes and conflicting updates alike (F2).
        const failedPositions = members.filter(parsed => stale.has(keyOf(parsed.entity, parsed.id)) || failedKeys.has(keyOf(parsed.entity, parsed.id)));
        return this.rejectGroup(groupId, kind, members, 'changed', {
          current: await this.currentRows(coverage ? failedPositions : members, extra),
        });
      }
    } else if (failed) {
      return this.rejectGroup(groupId, kind, members, 'group_conflict');
    }
    if (!changes.length) return { groupId, status: 'applied' };

    const group: Group = kind === 'convert'
      ? { kind, sourceTaskId: item.sourceTaskId ?? '', changes }
      : { kind, changes };
    const outcome = await this.apply(group);
    if (!outcome.ok) return this.rejectGroup(groupId, kind, members, outcome.failure.code);
    const { result, written } = outcome.applied;
    if (!result.ok) return this.rejectGroup(groupId, kind, members, result.code, result.rule ? { rule: result.rule } : {});

    const adjustments = wireAdjustments(result.adjustments);
    const response: SyncGroupResult = { groupId, status: adjustments.length ? 'adjusted' : 'applied' };
    if (adjustments.length) {
      response.code = adjustments[0]?.code ?? 'adjusted';
      response.adjustments = adjustments;
    }
    if (written.length) {
      const revision = Number(this.deps.context.revision);
      response.revision = revision;
      const memberKeys = new Set(members.map(m => keyOf(m.entity, m.id)));
      const rows = new Map<string, SyncGroupRow>();
      for (const { entity, id } of written) {
        const key = keyOf(entity, id);
        if (!memberKeys.has(key) || rows.has(key)) continue;
        const row: SyncGroupRow = { entity: ENTITY_WIRE[entity], id, revision, previousRevision: this.previousRevision(entity, id) };
        if (!this.current.get(key)?.row) row.deleted = true;
        rows.set(key, row);
      }
      response.rows = [...rows.values()];
    }
    return response;
  }
}
