import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { Clock } from '../common/clock.js';
import { LOGGER } from '../common/logger.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { lockAccount } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { PrismaClient } from '../generated/prisma/client.js';

/** The cleanup job's lock wait per account; a busy account is skipped until the next run. */
export const CLEANUP_LOCK_TIMEOUT_MS = 1000;
const DAY = 86_400_000;

export interface CleanupResult {
  /** Open sessions past `expires_at` marked `expired` (their chunks deleted). */
  expired: number;
  /** Ended sessions removed after `SYNC_RETENTION_DAYS`. */
  removed: number;
  /** Accounts skipped because another writer held the account lock. */
  skipped: number;
}

/**
 * V3-09 plan §2.7 and revision 2 (C6): the migration staging cleanup. For each account with an open
 * session past `expires_at`, or an ended session older than the retention period, one transaction
 * under the account lock (its only lock, 1 s wait) marks the expired sessions, deletes their chunks
 * and removes the old ended sessions. Committed `replace` sessions are never removed: the row keeps
 * answering for its restore ID. Logs carry counts and the error class only.
 */
@Injectable()
export class MigrationCleanupService {
  private stopping = false;

  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    @Inject(LOGGER) private readonly logger: Logger,
    private readonly clock: Clock,
  ) {}

  stop(): void {
    this.stopping = true;
  }

  async run(options: { now?: Date } = {}): Promise<CleanupResult> {
    this.stopping = false;
    const now = options.now ?? this.clock.now();
    const horizon = new Date(now.getTime() - this.config.syncRetentionDays * DAY);
    const accounts = await this.prisma.$queryRaw<{ account_id: string }[]>`
      SELECT DISTINCT account_id::text AS account_id FROM migration_uploads
      WHERE (state = 'open' AND expires_at <= ${now})
         OR (state <> 'open' AND ended_at < ${horizon} AND NOT (state = 'committed' AND mode = 'replace'))
      ORDER BY account_id`;
    const result: CleanupResult = { expired: 0, removed: 0, skipped: 0 };
    const wait = this.config.migrationCleanupLockTimeoutMs ?? CLEANUP_LOCK_TIMEOUT_MS;
    for (const { account_id: accountId } of accounts) {
      if (this.stopping) break;
      try {
        const counts = await this.prisma.$transaction(async tx => {
          await tx.$executeRawUnsafe(`SET LOCAL lock_timeout = '${wait}ms'`);
          if (!await lockAccount(tx, accountId)) return { expired: 0, removed: 0 };
          const expired = await tx.$queryRaw<{ id: string }[]>`
            UPDATE migration_uploads SET state = 'expired', ended_at = ${now}
            WHERE account_id = ${accountId}::uuid AND state = 'open' AND expires_at <= ${now} RETURNING id::text AS id`;
          if (expired.length) await tx.$executeRaw`DELETE FROM migration_upload_chunks WHERE upload_id = ANY(${expired.map(e => e.id)}::uuid[])`;
          const removed = await tx.$executeRaw`DELETE FROM migration_uploads
            WHERE account_id = ${accountId}::uuid AND state <> 'open' AND ended_at < ${horizon} AND NOT (state = 'committed' AND mode = 'replace')`;
          return { expired: expired.length, removed };
        }, { maxWait: 5_000, timeout: 30_000 });
        result.expired += counts.expired;
        result.removed += counts.removed;
      } catch (error) {
        if (!isLockTimeout(error)) throw error;
        result.skipped += 1;
      }
    }
    this.logger.info({ job: 'migration-cleanup', ...result }, 'Migration staging cleanup');
    return result;
  }
}
