// V3-07 review m1: a transaction that outlives Prisma's maxWait or timeout (P2028) is a 503 sync_busy
// with Retry-After, not a 500. Without a database: the transaction runner of the service is faked.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import type { Logger } from 'pino';

import type { Sessions } from '../../src/auth/sessions.js';
import type { Clock } from '../../src/common/clock.js';
import { ProblemException } from '../../src/common/problem.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import type { Planner } from '../../src/planner/planner.module.js';
import { requestHash } from '../../src/sync/idempotency.js';
import { isTransactionTimeout, PushService } from '../../src/sync/push.service.js';
import { testConfig } from '../support/app.js';

const p2028 = () => Object.assign(new Error('Transaction API error: a transaction could not start'), { code: 'P2028', name: 'PrismaClientKnownRequestError' });

test('isTransactionTimeout recognizes P2028, thrown directly or as a cause, and nothing else', () => {
  assert.equal(isTransactionTimeout(p2028()), true);
  assert.equal(isTransactionTimeout(Object.assign(new Error('wrapped'), { cause: p2028() })), true);
  assert.equal(isTransactionTimeout(Object.assign(new Error('deep'), { cause: { cause: { code: 'P2028' } } })), true);
  // A PostgreSQL error carries a severity, so a SQLSTATE-like code is never mistaken for Prisma's code.
  assert.equal(isTransactionTimeout(Object.assign(new Error('pg'), { code: 'P2028', severity: 'ERROR' })), false);
  assert.equal(isTransactionTimeout(Object.assign(new Error('pg'), { code: '55P03', severity: 'ERROR' })), false);
  assert.equal(isTransactionTimeout(Object.assign(new Error('other prisma'), { code: 'P2002' })), false);
  assert.equal(isTransactionTimeout(new Error('plain')), false);
  assert.equal(isTransactionTimeout(undefined), false);
  assert.equal(isTransactionTimeout('P2028'), false);
  const cycle: { cause?: unknown } = {};
  cycle.cause = cycle;
  assert.equal(isTransactionTimeout(cycle), false, 'a cyclic cause chain must terminate');
});

function service(failure: unknown) {
  const warnings: unknown[] = [];
  const prisma = { $transaction: () => Promise.reject(failure) } as unknown as PrismaClient;
  const logger = { warn: (...args: unknown[]) => warnings.push(args), info: () => undefined, error: () => undefined } as unknown as Logger;
  const pushService = new PushService(prisma, testConfig(), logger, {} as Planner, {} as Sessions, { now: () => new Date() } as Clock);
  const request = { authorization: undefined, protocol: 1, dataGeneration: 1, requestId: 'req-1', body: { deviceId: 'd', batchId: 'b', cursor: 0, changes: [] } };
  return { run: () => pushService.push(request), warnings };
}

test('the service answers a P2028 transaction failure with 503 sync_busy and Retry-After: 5', async () => {
  for (const failure of [p2028(), Object.assign(new Error('wrapped'), { cause: p2028() })]) {
    const { run, warnings } = service(failure);
    await assert.rejects(run(), (error: unknown) => {
      assert.ok(error instanceof ProblemException);
      assert.equal(error.code, 'sync_busy');
      assert.equal(error.getStatus(), 503);
      assert.equal(error.headers?.['Retry-After'], '5');
      return true;
    });
    assert.equal(warnings.length, 1);
  }
});

test('a lock timeout (55P03) is also 503 sync_busy, and an unrelated failure is rethrown unchanged', async () => {
  const lock = Object.assign(new Error('lock timeout'), { code: '55P03', severity: 'ERROR' });
  await assert.rejects(service(lock).run(), (error: unknown) => error instanceof ProblemException && error.code === 'sync_busy');
  const other = new Error('boom');
  await assert.rejects(service(other).run(), (error: unknown) => error === other);
});

// F002 §A4 item 2: P2028 before the callback ran is busy; after the batch was identified it is followed up under the lock.
type Script = { main: 'not-started' | 'timeout'; followUp?: unknown };

function timedOut(script: Script, record?: { response: Buffer; dataGeneration: number; createdAt: Date; hash?: Buffer }) {
  const body = { deviceId: 'd', batchId: 'b', cursor: 0, changes: [] };
  const calls: string[] = [];
  const lockRow = { account_id: 'a1', last_revision: 5n, data_generation: 1, pruned_through: 0n, purge_at: null };
  let transactions = 0;
  const prisma = {
    $transaction: async (callback: (tx: unknown) => Promise<unknown>) => {
      transactions++;
      if (transactions === 1) {
        if (script.main === 'not-started') throw p2028();
        const tx = { $executeRawUnsafe: async () => 0, $executeRaw: async () => 0, $queryRaw: async () => { throw p2028(); } };
        return callback(tx);
      }
      calls.push('follow-up');
      if (script.followUp instanceof Error) throw script.followUp;
      let query = 0;
      const tx = {
        $executeRawUnsafe: async () => 0, $executeRaw: async () => 0,
        $queryRaw: async () => (++query === 1 ? [lockRow] : record ? [{ request_hash: record.hash ?? requestHash(body), response: record.response, created_at: record.createdAt, data_generation: record.dataGeneration }] : []),
      };
      return callback(tx);
    },
  } as unknown as PrismaClient;
  const warnings: Record<string, unknown>[] = [];
  const logger = { warn: (entry: Record<string, unknown>) => warnings.push(entry), info: () => undefined, error: () => undefined } as unknown as Logger;
  const sessions = {
    authenticateForSync: async () => ({ accountId: 'a1', installationId: 'd', account: { purgeAt: null, dataGeneration: 1, prunedThrough: 0n, lastRevision: 5n, minProtocol: 1 } }),
  } as unknown as Sessions;
  const now = now0();
  const pushService = new PushService(prisma, testConfig(), logger, {} as Planner, sessions, { now: () => now } as Clock);
  return { run: () => pushService.push({ authorization: undefined, protocol: 1, dataGeneration: 1, requestId: 'req-2', body }), calls, warnings };
}

const reasonOf = (error: unknown) => (error instanceof ProblemException ? error.extensions?.reason : undefined);

test('P2028 before the callback ran is sync_busy reason busy and needs no follow-up', async () => {
  const { run, calls, warnings } = timedOut({ main: 'not-started' });
  await assert.rejects(run(), (error: unknown) => error instanceof ProblemException && error.code === 'sync_busy' && reasonOf(error) === 'busy');
  assert.deepEqual(calls, []);
  assert.equal(warnings[0]?.['reason'], 'busy');
});

test('P2028 after the batch was identified with no stored record is sync_busy reason timeout with Retry-After', async () => {
  const { run, calls, warnings } = timedOut({ main: 'timeout' });
  await assert.rejects(run(), (error: unknown) => {
    assert.ok(error instanceof ProblemException);
    assert.equal(error.code, 'sync_busy');
    assert.equal(reasonOf(error), 'timeout');
    assert.equal(error.headers?.['Retry-After'], '5');
    return true;
  });
  assert.deepEqual(calls, ['follow-up']);
  assert.equal(warnings[0]?.['reason'], 'timeout');
});

test('P2028 whose commit won the race is answered from the stored record, byte for byte', async () => {
  const response = Buffer.from('{"stored":true}');
  const { run } = timedOut({ main: 'timeout' }, { response, dataGeneration: 1, createdAt: now0() });
  assert.deepEqual(await run(), response);
});

test('a timed-out batch whose record is of another data generation is 409 resetRequired, not replayed', async () => {
  const { run } = timedOut({ main: 'timeout' }, { response: Buffer.from('{}'), dataGeneration: 0, createdAt: now0() });
  await assert.rejects(run(), (error: unknown) => error instanceof ProblemException && error.code === 'resetRequired');
});

test('a timed-out batch whose record has another body is 422 idempotency_mismatch', async () => {
  const { run } = timedOut({ main: 'timeout' }, { response: Buffer.from('{}'), dataGeneration: 1, createdAt: now0(), hash: Buffer.alloc(32, 1) });
  await assert.rejects(run(), (error: unknown) => error instanceof ProblemException && error.code === 'idempotency_mismatch');
});

test('a follow-up lookup that fails is sync_busy reason busy (the outcome is unknown)', async () => {
  const { run } = timedOut({ main: 'timeout', followUp: new Error('lookup failed') });
  await assert.rejects(run(), (error: unknown) => error instanceof ProblemException && error.code === 'sync_busy' && reasonOf(error) === 'busy');
});

function now0(): Date {
  return new Date('2033-01-01T00:00:00Z');
}
