// The live backend (V3-14, test/live and `scripts/integration.ts external --suite live`), as far as it needs
// no database: arguments, refusals, the time limit on a fake clock, ports, the code file, the control server
// and the application's test doubles. The runner tests use a temporary checkout, so no .env file is read, and
// every refusal happens before a port is opened. Uses the tests already compiled into dist-test.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import http from 'node:http';
import net, { type AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test, type TestContext } from 'node:test';

import { GoogleService } from '../../src/auth/google.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { startBackend } from '../live/backend.js';
import { type LiveActions, startControl } from '../live/control.js';
import { assertPortFree, CodeFileMail, type StopOptions, StopRequest, waitForStop } from '../live/lifecycle.js';
import { API_PORT, CLEANUP_GRACE_MS, CODES_FILE, CONTROL_PORT, invitedEmails, MAX_MINUTES, parseMinutes, PERSONAS } from '../live/settings.js';
import { BACKEND_ROOT, memoryLogger } from '../support/app.js';
import { DEFAULT_LOCK_TIMEOUT_MS } from '../support/database-target.js';

const MINUTE = 60_000;

function temporaryDirectory(context: TestContext): string {
  const directory = mkdtempSync(path.join(tmpdir(), 'dayflow-live-'));
  context.after(() => rmSync(directory, { recursive: true, force: true }));
  return directory;
}

/** Runs node in a temporary checkout without any .env file, with only the given database settings. */
function runNode(context: TestContext, args: string[], settings: NodeJS.ProcessEnv = {}): { status: number | null; output: string } {
  const parent = temporaryDirectory(context);
  const checkout = path.join(parent, 'checkout');
  mkdirSync(path.join(checkout, 'apps', 'backend'), { recursive: true });
  const removed = new Set(['TEST_DATABASE_URL', 'DATABASE_URL', 'NODE_TEST_CONTEXT', 'DAYFLOW_INTEGRATION_MODE']);
  const env = {
    ...Object.fromEntries(Object.entries(process.env).filter(([name]) => !removed.has(name))),
    DAYFLOW_INTEGRATION_CHECKOUT: checkout, GIT_CEILING_DIRECTORIES: parent, ...settings,
  };
  const result = spawnSync(process.execPath, args, { cwd: BACKEND_ROOT, env, encoding: 'utf8', timeout: 120_000 });
  return { status: result.status, output: `${result.stdout}${result.stderr}` };
}

const LIVE = ['scripts/integration.ts', 'external', '--suite', 'live', '--skip-build'];

test('the time limit is 14 minutes, can only be shortened and leaves room for a waiting integration run', () => {
  assert.equal(parseMinutes([]), 14);
  assert.equal(parseMinutes(['--minutes', '2']), 2);
  for (const args of [['--minutes'], ['--minutes', '0'], ['--minutes', '15'], ['--minutes', '1.5'], ['--minutes', '-1'], ['2'], ['--port', '3000'], ['--minutes', '2', '--minutes', '3']]) {
    assert.throws(() => parseMinutes(args), /--minutes <1-14>/, args.join(' '));
  }
  assert.ok(MAX_MINUTES * MINUTE + CLEANUP_GRACE_MS < DEFAULT_LOCK_TIMEOUT_MS);
});

test('the runner refuses container mode and wrong options before anything is built or started', (context) => {
  const script = 'scripts/integration.ts';
  const container = runNode(context, [script, 'container', '--suite', 'live', '--skip-build']);
  assert.equal(container.status, 2, container.output);
  assert.match(container.output, /--suite live runs only in external mode/);
  for (const args of [
    ['external', '--minutes', '2'], ['external', '--suite', 'bench', '--minutes', '2'], ['external', '--suite', 'live', '--minutes', '15'],
    ['external', '--suite', 'live', '--minutes'], ['external', '--suite', 'live', '--suite', 'live'], ['external', '--suite', 'live', '--port', '3000'],
  ]) {
    const result = runNode(context, [script, ...args]);
    assert.equal(result.status, 2, `${args.join(' ')}: ${result.output}`);
    assert.match(result.output, /external --suite live \[--minutes <1-14>\]/);
  }
});

test('the live suite starts only through the guard: no configuration, dayflow or an unsafe target ends it', (context) => {
  const secret = 'not-a-real-password';
  const development = `postgresql://dayflow:${secret}@db.invalid:5432/dayflow`;
  const cases: [string, NodeJS.ProcessEnv, RegExp][] = [
    ['nothing configured', {}, /TEST_DATABASE_URL is not set/],
    ['only the development database', { DATABASE_URL: development }, /TEST_DATABASE_URL is not set/],
    ['the development database as the target', { TEST_DATABASE_URL: development }, /names the development database/],
    ['another database', { TEST_DATABASE_URL: `postgresql://dayflow_test:${secret}@db.invalid:5432/other` }, /must name the database dayflow_test/],
    ['another role', { TEST_DATABASE_URL: `postgresql://postgres:${secret}@db.invalid:5432/dayflow_test` }, /as the role dayflow_test/],
    ['a chosen schema', { TEST_DATABASE_URL: `postgresql://dayflow_test:${secret}@db.invalid:5432/dayflow_test?schema=public` }, /"schema", which is not allowed/],
  ];
  for (const [name, settings, expected] of cases) {
    const result = runNode(context, LIVE, settings);
    assert.equal(result.status, 1, `${name}: ${result.output}`);
    assert.match(result.output, expected, name);
    assert.ok(!result.output.includes(secret) && !result.output.includes('db.invalid'), `${name}: a connection detail was printed`);
    assert.doesNotMatch(result.output, /taking the shared lock|Backend:/, name);
  }
  const direct = runNode(context, ['dist-test/test/live/main.js'], { TEST_DATABASE_URL: development });
  assert.equal(direct.status, 1, direct.output);
  assert.match(direct.output, /DAYFLOW_INTEGRATION_MODE is not set/);
});

/** waitForStop on a clock that only sleep() moves. */
function stopping(overrides: Partial<StopOptions> = {}) {
  let time = 1_000_000;
  const start = time;
  const stop = new StopRequest();
  const options: StopOptions = {
    stop, limitAt: start + MAX_MINUTES * MINUTE, now: () => time,
    sleep: async (ms) => void (time += ms),
    stopFileExists: () => false,
    healthy: async () => undefined,
    ...overrides,
  };
  return { stop, elapsed: () => time - start, wait: () => waitForStop(options) };
}

test('a run stops exactly at the time limit, even when the lock check never answers', async () => {
  for (const healthy of [async () => undefined, () => new Promise<void>(() => undefined)]) {
    const run = stopping({ healthy });
    assert.equal(await run.wait(), 'time limit');
    assert.equal(run.elapsed(), 14 * MINUTE);
  }
});

test('a stop file, a signal and a lost lock stop the run early, and the first reason wins', async () => {
  const file = stopping({ stopFileExists: () => file.elapsed() >= 3 * MINUTE });
  assert.equal(await file.wait(), 'stop file');
  assert.equal(file.elapsed(), 3 * MINUTE);

  const early = stopping();
  early.stop.request('interrupted');
  early.stop.request('failure');
  assert.equal(await early.wait(), 'interrupted');
  assert.equal(early.elapsed(), 0);

  const lost = stopping({ healthy: async () => { if (lost.elapsed() >= MINUTE) throw new Error('lock lost'); } });
  assert.equal(await lost.wait(), 'failure');
  assert.ok(lost.elapsed() < MINUTE + 10_000);
});

test('a taken port is refused with a clear message, also when the other program listens on every address', async () => {
  for (const host of ['127.0.0.1', '0.0.0.0']) {
    const server = net.createServer();
    await new Promise<void>((resolve) => server.listen(0, host, resolve));
    const { port } = server.address() as AddressInfo;
    await assert.rejects(assertPortFree(port), new RegExp(`Port ${port} on 127\\.0\\.0\\.1 is already in use`), host);
    await new Promise((resolve) => server.close(resolve));
    await assertPortFree(port);
  }
});

test('captured mail keeps the latest code per address in a git-ignored file outside dist-test', (context) => {
  const relative = path.relative(BACKEND_ROOT, CODES_FILE).split(path.sep);
  assert.deepEqual(relative, ['.dayflow', 'live', 'codes.json']);
  assert.match(readFileSync(path.join(BACKEND_ROOT, '..', '..', '.gitignore'), 'utf8'), /^\.dayflow\/$/m);

  const file = path.join(temporaryDirectory(context), 'live', 'codes.json');
  const mail = new CodeFileMail(file);
  const stored = () => JSON.parse(readFileSync(file, 'utf8')) as Record<string, { code: string | null; purpose: string }>;
  mail.send('user1@example.invalid', 'verification', '111111');
  mail.send('user2@example.invalid', 'verification', '222222');
  mail.send('user1@example.invalid', 'reset', '333333');
  assert.equal(mail.latest('user1@example.invalid')?.code, '333333');
  assert.deepEqual(Object.entries(stored()).map(([email, entry]) => [email, entry.purpose, entry.code]),
    [['user1@example.invalid', 'reset', '333333'], ['user2@example.invalid', 'verification', '222222']]);
  mail.send('user1@example.invalid', 'reset', null);
  assert.equal(stored()['user1@example.invalid']?.code, null);
  assert.deepEqual(mail.codes(), ['222222']);
  mail.deleteFile();
  assert.ok(!existsSync(file));
});

test('every persona is synthetic, and exactly one is not invited', () => {
  assert.ok([...PERSONAS.values()].every(({ email }) => email.endsWith('@example.invalid')));
  assert.equal(invitedEmails().length, PERSONAS.size - 1);
  assert.ok(!invitedEmails().includes('uninvited@example.invalid'));
  assert.notEqual(API_PORT, CONTROL_PORT);
});

function send(port: number, method: string, target: string, body?: unknown, headers: Record<string, string> = {}): Promise<{ status: number; data: Record<string, unknown> }> {
  return new Promise((resolve, reject) => {
    const request = http.request({ host: '127.0.0.1', port, method, path: target, headers: { ...(body !== undefined && { 'Content-Type': 'application/json' }), ...headers } }, (response) => {
      let text = '';
      response.on('data', (chunk: Buffer) => { text += chunk.toString(); });
      response.on('end', () => resolve({ status: response.statusCode ?? 0, data: JSON.parse(text) as Record<string, unknown> }));
    });
    request.on('error', reject);
    request.end(body === undefined ? undefined : JSON.stringify(body));
  });
}

test('the control server answers its routes for personas only and refuses browsers', async (context) => {
  const calls: unknown[] = [];
  const count = (name: string) => async (...args: unknown[]) => {
    calls.push([name, ...args]);
    return args[0] === 'user2@example.invalid' ? 0 : 1;
  };
  const actions: LiveActions = {
    secondsLeft: () => 60,
    latestCode: (email) => email === 'user1@example.invalid' ? { email, purpose: 'verification', code: '123456', sentAt: 'now' } : undefined,
    googleToken: async (persona, nonce) => `${persona}.${nonce.length}`,
    expireSessions: count('expire'),
    revokeSessions: count('revoke'),
    ageCode: count('age'),
    scheduleDeletion: async (email) => {
      if (email === 'user3@example.invalid') throw new Error('postgresql://secret');
      return email === 'user1@example.invalid' ? '2030-01-01T00:00:00.000Z' : undefined;
    },
  };
  let ready = false;
  const control = await startControl(0, () => (ready ? actions : undefined));
  context.after(() => control.close());
  const address = control.server.address() as AddressInfo;
  assert.equal(address.address, '127.0.0.1');
  const call = (method: string, target: string, body?: unknown, headers?: Record<string, string>) => send(address.port, method, target, body, headers);

  assert.equal((await call('GET', '/status')).status, 503);
  ready = true;
  const status = await call('GET', '/status', undefined, { Host: '10.0.2.2:3001' });
  assert.equal(status.status, 200);
  assert.equal(status.data['secondsLeft'], 60);
  assert.equal((await call('GET', '/status', undefined, { Host: 'rebound.example' })).status, 403);
  assert.equal((await call('GET', '/status', undefined, { Origin: 'http://127.0.0.1:3001' })).status, 403);

  assert.equal((await call('GET', '/codes/latest?email=User1@example.invalid')).data['code'], '123456');
  assert.equal((await call('GET', '/codes/latest?email=user2@example.invalid')).status, 404);
  assert.equal((await call('GET', '/codes/latest')).status, 400);
  assert.equal((await call('POST', '/google/token', { persona: 'workspace', nonce: 'n'.repeat(43) })).data['idToken'], 'workspace.43');
  assert.equal((await call('POST', '/google/token', { persona: 'workspace', nonce: 'short' })).status, 400);

  const installationId = '3f2b1c5e-8a4d-4f6b-9c0e-1a2b3c4d5e6f';
  const user1 = 'user1@example.invalid';
  assert.deepEqual((await call('POST', '/sessions/expire', { email: user1 })).data, { changed: 1 });
  assert.deepEqual((await call('POST', '/sessions/revoke', { email: user1, installationId })).data, { changed: 1 });
  assert.deepEqual((await call('POST', '/codes/age', { email: user1, purpose: 'reset' })).data, { changed: 1 });
  assert.equal((await call('POST', '/codes/age', { email: 'user2@example.invalid' })).status, 404);
  assert.deepEqual(calls, [['expire', user1, undefined], ['revoke', user1, installationId], ['age', user1, 'reset'], ['age', 'user2@example.invalid', undefined]]);
  assert.equal((await call('POST', '/deletion/schedule', { email: user1 })).data['purgeAt'], '2030-01-01T00:00:00.000Z');
  assert.equal((await call('POST', '/deletion/schedule', { email: 'user2@example.invalid' })).status, 404);

  const failed = await call('POST', '/deletion/schedule', { email: 'user3@example.invalid' });
  assert.deepEqual(failed, { status: 500, data: { error: 'The action failed.' } });
  const stranger = await call('POST', '/sessions/revoke', { email: 'someone@elsewhere.invalid' });
  assert.equal(stranger.status, 400);
  assert.ok(!JSON.stringify(stranger.data).includes('elsewhere'));
  assert.equal((await call('POST', '/sessions/revoke', { email: user1 }, { 'Content-Type': 'text/plain' })).status, 415);
  assert.equal((await call('GET', '/sessions/revoke')).status, 404);
});

test('the application runs on loopback with its test doubles, without the control routes or a signal handler of its own', async (context) => {
  // Only what a Google nonce needs; every other query fails like an unreachable database.
  const nonces = new Map<string, { purpose: string; sessionHash: string | null }>();
  const prisma = {
    googleNonce: {
      create: async ({ data }: { data: { tokenHash: string; purpose: string; sessionHash: string | null } }) => void nonces.set(data.tokenHash, data),
      deleteMany: async ({ where }: { where: { tokenHash?: string } }) => ({ count: Number(where.tokenHash !== undefined && nonces.delete(where.tokenHash)) }),
    },
    $queryRaw: async () => { throw new Error('unreachable'); },
    $disconnect: async () => undefined,
  } as unknown as PrismaClient;
  const signals = ['SIGINT', 'SIGTERM', 'SIGHUP', 'SIGBREAK'] as const;
  const listeners = () => signals.map((signal) => process.listenerCount(signal));
  const before = listeners();
  const mail = new CodeFileMail(path.join(temporaryDirectory(context), 'codes.json'));
  const { app, actions } = await startBackend({ prisma, mail, logger: memoryLogger().logger, port: 0 });
  context.after(() => app.close());
  assert.deepEqual(listeners(), before, 'Nest would end the process on Ctrl+C before the schema is dropped');

  const { address, port } = app.getHttpServer().address() as AddressInfo;
  assert.equal(address, '127.0.0.1');
  assert.equal((await send(port, 'GET', '/health/live')).status, 200);
  assert.equal((await send(port, 'GET', '/health/ready')).status, 503);
  for (const target of ['/status', '/codes/latest?email=user1@example.invalid', '/v1/status', '/v1/codes/latest?email=user1@example.invalid']) {
    assert.equal((await send(port, 'GET', target)).status, 404, target);
  }
  assert.equal((await send(port, 'POST', '/google/token', {})).status, 404);

  // The real verifier accepts the local tokens, once each, and still applies its own checks.
  const google = app.get(GoogleService);
  const proof = async (persona: string) => {
    const { nonce } = await google.issue('sign_in');
    return { nonce, idToken: await actions.googleToken(persona, nonce) };
  };
  const first = await proof('user1');
  assert.deepEqual(await google.verify(first, 'sign_in'), { sub: 'live-user1', email: 'user1@example.invalid', authoritative: false });
  await assert.rejects(google.verify(first, 'sign_in'));
  assert.equal((await google.verify(await proof('workspace'), 'sign_in')).authoritative, true);
  await assert.rejects(async () => google.verify(await proof('unverified'), 'sign_in'));
});
