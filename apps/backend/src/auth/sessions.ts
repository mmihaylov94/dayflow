import { createHash, randomBytes } from 'node:crypto';

import { Injectable } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { ProblemException } from '../common/problem.js';
import type { PasswordIdentity } from '../generated/prisma/client.js';
import type { Devices, Session } from './contract.js';
import { DAY, lockEmail, lockInstallation, type Tx } from './storage.js';

interface Principal {
  identity: PasswordIdentity;
  installationId: string;
}

const digest = (token: string) => createHash('sha256').update(token).digest('hex');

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

  /** Keep both locks through the protected action. Only the second read grants access. */
  async authenticate(tx: Tx, authorization: string | undefined): Promise<Principal> {
    const token = /^Bearer +([A-Za-z0-9_-]{43})$/i.exec(authorization ?? '')?.[1];
    if (!token) throw new ProblemException('session_revoked');
    const tokenHash = digest(token);
    const [hint] = await tx.$queryRaw<{ email: string; installationId: string }[]>`
      SELECT p.email, s.installation_id AS "installationId"
      FROM sessions s JOIN devices d USING (installation_id) JOIN password_identities p USING (account_id)
      WHERE s.token_hash = ${tokenHash}`;
    if (!hint) throw new ProblemException('session_revoked');
    await lockEmail(tx, hint.email);
    await lockInstallation(tx, hint.installationId);
    const row = await tx.session.findUnique({ where: { tokenHash } });
    const now = this.clock.now();
    if (!row || row.expiresAt <= now || row.absoluteExpiresAt <= now) throw new ProblemException('session_revoked');
    const identity = await tx.passwordIdentity.findUniqueOrThrow({ where: { email: hint.email } });
    if (now.getTime() - row.renewedAt.getTime() >= DAY) {
      const expiresAt = new Date(Math.min(now.getTime() + 60 * DAY, row.absoluteExpiresAt.getTime()));
      await tx.session.update({ where: { tokenHash }, data: { expiresAt, renewedAt: now } });
    }
    return { identity, installationId: row.installationId };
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
}
