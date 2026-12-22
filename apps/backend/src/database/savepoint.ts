// One savepoint per sync operation or group (SYNC_PROTOCOL §6, V3-07 plan §2.3): a deterministic
// database rejection of one operation rolls back only that operation; anything else aborts the
// whole batch.
import type { Prisma } from '../generated/prisma/client.js';

/** A deterministic, per-operation database rejection. */
export interface DbFailure {
  sqlState: string;
  constraint?: string;
  code: 'natural_key_conflict' | 'invariant_conflict' | 'invalid';
}

/** The (account, series, occurrence date) key of tasks (P-77, T6). */
const NATURAL_KEY = 'tasks_account_id_series_id_occurrence_date_key';
const NATURAL_KEY_FIELDS = 'account_id,series_id,occurrence_date';
const SQLSTATE = /^[0-9A-Z]{5}$/;

interface PgDetails {
  sqlState: string;
  constraint?: string;
  fields?: string[];
}

function record(value: unknown): Record<string, unknown> | undefined {
  return typeof value === 'object' && value !== null ? (value as Record<string, unknown>) : undefined;
}

function strings(value: unknown): string[] | undefined {
  return Array.isArray(value) && value.every((v) => typeof v === 'string') ? value : undefined;
}

/**
 * The SQLSTATE behind a Prisma error, through the driver adapter. Prisma 7 wraps a
 * `DriverAdapterError` (name `DriverAdapterError`, `cause` = `{ kind, originalCode,
 * originalMessage, constraint? }`) in `PrismaClientKnownRequestError.meta.driverAdapterError`
 * (P2002, P2003, P2011, … for model queries, P2010 for raw queries, P2039 for other SQLSTATEs);
 * a `pg` error carries the SQLSTATE in `code` with `severity`. Walks `meta` and `cause` links.
 */
function pgDetails(error: unknown): PgDetails | undefined {
  const seen = new Set<unknown>();
  const queue: unknown[] = [error];
  while (queue.length) {
    const current = record(queue.shift());
    if (!current || seen.has(current)) continue;
    seen.add(current);
    const meta = record(current['meta']);
    const cause = record(current['cause']);
    // The DriverAdapterError's cause: the mapped driver error.
    if (current['name'] === 'DriverAdapterError' && cause && typeof cause['originalCode'] === 'string') {
      const sqlState = cause['originalCode'];
      if (SQLSTATE.test(sqlState)) {
        const constraint = record(cause['constraint']);
        const message = typeof cause['originalMessage'] === 'string' ? cause['originalMessage'] : '';
        return {
          sqlState,
          constraint: typeof constraint?.['index'] === 'string'
            ? constraint['index']
            : /constraint "([^"]+)"/.exec(message)?.[1],
          fields: strings(constraint?.['fields']),
        };
      }
    }
    // A node-postgres DatabaseError reached directly.
    if (typeof current['code'] === 'string' && SQLSTATE.test(current['code']) && typeof current['severity'] === 'string') {
      return { sqlState: current['code'], constraint: typeof current['constraint'] === 'string' ? current['constraint'] : undefined };
    }
    queue.push(meta?.['driverAdapterError'], current['cause']);
  }
  return undefined;
}

/** Deterministic rejections only (class 23 and 22); `undefined` for anything else. */
export function classifyDbError(error: unknown): DbFailure | undefined {
  const details = pgDetails(error);
  if (!details) return undefined;
  const { sqlState, constraint, fields } = details;
  const failure = (code: DbFailure['code']): DbFailure => (constraint === undefined ? { sqlState, code } : { sqlState, constraint, code });
  if (sqlState === '23505' && (constraint === NATURAL_KEY || fields?.join(',') === NATURAL_KEY_FIELDS)) {
    return failure('natural_key_conflict');
  }
  if (sqlState.startsWith('23')) return failure('invariant_conflict');
  if (sqlState.startsWith('22')) return failure('invalid');
  return undefined;
}

/** A lock wait (55P03, `lock_timeout`) or statement timeout (57014) inside the transaction. */
export function isLockTimeout(error: unknown): boolean {
  const sqlState = pgDetails(error)?.sqlState;
  return sqlState === '55P03' || sqlState === '57014';
}

/**
 * Runs `body` inside `SAVEPOINT sp_<index>`. `keep: false` rolls the savepoint back and still
 * answers `ok: true`; a classified database error rolls it back and answers `ok: false`; any
 * other error is rethrown and the caller's whole transaction fails.
 */
export async function withSavepoint<T>(
  tx: Prisma.TransactionClient,
  index: number,
  body: () => Promise<{ keep: boolean; value: T }>,
): Promise<{ ok: true; value: T } | { ok: false; failure: DbFailure }> {
  // The name is built from a loop counter, never from input.
  if (!Number.isSafeInteger(index) || index < 0) throw new RangeError('The savepoint index must be a non-negative integer.');
  const name = `sp_${index}`;
  await tx.$executeRawUnsafe(`SAVEPOINT ${name}`);
  let outcome: { keep: boolean; value: T };
  try {
    outcome = await body();
  } catch (error) {
    const failure = classifyDbError(error);
    if (!failure) throw error;
    await tx.$executeRawUnsafe(`ROLLBACK TO SAVEPOINT ${name}`);
    await tx.$executeRawUnsafe(`RELEASE SAVEPOINT ${name}`);
    return { ok: false, failure };
  }
  if (!outcome.keep) await tx.$executeRawUnsafe(`ROLLBACK TO SAVEPOINT ${name}`);
  await tx.$executeRawUnsafe(`RELEASE SAVEPOINT ${name}`);
  return { ok: true, value: outcome.value };
}
