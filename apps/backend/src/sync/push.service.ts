import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { responseBody } from '../auth/contract.js';
import { Sessions } from '../auth/sessions.js';
import { Clock } from '../common/clock.js';
import { LOGGER } from '../common/logger.js';
import { ProblemException, type SyncBusyReason } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { commitRevision, limitLockWait, lockAccount } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { operations } from '../generated/api.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { Planner } from '../planner/planner.module.js';
import { type BatchKey, expired, findProcessed, type ProcessedBatch, requestHash, storeProcessed } from './idempotency.js';
import { Batch, type SyncResult, type WireChange } from './operations.js';
import { checkBatchSize, MAX_CHANGES, MAX_GROUP_CHANGES, MAX_INTENT_BYTES, requireAccountProtocol } from './protocol.js';

/** A push body that passed the contract schema and the envelope rules. */
export interface PushBody {
  deviceId: string;
  batchId: string;
  cursor: number;
  changes: WireChange[];
}

export interface PushRequest {
  authorization: string | undefined;
  /** The request's checked `Dayflow-Sync-Protocol`. */
  protocol: number;
  dataGeneration: number;
  body: PushBody;
  requestId: string;
}

type PushResponse = operations['syncPush']['responses'][200]['content']['application/json'];

const validResponse = responseBody('syncPush');

// Plan §2.1 step 3: the order of the checks inside the one transaction. The timeout is
// `syncTransactionTimeoutMs` (60 s in production, F002).
const MAX_WAIT_MS = 5_000;
/** The follow-up lookup after a timeout (F002 plan 028 §A4 item 2): a lock wait plus a short read. */
const FOLLOW_UP = { maxWait: MAX_WAIT_MS, timeout: 15_000 } as const;

function busy(reason: SyncBusyReason): ProblemException {
  return new ProblemException('sync_busy', undefined, undefined, { extensions: { reason }, headers: { 'Retry-After': '5' } });
}

@Injectable()
export class PushService {
  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    @Inject(LOGGER) private readonly logger: Logger,
    private readonly planner: Planner,
    private readonly sessions: Sessions,
    private readonly clock: Clock,
  ) {}

  /** Returns the exact response bytes: new ones, stored in the same transaction, or a replay. */
  async push(request: PushRequest): Promise<Buffer> {
    const begun = performance.now();
    const { authorization, protocol, dataGeneration, body, requestId } = request;
    const hash = requestHash(body);
    // F002 §A4 item 2: whether the callback ran (P2028 before it is maxWait) and, once
    // authenticated, the record key that the follow-up lookup reads.
    const progress: { started: boolean; key?: BatchKey } = { started: false };
    try {
      const outcome = await this.prisma.$transaction(async tx => {
        progress.started = true;
        await limitLockWait(tx);
        // Takes lockAccount itself; no advisory locks.
        const { accountId, installationId, account } = await this.sessions.authenticateForSync(tx, authorization);
        if (account.purgeAt) throw new ProblemException('account_deleted');
        requireAccountProtocol(protocol, account);
        if (body.deviceId !== installationId) throw new ProblemException('invalid', undefined, [{ field: 'deviceId', code: 'mismatch' }]);
        const reset = () => new ProblemException('resetRequired', undefined, undefined,
          { extensions: { dataGeneration: account.dataGeneration, accountId } });
        if (dataGeneration !== account.dataGeneration) throw reset();
        const cursor = BigInt(body.cursor);
        if (cursor < account.prunedThrough || cursor > account.lastRevision) throw reset();

        const now = this.clock.now();
        const key = { accountId, deviceId: installationId, batchId: body.batchId };
        progress.key = key;
        const processed = await findProcessed(tx, key);
        if (processed) {
          const bytes = this.replay(processed, hash, account.dataGeneration, now, reset);
          return { bytes, replay: true, revision: undefined, results: [] as SyncResult[] };
        }
        // F002 §A4 item 1: limits only after the lookup, so a stored batch always replays.
        // D-173: the test-only overrides are never read from the environment.
        const groupLimits = { maxGroupChanges: this.config.syncMaxGroupChanges ?? MAX_GROUP_CHANGES, maxIntentBytes: MAX_INTENT_BYTES };
        checkBatchSize(body.changes, this.config.syncMaxChanges ?? MAX_CHANGES, groupLimits);

        const revision = account.lastRevision + 1n;
        const batch = new Batch({
          tx, planner: this.planner, context: { accountId, deviceId: installationId, revision, now }, groupLimits,
          maxBatchWork: this.config.syncMaxBatchWork, checkAfterImages: this.config.syncCheckAfterImages === true,
          onDbFailure: failure => this.logger.error({ requestId, sqlState: failure.sqlState }, 'Sync operation rejected by the database'),
        });
        const results = await batch.run(body.changes);
        if (batch.wrote) await commitRevision(tx, accountId, revision, now);
        const finalRevision = batch.wrote ? revision : account.lastRevision;
        const response = validResponse({
          accountId, dataGeneration: account.dataGeneration, revision: Number(finalRevision),
          // The shapes are checked against the contract schema right here.
          results: results as unknown as PushResponse['results'],
        });
        // Serialize once; the stored bytes are the bytes sent.
        const bytes = Buffer.from(JSON.stringify(response), 'utf8');
        await storeProcessed(tx, {
          ...key, requestHash: hash, revision: batch.wrote ? revision : null, dataGeneration: account.dataGeneration,
          response: bytes, createdAt: now,
        });
        return { bytes, replay: false, revision: finalRevision, results, work: batch.workSpent };
      }, { maxWait: MAX_WAIT_MS, timeout: this.config.syncTransactionTimeoutMs });
      this.logger.info({
        requestId, replay: outcome.replay, ...summary(body.changes, outcome.results),
        ...(outcome.revision !== undefined && { revision: Number(outcome.revision) }),
        // The work budget's units (plan 028 §A3): the batch total and the costliest ordinary operation.
        ...(outcome.work !== undefined && { workUnits: outcome.work.units, maxOpUnits: outcome.work.maxOpUnits }),
        durationMs: Math.round(performance.now() - begun),
      }, 'Sync push');
      return outcome.bytes;
    } catch (error) {
      const durationMs = () => Math.round(performance.now() - begun);
      // A lock or statement wait, or maxWait (P2028 before the callback ran): rolled back, retry.
      const { started, key } = progress;
      if (isLockTimeout(error) || (isTransactionTimeout(error) && (!started || key === undefined))) {
        this.logger.warn({ requestId, reason: 'busy', durationMs: durationMs() }, 'Sync push waited too long for the account');
        throw busy('busy');
      }
      // The transaction ran out of time. Its commit may still have won the race with the timeout,
      // so look the record up under the account lock before answering.
      if (isTransactionTimeout(error) && key !== undefined) {
        const found = await this.followUp(key);
        if (found === 'failed') {
          this.logger.warn({ requestId, reason: 'busy', durationMs: durationMs() }, 'Sync push timed out; the follow-up lookup failed');
          throw busy('busy');
        }
        if (found === undefined) {
          this.logger.warn({ requestId, reason: 'timeout', durationMs: durationMs() }, 'Sync push timed out; nothing was committed');
          throw busy('timeout');
        }
        const bytes = this.replay(found.processed, hash, found.dataGeneration, this.clock.now(), () =>
          new ProblemException('resetRequired', undefined, undefined, { extensions: { dataGeneration: found.dataGeneration, accountId: key.accountId } }));
        this.logger.info({ requestId, replay: true, timedOut: true, durationMs: durationMs() }, 'Sync push');
        return bytes;
      }
      throw error;
    }
  }

  /**
   * A stored record answers only for the account's current generation (F002 §C fix 2), within
   * retention, and for the identical body; otherwise 409 or 422. Never reprocessed.
   */
  private replay(processed: ProcessedBatch, hash: Buffer, currentGeneration: number, now: Date, reset: () => ProblemException): Buffer {
    if (processed.dataGeneration !== currentGeneration) throw reset();
    // Past retention a record is never replayed or reprocessed.
    if (expired(processed.createdAt, now, this.config.syncRetentionDays)) throw reset();
    if (!processed.requestHash.equals(hash)) throw new ProblemException('idempotency_mismatch');
    return processed.response;
  }

  /**
   * After a P2028 timeout of a started batch: a new transaction waits for the account lock, so the
   * timed-out transaction has committed or rolled back, then reads the record. `undefined` means
   * nothing was committed; 'failed' means the outcome could not be determined.
   */
  private async followUp(key: BatchKey): Promise<{ processed: ProcessedBatch; dataGeneration: number } | undefined | 'failed'> {
    try {
      return await this.prisma.$transaction(async tx => {
        await limitLockWait(tx);
        const account = await lockAccount(tx, key.accountId);
        if (!account) return undefined;
        const processed = await findProcessed(tx, key);
        return processed ? { processed, dataGeneration: account.dataGeneration } : undefined;
      }, FOLLOW_UP);
    } catch {
      return 'failed';
    }
  }
}

/**
 * Prisma's transaction manager error (P2028): the transaction could not start within `maxWait`
 * or outlived `timeout`. It is thrown directly or as the cause of a client error.
 */
export function isTransactionTimeout(error: unknown): boolean {
  const seen = new Set<unknown>();
  let current: unknown = error;
  while (typeof current === 'object' && current !== null && !seen.has(current)) {
    seen.add(current);
    const { code, severity, cause } = current as { code?: unknown; severity?: unknown; cause?: unknown };
    // A PostgreSQL error carries `severity`; P2028 is Prisma's own code, never a SQLSTATE.
    if (code === 'P2028' && severity === undefined) return true;
    current = cause;
  }
  return false;
}

/** Counts only: never a value, field name or identifier of planner content. */
function summary(changes: readonly WireChange[], results: readonly SyncResult[]) {
  const statuses: Record<string, number> = {};
  for (const result of results) statuses[result.status] = (statuses[result.status] ?? 0) + 1;
  const groups = changes.filter(change => Object.hasOwn(change, 'groupId')).length;
  return { ops: changes.length - groups, groups, statuses };
}
