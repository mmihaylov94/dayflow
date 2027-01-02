// Shared by the external and container modes. Exercise actual Nest routing, generated input
// validation, PostgreSQL transactions and response contracts. No SMTP connections or real timeouts.
import assert from 'node:assert/strict';
import { randomBytes, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';

import { AppModule } from '../../src/app.module.js';
import type { Account, Devices, Session } from '../../src/auth/contract.js';
import { Clock } from '../../src/common/clock.js';
import { configureApp } from '../../src/configure-app.js';
import { PRISMA_CLIENT } from '../../src/database/prisma.js';
import { MailService } from '../../src/mail/mail.service.js';
import { memoryLogger, testConfig } from '../support/app.js';
import { loadContract } from '../support/contract.js';
import { createRunClient } from '../support/database-session.js';
import { withRedaction } from '../support/database-target.js';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;
type Purpose = 'verification' | 'reset';
/** The one operation outside `/v1/auth`: `PATCH /v1/account`. */
const RENAME = 'rename';

class CapturedMail {
  readonly messages: { email: string; purpose: Purpose; code: string | null }[] = [];

  send(email: string, purpose: Purpose, code: string | null): void {
    this.messages.push({ email, purpose, code });
  }

  codes(email: string, purpose: Purpose = 'verification'): string[] {
    return this.messages.flatMap((message) =>
      message.email === email && message.purpose === purpose && message.code !== null ? [message.code] : [],
    );
  }

  latest(email: string, purpose: Purpose = 'verification'): string {
    const code = this.codes(email, purpose).at(-1);
    assert.ok(code && /^[0-9]{6}$/.test(code), 'expected a captured six-digit code');
    return code;
  }
}

function incorrect(code: string): string {
  return String((Number(code) + 1) % 1_000_000).padStart(6, '0');
}

export async function runAuthScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const prisma = createRunClient(url, schema);
  const mailbox = new CapturedMail();
  let time = Date.UTC(2033, 0, 1);
  const registrationEmails: string[] = [];
  const invite = () => {
    const email = `test.${registrationEmails.length}@example.invalid`;
    registrationEmails.push(email);
    return email;
  };
  const log = memoryLogger();
  const config = testConfig({ registrationEmails });
  const contract = await loadContract();
  const module = await Test.createTestingModule({ imports: [AppModule.register(config, log.logger)] })
    .overrideProvider(PRISMA_CLIENT).useValue(prisma)
    .overrideProvider(Clock).useValue({ now: () => new Date(time) })
    .overrideProvider(MailService).useValue(mailbox)
    .compile();
  const app = module.createNestApplication<NestExpressApplication>({ bufferLogs: true });
  try {
    await configureApp(app);
    await app.listen(0, '127.0.0.1');
    const base = (await app.getUrl()).replace('[::1]', '127.0.0.1');
    assert.ok(app.get(PRISMA_CLIENT) === prisma, 'auth must use the scoped run client');
    assert.ok(app.get(MailService) === mailbox, 'auth must never send external email');

    const password = randomBytes(9).toString('base64url'); // exactly 12 code points
    const replacement = randomBytes(96).toString('base64url'); // exactly 128
    const secrets = new Set([password, replacement, config.authSecret]);
    function scrub(text: string): string {
      for (const secret of secrets) text = text.replaceAll(secret, '[private]');
      return redact(text.replace(/\d{6}/g, '[private]'));
    }
    const scenario = (name: string, body: () => Promise<void>) =>
      context.test(name, () => withRedaction(scrub, async () => {
        time += DAY * 2;
        await body();
      }));

    // Assert responses against OpenAPI, including errors and empty responses. Never compare a
    // raw response, code or token in an assertion that could echo the secret on failure.
    async function request(route: string, body?: object, token?: string, forwarded?: string) {
      const path = route === RENAME ? '/v1/account' : '/v1/auth/' + route;
      const method = route === RENAME ? 'PATCH' : route === 'devices' || route === 'account' ? 'GET' : 'POST';
      const headers = new Headers();
      if (token) headers.set('Authorization', 'Bearer ' + token);
      if (body) headers.set('Content-Type', 'application/json');
      if (forwarded) headers.set('X-Forwarded-For', forwarded);
      const response = await fetch(base + path, { method, headers, body: JSON.stringify(body) });
      const data = await contract.checkResponse(method, path, response);
      const status = response.status;
      if (status >= 400) {
        const problem = data as { requestId: string; code: string };
        assert.ok(problem.requestId === response.headers.get('x-request-id'));
        return { status, code: problem.code, data };
      }
      if (status === 200 && (route === 'sign-in' || route === 'verify-email')) secrets.add((data as Session).token);
      return { status, code: undefined, data };
    }

    async function expect(status: number, route: string, body?: object, token?: string, code?: string) {
      const response = await request(route, body, token);
      assert.equal(response.status, status, route + ' returned HTTP ' + response.status);
      assert.ok(response.code === code, route + ' returned an unexpected problem code');
      return response.data;
    }

    const register = (email: string, value = password) => expect(202, 'register', { email, password: value });
    const resend = (email: string) => expect(202, 'codes/resend', { email });
    const reset = (email: string) => expect(202, 'password-reset/request', { email });
    const rejected = (token: string) => expect(401, 'account', undefined, token, 'session_revoked');
    const signIn = async (email: string, installationId: string = randomUUID(), value = password) =>
      (await expect(200, 'sign-in', { email, installationId, password: value })) as Session;
    async function activate(email: string, installationId: string = randomUUID()) {
      await register(email);
      return (await expect(200, 'verify-email', { email, installationId, password, code: mailbox.latest(email) })) as Session;
    }

    await scenario('invitation, normalization, password boundaries and verification before binding', async () => {
      const email = invite();
      const installationId = randomUUID();
      const unknown = email.replace('.', '');
      const before = await prisma.account.count();
      const refused = await expect(403, 'register', { email: unknown, password }, undefined, 'registration_closed');
      assert.ok((refused as { detail: string }).detail === 'Dayflow registration is invite-only for now.');
      for (const value of [password.slice(1), replacement + 'x']) {
        await expect(400, 'register', { email, password: value }, undefined, 'invalid');
      }
      await expect(400, 'register', { email: 'malformed', password }, undefined, 'invalid');
      await register('  ' + email.toUpperCase() + ' ');
      assert.equal(mailbox.codes(email).length, 1);
      assert.equal(await prisma.account.count(), before);
      assert.equal(await prisma.session.count(), 0);
      assert.equal(await prisma.device.count(), 0);
      const pending = await prisma.pendingRegistration.findUniqueOrThrow({ where: { email } });
      assert.ok(pending.passwordHash.startsWith('$argon2id$'));
      const challenge = await prisma.emailChallenge.findFirstOrThrow();
      assert.ok(challenge.codeHash && challenge.codeHash !== mailbox.latest(email));
      assert.ok(!challenge.codeHistory.includes(mailbox.latest(email)));
      for (const address of [email, unknown]) {
        await expect(401, 'sign-in', { email: address, password, installationId }, undefined, 'invalid_credentials');
        await reset(address);
        assert.equal(mailbox.codes(address, 'reset').length, 0);
      }
      await resend(unknown);
      assert.equal(mailbox.codes(unknown).length, 0);
      const original = mailbox.latest(email);
      await register(email, replacement);
      const second = mailbox.latest(email);
      const proof = { email, installationId, password: replacement, code: second };
      await expect(400, 'verify-email', { ...proof, password }, undefined, 'invalid_code');
      await expect(400, 'verify-email', { ...proof, code: original }, undefined, 'invalid_code');
      await resend(email);
      await expect(400, 'verify-email', proof, undefined, 'invalid_code');
      proof.code = mailbox.latest(email);
      time += 10 * MINUTE;
      await expect(400, 'verify-email', proof, undefined, 'invalid_code');
      await resend(email);
      proof.code = mailbox.latest(email);
      registrationEmails.pop();
      await expect(403, 'verify-email', proof, undefined, 'registration_closed');
      registrationEmails.push(email);
      const results = await Promise.all([request('verify-email', proof), request('verify-email', proof)]);
      assert.deepEqual(results.map((result) => result.status).sort(), [200, 400]);
      const first = results.find((result) => result.status === 200)?.data as Session;
      await expect(400, 'verify-email', proof, undefined, 'invalid_code');
      assert.equal(await prisma.account.count(), before + 1);
      assert.equal(await prisma.session.count(), 1);
      assert.equal(await prisma.pendingRegistration.count({ where: { email } }), 0);
      const identity = await prisma.passwordIdentity.findUniqueOrThrow({ where: { email } });
      assert.ok(identity.accountId === first.accountId && identity.passwordHash.startsWith('$argon2id$'));
      const stored = await prisma.session.findUniqueOrThrow({ where: { installationId } });
      assert.ok(stored.tokenHash !== first.token);
      const account = await expect(200, 'account', undefined, first.token) as Account;
      assert.ok(account.accountId === first.accountId && account.email === email);
      await rejected(stored.tokenHash);
      await register(email);
      await resend(email);
      assert.equal(mailbox.codes(email).length, 4);
      registrationEmails.pop();
      await expect(403, 'register', { email, password }, undefined, 'registration_closed');
      await expect(401, 'sign-in', { email, password, installationId }, undefined, 'invalid_credentials');
      const session = await signIn(email, installationId, replacement);
      assert.ok(session.accountId === first.accountId);
      await rejected(first.token);
      await reset(email);
      assert.equal(mailbox.codes(email, 'reset').length, 1);
      registrationEmails.push(email);
    });

    await scenario('concurrent registration and resend share rolling hourly and daily budgets', async () => {
      const email = invite();
      const burst = async () => Promise.all(Array.from({ length: 6 }, () => resend(email)));
      await Promise.all([register(email), register(email.toUpperCase())]);
      assert.equal(await prisma.pendingRegistration.count({ where: { email } }), 1);
      await burst();
      assert.equal(mailbox.codes(email).length, 5);
      await register(email, replacement);
      time += HOUR - 1;
      await resend(email);
      assert.equal(mailbox.codes(email).length, 5);
      time += 2;
      await burst();
      assert.equal(mailbox.codes(email).length, 10);
      time += HOUR;
      await resend(email);
      assert.equal(mailbox.codes(email).length, 10);
      time += DAY;
      await resend(email);
      assert.equal(mailbox.codes(email).length, 11);
      await expect(200, 'verify-email', { email, password, code: mailbox.latest(email), installationId: randomUUID() });
    });

    await scenario('five wrong attempts exhaust one code, fifteen lock the flow with one notice for a full day', async () => {
      const email = invite();
      const registration = { email, password, installationId: randomUUID() };
      await register(email);
      for (let index = 0; index < 3; index++) {
        if (index) await resend(email);
        const code = mailbox.latest(email);
        const fail = () => expect(400, 'verify-email', { ...registration, code: incorrect(code) }, undefined, 'invalid_code');
        await Promise.all(Array.from({ length: 5 }, fail));
        await expect(400, 'verify-email', { ...registration, code }, undefined, 'invalid_code');
        const notices = mailbox.messages.filter((m) => m.email === email && m.code === null);
        assert.equal(notices.length, index === 2 ? 1 : 0);
        time += MINUTE;
      }
      await resend(email);
      await register(email);
      assert.equal(mailbox.codes(email).length, 3);
      time += DAY - 2 * MINUTE;
      await resend(email);
      assert.equal(mailbox.codes(email).length, 3);
      time += 2 * MINUTE;
      await resend(email);
      assert.equal(mailbox.codes(email).length, 4);
      await expect(200, 'verify-email', { ...registration, code: mailbox.latest(email) });
    });

    await scenario('password reset is single-use, time-bound, and revokes sessions including concurrent sign-ins', async () => {
      const email = invite();
      const first = await activate(email);
      const second = await signIn(email);
      const route = 'password-reset/confirm';
      await reset(email);
      const change = { email, newPassword: replacement, code: mailbox.latest(email, 'reset') };
      await reset(email);
      await expect(400, route, change, undefined, 'invalid_code');
      change.code = mailbox.latest(email, 'reset');
      time += 10 * MINUTE;
      await expect(400, route, change, undefined, 'invalid_code');
      await reset(email);
      change.code = mailbox.latest(email, 'reset');
      await expect(400, route, { ...change, code: incorrect(change.code) }, undefined, 'invalid_code');
      await expect(200, 'account', undefined, first.token);
      const [a, b, racing] = await Promise.all([
        request(route, change),
        request(route, change),
        request('sign-in', { email, password, installationId: randomUUID() }),
      ]);
      assert.deepEqual([a.status, b.status].sort(), [204, 400]);
      assert.ok(racing.status === 200 || racing.status === 401);
      if (racing.status === 200) await rejected((racing.data as Session).token);
      await expect(400, route, change, undefined, 'invalid_code');
      await rejected(first.token);
      await rejected(second.token);
      await expect(401, 'sign-in', { email, password, installationId: randomUUID() }, undefined, 'invalid_credentials');
      const current = await signIn(email, randomUUID(), replacement);
      assert.ok(current.accountId === first.accountId);
    });

    await scenario('reset caps and lock survive replacement, and leave the actual password usable', async () => {
      const email = invite();
      await activate(email);
      await Promise.all(Array.from({ length: 6 }, () => reset(email)));
      assert.equal(mailbox.codes(email, 'reset').length, 5);
      time += HOUR + 1;
      for (let i = 0; i < 3; i++) {
        await reset(email);
        const code = mailbox.latest(email, 'reset');
        const fail = () => expect(400, 'password-reset/confirm', { email, code: incorrect(code), newPassword: replacement }, undefined, 'invalid_code');
        await Promise.all(Array.from({ length: 5 }, fail));
        await expect(400, 'password-reset/confirm', { email, code, newPassword: replacement }, undefined, 'invalid_code');
      }
      await reset(email);
      assert.equal(mailbox.codes(email, 'reset').length, 8);
      assert.equal(mailbox.messages.filter((m) => m.email === email && m.purpose === 'reset' && m.code === null).length, 1);
      await signIn(email);
      time += DAY + 1;
      await reset(email);
      assert.equal(mailbox.codes(email, 'reset').length, 9);
    });

    await scenario('installation replacement, account isolation, password change, remote and current logout', async () => {
      const email = invite();
      const installationId = randomUUID();
      const current = await activate(email, installationId);
      const secondId = randomUUID();
      const outsider = await activate(invite());
      const pair = await Promise.all([signIn(email, secondId), signIn(email, secondId)]);
      const reads = await Promise.all(pair.map(({ token }) => request('account', undefined, token)));
      assert.deepEqual(reads.map((read) => read.status).sort(), [200, 401]);
      const devices = (await expect(200, 'devices', undefined, current.token)) as Devices;
      assert.equal(devices.devices.length, 2);
      assert.ok(devices.devices.some((device) => device.current && device.installationId === installationId));
      assert.ok(devices.devices.some((device) => !device.current && device.installationId === secondId));
      await reset(email);
      const oldCode = mailbox.latest(email, 'reset');
      const change = { currentPassword: password, newPassword: replacement };
      await expect(401, 'password/change', { ...change, currentPassword: replacement }, current.token, 'invalid_credentials');
      await expect(204, 'password/change', change, current.token);
      for (const other of pair) await rejected(other.token);
      await expect(400, 'password-reset/confirm', { email, code: oldCode, newPassword: password }, undefined, 'invalid_code');
      await expect(401, 'sign-in', { email, password, installationId }, undefined, 'invalid_credentials');
      const second = await signIn(email, secondId, replacement);
      time += DAY;
      const [access, revoke] = await Promise.all([
        request('account', undefined, second.token),
        request('sign-out-others', undefined, current.token),
      ]);
      assert.ok(access.status === 200 || access.status === 401);
      assert.equal(revoke.status, 204);
      await rejected(second.token);
      await expect(200, 'account', undefined, current.token);
      await expect(204, 'sign-out', undefined, current.token);
      await rejected(current.token);
      await expect(200, 'account', undefined, outsider.token);
    });

    await scenario('sessions renew once per day under concurrency, expire when idle and stop at one year', async () => {
      const email = invite();
      const installationId = randomUUID();
      const { token } = await activate(email, installationId);
      const idle = await signIn(email);
      const stored = () => prisma.session.findUniqueOrThrow({ where: { installationId } });
      const start = time;
      const read = () => expect(200, 'account', undefined, token);
      assert.equal((await stored()).expiresAt.getTime(), start + 60 * DAY);
      time += DAY - 1;
      await read();
      assert.equal((await stored()).renewedAt.getTime(), start);
      time++;
      await Promise.all([read(), read()]);
      assert.equal((await stored()).renewedAt.getTime(), time);
      time += HOUR;
      await read();
      assert.equal((await stored()).expiresAt.getTime(), start + 61 * DAY);
      time = start + 60 * DAY;
      await rejected(idle.token);
      await read();
      for (let days = 110; days <= 360; days += 50) {
        time = start + days * DAY;
        await read();
      }
      assert.equal((await stored()).expiresAt.getTime(), start + 365 * DAY);
      time = start + 365 * DAY;
      await rejected(token);
    });

    await scenario('email attempt limits use normalized addresses and hold under concurrent requests', async () => {
      const email = invite();
      const { token } = await activate(email);
      for (const address of [email, 'unknown@example.invalid']) {
        const failed = () => request('sign-in', { email: address, password: replacement, installationId: randomUUID() });
        for (let i = 0; i < 9; i++) assert.equal((await failed()).status, 401);
        const pair = await Promise.all([failed(), request('sign-in', {
          email: ' ' + address.toUpperCase(), password: replacement, installationId: randomUUID(),
        })]);
        assert.deepEqual(pair.map((result) => result.status).sort(), [401, 429]);
      }
      const wrong = { currentPassword: replacement, newPassword: password };
      for (let i = 0; i < 10; i++) await expect(401, 'password/change', wrong, token, 'invalid_credentials');
      await expect(429, 'password/change', wrong, token, 'rate_limited');
      time += 15 * MINUTE + 1;
      await signIn(email);
    });

    await scenario('D-226: the registered name reaches the account, PATCH replaces it, and it never identifies anyone', async () => {
      const email = invite();
      const installationId = randomUUID();
      const verify = async () => (await expect(200, 'verify-email', { email, installationId, password, code: mailbox.latest(email) })) as Session;
      await expect(202, 'register', { email, password, displayName: 'Dropped name' });
      await expect(202, 'register', { email, password, displayName: '  Ada \t Example\n' });
      const { token, accountId } = await verify();
      assert.deepEqual(await expect(200, 'account', undefined, token), { accountId, email, displayName: 'Ada Example' });
      assert.deepEqual(await expect(200, RENAME, { displayName: ' \u00a0Grace  Example ' }, token), { accountId, email, displayName: 'Grace Example' });
      const long = '\u{1F33F}'.repeat(100);
      assert.deepEqual(await expect(200, RENAME, { displayName: long }, token), { accountId, email, displayName: long });
      for (const displayName of ['', ' \n ', long + 'x', 'a\u0007b', 'a\u0000b', 'a\ud800', null, 7]) {
        await expect(400, RENAME, { displayName }, token, 'invalid');
      }
      await expect(400, RENAME, {}, token, 'invalid');
      await expect(400, RENAME, { displayName: 'Ada', email }, token, 'invalid');
      await expect(401, RENAME, { displayName: 'Ada' }, undefined, 'session_revoked');
      assert.equal(((await expect(200, 'account', undefined, token)) as Account).displayName, long);

      // 3.0.0 sends no name. Two accounts may share one, and it opens neither.
      const other = await activate(invite());
      assert.equal(((await expect(200, 'account', undefined, other.token)) as Account).displayName, null);
      await expect(200, RENAME, { displayName: 'Ada Example' }, other.token);
      await expect(200, RENAME, { displayName: 'Ada Example' }, token);
      await expect(400, 'sign-in', { email: 'Ada Example', installationId, password }, undefined, 'invalid');

      // A later registration without a name clears the earlier pending one.
      const plain = invite();
      await expect(202, 'register', { email: plain, password, displayName: 'Someone else' });
      const unnamed = await activate(plain);
      assert.equal(((await expect(200, 'account', undefined, unnamed.token)) as Account).displayName, null);

      const replies = await Promise.all(Array.from({ length: 121 }, () => request(RENAME, { displayName: 'Ada Example' }, token)));
      assert.ok(replies.some((reply) => reply.code === 'rate_limited'), 'the name change has no rate limit');
      time += MINUTE + 1;
      assert.ok(!log.text().includes('Ada Example') && !log.text().includes('Someone else'), 'a name reached the logs');
    });

    await scenario('socket IP limits ignore forged forwarding headers and reset after one minute', async () => {
      const { token } = await activate(invite());
      const get = (i: number) => request('account', undefined, token, '192.0.2.' + i);
      for (let i = 1; i < 120; i += 7) {
        const batch = await Promise.all(Array.from({ length: 7 }, (_, j) => get(i + j)));
        assert.ok(batch.every(({ status }) => status === 200), 'IP budget exhausted early');
      }
      const pair = await Promise.all([get(120), get(121)]);
      assert.deepEqual(pair.map((result) => result.status).sort(), [200, 429]);
      await expect(429, 'account', undefined, token, 'rate_limited');
      await expect(200, 'devices', undefined, token);
      time += MINUTE + 1;
      await expect(200, 'account', undefined, token);
    });

    await scenario('V3-18: behind a trusted proxy each forwarded client has its own IP limit', async () => {
      const { token } = await activate(invite());
      const proxied = await Test.createTestingModule({
        imports: [AppModule.register({ ...config, trustedProxyAddresses: ['127.0.0.1'] }, log.logger)],
      }).overrideProvider(PRISMA_CLIENT).useValue(prisma)
        .overrideProvider(Clock).useValue({ now: () => new Date(time) })
        .overrideProvider(MailService).useValue(mailbox)
        .compile();
      const behind = proxied.createNestApplication<NestExpressApplication>({ bufferLogs: true });
      try {
        await configureApp(behind);
        await behind.listen(0, '127.0.0.1');
        const url = (await behind.getUrl()).replace('[::1]', '127.0.0.1') + '/v1/auth/account';
        const status = async (forwarded: string) => {
          const response = await fetch(url, { headers: { Authorization: 'Bearer ' + token, 'X-Forwarded-For': forwarded } });
          await response.arrayBuffer();
          return response.status;
        };
        // The first entry is what a client sent itself: changing it never gives a new budget.
        for (let i = 0; i < 120; i += 10) {
          const batch = await Promise.all(Array.from({ length: 10 }, (_, j) => status(`203.0.113.${i + j}, 198.51.100.1`)));
          assert.ok(batch.every((code) => code === 200), 'IP budget exhausted early');
        }
        assert.equal(await status('203.0.113.200, 198.51.100.1'), 429);
        assert.equal(await status('198.51.100.2'), 200, 'another client has its own budget');
      } finally {
        await behind.close();
      }
    });

    await scenario('HTTP logs contain no credentials, codes or private addresses', async () => {
      const lines = log.text();
      for (const secret of [...secrets, ...registrationEmails]) assert.ok(!lines.includes(secret), 'private auth value in logs');
      // Exact strings only: a six-digit substring can occur by chance in timestamps and UUIDs.
      for (const { code } of mailbox.messages) {
        if (code !== null) assert.ok(!lines.includes(JSON.stringify(code)), 'email code in logs');
      }
    });
  } finally {
    await app.close();
  }
}
