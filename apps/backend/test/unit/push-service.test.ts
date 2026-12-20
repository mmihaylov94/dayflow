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
  const request = { authorization: undefined, dataGeneration: 1, requestId: 'req-1', body: { deviceId: 'd', batchId: 'b', cursor: 0, changes: [] } };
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
