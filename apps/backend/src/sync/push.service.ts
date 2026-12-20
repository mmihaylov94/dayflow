import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { responseBody } from '../auth/contract.js';
import { Sessions } from '../auth/sessions.js';
import { Clock } from '../common/clock.js';
import { LOGGER } from '../common/logger.js';
import { ProblemException } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { commitRevision } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { operations } from '../generated/api.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { Planner } from '../planner/planner.module.js';
import { expired, findProcessed, requestHash, storeProcessed } from './idempotency.js';
import { Batch, type SyncResult, type WireChange } from './operations.js';

/** A push body that passed the contract schema and the envelope rules. */
export interface PushBody {
  deviceId: string;
  batchId: string;
  cursor: number;
  changes: WireChange[];
}

export interface PushRequest {
  authorization: string | undefined;
  dataGeneration: number;
  body: PushBody;
  requestId: string;
}

type PushResponse = operations['syncPush']['responses'][200]['content']['application/json'];

const validResponse = responseBody('syncPush');

// Plan §2.1 step 3: the order of the checks inside the one transaction.
const TRANSACTION = { maxWait: 5_000, timeout: 60_000 } as const;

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
    const started = performance.now();
    const { authorization, dataGeneration, body, requestId } = request;
    const hash = requestHash(body);
    try {
      const outcome = await this.prisma.$transaction(async tx => {
        await tx.$executeRawUnsafe(`SET LOCAL lock_timeout = '10s'`);
        // Takes lockAccount itself; no advisory locks.
        const { accountId, installationId, account } = await this.sessions.authenticateForSync(tx, authorization);
        if (account.purgeAt) throw new ProblemException('account_deleted');
        if (body.deviceId !== installationId) throw new ProblemException('invalid', undefined, [{ field: 'deviceId', code: 'mismatch' }]);
        const reset = () => new ProblemException('resetRequired', undefined, undefined,
          { extensions: { dataGeneration: account.dataGeneration, accountId } });
        if (dataGeneration !== account.dataGeneration) throw reset();
        const cursor = BigInt(body.cursor);
        if (cursor < account.prunedThrough || cursor > account.lastRevision) throw reset();

        const now = this.clock.now();
        const key = { accountId, deviceId: installationId, batchId: body.batchId };
        const processed = await findProcessed(tx, key);
        if (processed) {
          // Past retention a record is never replayed or reprocessed.
          if (expired(processed.createdAt, now, this.config.syncRetentionDays)) throw reset();
          if (!processed.requestHash.equals(hash)) throw new ProblemException('idempotency_mismatch');
          return { bytes: processed.response, replay: true, revision: undefined, results: [] as SyncResult[] };
        }

        const revision = account.lastRevision + 1n;
        const batch = new Batch({
          tx, planner: this.planner, context: { accountId, deviceId: installationId, revision },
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
        return { bytes, replay: false, revision: finalRevision, results };
      }, TRANSACTION);
      this.logger.info({
        requestId, replay: outcome.replay, ...summary(body.changes, outcome.results),
        ...(outcome.revision !== undefined && { revision: Number(outcome.revision) }),
        durationMs: Math.round(performance.now() - started),
      }, 'Sync push');
      return outcome.bytes;
    } catch (error) {
      // A lock wait, or the transaction's maxWait or timeout (P2028): Prisma has rolled the whole
      // batch back, so no record exists and the device retries the same batch.
      if (isLockTimeout(error) || isTransactionTimeout(error)) {
        this.logger.warn({ requestId, durationMs: Math.round(performance.now() - started) }, 'Sync push waited too long for the account');
        throw new ProblemException('sync_busy', undefined, undefined, { headers: { 'Retry-After': '5' } });
      }
      throw error;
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
