import { Inject, Injectable, Module } from '@nestjs/common';
import { isDeepStrictEqual } from 'node:util';

import { Clock } from '../common/clock.js';
import { commitRevision, lockAccount } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { Prisma, PrismaClient } from '../generated/prisma/client.js';
import {
  evaluate, type Entity, type EvaluateOptions, type Group, type Result, type Row, type State, type Tombstone,
} from './domain.js';
import { type CategoryCache, type ChildLoading, image, load, toStorage, type StoredImage } from './load.js';

/** Supplied by a trusted caller: the authenticated account and the writing installation. */
export interface ApplyContext {
  accountId: string;
  deviceId: string;
}

/**
 * The caller holds `lockAccount` and allocated `revision` (last_revision + 1). `now` is the server
 * time of the write, read once from the injected Clock (V3-08 C1): it stamps `updated_at` and
 * tombstone `deleted_at`, which the retention job compares with its cutoff.
 */
export interface WriteContext extends ApplyContext {
  revision: bigint;
  now: Date;
}

/** A row or tombstone that a write created, changed or removed. */
export interface Written {
  entity: Entity;
  id: string;
  kind: 'row' | 'tombstone';
}

/**
 * What a write left behind (F002 P1): every written live row with the revision of the write, and
 * every written tombstone that exists afterwards. A written ref in neither list no longer exists.
 */
export interface AfterImages {
  rows: StoredRow[];
  tombstones: StoredTombstone[];
}

export interface Applied {
  result: Result;
  written: Written[];
  /**
   * The work of this call for the batch budget (F002 plan 028 §A3): rows loaded into the
   * validation neighbourhood (tombstones included) plus refs written, without the category
   * catalog. Counted from the loaded state, so a cached read counts the same as a database read.
   */
  cost: number;
  /**
   * The category catalog in the loaded state: categories plus category tombstones. Every call
   * loads it whole (C4, C6) from the per-transaction cache, so the batch charges it once (D-173 F1).
   */
  catalog: number;
  /** The after-images of `written` (empty when nothing was written). */
  images: AfterImages;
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

/** Rows and tombstones in a loaded neighbourhood. */
export function loadedRows(state: State): number {
  return (Object.keys(state) as (keyof State)[]).reduce((sum, key) => sum + state[key].length, 0);
}

/** The category catalog of a loaded neighbourhood: categories plus category tombstones. */
export function catalogRows(state: State): number {
  return state.categories.length + state.tombstones.filter(t => t.entity === 'categories').length;
}

/** The after-images of `written` from the evaluated `after` state, stamped with `revision`. */
export function afterImages(after: State, written: readonly Written[], revision: bigint): AfterImages {
  const rows: StoredRow[] = [];
  const tombstones: StoredTombstone[] = [];
  const seen = new Set<string>();
  const live = new Map<Entity, Map<unknown, Row>>();
  const markers = new Map(after.tombstones.map(t => [`${t.entity}/${t.id}`, t]));
  for (const { entity, id, kind } of written) {
    const key = `${kind}/${entity}/${id}`;
    if (seen.has(key)) continue;
    seen.add(key);
    if (kind === 'row') {
      let index = live.get(entity);
      if (!index) live.set(entity, index = byId(after[entity]));
      const row = index.get(id);
      if (row) rows.push({ entity, id, revision, values: { ...row } });
    } else {
      const marker = markers.get(`${entity}/${id}`);
      // The stored shape exactly, as Planner.snapshot reads it back.
      if (marker) tombstones.push({ entity: marker.entity, id: marker.id, reason: marker.reason, replaced_by: marker.replaced_by ?? null, revision });
    }
  }
  return { rows, tombstones };
}

/** Splits `items` into slices of at most `size` (V3-09 C8); unbounded without a size. */
function slices<T>(items: readonly T[], size: number | undefined): T[][] {
  if (!items.length) return [];
  if (size === undefined || items.length <= size) return [[...items]];
  const result: T[][] = [];
  for (let start = 0; start < items.length; start += size) result.push(items.slice(start, start + size));
  return result;
}

/**
 * Writes the difference between `before` and `after`; returns what it wrote. `chunkSize` (V3-09
 * C8, migration initial and replace) caps the rows or IDs of every statement; push passes none.
 */
async function store(tx: Tx, context: WriteContext, before: State, after: State, chunkSize?: number): Promise<Written[]> {
  const account_id = context.accountId;
  const written: Written[] = [];
  const stamp = { revision: context.revision, origin_device_id: context.deviceId, updated_at: context.now };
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
  for (const part of slices(moved.map(t => t.id), chunkSize)) await tx.task.updateMany({
    where: { account_id, id: { in: part } }, data: { series_id: null, occurrence_date: null },
  });
  const nextLinks = byId(after.list_items);
  const unlinked = before.list_items.filter(i => i.linked_task_id && i.linked_task_id !== nextLinks.get(i.id)?.linked_task_id);
  for (const part of slices(unlinked.map(i => i.id), chunkSize)) await tx.listItem.updateMany({
    where: { account_id, id: { in: part } }, data: { linked_task_id: null },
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
    for (const part of slices(created, chunkSize)) await table.createMany({ data: part });
    for (const { ids, data } of updates.values()) {
      for (const part of slices(ids, chunkSize)) await table.updateMany({ where: { account_id, id: { in: part } }, data });
    }
    if (previous.size) removals.set(table, [...previous.keys()]);
    for (const id of previous.keys()) written.push({ entity, id, kind: 'row' });
  }
  for (const [table, ids] of [...removals].reverse()) {
    for (const part of slices(ids, chunkSize)) await table.deleteMany({ where: { account_id, id: { in: part } } });
  }

  // F002 P5: every new or changed tombstone in one statement, every cleared one in another.
  const key = (t: Tombstone) => t.entity + '/' + t.id;
  const previous = new Map(before.tombstones.map(t => [key(t), t]));
  const upserts: Tombstone[] = [];
  for (const t of after.tombstones) {
    const old = previous.get(key(t));
    previous.delete(key(t));
    if (isDeepStrictEqual(old, t)) continue;
    written.push({ entity: t.entity, id: t.id, kind: 'tombstone' });
    upserts.push(t);
  }
  for (const part of slices(upserts, chunkSize)) {
    await tx.$executeRaw`
      INSERT INTO tombstones (account_id, entity, id, reason, replaced_by, revision, deleted_at)
      SELECT ${account_id}::uuid, t.entity, t.id, t.reason, t.replaced_by, ${stamp.revision}, ${stamp.updated_at}
      FROM unnest(${part.map(t => t.entity)}::text[], ${part.map(t => t.id)}::text[],
        ${part.map(t => t.reason)}::text[], ${part.map(t => t.replaced_by ?? null)}::text[]) AS t(entity, id, reason, replaced_by)
      ON CONFLICT (account_id, entity, id) DO UPDATE SET reason = EXCLUDED.reason, replaced_by = EXCLUDED.replaced_by,
        revision = EXCLUDED.revision, deleted_at = EXCLUDED.deleted_at`;
  }
  const cleared = [...previous.values()];
  for (const part of slices(cleared, chunkSize)) {
    await tx.tombstone.deleteMany({ where: { account_id, OR: part.map(({ entity, id }) => ({ entity, id })) } });
  }
  for (const { entity, id } of cleared) written.push({ entity, id, kind: 'tombstone' });
  return written;
}

@Injectable()
export class Planner {
  /** F002 P2: the category catalog of each open transaction, dropped on any category write. */
  private readonly categories = new WeakMap<Tx, CategoryCache>();

  // The Clock default keeps `new Planner(prisma)` in tests working; Nest injects the global Clock.
  constructor(@Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient, private readonly clock: Clock = new Clock()) {}

  /** Drops the cached category catalog of `tx`; call after rolling back a savepoint that wrote. */
  forgetCategories(tx: Tx): void {
    this.categories.delete(tx);
  }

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
      const now = this.clock.now();
      const { result, written } = await this.applyIn(tx, { ...context, revision, now }, group);
      if (!written.length) return result;
      await commitRevision(tx, context.accountId, revision, now);
      return { ...result, revision };
    });
  }

  /**
   * Caller holds lockAccount. No transaction, no lock. Writes only when result.ok.
   * `children` (RH1): `all`, the default and what {@link apply} uses, reads every child of every
   * named task, series and list; sync passes `needed`, which reads a parent's children only when
   * its change can affect a rule that reads them (load.ts `needsFamily`). Children that are not
   * read are neither evaluated, written nor charged, and `result.current` then omits them.
   */
  async applyIn(tx: Tx, context: WriteContext, group: Group, options?: EvaluateOptions, children: ChildLoading = 'all'): Promise<Applied> {
    let cache = this.categories.get(tx);
    if (!cache) this.categories.set(tx, cache = {});
    const before = await load(tx, context.accountId, group, cache, children);
    const result = evaluate(before, group, options);
    let written: Written[] = [];
    if (result.ok) {
      try {
        written = await store(tx, context, before, result.after);
      } catch (error) {
        // Partly written: the caller rolls back, and the catalog may be stale either way.
        this.forgetCategories(tx);
        throw error;
      }
      if (written.some(w => w.entity === 'categories')) this.forgetCategories(tx);
    }
    const images = result.ok && written.length ? afterImages(result.after, written, context.revision) : { rows: [], tombstones: [] };
    const catalog = catalogRows(before);
    return { result, written, cost: loadedRows(before) - catalog + written.length, catalog, images };
  }

  /**
   * V3-09 migration initial and replace: writes the whole difference between `before` (the
   * account as loaded under the lock) and `after` with at most `chunkSize` rows or IDs per
   * statement. The caller holds lockAccount and validated `after`; nothing is evaluated here.
   */
  async writeState(tx: Tx, context: WriteContext, before: State, after: State, options: { chunkSize?: number } = {}): Promise<Written[]> {
    try {
      return await store(tx, context, before, after, options.chunkSize);
    } finally {
      this.forgetCategories(tx);
    }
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

  /**
   * The family of the named series for a whole-series delete (F002 decision 7, plan 028 §B): their
   * template checklist items, their live occurrences (`series_id` in `seriesIds`) and the checklist
   * items of those occurrences, each in a stable order.
   */
  async seriesFamily(tx: Tx, accountId: string, seriesIds: readonly string[]):
    Promise<{ templates: StoredRow[]; occurrences: StoredRow[]; items: StoredRow[] }> {
    const ids = unique(seriesIds);
    if (!ids.length) return { templates: [], occurrences: [], items: [] };
    const templates = await tx.seriesChecklistItem.findMany({
      where: { account_id: accountId, series_id: { in: ids } }, orderBy: [{ series_id: 'asc' }, { sort_key: 'asc' }, { id: 'asc' }],
    });
    const occurrences = await tx.task.findMany({
      where: { account_id: accountId, series_id: { in: ids } }, orderBy: [{ series_id: 'asc' }, { occurrence_date: 'asc' }, { id: 'asc' }],
    });
    const items = occurrences.length ? await tx.taskChecklistItem.findMany({
      where: { account_id: accountId, task_id: { in: occurrences.map(task => task.id) } },
      orderBy: [{ task_id: 'asc' }, { sort_key: 'asc' }, { id: 'asc' }],
    }) : [];
    return {
      templates: templates.map(row => stored('series_checklist_items', row)),
      occurrences: occurrences.map(row => stored('tasks', row)),
      items: items.map(row => stored('task_checklist_items', row)),
    };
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
