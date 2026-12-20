import { Inject, Injectable, Module } from '@nestjs/common';
import { isDeepStrictEqual } from 'node:util';

import { PRISMA_CLIENT } from '../database/prisma.js';
import type { Prisma, PrismaClient } from '../generated/prisma/client.js';
import { evaluate, type Entity, type Group, type Result, type Row, type State, type Tombstone } from './domain.js';
import { load, toStorage } from './load.js';

/** Supplied by a trusted caller. Revision allocation belongs to sync. */
export interface WriteContext {
  accountId: string;
  deviceId: string;
  revision: bigint;
}

type Tx = Prisma.TransactionClient;
type Selection = { account_id: string; id: { in: string[] } };
type Data = ReturnType<typeof toStorage>;

// The domain catalog validates the scalar shape before this boundary. Only
// these delegates and scalar operations are reachable. No nested writes.
interface Table {
  createMany(options: { data: Data[] }): Promise<unknown>;
  updateMany(options: { where: Selection; data: Data }): Promise<unknown>;
  deleteMany(options: { where: Selection }): Promise<unknown>;
}

// Parent inserts first, parent deletes last.
function tables(tx: Tx) {
  return {
    categories: tx.category, goals: tx.goal, lists: tx.list, task_series: tx.taskSeries,
    tasks: tx.task, task_checklist_items: tx.taskChecklistItem,
    series_checklist_items: tx.seriesChecklistItem, list_items: tx.listItem,
  } satisfies Record<Entity, unknown>;
}

function byId(rows: Row[]) {
  return new Map(rows.map(row => [row.id, row]));
}

async function store(tx: Tx, context: WriteContext, before: State, after: State) {
  const account_id = context.accountId;
  const stamp = { revision: context.revision, origin_device_id: context.deviceId, updated_at: new Date() };
  const delegates = tables(tx);
  const entities = Object.keys(delegates) as Entity[];
  const removals = new Map<Table, string[]>();

  // Vacate changed unique slots before assigning them. This also handles a
  // group moving a link to a new item before deleting its former owner.
  const nextCategory = byId(after.categories);
  const oldNames = new Set(before.categories.map(row => row.name_key));
  const desired = new Set(after.categories.map(row => row.name_key));
  for (const row of before.categories) {
    if (row.name_key === nextCategory.get(row.id)?.name_key || !desired.has(row.name_key)) continue;
    // A rename or deletion can release a name claimed elsewhere in this group.
    let temporary = '#' + row.id;
    while (oldNames.has(temporary) || desired.has(temporary)) temporary += '#';
    oldNames.add(temporary);
    await tx.category.update({
      where: { account_id_id: { account_id, id: row.id } }, data: { name_key: temporary },
    });
  }
  const nextTasks = byId(after.tasks);
  const moved = before.tasks.filter(t => t.series_id && (t.series_id !== nextTasks.get(t.id)?.series_id ||
    t.occurrence_date !== nextTasks.get(t.id)?.occurrence_date));
  if (moved.length) await tx.task.updateMany({
    where: { account_id, id: { in: moved.map(t => t.id) } }, data: { series_id: null, occurrence_date: null },
  });
  const nextLinks = byId(after.list_items);
  const unlinked = before.list_items.filter(i => i.linked_task_id && i.linked_task_id !== nextLinks.get(i.id)?.linked_task_id);
  if (unlinked.length) await tx.listItem.updateMany({
    where: { account_id, id: { in: unlinked.map(i => i.id) } }, data: { linked_task_id: null },
  });

  for (const entity of entities) {
    const table = delegates[entity] as unknown as Table;
    const previous = byId(before[entity]);
    const created: Data[] = [];
    // One scoped update per distinct change, including reassignment of every
    // unseen task on category/goal deletion. Never rewrite unrelated fields.
    const updates = new Map<string, { ids: string[]; data: Data }>();
    for (const row of after[entity]) {
      const old = previous.get(row.id);
      previous.delete(row.id);
      if (!old) {
        created.push({ ...toStorage(row), account_id, ...stamp });
        continue;
      }
      const fields = Object.keys(row).filter(k => old[k] !== row[k]);
      if (!fields.length) continue;
      // Restore both parts of any composite slot vacated above, even if
      // only the date or only the series changed.
      if (entity === 'tasks' && old.series_id && (fields.includes('series_id') || fields.includes('occurrence_date'))) {
        fields.push('series_id', 'occurrence_date');
      }
      const patch = Object.fromEntries(fields.map(k => [k, row[k] ?? null]));
      const key = JSON.stringify(patch);
      const batch = updates.get(key);
      if (batch) batch.ids.push(row.id);
      else updates.set(key, { ids: [row.id], data: { ...toStorage(patch), ...stamp } });
    }
    if (created.length) await table.createMany({ data: created });
    for (const { ids, data } of updates.values()) {
      await table.updateMany({ where: { account_id, id: { in: ids } }, data });
    }
    if (previous.size) removals.set(table, [...previous.keys()]);
  }
  for (const [table, ids] of [...removals].reverse()) {
    await table.deleteMany({ where: { account_id, id: { in: ids } } });
  }

  const key = (t: Tombstone) => t.entity + '/' + t.id;
  const previous = new Map(before.tombstones.map(t => [key(t), t]));
  for (const t of after.tombstones) {
    const old = previous.get(key(t));
    previous.delete(key(t));
    if (isDeepStrictEqual(old, t)) continue;
    const identity = { account_id, entity: t.entity, id: t.id };
    const data = { reason: t.reason, replaced_by: t.replaced_by, revision: stamp.revision, deleted_at: stamp.updated_at };
    await tx.tombstone.upsert({
      where: { account_id_entity_id: identity }, create: { ...identity, ...data }, update: data,
    });
  }
  for (const { entity, id } of previous.values()) {
    await tx.tombstone.delete({ where: { account_id_entity_id: { account_id, entity, id } } });
  }
}

@Injectable()
export class Planner {
  constructor(@Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient) {}

  /** One already-merged operation or atomic group. No public controller. */
  async apply(context: WriteContext, group: Group): Promise<Result | { ok: false; code: 'account_unavailable' }> {
    return this.prisma.$transaction(async tx => {
      // Serialize even the first category of an empty account. A purge or
      // grace-period transition must acquire this same row before changing it.
      const locked = await tx.$queryRaw<{ id: string }[]>`SELECT id FROM accounts
        WHERE id = ${context.accountId}::uuid AND purge_at IS NULL FOR UPDATE`;
      if (!locked.length) return { ok: false as const, code: 'account_unavailable' as const };
      const before = await load(tx, context.accountId, group);
      const result = evaluate(before, group);
      if (result.ok) await store(tx, context, before, result.after);
      return result;
    });
  }
}

@Module({ providers: [Planner], exports: [Planner] })
export class PlannerModule {}
