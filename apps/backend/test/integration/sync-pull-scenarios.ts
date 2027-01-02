// V3-08 pull and snapshot scenarios on PostgreSQL through the real HTTP application (shared by the
// external and container modes). The JSON cases of conformance/sync-pull.json run first, then the
// coded cases: an uncommitted writer (AC-BE8), interleaved pushes, collation, isolation and sessions.
// Small data sets and deterministic interleavings only; no timing assertions.
import assert from 'node:assert/strict';
import { randomBytes, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import { Client } from 'pg';

import { SyncReads } from '../../src/sync/read-context.js';
import { RetentionService } from '../../src/sync/retention.service.js';
import type { AppConfig } from '../../src/config/config.js';
import { readConformance, resolveRevisions } from '../support/contract.js';
import { schemaIdentifier, withRedaction } from '../support/database-target.js';
import { createHarness, type Device, type Harness, matches, SEED_REVISION } from './sync-scenarios.js';

type Json = Record<string, unknown>;
const DAY = 86_400_000;
const CHANGES = '/v1/sync/changes';
const SNAPSHOT = '/v1/sync/snapshot';
const T1 = '10000000-0000-4000-8000-000000000001';
const T2 = '10000000-0000-4000-8000-000000000002';

const TABLE_OF: Record<string, string> = {
  task: 'tasks', task_series: 'task_series', task_checklist_item: 'task_checklist_items', series_checklist_item: 'series_checklist_items',
  list: 'lists', list_item: 'list_items', category: 'categories', goal: 'goals',
};
const PLANNER_TABLES = ['list_items', 'series_checklist_items', 'task_checklist_items', 'tasks', 'task_series', 'lists', 'goals', 'categories'] as const;

export interface GetReply { status: number; headers: Headers; text: string; json: Json }

/** GET with the default sync headers (a `null` override removes a header); checked against the contract. */
export async function get(
  h: Harness, device: Device | undefined, route: string, query: Record<string, string | number | undefined>,
  options: { headers?: Record<string, string | null>; generation?: string | null; check?: boolean } = {},
): Promise<GetReply> {
  const merged = new Map<string, string | null>([['dayflow-sync-protocol', '1']]);
  if (device) merged.set('authorization', `Bearer ${device.token}`);
  if (options.generation !== null && options.generation !== undefined) merged.set('dayflow-data-generation', options.generation);
  for (const [name, value] of Object.entries(options.headers ?? {})) merged.set(name.toLowerCase(), value);
  const headers = Object.fromEntries([...merged].filter((entry): entry is [string, string] => entry[1] !== null));
  const search = new URLSearchParams(Object.entries(query).filter(([, v]) => v !== undefined).map(([k, v]) => [k, String(v)]));
  const response = await fetch(`${h.base}${route}${search.size > 0 ? `?${search.toString()}` : ''}`, { headers });
  const text = await response.clone().text();
  if (options.check !== false) await h.contract.checkResponse('GET', route, response);
  return { status: response.status, headers: response.headers, text, json: JSON.parse(text) as Json };
}

export const pullChanges = (h: Harness, device: Device | undefined, query: Record<string, string | number | undefined>, options: Parameters<typeof get>[4] = {}) =>
  get(h, device, CHANGES, query, { generation: '1', ...options });

export const pullSnapshot = (h: Harness, device: Device | undefined, query: Record<string, string | number | undefined>, options: Parameters<typeof get>[4] = {}) =>
  get(h, device, SNAPSHOT, query, options);

/** What a device holds: the item of highest revision per key (a live row wins a tie). */
export class Replica {
  readonly items = new Map<string, { revision: number; deleted: boolean; values?: Json }>();
  cursor = 0;
  run: { upTo: number; nextCursor: number } | undefined;
  next: string | undefined;

  apply(items: Json[]): void {
    for (const item of items) {
      const key = `${String(item['entity'])}:${String(item['id'])}`;
      const entry = { revision: Number(item['revision']), deleted: item['deleted'] === true, values: item['values'] as Json | undefined };
      const old = this.items.get(key);
      if (!old || entry.revision > old.revision || (entry.revision === old.revision && old.deleted && !entry.deleted)) this.items.set(key, entry);
    }
  }

  /** One page of the open run (or a new run from the device cursor); the finished run moves the cursor. */
  async page(h: Harness, device: Device, limit?: number): Promise<Json> {
    const reply = await pullChanges(h, device, { cursor: this.run?.nextCursor ?? this.cursor, upTo: this.run?.upTo, limit });
    assert.equal(reply.status, 200, reply.text.slice(0, 300));
    this.apply(reply.json['changes'] as Json[]);
    if (reply.json['hasMore'] === true) this.run = { upTo: Number(reply.json['upTo']), nextCursor: Number(reply.json['nextCursor']) };
    else {
      this.cursor = Number(reply.json['nextCursor']);
      this.run = undefined;
    }
    return reply.json;
  }

  /** Runs until a run ends with `lastRevision` equal to its `upTo` (nothing deferred). */
  async drain(h: Harness, device: Device, limit?: number): Promise<void> {
    for (let guard = 0; guard < 200; guard++) {
      const body = await this.page(h, device, limit);
      if (body['hasMore'] === false && body['lastRevision'] === body['upTo']) return;
    }
    assert.fail('the pull did not converge');
  }

  /** The folded state must equal the server's live rows and tombstones. */
  async assertConverged(h: Harness, accountId: string, where: string): Promise<void> {
    const rows = await h.rows(accountId);
    const live = new Set<string>();
    for (const [wire, table] of Object.entries(TABLE_OF)) for (const row of rows[table] ?? []) live.add(`${wire}:${String(row['id'])}`);
    const wireOf = new Map(Object.entries(TABLE_OF).map(([wire, table]) => [table, wire]));
    const dead = new Set((await h.tombstones(accountId)).map((t) => `${String(wireOf.get(String(t['entity'])))}:${String(t['id'])}`));
    const mineLive = new Set([...this.items].filter(([, v]) => !v.deleted).map(([k]) => k));
    const mineDead = new Set([...this.items].filter(([, v]) => v.deleted).map(([k]) => k));
    assert.deepEqual([...mineLive].sort(), [...live].sort(), `${where}: live rows`);
    assert.deepEqual([...mineDead].sort(), [...dead].sort(), `${where}: tombstones`);
    for (const row of rows['tasks'] ?? []) {
      assert.equal(this.items.get(`task:${String(row['id'])}`)?.values?.['title'], row['title'], `${where}: title of ${String(row['id'])}`);
    }
  }
}

interface PullStep {
  device?: string;
  headers?: Record<string, string | null>;
  pull?: { cursor?: number | string; upTo?: number | string; limit?: number };
  snapshot?: { after?: string; limit?: number };
  converged?: boolean;
  clock?: string;
  setGeneration?: number;
  retention?: boolean;
  body?: Json;
  replay?: number;
  expect?: Json;
}
interface PullCase {
  name: string;
  area: string;
  config?: Partial<AppConfig>;
  remove?: 'all' | Record<string, string[]>;
  /** Devices that start out holding the seed state (rows and tombstones at the seed revision). */
  holding?: string[];
  before?: Parameters<Harness['seedAccount']>[0];
  steps: PullStep[];
}

const keyOf = (item: Json) => `${String(item['entity'])}:${String(item['id'])}`;

async function removeRows(h: Harness, accountId: string, remove: PullCase['remove']): Promise<void> {
  if (!remove) return;
  const plan: [string, string[] | undefined][] = remove === 'all' ? PLANNER_TABLES.map((table) => [table, undefined]) : Object.entries(remove);
  for (const [table, ids] of plan) {
    assert.ok((PLANNER_TABLES as readonly string[]).includes(table), `unknown table ${table}`);
    if (ids) await h.prisma.$executeRawUnsafe(`DELETE FROM ${table} WHERE account_id = $1::uuid AND id = ANY($2::text[])`, accountId, ids);
    else await h.prisma.$executeRawUnsafe(`DELETE FROM ${table} WHERE account_id = $1::uuid`, accountId);
  }
}

/** Gives a replica the account's current rows and tombstones, as if it had synced them at the seed revision. */
async function holdSeed(h: Harness, accountId: string, replica: Replica): Promise<void> {
  const rows = await h.rows(accountId);
  const wireOf = new Map(Object.entries(TABLE_OF).map(([wire, table]) => [table, wire]));
  for (const [table, list] of Object.entries(rows)) {
    replica.apply(list.map((row) => ({ entity: wireOf.get(table), id: row['id'], revision: SEED_REVISION, values: row })));
  }
  replica.apply((await h.tombstones(accountId)).map((t) => ({ entity: wireOf.get(String(t['entity'])), id: t['id'], revision: SEED_REVISION, deleted: true })));
}

async function runPullFixture(h: Harness, fixture: PullCase): Promise<void> {
  const accountId = await h.seedAccount(fixture.before);
  await removeRows(h, accountId, fixture.remove);
  const devices = new Map<string, { device: Device; replica: Replica }>();
  const sent: { batchId: string; body: Json }[] = [];
  const clockBase = h.clock.time;
  try {
    for (const [index, raw] of fixture.steps.entries()) {
      const step = resolveRevisions(raw, SEED_REVISION);
      const where = `${fixture.name} step ${index}`;
      if (step.clock !== undefined) {
        const days = /^\+(\d+)d$/.exec(step.clock);
        assert.ok(days, `${where}: bad clock`);
        h.clock.time = clockBase + Number(days[1]) * DAY;
        continue;
      }
      if (step.setGeneration !== undefined) {
        await h.prisma.$executeRaw`UPDATE account_sync SET data_generation = ${step.setGeneration} WHERE account_id = ${accountId}::uuid`;
        continue;
      }
      if (step.retention) {
        const count = async () => (await h.prisma.$queryRaw<{ t: number; o: number }[]>`
          SELECT (SELECT count(*) FROM tombstones WHERE account_id = ${accountId}::uuid)::int AS t,
                 (SELECT count(*) FROM sync_processed_ops WHERE account_id = ${accountId}::uuid)::int AS o`)[0];
        const before = await count();
        await h.app.get(RetentionService, { strict: false }).run({ now: new Date(h.clock.time) });
        const after = await count();
        const expect = step.expect ?? {};
        assert.equal((before?.t ?? 0) - (after?.t ?? 0), expect['tombstones'], `${where}: removed tombstones`);
        if (expect['processedOps'] !== undefined) assert.equal((before?.o ?? 0) - (after?.o ?? 0), expect['processedOps'], `${where}: removed processed ops`);
        assert.equal((await h.state(accountId))?.prunedThrough, expect['prunedThrough'] ?? (await h.state(accountId))?.prunedThrough, `${where}: pruned_through`);
        continue;
      }
      const label = step.device ?? 'A';
      let held = devices.get(label);
      if (!held) {
        held = { device: await h.addDevice(accountId, label), replica: new Replica() };
        if (fixture.holding?.includes(label)) await holdSeed(h, accountId, held.replica);
        devices.set(label, held);
      }
      const { device, replica } = held;
      if (step.converged) {
        await replica.assertConverged(h, accountId, where);
        continue;
      }
      const expect = step.expect ?? {};
      if (step.body !== undefined || step.replay !== undefined) {
        const original = step.replay === undefined ? undefined : sent[step.replay];
        if (step.replay !== undefined) assert.ok(original, `${where}: nothing to replay`);
        const body = original?.body ?? { cursor: (await h.state(accountId))?.lastRevision ?? SEED_REVISION, ...step.body };
        const reply = await h.push(device, body, { batchId: original?.batchId });
        sent[index] = { batchId: reply.batchId, body };
        assert.equal(reply.status, expect['http'], `${where}: HTTP ${reply.status} ${reply.text.slice(0, 300)}`);
        if (expect['problem'] !== undefined) matches(reply.json, expect['problem'], `${where} problem`);
        if (reply.status === 200 && expect['revision'] !== undefined) assert.equal(reply.json['revision'], expect['revision'], `${where}: revision ${reply.text.slice(0, 400)}`);
        if (reply.status === 200 && expect['results'] !== undefined) matches(reply.json['results'], expect['results'], `${where} results ${reply.text.slice(0, 600)}`);
        continue;
      }
      const { http, problem, absent, rows, ...rest } = expect;
      let reply: GetReply;
      if (step.pull) {
        const explicit = step.pull.cursor !== undefined;
        const run = replica.run;
        reply = await pullChanges(h, device, {
          cursor: explicit ? String(step.pull.cursor) : (run?.nextCursor ?? replica.cursor),
          upTo: step.pull.upTo !== undefined ? String(step.pull.upTo) : explicit ? undefined : run?.upTo,
          limit: step.pull.limit,
        }, { headers: step.headers });
      } else {
        assert.ok(step.snapshot, `${where}: no action`);
        const after = step.snapshot.after === 'next' ? replica.next : step.snapshot.after;
        reply = await pullSnapshot(h, device, { after, limit: step.snapshot.limit }, { generation: after === undefined ? null : '1', headers: step.headers });
      }
      assert.equal(reply.status, http, `${where}: HTTP ${reply.status} ${reply.text.slice(0, 300)}`);
      if (problem !== undefined) matches(reply.json, problem, `${where} problem`);
      if (reply.status !== 200) continue;
      assert.equal(reply.json['accountId'], accountId, `${where}: accountId`);
      assert.equal(reply.headers.get('cache-control'), 'no-store', `${where}: Cache-Control`);
      matches(reply.json, { ...rest, ...(absent ? { $absent: absent } : {}) }, where);
      if (step.pull) {
        replica.apply(reply.json['changes'] as Json[]);
        if (reply.json['hasMore'] === true) replica.run = { upTo: Number(reply.json['upTo']), nextCursor: Number(reply.json['nextCursor']) };
        else {
          replica.cursor = Number(reply.json['nextCursor']);
          replica.run = undefined;
        }
      } else {
        const entries = [...(reply.json['rows'] as Json[]), ...(reply.json['tombstones'] as Json[])];
        replica.apply(entries);
        replica.next = typeof reply.json['next'] === 'string' ? reply.json['next'] : undefined;
        if (rows !== undefined) assert.deepEqual((reply.json['rows'] as Json[]).map(keyOf), rows, `${where}: row keys`);
      }
    }
  } finally {
    h.clock.time = clockBase;
  }
}

/** Seeds an account with a device and a baseline, after a no-op push created the `account_sync` row. */
async function account(h: Harness, label = 'A'): Promise<{ accountId: string; device: Device }> {
  const accountId = await h.seedAccount();
  const device = await h.addDevice(accountId, label);
  const warm = await h.push(device, { cursor: SEED_REVISION, changes: [{ opId: 'warm', entity: 'widget', id: 'w', kind: 'noop' }] });
  assert.equal(warm.status, 200);
  return { accountId, device };
}

const edit = (opId: string, id: string, from: string, to: string, baseRevision: number): Json => ({
  opId, entity: 'task', id, kind: 'update', baseRevision, fields: { title: { from, to } },
});

async function pgClient(url: string, schema: string): Promise<Client> {
  const client = new Client({ connectionString: url });
  client.on('error', () => undefined);
  await client.connect();
  await client.query(`SET search_path TO ${schemaIdentifier(schema)}`);
  return client;
}

export async function runSyncPullScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const scenario = (name: string, body: () => Promise<void>) => context.test(name, () => withRedaction(redact, body));
  const configured = new Map<string, Harness>();
  try {
    for (const fixture of readConformance<PullCase[]>('sync-pull')) {
      const key = JSON.stringify(fixture.config ?? {});
      let target = h;
      if (fixture.config) {
        target = configured.get(key) ?? await createHarness(url, schema, fixture.config);
        configured.set(key, target);
      }
      await scenario(`sync-pull.json · ${fixture.name}`, () => runPullFixture(target, fixture));
    }

    await scenario('AC-BE8: a pull while a writer holds an uncommitted revision answers the last committed state and the next run brings the writer\'s rows', async () => {
      const { accountId, device } = await account(h);
      const inflight = '10000000-0000-4000-8000-000000000040';
      const writer = await pgClient(url, schema);
      try {
        const last = (await h.state(accountId))?.lastRevision ?? SEED_REVISION;
        await writer.query('BEGIN');
        await writer.query('SELECT 1 FROM account_sync WHERE account_id = $1::uuid FOR UPDATE', [accountId]);
        await writer.query(`UPDATE tasks SET title = 'In flight', revision = $2 WHERE account_id = $1::uuid AND id = $3`, [accountId, last + 1, T1]);
        await writer.query(`INSERT INTO tombstones (account_id, id, entity, reason, revision) VALUES ($1::uuid, $3, 'tasks', 'deleted', $2)`, [accountId, last + 1, inflight]);
        await writer.query('UPDATE account_sync SET last_revision = $2 WHERE account_id = $1::uuid', [accountId, last + 1]);

        const during = await pullChanges(h, device, { cursor: 0 });
        assert.equal(during.status, 200, during.text.slice(0, 300));
        assert.equal(during.json['upTo'], last);
        assert.equal(during.json['lastRevision'], last);
        const seen = during.json['changes'] as Json[];
        assert.ok(seen.every((c) => Number(c['revision']) <= last), 'a revision above upTo is in the page');
        assert.ok(!seen.some((c) => c['id'] === inflight), 'the uncommitted tombstone is visible');
        assert.equal(seen.find((c) => c['id'] === T1)?.['values'] && (seen.find((c) => c['id'] === T1)?.['values'] as Json)['title'], 'Prepare');
        const snapshot = await pullSnapshot(h, device, {});
        assert.equal(snapshot.json['startRevision'], last);
        assert.ok(!(snapshot.json['tombstones'] as Json[]).some((t) => t['id'] === inflight));

        await writer.query('COMMIT');
        const after = await pullChanges(h, device, { cursor: last });
        assert.equal(after.json['upTo'], last + 1);
        assert.deepEqual((after.json['changes'] as Json[]).map((c) => [c['entity'], c['id'], c['revision']]), [['task', T1, last + 1], ['task', inflight, last + 1]]);
        assert.equal((after.json['changes'] as Json[])[1]?.['deleted'], true);
      } finally {
        await writer.query('ROLLBACK').catch(() => undefined);
        await writer.end();
      }
    });

    await scenario('AC-BE8: pushes interleaved with paged pulls (some concurrent) converge to the server state', async () => {
      const { accountId, device } = await account(h, 'A');
      const other = await h.addDevice(accountId, 'B');
      const replica = new Replica();
      let titleA = 'Prepare';
      let titleB = 'Confirm';
      let revisionA = SEED_REVISION;
      let revisionB = SEED_REVISION;
      for (let round = 1; round <= 4; round++) {
        const cursor = (await h.state(accountId))?.lastRevision ?? SEED_REVISION;
        const pushA = h.push(device, { cursor, changes: [edit(`a${round}`, T1, titleA, `A${round}`, revisionA)] });
        const pulled = replica.page(h, other, 2);
        const [first] = await Promise.all([pushA, pulled]);
        assert.equal(first.status, 200);
        titleA = `A${round}`;
        revisionA = Number(first.json['revision']);
        const second = await h.push(device, { cursor: revisionA, changes: [edit(`b${round}`, T2, titleB, `B${round}`, revisionB)] });
        assert.equal(second.status, 200);
        titleB = `B${round}`;
        revisionB = Number(second.json['revision']);
        await replica.page(h, other, 1);
      }
      await replica.drain(h, other, 2);
      await replica.assertConverged(h, accountId, 'interleaved');
    });

    await scenario('snapshot-c-collation-order: ids are ordered in byte order, in a default-collation table', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const ids = ['a0000000-0000-4000-8000-0000000000aa', 'B0000000-0000-4000-8000-0000000000aa'];
      for (const id of ids) {
        await h.prisma.$executeRawUnsafe(
          `INSERT INTO tasks (account_id, id, created_at, title, category_id, revision, origin_device_id)
           SELECT account_id, $2, created_at, title, category_id, revision, origin_device_id FROM tasks WHERE account_id = $1::uuid AND id = $3`,
          accountId, id, T1);
      }
      const reply = await pullSnapshot(h, device, { limit: 1000 }, { check: false });
      assert.equal(reply.status, 200, reply.text.slice(0, 300));
      const tasks = (reply.json['rows'] as Json[]).filter((r) => r['entity'] === 'task').map((r) => String(r['id']));
      const expected = [...tasks].sort((a, b) => (Buffer.compare(Buffer.from(a), Buffer.from(b))));
      assert.deepEqual(tasks, expected, 'snapshot ids are not in byte order');
      assert.ok(tasks.indexOf(ids[1] ?? '') < tasks.indexOf(ids[0] ?? ''), 'B... must precede a... in C order');
    });

    await scenario('snapshot pages are identical for limits 1, 3 and 1000 (same key sequence) and a repeat of a page is identical', async () => {
      const { device } = await account(h);
      const walk = async (limit: number): Promise<string[]> => {
        const keys: string[] = [];
        let after: string | undefined;
        for (let guard = 0; guard < 100; guard++) {
          const reply = await pullSnapshot(h, device, { after, limit }, { generation: after ? '1' : null });
          assert.equal(reply.status, 200, reply.text.slice(0, 200));
          for (const item of [...(reply.json['rows'] as Json[]), ...(reply.json['tombstones'] as Json[])]) keys.push(keyOf(item));
          if (reply.json['hasMore'] !== true) return keys;
          after = String(reply.json['next']);
        }
        return assert.fail('too many pages');
      };
      const [one, three, all] = [await walk(1), await walk(3), await walk(1000)];
      assert.equal(all.length, 11);
      assert.deepEqual(one, all);
      assert.deepEqual(three, all);
      const a = await pullSnapshot(h, device, { limit: 3 });
      const b = await pullSnapshot(h, device, { limit: 3 });
      assert.equal(a.text, b.text);
    });

    await scenario('read-cross-account-isolation: another account\'s rows, tombstones and keys never appear', async () => {
      const mine = await account(h, 'A');
      const theirs = await account(h, 'B');
      const secret = 'Other account only';
      const changed = await h.push(theirs.device, { cursor: SEED_REVISION, changes: [edit('o1', T1, 'Prepare', secret, SEED_REVISION)] });
      assert.equal(changed.status, 200);
      const private1 = '10000000-0000-4000-8000-000000000050';
      await h.prisma.tombstone.create({ data: { account_id: theirs.accountId, id: private1, entity: 'tasks', reason: 'deleted', revision: BigInt(SEED_REVISION + 1), deleted_at: new Date(h.clock.time) } });
      const pulled = await pullChanges(h, mine.device, { cursor: 0 });
      assert.equal(pulled.json['accountId'], mine.accountId);
      assert.ok(!pulled.text.includes(secret) && !pulled.text.includes(private1));
      const snapshot = await pullSnapshot(h, mine.device, { limit: 1000 });
      assert.ok(!snapshot.text.includes(secret) && !snapshot.text.includes(private1));
      // Another account's key in `after` is harmless: it is only a position.
      const after = await pullSnapshot(h, mine.device, { after: `task:${private1}`, limit: 1000 }, { generation: '1' });
      assert.equal(after.status, 200);
      assert.ok(!after.text.includes(secret));
      assert.equal((await pullChanges(h, theirs.device, { cursor: SEED_REVISION })).text.includes(secret), true);
    });

    await scenario('read sessions: unknown, revoked and expired tokens are 401 session_revoked; grace is account_deleted; a purged account is session_revoked', async () => {
      const { accountId } = await account(h);
      const stranger: Device = { label: 'S', installationId: randomUUID(), token: randomBytes(32).toString('base64url') };
      for (const route of [CHANGES, SNAPSHOT]) {
        const fetchAs = (device: Device | undefined) => get(h, device, route, route === CHANGES ? { cursor: 0 } : {}, { generation: '1' });
        assert.equal((await fetchAs(stranger)).json['code'], 'session_revoked', route);
        const missing = await fetchAs(undefined);
        assert.equal(missing.status, 401, route);
        const revoked = await h.addDevice(accountId, 'R');
        await h.prisma.session.delete({ where: { installationId: revoked.installationId } });
        assert.equal((await fetchAs(revoked)).json['code'], 'session_revoked', route);
        const expired = await h.addDevice(accountId, 'E');
        await h.prisma.session.update({ where: { installationId: expired.installationId }, data: { expiresAt: new Date(h.clock.time - 1) } });
        assert.equal((await fetchAs(expired)).json['code'], 'session_revoked', route);
      }
      const grace = await h.addDevice(accountId, 'G');
      await h.prisma.account.update({ where: { id: accountId }, data: { purgeAt: new Date(h.clock.time + 10 * DAY) } });
      for (const route of [CHANGES, SNAPSHOT]) {
        const pending = await get(h, grace, route, route === CHANGES ? { cursor: 0 } : {}, { generation: '1' });
        assert.equal(pending.status, 401, route);
        assert.equal(pending.json['code'], 'account_deleted', route);
      }
      await h.prisma.account.delete({ where: { id: accountId } });
      assert.equal((await pullChanges(h, grace, { cursor: 0 })).json['code'], 'session_revoked');
      assert.equal((await pullSnapshot(h, grace, {})).json['code'], 'session_revoked');
    });

    await scenario('reads are read-only and unlocked: a held account lock does not delay them, and they write no sync state', async () => {
      const { accountId, device } = await account(h);
      const before = await h.prisma.$queryRaw<{ n: number }[]>`SELECT (SELECT count(*) FROM account_sync WHERE account_id = ${accountId}::uuid)::int + (SELECT count(*) FROM sync_processed_ops WHERE account_id = ${accountId}::uuid)::int AS n`;
      const holder = await pgClient(url, schema);
      try {
        await holder.query('BEGIN');
        await holder.query('SELECT 1 FROM account_sync WHERE account_id = $1::uuid FOR UPDATE', [accountId]);
        assert.equal((await pullChanges(h, device, { cursor: 0 })).status, 200);
        assert.equal((await pullSnapshot(h, device, {})).status, 200);
      } finally {
        await holder.query('COMMIT').catch(() => undefined);
        await holder.end();
      }
      const after = await h.prisma.$queryRaw<{ n: number }[]>`SELECT (SELECT count(*) FROM account_sync WHERE account_id = ${accountId}::uuid)::int + (SELECT count(*) FROM sync_processed_ops WHERE account_id = ${accountId}::uuid)::int AS n`;
      assert.deepEqual(after, before);
    });

    await scenario('R1: a read runs REPEATABLE READ and READ ONLY, and a write committed meanwhile by another connection is not seen by the second read', async () => {
      const { accountId, device } = await account(h);
      const reads = h.app.get(SyncReads, { strict: false });
      const writer = await pgClient(url, schema);
      try {
        const seen = await reads.read({ authorization: `Bearer ${device.token}`, protocol: 1, dataGeneration: undefined, requestId: 'req-isolation' }, async ({ tx, accountId: scoped }) => {
          assert.equal(scoped, accountId);
          const [mode] = await tx.$queryRaw<{ iso: string; ro: string }[]>`SELECT current_setting('transaction_isolation') AS iso, current_setting('transaction_read_only') AS ro`;
          assert.deepEqual(mode, { iso: 'repeatable read', ro: 'on' });
          const title = async () => (await tx.$queryRaw<{ title: string }[]>`SELECT title FROM tasks WHERE account_id = ${accountId}::uuid AND id = ${T1}`)[0]?.title;
          const first = await title();
          await writer.query(`UPDATE tasks SET title = 'Committed meanwhile' WHERE account_id = $1::uuid AND id = $2`, [accountId, T1]);
          return { first, second: await title() };
        });
        assert.equal(seen.first, 'Prepare');
        assert.equal(seen.second, 'Prepare', 'the second read saw a write committed after the first');
        const fresh = await h.rows(accountId);
        assert.equal(fresh['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Committed meanwhile', 'the write was committed');
      } finally {
        await writer.end();
      }
    });

    await scenario('read logging: tokens and planner values never reach a log line', async () => {
      const { device, accountId } = await account(h);
      await pullChanges(h, device, { cursor: 0 });
      await pullSnapshot(h, device, {});
      const text = h.log.text();
      assert.ok(!text.includes(device.token), 'a bearer token was logged');
      assert.ok(!text.includes(accountId), 'an account ID was logged');
      assert.ok(!text.includes('Prepare'), 'a task title was logged');
    });
  } finally {
    for (const extra of configured.values()) await extra.close();
    await h.close();
  }
}
