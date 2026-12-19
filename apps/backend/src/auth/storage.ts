import { ProblemException } from '../common/problem.js';
import { createHmac } from 'node:crypto';

import type { Prisma } from '../generated/prisma/client.js';

export type Tx = Prisma.TransactionClient;
export const MINUTE = 60_000;
export const HOUR = 60 * MINUTE;
export const DAY = 24 * HOUR;

export function keyedDigest(secret: string, ...parts: string[]): string {
  return createHmac('sha256', secret).update(JSON.stringify(parts)).digest('hex');
}

// Transaction locks serialize even the first request for a key (no row to lock yet).
// Lock Google subject, then email, then installation, in separate namespaces, and IP in its own transaction.
// A hash collision only serializes unrelated requests. Two-int keys cannot clash with
// the single-bigint advisory locks used by Prisma and the test harness.
export function lockSubject(tx: Tx, sub: string) {
  return tx.$queryRaw`SELECT 1 FROM pg_advisory_xact_lock(30404, hashtext(${sub}))`;
}

export function lockEmail(tx: Tx, email: string) {
  return tx.$queryRaw`SELECT 1 FROM pg_advisory_xact_lock(30401, hashtext(${email}))`;
}

export function lockInstallation(tx: Tx, id: string) {
  return tx.$queryRaw`SELECT 1 FROM pg_advisory_xact_lock(30402, hashtext(${id.toLowerCase()}))`;
}

/** Call with the network or email lock held. Keep only the bounded rolling window. */
export async function takeAttempt(tx: Tx, key: string, now: Date, count: number, window: number): Promise<void> {
  const row = await tx.authLimit.findUnique({ where: { key } });
  const hits = (row?.hits ?? []).filter((hit) => hit.getTime() > now.getTime() - window);
  if (hits.length >= count) throw new ProblemException('rate_limited');
  const data = { hits: [...hits, now], expiresAt: new Date(now.getTime() + window) };
  await tx.authLimit.upsert({ where: { key }, create: { key, ...data }, update: data });
}
