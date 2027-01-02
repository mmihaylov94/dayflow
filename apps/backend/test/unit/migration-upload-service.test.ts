// V3-09 plan §2.4 (commit-timeout follow-up): a commit transaction that ends with P2028 after the
// session's account was identified is followed up under the account lock. Without a database: the
// transaction runner of the service is faked, as in push-service.test.ts.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import type { Logger } from 'pino';

import type { Sessions } from '../../src/auth/sessions.js';
import type { Clock } from '../../src/common/clock.js';
import { ProblemException } from '../../src/common/problem.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import type { PlannerStatistics } from '../../src/migration/statistics.js';
import { MigrationUploads } from '../../src/migration/upload.service.js';
import type { Planner } from '../../src/planner/planner.module.js';
import { testConfig } from '../support/app.js';

const UPLOAD = '30000000-0000-4000-8000-000000000001';
const p2028 = () => Object.assign(new Error('Transaction API error: transaction already closed'), { code: 'P2028', name: 'PrismaClientKnownRequestError' });

/** What the follow-up transaction finds: stored bytes, nothing, a gone account, or a failure. */
type FollowUp = { result: Uint8Array } | 'not-committed' | 'no-account' | Error;
type Script = { main: 'not-started' | 'timeout'; followUp?: FollowUp };

function timedOut(script: Script) {
  const calls: string[] = [];
  const lockRow = { account_id: 'a1', last_revision: 5n, data_generation: 1, pruned_through: 0n, purge_at: null };
  let transactions = 0;
  const prisma = {
    $transaction: async (callback: (tx: unknown) => Promise<unknown>) => {
      transactions++;
      if (transactions === 1) {
        if (script.main === 'not-started') throw p2028();
        // Authenticated (account known); the session read then outlives the commit timeout.
        const tx = { $executeRawUnsafe: async () => 0, $executeRaw: async () => 0, $queryRaw: async () => { throw p2028(); } };
        return callback(tx);
      }
      calls.push('follow-up');
      const followUp = script.followUp ?? 'not-committed';
      if (followUp instanceof Error) throw followUp;
      let query = 0;
      const tx = {
        $executeRawUnsafe: async () => 0, $executeRaw: async () => 0,
        $queryRaw: async () => {
          query++;
          if (query === 1) return followUp === 'no-account' ? [] : [lockRow];
          // Prisma 7 returns BYTEA as Uint8Array; the service answers a Buffer of the same bytes.
          return typeof followUp === 'object' ? [{ result: followUp.result }] : [];
        },
      };
      return callback(tx);
    },
  } as unknown as PrismaClient;
  const warnings: Record<string, unknown>[] = [];
  const infos: Record<string, unknown>[] = [];
  const logger = {
    warn: (entry: Record<string, unknown>) => warnings.push(entry), info: (entry: Record<string, unknown>) => infos.push(entry), error: () => undefined,
  } as unknown as Logger;
  const sessions = {
    authenticateForSync: async () => ({ accountId: 'a1', installationId: 'd', account: { purgeAt: null, dataGeneration: 1, prunedThrough: 0n, lastRevision: 5n, minProtocol: 1 } }),
  } as unknown as Sessions;
  const statistics = { refresh: async () => { calls.push('analyze'); } } as unknown as PlannerStatistics;
  const uploads = new MigrationUploads(prisma, testConfig(), logger, {} as Planner, sessions, { now: () => new Date('2033-01-01T00:00:00Z') } as Clock, statistics);
  return { run: () => uploads.commit(undefined, 1, UPLOAD, 'req-1'), calls, warnings, infos };
}

const busy = (reason: string) => (error: unknown) => {
  assert.ok(error instanceof ProblemException);
  assert.equal(error.code, 'sync_busy');
  assert.equal(error.getStatus(), 503);
  assert.equal(error.extensions?.reason, reason);
  assert.equal(error.headers?.['Retry-After'], '5');
  return true;
};

test('commit P2028 before the callback ran is sync_busy reason busy and needs no follow-up', async () => {
  const { run, calls, warnings } = timedOut({ main: 'not-started' });
  await assert.rejects(run(), busy('busy'));
  assert.deepEqual(calls, []);
  assert.equal(warnings[0]?.['reason'], 'busy');
});

test('commit P2028 whose commit is found committed by the follow-up answers the stored bytes, byte for byte', async () => {
  const stored = Buffer.from('{"uploadId":"x","mode":"merge","stored":true}', 'utf8');
  const { run, calls, infos } = timedOut({ main: 'timeout', followUp: { result: new Uint8Array(stored) } });
  const bytes = await run();
  assert.ok(Buffer.isBuffer(bytes));
  assert.ok(bytes.equals(stored));
  assert.deepEqual(calls, ['follow-up'], 'a found commit is a replay: no statistics refresh');
  assert.ok(infos.some(entry => entry['timedOut'] === true && entry['replay'] === true));
});

test('commit P2028 whose session is not committed is sync_busy reason timeout (nothing was committed)', async () => {
  for (const followUp of ['not-committed', 'no-account'] as const) {
    const { run, calls, warnings } = timedOut({ main: 'timeout', followUp });
    await assert.rejects(run(), busy('timeout'), followUp);
    assert.deepEqual(calls, ['follow-up'], followUp);
    assert.equal(warnings[0]?.['reason'], 'timeout', followUp);
  }
});

test('commit P2028 whose follow-up lookup fails is sync_busy reason busy (the outcome is unknown)', async () => {
  const { run, calls } = timedOut({ main: 'timeout', followUp: new Error('lookup failed') });
  await assert.rejects(run(), busy('busy'));
  assert.deepEqual(calls, ['follow-up']);
});
