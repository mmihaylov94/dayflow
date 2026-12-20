import { Inject, Injectable, Module } from '@nestjs/common';
import { isDeepStrictEqual } from 'node:util';

import { commitRevision, lockAccount } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { Prisma, PrismaClient } from '../generated/prisma/client.js';
import {
  evaluate, type Entity, type EvaluateOptions, type Group, type Result, type Row, type State, type Tombstone,
} from './domain.js';
import { image, load, toStorage, type StoredImage } from './load.js';

/** Supplied by a trusted caller: the authenticated account and the writing installation. */
export interface ApplyContext {
  accountId: string;
  deviceId: string;
}

/** The caller holds `lockAccount` and allocated `revision` (last_revision + 1). */
export interface WriteContext extends ApplyContext {
  revision: bigint;
}

/** A row or tombstone that a write created, changed or removed. */
export interface Written {
  entity: Entity;
  id: string;
  kind: 'row' | 'tombstone';
}

export interface Applied {
  result: Result;
  written: Written[];
}

/** A live row with its stored revision. `values` holds every column but the bookkeeping ones. */
export interface StoredRow {
  entity: Entity;
  id: string;
  revision: bigint;
  values: Row;
}

export interface StoredTombstone extends Tombstone {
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

// Account-scoped reads for sync. Incoming identifiers are data, never query structure.
interface Reader {
  findMany(options: { where: Record<string, unknown>; orderBy?: Record<string, 'asc'>[] }): Promise<StoredImage[]>;
}

// Parent inserts first, parent deletes last.
function tables(tx: Tx) {
  return {
    categories: tx.category, goals: tx.goal, lists: tx.list, task_series: tx.taskSeries,
    tasks: tx.task, task_checklist_items: tx.taskChecklistItem,
    series_checklist_items: tx.seriesChecklistItem, list_items: tx.listItem,
  } satisfies Record<Entity, unknown>;
}

function readers(tx: Tx): Record<Entity, Reader> {
  return tables(tx) as unknown as Record<Entity, Reader>;
}

function stored(entity: Entity, row: StoredImage): StoredRow {
  return { entity, id: row.id, revision: BigInt(row.revision as bigint), values: image(row) };
}

function unique(values: Iterable<string>): string[] {
  return [...new Set(values)];
}

const CHILDREN = {
  tasks: ['task_checklist_items', 'task_id'],
  task_series: ['series_checklist_items', 'series_id'],
  lists: ['list_items', 'list_id'],
} as const satisfies Record<string, readonly [Entity, string]>;

function byId(rows: Row[]) {
  return new Map(rows.map(row => [row.id, row]));
}

/** Writes the difference between `before` and `after`; returns what it wrote. */
async function store(tx: Tx, context: WriteContext, before: State, after: State): Promise<Written[]> {
  const account_id = context.accountId;
  const written: Written[] = [];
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
        written.push({ entity, id: row.id, kind: 'row' });
        continue;
      }
      const fields = Object.keys(row).filter(k => old[k] !== row[k]);
      if (!fields.length) continue;
      written.push({ entity, id: row.id, kind: 'row' });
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
    for (const id of previous.keys()) written.push({ entity, id, kind: 'row' });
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
    written.push({ entity: t.entity, id: t.id, kind: 'tombstone' });
    const identity = { account_id, entity: t.entity, id: t.id };
    const data = { reason: t.reason, replaced_by: t.replaced_by, revision: stamp.revision, deleted_at: stamp.updated_at };
    await tx.tombstone.upsert({
      where: { account_id_entity_id: identity }, create: { ...identity, ...data }, update: data,
    });
  }
  for (const { entity, id } of previous.values()) {
    await tx.tombstone.delete({ where: { account_id_entity_id: { account_id, entity, id } } });
    written.push({ entity, id, kind: 'tombstone' });
  }
  return written;
}

@Injectable()
export class Planner {
  constructor(@Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient) {}

  /**
   * One already-merged operation or atomic group in its own transaction: lockAccount, allocate
   * last_revision + 1, applyIn, and commit the revision only if something was written.
   * No public controller; sync uses applyIn inside its batch transaction.
   */
  async apply(context: ApplyContext, group: Group):
    Promise<(Result & { revision?: bigint }) | { ok: false; code: 'account_unavailable' }> {
    return this.prisma.$transaction(async tx => {
      // Serialize even the first category of an empty account. Deletion, cancellation
      // and purge take this same lock before changing the account.
      const account = await lockAccount(tx, context.accountId);
      if (!account || account.purgeAt) return { ok: false as const, code: 'account_unavailable' as const };
      const revision = account.lastRevision + 1n;
      const { result, written } = await this.applyIn(tx, { ...context, revision }, group);
      if (!written.length) return result;
      await commitRevision(tx, context.accountId, revision, new Date());
      return { ...result, revision };
    });
  }

  /** Caller holds lockAccount. No transaction, no lock. Writes only when result.ok. */
  async applyIn(tx: Tx, context: WriteContext, group: Group, options?: EvaluateOptions): Promise<Applied> {
    const before = await load(tx, context.accountId, group);
    const result = evaluate(before, group, options);
    const written = result.ok ? await store(tx, context, before, result.after) : [];
    return { result, written };
  }

  /** Live rows and tombstones of `refs`, with their stored revisions. */
  async snapshot(tx: Tx, accountId: string, refs: ReadonlyArray<{ entity: Entity; id: string }>):
    Promise<{ rows: StoredRow[]; tombstones: StoredTombstone[] }> {
    const delegates = readers(tx);
    const wanted = new Map<Entity, Set<string>>();
    for (const { entity, id } of refs) {
      if (!Object.hasOwn(delegates, entity)) continue;
      const ids = wanted.get(entity) ?? new Set<string>();
      ids.add(id);
      wanted.set(entity, ids);
    }
    const rows: StoredRow[] = [];
    for (const [entity, ids] of wanted) {
      const found = await delegates[entity].findMany({ where: { account_id: accountId, id: { in: [...ids] } } });
      rows.push(...found.map(row => stored(entity, row)));
    }
    const markers = wanted.size ? await tx.tombstone.findMany({
      where: { account_id: accountId, OR: [...wanted].map(([entity, ids]) => ({ entity, id: { in: [...ids] } })) },
    }) : [];
    const tombstones = markers.map(t => ({
      entity: t.entity as Entity, id: t.id, reason: t.reason as Tombstone['reason'], replaced_by: t.replaced_by,
      revision: t.revision,
    }));
    return { rows, tombstones };
  }

  /** The live children of a task (checklist items), a series (its items) or a list (its items). */
  async liveChildren(tx: Tx, accountId: string, parent: { entity: 'tasks' | 'task_series' | 'lists'; id: string }):
    Promise<StoredRow[]> {
    const [entity, field] = CHILDREN[parent.entity];
    const found = await readers(tx)[entity].findMany({
      where: { account_id: accountId, [field]: parent.id }, orderBy: [{ sort_key: 'asc' }, { id: 'asc' }],
    });
    return found.map(row => stored(entity, row));
  }

  /** The chain of each series in `seriesIds`, and the highest piece revision of every named chain. */
  async chains(tx: Tx, accountId: string, input: { seriesIds: string[]; chainIds: string[] }):
    Promise<{ chainOf: Map<string, string>; latest: Map<string, bigint> }> {
    const chainOf = new Map<string, string>();
    if (input.seriesIds.length) {
      const pieces = await tx.taskSeries.findMany({
        where: { account_id: accountId, id: { in: unique(input.seriesIds) } }, select: { id: true, chain_id: true },
      });
      for (const piece of pieces) chainOf.set(piece.id, piece.chain_id);
    }
    const named = unique([...chainOf.values(), ...input.chainIds]);
    const latest = new Map<string, bigint>();
    if (named.length) {
      const pieces = await tx.taskSeries.findMany({
        where: { account_id: accountId, chain_id: { in: named } }, select: { chain_id: true, revision: true },
      });
      for (const { chain_id, revision } of pieces) {
        const known = latest.get(chain_id);
        if (known === undefined || revision > known) latest.set(chain_id, revision);
      }
    }
    return { chainOf, latest };
  }

  /** The pieces of the named chains and their tasks. */
  async chain(tx: Tx, accountId: string, chainIds: string[]): Promise<StoredRow[]> {
    if (!chainIds.length) return [];
    const pieces = await tx.taskSeries.findMany({
      where: { account_id: accountId, chain_id: { in: unique(chainIds) } }, orderBy: [{ start_date: 'asc' }, { id: 'asc' }],
    });
    const tasks = pieces.length ? await tx.task.findMany({
      where: { account_id: accountId, series_id: { in: pieces.map(p => p.id) } },
      orderBy: [{ occurrence_date: 'asc' }, { id: 'asc' }],
    }) : [];
    return [...pieces.map(row => stored('task_series', row)), ...tasks.map(row => stored('tasks', row))];
  }

  /** The live task holding (series, occurrence date), if any (T6). */
  async occurrenceOwner(tx: Tx, accountId: string, seriesId: string, occurrenceDate: string): Promise<StoredRow | undefined> {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(occurrenceDate)) return undefined;
    const date = new Date(occurrenceDate + 'T00:00:00.000Z');
    if (!Number.isFinite(date.getTime())) return undefined;
    const task = await tx.task.findFirst({ where: { account_id: accountId, series_id: seriesId, occurrence_date: date } });
    return task ? stored('tasks', task) : undefined;
  }
}

@Module({ providers: [Planner], exports: [Planner] })
export class PlannerModule {}
