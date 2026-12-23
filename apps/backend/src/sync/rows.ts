// V3-08 sync reads (plan §2, rev 2 C2 and C5): account-scoped SQL over the eight planner tables and
// `tombstones`, run inside the caller's read transaction. Table names come only from the fixed
// list below; every value is a bound parameter. IDs compare in byte order through an explicit
// COLLATE "C" in every branch, because `goals`, `task_series`, `tasks`, `lists` and `tombstones`
// use the database's default collation.
import type { Entity, Tombstone } from '../planner/model.js';
import { image, type StoredImage } from '../planner/load.js';
import { Prisma } from '../generated/prisma/client.js';
import { compareIds, ENTITY_ORDER, ENTITY_WIRE, entityRank, type SyncRow, toEntity, toWireRow, toWireTombstone } from './wire.js';

type Tx = Prisma.TransactionClient;

/** The Prisma delegate of each planner table (the planner module's names). */
const DELEGATES: Readonly<Record<Entity, string>> = {
  categories: 'category', goals: 'goal', lists: 'list', task_series: 'taskSeries', tasks: 'task',
  task_checklist_items: 'taskChecklistItem', series_checklist_items: 'seriesChecklistItem', list_items: 'listItem',
};

const TABLES = Object.keys(DELEGATES) as Entity[];

interface Reader {
  findMany(options: { where: Record<string, unknown> }): Promise<StoredImage[]>;
}

function reader(tx: Tx, entity: Entity): Reader {
  return (tx as unknown as Record<string, Reader>)[DELEGATES[entity]] as Reader;
}

/** A fixed table name as SQL; never built from input. */
function table(name: Entity | 'tombstones'): Prisma.Sql {
  return Prisma.raw(`"${name}"`);
}

function account(accountId: string): Prisma.Sql {
  return Prisma.sql`${accountId}::uuid`;
}

/** Every revision branch: the eight planner tables and the tombstones. */
const SOURCES: readonly (Entity | 'tombstones')[] = [...TABLES, 'tombstones'];

// ---------------------------------------------------------------------------------------------
// Pull

/**
 * The `limit`-th smallest revision among the account's rows and tombstones in (`cursor`, `upTo`],
 * counting every row and tombstone, or undefined when there are fewer. Each branch is bounded by
 * `limit` and reads the (`account_id`, `revision`) index.
 */
export async function pageEndRevision(tx: Tx, accountId: string, cursor: bigint, upTo: bigint, limit: number): Promise<bigint | undefined> {
  const branches = SOURCES.map(source => Prisma.sql`(SELECT revision FROM ${table(source)}
    WHERE account_id = ${account(accountId)} AND revision > ${cursor} AND revision <= ${upTo}
    ORDER BY revision LIMIT ${limit})`);
  const [row] = await tx.$queryRaw<{ revision: bigint }[]>`
    SELECT r.revision FROM (${Prisma.join(branches, ' UNION ALL ')}) r ORDER BY r.revision OFFSET ${limit - 1} LIMIT 1`;
  return row ? BigInt(row.revision) : undefined;
}

/** Whether any row or tombstone of the account has a revision in (`from`, `upTo`]. */
export async function anyChangeAfter(tx: Tx, accountId: string, from: bigint, upTo: bigint): Promise<boolean> {
  const branches = SOURCES.map(source => Prisma.sql`EXISTS (SELECT 1 FROM ${table(source)}
    WHERE account_id = ${account(accountId)} AND revision > ${from} AND revision <= ${upTo})`);
  const [row] = await tx.$queryRaw<{ found: boolean }[]>`SELECT (${Prisma.join(branches, ' OR ')}) AS found`;
  return row?.found === true;
}

/**
 * Every row and tombstone of the account with a revision in (`cursor`, `end`], each key once at
 * its latest revision, ordered by (revision, entity order, ID in byte order). A table holds one row
 * per ID, so a key appears once per table; if a live row and a tombstone ever share a key (V3-07
 * never leaves both), the higher revision wins and the live row wins a tie.
 */
export async function changesBetween(tx: Tx, accountId: string, cursor: bigint, end: bigint): Promise<SyncRow[]> {
  const range = { gt: cursor, lte: end };
  const changes = new Map<string, SyncRow>();
  const keep = (row: SyncRow) => {
    const key = `${row.entity}/${row.id}`;
    const known = changes.get(key);
    if (!known || row.revision > known.revision || (row.revision === known.revision && 'values' in row)) changes.set(key, row);
  };
  for (const entity of TABLES) {
    const found = await reader(tx, entity).findMany({ where: { account_id: accountId, revision: range } });
    for (const row of found) keep(toWireRow({ entity, id: row.id, revision: BigInt(row['revision'] as bigint), values: image(row) }));
  }
  const markers = await tx.tombstone.findMany({ where: { account_id: accountId, revision: range } });
  for (const marker of markers) keep(toWireTombstone(storedTombstone(marker)));
  return [...changes.values()].sort((a, b) =>
    a.revision - b.revision || entityRank(a.entity) - entityRank(b.entity) || compareIds(a.id, b.id));
}

function storedTombstone(marker: { entity: string; id: string; reason: string; replaced_by: string | null; revision: bigint }) {
  return {
    entity: marker.entity as Entity, id: marker.id, reason: marker.reason as Tombstone['reason'],
    replaced_by: marker.replaced_by, revision: BigInt(marker.revision),
  };
}

// ---------------------------------------------------------------------------------------------
// Snapshot

/** One snapshot key: the live row's or the tombstone's revision, one entry per key. */
export interface KeyEntry {
  entity: Entity;
  id: string;
  revision: bigint;
  deleted: boolean;
  reason: Tombstone['reason'] | null;
  replacedBy: string | null;
}

/**
 * Up to `limit` keys of one entity after `afterId` (all of them without it), in byte order, live
 * rows and that entity's tombstones merged into one entry per key: the higher revision wins, the
 * live row a tie.
 */
export async function keysAfter(tx: Tx, accountId: string, entity: Entity, afterId: string | undefined, limit: number): Promise<KeyEntry[]> {
  const after = (column: Prisma.Sql) => afterId === undefined ? Prisma.empty : Prisma.sql`AND ${column} COLLATE "C" > ${afterId}`;
  const rows = await tx.$queryRaw<{ id: string; revision: bigint; deleted: boolean; reason: string | null; replaced_by: string | null }[]>`
    SELECT DISTINCT ON (k.id COLLATE "C") k.id, k.revision, k.deleted, k.reason, k.replaced_by FROM (
      SELECT id COLLATE "C" AS id, revision, false AS deleted, NULL::text AS reason, NULL::text AS replaced_by
        FROM ${table(entity)} WHERE account_id = ${account(accountId)} ${after(Prisma.raw('id'))}
      UNION ALL
      SELECT id COLLATE "C", revision, true, reason, replaced_by
        FROM tombstones WHERE account_id = ${account(accountId)} AND entity = ${entity} ${after(Prisma.raw('id'))}
    ) k
    ORDER BY k.id COLLATE "C", k.revision DESC, k.deleted
    LIMIT ${limit}`;
  return rows.map(row => ({
    entity, id: row.id, revision: BigInt(row.revision), deleted: row.deleted,
    reason: row.reason as Tombstone['reason'] | null, replacedBy: row.replaced_by,
  }));
}

/** The live rows of `ids` in wire form, keyed by ID. */
export async function liveRows(tx: Tx, accountId: string, entity: Entity, ids: readonly string[]): Promise<Map<string, SyncRow>> {
  if (!ids.length) return new Map();
  const found = await reader(tx, entity).findMany({ where: { account_id: accountId, id: { in: [...ids] } } });
  return new Map(found.map(row => [row.id, toWireRow({ entity, id: row.id, revision: BigInt(row['revision'] as bigint), values: image(row) })]));
}

/** A key entry that is a tombstone, in wire form. */
export function tombstoneOf(key: KeyEntry): SyncRow {
  return toWireTombstone({ entity: key.entity, id: key.id, reason: key.reason ?? 'deleted', replaced_by: key.replacedBy, revision: key.revision });
}

/** The planner entities in snapshot order. */
export const SNAPSHOT_ORDER: readonly Entity[] = ENTITY_ORDER.map(wire => toEntity(wire) as Entity);

/** The `after`/`next` token of a key: `<wire entity>:<id>`. */
export function keyToken(entity: Entity, id: string): string {
  return `${ENTITY_WIRE[entity]}:${id}`;
}
