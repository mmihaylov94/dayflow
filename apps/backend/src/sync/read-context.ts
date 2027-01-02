import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { type SessionRenewal, Sessions } from '../auth/sessions.js';
import { LOGGER } from '../common/logger.js';
import { ProblemException } from '../common/problem.js';
import type { AccountSyncState } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import { Prisma, type PrismaClient } from '../generated/prisma/client.js';
import { requireAccountProtocol } from './protocol.js';
import { isTransactionTimeout } from './push.service.js';

// V3-08 plan §2 "Read transactions and AC-BE8". Each pull or snapshot page is one REPEATABLE READ,
// READ ONLY transaction that takes no lock: every writer holds `account_sync` FOR UPDATE until it
// commits, so commit order is revision order, and a snapshot that sees `last_revision = L` sees every
// row of every revision up to L and none above it. Reads never block pushes and pushes never block
// reads.

type Tx = Prisma.TransactionClient;

/** Read limits (choice 10): 5 s to start, 30 s in total; either answers 503 `sync_busy` `busy`. */
export const READ_TRANSACTION = {
  isolationLevel: Prisma.TransactionIsolationLevel.RepeatableRead,
  maxWait: 5_000,
  timeout: 30_000,
} as const;

/** What a read sees: its transaction and the authenticated account's sync state, one snapshot. */
export interface ReadScope {
  tx: Tx;
  accountId: string;
  account: AccountSyncState;
  /** 409 `resetRequired` with the account's `dataGeneration` and `accountId` (D-175). */
  reset(): ProblemException;
}

export interface ReadRequest {
  authorization: string | undefined;
  /** The request's checked `Dayflow-Sync-Protocol`. */
  protocol: number;
  /** The device's `Dayflow-Data-Generation`; undefined only on a first snapshot page without it. */
  dataGeneration: number | undefined;
  requestId: string;
}

export function resetRequired(account: AccountSyncState): ProblemException {
  return new ProblemException('resetRequired', undefined, undefined,
    { extensions: { dataGeneration: account.dataGeneration, accountId: account.accountId } });
}

function busy(): ProblemException {
  return new ProblemException('sync_busy', undefined, undefined, { extensions: { reason: 'busy' }, headers: { 'Retry-After': '5' } });
}

@Injectable()
export class SyncReads {
  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(LOGGER) private readonly logger: Logger,
    private readonly sessions: Sessions,
  ) {}

  /**
   * Runs `body` in the read transaction after authenticating the session, then checking the
   * account's minimum protocol and the data generation (when sent). The session's daily renewal
   * runs afterwards in its own transaction, only after a successful read, and never fails the read.
   */
  async read<T>(request: ReadRequest, body: (scope: ReadScope) => Promise<T>): Promise<T> {
    let renewal: SessionRenewal | undefined;
    let result: T;
    try {
      result = await this.prisma.$transaction(async tx => {
        // The first statement after BEGIN and the isolation level (a test checks both with SHOW).
        await tx.$executeRawUnsafe('SET TRANSACTION READ ONLY');
        const auth = await this.sessions.authenticateForSyncRead(tx, request.authorization);
        requireAccountProtocol(request.protocol, auth.account);
        renewal = auth.renewal;
        const reset = () => resetRequired(auth.account);
        if (request.dataGeneration !== undefined && request.dataGeneration !== auth.account.dataGeneration) throw reset();
        return body({ tx, accountId: auth.accountId, account: auth.account, reset });
      }, READ_TRANSACTION);
    } catch (error) {
      if (isTransactionTimeout(error) || isLockTimeout(error)) {
        this.logger.warn({ requestId: request.requestId, reason: 'busy' }, 'Sync read could not complete in time');
        throw busy();
      }
      throw error;
    }
    if (renewal) await this.renew(renewal, request.requestId);
    return result;
  }

  private async renew(renewal: SessionRenewal, requestId: string): Promise<void> {
    try {
      await this.sessions.renewForSync(this.prisma, renewal);
    } catch (error) {
      // Never an identifier, token digest or message: only the error's class name.
      this.logger.warn({ requestId, error: error instanceof Error ? error.name : 'unknown' }, 'Sync read session renewal skipped');
    }
  }
}
