import { createHash, randomBytes } from 'node:crypto';

import { Injectable } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { ProblemException } from '../common/problem.js';
import { limitLockWait, lockAccount, readAccountSync, type AccountSyncState } from '../database/account-lock.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import type { Devices, Login, Session } from './contract.js';
import { DAY, lockEmail, lockInstallation, MINUTE, type Tx } from './storage.js';

interface Principal {
  identity: { accountId: string; email: string; displayName: string | null; passwordHash?: string };
  installationId: string;
}

/** A session that a sync read found due for its daily renewal (V3-08). */
export interface SessionRenewal {
  tokenHash: string;
  absoluteExpiresAt: Date;
}

/** The session renewal's own transaction: it never waits for a lock (SKIP LOCKED). */
const RENEWAL_TRANSACTION = { maxWait: 5_000, timeout: 10_000 } as const;

const digest = (token: string) => createHash('sha256').update(token).digest('hex');

function bearerDigest(authorization?: string): string | undefined {
  const token = /^Bearer +([A-Za-z0-9_-]{43})$/i.exec(authorization ?? '')?.[1];
  return token && digest(token);
}

@Injectable()
export class Sessions {
  constructor(private readonly clock: Clock) {}

  /** Call after proving the credential under lockEmail. Replace even a still-live session. */
  async create(tx: Tx, installationId: string, accountId: string): Promise<Session> {
    await lockInstallation(tx, installationId);
    const token = randomBytes(32).toString('base64url');
    const now = this.clock.now();
    const data = {
      tokenHash: digest(token),
      createdAt: now,
      renewedAt: now,
      expiresAt: new Date(now.getTime() + 60 * DAY),
      absoluteExpiresAt: new Date(now.getTime() + 365 * DAY),
    };
    const where = { installationId };
    await tx.device.upsert({ where, create: { installationId, accountId }, update: { accountId } });
    await tx.session.upsert({ where, create: { installationId, ...data }, update: data });
    return { token, accountId };
  }

  /** A proven sign-in during grace cannot claim an installation or create a session. */
  async login(tx: Tx, installationId: string, account: { id: string; purgeAt: Date | null }): Promise<Login> {
    const { id: accountId, purgeAt } = account;
    if (!purgeAt) return this.create(tx, installationId, accountId);
    const now = this.clock.now();
    if (purgeAt <= now) throw new ProblemException('account_deleted');
    const cancellationToken = randomBytes(32).toString('base64url');
    const expiresAt = new Date(Math.min(now.getTime() + 5 * MINUTE, purgeAt.getTime()));
    await tx.cancellation.deleteMany({ where: { accountId, expiresAt: { lte: now } } });
    await tx.cancellation.create({ data: { accountId, tokenHash: digest(cancellationToken), expiresAt } });
    return { cancellationToken, purgeAt: purgeAt.toISOString(), expiresAt: expiresAt.toISOString() };
  }

  async cancelDeletion(tx: Tx, authorization?: string): Promise<void> {
    const tokenHash = bearerDigest(authorization);
    if (!tokenHash) throw new ProblemException('invalid_credentials');
    // One snapshot for the hint, even if a purge commits during lookup.
    const [hint] = await tx.$queryRaw<{ email: string | null; accountId: string }[]>`
      SELECT a.email, a.id::text AS "accountId"
      FROM cancellations c JOIN accounts a ON a.id = c.account_id WHERE c.token_hash = ${tokenHash}`;
    if (!hint?.email) throw new ProblemException('invalid_credentials');
    await lockEmail(tx, hint.email);
    // Wait for a running sync push before changing the account (plan §2.2).
    await limitLockWait(tx);
    await lockAccount(tx, hint.accountId);
    const proof = await tx.cancellation.findUnique({ where: { tokenHash }, include: { account: true } });
    const now = this.clock.now();
    if (!proof || proof.expiresAt <= now || !proof.account.purgeAt || proof.account.purgeAt <= now) {
      throw new ProblemException('invalid_credentials');
    }
    const { accountId } = proof;
    await tx.account.update({ where: { id: accountId }, data: { purgeAt: null, updatedAt: now } });
    await tx.cancellation.deleteMany({ where: { accountId } });
    await tx.deletedSession.deleteMany({ where: { accountId } });
  }

  private async rejected(tx: Tx, tokenHash: string): Promise<never> {
    const deleted = await tx.deletedSession.findUnique({ where: { tokenHash } });
    throw new ProblemException(deleted ? 'account_deleted' : 'session_revoked');
  }

  /**
   * Sync's authentication (V3-07 plan §2.2). No advisory locks: reads the bearer hint, calls
   * lockAccount, then re-reads session and device FOR KEY SHARE, checks expiry, device account
   * and purge_at, renews at most daily
   * and only when the session row is free (never waits on it). Throws session_revoked or account_deleted.
   */
  async authenticateForSync(tx: Tx, authorization: string | undefined):
    Promise<{ accountId: string; installationId: string; account: AccountSyncState }> {
    const tokenHash = bearerDigest(authorization);
    if (!tokenHash) throw new ProblemException('session_revoked');
    const [hint] = await tx.$queryRaw<{ accountId: string }[]>`
      SELECT d.account_id::text AS "accountId"
      FROM sessions s JOIN devices d USING (installation_id) WHERE s.token_hash = ${tokenHash}`;
    if (!hint) return this.rejected(tx, tokenHash);
    // The last lock of this transaction. After a purge the account is gone.
    const account = await lockAccount(tx, hint.accountId);
    if (!account) return this.rejected(tx, tokenHash);
    // Blocks only a session delete or a device reassignment, whose writers never wait on account_sync.
    const [row] = await tx.$queryRaw<{
      installationId: string; accountId: string; renewedAt: Date; expiresAt: Date; absoluteExpiresAt: Date;
    }[]>`
      SELECT s.installation_id::text AS "installationId", d.account_id::text AS "accountId",
        s.renewed_at AS "renewedAt", s.expires_at AS "expiresAt", s.absolute_expires_at AS "absoluteExpiresAt"
      FROM sessions s JOIN devices d USING (installation_id) WHERE s.token_hash = ${tokenHash}
      FOR KEY SHARE OF s, d`;
    if (!row) return this.rejected(tx, tokenHash);
    if (account.purgeAt) throw new ProblemException('account_deleted');
    const now = this.clock.now();
    if (row.accountId !== account.accountId || row.expiresAt <= now || row.absoluteExpiresAt <= now) {
      throw new ProblemException('session_revoked');
    }
    if (now.getTime() - row.renewedAt.getTime() >= DAY) await this.renewIfFree(tx, tokenHash, now, row.absoluteExpiresAt);
    return { accountId: account.accountId, installationId: row.installationId, account };
  }

  /**
   * Sync reads' authentication (V3-08 plan §2): no lock and no write, so it runs inside a READ ONLY
   * REPEATABLE READ transaction. One plain SELECT of session and device, then the account's sync
   * state ({@link readAccountSync}), all from the transaction's snapshot; the checks are those of
   * {@link authenticateForSync}. A read racing a revocation, deletion or purge is answered as of its
   * snapshot. Renewal is not done here: `renewal` is set when the session is due, and the caller
   * renews after the read commits ({@link renewForSync}). Throws session_revoked or account_deleted.
   */
  async authenticateForSyncRead(tx: Tx, authorization: string | undefined):
    Promise<{ accountId: string; installationId: string; account: AccountSyncState; renewal?: SessionRenewal }> {
    const tokenHash = bearerDigest(authorization);
    if (!tokenHash) throw new ProblemException('session_revoked');
    const [row] = await tx.$queryRaw<{
      installationId: string; accountId: string; renewedAt: Date; expiresAt: Date; absoluteExpiresAt: Date;
    }[]>`
      SELECT s.installation_id::text AS "installationId", d.account_id::text AS "accountId",
        s.renewed_at AS "renewedAt", s.expires_at AS "expiresAt", s.absolute_expires_at AS "absoluteExpiresAt"
      FROM sessions s JOIN devices d USING (installation_id) WHERE s.token_hash = ${tokenHash}`;
    if (!row) return this.rejected(tx, tokenHash);
    // After a purge the account is gone.
    const account = await readAccountSync(tx, row.accountId);
    if (!account) return this.rejected(tx, tokenHash);
    if (account.purgeAt) throw new ProblemException('account_deleted');
    const now = this.clock.now();
    if (row.expiresAt <= now || row.absoluteExpiresAt <= now) throw new ProblemException('session_revoked');
    const due = now.getTime() - row.renewedAt.getTime() >= DAY;
    return {
      accountId: account.accountId, installationId: row.installationId, account,
      ...(due && { renewal: { tokenHash, absoluteExpiresAt: row.absoluteExpiresAt } }),
    };
  }

  /**
   * The daily renewal of a sync read's session, in its own transaction after the read committed
   * (V3-08). Best effort: a row held by another transaction is skipped (SKIP LOCKED), a row deleted
   * meanwhile is left alone, and the caller ignores failures; the next read or push renews it.
   */
  async renewForSync(prisma: PrismaClient, renewal: SessionRenewal): Promise<void> {
    await prisma.$transaction(tx => this.renewIfFree(tx, renewal.tokenHash, this.clock.now(), renewal.absoluteExpiresAt), RENEWAL_TRANSACTION);
  }

  /**
   * Best-effort renewal under account_sync (review M4). Another transaction may hold the session
   * row, e.g. a deletion request that renewed it and now waits for account_sync. Waiting here
   * would deadlock, so a locked row skips this renewal; the next push renews it.
   */
  private async renewIfFree(tx: Tx, tokenHash: string, now: Date, absoluteExpiresAt: Date): Promise<void> {
    const free = await tx.$queryRaw<{ found: number }[]>`
      SELECT 1 AS found FROM sessions WHERE token_hash = ${tokenHash} FOR NO KEY UPDATE SKIP LOCKED`;
    if (!free.length) return;
    const expiresAt = new Date(Math.min(now.getTime() + 60 * DAY, absoluteExpiresAt.getTime()));
    await tx.session.update({ where: { tokenHash }, data: { expiresAt, renewedAt: now } });
  }

  /** Keep both locks through the protected action. Only the second read grants access. */
  async authenticate(tx: Tx, authorization: string | undefined): Promise<Principal> {
    const tokenHash = bearerDigest(authorization);
    if (!tokenHash) throw new ProblemException('session_revoked');
    const [hint] = await tx.$queryRaw<{ email: string | null; installationId: string }[]>`
      SELECT a.email, s.installation_id AS "installationId"
      FROM sessions s JOIN devices d USING (installation_id) JOIN accounts a ON a.id = d.account_id
      WHERE s.token_hash = ${tokenHash}`;
    if (!hint?.email) return this.rejected(tx, tokenHash);
    await lockEmail(tx, hint.email);
    await lockInstallation(tx, hint.installationId);
    const row = await tx.session.findUnique({
      where: { tokenHash },
      include: { device: { include: { account: { include: { password: true } } } } },
    });
    if (!row) return this.rejected(tx, tokenHash);
    const { id: accountId, email, displayName, password, purgeAt } = row.device.account;
    if (purgeAt) throw new ProblemException('account_deleted');
    const now = this.clock.now();
    if (email !== hint.email || row.expiresAt <= now || row.absoluteExpiresAt <= now) throw new ProblemException('session_revoked');
    if (now.getTime() - row.renewedAt.getTime() >= DAY) {
      const expiresAt = new Date(Math.min(now.getTime() + 60 * DAY, row.absoluteExpiresAt.getTime()));
      await tx.session.update({ where: { tokenHash }, data: { expiresAt, renewedAt: now } });
    }
    return { identity: { accountId, email, displayName, passwordHash: password?.passwordHash }, installationId: row.installationId };
  }

  async list(tx: Tx, { identity, installationId }: Principal): Promise<Devices> {
    const now = this.clock.now();
    const sessions = await tx.session.findMany({
      where: { device: { accountId: identity.accountId }, expiresAt: { gt: now }, absoluteExpiresAt: { gt: now } },
      select: { installationId: true },
      orderBy: { installationId: 'asc' },
    });
    return { devices: sessions.map((s) => ({ installationId: s.installationId, current: s.installationId === installationId })) };
  }

  /** Revoke by immutable token digest. Another account might concurrently sign in
   * on one of these installations. Its replacement session must survive. */
  async revoke(tx: Tx, accountId: string, except?: string): Promise<void> {
    const sessions = await tx.session.findMany({
      where: { device: { accountId }, ...(except && { installationId: { not: except } }) },
      select: { tokenHash: true },
    });
    await tx.session.deleteMany({ where: { tokenHash: { in: sessions.map((row) => row.tokenHash) } } });
  }

  /** Call with the email and installation locks held; takes the account lock last. */
  async beginDeletion(tx: Tx, accountId: string): Promise<void> {
    // A running sync push finishes, or this request answers sync_busy (plan §2.2).
    await limitLockWait(tx);
    await lockAccount(tx, accountId);
    const now = this.clock.now();
    const purgeAt = new Date(now.getTime() + 30 * DAY);
    await tx.account.update({ where: { id: accountId }, data: { purgeAt, updatedAt: now } });
    const active = await tx.session.findMany({
      where: { device: { accountId }, expiresAt: { gt: now }, absoluteExpiresAt: { gt: now } },
      select: { tokenHash: true },
    });
    if (active.length) await tx.deletedSession.createMany({ data: active.map(({ tokenHash }) => ({ tokenHash, accountId })) });
    await this.revoke(tx, accountId);
  }
}
