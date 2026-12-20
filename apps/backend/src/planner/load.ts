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

function strings(values: unknown[]): string[] {
  return [...new Set(values.filter((v): v is string => typeof v === 'string'))];
}

/**
 * Load the validation neighborhood under the account lock. A parent deletion
 * must see children the caller never saw. Edits to one task should not fetch
 * the account's history. Incoming identifiers are data, never query structure.
 */
export async function load(tx: Prisma.TransactionClient, account_id: string, { changes }: Group): Promise<State> {
  const ids = (entity: Entity, deleted = false) => changes
    .filter(c => c.entity === entity && (!deleted || c.action === 'delete')).map(c => c.id);
  const refs = (field: string) => strings(changes.map(c => c.values?.[field]));
  const taskIds = ids('tasks');
  const seriesIds = ids('task_series');
  const deletedCategories = ids('categories', true);
  const deletedGoals = ids('goals', true);

  const items = await tx.taskChecklistItem.findMany({ where: { account_id, OR: [
    { id: { in: ids('task_checklist_items') } }, { task_id: { in: taskIds } },
  ] } });
  const templates = await tx.seriesChecklistItem.findMany({ where: { account_id, OR: [
    { id: { in: ids('series_checklist_items') } }, { series_id: { in: seriesIds } },
  ] } });
  const links = await tx.listItem.findMany({ where: { account_id, OR: [
    { id: { in: ids('list_items') } }, { list_id: { in: ids('lists') } },
    { linked_task_id: { in: [...taskIds, ...refs('linked_task_id')] } },
  ] } });

  // Only fully specified series_link units can introduce a natural key.
  const occurrences = changes.flatMap(({ entity, values }) => {
    if (entity !== 'tasks' || typeof values?.series_id !== 'string' || typeof values.occurrence_date !== 'string') return [];
    const date = new Date(values.occurrence_date + 'T00:00:00.000Z');
    return Number.isFinite(date.getTime()) ? [{ series_id: values.series_id, occurrence_date: date }] : [];
  });
  const tasks = await tx.task.findMany({ where: { account_id, OR: [
    { id: { in: strings([...taskIds, ...refs('task_id'), ...refs('linked_task_id'),
      ...items.map(i => i.task_id), ...links.map(i => i.linked_task_id)]) } },
    { series_id: { in: ids('task_series', true) } }, { category_id: { in: deletedCategories } },
    { goal_id: { in: deletedGoals } }, ...occurrences,
  ] } });

  const pieces = seriesIds.length ? await tx.taskSeries.findMany({
    where: { account_id, id: { in: seriesIds } }, select: { chain_id: true },
  }) : [];
  const series = await tx.taskSeries.findMany({ where: { account_id, OR: [
    { id: { in: strings([...seriesIds, ...refs('series_id'), ...templates.map(i => i.series_id), ...tasks.map(t => t.series_id)]) } },
    { category_id: { in: deletedCategories } },
    { chain_id: { in: [...refs('chain_id'), ...pieces.map(p => p.chain_id)] } },
  ] } });
  const goals = await tx.goal.findMany({ where: { account_id,
    id: { in: strings([...ids('goals'), ...refs('goal_id'), ...tasks.map(t => t.goal_id)]) },
  } });
  const lists = await tx.list.findMany({ where: { account_id,
    id: { in: strings([...ids('lists'), ...refs('list_id'), ...links.map(i => i.list_id)]) },
  } });
  // C4 and C6 need the whole catalog for deterministic fallback and suffixes.
  const categories = await tx.category.findMany({ where: { account_id } });
  const tombstones = await tx.tombstone.findMany({
    where: { account_id, OR: [
      { entity: 'categories' },
      { id: { in: strings([...changes.map(c => c.id), ...refs('task_id'), ...refs('series_id'),
        ...refs('goal_id'), ...refs('linked_task_id'), ...refs('list_id')]) } },
    ] },
    select: { entity: true, id: true, reason: true, replaced_by: true },
  });
  return {
    tasks: tasks.map(image), task_series: series.map(image),
    task_checklist_items: items.map(image), series_checklist_items: templates.map(image),
    lists: lists.map(image), list_items: links.map(image), goals: goals.map(image),
    categories: categories.map(image), tombstones: tombstones as Tombstone[],
  };
}
