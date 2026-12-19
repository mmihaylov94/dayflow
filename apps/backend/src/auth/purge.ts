import type { Clock } from '../common/clock.js';
import type { AppConfig } from '../config/config.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { keyedDigest, lockEmail } from './storage.js';

/** Each account is an independent transaction. Interrupted runs resume at the next due row. */
export async function purgeDue(prisma: PrismaClient, clock: Clock, config: Pick<AppConfig, 'authSecret'>): Promise<number> {
  let total = 0;
  const cutoff = clock.now();
  for (;;) {
    const due = await prisma.account.findMany({
      where: { purgeAt: { lte: cutoff } },
      select: { id: true, email: true },
      orderBy: [{ purgeAt: 'asc' }, { id: 'asc' }],
      take: 100,
    });
    for (const { id, email } of due) {
      if (!email) throw new Error('Pending deletion has no account email.');
      total += await prisma.$transaction(async (tx) => {
        await lockEmail(tx, email);
        const account = await tx.account.findUnique({ where: { id } });
        if (!account?.purgeAt || account.purgeAt > cutoff || account.email !== email) return 0;
        const emailKey = keyedDigest(config.authSecret, 'email', email);
        await tx.emailChallenge.deleteMany({ where: { emailKey } });
        const keys = ['sign-in', 'change', 'link', 'deletion'].map((purpose) => keyedDigest(config.authSecret, purpose, email));
        await tx.authLimit.deleteMany({ where: { key: { in: keys } } });
        // Cascades include credentials, devices, revocation markers and cancellation proofs.
        await tx.account.delete({ where: { id } });
        return 1;
      });
    }
    if (due.length < 100) return total;
  }
}
