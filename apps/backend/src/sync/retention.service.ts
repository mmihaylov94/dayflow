import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { Clock } from '../common/clock.js';
import { LOGGER } from '../common/logger.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { ACCOUNT_TRANSACTION, lockAccount } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { Prisma, PrismaClient } from '../generated/prisma/client.js';
import { isTransactionTimeout } from './push.service.js';

// V3-08 plan §4 (rev 2 C6): the retention job for tombstones and processed sync batches.
//
// D-174: a `sync_processed_ops` record with a revision is removed only in a transaction that sets
// `pruned_through` to at least that revision; a record without a revision committed nothing. A
// committed batch's revision is above its cursor, so an identical retry after removal meets
// `cursor < pruned_through` and gets 409 before the idempotency lookup, never re-execution. A
// record past retention that still exists keeps answering 409 through the push's expiry check.

type Tx = Prisma.TransactionClient;

/** Items per transaction (choice 16); a revision is never split, so a chunk can hold more. */
export const RETENTION_CHUNK = 1000;
/** How long one account's chunk waits for the account lock (choice 22); a busy account is skipped. */
export const RETENTION_LOCK_TIMEOUT_MS = 1000;
/** Accounts read per discovery page. */
const DISCOVERY_PAGE = 100;
const DAY = 86_400_000;

export interface RetentionRunOptions {
  /** The time the cutoff is computed from; the injected Clock by default. */
  now?: Date;
  /** Test only: runs inside each chunk's transaction just before it commits. */
  beforeCommit?: () => Promise<void>;
}

export interface RetentionRunResult {
  /** Accounts from which something was removed. */
  accounts: number;
  tombstones: number;
  processedOps: number;
  /** Accounts skipped because their lock was busy or a transaction ran out of time. */
  skipped: number;
}

interface ChunkResult {
  tombstones: number;
  processedOps: number;
}

@Injectable()
export class RetentionService {
  private stopping = false;

  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    @Inject(LOGGER) private readonly logger: Logger,
    private readonly clock: Clock,
  ) {}

  /** Asks a running {@link run} to stop after its current chunk (shutdown). */
  stop(): void {
    this.stopping = true;
  }

  /**
   * One pass over every account with an item older than the cutoff (`now` − SYNC_RETENTION_DAYS;
   * strictly older is expired, the boundary itself is kept, as `idempotency.expired`). Safe to
   * repeat and to interrupt: every chunk is one transaction under the account lock. Rejects when a
   * chunk fails for any other reason than a busy lock or a timeout; that chunk rolled back.
   */
  async run(options: RetentionRunOptions = {}): Promise<RetentionRunResult> {
    const begun = performance.now();
    const now = options.now ?? this.clock.now();
    const cutoff = new Date(now.getTime() - this.config.syncRetentionDays * DAY);
    const totals: RetentionRunResult = { accounts: 0, tombstones: 0, processedOps: 0, skipped: 0 };
    let after: string | undefined;
    for (;;) {
      const page = await this.discover(cutoff, after);
      for (const accountId of page) {
        if (this.stopping) break;
        const removed = await this.pruneAccount(accountId, cutoff, options);
        if (removed === 'skipped') {
          totals.skipped++;
          continue;
        }
        if (removed.tombstones + removed.processedOps > 0) totals.accounts++;
        totals.tombstones += removed.tombstones;
        totals.processedOps += removed.processedOps;
      }
      if (this.stopping || page.length < DISCOVERY_PAGE) break;
      after = page[page.length - 1];
    }
    // Counts only: never an account ID (choice 19).
    this.logger.info({ ...totals, durationMs: Math.round(performance.now() - begun) }, 'Sync retention');
    return totals;
  }

  /**
   * Accounts with an expired tombstone or processed op, keyset-paged by account ID, without a
   * lock. Every writer creates the `account_sync` row through `lockAccount`, so an account
   * without one has nothing to prune.
   */
  private async discover(cutoff: Date, after: string | undefined): Promise<string[]> {
    const rows = await this.prisma.$queryRaw<{ id: string }[]>`
      SELECT s.account_id::text AS id FROM account_sync s
      WHERE (${after ?? null}::uuid IS NULL OR s.account_id > ${after ?? null}::uuid)
        AND (EXISTS (SELECT 1 FROM tombstones t WHERE t.account_id = s.account_id AND t.deleted_at < ${cutoff})
          OR EXISTS (SELECT 1 FROM sync_processed_ops o WHERE o.account_id = s.account_id AND o.created_at < ${cutoff}))
      ORDER BY s.account_id LIMIT ${DISCOVERY_PAGE}`;
    return rows.map(row => row.id);
  }

  /** Chunks until one removes nothing; 'skipped' when the account's lock stayed busy. */
  private async pruneAccount(accountId: string, cutoff: Date, options: RetentionRunOptions): Promise<ChunkResult | 'skipped'> {
    const total: ChunkResult = { tombstones: 0, processedOps: 0 };
    while (!this.stopping) {
      let removed: ChunkResult | null;
      try {
        removed = await this.prisma.$transaction(tx => this.chunk(tx, accountId, cutoff, options), { ...ACCOUNT_TRANSACTION, maxWait: 5_000 });
      } catch (error) {
        const reason = isLockTimeout(error) ? 'lock_timeout' : isTransactionTimeout(error) ? 'transaction_timeout' : undefined;
        if (!reason) throw error;
        // Never an account ID: the account is retried on the next run.
        this.logger.warn({ reason }, 'Sync retention skipped a busy account');
        return 'skipped';
      }
      if (removed === null) break;
      total.tombstones += removed.tombstones;
      total.processedOps += removed.processedOps;
      if (removed.tombstones + removed.processedOps === 0) break;
    }
    return total;
  }

  /**
   * One chunk under the account lock (the only and so the last lock): null when the account is
   * gone (purged meanwhile). Deletes only from `tombstones` and `sync_processed_ops` and raises only
   * `pruned_through`; live planner rows, `last_revision` and `updated_at` are never touched.
   */
  private async chunk(tx: Tx, accountId: string, cutoff: Date, options: RetentionRunOptions): Promise<ChunkResult | null> {
    const lockMs = this.config.syncRetentionLockTimeoutMs ?? RETENTION_LOCK_TIMEOUT_MS;
    const size = this.config.syncRetentionChunk ?? RETENTION_CHUNK;
    if (!Number.isSafeInteger(lockMs) || lockMs < 1 || !Number.isSafeInteger(size) || size < 1) {
      throw new RangeError('The retention chunk and lock timeout must be positive integers.');
    }
    await tx.$executeRawUnsafe(`SET LOCAL lock_timeout = '${lockMs}ms'`);
    const account = await lockAccount(tx, accountId);
    if (!account) return null;
    const { lastRevision, prunedThrough } = account;

    // The time-monotone cap (choice 17): pruned_through never passes an item that is not yet expired.
    const [capRow] = await tx.$queryRaw<{ low: bigint | null }[]>`
      SELECT LEAST(
        (SELECT min(revision) FROM tombstones WHERE account_id = ${accountId}::uuid AND deleted_at >= ${cutoff}),
        (SELECT min(revision) FROM sync_processed_ops
          WHERE account_id = ${accountId}::uuid AND created_at >= ${cutoff} AND revision IS NOT NULL)) AS low`;
    const low = capRow?.low;
    const cap = low === null || low === undefined ? lastRevision : BigInt(low) - 1n;

    // The chunk's end: the size-th smallest candidate revision above pruned_through and at most
    // the cap, else the largest candidate. Everything at that revision goes, so none is split.
    let end = prunedThrough;
    if (cap > prunedThrough) {
      const [row] = await tx.$queryRaw<{ revision: bigint | null }[]>`
        WITH candidates AS (
          (SELECT revision FROM tombstones
            WHERE account_id = ${accountId}::uuid AND deleted_at < ${cutoff} AND revision > ${prunedThrough} AND revision <= ${cap}
            ORDER BY revision LIMIT ${size})
          UNION ALL
          (SELECT revision FROM sync_processed_ops
            WHERE account_id = ${accountId}::uuid AND created_at < ${cutoff} AND revision > ${prunedThrough} AND revision <= ${cap}
            ORDER BY revision LIMIT ${size}))
        SELECT COALESCE(
          (SELECT revision FROM candidates ORDER BY revision OFFSET ${size - 1} LIMIT 1),
          (SELECT max(revision) FROM candidates)) AS revision`;
      if (row?.revision !== null && row?.revision !== undefined) end = BigInt(row.revision);
    }

    // Expired items up to the end. Items at or below the old pruned_through need no advance.
    const tombstones = await tx.$executeRaw`DELETE FROM tombstones
      WHERE account_id = ${accountId}::uuid AND deleted_at < ${cutoff} AND revision <= ${end}`;
    const committed = await tx.$executeRaw`DELETE FROM sync_processed_ops
      WHERE account_id = ${accountId}::uuid AND created_at < ${cutoff} AND revision IS NOT NULL AND revision <= ${end}`;
    // A record without a revision committed nothing, so it protects nothing.
    const empty = await tx.$executeRaw`DELETE FROM sync_processed_ops
      WHERE (account_id, device_id, batch_id) IN (
        SELECT account_id, device_id, batch_id FROM sync_processed_ops
        WHERE account_id = ${accountId}::uuid AND created_at < ${cutoff} AND revision IS NULL
        LIMIT ${size})`;
    if (end > prunedThrough) {
      await tx.$executeRaw`UPDATE account_sync SET pruned_through = GREATEST(pruned_through, ${end})
        WHERE account_id = ${accountId}::uuid`;
    }
    await options.beforeCommit?.();
    return { tombstones, processedOps: committed + empty };
  }
}
