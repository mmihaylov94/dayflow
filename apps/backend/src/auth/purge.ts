import type { Clock } from '../common/clock.js';
import type { AppConfig } from '../config/config.js';
import { ACCOUNT_TRANSACTION, limitLockWait, lockAccount } from '../database/account-lock.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { keyedDigest, lockEmail } from './storage.js';

/**
 * Each account is an independent transaction. Interrupted runs resume at the next due row.
 * An account whose sync lock stays busy is left for the next run (plan §2.2).
 */
export async function purgeDue(prisma: PrismaClient, clock: Clock, config: Pick<AppConfig, 'authSecret'>): Promise<number> {
  let total = 0;
  const cutoff = clock.now();
  const deferred: string[] = [];
  for (;;) {
    const due = await prisma.account.findMany({
      where: { purgeAt: { lte: cutoff }, id: { notIn: deferred } },
      select: { id: true, email: true },
      orderBy: [{ purgeAt: 'asc' }, { id: 'asc' }],
      take: 100,
    });
    for (const { id, email } of due) {
      if (!email) throw new Error('Pending deletion has no account email.');
      try {
        total += await prisma.$transaction(async (tx) => {
          await lockEmail(tx, email);
          await limitLockWait(tx);
          await lockAccount(tx, id);
          const account = await tx.account.findUnique({ where: { id } });
          if (!account?.purgeAt || account.purgeAt > cutoff || account.email !== email) return 0;
          const emailKey = keyedDigest(config.authSecret, 'email', email);
          await tx.emailChallenge.deleteMany({ where: { emailKey } });
          const keys = ['sign-in', 'change', 'link', 'deletion'].map((purpose) => keyedDigest(config.authSecret, purpose, email));
          await tx.authLimit.deleteMany({ where: { key: { in: keys } } });
          // Cascades include credentials, devices, revocation markers, cancellation proofs,
          // planner rows and the sync state.
          await tx.account.delete({ where: { id } });
          return 1;
        }, ACCOUNT_TRANSACTION);
      } catch (error) {
        if (!isLockTimeout(error)) throw error;
        deferred.push(id);
        console.warn(JSON.stringify({ event: 'account_purge_deferred', reason: 'sync_busy' }));
      }
    }
    if (due.length < 100) return total;
  }
}
