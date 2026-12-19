import { Inject, Injectable } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { ProblemException } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { MailService, type Purpose } from '../mail/mail.service.js';
import { Challenges } from './challenges.js';
import type { Account, ChangePassword, ConfirmReset, DeletionProof, Devices, Email, GoogleLink, GoogleNonce, GoogleSignIn, Login, NonceRequest, Register, Session, SignIn, VerifyEmail } from './contract.js';
import { hashPassword, matchesPassword } from './credentials.js';
import { GoogleService } from './google.js';
import { RegistrationPolicy } from './registration-policy.js';
import { Sessions } from './sessions.js';
import { keyedDigest, lockEmail, lockSubject, MINUTE, takeAttempt, type Tx } from './storage.js';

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
    private readonly google: GoogleService,
  ) {}

  async register({ email, password }: Register): Promise<void> {
    this.policy.requireInvitation(email);
    const passwordHash = await hashPassword(password);
    const code = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      const identity = await tx.account.findUnique({ where: { email } });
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
        ? !!(await tx.passwordIdentity.findUnique({ where: { email, account: { purgeAt: null } } }))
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
      const { id } = await tx.account.create({ data: { email } });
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
      const identity = await tx.passwordIdentity.findUnique({ where: { email, account: { purgeAt: null } } });
      const proof = await this.challenges.consume(tx, email, 'reset', code, !!identity);
      if (proof === 'verified' && identity) {
        await tx.passwordIdentity.update({ where: { email }, data: { passwordHash } });
        await this.challenges.invalidateRecoveryCodes(tx, email);
        await this.sessions.revoke(tx, identity.accountId);
      }
      return proof;
    });
    if (result === 'locked') this.mail.send(email, 'reset', null);
    if (result !== 'verified') throw new ProblemException('invalid_code');
  }

  private limitPassword(tx: Tx, purpose: 'sign-in' | 'change' | 'link' | 'deletion', email: string): Promise<void> {
    const key = keyedDigest(this.config.authSecret, purpose, email);
    return takeAttempt(tx, key, this.clock.now(), 10, 15 * MINUTE);
  }

  async signIn({ email, password, installationId }: SignIn): Promise<Login> {
    const session = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      await this.limitPassword(tx, 'sign-in', email);
      const identity = await tx.passwordIdentity.findUnique({ where: { email }, include: { account: true } });
      const matches = await matchesPassword(password, identity?.passwordHash);
      if (!matches || !identity) return null;
      return this.sessions.login(tx, installationId, identity.account);
    });
    if (!session) throw new ProblemException('invalid_credentials');
    return session;
  }

  async googleNonce({ purpose }: NonceRequest, authorization?: string): Promise<GoogleNonce> {
    if (purpose !== 'sign_in') await this.prisma.$transaction((tx) => this.sessions.authenticate(tx, authorization));
    return this.google.issue(purpose, authorization);
  }

  async googleSignIn(input: GoogleSignIn): Promise<Login> {
    const { sub, email, authoritative } = await this.google.verify(input, 'sign_in');
    return this.prisma.$transaction(async (tx) => {
      await lockSubject(tx, sub);
      // A purge may remove the subject and account together before we hold the email lock.
      const [known] = await tx.$queryRaw<{ id: string; email: string | null }[]>`
        SELECT a.id, a.email FROM google_identities g JOIN accounts a ON a.id = g.account_id WHERE g.sub = ${sub}`;
      if (known) {
        // A changed claim cannot rename, merge or transfer an existing account.
        if (!known.email) throw new ProblemException('invalid_credentials');
        await lockEmail(tx, known.email);
        const account = await tx.account.findUnique({ where: { id: known.id } });
        if (!account) throw new ProblemException('account_deleted');
        return this.sessions.login(tx, input.installationId, account);
      }

      await lockEmail(tx, email);
      const existing = await tx.account.findUnique({ where: { email }, include: { google: true } });
      if (existing) {
        if (existing.purgeAt || existing.google || !authoritative) throw new ProblemException('identity_conflict');
        await tx.googleIdentity.create({ data: { sub, accountId: existing.id } });
        return this.sessions.login(tx, input.installationId, existing);
      }

      this.policy.requireInvitation(email);
      const pending = await tx.pendingRegistration.findUnique({ where: { email } });
      if (pending) {
        if (!authoritative) throw new ProblemException('identity_conflict');
        await tx.pendingRegistration.delete({ where: { email } });
        await tx.emailChallenge.deleteMany({
          where: { emailKey: keyedDigest(this.config.authSecret, 'email', email), purpose: 'verification' },
        });
      }
      const account = await tx.account.create({ data: { email, google: { create: { sub } } } });
      return this.sessions.create(tx, input.installationId, account.id);
    });
  }

  async linkGoogle(input: GoogleLink, authorization?: string): Promise<void> {
    const { sub, email } = await this.google.verify(input, 'link', authorization);
    const error = await this.prisma.$transaction(async (tx) => {
      await lockSubject(tx, sub);
      const { identity } = await this.sessions.authenticate(tx, authorization);
      await this.limitPassword(tx, 'link', identity.email);
      if (!(await matchesPassword(input.password, identity.passwordHash))) return 'invalid_credentials';
      const { accountId } = identity;
      if (email !== identity.email) return 'identity_conflict';
      const owner = await tx.googleIdentity.findUnique({ where: { sub } });
      if (owner) return owner.accountId === accountId ? null : 'identity_conflict';
      if (await tx.googleIdentity.findUnique({ where: { accountId } })) return 'identity_conflict';
      await tx.googleIdentity.create({ data: { sub, accountId } });
      return null;
    });
    if (error) throw new ProblemException(error);
  }

  async deletionCode(authorization?: string): Promise<void> {
    const { code, email } = await this.prisma.$transaction(async (tx) => {
      const { identity } = await this.sessions.authenticate(tx, authorization);
      return { email: identity.email, code: await this.challenges.issue(tx, identity.email, 'deletion', true) };
    });
    if (code) this.mail.send(email, 'deletion', code);
  }

  async requestDeletion(input: DeletionProof, authorization?: string): Promise<void> {
    const google = 'idToken' in input ? await this.google.verify(input, 'deletion', authorization) : null;
    const rejected = await this.prisma.$transaction(async (tx) => {
      if (google) await lockSubject(tx, google.sub);
      const { identity } = await this.sessions.authenticate(tx, authorization);
      const { accountId, email } = identity;
      if ('password' in input) {
        await this.limitPassword(tx, 'deletion', email);
        if (!(await matchesPassword(input.password, identity.passwordHash))) return { email, proof: 'password' };
      } else if ('code' in input) {
        const proof = await this.challenges.consume(tx, email, 'deletion', input.code, true);
        if (proof !== 'verified') return { email, proof };
      } else {
        const linked = await tx.googleIdentity.findUnique({ where: { accountId } });
        if (!google || linked?.sub !== google.sub) throw new ProblemException('invalid_credentials');
      }
      await this.challenges.invalidateRecoveryCodes(tx, email);
      await this.sessions.beginDeletion(tx, accountId);
      return null;
    });
    if (rejected) {
      if (rejected.proof === 'locked') this.mail.send(rejected.email, 'deletion', null);
      throw new ProblemException(rejected.proof === 'password' ? 'invalid_credentials' : 'invalid_code');
    }
  }

  cancelDeletion(authorization?: string): Promise<void> {
    return this.prisma.$transaction((tx) => this.sessions.cancelDeletion(tx, authorization));
  }

  async changePassword({ currentPassword, newPassword }: ChangePassword, authorization?: string): Promise<void> {
    const changed = await this.prisma.$transaction(async (tx) => {
      const { identity, installationId } = await this.sessions.authenticate(tx, authorization);
      const { accountId, email } = identity;
      await this.limitPassword(tx, 'change', email);
      if (!(await matchesPassword(currentPassword, identity.passwordHash))) return false;
      const passwordHash = await hashPassword(newPassword);
      await tx.passwordIdentity.update({ where: { accountId }, data: { passwordHash } });
      await this.challenges.invalidateRecoveryCodes(tx, email);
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
