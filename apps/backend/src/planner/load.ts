import { catalog } from '../generated/planner-catalog.js';
import type { Prisma } from '../generated/prisma/client.js';
import type { Entity, Group, Row, State, Tombstone } from './domain.js';

const dateFields = new Set(['week_start', 'due_date', 'occurrence_date', 'anchor_date', 'start_date', 'until_date', 'generated_through']);

/** A planner row as Prisma returns it. */
export type StoredImage = { id: string } & Record<string, string | boolean | number | Date | bigint | null>;

// Prisma represents SQL DATE as midnight UTC. Only the ISO calendar component
// crosses the domain boundary. Never route a wall time through JS Date.
export function image(stored: StoredImage): Row {
  const row: Row = { id: stored.id };
  for (const [field, value] of Object.entries(stored)) {
    if (field === 'account_id' || field === 'revision' || field === 'updated_at' || field === 'origin_device_id') continue;
    if (value instanceof Date) row[field] = dateFields.has(field) ? value.toISOString().slice(0, 10) : value.toISOString();
    else if (typeof value === 'bigint') row[field] = Number(value); // G1/G2 are below 10^11
    else row[field] = value;
  }
  return row;
}

export function toStorage(row: Record<string, Row[string]>) {
  return Object.fromEntries(Object.entries(row).map(([field, value]) => {
    if (typeof value === 'string' && dateFields.has(field)) return [field, new Date(value + 'T00:00:00.000Z')];
    if (typeof value === 'number' && field.endsWith('_hundredths')) return [field, BigInt(value)];
    return [field, value];
  }));
}

/** Every catalog entity but categories, whose tombstones come from the category cache. */
const MARKER_ENTITIES = (Object.keys(catalog.entities) as Entity[]).filter(entity => entity !== 'categories');

function strings(values: unknown[]): string[] {
  return [...new Set(values.filter((v): v is string => typeof v === 'string'))];
}

/**
 * The account's categories and category tombstones, kept for one transaction (F002 P2). The
 * owner drops it whenever a write touches a category or a category tombstone, when a write
 * fails, and when a savepoint rolls back (Planner.forgetCategories).
 */
export interface CategoryCache {
  categories?: StoredImage[];
  tombstones?: Tombstone[];
}

type Condition = Record<string, unknown>;

/** `{ field: { in: values } }`, or nothing for an empty list (F002 P3). */
function within(field: string, values: readonly string[]): Condition[] {
  return values.length ? [{ [field]: { in: [...values] } }] : [];
}

/**
 * Load the validation neighborhood under the account lock. A parent deletion
 * must see children the caller never saw. Edits to one task should not fetch
 * the account's history. Incoming identifiers are data, never query structure.
 * A query whose every condition has an empty IN-list is skipped (F002 P3); the
 * category catalog and category tombstones come from `cache` when it holds them.
 */
export async function load(tx: Prisma.TransactionClient, account_id: string, { changes }: Group, cache: CategoryCache = {}): Promise<State> {
  const ids = (entity: Entity, deleted = false) => changes
    .filter(c => c.entity === entity && (!deleted || c.action === 'delete')).map(c => c.id);
  const refs = (field: string) => strings(changes.map(c => c.values?.[field]));
  const taskIds = ids('tasks');
  const seriesIds = ids('task_series');
  const deletedCategories = ids('categories', true);
  const deletedGoals = ids('goals', true);
  const find = async <T>(conditions: Condition[], query: (OR: Condition[]) => Promise<T[]>): Promise<T[]> =>
    conditions.length ? query(conditions) : [];

  const items = await find([...within('id', ids('task_checklist_items')), ...within('task_id', taskIds)],
    OR => tx.taskChecklistItem.findMany({ where: { account_id, OR } }));
  const templates = await find([...within('id', ids('series_checklist_items')), ...within('series_id', seriesIds)],
    OR => tx.seriesChecklistItem.findMany({ where: { account_id, OR } }));
  const links = await find([
    ...within('id', ids('list_items')), ...within('list_id', ids('lists')),
    ...within('linked_task_id', strings([...taskIds, ...refs('linked_task_id')])),
  ], OR => tx.listItem.findMany({ where: { account_id, OR } }));

  // Only fully specified series_link units can introduce a natural key.
  const occurrences = changes.flatMap(({ entity, values }) => {
    if (entity !== 'tasks' || typeof values?.series_id !== 'string' || typeof values.occurrence_date !== 'string') return [];
    const date = new Date(values.occurrence_date + 'T00:00:00.000Z');
    return Number.isFinite(date.getTime()) ? [{ series_id: values.series_id, occurrence_date: date }] : [];
  });
  const tasks = await find([
    ...within('id', strings([...taskIds, ...refs('task_id'), ...refs('linked_task_id'),
      ...items.map(i => i.task_id), ...links.map(i => i.linked_task_id)])),
    ...within('series_id', ids('task_series', true)), ...within('category_id', deletedCategories),
    ...within('goal_id', deletedGoals), ...occurrences,
  ], OR => tx.task.findMany({ where: { account_id, OR } }));

  const pieces = seriesIds.length ? await tx.taskSeries.findMany({
    where: { account_id, id: { in: seriesIds } }, select: { chain_id: true },
  }) : [];
  const series = await find([
    ...within('id', strings([...seriesIds, ...refs('series_id'), ...templates.map(i => i.series_id), ...tasks.map(t => t.series_id)])),
    ...within('category_id', deletedCategories),
    ...within('chain_id', strings([...refs('chain_id'), ...pieces.map(p => p.chain_id)])),
  ], OR => tx.taskSeries.findMany({ where: { account_id, OR } }));
  const goals = await find(within('id', strings([...ids('goals'), ...refs('goal_id'), ...tasks.map(t => t.goal_id)])),
    OR => tx.goal.findMany({ where: { account_id, OR } }));
  const lists = await find(within('id', strings([...ids('lists'), ...refs('list_id'), ...links.map(i => i.list_id)])),
    OR => tx.list.findMany({ where: { account_id, OR } }));
  // C4 and C6 need the whole catalog for deterministic fallback and suffixes.
  cache.categories ??= await tx.category.findMany({ where: { account_id } }) as StoredImage[];
  const select = { entity: true, id: true, reason: true, replaced_by: true } as const;
  cache.tombstones ??= await tx.tombstone.findMany({ where: { account_id, entity: 'categories' }, select }) as Tombstone[];
  const named = strings([...changes.map(c => c.id), ...refs('task_id'), ...refs('series_id'),
    ...refs('goal_id'), ...refs('linked_task_id'), ...refs('list_id')]);
  // F002 H3: the entity list (not `<> 'categories'`) makes every primary-key column an index
  // condition; a tombstone's entity is always a catalog entity.
  const markers = named.length ? await tx.tombstone.findMany({
    where: { account_id, entity: { in: MARKER_ENTITIES }, id: { in: named } }, select,
  }) as Tombstone[] : [];
  return {
    tasks: tasks.map(image), task_series: series.map(image),
    task_checklist_items: items.map(image), series_checklist_items: templates.map(image),
    lists: lists.map(image), list_items: links.map(image), goals: goals.map(image),
    categories: cache.categories.map(image), tombstones: [...cache.tombstones.map(t => ({ ...t })), ...markers],
  };
}
