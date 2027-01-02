import type { Entity, Row, Tombstone, Value } from '../planner/model.js';
import { date } from '../planner/validation.js';
import { capturedColumns, createOnlyColumns } from './merge.js';

// Wire names and value formats of protocol 1 (plan §2.9). Entity names are
// singular on the wire; the planner uses the table names.

export type WireEntity = 'task' | 'task_series' | 'task_checklist_item' | 'series_checklist_item' | 'list' | 'list_item' | 'category' | 'goal';

export const WIRE_ENTITIES: Readonly<Record<WireEntity, Entity>> = {
  task: 'tasks',
  task_series: 'task_series',
  task_checklist_item: 'task_checklist_items',
  series_checklist_item: 'series_checklist_items',
  list: 'lists',
  list_item: 'list_items',
  category: 'categories',
  goal: 'goals',
};

export const ENTITY_WIRE = Object.fromEntries(
  Object.entries(WIRE_ENTITIES).map(([wire, entity]) => [entity, wire]),
) as Readonly<Record<Entity, WireEntity>>;

/**
 * The entity order of sync reads (V3-08 choice 5): parents first. A snapshot pages keys by
 * (this order, ID in byte order); a pull page orders by (revision, this order, ID).
 */
export const ENTITY_ORDER: readonly WireEntity[] = [
  'category', 'goal', 'list', 'task_series', 'series_checklist_item', 'task', 'task_checklist_item', 'list_item',
];

const RANK = new Map<string, number>(ENTITY_ORDER.flatMap((wire, rank) => [[wire, rank], [WIRE_ENTITIES[wire], rank]]));

/**
 * The position of an entity in {@link ENTITY_ORDER}. Accepts the wire name or the planner (table)
 * name; the two sets agree on `task_series`, the only name they share.
 */
export function entityRank(entity: WireEntity | Entity): number {
  const rank = RANK.get(entity);
  if (rank === undefined) throw new RangeError('Not a synced entity.');
  return rank;
}

/** Byte order of two IDs (the order of `COLLATE "C"` on UTF-8 text). */
export function compareIds(a: string, b: string): number {
  return Buffer.compare(Buffer.from(a, 'utf8'), Buffer.from(b, 'utf8'));
}

/** The planner entity of a wire name, or undefined for an unknown name. */
export function toEntity(name: string): Entity | undefined {
  return Object.hasOwn(WIRE_ENTITIES, name) ? WIRE_ENTITIES[name as WireEntity] : undefined;
}

/** A stored planner row as read under the account lock (structurally the planner's `StoredRow`). */
export interface StoredRowInput { entity: Entity; id: string; revision: bigint; values: Row }
/** A stored tombstone with its revision (structurally the planner's `StoredTombstone`). */
export interface StoredTombstoneInput extends Tombstone { revision: bigint }

export type SyncRow =
  | { entity: WireEntity; id: string; revision: number; values: Record<string, Value> }
  | { entity: WireEntity; id: string; revision: number; deleted: true; reason: 'deleted' | 'replaced'; replacedBy?: string };

/** The wire columns of an entity: every captured and create-only column, in catalog order. */
export function wireColumns(entity: Entity): string[] {
  return [...capturedColumns(entity), ...createOnlyColumns(entity)];
}

/** A live row: all captured and create-only columns, without derived keys or server metadata. */
export function toWireRow(row: StoredRowInput): SyncRow {
  const values: Record<string, Value> = {};
  for (const column of wireColumns(row.entity)) values[column] = row.values[column] ?? null;
  return { entity: ENTITY_WIRE[row.entity], id: row.id, revision: Number(row.revision), values };
}

export function toWireTombstone(tombstone: StoredTombstoneInput): SyncRow {
  const row: SyncRow = {
    entity: ENTITY_WIRE[tombstone.entity], id: tombstone.id, revision: Number(tombstone.revision),
    deleted: true, reason: tombstone.reason,
  };
  if (tombstone.replaced_by !== null) row.replacedBy = tombstone.replaced_by;
  return row;
}

const DATES = new Set(['week_start', 'due_date', 'occurrence_date', 'anchor_date', 'start_date', 'until_date', 'generated_through', 'target_date']);
const INSTANTS = new Set(['created_at', 'completed_at', 'reopened_at', 'checked_at']);
const TIMES = new Set(['planned_time', 'reminder_time']);

function time(value: string): boolean {
  return /^([01]\d|2[0-3]):[0-5]\d$/.test(value);
}

function instant(value: string): boolean {
  return /^\d{4}-\d\d-\d\dT([01]\d|2[0-3]):[0-5]\d:[0-5]\d\.\d{3}Z$/.test(value) && date(value.slice(0, 10));
}

function wallClock(value: string): boolean {
  return value.length === 16 && value[10] === 'T' && date(value.slice(0, 10)) && time(value.slice(11));
}

/**
 * The wire format of one column value. Returns an error code, or undefined when
 * the value is well formed. Null is left to the domain's rules. Codes never
 * include the value.
 */
export function checkWireValue(entity: Entity, column: string, value: unknown): string | undefined {
  if (!wireColumns(entity).includes(column)) return 'unknown_field';
  if (value === null) return undefined;
  if (DATES.has(column)) return typeof value === 'string' && date(value) ? undefined : 'invalid_format';
  if (INSTANTS.has(column)) return typeof value === 'string' && instant(value) ? undefined : 'invalid_format';
  if (column === 'reminder_at') return typeof value === 'string' && wallClock(value) ? undefined : 'invalid_format';
  if (TIMES.has(column)) return typeof value === 'string' && time(value) ? undefined : 'invalid_format';
  if (column.endsWith('_hundredths')) return Number.isSafeInteger(value) ? undefined : 'invalid_type';
  if (typeof value === 'boolean' || Number.isSafeInteger(value)) return undefined;
  if (typeof value === 'string') return value.isWellFormed() && !value.includes('\0') ? undefined : 'invalid_format';
  return 'invalid_type';
}
