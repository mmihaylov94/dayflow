// 3.1.0 (D-218, D-219): the account's minimum sync protocol on PostgreSQL through the real HTTP
// application. Every sync and migration route before and after the raise, races on the account lock
// (pg_blocking_pids, no sleeps), a raise between two pages, replays across versions and a replace.
import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import { withRedaction } from '../support/database-target.js';
import { holdAccountLock, openObserver, track, waitForBlocked } from '../support/sync-locks.js';
import { baseDoc, encode } from './migration-scenarios.js';
import { pullChanges, pullSnapshot } from './sync-pull-scenarios.js';
import { createHarness, type Device, type Harness, SEED_REVISION } from './sync-scenarios.js';

type Json = Record<string, unknown>;
const UPLOADS = '/v1/migration/uploads';
const T1 = '10000000-0000-4000-8000-000000000001';
const RUN = '10000000-0000-4000-8000-000000000013';
const CREATED = '2027-01-01T22:15:00.000Z';
const DEFAULTS = { status: 'active', description: null, plan: null, start_date: null, target_date: null };
const goalId = (n: number) => `40000000-0000-4000-8000-${String(n).padStart(12, '0')}`;

/** A goal as 3.0.0 sends it: without the protocol 2 columns. */
const numericGoal = (opId: string, id: string): Json => ({
  opId, entity: 'goal', id, kind: 'create',
  values: { created_at: CREATED, name: 'Read', kind: 'numeric', target_hundredths: 1200, unit: 'books', current_hundredths: 0 },
});
const outcome = (values: Json = {}): Json => ({
  created_at: CREATED, name: 'Quieter flat', kind: 'outcome', target_hundredths: 0, unit: null, current_hundredths: 0, ...values,
});
const outcomeGoal = (opId: string, id: string, values: Json = {}): Json => ({ opId, entity: 'goal', id, kind: 'create', values: outcome(values) });
const title = (opId: string, from: string, to: string, baseRevision = SEED_REVISION): Json => ({
  opId, entity: 'task', id: T1, kind: 'update', baseRevision, fields: { title: { from, to } },
});
const color = (opId: string, to: string): Json => ({
  opId, entity: 'category', id: 'work_tasks', kind: 'update', baseRevision: SEED_REVISION, fields: { color: { from: 'plum', to } },
});
const version = (protocol: 1 | 2) => ({ 'dayflow-sync-protocol': String(protocol) });

export async function runProtocolScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h: Harness = await createHarness(url, schema);
  const observer = await openObserver(url, schema);
  const scenario = (name: string, body: () => Promise<void>) => context.test(name, () => withRedaction(redact, body));

  const minimum = async (accountId: string) => (await h.prisma.accountSync.findUnique({ where: { account_id: accountId } }))?.min_protocol;
  const goal = async (accountId: string, id: string) => (await h.rows(accountId))['goals']?.find(row => row['id'] === id);
  const code = (reply: { json: Json }) => reply.json['code'];
  async function call(device: Device, protocol: 1 | 2, method: string, template: string, path: string, body?: Buffer | Json) {
    const raw = Buffer.isBuffer(body);
    const response = await fetch(h.base + path, {
      method, body: body === undefined ? undefined : raw ? new Uint8Array(body) : JSON.stringify(body),
      headers: {
        authorization: `Bearer ${device.token}`, ...version(protocol),
        ...(body !== undefined && { 'content-type': raw ? 'application/octet-stream' : 'application/json' }),
      },
    });
    const text = await response.clone().text();
    await h.contract.checkResponse(method, template, response);
    return { status: response.status, headers: response.headers, text, json: JSON.parse(text) as Json };
  }
  const open = (device: Device, protocol: 1 | 2, mode: string, bytes: Buffer, restoreId?: string) => call(device, protocol, 'POST', UPLOADS, UPLOADS, {
    mode, ...(restoreId && { restoreId }), totalBytes: bytes.length, chunkCount: 1, sha256: createHash('sha256').update(bytes).digest('hex'),
  });
  const chunk = (device: Device, protocol: 1 | 2, upload: string, bytes: Buffer) =>
    call(device, protocol, 'PUT', `${UPLOADS}/{uploadId}/chunks/{index}`, `${UPLOADS}/${upload}/chunks/0`, bytes);
  const end = (device: Device, protocol: 1 | 2, upload: string, action: 'commit' | 'abort') =>
    call(device, protocol, 'POST', `${UPLOADS}/{uploadId}/${action}`, `${UPLOADS}/${upload}/${action}`);
  async function stage(device: Device, protocol: 1 | 2, mode: string, bytes: Buffer, restoreId?: string): Promise<string> {
    const opened = await open(device, protocol, mode, bytes, restoreId);
    assert.equal(opened.status, 201, opened.text);
    const upload = String(opened.json['uploadId']);
    assert.equal((await chunk(device, protocol, upload, bytes)).status, 200);
    return upload;
  }
  async function seeded(...labels: string[]): Promise<{ accountId: string; devices: Device[] }> {
    const accountId = await h.seedAccount();
    const devices: Device[] = [];
    for (const label of labels) devices.push(await h.addDevice(accountId, label));
    return { accountId, devices };
  }
  async function raise(accountId: string, device: Device, id = goalId(1), cursor = SEED_REVISION): Promise<number> {
    const reply = await h.push(device, { cursor, changes: [outcomeGoal('raise', id)] }, { headers: version(2) });
    assert.equal(reply.status, 200, reply.text);
    assert.equal(await minimum(accountId), 2);
    return Number(reply.json['revision']);
  }

  try {
    await scenario('D-219: all seven routes accept protocols 1 and 2 before the raise; after it protocol 1 is 426 before every other check', async () => {
      const { accountId, devices: [phone, tablet] } = await seeded('phone', 'tablet') as { accountId: string; devices: [Device, Device] };
      const document = encode(baseDoc());
      const uploads = new Map<1 | 2, string>();
      for (const protocol of [1, 2] as const) {
        const headers = version(protocol);
        const cursor = (await h.state(accountId))?.lastRevision ?? SEED_REVISION;
        assert.equal((await h.push(phone, { cursor, changes: [numericGoal('o1', goalId(10 + protocol))] }, { headers })).status, 200);
        assert.equal((await pullChanges(h, phone, { cursor }, { headers })).status, 200);
        assert.equal((await pullSnapshot(h, phone, {}, { headers })).status, 200);
        uploads.set(protocol, await stage(phone, protocol, 'merge', document));
        const aborted = await stage(tablet, protocol, 'merge', document);
        assert.equal((await end(tablet, protocol, aborted, 'abort')).status, 200);
        const merged = await stage(tablet, protocol, 'merge', document);
        assert.equal((await end(tablet, protocol, merged, 'commit')).status, 200);
      }
      assert.equal(await minimum(accountId), 1, 'protocol 1 data never raises the account, whatever the header');

      const cursor = (await h.state(accountId))?.lastRevision ?? SEED_REVISION;
      const revision = await raise(accountId, tablet, goalId(1), cursor);
      const upload = uploads.get(1) as string;
      const old = version(1);
      // A stale generation, a future cursor and an unknown upload would otherwise be 409 and 404.
      const refused = [
        await h.push(phone, { cursor, changes: [title('o2', 'Prepare', 'Late')] }, { headers: old }),
        await h.push(phone, { cursor: cursor + 1000, changes: [title('o3', 'Prepare', 'Late')] }, { headers: { ...old, 'dayflow-data-generation': '7' } }),
        await h.push(phone, { deviceId: 'another-device', cursor, changes: [title('o4', 'Prepare', 'Late')] }, { headers: old }),
        await pullChanges(h, phone, { cursor }, { headers: old }),
        await pullChanges(h, phone, { cursor: cursor + 1000 }, { headers: old, generation: '7' }),
        await pullSnapshot(h, phone, {}, { headers: old }),
        await pullSnapshot(h, phone, { after: `task:${T1}` }, { headers: old, generation: '7' }),
        await open(phone, 1, 'merge', document),
        await chunk(phone, 1, upload, document),
        await chunk(phone, 1, randomUUID(), document),
        await end(phone, 1, upload, 'commit'),
        await end(phone, 1, upload, 'abort'),
      ];
      for (const [index, reply] of refused.entries()) {
        assert.equal(reply.status, 426, `request ${index}: ${reply.text}`);
        assert.equal(code(reply), 'client_upgrade_required');
        assert.equal(reply.headers.get('dayflow-sync-protocol-min'), '1', 'the headers give the range of the server, not of the account');
        assert.equal(reply.headers.get('dayflow-sync-protocol-max'), '2');
      }
      assert.equal((await h.state(accountId))?.lastRevision, revision, 'a refused request wrote something');
      const invalid = { ...phone, token: 'x'.repeat(43) };
      assert.equal((await pullChanges(h, invalid, { cursor }, { headers: old })).status, 401, 'the session is checked before the account');

      // The updated app continues with the same rows, cursor and upload.
      const current = version(2);
      assert.equal((await pullChanges(h, phone, { cursor }, { headers: current })).status, 200);
      assert.equal((await pullSnapshot(h, phone, {}, { headers: current })).status, 200);
      assert.equal((await chunk(phone, 2, upload, document)).status, 200, 'the refused abort left the upload open');
      assert.equal((await end(phone, 2, upload, 'commit')).status, 200);
      assert.equal((await end(phone, 2, uploads.get(2) as string, 'abort')).status, 200);
      assert.equal((await h.push(phone, { cursor, changes: [title('o2', 'Prepare', 'Late')] }, { headers: current })).status, 200);
    });

    await scenario('D-219: only data that protocol 1 does not know raises the account, and nothing lowers it', async () => {
      const cases: [string, Json[], number][] = [
        ['a plain goal and a named color', [numericGoal('o1', goalId(1)), color('o2', 'sky')], 1],
        ['an outcome goal at its defaults', [outcomeGoal('o1', goalId(1))], 2],
        ['a custom color', [color('o1', '#3A7BD5')], 2],
        ['a goal created and deleted in one batch', [outcomeGoal('o1', goalId(1)), { opId: 'o2', entity: 'goal', id: goalId(1), kind: 'delete', baseRevision: null, base: outcome() }], 1],
        ['a rejected outcome goal', [outcomeGoal('o1', goalId(1), { target_hundredths: 100 }), title('o2', 'Prepare', 'Other')], 1],
      ];
      for (const [name, changes, expected] of cases) {
        const { accountId, devices: [device] } = await seeded('A') as { accountId: string; devices: [Device] };
        const reply = await h.push(device, { cursor: SEED_REVISION, changes }, { headers: version(2) });
        assert.equal(reply.status, 200, `${name}: ${reply.text}`);
        assert.equal(await minimum(accountId), expected, `${name}: ${reply.text}`);
      }
      const { accountId, devices: [device] } = await seeded('A') as { accountId: string; devices: [Device] };
      const revision = await raise(accountId, device);
      const removed = await h.push(device, { cursor: revision, changes: [{ opId: 'o1', entity: 'goal', id: goalId(1), kind: 'delete', baseRevision: revision }] }, { headers: version(2) });
      assert.equal(removed.status, 200, removed.text);
      assert.equal(await goal(accountId, goalId(1)), undefined);
      assert.equal(await minimum(accountId), 2, 'a tombstone and later commits keep the minimum');
      assert.equal((await pullChanges(h, device, { cursor: SEED_REVISION })).status, 426);
    });

    await scenario('D-219: a protocol 1 push queued behind the raising commit is refused; queued before it, both apply', async () => {
      for (const raisesFirst of [true, false]) {
        const { accountId, devices: [updated, old] } = await seeded('updated', 'old') as { accountId: string; devices: [Device, Device] };
        // The first push of an account inserts its account_sync row, which the holder then locks.
        assert.equal((await h.push(old, { cursor: SEED_REVISION, changes: [{ opId: 'warm', entity: 'widget', id: 'w', kind: 'noop' }] })).status, 200);
        const holder = await holdAccountLock(url, schema, accountId);
        try {
          const raising = () => track(h.push(updated, { cursor: SEED_REVISION, changes: [outcomeGoal('o1', goalId(1))] }, { headers: version(2) }));
          const plain = () => track(h.push(old, { cursor: SEED_REVISION, changes: [title('o1', 'Prepare', 'Raced')] }));
          const first = raisesFirst ? raising() : plain();
          await waitForBlocked(observer, holder.pid, 1);
          const second = raisesFirst ? plain() : raising();
          await waitForBlocked(observer, holder.pid, 2);
          await holder.release();
          const [one, two] = await Promise.all([first.promise, second.promise]);
          assert.equal(one.status, 200, one.text);
          assert.equal(two.status, raisesFirst ? 426 : 200, two.text);
        } finally {
          await holder.release();
        }
        const stored = (await h.rows(accountId))['tasks']?.find(row => row['id'] === T1)?.['title'];
        assert.equal(stored, raisesFirst ? 'Prepare' : 'Raced');
        assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + (raisesFirst ? 1 : 2));
        assert.equal(await minimum(accountId), 2);
      }
    });

    await scenario('D-219: a raise between two pages refuses the next protocol 1 page; protocol 2 continues the same run', async () => {
      const { accountId, devices: [writer, reader] } = await seeded('writer', 'reader') as { accountId: string; devices: [Device, Device] };
      let cursor = SEED_REVISION;
      for (const [from, to] of [['Prepare', 'One'], ['One', 'Two']] as const) {
        const reply = await h.push(writer, { cursor, changes: [title('o1', from, to, cursor), numericGoal('o2', goalId(20 + cursor))] });
        assert.equal(reply.status, 200, reply.text);
        cursor = Number(reply.json['revision']);
      }
      const page = await pullChanges(h, reader, { cursor: SEED_REVISION, limit: 1 });
      assert.equal(page.status, 200, page.text);
      assert.equal(page.json['hasMore'], true);
      const snapshot = await pullSnapshot(h, reader, { limit: 2 });
      assert.equal(snapshot.json['hasMore'], true, snapshot.text);
      const raised = await raise(accountId, writer, goalId(1), cursor);

      const next = { cursor: Number(page.json['nextCursor']), upTo: Number(page.json['upTo']), limit: 1 };
      assert.equal((await pullChanges(h, reader, next)).status, 426);
      const after = String(snapshot.json['next']);
      assert.equal((await pullSnapshot(h, reader, { after, limit: 2 }, { generation: '1' })).status, 426);

      const headers = version(2);
      const rest = await pullChanges(h, reader, next, { headers });
      assert.equal(rest.status, 200, rest.text);
      assert.deepEqual([rest.json['hasMore'], rest.json['lastRevision']], [false, raised]);
      assert.ok((rest.json['changes'] as Json[]).every(change => change['id'] !== goalId(1)), 'a fixed run never shows later revisions');
      const last = await pullChanges(h, reader, { cursor: Number(rest.json['nextCursor']) }, { headers });
      const [change] = last.json['changes'] as Json[];
      assert.deepEqual([change?.['entity'], change?.['id'], change?.['values']], ['goal', goalId(1), { ...DEFAULTS, ...outcome() }]);
      assert.equal((await pullSnapshot(h, reader, { after, limit: 2 }, { headers, generation: '1' })).status, 200);
    });

    await scenario('D-219: a batch frozen by 3.0.0 replays or applies exactly as before when it is sent again with protocol 2', async () => {
      const { accountId, devices: [phone, tablet] } = await seeded('phone', 'tablet') as { accountId: string; devices: [Device, Device] };
      const applied = { cursor: SEED_REVISION, changes: [title('o1', 'Prepare', 'From 3.0.0'), numericGoal('o2', goalId(2))] };
      const first = await h.push(phone, applied, { batchId: 'frozen-applied' });
      assert.equal(first.status, 200, first.text);
      const revision = await raise(accountId, tablet, goalId(1), SEED_REVISION + 1);

      assert.equal((await h.push(phone, applied, { batchId: 'frozen-applied' })).status, 426, 'a stored answer is not replayed to protocol 1 either');
      const replay = await h.push(phone, applied, { batchId: 'frozen-applied', headers: version(2) });
      assert.equal(replay.status, 200);
      assert.equal(replay.text, first.text, 'the replay is not byte-identical');
      const changedBody = await h.push(phone, { ...applied, changes: [title('o1', 'Prepare', 'Changed')] }, { batchId: 'frozen-applied', headers: version(2) });
      assert.deepEqual([changedBody.status, code(changedBody)], [422, 'idempotency_mismatch']);

      // Frozen offline, never applied: an update and a goal without the protocol 2 columns.
      const waiting = { cursor: SEED_REVISION + 1, changes: [
        { opId: 'o1', entity: 'goal', id: RUN, kind: 'update', baseRevision: SEED_REVISION, fields: { measure: {
          from: { kind: 'numeric', target_hundredths: 100, unit: 'km' }, to: { kind: 'linked_tasks', target_hundredths: 300, unit: null },
        } } },
        numericGoal('o2', goalId(3)),
      ] };
      assert.equal((await h.push(phone, waiting, { batchId: 'frozen-waiting' })).status, 426);
      assert.equal((await h.state(accountId))?.lastRevision, revision);
      const sent = await h.push(phone, waiting, { batchId: 'frozen-waiting', headers: version(2) });
      assert.equal(sent.status, 200, sent.text);
      assert.deepEqual((sent.json['results'] as Json[]).map(result => result['status']), ['applied', 'applied']);
      const run = await goal(accountId, RUN);
      assert.deepEqual({ ...run, ...DEFAULTS }, run, 'the older kinds keep the defaults');
      assert.equal(run?.['kind'], 'linked_tasks');
      const created = await goal(accountId, goalId(3));
      assert.deepEqual({ ...created, ...DEFAULTS }, created);
    });

    await scenario('D-219: initial, merge and replace raise by content, and a replace without new data keeps protocol 2', async () => {
      const withOutcome = () => {
        const document = baseDoc();
        document.goal.push({ id: goalId(5), values: outcome({ plan: 'First\nSecond', start_date: '2027-02-01' }) });
        return encode(document);
      };
      for (const mode of ['initial', 'merge', 'replace'] as const) {
        const restoreId = mode === 'replace' ? `restore-${randomUUID()}` : undefined;
        const accountId = mode === 'initial'
          ? (await h.prisma.account.create({ data: { email: `protocol.${randomUUID()}@example.invalid` } })).id
          : await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const upload = await stage(device, 2, mode, withOutcome(), restoreId);
        assert.ok([undefined, 1].includes(await minimum(accountId)), 'staging raises nothing');
        const committed = await end(device, 2, upload, 'commit');
        assert.equal(committed.status, 200, committed.text);
        assert.equal(await minimum(accountId), 2, mode);
        assert.equal((await goal(accountId, goalId(5)))?.['plan'], 'First\nSecond');
        assert.equal((await end(device, 1, upload, 'commit')).status, 426, 'the stored commit answer needs protocol 2');
        const replayed = await end(device, 2, upload, 'commit');
        assert.equal(replayed.text, committed.text);
      }
      const { accountId, devices: [device] } = await seeded('A') as { accountId: string; devices: [Device] };
      await raise(accountId, device);
      const upload = await stage(device, 2, 'replace', encode(baseDoc()), `restore-${randomUUID()}`);
      const replaced = await end(device, 2, upload, 'commit');
      assert.equal(replaced.status, 200, replaced.text);
      assert.equal((await h.state(accountId))?.dataGeneration, 2);
      assert.equal(await goal(accountId, goalId(1)), undefined);
      assert.equal(await minimum(accountId), 2, 'a replace lowered the minimum');
      assert.equal((await pullSnapshot(h, device, {}, { headers: version(1) })).status, 426);
      assert.equal((await pullSnapshot(h, device, {}, { headers: version(2) })).status, 200);
    });

    await scenario('D-218: every combination of the two dates round-trips, and G4 and G5 refuse the rest', async () => {
      const { accountId, devices: [device] } = await seeded('A') as { accountId: string; devices: [Device] };
      const combinations = [
        { start_date: null, target_date: null },
        { start_date: '2027-02-01', target_date: null },
        { start_date: null, target_date: '2027-03-31' },
        { start_date: '2027-02-01', target_date: '2027-03-31' },
        { start_date: '2027-02-01', target_date: '2027-02-01' },
      ];
      const text = { description: 'Why\n\nit matters', plan: 'x'.repeat(10_000), status: 'paused' };
      const created = await h.push(device, { cursor: SEED_REVISION, changes: combinations.map((dates, n) => outcomeGoal(`c${n}`, goalId(30 + n), { ...text, ...dates })) }, { headers: version(2) });
      assert.equal(created.status, 200, created.text.slice(0, 500));
      const pulled = await pullChanges(h, device, { cursor: SEED_REVISION }, { headers: version(2) });
      const values = new Map((pulled.json['changes'] as Json[]).map(change => [change['id'], change['values']]));
      for (const [n, dates] of combinations.entries()) assert.deepEqual(values.get(goalId(30 + n)), outcome({ ...text, ...dates }));

      // From each combination to each other one, in one unit.
      let cursor = Number(created.json['revision']);
      let from = combinations[0];
      for (const to of [...combinations.slice(1), combinations[0]]) {
        const moved = await h.push(device, { cursor, changes: [{ opId: 'd', entity: 'goal', id: goalId(30), kind: 'update', baseRevision: cursor, fields: { dates: { from, to } } }] }, { headers: version(2) });
        assert.equal((moved.json['results'] as Json[])[0]?.['status'], 'applied', moved.text.slice(0, 500));
        cursor = Number(moved.json['revision']);
        from = to;
      }
      const refused = await h.push(device, { cursor, changes: [
        outcomeGoal('r0', goalId(40), { start_date: '2027-02-02', target_date: '2027-02-01' }),
        outcomeGoal('r1', goalId(41), { target_date: '2027-02-30' }),
        outcomeGoal('r2', goalId(42), { status: 'done' }),
        outcomeGoal('r3', goalId(43), { plan: 'x'.repeat(10_001) }),
        { opId: 'r4', entity: 'goal', id: RUN, kind: 'update', baseRevision: SEED_REVISION, fields: { status: { from: 'active', to: 'paused' } } },
        { opId: 'r5', entity: 'goal', id: goalId(31), kind: 'update', baseRevision: cursor, fields: { measure: {
          from: { kind: 'outcome', target_hundredths: 0, unit: null }, to: { kind: 'numeric', target_hundredths: 100, unit: null },
        } } },
      ] }, { headers: version(2) });
      assert.equal(refused.status, 200, refused.text.slice(0, 500));
      assert.deepEqual((refused.json['results'] as Json[]).map(result => [result['status'], result['code']]), [
        ['rejected', 'invariant_conflict'], ['rejected', 'invalid'], ['rejected', 'invariant_conflict'],
        ['rejected', 'invalid'], ['rejected', 'invariant_conflict'], ['rejected', 'invariant_conflict'],
      ]);
      assert.equal((await h.state(accountId))?.lastRevision, cursor);
    });
  } finally {
    await observer.close();
    await h.close();
  }
}
