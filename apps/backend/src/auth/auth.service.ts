import { randomBytes } from 'node:crypto';

import { Inject, Injectable } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { ProblemException } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { ACCOUNT_TRANSACTION } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { MailService, type Purpose } from '../mail/mail.service.js';
import { Challenges } from './challenges.js';
import type { Account, ChangePassword, ConfirmReset, DeletionProof, Devices, Email, GoogleLink, GoogleNonce, GoogleSignIn, Login, MailboxVerificationRequired, NonceRequest, Register, Session, SignIn, UpdateAccount, VerifyEmail, VerifyGoogle } from './contract.js';
import { hashPassword, matchesPassword } from './credentials.js';
import { GoogleService } from './google.js';
import { RegistrationPolicy } from './registration-policy.js';
import { Sessions } from './sessions.js';
import { keyedDigest, lockEmail, lockSubject, MINUTE, takeAttempt, type Tx } from './storage.js';

/** A deletion or cancellation that waited too long behind a sync push (plan §2.2). */
function syncBusy(error: unknown): never {
  if (isLockTimeout(error)) throw new ProblemException('sync_busy', undefined, undefined, { headers: { 'Retry-After': '5' } });
  throw error;
}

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

  async register({ email, password, displayName }: Register): Promise<void> {
    this.policy.requireInvitation(email);
    const passwordHash = await hashPassword(password);
    const code = await this.prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      const identity = await tx.account.findUnique({ where: { email } });
      const code = await this.challenges.issue(tx, email, 'verification', !identity);
      if (code) {
        // Never replace a pending password when the corresponding code was denied.
        // The name belongs to this password, so a registration without one clears the earlier name.
        const registration = { passwordHash, displayName: displayName ?? null };
        await tx.pendingRegistration.upsert({ where: { email }, create: { email, ...registration }, update: registration });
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
      const { id } = await tx.account.create({ data: { email, displayName: pending.displayName } });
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

  /** D-226: a verified Google name fills an empty account name and never replaces one. Call under lockEmail. */
  private async fillName(tx: Tx, accountId: string, name: string | null): Promise<void> {
    if (!name) return;
    await tx.account.updateMany({
      where: { id: accountId, displayName: null, purgeAt: null }, data: { displayName: name, updatedAt: this.clock.now() },
    });
  }

  async googleNonce({ purpose }: NonceRequest, authorization?: string): Promise<GoogleNonce> {
    if (purpose !== 'sign_in') await this.prisma.$transaction((tx) => this.sessions.authenticate(tx, authorization));
    return this.google.issue(purpose, authorization);
  }

  async googleSignIn(input: GoogleSignIn): Promise<Login | MailboxVerificationRequired> {
    const { sub, email, name, authoritative } = await this.google.verify(input, 'sign_in');
    const result = await this.prisma.$transaction(async (tx) => {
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
        await this.fillName(tx, account.id, name);
        return this.sessions.login(tx, input.installationId, account);
      }

      await lockEmail(tx, email);
      const existing = await tx.account.findUnique({ where: { email }, include: { google: true } });
      if (existing) {
        if (existing.purgeAt || existing.google || !authoritative) throw new ProblemException('identity_conflict');
        await tx.googleIdentity.create({ data: { sub, accountId: existing.id } });
        await this.fillName(tx, existing.id, name);
        return this.sessions.login(tx, input.installationId, existing);
      }

      this.policy.requireInvitation(email);
      const pending = await tx.pendingRegistration.findUnique({ where: { email } });
      if (!authoritative) {
        if (pending) throw new ProblemException('identity_conflict');
        // Always return a fresh opaque handle. If issuance is suppressed, no
        // binding is stored for this handle and the previous proof still works.
        const challengeToken = randomBytes(32).toString('base64url');
        const attemptHash = keyedDigest(this.config.authSecret, 'google-attempt', challengeToken);
        const code = await this.challenges.issue(tx, email, 'verification', true, {
          attemptHash, sub, name, installationId: input.installationId,
        });
        return { challengeToken, code };
      }
      if (pending) {
        await tx.pendingRegistration.delete({ where: { email } });
        await tx.emailChallenge.deleteMany({
          where: { emailKey: keyedDigest(this.config.authSecret, 'email', email), purpose: 'verification' },
        });
      }
      // A name typed into the unproven registration above is dropped with it.
      const account = await tx.account.create({ data: { email, displayName: name, google: { create: { sub } } } });
      return this.sessions.create(tx, input.installationId, account.id);
    });
    if (!('challengeToken' in result)) return result;
    if (result.code) this.mail.send(email, 'verification', result.code);
    return { status: 'mailbox_verification_required', challengeToken: result.challengeToken };
  }

  async verifyGoogle({ challengeToken, installationId, code }: VerifyGoogle): Promise<Session> {
    const attemptHash = keyedDigest(this.config.authSecret, 'google-attempt', challengeToken);
    const hint = await this.prisma.emailChallenge.findUnique({
      where: { googleAttemptHash: attemptHash },
      select: { googleEmail: true, googleSub: true, googleName: true },
    });
    if (!hint?.googleEmail || !hint.googleSub) throw new ProblemException('invalid_code');
    // The name never decides anything, so the attempt digest is enough to bind it.
    const { googleEmail: email, googleSub: sub, googleName: name } = hint;
    const result = await this.prisma.$transaction(async (tx) => {
      await lockSubject(tx, sub);
      await lockEmail(tx, email);
      const proof = await this.challenges.consume(tx, email, 'verification', code, true, { attemptHash, sub, installationId });
      if (proof !== 'verified') return proof;

      // A mailbox code proves a new registration only. It can never attach to
      // an account or subject that became bound while the code was in flight.
      if (!this.policy.allows(email)) return 'registration_closed';
      if (await tx.googleIdentity.findUnique({ where: { sub } }) ||
          await tx.account.findUnique({ where: { email } }) ||
          await tx.pendingRegistration.findUnique({ where: { email } })) return 'identity_conflict';
      const account = await tx.account.create({ data: { email, displayName: name, google: { create: { sub } } } });
      return this.sessions.create(tx, installationId, account.id);
    });
    // Commit failed attempts, locks and consumption before reporting refusal.
    if (result === 'locked') this.mail.send(email, 'verification', null);
    if (result === 'registration_closed' || result === 'identity_conflict') throw new ProblemException(result);
    if (typeof result === 'string') throw new ProblemException('invalid_code');
    return result;
  }

  async linkGoogle(input: GoogleLink, authorization?: string): Promise<void> {
    const { sub, email, name } = await this.google.verify(input, 'link', authorization);
    const error = await this.prisma.$transaction(async (tx) => {
      await lockSubject(tx, sub);
      const { identity } = await this.sessions.authenticate(tx, authorization);
      await this.limitPassword(tx, 'link', identity.email);
      if (!(await matchesPassword(input.password, identity.passwordHash))) return 'invalid_credentials';
      const { accountId } = identity;
      if (email !== identity.email) return 'identity_conflict';
      const owner = await tx.googleIdentity.findUnique({ where: { sub } });
      if (owner) {
        if (owner.accountId !== accountId) return 'identity_conflict';
        await this.fillName(tx, accountId, name);
        return null;
      }
      if (await tx.googleIdentity.findUnique({ where: { accountId } })) return 'identity_conflict';
      await tx.googleIdentity.create({ data: { sub, accountId } });
      await this.fillName(tx, accountId, name);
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
    }, ACCOUNT_TRANSACTION).catch(syncBusy);
    if (rejected) {
      if (rejected.proof === 'locked') this.mail.send(rejected.email, 'deletion', null);
      throw new ProblemException(rejected.proof === 'password' ? 'invalid_credentials' : 'invalid_code');
    }
  }

  cancelDeletion(authorization?: string): Promise<void> {
    return this.prisma.$transaction((tx) => this.sessions.cancelDeletion(tx, authorization), ACCOUNT_TRANSACTION).catch(syncBusy);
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
      const { accountId, email, displayName } = identity;
      return { accountId, email, displayName };
    });
  }

  /** The user's own name always wins: it replaces any stored one, and Google never overwrites it. */
  updateAccount({ displayName }: UpdateAccount, authorization?: string): Promise<Account> {
    return this.prisma.$transaction(async (tx) => {
      const { identity: { accountId, email } } = await this.sessions.authenticate(tx, authorization);
      await tx.account.update({ where: { id: accountId }, data: { displayName, updatedAt: this.clock.now() } });
      return { accountId, email, displayName };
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
