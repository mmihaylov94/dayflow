// The per-account commit counter (P-76, SYNC_PROTOCOL §4). Every server writer of planner rows,
// and every flow that changes or removes an account, takes this lock last, after its advisory
// locks, so the lock order stays acyclic (V3-07 plan §2.2).
import { Prisma } from '../generated/prisma/client.js';

export interface AccountSyncState {
  accountId: string;
  lastRevision: bigint;
  dataGeneration: number;
  prunedThrough: bigint;
  purgeAt: Date | null;
}

type Tx = Prisma.TransactionClient;

interface Locked {
  account_id: string;
  last_revision: bigint;
  data_generation: number;
  pruned_through: bigint;
  purge_at: Date | null;
}

/** How long any statement of the rest of the transaction waits for a row lock (55P03 after). */
export const LOCK_TIMEOUT = '10s';

/** Prisma transaction options of every account-locking flow besides push (plan §2.2). */
export const ACCOUNT_TRANSACTION = { timeout: 30_000 } as const;

/** `SET LOCAL lock_timeout`: call before {@link lockAccount}; it lasts until commit or rollback. */
export async function limitLockWait(tx: Tx): Promise<void> {
  await tx.$executeRawUnsafe(`SET LOCAL lock_timeout = '${LOCK_TIMEOUT}'`);
}

/**
 * The account's highest planner or tombstone revision, 0 without any: the expression of the
 * V3-07 migration backfill. GREATEST ignores NULLs. `account` is the SQL naming the account ID.
 * Shared by {@link lockAccount} and {@link readAccountSync} so the two cannot drift.
 */
function highestRevision(account: Prisma.Sql): Prisma.Sql {
  return Prisma.sql`GREATEST(0,
      (SELECT max(revision) FROM categories WHERE account_id = ${account}),
      (SELECT max(revision) FROM goals WHERE account_id = ${account}),
      (SELECT max(revision) FROM task_series WHERE account_id = ${account}),
      (SELECT max(revision) FROM tasks WHERE account_id = ${account}),
      (SELECT max(revision) FROM task_checklist_items WHERE account_id = ${account}),
      (SELECT max(revision) FROM series_checklist_items WHERE account_id = ${account}),
      (SELECT max(revision) FROM lists WHERE account_id = ${account}),
      (SELECT max(revision) FROM list_items WHERE account_id = ${account}),
      (SELECT max(revision) FROM tombstones WHERE account_id = ${account}))`;
}

const ACCOUNT_ROW = Prisma.raw('a.id');

function state(row: Locked): AccountSyncState {
  return {
    accountId: row.account_id,
    lastRevision: BigInt(row.last_revision),
    dataGeneration: Number(row.data_generation),
    prunedThrough: BigInt(row.pruned_through),
    purgeAt: row.purge_at,
  };
}

/**
 * `account_sync` FOR UPDATE; inserts the row (last_revision = max existing planner revision) if
 * missing. Null only if the account does not exist. Last lock in any flow. `purge_at` is
 * returned, never filtered: each caller decides what a pending deletion means.
 */
export async function lockAccount(tx: Tx, accountId: string): Promise<AccountSyncState | null> {
  // The same expression as the migration backfill, so an account without planner rows starts at 0.
  await tx.$executeRaw`INSERT INTO account_sync (account_id, last_revision)
    SELECT a.id, ${highestRevision(ACCOUNT_ROW)}
    FROM accounts a WHERE a.id = ${accountId}::uuid
    ON CONFLICT (account_id) DO NOTHING`;
  // Lock only the counter row; the accounts row stays free for its own writers.
  const [row] = await tx.$queryRaw<Locked[]>`
    SELECT s.account_id::text AS account_id, s.last_revision, s.data_generation, s.pruned_through, a.purge_at
    FROM account_sync s JOIN accounts a ON a.id = s.account_id
    WHERE s.account_id = ${accountId}::uuid
    FOR UPDATE OF s`;
  if (!row) return null;
  return state(row);
}

/**
 * The account's sync state without a lock or a write (V3-08 sync reads): one plain SELECT, so a
 * READ ONLY transaction may call it. A missing `account_sync` row reads as the values
 * {@link lockAccount} would insert: the highest stored revision, data generation 1 and nothing
 * pruned. Null only if the account does not exist (for example after purge).
 */
export async function readAccountSync(tx: Tx, accountId: string): Promise<AccountSyncState | null> {
  const [row] = await tx.$queryRaw<Locked[]>`
    SELECT a.id::text AS account_id,
      COALESCE(s.last_revision, ${highestRevision(ACCOUNT_ROW)}) AS last_revision,
      COALESCE(s.data_generation, 1) AS data_generation,
      COALESCE(s.pruned_through, 0) AS pruned_through,
      a.purge_at
    FROM accounts a LEFT JOIN account_sync s ON s.account_id = a.id
    WHERE a.id = ${accountId}::uuid`;
  return row ? state(row) : null;
}

/**
 * Advances `last_revision` to `revision` (UPDATE … WHERE last_revision = revision - 1). Call
 * with {@link lockAccount} held, once per transaction that wrote planner rows. Throws if no row
 * matched, which means the caller computed the revision without holding the lock.
 */
export async function commitRevision(tx: Tx, accountId: string, revision: bigint, now: Date): Promise<void> {
  const updated = await tx.$executeRaw`UPDATE account_sync
    SET last_revision = ${revision}, updated_at = ${now}
    WHERE account_id = ${accountId}::uuid AND last_revision = ${revision - 1n}`;
  if (updated !== 1) throw new Error('The account revision moved without the account lock.');
}

/**
 * V3-09 replace (D-174): increments `data_generation` exactly once and returns the new value. Call
 * with {@link lockAccount} held, once per committed replace, whether or not rows were written.
 */
export async function bumpDataGeneration(tx: Tx, accountId: string, now: Date): Promise<number> {
  const [row] = await tx.$queryRaw<{ data_generation: number }[]>`UPDATE account_sync
    SET data_generation = data_generation + 1, updated_at = ${now}
    WHERE account_id = ${accountId}::uuid RETURNING data_generation`;
  if (!row) throw new Error('The account has no sync state.');
  return Number(row.data_generation);
}
