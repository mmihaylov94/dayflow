import { catalog } from '../generated/planner-catalog.js';
import type { Entity, Row, Value } from '../planner/model.js';

// Protocol §10, field merge. Pure: no clock, no device time and no row-level
// last-write-wins. The units come only from the contracts catalog.

export type UnitOutcome = 'applied' | 'noop' | 'conflict';
export type UnitValue = Record<string, Value>;

/** Units whose set instants are the same intent (M18, M19). */
const SET_TIMESTAMP_UNITS: Readonly<Partial<Record<Entity, string>>> = { tasks: 'completion', task_checklist_items: 'checked' };
const INSTANT_COLUMNS = new Set(['created_at', 'completed_at', 'reopened_at', 'checked_at']);

/** Every merge unit of an entity: multi-column units by name, independent columns as one-column units. */
export function unitsOf(entity: Entity): ReadonlyMap<string, readonly string[]> {
  const spec = catalog.entities[entity];
  const units: Readonly<Record<string, readonly string[]>> = spec.units;
  const independent: readonly string[] = spec.independent;
  return new Map<string, readonly string[]>([
    ...Object.entries(units),
    ...independent.map((column): [string, readonly string[]] => [column, [column]]),
  ]);
}

/** The columns of a unit, or undefined when the entity has no such unit. */
export function unitColumns(entity: Entity, unit: string): readonly string[] | undefined {
  return unitsOf(entity).get(unit);
}

/** Every captured column of an entity, without the create-only columns. */
export function capturedColumns(entity: Entity): string[] {
  return [...unitsOf(entity).values()].flat();
}

export function createOnlyColumns(entity: Entity): readonly string[] {
  return catalog.entities[entity].createOnly;
}

function defaults(entity: Entity): Readonly<Record<string, Value>> {
  return catalog.entities[entity].defaults;
}

function same(columns: readonly string[], left: UnitValue, right: UnitValue): boolean {
  return columns.every(column => Object.hasOwn(left, column) && Object.hasOwn(right, column) && left[column] === right[column]);
}

function pick(columns: readonly string[], values: UnitValue): UnitValue {
  return Object.fromEntries(columns.map(column => [column, values[column] ?? null]));
}

/** Both set in the same instant columns, equal elsewhere, and at least one instant set. */
function sameIntent(columns: readonly string[], stored: UnitValue, to: UnitValue): boolean {
  let set = false;
  for (const column of columns) {
    const a = stored[column];
    const b = to[column];
    if (INSTANT_COLUMNS.has(column)) {
      if ((a === null) !== (b === null) || a === undefined || b === undefined) return false;
      if (a !== null) set = true;
    } else if (a !== b) {
      return false;
    }
  }
  return set;
}

/**
 * One unit, three ways: stored = from → applied; stored = to → noop; otherwise
 * conflict and the server's unit is kept whole. `generated_through` merges by
 * max and never conflicts; set timestamps that differ only in instants are a noop.
 */
export function mergeUnit(entity: Entity, unit: string, stored: UnitValue, from: UnitValue, to: UnitValue): { outcome: UnitOutcome; value: UnitValue } {
  const columns = unitColumns(entity, unit);
  if (!columns) throw new Error('Unknown merge unit.');
  const kept = pick(columns, stored);
  if (entity === 'task_series' && unit === 'generated_through') {
    const current = stored.generated_through;
    const next = to.generated_through;
    if (typeof current === 'string' && typeof next === 'string') {
      return next > current ? { outcome: 'applied', value: pick(columns, to) } : { outcome: 'noop', value: kept };
    }
  }
  if (same(columns, stored, from)) return { outcome: 'applied', value: pick(columns, to) };
  if (same(columns, stored, to)) return { outcome: 'noop', value: kept };
  if (SET_TIMESTAMP_UNITS[entity] === unit && sameIntent(columns, stored, to)) return { outcome: 'noop', value: kept };
  return { outcome: 'conflict', value: kept };
}

/**
 * The derived reminder shift of a `schedule` change (`dependent.reminder_at`).
 * It merges only when its unit applied or was a noop, by the same three-way rule.
 */
export function mergeDependent(scheduleOutcome: UnitOutcome, stored: Value, from: Value, to: Value): UnitOutcome | 'skipped' {
  if (scheduleOutcome === 'conflict') return 'skipped';
  if (stored === from) return 'applied';
  if (stored === to) return 'noop';
  return 'conflict';
}

/** A column's value in a create image, with the catalog default for an omitted defaulted column. */
function imageValue(entity: Entity, image: Record<string, Value>, column: string): Value | undefined {
  if (Object.hasOwn(image, column)) return image[column];
  const fallback = defaults(entity);
  return Object.hasOwn(fallback, column) ? fallback[column] : undefined;
}

function complete(entity: Entity, columns: readonly string[], image: Record<string, Value>): UnitValue {
  const value: UnitValue = {};
  for (const column of columns) {
    const item = imageValue(entity, image, column);
    if (item !== undefined) value[column] = item;
  }
  return value;
}

/**
 * M7 with `base`: the units whose values differ between the create's `base` and
 * its `values`, as updates from `base` to `values`. Create-only columns
 * (`created_at`, `chain_id`, `kind`) are never compared.
 */
export function createAsUpdate(entity: Entity, base: Record<string, Value>, values: Record<string, Value>): Record<string, { from: UnitValue; to: UnitValue }> {
  const updates: Record<string, { from: UnitValue; to: UnitValue }> = {};
  for (const [unit, columns] of unitsOf(entity)) {
    const from = complete(entity, columns, base);
    const to = complete(entity, columns, values);
    if (!same(columns, from, to)) updates[unit] = { from, to };
  }
  return updates;
}

/** A null-base delete: the stored row's captured values equal `base`, create-only columns ignored. */
export function sameCaptured(entity: Entity, stored: Row, base: Record<string, Value>): boolean {
  return capturedColumns(entity).every(column => {
    const expected = imageValue(entity, base, column);
    return expected !== undefined && Object.hasOwn(stored, column) && stored[column] === expected;
  });
}
