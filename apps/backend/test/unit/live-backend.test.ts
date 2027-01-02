// The live backend (V3-14, test/live and `scripts/integration.ts external --suite live`), as far as it needs
// no database: arguments, refusals, the time limit on a fake clock, ports, the code file, the control server
// and the application's test doubles. The runner tests use a temporary checkout, so no .env file is read, and
// every refusal happens before a port is opened. Uses the tests already compiled into dist-test.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import http from 'node:http';
import net, { type AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test, type TestContext } from 'node:test';

import { GoogleService } from '../../src/auth/google.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { MigrationUploads } from '../../src/migration/upload.service.js';
import { PushService } from '../../src/sync/push.service.js';
import { startBackend } from '../live/backend.js';
import { type LiveActions, startControl } from '../live/control.js';
import { LiveClock } from '../live/faults.js';
import { assertPortFree, CodeFileMail, type StopOptions, StopRequest, waitForStop } from '../live/lifecycle.js';
import { API_PORT, CLEANUP_GRACE_MS, CODES_FILE, CONTROL_PORT, invitedEmails, MAX_MINUTES, parseMinutes, PERSONAS } from '../live/settings.js';
import { BACKEND_ROOT, memoryLogger } from '../support/app.js';
import { loadContract } from '../support/contract.js';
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
    clock: () => ({ offsetSeconds: 5, now: 'later' }),
    pending: () => ({ failures: null, droppedResponses: [], migration: { failures: null, droppedResponses: [] } }),
    advanceClock: async (seconds, expire) => ({ offsetSeconds: seconds, now: 'later', kept: { sessions: Number(!expire), codes: 0 } }),
    failSync: (...args) => void calls.push(['fail', ...args]),
    dropPushResponse: async (email, id) => {
      calls.push(['drop', email, id]);
      return email === 'user1@example.invalid';
    },
    failMigration: (...args) => void calls.push(['failMigration', ...args]),
    dropMigrationResponse: async (email, id, step) => {
      calls.push(['dropMigration', email, id, step]);
      return email === 'user1@example.invalid';
    },
    purge: async () => 0,
    retention: async () => ({ accounts: 0, tombstones: 0, processedOps: 0, skipped: 0 }),
    raiseGeneration: async (email) => email === 'user1@example.invalid' ? { dataGeneration: 2, lastRevision: 8 } : undefined,
    accountCounts: async (email) => email === 'user1@example.invalid'
      ? { accountId: 'a', lastRevision: 7, dataGeneration: 1, entities: { task: { rows: 2, tombstones: 1 } } } : undefined,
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
  assert.deepEqual(status.data['clock'], { offsetSeconds: 5, now: 'later' });
  assert.deepEqual(status.data['pending'], { failures: null, droppedResponses: [], migration: { failures: null, droppedResponses: [] } });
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

  // Time, the jobs and the controlled failures.
  const user2 = 'user2@example.invalid';
  assert.deepEqual((await call('POST', '/clock/advance', { days: 1, hours: 2, minutes: 3, seconds: 4 })).data,
    { offsetSeconds: 93_784, now: 'later', kept: { sessions: 1, codes: 0 } });
  assert.deepEqual((await call('POST', '/clock/advance', { days: 61, expire: true })).data['kept'], { sessions: 0, codes: 0 });
  for (const body of [{}, { days: 0 }, { days: -1 }, { days: 1.5 }, { days: 3651 }, { hours: '1' }, { weeks: 1 }, { days: 1, expire: 'no' }]) {
    const refused = await call('POST', '/clock/advance', body);
    assert.equal(refused.status, 400, JSON.stringify(body));
    assert.doesNotMatch(String(refused.data['error']), /persona/);
  }
  assert.deepEqual((await call('POST', '/purge/run', {})).data, { purged: 0 });
  assert.deepEqual((await call('POST', '/retention/run', {})).data, { accounts: 0, tombstones: 0, processedOps: 0, skipped: 0 });
  for (const job of ['/purge/run', '/retention/run']) {
    assert.equal((await call('POST', job, { email: user1 })).status, 400, job);
    assert.equal((await call('POST', job)).status, 415, job);
  }
  assert.deepEqual((await call('POST', '/generation/raise', { email: user1 })).data, { dataGeneration: 2, lastRevision: 8 });
  assert.equal((await call('POST', '/generation/raise', { email: user2 })).status, 404);
  assert.deepEqual((await call('GET', `/account?email=${user1}`)).data,
    { accountId: 'a', lastRevision: 7, dataGeneration: 1, entities: { task: { rows: 2, tombstones: 1 } } });
  assert.equal((await call('GET', `/account?email=${user2}`)).status, 404);
  assert.equal((await call('GET', '/account?email=someone@elsewhere.invalid')).status, 400);

  calls.length = 0;
  assert.equal((await call('POST', '/sync/drop-response', { email: user1, installationId })).status, 200);
  assert.equal((await call('POST', '/sync/drop-response', { email: user2 })).status, 404);
  assert.equal((await call('POST', '/sync/drop-response', { installationId })).status, 400);
  assert.equal((await call('POST', '/sync/fail', { count: 2, answer: 'busy', retryAfterSeconds: 7 })).status, 200);
  assert.equal((await call('POST', '/sync/fail', { count: 0, answer: 'upgrade_required' })).status, 200);
  for (const body of [{ answer: 'busy' }, { count: -1, answer: 'busy' }, { count: 1, answer: 'other' }, { count: 1, answer: 'upgrade_required', retryAfterSeconds: 1 }]) {
    assert.equal((await call('POST', '/sync/fail', body)).status, 400, JSON.stringify(body));
  }
  assert.deepEqual(calls, [['drop', user1, installationId], ['drop', user2, undefined],
    ['fail', 2, { answer: 'busy', retryAfterSeconds: 7 }], ['fail', 0, { answer: 'upgrade_required' }]]);

  // The same for the migration upload, with its steps and the answer of a proxy.
  calls.length = 0;
  assert.equal((await call('POST', '/migration/drop-response', { email: user1, installationId, step: 'commit' })).status, 200);
  assert.equal((await call('POST', '/migration/drop-response', { email: user2 })).status, 404);
  assert.equal((await call('POST', '/migration/drop-response', { email: user1, step: 'read' })).status, 400);
  assert.equal((await call('POST', '/migration/fail', { count: 2, answer: 'gateway', step: 'chunk', retryAfterSeconds: 3 })).status, 200);
  assert.equal((await call('POST', '/migration/fail', { count: 1, answer: 'timeout' })).status, 200);
  for (const body of [{ count: 1, answer: 'timeout', step: 'open' }, { count: 1, answer: 'upgrade_required', retryAfterSeconds: 1 }, { count: 1, answer: 'gateway', step: 'push' }]) {
    assert.equal((await call('POST', '/migration/fail', body)).status, 400, JSON.stringify(body));
  }
  assert.equal((await call('POST', '/sync/fail', { count: 1, answer: 'gateway' })).status, 400);
  assert.deepEqual(calls, [['dropMigration', user1, installationId, 'commit'], ['dropMigration', user2, undefined, undefined],
    ['failMigration', 2, { answer: 'gateway', step: 'chunk', retryAfterSeconds: 3 }], ['failMigration', 1, { answer: 'timeout' }]]);
});

test('the clock only moves forward and reports its offset', () => {
  const clock = new LiveClock();
  assert.ok(Math.abs(clock.now().getTime() - Date.now()) < 1000);
  clock.advance(86_400);
  clock.advance(60);
  assert.ok(Math.abs(clock.now().getTime() - Date.now() - 86_460_000) < 1000);
  assert.equal(clock.report().offsetSeconds, 86_460);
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
  for (const target of ['/status', '/codes/latest?email=user1@example.invalid', '/v1/status', '/v1/codes/latest?email=user1@example.invalid', '/account?email=user1@example.invalid', '/v1/account?email=user1@example.invalid']) {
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
  assert.deepEqual(await google.verify(first, 'sign_in'), { sub: 'live-user1', email: 'user1@example.invalid', name: null, authoritative: false });
  await assert.rejects(google.verify(first, 'sign_in'));
  assert.equal((await google.verify(await proof('workspace'), 'sign_in')).authoritative, true);
  await assert.rejects(async () => google.verify(await proof('unverified'), 'sign_in'));
});

test('the application answers controlled failures as contract problems and drops one push response', async (context) => {
  const [accountId, phone, tablet] = ['11111111-1111-4111-8111-111111111111', '22222222-2222-4222-8222-222222222222', '33333333-3333-4333-8333-333333333333'];
  const email = 'user1@example.invalid';
  const moved: string[] = [];
  const prisma = {
    account: { findUnique: async ({ where }: { where: { email: string } }) =>
      where.email === email ? { id: accountId, email, devices: [{ installationId: phone }, { installationId: tablet }] } : null },
    $transaction: async (body: (tx: unknown) => Promise<unknown>) => body({
      $executeRaw: async (strings: TemplateStringsArray) => moved.push(strings.join('?')),
    }),
    $disconnect: async () => undefined,
  } as unknown as PrismaClient;
  const mail = new CodeFileMail(path.join(temporaryDirectory(context), 'codes.json'));
  const { app, actions } = await startBackend({ prisma, mail, logger: memoryLogger().logger, port: 0 });
  context.after(() => app.close());
  const base = `http://127.0.0.1:${(app.getHttpServer().address() as AddressInfo).port}`;
  const contract = await loadContract();
  // The push itself needs a database; here it only counts what would have been committed.
  const committed: string[] = [];
  app.get(PushService).push = async ({ body }) => {
    committed.push(body.deviceId);
    return Buffer.from(JSON.stringify({ accountId, dataGeneration: 1, revision: 0, results: [] }));
  };
  const headers = { 'Dayflow-Sync-Protocol': '1', 'Dayflow-Data-Generation': '1' };
  const push = (deviceId: string) => fetch(`${base}/v1/sync/push`, {
    method: 'POST', headers: { ...headers, 'Content-Type': 'application/json', 'Idempotency-Key': 'b1' },
    body: JSON.stringify({ deviceId, batchId: 'b1', cursor: 0, changes: [{ opId: 'o1', entity: 'task', id: 't1', kind: 'delete', baseRevision: 1 }] }),
  });
  const pull = () => fetch(`${base}/v1/sync/changes?cursor=invalid`, { headers });
  const problem = async (response: Response, method: string, target: string) =>
    await contract.checkResponse(method, target, response) as Record<string, unknown>;

  // `busy` answers every sync route, in order, and then the application answers again.
  actions.failSync(2, { answer: 'busy', retryAfterSeconds: 7 });
  const busy = await pull();
  assert.equal(busy.headers.get('retry-after'), '7');
  assert.deepEqual([(await problem(busy, 'GET', '/v1/sync/changes'))['reason'], busy.status], ['busy', 503]);
  assert.equal(actions.pending().failures?.remaining, 1);
  assert.equal((await fetch(`${base}/health/live`)).status, 200);
  assert.equal((await problem(await push(phone), 'POST', '/v1/sync/push'))['code'], 'sync_busy');
  assert.equal(actions.pending().failures, null);
  assert.equal((await pull()).status, 400);

  // `timeout` is a push answer: a pull passes and is not counted.
  actions.failSync(1, { answer: 'timeout' });
  assert.equal((await pull()).status, 400);
  const timeout = await push(phone);
  assert.equal(timeout.headers.get('retry-after'), null);
  assert.equal(((await timeout.json()) as { reason: string }).reason, 'timeout');

  actions.failSync(5, { answer: 'upgrade_required' });
  const upgrade = await pull();
  assert.equal(upgrade.status, 426);
  assert.equal((await problem(upgrade, 'GET', '/v1/sync/changes'))['code'], 'client_upgrade_required');
  actions.failSync(0, { answer: 'busy' });
  assert.deepEqual(committed, [], 'a failed push never reaches the application');

  // The drop waits for a committed push of its own device, happens once and passes over other answers.
  assert.equal(await actions.dropPushResponse('user2@example.invalid'), false);
  assert.equal(await actions.dropPushResponse(email, accountId), false);
  assert.equal(await actions.dropPushResponse(email, tablet), true);
  assert.equal(await actions.dropPushResponse(email, tablet), true);
  assert.deepEqual(actions.pending().droppedResponses, [{ email, installationId: tablet }]);
  const other = await push(phone);
  assert.deepEqual([other.status, other.headers.get('connection')], [200, 'close']);
  actions.failSync(1, { answer: 'busy' });
  assert.equal((await push(tablet)).status, 503);
  await assert.rejects(push(tablet));
  assert.deepEqual(actions.pending().droppedResponses, []);
  assert.equal((await push(tablet)).status, 200);
  assert.equal(await actions.dropPushResponse(email), true);
  await assert.rejects(push(phone));
  assert.deepEqual(committed, [phone, tablet, tablet, phone]);

  // The clock keeps live sessions and codes by default; `expire` touches no row.
  const kept = await actions.advanceClock(86_400, false);
  assert.deepEqual([kept.offsetSeconds, kept.kept], [86_400, { sessions: 1, codes: 2 }]);
  assert.match(moved.join('\n'), /UPDATE sessions[\s\S]*UPDATE email_challenges/);
  assert.deepEqual((await actions.advanceClock(60, true)).kept, { sessions: 0, codes: 0 });
  assert.equal(moved.length, 2);
  assert.equal(actions.clock().offsetSeconds, 86_460);
});

test('the application answers controlled migration failures and drops one answer of a chosen step', async (context) => {
  const [accountId, phone, tablet, uploadId] = ['11111111-1111-4111-8111-111111111111', '22222222-2222-4222-8222-222222222222',
    '33333333-3333-4333-8333-333333333333', '44444444-4444-4444-8444-444444444444'];
  const email = 'user1@example.invalid';
  const digest = (token: string) => createHash('sha256').update(token).digest('hex');
  const devices = new Map([['phone-token', phone], ['tablet-token', tablet]].map(([token, installationId]) => [digest(token ?? ''), installationId]));
  const prisma = {
    account: { findUnique: async ({ where }: { where: { email: string } }) =>
      where.email === email ? { id: accountId, email, devices: [{ installationId: phone }, { installationId: tablet }] } : null },
    session: { findUnique: async ({ where }: { where: { tokenHash: string } }) => {
      const installationId = devices.get(where.tokenHash);
      return installationId === undefined ? null : { device: { accountId, installationId } };
    } },
    $disconnect: async () => undefined,
  } as unknown as PrismaClient;
  const mail = new CodeFileMail(path.join(temporaryDirectory(context), 'codes.json'));
  const log = memoryLogger();
  const { app, actions } = await startBackend({ prisma, mail, logger: log.logger, port: 0 });
  context.after(() => app.close());
  const base = `http://127.0.0.1:${(app.getHttpServer().address() as AddressInfo).port}/v1/migration/uploads`;
  // The service needs a database; here it only records what the server would have done.
  const done: string[] = [];
  const uploads = app.get(MigrationUploads);
  uploads.open = async (authorization) => {
    done.push(`open ${authorization}`);
    return { status: 201, body: { uploadId, mode: 'initial', maxChunkBytes: 4_194_304, expiresAt: '2030-01-01T00:00:00.000Z' } } as unknown as Awaited<ReturnType<MigrationUploads['open']>>;
  };
  uploads.putChunk = async (_authorization, _protocol, _uploadId, index) => {
    done.push('chunk');
    return { index, receivedChunks: 1 } as Awaited<ReturnType<MigrationUploads['putChunk']>>;
  };
  uploads.commit = async () => { done.push('commit'); return Buffer.from('{}'); };
  uploads.abort = async () => { done.push('abort'); return { uploadId, status: 'aborted' }; };
  const headers = (token: string) => ({ Authorization: `Bearer ${token}`, 'Dayflow-Sync-Protocol': '1' });
  const steps = {
    open: (token = 'phone-token') => fetch(base, { method: 'POST', headers: { ...headers(token), 'Content-Type': 'application/json' },
      body: JSON.stringify({ mode: 'initial', totalBytes: 2, chunkCount: 1, sha256: digest('{}') }) }),
    chunk: (token = 'phone-token') => fetch(`${base}/${uploadId}/chunks/0`, { method: 'PUT', headers: { ...headers(token), 'Content-Type': 'application/octet-stream' }, body: '{}' }),
    commit: (token = 'phone-token') => fetch(`${base}/${uploadId}/commit`, { method: 'POST', headers: headers(token) }),
    abort: (token = 'phone-token') => fetch(`${base}/${uploadId}/abort`, { method: 'POST', headers: headers(token) }),
  };
  const contract = await loadContract();

  // Failures happen before the work, for one step or for all, and leave the sync routes alone.
  actions.failMigration(1, { answer: 'busy', step: 'commit', retryAfterSeconds: 5 });
  assert.equal((await steps.chunk()).status, 200);
  const busy = await steps.commit();
  assert.deepEqual([busy.status, busy.headers.get('retry-after')], [503, '5']);
  const problem = await contract.checkResponse('POST', '/v1/migration/uploads/{uploadId}/commit', busy) as Record<string, unknown>;
  assert.deepEqual([problem['code'], problem['reason']], ['sync_busy', 'busy']);
  actions.failMigration(1, { answer: 'timeout' });
  assert.equal((await steps.open()).status, 201, 'only a commit can time out');
  assert.equal((await steps.commit()).status, 503);
  actions.failMigration(3, { answer: 'upgrade_required' });
  assert.equal((await fetch(`${base.replace('migration/uploads', 'sync/changes')}?cursor=invalid`, { headers: { ...headers('phone-token'), 'Dayflow-Data-Generation': '1' } })).status, 400);
  assert.equal((await steps.abort()).status, 426);
  assert.equal(actions.pending().migration.failures?.remaining, 2);
  assert.deepEqual(actions.pending().failures, null);

  // A proxy's error replaces the pending failure; nothing in it comes from the application.
  actions.failMigration(1, { answer: 'gateway' });
  const gateway = await steps.commit();
  assert.deepEqual([gateway.status, gateway.headers.get('content-type'), gateway.headers.get('x-request-id'), gateway.headers.get('dayflow-sync-protocol-min')], [502, 'text/html', null, null]);
  assert.match(await gateway.text(), /^<html>/);
  assert.equal(actions.pending().migration.failures, null);
  assert.ok(!log.lines().some((line) => line['msg'] === 'Unhandled error'));
  assert.deepEqual(done, ['chunk', 'open Bearer phone-token'], 'a failed request never reaches the application');

  // A drop follows the work, for its own step and device, once.
  done.length = 0;
  assert.equal(await actions.dropMigrationResponse('user2@example.invalid'), false);
  assert.equal(await actions.dropMigrationResponse(email, accountId, 'commit'), false);
  assert.equal(await actions.dropMigrationResponse(email, tablet, 'commit'), true);
  assert.equal(await actions.dropMigrationResponse(email, tablet, 'commit'), true);
  assert.deepEqual(actions.pending().migration.droppedResponses, [{ email, installationId: tablet, step: 'commit' }]);
  assert.deepEqual(actions.pending().droppedResponses, []);
  const other = await steps.commit();
  assert.deepEqual([other.status, other.headers.get('connection')], [200, 'close']);
  assert.equal((await steps.chunk('tablet-token')).status, 200);
  assert.equal((await steps.commit('unknown-token')).status, 200);
  await assert.rejects(steps.commit('tablet-token'));
  assert.equal((await steps.commit('tablet-token')).status, 200);
  assert.deepEqual(done, ['commit', 'chunk', 'commit', 'commit', 'commit']);
  for (const step of ['open', 'chunk', 'abort'] as const) {
    done.length = 0;
    assert.equal(await actions.dropMigrationResponse(email, undefined, step), true);
    await assert.rejects(steps[step](), step);
    assert.equal(done.length, 1, step);
  }
  assert.equal(await actions.dropMigrationResponse(email), true);
  await assert.rejects(steps.open());
  assert.deepEqual(actions.pending().migration.droppedResponses, []);
});
