// V3-07 lock scenarios (AC-BE8) on PostgreSQL. A test holds the account's account_sync row FOR UPDATE
// on its own connection, starts the writer under test, waits (pg_blocking_pids, no sleeps) until that
// writer is blocked by the holder, then releases and asserts the order of outcomes.
import assert from 'node:assert/strict';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import { hashPassword } from '../../src/auth/credentials.js';
import { purgeDue } from '../../src/auth/purge.js';
import { Planner } from '../../src/planner/planner.module.js';
import { testConfig } from '../support/app.js';
import { withRedaction } from '../support/database-target.js';
import { holdAccountLock, type LockHolder, lockSessionThenQueue, openObserver, type Observer, track, waitForBlocked } from '../support/sync-locks.js';
import { createHarness, type Device, type Harness, matches, type Reply, SEED_REVISION } from './sync-scenarios.js';

type Json = Record<string, unknown>;
const T1 = '10000000-0000-4000-8000-000000000001';
const DAY = 86_400_000;
const password = 'Sync-lock-password-1';
const digest = (token: string) => createHash('sha256').update(token).digest('hex');
const edit = (opId: string, id: string, from: string, to: string): Json => ({
  opId, entity: 'task', id, kind: 'update', baseRevision: SEED_REVISION, fields: { title: { from, to } },
});

/** Makes sure `account_sync` has its row (the first lock of an account inserts it) by a no-op push. */
async function ensureSyncRow(h: Harness, accountId: string, device: Device): Promise<void> {
  const reply = await h.push(device, { cursor: SEED_REVISION, changes: [{ opId: 'warm', entity: 'widget', id: 'w', kind: 'noop' }] });
  assert.equal(reply.status, 200);
  assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION);
}

async function passwordAccount(h: Harness): Promise<{ accountId: string; email: string; device: Device }> {
  const accountId = await h.seedAccount();
  const email = `lock.${randomUUID()}@example.invalid`;
  await h.prisma.account.update({ where: { id: accountId }, data: { email } });
  await h.prisma.passwordIdentity.create({ data: { accountId, email, passwordHash: await hashPassword(password) } });
  return { accountId, email, device: await h.addDevice(accountId, 'A') };
}

async function request(h: Harness, method: string, route: string, token: string, body?: Json): Promise<{ status: number; json: Json; headers: Headers }> {
  const response = await fetch(h.base + route, {
    method,
    headers: { authorization: `Bearer ${token}`, ...(body ? { 'content-type': 'application/json' } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  return { status: response.status, json: text ? (JSON.parse(text) as Json) : {}, headers: response.headers };
}

export async function runSyncConcurrencyScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const observer: Observer = await openObserver(url, schema);
  const held: LockHolder[] = [];
  const hold = async (accountId: string) => {
    const holder = await holdAccountLock(url, schema, accountId);
    held.push(holder);
    return holder;
  };
  const scenario = (name: string, body: () => Promise<void>) =>
    context.test(name, () => withRedaction(redact, async () => {
      try {
        await body();
      } finally {
        await Promise.all(held.splice(0).map((holder) => holder.release()));
      }
    }));
  const planner = h.app.get(Planner, { strict: false });
  try {
    await scenario('AC-BE8: a push waits for the held account lock and applies after the release', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await ensureSyncRow(h, accountId, device);
      const holder = await hold(accountId);
      const writer = track(h.push(device, { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'After the lock')] }));
      await waitForBlocked(observer, holder.pid, 1);
      assert.equal(writer.settled(), false, 'the push finished while the account lock was held');
      assert.equal((await h.rows(accountId))['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Prepare');
      await holder.release();
      const reply = await writer.promise;
      assert.equal(reply.status, 200);
      assert.equal(reply.json['revision'], SEED_REVISION + 1);
    });

    await scenario('AC-BE8: three devices queued behind the lock get contiguous, distinct revisions', async () => {
      const accountId = await h.seedAccount();
      const devices = await Promise.all(['A', 'B', 'C'].map((label) => h.addDevice(accountId, label)));
      await ensureSyncRow(h, accountId, devices[0] as Device);
      const holder = await hold(accountId);
      const titles = ['Prepare', 'Confirm'];
      const ids = [T1, '10000000-0000-4000-8000-000000000002', '10000000-0000-4000-8000-000000000013'];
      const pushes = devices.map((device, index) => {
        const id = ids[index] as string;
        if (index < 2) return track(h.push(device, { cursor: SEED_REVISION, changes: [edit('o1', id, titles[index] as string, `By ${device.label}`)] }));
        return track(h.push(device, { cursor: SEED_REVISION, changes: [{
          opId: 'o1', entity: 'goal', id, kind: 'update', baseRevision: SEED_REVISION, fields: { name: { from: 'Run', to: 'By C' } },
        }] }));
      });
      await waitForBlocked(observer, holder.pid, 3);
      assert.ok(pushes.every((push) => !push.settled()));
      await holder.release();
      const replies = await Promise.all(pushes.map((push) => push.promise));
      assert.ok(replies.every((reply) => reply.status === 200), JSON.stringify(replies.map((r) => r.status)));
      assert.deepEqual(replies.map((reply) => reply.json['revision']).sort(), [SEED_REVISION + 1, SEED_REVISION + 2, SEED_REVISION + 3]);
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 3);
    });

    await scenario('AC-SY3: concurrent duplicates wait on the lock, then one writes and the other replays the same bytes', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await ensureSyncRow(h, accountId, device);
      const holder = await hold(accountId);
      const body = { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'Once')] };
      const pair = [track(h.push(device, body, { batchId: 'duplicate' })), track(h.push(device, body, { batchId: 'duplicate' }))];
      await waitForBlocked(observer, holder.pid, 2);
      await holder.release();
      const [first, second] = await Promise.all(pair.map((p) => p.promise));
      assert.equal(first?.status, 200);
      assert.equal(second?.status, 200);
      assert.equal(first?.text, second?.text);
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
      const records = await h.prisma.$queryRaw<{ n: number }[]>`SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = ${accountId}::uuid AND batch_id = 'duplicate'`;
      assert.equal(records[0]?.n, 1);
    });

    await scenario('AC-BE8: Planner.apply waits for the held lock and takes the next revision', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await ensureSyncRow(h, accountId, device);
      const holder = await hold(accountId);
      const writer = track(planner.apply({ accountId, deviceId: randomUUID() }, {
        kind: 'edit', changes: [{ entity: 'tasks', id: T1, action: 'update', values: { title: 'Planner' } }],
      }));
      await waitForBlocked(observer, holder.pid, 1);
      assert.equal(writer.settled(), false);
      await holder.release();
      const result = await writer.promise;
      assert.ok(result.ok, JSON.stringify(result, (_key, value: unknown) => (typeof value === 'bigint' ? value.toString() : value)));
      assert.equal('revision' in result ? result.revision : undefined, BigInt(SEED_REVISION + 1));
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
    });

    await scenario('AC-BE8: account deletion waits for the held lock, then starts the grace period', async () => {
      const { accountId, device } = await passwordAccount(h);
      await ensureSyncRow(h, accountId, device);
      const holder = await hold(accountId);
      const writer = track(request(h, 'POST', '/v1/account/deletion', device.token, { password }));
      await waitForBlocked(observer, holder.pid, 1);
      assert.equal(writer.settled(), false, 'the deletion finished while the account lock was held');
      assert.equal((await h.prisma.account.findUniqueOrThrow({ where: { id: accountId } })).purgeAt, null);
      await holder.release();
      assert.equal((await writer.promise).status, 202);
      assert.notEqual((await h.prisma.account.findUniqueOrThrow({ where: { id: accountId } })).purgeAt, null);
    });

    await scenario('AC-BE8: cancelling a deletion waits for the held lock, then clears purge_at', async () => {
      const { accountId, device } = await passwordAccount(h);
      await ensureSyncRow(h, accountId, device);
      const cancellation = randomBytes(32).toString('base64url');
      await h.prisma.account.update({ where: { id: accountId }, data: { purgeAt: new Date(h.clock.time + 20 * DAY) } });
      await h.prisma.cancellation.create({ data: { accountId, tokenHash: digest(cancellation), expiresAt: new Date(h.clock.time + 5 * 60_000) } });
      const holder = await hold(accountId);
      const writer = track(request(h, 'DELETE', '/v1/account/deletion', cancellation));
      await waitForBlocked(observer, holder.pid, 1);
      assert.equal(writer.settled(), false);
      assert.notEqual((await h.prisma.account.findUniqueOrThrow({ where: { id: accountId } })).purgeAt, null);
      await holder.release();
      assert.equal((await writer.promise).status, 204);
      assert.equal((await h.prisma.account.findUniqueOrThrow({ where: { id: accountId } })).purgeAt, null);
    });

    await scenario('AC-BE8: the purge waits for the held lock, then removes the account and its sync state', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await ensureSyncRow(h, accountId, device);
      await h.prisma.account.update({ where: { id: accountId }, data: { purgeAt: new Date(h.clock.time - 1) } });
      const holder = await hold(accountId);
      const writer = track(purgeDue(h.prisma, { now: () => new Date(h.clock.time) }, testConfig()));
      await waitForBlocked(observer, holder.pid, 1);
      assert.equal(writer.settled(), false);
      assert.equal(await h.prisma.account.count({ where: { id: accountId } }), 1);
      await holder.release();
      assert.ok((await writer.promise) >= 1);
      assert.equal(await h.prisma.account.count({ where: { id: accountId } }), 0);
      assert.equal(await h.state(accountId), undefined);
    });

    await scenario('AC-BE8: a deletion behind a lock held past lock_timeout is 503 sync_busy and changes nothing', async () => {
      const { accountId, device } = await passwordAccount(h);
      await ensureSyncRow(h, accountId, device);
      const holder = await hold(accountId);
      const reply = await request(h, 'POST', '/v1/account/deletion', device.token, { password });
      assert.equal(reply.status, 503);
      assert.equal(reply.json['code'], 'sync_busy');
      await holder.release();
      const account = await h.prisma.account.findUniqueOrThrow({ where: { id: accountId } });
      assert.equal(account.purgeAt, null);
      assert.equal(await h.prisma.session.count({ where: { installationId: device.installationId } }), 1);
    });

    await scenario('deletion and push race: whichever takes the lock first, the other sees a consistent account', async () => {
      const { accountId, device } = await passwordAccount(h);
      const pusher = await h.addDevice(accountId, 'B');
      await ensureSyncRow(h, accountId, device);
      const holder = await hold(accountId);
      const push = track(h.push(pusher, { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'Raced')] }));
      const deletion = track(request(h, 'POST', '/v1/account/deletion', device.token, { password }));
      await waitForBlocked(observer, holder.pid, 2);
      await holder.release();
      const [pushed, deleted] = await Promise.all([push.promise, deletion.promise]);
      assert.equal(deleted.status, 202);
      if (pushed.status === 200) {
        matches(pushed.json['results'], [{ opId: 'o1', status: 'applied' }], 'push first');
        assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
      } else {
        assert.equal(pushed.status, 401);
        assert.equal(pushed.json['code'], 'account_deleted');
        assert.equal((await h.rows(accountId))['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Prepare');
        assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION);
      }
    });

    await scenario('a push behind a lock held past lock_timeout is 503 sync_busy with Retry-After, stores no record and the retry succeeds', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await ensureSyncRow(h, accountId, device);
      const body = { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'After the 503')] };
      const holder = await hold(accountId);
      const busy = await h.push(device, body, { batchId: 'busy' });
      assert.equal(busy.status, 503);
      assert.equal(busy.json['code'], 'sync_busy');
      assert.ok(busy.headers.get('retry-after'), 'a 503 carries Retry-After');
      assert.equal(busy.headers.get('dayflow-sync-protocol-max'), '1');
      const records = await h.prisma.$queryRaw<{ n: number }[]>`SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = ${accountId}::uuid AND batch_id = 'busy'`;
      assert.equal(records[0]?.n, 0, 'a failed batch must not be recorded');
      await holder.release();
      const retry = await h.push(device, body, { batchId: 'busy' });
      assert.equal(retry.status, 200);
      assert.equal(retry.json['revision'], SEED_REVISION + 1);
    });

    await scenario('M4: a push whose session is due skips the renewal while a deletion holds the session row, and the deletion then gets the lock', async () => {
      const { accountId, device } = await passwordAccount(h);
      await ensureSyncRow(h, accountId, device);
      await h.prisma.session.update({ where: { installationId: device.installationId }, data: { renewedAt: new Date(h.clock.time - 2 * DAY) } });
      const before = await h.prisma.session.findUniqueOrThrow({ where: { installationId: device.installationId } });
      const holder = await hold(accountId);
      const push = track(h.push(device, { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'Skipped renewal')] }));
      await waitForBlocked(observer, holder.pid, 1);
      // The deletion request after its renewal: it owns the session row and queues for account_sync behind the push.
      const deletion = await lockSessionThenQueue(url, schema, device.installationId);
      await deletion.queueForAccount(accountId);
      await waitForBlocked(observer, holder.pid, 2);
      await holder.release();
      const pushed = await push.promise;
      assert.equal(pushed.status, 200, `push answered ${pushed.status} ${pushed.text.slice(0, 200)}`);
      const during = await h.prisma.session.findUniqueOrThrow({ where: { installationId: device.installationId } });
      assert.equal(during.renewedAt.getTime(), before.renewedAt.getTime(), 'the push renewed a session row another transaction holds');
      assert.equal(during.expiresAt.getTime(), before.expiresAt.getTime());
      await deletion.commit();
    });

    await scenario('M4: with the session row free, a day-old session is renewed by a push; revoked and expired ones are still refused', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await h.prisma.session.update({ where: { installationId: device.installationId }, data: { renewedAt: new Date(h.clock.time - 2 * DAY), expiresAt: new Date(h.clock.time + 5 * DAY) } });
      assert.equal((await h.push(device, { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'Renews')] })).status, 200);
      const renewed = await h.prisma.session.findUniqueOrThrow({ where: { installationId: device.installationId } });
      assert.equal(renewed.renewedAt.getTime(), h.clock.time);
      assert.ok(renewed.expiresAt.getTime() > h.clock.time + 5 * DAY);
      const body = { cursor: SEED_REVISION + 1, changes: [edit('o1', T1, 'Renews', 'x')] };
      await h.prisma.session.update({ where: { installationId: device.installationId }, data: { expiresAt: new Date(h.clock.time - 1) } });
      assert.equal((await h.push(device, body)).json['code'], 'session_revoked');
      await h.prisma.session.delete({ where: { installationId: device.installationId } });
      assert.equal((await h.push(device, body)).json['code'], 'session_revoked');
    });

    await scenario('M4: a push and a deletion of one session that is due for renewal never deadlock (no 500, no 40P01)', async () => {
      const { accountId, device } = await passwordAccount(h);
      await ensureSyncRow(h, accountId, device);
      // Due for the daily renewal, so both requests try to renew the same session row.
      await h.prisma.session.update({ where: { installationId: device.installationId }, data: { renewedAt: new Date(h.clock.time - 2 * DAY) } });
      const holder = await hold(accountId);
      const push = track(h.push(device, { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', 'Renewed')] }));
      await waitForBlocked(observer, holder.pid, 1);
      // The deletion authenticates (renewing the session) and then queues behind the push for account_sync.
      const deletion = track(request(h, 'POST', '/v1/account/deletion', device.token, { password }));
      await waitForBlocked(observer, holder.pid, 2);
      await holder.release();
      const [pushed, deleted] = await Promise.all([push.promise, deletion.promise]);
      assert.ok([200, 503].includes(pushed.status), `push answered ${pushed.status} ${pushed.text.slice(0, 200)}`);
      assert.ok([202, 503].includes(deleted.status), `deletion answered ${deleted.status}`);
      assert.notEqual(deleted.json['code'], 'internal');
      assert.notEqual(pushed.json['code'], 'internal');
      const account = await h.prisma.account.findUniqueOrThrow({ where: { id: accountId } });
      assert.equal(account.purgeAt !== null, deleted.status === 202);
      if (pushed.status === 200) assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
    });

    await scenario('smoke: a revision > cursor poller during 50 pushes never sees a gap', async () => {
      const accountId = await h.seedAccount();
      const devices = await Promise.all(['A', 'B', 'C', 'D', 'E'].map((label) => h.addDevice(accountId, label)));
      let running = true;
      const samples: number[][] = [];
      const poller = (async () => {
        while (running) {
          const rows = await h.prisma.$queryRaw<{ revisions: number[] }[]>`
            SELECT coalesce(array_agg(DISTINCT revision::int ORDER BY revision::int), ARRAY[]::int[]) AS revisions
            FROM tasks WHERE account_id = ${accountId}::uuid AND revision > ${SEED_REVISION}`;
          samples.push(rows[0]?.revisions ?? []);
          await new Promise((resolve) => setImmediate(resolve));
        }
      })();
      const create = (index: number): Json => ({
        opId: 'o1', entity: 'task', id: `20000000-0000-4000-8000-${String(index).padStart(12, '0')}`, kind: 'create', origin: 'user',
        values: { title: `Poll ${index}`, category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, week_start: null, due_date: null,
          planned_time: null, series_id: null, occurrence_date: null, content_mode: 'notes', notes: null, completed_at: null, reopened_at: null,
          created_at: '2027-01-05T08:00:00.000Z' },
      });
      // Waves of five concurrent pushes keep the demand on the connection pool (maxWait 5 s) bounded.
      const replies: Reply[] = [];
      for (let wave = 0; wave < 10; wave++) {
        replies.push(...await Promise.all(devices.map((device, slot) => h.push(device, { cursor: SEED_REVISION, changes: [create(wave * 5 + slot)] }))));
      }
      running = false;
      await poller;
      assert.deepEqual(replies.map((reply) => reply.status), Array(50).fill(200), 'every poll push must be answered 200');
      assert.deepEqual(replies.map((reply) => Number(reply.json['revision'])).sort((a, b) => a - b), Array.from({ length: 50 }, (_, i) => SEED_REVISION + 1 + i));
      for (const seen of samples) {
        seen.forEach((revision, index) => assert.equal(revision, SEED_REVISION + 1 + index, `a poll saw ${JSON.stringify(seen)}`));
      }
    });
  } finally {
    await Promise.all(held.splice(0).map((holder) => holder.release()));
    await observer.close();
    await h.close();
  }
}
