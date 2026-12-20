import type { ProblemFieldError } from '../common/problem.js';
import { withSavepoint, type DbFailure } from '../database/savepoint.js';
import { catalog } from '../generated/planner-catalog.js';
import type { Prisma } from '../generated/prisma/client.js';
import { validId, type Change, type Entity, type EvaluateOptions, type Group, type Value } from '../planner/model.js';
import type { Applied, Planner, StoredRow, StoredTombstone, Written, WriteContext } from '../planner/planner.module.js';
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
export interface WireAdjustment { entity: WireEntity; id: string; code: string }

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

function parseChange(change: WireChange, index: number): Item {
  const path = `changes[${index}]`;
  if (!isGroup(change)) {
    const { parsed, errors } = parseOperation(change, path);
    return { type: 'op', opId: change.opId, ...(parsed && { parsed }), ...(errors && { errors }) };
  }
  const errors: ProblemFieldError[] = [];
  const { intent } = change;
  const kind = GROUP_KINDS.find(k => k === intent.kind);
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

function wireAdjustments(adjustments: ReadonlyArray<{ entity: Entity; id: string; code: string }>): WireAdjustment[] {
  return adjustments.map(({ entity, id, code }) => ({ entity: ENTITY_WIRE[entity], id, code }));
}

// ---------------------------------------------------------------------------

export interface BatchDependencies {
  tx: Tx;
  planner: Planner;
  context: WriteContext;
  /** Deterministic database rejections: logged with the request ID and SQLSTATE only. */
  onDbFailure: (failure: DbFailure) => void;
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
    };
  }

  private get accountId(): string {
    return this.deps.context.accountId;
  }

  async run(changes: readonly WireChange[]): Promise<SyncResult[]> {
    const items = changes.map((change, index) => parseChange(change, index));
    await this.snapshot(items);
    const results: SyncResult[] = [];
    for (const item of items) {
      results.push(item.type === 'op' ? await this.operation(item) : await this.group(item));
    }
    return results;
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

  /** Re-reads what a kept savepoint wrote, side effects included. */
  private async refresh(written: readonly Written[]): Promise<void> {
    const refs = new Map(written.map(w => [keyOf(w.entity, w.id), { entity: w.entity, id: w.id }]));
    for (const key of refs.keys()) {
      // Rows outside the batch-start snapshot are only read for the current state.
      if (!this.initial.has(key)) this.initial.set(key, this.current.get(key) ?? {});
    }
    const { rows, tombstones } = await this.deps.planner.snapshot(this.deps.tx, this.accountId, [...refs.values()]);
    for (const key of refs.keys()) this.current.set(key, {});
    for (const row of rows) this.current.set(keyOf(row.entity, row.id), { ...this.current.get(keyOf(row.entity, row.id)), row });
    for (const tombstone of tombstones) {
      const key = keyOf(tombstone.entity, tombstone.id);
      this.current.set(key, { ...this.current.get(key), tombstone });
    }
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
      const applied = await planner.applyIn(tx, context, group, this.options);
      return { keep: applied.result.ok && applied.written.length > 0, value: applied };
    });
    if (!outcome.ok) {
      this.deps.onDbFailure(outcome.failure);
      return outcome;
    }
    const { result, written } = outcome.value;
    if (result.ok && written.length) {
      this.wrote = true;
      await this.refresh(written);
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

  /** A delete group's parents and their live children (M5). */
  private async parentsAndChildren(members: readonly Parsed[]): Promise<{ rows: StoredRow[]; orphans: boolean }> {
    const deleted = new Set(members.filter(m => m.kind === 'delete').map(m => keyOf(m.entity, m.id)));
    const rows: StoredRow[] = [];
    let orphans = false;
    for (const parsed of members) {
      if (parsed.kind !== 'delete') continue;
      const { entity } = parsed;
      if (entity !== 'tasks' && entity !== 'task_series' && entity !== 'lists') continue;
      const { row } = await this.entry(entity, parsed.id);
      if (!row) continue;
      rows.push(row);
      const children = await this.deps.planner.liveChildren(this.deps.tx, this.accountId, { entity, id: parsed.id });
      rows.push(...children);
      if (children.some(child => !deleted.has(keyOf(child.entity, child.id)))) orphans = true;
    }
    return { rows, orphans };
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

  private async evaluateGroup(item: Extract<Item, { type: 'group' }>, kind: GroupKind): Promise<SyncGroupResult> {
    const { groupId, members } = item;
    if (kind === 'series') {
      // Against the chain revisions as stored before the batch (M13, F3).
      const known = item.chainRevision ?? 0n;
      if (this.chainIds(members, false).some(id => (this.chainLatest.get(id) ?? 0n) > known)) {
        return this.rejectGroup(groupId, kind, members, 'chain_changed');
      }
    }
    const deletedCategories = new Set(members.filter(m => m.kind === 'delete' && m.entity === 'categories').map(m => m.id));
    const deletedGoals = new Set(members.filter(m => m.kind === 'delete' && m.entity === 'goals').map(m => m.id));
    const passCreates = kind === 'schedule' || kind === 'convert';
    const changes: Change[] = [];
    const noopTasks = new Set<string>();
    let failed = false;

    for (const parsed of members) {
      if (parsed.kind === 'create' && parsed.entity === 'task_checklist_items' && noopTasks.has(String(parsed.values.task_id))) continue;
      const prep = await this.prepare(parsed);
      // D-94 (review M3): the source delete of a conversion always reaches the domain, whose
      // checkGroup counts it and which leaves a source that is gone or moved alone, so the new
      // task is saved. Only a source edited in place under the same task stays a conflict (M5).
      if (kind === 'convert' && parsed.kind === 'delete' && parsed.entity === 'task_checklist_items' &&
        (prep.type === 'skip' || (prep.type === 'reject' &&
          (prep.code === 'not_found' || prep.row?.values.task_id !== item.sourceTaskId)))) {
        changes.push({ entity: parsed.entity, id: parsed.id, action: 'delete' });
        continue;
      }
      if (prep.type === 'reject') {
        // A delete of a row absent everywhere, or (in a delete group) an update of a row already gone, has met its purpose.
        if (prep.code === 'not_found' && parsed.kind === 'delete') continue;
        if (kind === 'delete' && parsed.kind === 'update') continue;
        failed = true;
        break;
      }
      if (prep.type === 'skip') {
        if (parsed.kind === 'create' && passCreates && prep.row) {
          // The domain answers group_conflict for a target ID that already names a row.
          changes.push({ entity: parsed.entity, id: parsed.id, action: 'create', values: parsed.values });
        } else if (parsed.kind === 'create' && parsed.entity === 'tasks' && parsed.origin === 'generated') {
          noopTasks.add(parsed.id);
        }
        continue;
      }
      let conflicts = prep.conflicts;
      const values: Record<string, Value> = { ...prep.change?.values };
      if (conflicts.length && parsed.kind === 'update' && prep.row) {
        const stored = prep.row.values;
        if (kind === 'schedule' && typeof stored.linked_task_id === 'string') {
          await this.load([{ entity: 'tasks', id: stored.linked_task_id }], false);
        }
        conflicts = conflicts.filter(conflict => {
          const unit = parsed.units.find(u => u.unit === conflict.field);
          if (!unit) return true;
          // A reassignment away from a deleted category or goal that the server no longer points at.
          if (kind === 'delete' && conflict.field === 'category_id' && deletedCategories.has(String(unit.from.category_id)) &&
            stored.category_id !== unit.from.category_id) return false;
          if (kind === 'delete' && conflict.field === 'goal_id' && deletedGoals.has(String(unit.from.goal_id)) &&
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
      if (conflicts.length) {
        failed = true;
        break;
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
      if (failed || family.orphans) {
        return this.rejectGroup(groupId, kind, members, 'changed', { current: await this.currentRows(members, family.rows) });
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
