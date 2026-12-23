// V3-08 retention scenarios (D-174) on PostgreSQL. The clock is the harness clock and `run({ now })`
// is given explicitly, so no real retention period is ever waited for. Account locks are held on a
// separate connection and waited for through pg_blocking_pids; there are no sleeps and no timing
// assertions.
import assert from 'node:assert/strict';
import type { TestContext } from 'node:test';

import { RetentionService } from '../../src/sync/retention.service.js';
import { withRedaction } from '../support/database-target.js';
import { holdAccountLock, type LockHolder, openObserver, track, waitForBlocked } from '../support/sync-locks.js';
import { pullChanges } from './sync-pull-scenarios.js';
import { createHarness, type Device, type Harness, SEED_REVISION } from './sync-scenarios.js';

type Json = Record<string, unknown>;
const DAY = 86_400_000;
const RETENTION = 180 * DAY;
const T1 = '10000000-0000-4000-8000-000000000001';
const task = (n: number) => `10000000-0000-4000-8000-${String(100 + n).padStart(12, '0')}`;
const values = (title: string): Json => ({
  title, category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, week_start: null, due_date: null,
  planned_time: null, series_id: null, occurrence_date: null, content_mode: 'notes', notes: null, completed_at: null,
  reopened_at: null, created_at: '2027-01-05T08:00:00.000Z',
});
const create = (opId: string, id: string): Json => ({ opId, entity: 'task', id, kind: 'create', origin: 'user', values: values(`Task ${opId}`) });
const remove = (opId: string, id: string, baseRevision: number): Json => ({ opId, entity: 'task', id, kind: 'delete', baseRevision });

async function ok(h: Harness, device: Device, accountId: string, changes: Json[]): Promise<{ revision: number; batchId: string; body: Json }> {
  const cursor = (await h.state(accountId))?.lastRevision ?? SEED_REVISION;
  const body = { cursor, changes };
  const reply = await h.push(device, body);
  assert.equal(reply.status, 200, reply.text.slice(0, 300));
  return { revision: Number(reply.json['revision']), batchId: reply.batchId, body };
}

async function counts(h: Harness, accountId: string): Promise<{ tombstones: number; ops: number }> {
  const [row] = await h.prisma.$queryRaw<{ t: number; o: number }[]>`
    SELECT (SELECT count(*) FROM tombstones WHERE account_id = ${accountId}::uuid)::int AS t,
           (SELECT count(*) FROM sync_processed_ops WHERE account_id = ${accountId}::uuid)::int AS o`;
  return { tombstones: row?.t ?? -1, ops: row?.o ?? -1 };
}

export async function runSyncRetentionScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const small = await createHarness(url, schema, { syncRetentionChunk: 2 });
  const impatient = await createHarness(url, schema, { syncRetentionLockTimeoutMs: 200 });
  const patient = await createHarness(url, schema, { syncRetentionLockTimeoutMs: 30_000 });
  const observer = await openObserver(url, schema);
  const held: LockHolder[] = [];
  const scenario = (name: string, body: () => Promise<void>) =>
    context.test(name, () => withRedaction(redact, async () => {
      const start = [h, small, impatient, patient].map((x) => x.clock.time);
      // The job visits every account of the run schema, so each scenario starts from an empty one.
      await h.prisma.$executeRaw`DELETE FROM accounts`;
      try {
        await body();
      } finally {
        await Promise.all(held.splice(0).map((holder) => holder.release()));
        [h, small, impatient, patient].forEach((x, i) => { x.clock.time = start[i] ?? x.clock.time; });
      }
    }));
  const service = (x: Harness) => x.app.get(RetentionService, { strict: false });

  /** One account with a task created and deleted at the harness clock: a tombstone and two batches. */
  async function aged(x: Harness): Promise<{ accountId: string; device: Device; t0: number; createdAt: number; deletedAt: number; id: string; first: { revision: number; batchId: string; body: Json } }> {
    const accountId = await x.seedAccount();
    const device = await x.addDevice(accountId, 'A');
    const t0 = x.clock.time;
    const id = task(1);
    const first = await ok(x, device, accountId, [create('o1', id)]);
    const second = await ok(x, device, accountId, [remove('o2', id, first.revision)]);
    return { accountId, device, t0, createdAt: first.revision, deletedAt: second.revision, id, first };
  }

  try {
    await scenario('retention boundary: one ms before and exactly at the cutoff keep everything; one ms after removes it, and the record at the boundary still replays', async () => {
      const a = await aged(h);
      const before = await counts(h, a.accountId);
      assert.deepEqual(before, { tombstones: 1, ops: 2 });
      for (const now of [a.t0 + RETENTION - 1, a.t0 + RETENTION]) {
        const result = await service(h).run({ now: new Date(now) });
        assert.equal(result.tombstones, 0, `now = t0 + 180 d ${now === a.t0 + RETENTION ? '' : '- 1 ms'}`);
        assert.deepEqual(await counts(h, a.accountId), before);
        assert.equal((await h.state(a.accountId))?.prunedThrough, 0);
      }
      h.clock.time = a.t0 + RETENTION;
      const replay = await h.push(a.device, a.first.body, { batchId: a.first.batchId });
      assert.equal(replay.status, 200, 'exactly at the boundary the record still replays');
      const result = await service(h).run({ now: new Date(a.t0 + RETENTION + 1) });
      assert.equal(result.tombstones, 1);
      assert.equal(result.processedOps, 2);
      assert.deepEqual(await counts(h, a.accountId), { tombstones: 0, ops: 0 });
    });

    await scenario('retention pruned_through: equals the highest removed revision, never above last_revision, and never moves back on a rerun (idempotent)', async () => {
      const a = await aged(h);
      const result = await service(h).run({ now: new Date(a.t0 + RETENTION + 1) });
      assert.equal(result.tombstones, 1);
      const state = await h.state(a.accountId);
      assert.equal(state?.prunedThrough, a.deletedAt);
      assert.ok((state?.prunedThrough ?? 0) <= (state?.lastRevision ?? 0));
      assert.equal(state?.lastRevision, a.deletedAt, 'retention never moves last_revision');
      const again = await service(h).run({ now: new Date(a.t0 + RETENTION + 1) });
      assert.equal(again.tombstones, 0);
      assert.equal(again.processedOps, 0);
      assert.deepEqual(await h.state(a.accountId), state);
      // A later run with an earlier clock cannot lower it either.
      await service(h).run({ now: new Date(a.t0) });
      assert.equal((await h.state(a.accountId))?.prunedThrough, a.deletedAt);
    });

    await scenario('retention removed batch: a replay after removal is 409 resetRequired, nothing is re-executed and the revision is unchanged', async () => {
      const a = await aged(h);
      h.clock.time = a.t0 + RETENTION + 1;
      await service(h).run({ now: new Date(h.clock.time) });
      const lastRevision = (await h.state(a.accountId))?.lastRevision;
      const replay = await h.push(a.device, a.first.body, { batchId: a.first.batchId });
      assert.equal(replay.status, 409);
      assert.equal(replay.json['code'], 'resetRequired');
      assert.equal((await h.state(a.accountId))?.lastRevision, lastRevision);
      assert.equal((await h.rows(a.accountId))['tasks']?.some((r) => r['id'] === a.id), false);
      assert.equal((await pullChanges(h, a.device, { cursor: a.deletedAt - 1 })).status, 409);
      assert.equal((await pullChanges(h, a.device, { cursor: a.deletedAt })).status, 200);
      // R7: neither the job nor the refused replays log a token, an account ID or a planner title.
      const text = h.log.text();
      assert.ok(!text.includes(a.device.token), 'a bearer token was logged');
      assert.ok(!text.includes(a.accountId), 'an account ID was logged');
      assert.ok(!text.includes('Task o1'), 'a planner title was logged');
    });

    // R2: a batch that writes nothing stores a record without a revision (it committed nothing).
    const nothing = async (x: Harness, device: Device, accountId: string): Promise<void> => {
      const cursor = (await x.state(accountId))?.lastRevision ?? SEED_REVISION;
      const reply = await x.push(device, { cursor, changes: [{ opId: 'n', entity: 'widget', id: 'w', kind: 'noop' }] });
      assert.equal(reply.status, 200, reply.text.slice(0, 200));
    };
    const nullRecords = async (x: Harness, accountId: string) =>
      (await x.prisma.$queryRaw<{ n: number }[]>`SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = ${accountId}::uuid AND revision IS NULL`)[0]?.n;

    await scenario('retention null revision: an expired record without a revision is removed and pruned_through does not move', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const t0 = h.clock.time;
      await nothing(h, device, accountId);
      assert.equal(await nullRecords(h, accountId), 1, 'a batch that writes nothing stores a record with a null revision');
      const before = await h.state(accountId);
      const result = await service(h).run({ now: new Date(t0 + RETENTION) });
      assert.equal(result.processedOps, 0, 'at the boundary it is kept');
      const done = await service(h).run({ now: new Date(t0 + RETENTION + 1) });
      assert.equal(done.processedOps, 1);
      assert.equal(await nullRecords(h, accountId), 0);
      assert.deepEqual(await h.state(accountId), before);
    });

    await scenario('retention null revision: a non-expired record without a revision does not hold back the cap', async () => {
      const a = await aged(h);
      h.clock.time = a.t0 + 100 * DAY;
      await nothing(h, a.device, a.accountId);
      assert.equal(await nullRecords(h, a.accountId), 1);
      const result = await service(h).run({ now: new Date(a.t0 + RETENTION + 1) });
      assert.equal(result.tombstones, 1);
      assert.equal((await h.state(a.accountId))?.prunedThrough, a.deletedAt, 'the null-revision record did not cap pruned_through');
      assert.equal(await nullRecords(h, a.accountId), 1, 'the non-expired record stays');
    });

    await scenario('retention null revision with chunk 2: three expired records without a revision are removed across chunks', async () => {
      const accountId = await small.seedAccount();
      const device = await small.addDevice(accountId, 'A');
      const t0 = small.clock.time;
      for (let i = 0; i < 3; i++) await nothing(small, device, accountId);
      assert.equal(await nullRecords(small, accountId), 3);
      let commits = 0;
      const result = await service(small).run({ now: new Date(t0 + RETENTION + 1), beforeCommit: () => { commits++; return Promise.resolve(); } });
      assert.equal(result.processedOps, 3);
      assert.ok(commits >= 3, 'chunk size 2 removes 2, then 1, then a chunk that finds nothing; one unlimited chunk would take 2 commits');
      assert.equal(await nullRecords(small, accountId), 0);
    });

    await scenario('retention expired above the cap: an expired batch above a non-expired tombstone stays and still answers 409', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const base = h.clock.time;
      h.clock.time = base + 100 * DAY;
      const made = await ok(h, device, accountId, [create('o1', task(2))]);
      const killed = await ok(h, device, accountId, [remove('o2', task(2), made.revision)]);
      h.clock.time = base;
      const old = await ok(h, device, accountId, [{ opId: 'o3', entity: 'task', id: T1, kind: 'update', baseRevision: SEED_REVISION, fields: { title: { from: 'Prepare', to: 'Old clock' } } }]);
      assert.ok(old.revision > killed.revision);
      const now = base + 181 * DAY;
      const result = await service(h).run({ now: new Date(now) });
      assert.deepEqual([result.tombstones, result.processedOps], [0, 0]);
      assert.equal((await h.state(accountId))?.prunedThrough, 0);
      assert.deepEqual(await counts(h, accountId), { tombstones: 1, ops: 3 });
      h.clock.time = now;
      // The renewals made along the way shortened the session; this test is about the expired record.
      await h.prisma.session.update({ where: { installationId: device.installationId }, data: { expiresAt: new Date(now + 3000 * DAY), absoluteExpiresAt: new Date(now + 3000 * DAY) } });
      const replay = await h.push(device, old.body, { batchId: old.batchId });
      assert.equal(replay.status, 409);
      assert.equal((await h.state(accountId))?.lastRevision, old.revision, 'nothing was re-executed');
    });

    await scenario('retention rollback: a failure before the commit leaves the chunk untouched and a rerun completes it', async () => {
      const a = await aged(h);
      const now = new Date(a.t0 + RETENTION + 1);
      const before = await counts(h, a.accountId);
      await assert.rejects(service(h).run({ now, beforeCommit: () => Promise.reject(new Error('forced')) }), /forced/);
      assert.deepEqual(await counts(h, a.accountId), before);
      assert.equal((await h.state(a.accountId))?.prunedThrough, 0);
      const done = await service(h).run({ now });
      assert.equal(done.tombstones, 1);
      assert.equal((await h.state(a.accountId))?.prunedThrough, a.deletedAt);
    });

    await scenario('retention chunked (chunk 2): five tombstones go in several transactions; a failure in the second keeps the first and a rerun finishes', async () => {
      const accountId = await small.seedAccount();
      const device = await small.addDevice(accountId, 'A');
      const t0 = small.clock.time;
      const ids = [1, 2, 3, 4, 5].map((n) => task(10 + n));
      const made = await ok(small, device, accountId, ids.map((id, i) => create(`c${i}`, id)));
      const revisions: number[] = [];
      for (const [i, id] of ids.entries()) {
        const deleted = await ok(small, device, accountId, [remove(`d${i}`, id, made.revision)]);
        revisions.push(deleted.revision);
      }
      const now = new Date(t0 + RETENTION + 1);
      let commits = 0;
      await assert.rejects(service(small).run({ now, beforeCommit: () => {
        commits++;
        return commits === 2 ? Promise.reject(new Error('second chunk fails')) : Promise.resolve();
      } }), /second chunk fails/);
      const mid = await counts(small, accountId);
      const removed = 5 - mid.tombstones;
      assert.ok(removed >= 1 && removed < 5, `the first chunk stays committed (left ${mid.tombstones})`);
      assert.equal((await small.state(accountId))?.prunedThrough, revisions[removed - 1]);
      commits = 0;
      const rest = await service(small).run({ now, beforeCommit: () => { commits++; return Promise.resolve(); } });
      assert.equal(rest.tombstones, mid.tombstones);
      assert.ok(commits >= 2, 'the rest took several chunks');
      assert.equal((await small.state(accountId))?.prunedThrough, revisions[4]);
      assert.equal((await counts(small, accountId)).tombstones, 0);
    });

    await scenario('retention keeps live planner rows byte for byte', async () => {
      const a = await aged(h);
      const before = await h.rows(a.accountId);
      const rawBefore = await h.prisma.$queryRaw<{ n: bigint }[]>`SELECT sum(revision)::bigint AS n FROM tasks WHERE account_id = ${a.accountId}::uuid`;
      await service(h).run({ now: new Date(a.t0 + RETENTION + 1) });
      assert.deepEqual(await h.rows(a.accountId), before);
      assert.deepEqual(await h.prisma.$queryRaw<{ n: bigint }[]>`SELECT sum(revision)::bigint AS n FROM tasks WHERE account_id = ${a.accountId}::uuid`, rawBefore);
    });

    await scenario('retention lock busy: an account whose lock is held is skipped (lock wait 200 ms), keeps its records and a later run removes them', async () => {
      const a = await aged(impatient);
      const now = new Date(a.t0 + RETENTION + 1);
      const holder = await holdAccountLock(url, schema, a.accountId);
      held.push(holder);
      const skipped = await service(impatient).run({ now });
      assert.equal(skipped.skipped, 1);
      assert.equal(skipped.tombstones, 0);
      assert.deepEqual(await counts(impatient, a.accountId), { tombstones: 1, ops: 2 });
      assert.equal((await impatient.state(a.accountId))?.prunedThrough, 0);
      await holder.release();
      impatient.clock.time = now.getTime();
      const replay = await impatient.push(a.device, a.first.body, { batchId: a.first.batchId });
      assert.equal(replay.status, 409, 'an expired record that stays still answers 409');
      const done = await service(impatient).run({ now });
      assert.equal(done.skipped, 0);
      assert.equal(done.tombstones, 1);
    });

    await scenario('retention serializes with push: queued behind a held lock, the earlier waiter goes first, in both orders', async () => {
      for (const order of ['retention-first', 'push-first'] as const) {
        const a = await aged(patient);
        const stale = a.createdAt - 1;
        patient.clock.time = a.t0 + RETENTION + 1;
        const holder = await holdAccountLock(url, schema, a.accountId);
        held.push(holder);
        const startRun = () => track(service(patient).run({ now: new Date(patient.clock.time) }));
        const startPush = () => track(patient.push(a.device, { cursor: stale, changes: [{ opId: 'late', entity: 'task', id: T1, kind: 'update', baseRevision: SEED_REVISION, fields: { title: { from: 'Prepare', to: 'Late' } } }] }, { check: false }));
        const first = order === 'retention-first' ? startRun() : startPush();
        await waitForBlocked(observer, holder.pid, 1);
        const second = order === 'retention-first' ? startPush() : startRun();
        await waitForBlocked(observer, holder.pid, 2);
        await holder.release();
        const [one, two] = await Promise.all([first.promise, second.promise]);
        const push = (order === 'retention-first' ? two : one) as { status: number; json: Json };
        const run = (order === 'retention-first' ? one : two) as { tombstones: number };
        assert.equal(run.tombstones, 1);
        const state = await patient.state(a.accountId);
        assert.ok((state?.prunedThrough ?? 0) <= (state?.lastRevision ?? 0));
        if (order === 'retention-first') {
          assert.equal(push.status, 409, 'the push saw the advanced pruned_through');
          assert.equal(push.json['code'], 'resetRequired');
        } else {
          assert.equal(push.status, 200, 'the push committed before the removal');
          assert.equal((await counts(patient, a.accountId)).tombstones, 0);
        }
      }
    });

    await scenario('retention and deletion: an account pending deletion is still pruned; a purged account is skipped without failing the run', async () => {
      const pending = await aged(h);
      await h.prisma.account.update({ where: { id: pending.accountId }, data: { purgeAt: new Date(h.clock.time + 10 * DAY) } });
      const gone = await aged(h);
      const now = new Date(pending.t0 + RETENTION + 1);
      const first = await service(h).run({ now });
      assert.equal(first.tombstones, 2);
      assert.deepEqual(await counts(h, pending.accountId), { tombstones: 0, ops: 0 });
      assert.equal((await h.state(pending.accountId))?.prunedThrough, pending.deletedAt);
      await h.prisma.account.delete({ where: { id: gone.accountId } });
      const second = await service(h).run({ now });
      assert.equal(second.tombstones, 0);
      assert.equal((await pullChanges(h, pending.device, { cursor: 0 })).json['code'], 'account_deleted');
    });
  } finally {
    await observer.close();
    await Promise.all([h, small, impatient, patient].map((x) => x.close()));
  }
}
