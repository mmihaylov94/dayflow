// The deterministic lock seam of the V3-07 concurrency scenarios (plan §6, F13). A test holds
// `SELECT ... FROM account_sync WHERE account_id = $1 FOR UPDATE` on its own connection, starts the
// writer under test, and polls pg_stat_activity / pg_blocking_pids until that writer is blocked by
// the holder's backend. Ordering is proved by the lock, never by a sleep.
import assert from 'node:assert/strict';

import { Client } from 'pg';

import { schemaIdentifier } from './database-target.js';

const POLL_MS = 20;
const DEADLINE_MS = 30_000;

async function connect(url: string, schema: string): Promise<Client> {
  const client = new Client({ connectionString: url });
  client.on('error', () => undefined);
  await client.connect();
  await client.query(`SET search_path TO ${schemaIdentifier(schema)}`);
  return client;
}

/** A second connection that only observes pg_stat_activity. */
export interface Observer {
  /**
   * Backend PIDs whose blocking chain reaches `holderPid`: waiters of the holder's lock and, transitively,
   * those queued behind them (a second row-lock waiter waits on the first waiter's tuple lock, so
   * pg_blocking_pids names the first waiter, not the holder).
   */
  blockedBy(holderPid: number): Promise<number[]>;
  close(): Promise<void>;
}

export async function openObserver(url: string, schema: string): Promise<Observer> {
  const client = await connect(url, schema);
  return {
    async blockedBy(holderPid) {
      const { rows } = await client.query<{ pid: number }>(
        `WITH RECURSIVE chain(pid) AS (
           SELECT pid FROM pg_stat_activity
           WHERE datname = current_database() AND pid <> pg_backend_pid() AND $1::int = ANY (pg_blocking_pids(pid))
           UNION
           SELECT a.pid FROM pg_stat_activity a JOIN chain c ON c.pid = ANY (pg_blocking_pids(a.pid))
           WHERE a.datname = current_database() AND a.pid <> pg_backend_pid()
         ) SELECT pid FROM chain`,
        [holderPid],
      );
      return rows.map((row) => row.pid);
    },
    close: () => client.end(),
  };
}

/** Polls until at least `count` backends are blocked by the holder; fails after 30 seconds. */
export async function waitForBlocked(observer: Observer, holderPid: number, count: number): Promise<number[]> {
  const deadline = Date.now() + DEADLINE_MS;
  for (;;) {
    const blocked = await observer.blockedBy(holderPid);
    if (blocked.length >= count) return blocked;
    assert.ok(Date.now() < deadline, `expected ${count} backend(s) blocked by the account lock, saw ${blocked.length}`);
    await new Promise((resolve) => setTimeout(resolve, POLL_MS));
  }
}

export interface LockHolder {
  readonly pid: number;
  /** Commits and releases the lock. Safe to call twice. */
  release(): Promise<void>;
}

/** Takes the account's `account_sync` row FOR UPDATE on its own connection (the row must exist). */
export async function holdAccountLock(url: string, schema: string, accountId: string): Promise<LockHolder> {
  const client = await connect(url, schema);
  await client.query('BEGIN');
  const { rows } = await client.query<{ pid: number }>('SELECT pg_backend_pid() AS pid');
  const locked = await client.query('SELECT 1 FROM account_sync WHERE account_id = $1::uuid FOR UPDATE', [accountId]);
  assert.equal(locked.rowCount, 1, 'the account has no account_sync row to hold');
  let released = false;
  return {
    pid: rows[0]?.pid ?? 0,
    async release() {
      if (released) return;
      released = true;
      try {
        await client.query('COMMIT');
      } finally {
        await client.end();
      }
    },
  };
}

/** Tracks whether a promise has settled, without awaiting it. */
export function track<T>(promise: Promise<T>): { promise: Promise<T>; settled(): boolean } {
  let done = false;
  const wrapped = promise.finally(() => {
    done = true;
  });
  wrapped.catch(() => undefined);
  return { promise: wrapped, settled: () => done };
}

export interface SessionLocker {
  readonly pid: number;
  /** Starts `SELECT ... FROM account_sync FOR UPDATE` without waiting for it. */
  queueForAccount(accountId: string): Promise<void>;
  /** Commits (after the queued lock was granted) and closes. */
  commit(): Promise<void>;
}

/**
 * Plays the account-deletion request after its session renewal: a transaction that holds the session
 * row FOR NO KEY UPDATE and then waits for `account_sync` (V3-07 review M4).
 */
export async function lockSessionThenQueue(url: string, schema: string, installationId: string): Promise<SessionLocker> {
  const client = await connect(url, schema);
  await client.query('BEGIN');
  const { rows } = await client.query<{ pid: number }>('SELECT pg_backend_pid() AS pid');
  const locked = await client.query('SELECT 1 FROM sessions WHERE installation_id = $1::uuid FOR NO KEY UPDATE', [installationId]);
  assert.equal(locked.rowCount, 1, 'the session row to lock does not exist');
  let queued: Promise<unknown> | undefined;
  return {
    pid: rows[0]?.pid ?? 0,
    async queueForAccount(accountId) {
      queued = client.query('SELECT 1 FROM account_sync WHERE account_id = $1::uuid FOR UPDATE', [accountId]);
      queued.catch(() => undefined);
    },
    async commit() {
      try {
        assert.ok(queued, 'nothing was queued');
        await queued;
        await client.query('COMMIT');
      } finally {
        await client.end();
      }
    },
  };
}
