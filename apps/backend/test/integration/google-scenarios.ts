// Exercise the entire HTTP and PostgreSQL stack in both integration modes. Only the
// Google key source, delivery of email and wall clock are replaced.
import assert from 'node:assert/strict';
import { randomBytes, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT } from 'jose';

import { Planner } from '../../src/planner/planner.module.js';
import { assertPlannerCount, seedPlanner } from './planner-scenarios.js';
import { AppModule } from '../../src/app.module.js';
import type { Account, Devices, GoogleNonce, MailboxVerificationRequired, Recovery, Session, VerifyGoogle } from '../../src/auth/contract.js';
import { GoogleService } from '../../src/auth/google.js';
import { purgeDue } from '../../src/auth/purge.js';
import { DAY, keyedDigest, MINUTE } from '../../src/auth/storage.js';
import { Clock } from '../../src/common/clock.js';
import { configureApp } from '../../src/configure-app.js';
import { PRISMA_CLIENT } from '../../src/database/prisma.js';
import { MailService, type Purpose } from '../../src/mail/mail.service.js';
import { memoryLogger, testConfig } from '../support/app.js';
import { loadContract } from '../support/contract.js';
import { createRunClient } from '../support/database-session.js';
import { withRedaction } from '../support/database-target.js';

const google = '/v1/auth/google';
const link = '/v1/account/identities/google';
const deletion = '/v1/account/deletion';
const account = '/v1/auth/account';
const rename = '/v1/account';
const signIn = '/v1/auth/sign-in';
const register = '/v1/auth/register';
const reset = '/v1/auth/password-reset/request';
const audience = '123456789-test.apps.googleusercontent.com';

interface Identity {
  email: string;
  sub: string;
  hd?: string;
  email_verified?: boolean;
  name?: unknown;
}

export async function runGoogleScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string) {
  const prisma = createRunClient(url, schema);
  const contract = await loadContract();
  const log = memoryLogger();
  const registrationEmails: string[] = [];
  const config = testConfig({ registrationEmails, googleWebClientId: audience });
  const messages: { email: string; purpose: Purpose; code: string | null }[] = [];
  const mail: MailService = { send: (email, purpose, code) => messages.push({ email, purpose, code }) };
  let now = Date.UTC(2045, 0, 1);
  const clock = { now: () => new Date(now) };
  const { publicKey, privateKey } = await generateKeyPair('RS256');
  const keys = createLocalJWKSet({ keys: [{ ...await exportJWK(publicKey), kid: 'local' }] });
  class LocalGoogle extends GoogleService {
    override signingKeys() { return keys; }
  }
  const verifier = new LocalGoogle(prisma, config, clock);
  const module = await Test.createTestingModule({ imports: [AppModule.register(config, log.logger)] })
    .overrideProvider(PRISMA_CLIENT).useValue(prisma)
    .overrideProvider(Clock).useValue(clock)
    .overrideProvider(MailService).useValue(mail)
    .overrideProvider(GoogleService).useValue(verifier)
    .compile();
  const app = module.createNestApplication<NestExpressApplication>({ bufferLogs: true });
  try {
    await configureApp(app);
    assert.ok(app.get(PRISMA_CLIENT) === prisma && app.get(MailService) === mail && app.get(GoogleService) === verifier);
    await app.listen(0, '127.0.0.1');
    const base = await app.getUrl();
    const password = randomBytes(18).toString('base64url');
    const wrong = randomBytes(18).toString('base64url');
    const sensitive = new Set([password, wrong, config.authSecret]);
    function scrub(text: string) {
      for (const secret of sensitive) text = text.replaceAll(secret, '[private]');
      return redact(text.replace(/\d{6}/g, '[private]'));
    }
    const scenario = (name: string, test: () => Promise<void>) =>
      context.test(name, () => withRedaction(scrub, async () => {
        now += 2 * DAY;
        await test();
      }));

    function invite(domain = 'example.invalid'): Identity {
      const email = 'fixture.' + randomUUID() + '@' + domain;
      registrationEmails.push(email);
      const sub = randomUUID();
      sensitive.add(email);
      sensitive.add(sub);
      return { email, sub };
    }
    function latest(email: string, purpose: Purpose): string {
      const code = messages.findLast((m) => m.email === email && m.purpose === purpose && m.code !== null)?.code;
      assert.ok(code && /^[0-9]{6}$/.test(code), 'expected a captured code');
      return code;
    }
    async function request(path: string, body?: object, token?: string) {
      const method = path === rename ? 'PATCH' : path === account || path === '/v1/auth/devices' ? 'GET' : path === deletion && !body ? 'DELETE' : 'POST';
      const headers = new Headers();
      if (token) headers.set('Authorization', 'Bearer ' + token);
      if (body) headers.set('Content-Type', 'application/json');
      const response = await fetch(base + path, { method, headers, body: JSON.stringify(body) });
      const data = await contract.checkResponse(method, path, response);
      if (response.status === 200 || (response.status === 202 && (path === google || path === signIn))) {
        assert.equal(response.headers.get('cache-control'), 'no-store');
      }
      for (const field of ['token', 'nonce', 'cancellationToken', 'challengeToken']) {
        const value = (data as Record<string, unknown> | undefined)?.[field];
        if (typeof value === 'string') sensitive.add(value);
      }
      return { status: response.status, data };
    }
    async function expect(status: number, path: string, body?: object, token?: string, code?: string) {
      const response = await request(path, body, token);
      assert.equal(response.status, status, path + ' returned HTTP ' + response.status);
      if (code) assert.ok((response.data as { code: string }).code === code, path + ' returned an unexpected problem');
      return response.data;
    }
    async function nonce(purpose = 'sign_in', token?: string) {
      const value = await expect(200, google + '/nonce', { purpose }, token) as GoogleNonce;
      assert.equal(Date.parse(value.expiresAt), now + 5 * MINUTE);
      return value.nonce;
    }
    async function proof(identity: Identity, purpose = 'sign_in', token?: string) {
      const challenge = await nonce(purpose, token);
      const seconds = Math.floor(now / 1000);
      const idToken = await new SignJWT({ email_verified: true, ...identity, nonce: challenge })
        .setProtectedHeader({ alg: 'RS256', kid: 'local' })
        .setIssuer('https://accounts.google.com').setAudience(audience)
        .setIssuedAt(seconds).setExpirationTime(seconds + 3600).sign(privateKey);
      sensitive.add(idToken);
      return { nonce: challenge, idToken };
    }
    const login = async (id: Identity, installationId: string = randomUUID()) => ({ ...await proof(id), installationId });
    const credentials = (email: string) => ({ email, password, installationId: randomUUID() });
    const verify = (email: string) => ({ ...credentials(email), code: latest(email, 'verification') });
    const activate = async (email: string) => {
      await expect(202, register, { email, password });
      return await expect(200, '/v1/auth/verify-email', verify(email)) as Session;
    };
    const session = async (id: Identity, installationId?: string) => {
      const value = await expect(200, google, await login(id, installationId)) as Session;
      assert.ok(value.token && value.accountId);
      return value;
    };
    const recover = async (id: Identity) => {
      const value = await expect(202, google, await login(id)) as Recovery;
      assert.ok(value.cancellationToken && !('token' in value) && !('challengeToken' in value));
      assert.equal(Date.parse(value.expiresAt), Math.min(now + 5 * MINUTE, Date.parse(value.purgeAt)));
      return value.cancellationToken;
    };
    const revoked = (token: string) => expect(401, account, undefined, token, 'session_revoked');
    const deleted = (token: string) => expect(401, account, undefined, token, 'account_deleted');
    const refuseCancel = (token: string) => expect(401, deletion, undefined, token, 'invalid_credentials');
    const purge = () => purgeDue(prisma, clock, config);

    const complete = google + '/verify';
    const delivered = (email: string) => messages.filter((m) =>
      m.email === email && m.purpose === 'verification' && m.code !== null).length;
    const pending = (email: string) => prisma.emailChallenge.findUnique({
      where: { emailKey_purpose: { emailKey: keyedDigest(config.authSecret, 'email', email), purpose: 'verification' } },
    });
    const invalidCode = (body: VerifyGoogle) => expect(400, complete, body, undefined, 'invalid_code');
    const incorrect = (code: string) => String((Number(code) + 1) % 1_000_000).padStart(6, '0');
    // A suppressed request returns an indistinguishable handle without replacing
    // either the previous attempt or the message in the captured mailbox.
    async function begin(id: Identity, issue = true, signed?: Awaited<ReturnType<typeof login>>): Promise<VerifyGoogle> {
      const email = id.email.toLowerCase();
      const before = delivered(email);
      const body = signed ?? await login(id);
      const result = await expect(202, google, body) as MailboxVerificationRequired;
      assert.ok(result.status === 'mailbox_verification_required' && !('cancellationToken' in result));
      assert.ok(!('token' in result) && !('accountId' in result) && !('email' in result) && !('sub' in result));
      assert.equal(delivered(email), before + Number(issue));
      return { challengeToken: result.challengeToken, installationId: body.installationId, code: latest(email, 'verification') };
    }

    await scenario('verified Gmail and Workspace accounts register directly, third-party addresses must prove current ownership', async () => {
      const gmail = invite('gmail.com');
      const workspace = { ...invite(), hd: 'example.invalid' };
      const sent = messages.length;
      await session(gmail);
      await session(workspace);
      const id = invite();
      registrationEmails.pop();
      await expect(403, google, await login(id), undefined, 'registration_closed');
      registrationEmails.push(id.email);
      await expect(401, google, await login({ ...id, email_verified: false }), undefined, 'invalid_credentials');
      assert.equal(messages.length, sent);
      const signed = await login({ ...id, email: id.email.toUpperCase() });
      const attempt = await begin(id, true, signed);
      const { installationId, challengeToken } = attempt;
      await expect(401, google, signed, undefined, 'invalid_credentials');
      const state = await pending(id.email);
      assert.ok(state?.googleAttemptHash && state.googleAttemptHash !== challengeToken);
      assert.ok(state.googleEmail === id.email && state.googleSub === id.sub && state.googleInstallationId === installationId);
      assert.ok(state.codeHash && state.codeHash !== attempt.code && !JSON.stringify(state).includes(signed.idToken));
      assert.equal(state.expiresAt.getTime(), now + 10 * MINUTE);
      assert.equal(await prisma.account.count({ where: { email: id.email } }), 0);
      assert.equal(await prisma.googleIdentity.count({ where: { sub: id.sub } }), 0);
      assert.equal(await prisma.pendingRegistration.count({ where: { email: id.email } }), 0);
      assert.equal(await prisma.device.count({ where: { installationId } }), 0);
      assert.equal(await prisma.session.count({ where: { installationId } }), 0);
      await revoked(challengeToken);
      await refuseCancel(challengeToken);
      await expect(401, deletion, { code: attempt.code }, challengeToken, 'session_revoked');
      await expect(202, reset, { email: id.email });
      await expect(202, '/v1/auth/codes/resend', { email: id.email });
      assert.equal(messages.length, sent + 1);
      await expect(400, '/v1/auth/password-reset/confirm', { email: id.email, code: attempt.code, newPassword: wrong }, undefined, 'invalid_code');
      await expect(400, complete, { ...attempt, email: id.email }, undefined, 'invalid');
      await expect(400, complete, { ...attempt, sub: randomUUID() }, undefined, 'invalid');
      await invalidCode({ ...attempt, installationId: randomUUID() });
      await invalidCode({ ...attempt, code: incorrect(attempt.code) });
      const results = await Promise.all([request(complete, attempt), request(complete, attempt)]);
      assert.deepEqual(results.map((r) => r.status).sort(), [200, 400]);
      const first = results.find((r) => r.status === 200)?.data as Session;
      await invalidCode(attempt);
      assert.equal(await prisma.account.count({ where: { email: id.email } }), 1);
      assert.equal(await prisma.googleIdentity.count({ where: { accountId: first.accountId, sub: id.sub } }), 1);
      assert.equal(await prisma.device.count({ where: { accountId: first.accountId, installationId } }), 1);
      assert.equal(await prisma.session.count({ where: { device: { accountId: first.accountId } } }), 1);
      await expect(200, account, undefined, first.token);
      registrationEmails.pop();
      assert.ok((await session(id)).accountId === first.accountId);
      assert.equal(messages.length, sent + 1);
    });

    await scenario('a new attempt replaces its handle, subject, installation and code together', async () => {
      const id = invite();
      const first = await begin(id);
      const replacement = { ...id, sub: randomUUID() };
      const next = await begin(replacement);
      assert.ok(next.challengeToken !== first.challengeToken && next.code !== first.code);
      await invalidCode(first);
      await invalidCode({ ...next, challengeToken: first.challengeToken });
      await invalidCode({ ...next, code: first.code });
      await invalidCode({ ...next, installationId: first.installationId });
      const result = await expect(200, complete, next) as Session;
      const owner = await prisma.googleIdentity.findUniqueOrThrow({ where: { accountId: result.accountId } });
      assert.ok(owner.sub === replacement.sub);
      assert.equal(await prisma.device.count({ where: { installationId: first.installationId } }), 0);
      await expect(409, google, await login(id), undefined, 'identity_conflict');
    });

    await scenario('completion rechecks invitations and expires attempts and identity details independently of rate counters', async () => {
      const id = invite();
      const attempt = await begin(id);
      registrationEmails.pop();
      await expect(403, complete, attempt, undefined, 'registration_closed');
      assert.equal(await prisma.account.count({ where: { email: id.email } }), 0);
      assert.equal(await prisma.device.count({ where: { installationId: attempt.installationId } }), 0);
      registrationEmails.push(id.email);
      const expiring = await begin(id);
      const abandoned = invite();
      await begin(abandoned);
      now += 10 * MINUTE;
      await invalidCode(expiring);
      await begin(invite()); // Trigger opportunistic cleanup without modifying this address.
      const state = await pending(abandoned.email);
      assert.ok(state && !state.googleSub && !state.googleEmail && !state.googleInstallationId && !state.googleAttemptHash && !state.codeHash);
      assert.equal(state.sentAt.length, 1);
      await invalidCode(attempt);
    });

    await scenario('resend requires a fresh proof and shares the five-per-hour and ten-per-day budget with password registration', async () => {
      const id = invite();
      const signup = () => expect(202, register, { email: id.email.toUpperCase(), password });
      for (let i = 0; i < 5; i++) await begin(id);
      await signup();
      assert.equal(delivered(id.email), 5);
      assert.equal(await prisma.pendingRegistration.count({ where: { email: id.email } }), 0);
      now += 60 * MINUTE - 1;
      await begin(id, false);
      now++;
      for (let i = 0; i < 4; i++) await begin(id);
      const valid = await begin(id);
      const suppressed = await begin(id, false);
      assert.ok(valid.challengeToken !== suppressed.challengeToken);
      await invalidCode({ ...valid, challengeToken: suppressed.challengeToken });
      await expect(200, complete, valid);
      const daily = invite();
      for (let hour = 0; hour < 2; hour++) {
        for (let i = 0; i < 5; i++) await begin(daily);
        now += 60 * MINUTE;
      }
      await begin(daily, false);
      await expect(202, register, { email: daily.email, password });
      assert.equal(delivered(daily.email), 10);
      now += DAY - 120 * MINUTE;
      await expect(202, register, { email: daily.email, password });
      assert.equal(delivered(daily.email), 11);
    });

    await scenario('five failures exhaust each code and fifteen failures lock both registration methods for 24 hours', async () => {
      const id = invite();
      for (let i = 0; i < 3; i++) {
        const attempt = await begin(id);
        const bad = { ...attempt, code: incorrect(attempt.code) };
        await Promise.all(Array.from({ length: 5 }, () => invalidCode(bad)));
        await invalidCode(attempt);
        const notices = messages.filter((m) => m.email === id.email && m.purpose === 'verification' && m.code === null);
        assert.equal(notices.length, i === 2 ? 1 : 0);
      }
      now += DAY - 1;
      await expect(202, register, { email: id.email, password });
      await begin(id, false);
      assert.equal(delivered(id.email), 3);
      now++;
      await expect(200, complete, await begin(id));
    });

    await scenario('password and Google attempts never consume one another\'s code and share their failure window', async () => {
      const id = invite();
      const email = id.email;
      for (let i = 0; i < 2; i++) {
        const attempt = await begin(id);
        const wrongCode = { ...attempt, code: incorrect(attempt.code) };
        for (let n = 0; n < 5; n++) await invalidCode(wrongCode);
      }
      const abandoned = await begin(id);
      await expect(202, register, { email, password });
      const current = verify(email);
      assert.ok(current.code !== abandoned.code);
      await invalidCode(abandoned);
      await invalidCode({ ...abandoned, code: current.code });
      for (let i = 0; i < 5; i++) {
        await expect(400, '/v1/auth/verify-email', { ...current, code: abandoned.code }, undefined, 'invalid_code');
      }
      const notices = messages.filter((m) => m.email === email && m.purpose === 'verification' && !m.code);
      assert.equal(notices.length, 1);
      await expect(202, '/v1/auth/codes/resend', { email });
      assert.equal(delivered(email), 4);
    });

    await scenario('concurrent password registration cannot transfer a mailbox proof to a password identity', async () => {
      const id = invite();
      const email = id.email;
      const attempt = await begin(id);
      const [registered, completion] = await Promise.all([
        request(register, { email, password }),
        request(complete, attempt),
      ]);
      assert.equal(registered.status, 202);
      if (completion.status === 200) {
        assert.equal(await prisma.pendingRegistration.count({ where: { email } }), 0);
        await expect(401, signIn, credentials(email), undefined, 'invalid_credentials');
        assert.equal(delivered(email), 1);
      } else {
        assert.equal(completion.status, 400);
        assert.equal(delivered(email), 2);
        await expect(200, '/v1/auth/verify-email', verify(email));
        await expect(409, google, await login(id), undefined, 'identity_conflict');
      }
      await invalidCode(attempt);
      assert.equal(await prisma.account.count({ where: { email } }), 1);
      assert.equal(await prisma.googleIdentity.count({ where: { sub: id.sub } }), Number(completion.status === 200));
      assert.equal(await prisma.passwordIdentity.count({ where: { email } }), Number(completion.status !== 200));
    });

    await scenario('a newer account or a pending deletion cannot be overwritten by an outstanding Google proof', async () => {
      for (const deleting of [false, true]) {
        const id = invite();
        const attempt = await begin(id);
        const owner = { ...id, sub: randomUUID(), hd: 'example.invalid' };
        const first = await session(owner);
        if (deleting) await expect(202, deletion, await proof(owner, 'deletion', first.token), first.token);
        await expect(409, complete, attempt, undefined, 'identity_conflict');
        assert.equal(await prisma.account.count({ where: { email: id.email } }), 1);
        assert.equal(await prisma.device.count({ where: { installationId: attempt.installationId } }), 0);
        assert.equal(await prisma.googleIdentity.count({ where: { sub: id.sub } }), 0);
        if (deleting) {
          await deleted(first.token);
          await expect(204, deletion, undefined, await recover(owner));
        }
        assert.ok((await session(owner)).accountId === first.accountId);
      }
    });

    await scenario('explicit linking and registration for the same subject at different addresses have one winner', async () => {
      const id = invite();
      const attempt = await begin(id);
      const other = invite();
      const existing = await activate(other.email);
      const changed = await proof({ ...other, sub: id.sub }, 'link', existing.token);
      const [linked, verified] = await Promise.all([
        request(link, { ...changed, password }, existing.token),
        request(complete, attempt),
      ]);
      assert.ok((linked.status === 204 && verified.status === 409) || (linked.status === 409 && verified.status === 200));
      const winner = verified.status === 200 ? (verified.data as Session).accountId : existing.accountId;
      assert.equal(await prisma.googleIdentity.count({ where: { sub: id.sub, accountId: winner } }), 1);
      assert.equal(await prisma.account.count({ where: { email: id.email } }), Number(verified.status === 200));
      assert.equal(await prisma.device.count({ where: { installationId: attempt.installationId } }), Number(verified.status === 200));
      await expect(200, account, undefined, existing.token);
      assert.ok((await session(id)).accountId === winner);
    });

    await scenario('invitation, verified email and one winning redemption per live nonce', async () => {
      const id = invite('gmail.com');
      registrationEmails.pop();
      const { email } = id;
      await expect(403, google, await login(id), undefined, 'registration_closed');
      registrationEmails.push(id.email);
      await expect(401, google, await login({ ...id, email_verified: false }), undefined, 'invalid_credentials');
      const expired = await login(id);
      now += 5 * MINUTE;
      await expect(401, google, expired, undefined, 'invalid_credentials');
      const body = await login(id);
      await expect(400, google, { ...body, nonce: undefined }, undefined, 'invalid');
      await expect(401, google, { ...body, nonce: await nonce() }, undefined, 'invalid_credentials');
      assert.equal(await prisma.account.count({ where: { email } }), 0);
      const race = await login(id);
      const result = await Promise.all([request(google, race), request(google, { ...race, installationId: randomUUID() })]);
      assert.deepEqual(result.map((r) => r.status).sort(), [200, 401]);
      await expect(401, google, race, undefined, 'invalid_credentials');
      const { accountId } = result.find((r) => r.status === 200)?.data as Session;
      assert.equal(await prisma.session.count({ where: { device: { accountId } } }), 1);
      assert.equal(await prisma.account.count({ where: { email } }), 1);
      assert.equal(await prisma.googleIdentity.count({ where: { accountId, sub: id.sub } }), 1);
    });

    await scenario('Google-only sessions replace, renew, expire and revoke independently of account email changes', async () => {
      const id = invite();
      const installation = randomUUID();
      const first = await expect(200, complete, await begin(id, true, await login(id, installation))) as Session;
      registrationEmails.pop();
      const other = invite();
      const outsider = await activate(other.email);
      const second = await session({ ...id, email: other.email }, installation);
      assert.ok(second.accountId === first.accountId);
      await revoked(first.token);
      const profile = await expect(200, account, undefined, second.token) as Account;
      assert.ok(profile.email === id.email && profile.accountId === first.accountId);
      const idle = await session(id);
      const devices = await expect(200, '/v1/auth/devices', undefined, second.token) as Devices;
      assert.equal(devices.devices.length, 2);
      assert.ok(devices.devices.some((device) => device.current && device.installationId === installation));
      await expect(401, '/v1/auth/password/change', { currentPassword: password, newPassword: wrong }, second.token, 'invalid_credentials');
      await expect(202, reset, { email: id.email });
      assert.equal(messages.filter(({ email }) => email === id.email).length, 1);
      now += DAY;
      const read = () => expect(200, account, undefined, second.token);
      await Promise.all([read(), read()]);
      const row = await prisma.session.findUniqueOrThrow({ where: { installationId: installation } });
      assert.equal(row.expiresAt.getTime(), now + 60 * DAY);
      await expect(200, account, undefined, outsider.token);
      now += 59 * DAY;
      await revoked(idle.token);
      await read();
      const another = await session(id);
      await expect(204, '/v1/auth/sign-out-others', undefined, second.token);
      await revoked(another.token);
      await expect(204, '/v1/auth/sign-out', undefined, second.token);
      await revoked(second.token);
      await expect(200, account, undefined, outsider.token);
    });

    await scenario('authoritative addresses link to a verified account and replace a pending registration safely', async () => {
      const id = invite('gmail.com');
      const original = await activate(id.email);
      await expect(401, google, await login({ ...id, email_verified: false }), undefined, 'invalid_credentials');
      assert.equal(await prisma.googleIdentity.count({ where: { accountId: original.accountId } }), 0);
      const linked = await session({ ...id, email: id.email.toUpperCase() });
      assert.ok(original.accountId === linked.accountId);
      await expect(200, account, undefined, original.token);
      await expect(409, google, await login({ ...id, sub: randomUUID() }), undefined, 'identity_conflict');
      const pending = { ...invite(), hd: 'example.invalid' };
      await expect(202, register, { email: pending.email, password });
      const attempt = verify(pending.email);
      registrationEmails.pop();
      await expect(403, google, await login(pending), undefined, 'registration_closed');
      registrationEmails.push(pending.email);
      const owner = await session(pending);
      const where = { email: pending.email };
      assert.equal(await prisma.pendingRegistration.count({ where }), 0);
      assert.equal(await prisma.passwordIdentity.count({ where }), 0);
      const emailKey = keyedDigest(config.authSecret, 'email', pending.email);
      assert.equal(await prisma.emailChallenge.count({ where: { emailKey, purpose: 'verification', codeHash: { not: null } } }), 0);
      await expect(400, '/v1/auth/verify-email', attempt, undefined, 'invalid_code');
      await expect(401, signIn, credentials(pending.email), undefined, 'invalid_credentials');
      await expect(202, register, { email: pending.email, password });
      assert.equal(await prisma.pendingRegistration.count({ where }), 0);
      await expect(200, account, undefined, owner.token);
    });

    await scenario('password-first link requires matching email, proof and session, never transfers a subject', async () => {
      const id = invite();
      await expect(202, register, { email: id.email, password });
      await expect(409, google, await login(id), undefined, 'identity_conflict');
      const user = await expect(200, '/v1/auth/verify-email', verify(id.email)) as Session;
      const second = await expect(200, signIn, credentials(id.email)) as Session;
      await expect(409, google, await login(id), undefined, 'identity_conflict');
      await expect(401, google + '/nonce', { purpose: 'link' }, undefined, 'session_revoked');
      const linkedProof = async (identity = id) => ({ ...await proof(identity, 'link', user.token), password });
      await expect(401, link, await linkedProof(), second.token, 'invalid_credentials');
      await expect(401, link, await linkedProof({ ...id, email_verified: false }), user.token, 'invalid_credentials');
      const retry = await linkedProof();
      await expect(401, link, { ...retry, password: wrong }, user.token, 'invalid_credentials');
      await expect(401, link, retry, user.token, 'invalid_credentials');
      const other = invite();
      const outsider = await activate(other.email);
      await expect(409, link, await linkedProof(other), user.token, 'identity_conflict');
      const simultaneous = await Promise.all([linkedProof(), linkedProof({ ...id, sub: randomUUID() })]);
      const outcomes = await Promise.all(simultaneous.map((body) => request(link, body, user.token)));
      assert.deepEqual(outcomes.map((r) => r.status).sort(), [204, 409]);
      const { sub } = await prisma.googleIdentity.findFirstOrThrow({ where: { accountId: user.accountId } });
      assert.ok((await session({ ...id, sub })).accountId === user.accountId);
      const stolen = await proof({ ...other, sub }, 'link', outsider.token);
      await expect(409, link, { ...stolen, password }, outsider.token, 'identity_conflict');
      await expect(200, account, undefined, outsider.token);
      await expect(200, account, undefined, second.token);
    });

    await scenario('concurrent registration and independent Google proofs converge on one owner', async () => {
      const id = invite('gmail.com');
      const first = await login(id);
      const second = await login(id);
      const [a, b] = await Promise.all([
        expect(200, google, first), expect(200, google, second),
        expect(202, register, { email: id.email, password }),
      ]);
      assert.ok((a as Session).accountId === (b as Session).accountId);
      const where = { email: id.email };
      assert.equal(await prisma.account.count({ where }), 1);
      assert.equal(await prisma.pendingRegistration.count({ where }), 0);
      assert.equal(await prisma.passwordIdentity.count({ where }), 0);
    });

    await scenario('a proof cannot link after session replacement or while a password account awaits deletion', async () => {
      const id = invite('gmail.com');
      const original = await activate(id.email);
      const { installationId } = await prisma.device.findFirstOrThrow({ where: { accountId: original.accountId } });
      const stale = await proof(id, 'link', original.token);
      const current = await expect(200, signIn, { ...credentials(id.email), installationId }) as Session;
      await expect(401, link, { ...stale, password }, original.token, 'session_revoked');
      const active = await proof(id, 'link', current.token);
      await expect(202, deletion, { password }, current.token);
      await expect(401, link, { ...active, password }, current.token, 'account_deleted');
      await expect(409, google, await login(id), undefined, 'identity_conflict');
      assert.equal(await prisma.googleIdentity.count({ where: { accountId: original.accountId } }), 0);
      const recovery = await expect(202, signIn, credentials(id.email)) as Recovery;
      await expect(204, deletion, undefined, recovery.cancellationToken);
      await revoked(current.token);
    });

    await scenario('deletion code has its own challenge, attempt cap, expiry and single use', async () => {
      const id = invite('gmail.com');
      const { token } = await session(id);
      const send = () => expect(202, deletion + '/code', undefined, token);
      const readCode = () => latest(id.email, 'deletion');
      await expect(400, deletion, {}, token, 'invalid');
      await expect(400, deletion, { password, code: '000000' }, token, 'invalid');
      await expect(401, deletion, { password }, token, 'invalid_credentials');
      await send();
      const invalid = String((Number(readCode()) + 1) % 1_000_000).padStart(6, '0');
      for (let i = 0; i < 5; i++) await expect(400, deletion, { code: invalid }, token, 'invalid_code');
      await expect(400, deletion, { code: readCode() }, token, 'invalid_code');
      await send();
      now += 10 * MINUTE;
      await expect(400, deletion, { code: readCode() }, token, 'invalid_code');
      await send();
      const code = readCode();
      await expect(202, deletion, { code }, token);
      await deleted(token);
      await expect(204, deletion, undefined, await recover(id));
      const fresh = await session(id);
      await expect(400, deletion, { code }, fresh.token, 'invalid_code');
    });

    await scenario('Google deletion requires the linked subject, current session and correct nonce purpose', async () => {
      const id = invite();
      const first = await expect(200, complete, await begin(id)) as Session;
      const second = await session(id);
      const reject = (body: object) => expect(401, deletion, body, first.token, 'invalid_credentials');
      await reject(await proof(id));
      await reject(await proof(id, 'link', first.token));
      await reject(await proof(id, 'deletion', second.token));
      await reject(await proof({ ...id, sub: randomUUID() }, 'deletion', first.token));
      const expired = await proof(id, 'deletion', first.token);
      now += 5 * MINUTE;
      await reject(expired);
      await expect(202, deletion, await proof(id, 'deletion', first.token), first.token);
      await deleted(first.token);
      await deleted(second.token);
      const grant = await recover(id);
      await revoked(grant);
      await refuseCancel(first.token);
      now += 5 * MINUTE;
      await refuseCancel(grant);
      await expect(204, deletion, undefined, await recover(id));
      await revoked(first.token);
      await revoked(second.token);
      assert.ok((await session(id)).accountId === first.accountId);
    });

    await scenario('concurrent sign-in, renewal and deletion cannot restore ordinary access during grace', async () => {
      const id = invite('gmail.com');
      const first = await activate(id.email);
      const second = await session(id);
      const { accountId } = first;
      const active = () => prisma.session.count({ where: { device: { accountId } } });
      now += DAY;
      await expect(401, deletion, { password: wrong }, first.token, 'invalid_credentials');
      await expect(202, reset, { email: id.email });
      const old = latest(id.email, 'reset');
      const [pending, read, racing] = await Promise.all([
        request(deletion, { password }, first.token),
        request(account, undefined, second.token),
        request(signIn, credentials(id.email)),
      ]);
      assert.equal(pending.status, 202);
      assert.ok(read.status === 200 || read.status === 401);
      if (racing.status === 200) {
        await deleted((racing.data as Session).token);
      } else {
        assert.equal(racing.status, 202);
        await revoked((racing.data as Recovery).cancellationToken);
      }
      await deleted(first.token);
      await deleted(second.token);
      await expect(401, '/v1/auth/devices', undefined, second.token, 'account_deleted');
      const sent = messages.length;
      await expect(202, reset, { email: id.email });
      await expect(202, register, { email: id.email, password: wrong });
      assert.equal(messages.length, sent);
      await expect(400, '/v1/auth/password-reset/confirm', { email: id.email, code: old, newPassword: wrong }, undefined, 'invalid_code');
      await expect(401, signIn, { ...credentials(id.email), password: wrong }, undefined, 'invalid_credentials');
      const grant = await expect(202, signIn, credentials(id.email)) as Recovery;
      assert.equal(Date.parse(grant.purgeAt), now + 30 * DAY);
      const another = await recover(id);
      await revoked(grant.cancellationToken);
      await revoked(another);
      assert.equal(await active(), 0);
      const attempts = await Promise.all([grant.cancellationToken, another].map((token) => request(deletion, undefined, token)));
      assert.deepEqual(attempts.map((r) => r.status).sort(), [204, 401]);
      assert.equal(await active(), 0);
      await revoked(first.token);
      await revoked(second.token);
      const fresh = await session(id);
      assert.ok(fresh.accountId === accountId);
      await seedPlanner(prisma, accountId);
      await expect(202, deletion, { password }, fresh.token);
      const blocked = await app.get(Planner).apply({ accountId, deviceId: randomUUID() }, {
        kind: 'edit', changes: [{ entity: 'categories', id: 'work_tasks', action: 'update', values: { name: 'Blocked' } }],
      });
      assert.deepEqual(blocked, { ok: false, code: 'account_unavailable' });
      await refuseCancel(another);
      await refuseCancel(grant.cancellationToken);
      now += 30 * DAY - 1;
      const lastChance = await recover(id);
      await expect(204, deletion, undefined, lastChance);
      await assertPlannerCount(prisma, accountId, 1);
      now++;
      assert.equal(await purge(), 0);
      assert.ok((await session(id)).accountId === accountId);
    });

    await scenario('at 30 days purge wins, rolls back interrupted work, retries safely and preserves the new device owner', async () => {
      const id = invite('gmail.com');
      const original = await activate(id.email);
      const installation = randomUUID();
      const { token, accountId } = await session(id, installation);
      const outsider = invite('gmail.com');
      await seedPlanner(prisma, accountId);
      await expect(202, deletion, { password }, original.token);
      const replacement = await session(outsider, installation);
      await seedPlanner(prisma, replacement.accountId);
      await deleted(token);
      now += 30 * DAY - 1;
      assert.equal(await purge(), 0);
      const last = await recover(id);
      now++;
      await expect(401, signIn, credentials(id.email), undefined, 'account_deleted');
      await expect(401, google, await login(id), undefined, 'account_deleted');

      // Throw after account cascade but before commit, without interrupting the
      // suite's lock connection or installing any objects in the database.
      const interrupted = prisma.$extends({
        query: {
          account: {
            async delete({ args, query }) {
              await query(args);
              throw new Error('test interruption');
            },
          },
        },
      });
      await assert.rejects(purgeDue(interrupted as unknown as typeof prisma, clock, config), /test interruption/);
      await assertPlannerCount(prisma, accountId, 1);
      const where = { accountId };
      assert.equal(await prisma.googleIdentity.count({ where }), 1);
      assert.equal(await prisma.passwordIdentity.count({ where }), 1);
      assert.ok(await prisma.deletedSession.count({ where }) > 0);
      const emailKey = keyedDigest(config.authSecret, 'email', id.email);
      const challengeCount = () => prisma.emailChallenge.count({ where: { emailKey } });
      assert.ok(await challengeCount() > 0);
      const [a, b] = await Promise.all([purge(), purge(), refuseCancel(last)]);
      assert.equal(a + b, 1);
      await assertPlannerCount(prisma, accountId, 0);
      await assertPlannerCount(prisma, replacement.accountId, 1);
      assert.equal(await purge(), 0);
      assert.equal(await prisma.account.count({ where: { id: accountId } }), 0);
      assert.equal(await prisma.googleIdentity.count({ where }), 0);
      assert.equal(await prisma.passwordIdentity.count({ where }), 0);
      assert.equal(await prisma.device.count({ where }), 0);
      assert.equal(await prisma.cancellation.count({ where }), 0);
      assert.equal(await prisma.deletedSession.count({ where }), 0);
      assert.equal(await challengeCount(), 0);
      await revoked(token);
      await revoked(original.token);
      await refuseCancel(last);
      const profile = await expect(200, account, undefined, replacement.token) as Account;
      assert.ok(profile.accountId === replacement.accountId && profile.email === outsider.email);
      assert.ok((await session(id)).accountId !== accountId);
    });

    await scenario('D-226: a verified Google name fills an empty account name at creation, mailbox proof, sign-in and linking, and never replaces one', async () => {
      const nameOf = async (token: string) => (await expect(200, account, undefined, token) as Account).displayName;
      // Creation, then a changed claim.
      const gmail = invite('gmail.com');
      const created = await session({ ...gmail, name: '  Ada   Example ' });
      assert.equal(await nameOf(created.token), 'Ada Example');
      const renamedAtGoogle = await session({ ...gmail, name: 'Other Claim' });
      assert.equal(await nameOf(renamedAtGoogle.token), 'Ada Example');
      await expect(200, rename, { displayName: 'Chosen' }, renamedAtGoogle.token);
      assert.equal(await nameOf((await session({ ...gmail, name: 'Other Claim' })).token), 'Chosen');

      // A missing or unusable claim never fails the sign-in; a later usable one fills the name.
      const plain = invite('gmail.com');
      for (const name of [undefined, 7, '', ' \n ', 'a\u0007b', { given: 'Ada' }]) {
        assert.equal(await nameOf((await session({ ...plain, name })).token), null);
      }
      const filled = await session({ ...plain, name: 'x'.repeat(99) + ' ' + 'y'.repeat(50) });
      assert.equal(await nameOf(filled.token), 'x'.repeat(99), 'a long claim is cut to 100 code points and trimmed');

      // The third-party mailbox proof keeps the name of its own attempt.
      const third = invite();
      await begin({ ...third, name: 'First Attempt' });
      const attempt = await begin({ ...third, name: 'Second Attempt' });
      assert.equal((await pending(third.email))?.googleName, 'Second Attempt');
      const proven = await expect(200, complete, attempt) as Session;
      assert.equal(await nameOf(proven.token), 'Second Attempt');
      assert.equal((await pending(third.email))?.googleName, null, 'the consumed attempt keeps a name');

      // An authoritative sign-in drops an unproven registration together with its name.
      const claimed = invite('gmail.com');
      await expect(202, register, { email: claimed.email, password, displayName: 'Typed by a stranger' });
      assert.equal(await nameOf((await session(claimed)).token), null);

      // Linking: by an authoritative sign-in and explicitly, filling only an empty name.
      const byEmail = invite('gmail.com');
      await activate(byEmail.email);
      assert.equal(await nameOf((await session({ ...byEmail, name: 'Linked By Email' })).token), 'Linked By Email');
      for (const own of [null, 'Own Name']) {
        const id = invite();
        const { token } = await activate(id.email);
        if (own) await expect(200, rename, { displayName: own }, token);
        const body = async (name?: string) => {
          const { idToken, nonce: used } = await proof({ ...id, ...(name && { name }) }, 'link', token);
          return { password, idToken, nonce: used };
        };
        await expect(204, link, await body(), token);
        assert.equal(await nameOf(token), own, 'a missing claim changes nothing');
        await expect(204, link, await body('Linked Name'), token);
        assert.equal(await nameOf(token), own ?? 'Linked Name');
      }

      // The same name on another subject is another account, and a name never resolves a conflict.
      const twin = await session({ ...invite('gmail.com'), name: 'Ada Example' });
      assert.ok(twin.accountId !== created.accountId);
      await expect(409, google, await login({ ...gmail, sub: randomUUID(), name: 'Chosen' }), undefined, 'identity_conflict');
      for (const name of ['Ada Example', 'Second Attempt', 'Linked Name', 'Typed by a stranger']) assert.ok(!log.text().includes(name), 'a name reached the logs');
    });

    await scenario('Google and recovery credentials stay out of request and application logs', async () => {
      const lines = log.text();
      for (const secret of sensitive) assert.ok(!lines.includes(secret), 'private authentication data in logs');
      for (const { code } of messages) {
        if (code !== null) assert.ok(!lines.includes(JSON.stringify(code)), 'private code in logs');
      }
    });
  } finally {
    await app.close();
  }
}
