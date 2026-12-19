import { Inject, Injectable } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { ProblemException } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { MailService, type Purpose } from '../mail/mail.service.js';
import { Challenges } from './challenges.js';
import type { Account, ChangePassword, ConfirmReset, Devices, Email, Register, Session, SignIn, VerifyEmail } from './contract.js';
import { hashPassword, matchesPassword } from './credentials.js';
import { RegistrationPolicy } from './registration-policy.js';
import { Sessions } from './sessions.js';
import { keyedDigest, lockEmail, MINUTE, takeAttempt, type Tx } from './storage.js';

@Injectable()
export class AuthService {
  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    private readonly clock: Clock,
    private readonly mail: MailService,
    private readonly policy: RegistrationPolicy,
    private readonly challenges: Challenges,
    private readonly sessions: Sessions,
  ) {}

  async register({ email, password }: Register): Promise<void> {
    this.policy.requireInvitation(email);
    const passwordHash = await hashPassword(password);
    const code = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      const identity = await tx.passwordIdentity.findUnique({ where: { email } });
      const code = await this.challenges.issue(tx, email, 'verification', !identity);
      if (code) {
        // Never replace a pending password when the corresponding code was denied.
        await tx.pendingRegistration.upsert({ where: { email }, create: { email, passwordHash }, update: { passwordHash } });
      }
      return code;
    });
    if (code) this.mail.send(email, 'verification', code);
  }

  resend({ email }: Email): Promise<void> {
    return this.requestCode(email, 'verification');
  }

  requestReset({ email }: Email): Promise<void> {
    return this.requestCode(email, 'reset');
  }

  private async requestCode(email: string, purpose: Purpose): Promise<void> {
    const code = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      const eligible = purpose === 'reset'
        ? !!(await tx.passwordIdentity.findUnique({ where: { email } }))
        : !!(await tx.pendingRegistration.findUnique({ where: { email } })) && this.policy.allows(email);
      return this.challenges.issue(tx, email, purpose, eligible);
    });
    if (code) this.mail.send(email, purpose, code);
  }

  async verifyEmail({ email, password, code, installationId }: VerifyEmail): Promise<Session> {
    this.policy.requireInvitation(email);
    const result = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      const pending = await tx.pendingRegistration.findUnique({ where: { email } });
      const matches = await matchesPassword(password, pending?.passwordHash);
      const proof = await this.challenges.consume(tx, email, 'verification', code, matches);
      if (proof !== 'verified' || !pending) return proof;
      const { id } = await tx.account.create({ data: {} });
      await tx.passwordIdentity.create({ data: { accountId: id, email, passwordHash: pending.passwordHash } });
      await tx.pendingRegistration.delete({ where: { email } });
      return this.sessions.create(tx, installationId, id);
    });
    // Report failed proofs only after committing the counters and any new lock.
    if (result === 'locked') this.mail.send(email, 'verification', null);
    if (typeof result === 'string') throw new ProblemException('invalid_code');
    return result;
  }

  async confirmReset({ email, newPassword, code }: ConfirmReset): Promise<void> {
    const passwordHash = await hashPassword(newPassword);
    const result = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      const identity = await tx.passwordIdentity.findUnique({ where: { email } });
      const proof = await this.challenges.consume(tx, email, 'reset', code, !!identity);
      if (proof === 'verified' && identity) {
        await tx.passwordIdentity.update({ where: { email }, data: { passwordHash } });
        await this.sessions.revoke(tx, identity.accountId);
      }
      return proof;
    });
    if (result === 'locked') this.mail.send(email, 'reset', null);
    if (result !== 'verified') throw new ProblemException('invalid_code');
  }

  private limitPassword(tx: Tx, purpose: 'sign-in' | 'change', email: string): Promise<void> {
    const key = keyedDigest(this.config.authSecret, purpose, email);
    return takeAttempt(tx, key, this.clock.now(), 10, 15 * MINUTE);
  }

  async signIn({ email, password, installationId }: SignIn): Promise<Session> {
    const session = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      await this.limitPassword(tx, 'sign-in', email);
      const identity = await tx.passwordIdentity.findUnique({ where: { email } });
      const matches = await matchesPassword(password, identity?.passwordHash);
      if (!matches || !identity) return null;
      return this.sessions.create(tx, installationId, identity.accountId);
    });
    if (!session) throw new ProblemException('invalid_credentials');
    return session;
  }

  async changePassword({ currentPassword, newPassword }: ChangePassword, authorization?: string): Promise<void> {
    const changed = await this.prisma.$transaction(async (tx) => {
      const { identity, installationId } = await this.sessions.authenticate(tx, authorization);
      const { accountId, email } = identity;
      await this.limitPassword(tx, 'change', email);
      if (!(await matchesPassword(currentPassword, identity.passwordHash))) return false;
      const passwordHash = await hashPassword(newPassword);
      await tx.passwordIdentity.update({ where: { accountId }, data: { passwordHash } });
      await this.challenges.invalidateReset(tx, email);
      await this.sessions.revoke(tx, accountId, installationId);
      return true;
    });
    if (!changed) throw new ProblemException('invalid_credentials');
  }

  account(authorization?: string): Promise<Account> {
    return this.prisma.$transaction(async (tx) => {
      const { identity } = await this.sessions.authenticate(tx, authorization);
      return { accountId: identity.accountId, email: identity.email };
    });
  }

  devices(authorization?: string): Promise<Devices> {
    return this.prisma.$transaction(async (tx) => this.sessions.list(tx, await this.sessions.authenticate(tx, authorization)));
  }

  signOut(authorization?: string): Promise<void> {
    return this.prisma.$transaction(async (tx) => {
      const { installationId } = await this.sessions.authenticate(tx, authorization);
      await tx.session.delete({ where: { installationId } });
    });
  }

  signOutOthers(authorization?: string): Promise<void> {
    return this.prisma.$transaction(async (tx) => {
      const { identity, installationId } = await this.sessions.authenticate(tx, authorization);
      await this.sessions.revoke(tx, identity.accountId, installationId);
    });
  }
}
