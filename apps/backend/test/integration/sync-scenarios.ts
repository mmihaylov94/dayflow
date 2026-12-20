// V3-07 push scenarios on PostgreSQL through the real HTTP application (shared by the external and
// container modes). The JSON cases of conformance/sync-push.json run first, then the coded cases:
// idempotency, sessions, cursor and generation, limits, isolation, forced failures and logging.
// The harness is also used by sync-concurrency.ts. Nothing here is executed by the unit tests.
import assert from 'node:assert/strict';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';

import { AppModule } from '../../src/app.module.js';
import { Clock } from '../../src/common/clock.js';
import { configureApp } from '../../src/configure-app.js';
import { PRISMA_CLIENT } from '../../src/database/prisma.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { MailService } from '../../src/mail/mail.service.js';
import { memoryLogger, type MemoryLogger, testConfig } from '../support/app.js';
import { type Contract, loadContract, readConformance, resolveRevisions } from '../support/contract.js';
import { createRunClient } from '../support/database-session.js';
import { withRedaction } from '../support/database-target.js';

export const SEED_REVISION = 100;
const DAY = 86_400_000;
const PUSH = '/v1/sync/push';
const INSTANTS = new Set(['created_at', 'completed_at', 'reopened_at', 'checked_at']);
const DATES = new Set(['week_start', 'due_date', 'occurrence_date', 'anchor_date', 'start_date', 'until_date', 'generated_through']);

type Json = Record<string, unknown>;
type Patch = Partial<Record<string, ({ id: string } & Record<string, unknown>)[]>>;
/** Planner table name to Prisma delegate, in foreign-key order. */
const TABLES = [
  ['categories', 'category'], ['goals', 'goal'], ['lists', 'list'], ['task_series', 'taskSeries'], ['tasks', 'task'],
  ['task_checklist_items', 'taskChecklistItem'], ['series_checklist_items', 'seriesChecklistItem'], ['list_items', 'listItem'],
] as const;

export interface Device {
  label: string;
  installationId: string;
  token: string;
}

export interface Reply {
  batchId: string;
  status: number;
  headers: Headers;
  text: string;
  json: Json;
}

export interface Harness {
  prisma: PrismaClient;
  app: NestExpressApplication;
  base: string;
  contract: Contract;
  log: MemoryLogger;
  /** The injected clock, in milliseconds. */
  clock: { time: number };
  /** An account with the baseline rows patched by `before`, all at SEED_REVISION. */
  seedAccount(before?: Patch): Promise<string>;
  /** A device with its own session, valid for years from the clock. */
  addDevice(accountId: string, label: string): Promise<Device>;
  push(device: Device, body: Json, options?: { headers?: Record<string, string | undefined>; batchId?: string; check?: boolean }): Promise<Reply>;
  /** Planner rows of an account in the wire format of the fixtures (domain values). */
  rows(accountId: string): Promise<Record<string, Json[]>>;
  tombstones(accountId: string): Promise<Json[]>;
  state(accountId: string): Promise<{ lastRevision: number; dataGeneration: number; prunedThrough: number } | undefined>;
  close(): Promise<void>;
}

function domainValue(field: string, value: unknown): unknown {
  if (value instanceof Date) return DATES.has(field) ? value.toISOString().slice(0, 10) : value.toISOString();
  return typeof value === 'bigint' ? Number(value) : value;
}

function storageValue(field: string, value: unknown): unknown {
  if (typeof value === 'string' && DATES.has(field)) return new Date(`${value}T00:00:00.000Z`);
  if (typeof value === 'string' && INSTANTS.has(field)) return new Date(value);
  if (typeof value === 'number' && field.endsWith('_hundredths')) return BigInt(value);
  return value;
}

export async function createHarness(url: string, schema: string): Promise<Harness> {
  const prisma = createRunClient(url, schema);
  const clock = { time: Date.UTC(2033, 0, 1) };
  const log = memoryLogger();
  const mail: MailService = { send: () => undefined };
  const contract = await loadContract();
  const module = await Test.createTestingModule({ imports: [AppModule.register(testConfig(), log.logger)] })
    .overrideProvider(PRISMA_CLIENT).useValue(prisma)
    .overrideProvider(Clock).useValue({ now: () => new Date(clock.time) })
    .overrideProvider(MailService).useValue(mail)
    .compile();
  const app = module.createNestApplication<NestExpressApplication>({ bufferLogs: true });
  await configureApp(app);
  await app.listen(0, '127.0.0.1');
  const base = (await app.getUrl()).replace('[::1]', '127.0.0.1');
  const baseline = readConformance<Record<string, Json[]>>('baseline');
  const delegates = prisma as unknown as Record<string, { createMany(args: { data: Json[] }): Promise<unknown>; findMany(args: Json): Promise<Json[]> }>;
  let batches = 0;

  const harness: Harness = {
    prisma, app, base, contract, log, clock,
    async seedAccount(before = {}) {
      const email = `sync.${randomUUID()}@example.invalid`;
      const { id: accountId } = await prisma.account.create({ data: { email } });
      const state = structuredClone(baseline);
      for (const [table] of TABLES) {
        for (const patch of before[table] ?? []) {
          const current = state[table]?.find((row) => row['id'] === patch.id);
          if (current) Object.assign(current, patch);
          else state[table]?.push({ ...patch });
        }
      }
      const origin = randomUUID();
      for (const [table, delegate] of TABLES) {
        const data = (state[table] ?? []).map((row) => ({
          ...Object.fromEntries(Object.entries(row).map(([field, value]) => [field, storageValue(field, value)])),
          account_id: accountId, revision: BigInt(SEED_REVISION), origin_device_id: origin,
        }));
        if (data.length > 0) await delegates[delegate]?.createMany({ data });
      }
      const tombstones = (before as { tombstones?: Json[] }).tombstones ?? baseline['tombstones'] ?? [];
      if (tombstones.length > 0) {
        await prisma.tombstone.createMany({ data: tombstones.map((t) => ({
          account_id: accountId, id: String(t['id']), entity: String(t['entity']), reason: String(t['reason']),
          replaced_by: (t['replaced_by'] as string | null) ?? null, revision: BigInt(SEED_REVISION),
        })) });
      }
      return accountId;
    },
    async addDevice(accountId, label) {
      const installationId = randomUUID();
      const token = randomBytes(32).toString('base64url');
      await prisma.device.create({ data: { installationId, accountId } });
      await prisma.session.create({ data: {
        installationId, tokenHash: createHash('sha256').update(token).digest('hex'),
        createdAt: new Date(clock.time), renewedAt: new Date(clock.time),
        expiresAt: new Date(clock.time + 3000 * DAY), absoluteExpiresAt: new Date(clock.time + 3000 * DAY),
      } });
      return { label, installationId, token };
    },
    async push(device, body, options = {}) {
      const batchId = options.batchId ?? `batch-${++batches}-${randomUUID().slice(0, 8)}`;
      const overrides = new Map(Object.entries(options.headers ?? {}).map(([name, value]) => [name.toLowerCase(), value]));
      const headers: Record<string, string> = {};
      for (const [name, value] of Object.entries({
        authorization: `Bearer ${device.token}`, 'content-type': 'application/json', 'dayflow-sync-protocol': '1',
        'dayflow-data-generation': '1', 'idempotency-key': batchId,
      })) {
        const chosen = overrides.has(name) ? overrides.get(name) : value;
        if (chosen !== undefined) headers[name] = chosen;
      }
      const response = await fetch(base + PUSH, { method: 'POST', headers, body: JSON.stringify({ deviceId: device.installationId, batchId, ...body }) });
      const text = await response.clone().text();
      if (options.check !== false) await contract.checkResponse('POST', PUSH, response);
      return { batchId, status: response.status, headers: response.headers, text, json: JSON.parse(text) as Json };
    },
    async rows(accountId) {
      const result: Record<string, Json[]> = {};
      for (const [table, delegate] of TABLES) {
        const rows = await delegates[delegate]?.findMany({ where: { account_id: accountId } }) ?? [];
        result[table] = rows.map((row) => Object.fromEntries(Object.entries(row)
          .filter(([field]) => !['account_id', 'revision', 'updated_at', 'origin_device_id'].includes(field))
          .map(([field, value]) => [field, domainValue(field, value)])));
      }
      return result;
    },
    async tombstones(accountId) {
      return (await prisma.tombstone.findMany({ where: { account_id: accountId } })).map((t) => ({
        entity: t.entity, id: t.id, reason: t.reason, replaced_by: t.replaced_by,
      }));
    },
    async state(accountId) {
      const row = await prisma.accountSync.findUnique({ where: { account_id: accountId } });
      return row ? { lastRevision: Number(row.last_revision), dataGeneration: row.data_generation, prunedThrough: Number(row.pruned_through) } : undefined;
    },
    async close() {
      await app.close();
      await prisma.$disconnect();
    },
  };
  return harness;
}

/** Subset match with the fixture extensions `$absent` (keys that must be missing) and `$contains` (array elements). */
export function matches(actual: unknown, expected: unknown, where: string): void {
  if (Array.isArray(expected)) {
    assert.ok(Array.isArray(actual), `${where}: expected an array`);
    assert.equal(actual.length, expected.length, `${where}: array length`);
    expected.forEach((item, index) => matches(actual[index], item, `${where}[${index}]`));
    return;
  }
  if (typeof expected === 'object' && expected !== null) {
    const spec = expected as Json;
    const keys = Object.keys(spec);
    if (keys.length === 1 && keys[0] === '$contains') {
      assert.ok(Array.isArray(actual), `${where}: expected an array for $contains`);
      for (const [index, wanted] of (spec['$contains'] as unknown[]).entries()) {
        const found = actual.some((candidate) => {
          try {
            matches(candidate, wanted, where);
            return true;
          } catch {
            return false;
          }
        });
        assert.ok(found, `${where}: no element matches $contains[${index}]: ${JSON.stringify(wanted)} in ${JSON.stringify(actual)}`);
      }
      return;
    }
    assert.ok(typeof actual === 'object' && actual !== null && !Array.isArray(actual), `${where}: expected an object, got ${JSON.stringify(actual)}`);
    for (const [key, value] of Object.entries(spec)) {
      if (key === '$absent') {
        for (const absent of value as string[]) assert.ok(!Object.hasOwn(actual, absent), `${where}: ${absent} must be absent`);
      } else {
        assert.ok(Object.hasOwn(actual, key), `${where}: ${key} is missing in ${JSON.stringify(actual)}`);
        matches((actual as Json)[key], value, `${where}.${key}`);
      }
    }
    return;
  }
  assert.deepEqual(actual, expected, where);
}

interface FixtureStep {
  device: string;
  headers?: Record<string, string>;
  body?: Json;
  replay?: number;
  expect: { http: number; revision?: number | string; results?: unknown; problem?: unknown; identical?: boolean };
}
interface FixtureCase {
  name: string;
  before?: Patch;
  steps: FixtureStep[];
  after?: { rows?: Record<string, Json[]>; absent?: Record<string, string[]>; tombstones?: Json[] };
}

async function runFixture(h: Harness, fixture: FixtureCase): Promise<void> {
  const accountId = await h.seedAccount(fixture.before);
  const devices = new Map<string, Device>();
  const sent: { batchId: string; body: Json; reply: Reply }[] = [];
  let known = SEED_REVISION;
  for (const [index, raw] of fixture.steps.entries()) {
    const step = resolveRevisions(raw, SEED_REVISION);
    let device = devices.get(step.device);
    if (!device) {
      device = await h.addDevice(accountId, step.device);
      devices.set(step.device, device);
    }
    const where = `${fixture.name} step ${index}`;
    const original = step.replay === undefined ? undefined : sent[step.replay];
    if (step.replay !== undefined) assert.ok(original, `${where}: nothing to replay`);
    const body = original?.body ?? { cursor: known, ...step.body };
    const reply = await h.push(device, body, { headers: step.headers, batchId: original?.batchId });
    sent[index] = { batchId: reply.batchId, body, reply };
    assert.equal(reply.status, step.expect.http, `${where}: HTTP ${reply.status} ${reply.text.slice(0, 300)}`);
    if (step.expect.identical) assert.equal(reply.text, original?.reply.text, `${where}: the replay is not byte-identical`);
    if (step.expect.results !== undefined) matches(reply.json['results'], step.expect.results, `${where} results`);
    if (step.expect.problem !== undefined) matches(reply.json, step.expect.problem, `${where} problem`);
    if (reply.status === 200) {
      if (step.expect.revision !== undefined) assert.equal(reply.json['revision'], step.expect.revision, `${where}: revision`);
      assert.equal(reply.json['accountId'], accountId, `${where}: accountId`);
      known = Number(reply.json['revision']);
    }
    const state = await h.state(accountId);
    if (step.expect.revision !== undefined) assert.equal(state?.lastRevision ?? SEED_REVISION, step.expect.revision, `${where}: last_revision`);
  }
  const after = fixture.after;
  if (!after) return;
  const rows = await h.rows(accountId);
  for (const [table, expected] of Object.entries(after.rows ?? {})) {
    for (const patch of expected) {
      const found = (rows[table] ?? []).filter((row) => row['id'] === patch['id']);
      assert.equal(found.length, 1, `${fixture.name}: ${table} ${String(patch['id'])}`);
      matches(found[0], patch, `${fixture.name}: ${table} ${String(patch['id'])}`);
    }
  }
  for (const [table, ids] of Object.entries(after.absent ?? {})) {
    for (const id of ids) assert.ok(!(rows[table] ?? []).some((row) => row['id'] === id), `${fixture.name}: ${table} ${id} should be absent`);
  }
  if (after.tombstones) {
    const stored = await h.tombstones(accountId);
    assert.equal(stored.length, after.tombstones.length, `${fixture.name}: tombstone count`);
    for (const wanted of after.tombstones) {
      const found = stored.find((t) => t['id'] === wanted['id'] && t['entity'] === wanted['entity']);
      assert.ok(found, `${fixture.name}: tombstone ${String(wanted['id'])}`);
      matches(found, wanted, `${fixture.name}: tombstone`);
    }
  }
}

const T1 = '10000000-0000-4000-8000-000000000001';
const T2 = '10000000-0000-4000-8000-000000000002';
const title = (opId: string, id: string, from: string, to: string, extra: Json = {}): Json => ({
  opId, entity: 'task', id, kind: 'update', baseRevision: SEED_REVISION, fields: { title: { from, to } }, ...extra,
});
const ok = (reply: Reply, where: string): Json => {
  assert.equal(reply.status, 200, `${where}: ${reply.status} ${reply.text.slice(0, 300)}`);
  return reply.json;
};
const code = (reply: Reply): unknown => reply.json['code'];

export async function runSyncScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const scenario = (name: string, body: () => Promise<void>) => context.test(name, () => withRedaction(redact, body));
  try {
    for (const fixture of readConformance<FixtureCase[]>('sync-push')) {
      await scenario(`sync-push.json · ${fixture.name}`, () => runFixture(h, fixture));
    }

    await scenario('AC-SY3: a changed body under the same batch is 422 idempotency_mismatch and the batch is not reprocessed', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const batchId = 'same-batch';
      const first = await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'One')] }, { batchId });
      ok(first, 'first');
      const other = await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Two')] }, { batchId });
      assert.equal(other.status, 422);
      assert.equal(code(other), 'idempotency_mismatch');
      const replay = await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'One')] }, { batchId });
      assert.equal(replay.text, first.text);
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
      // The record is per device: another device with the same batch id is a new batch.
      const second = await h.addDevice(accountId, 'B');
      const fresh = await h.push(second, { cursor: SEED_REVISION + 1, changes: [title('o1', T2, 'Confirm', 'Three', { baseRevision: SEED_REVISION })] }, { batchId });
      assert.equal(ok(fresh, 'second device')['revision'], SEED_REVISION + 2);
    });

    await scenario('cross-account isolation: the same row IDs and batch ID in two accounts never meet', async () => {
      const [first, second] = [await h.seedAccount(), await h.seedAccount()];
      const [a, b] = [await h.addDevice(first, 'A'), await h.addDevice(second, 'A')];
      const one = await h.push(a, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Account one')] }, { batchId: 'shared' });
      const two = await h.push(b, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Account two')] }, { batchId: 'shared' });
      assert.equal(ok(one, 'one')['revision'], SEED_REVISION + 1);
      assert.equal(ok(two, 'two')['revision'], SEED_REVISION + 1);
      assert.notEqual(one.text, two.text);
      assert.equal((await h.rows(first))['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Account one');
      assert.equal((await h.rows(second))['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Account two');
      // A row of another account is not found, not visible.
      const lone = await h.seedAccount({ tasks: [{ id: '10000000-0000-4000-8000-000000000077', title: 'Only here', category_id: 'work_tasks', created_at: '2027-01-01T22:15:00.000Z' }] });
      const outsider = await h.push(await h.addDevice(first, 'C'), { cursor: SEED_REVISION + 1, changes: [title('o1', '10000000-0000-4000-8000-000000000077', 'Only here', 'x')] });
      assert.equal(((ok(outsider, 'outsider')['results'] as Json[])[0] ?? {})['code'], 'not_found');
      assert.ok(lone);
    });

    await scenario('AC-SY3: idempotency expires after exactly the retention period (180 days replay, +1 ms is 409 resetRequired)', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const body = { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Retained')] };
      const first = await h.push(device, body, { batchId: 'expiring' });
      ok(first, 'first');
      const start = h.clock.time;
      h.clock.time = start + 180 * DAY;
      const boundary = await h.push(device, body, { batchId: 'expiring' });
      assert.equal(boundary.text, first.text, 'exactly at the boundary the record still replays');
      h.clock.time = start + 180 * DAY + 1;
      const late = await h.push(device, body, { batchId: 'expiring' });
      assert.equal(late.status, 409);
      assert.equal(code(late), 'resetRequired');
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1, 'an expired batch is never reprocessed');
      h.clock.time = start;
    });

    await scenario('envelope and identity: key mismatch, duplicate ids, foreign deviceId and bad tokens are 400 invalid', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const other = await h.addDevice(accountId, 'B');
      const change = title('o1', T1, 'Prepare', 'x');
      const cases: [string, Json, Parameters<Harness['push']>[2]][] = [
        ['key differs from batchId', { cursor: SEED_REVISION, changes: [change] }, { headers: { 'idempotency-key': 'different' } }],
        ['no key', { cursor: SEED_REVISION, changes: [change] }, { headers: { 'idempotency-key': undefined } }],
        ['duplicate opId', { cursor: SEED_REVISION, changes: [change, change] }, {}],
        ['deviceId of another installation', { cursor: SEED_REVISION, deviceId: other.installationId, changes: [change] }, {}],
        ['token with a space', { cursor: SEED_REVISION, batchId: 'a b', changes: [change] }, { batchId: 'a b' }],
        ['empty changes', { cursor: SEED_REVISION, changes: [] }, {}],
        ['missing cursor', { changes: [change] }, {}],
        ['extra member', { cursor: SEED_REVISION, changes: [change], extra: 1 }, {}],
      ];
      for (const [name, body, options] of cases) {
        const reply = await h.push(device, body, { ...options, check: false });
        assert.equal(reply.status, 400, name);
        assert.equal(code(reply), 'invalid', name);
      }
      assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
    });

    await scenario('limits: 10,001 changes and an intent over 64 KiB are 400 invalid, 10,000 changes pass', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const many = (count: number) => Array.from({ length: count }, (_, i) => ({ opId: `n${i}`, entity: 'widget', id: `w${i}`, kind: 'noop' }));
      const accepted = await h.push(device, { cursor: SEED_REVISION, changes: many(10_000) });
      const results = ok(accepted, '10,000 changes')['results'] as Json[];
      assert.equal(results.length, 10_000);
      assert.ok(results.every((r) => r['status'] === 'rejected' && r['code'] === 'invalid'));
      const over = await h.push(device, { cursor: SEED_REVISION, changes: many(10_001) }, { check: false });
      assert.equal(over.status, 400);
      const bigIntent = { groupId: 'g', intent: { kind: 'edit', note: 'x'.repeat(65 * 1024) }, changes: [title('o1', T1, 'Prepare', 'x')] };
      const large = await h.push(device, { cursor: SEED_REVISION, changes: [bigIntent] }, { check: false });
      assert.equal(large.status, 400);
      assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
    });

    await scenario('cursor and generation: a cursor outside the retained range and another generation are 409 resetRequired', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      ok(await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'First')] }), 'first');
      const ahead = await h.push(device, { cursor: SEED_REVISION + 50, changes: [title('o1', T1, 'First', 'x')] });
      assert.equal(ahead.status, 409);
      assert.equal(code(ahead), 'resetRequired');
      assert.equal(ahead.json['accountId'], accountId);
      assert.equal(ahead.json['dataGeneration'], 1);
      await h.prisma.$executeRaw`UPDATE account_sync SET pruned_through = 50 WHERE account_id = ${accountId}::uuid`;
      const behind = await h.push(device, { cursor: 49, changes: [title('o1', T1, 'First', 'x')] });
      assert.equal(behind.status, 409);
      assert.equal(code(behind), 'resetRequired');
      ok(await h.push(device, { cursor: 50, changes: [title('o1', T1, 'First', 'Edge')] }), 'cursor at pruned_through');
      await h.prisma.$executeRaw`UPDATE account_sync SET data_generation = 2 WHERE account_id = ${accountId}::uuid`;
      const stale = await h.push(device, { cursor: SEED_REVISION + 2, changes: [title('o1', T1, 'Edge', 'x')] });
      assert.equal(stale.status, 409);
      assert.equal(stale.json['dataGeneration'], 2);
      ok(await h.push(device, { cursor: SEED_REVISION + 2, changes: [title('o1', T1, 'Edge', 'New generation')] }, { headers: { 'dayflow-data-generation': '2' } }), 'generation 2');
    });

    await scenario('sessions: unknown, revoked and expired tokens are 401 session_revoked; grace is account_deleted; a purged account is session_revoked', async () => {
      const accountId = await h.seedAccount();
      const body = { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'x')] };
      const stranger: Device = { label: 'S', installationId: randomUUID(), token: randomBytes(32).toString('base64url') };
      assert.equal(code(await h.push(stranger, body)), 'session_revoked');
      const revoked = await h.addDevice(accountId, 'R');
      await h.prisma.session.delete({ where: { installationId: revoked.installationId } });
      assert.equal(code(await h.push(revoked, body)), 'session_revoked');
      const expired = await h.addDevice(accountId, 'E');
      await h.prisma.session.update({ where: { installationId: expired.installationId }, data: { expiresAt: new Date(h.clock.time - 1) } });
      assert.equal(code(await h.push(expired, body)), 'session_revoked');
      const noHeader = await h.push(await h.addDevice(accountId, 'N'), body, { headers: { authorization: undefined }, check: false });
      assert.equal(noHeader.status, 401);
      const grace = await h.addDevice(accountId, 'G');
      await h.prisma.account.update({ where: { id: accountId }, data: { purgeAt: new Date(h.clock.time + 10 * DAY) } });
      const pending = await h.push(grace, body);
      assert.equal(pending.status, 401);
      assert.equal(code(pending), 'account_deleted');
      assert.equal((await h.rows(accountId))['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Prepare');
      await h.prisma.account.delete({ where: { id: accountId } });
      assert.equal(code(await h.push(grace, body)), 'session_revoked');
    });

    await scenario('F1 forced failure: a P0001 trigger on the processed-batch insert is 500 internal, writes nothing and a retry succeeds', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const body = { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Forced')] };
      await h.prisma.$executeRawUnsafe(`CREATE FUNCTION sync_test_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'forced' USING ERRCODE = 'P0001'; END $$`);
      await h.prisma.$executeRawUnsafe('CREATE TRIGGER sync_test_record BEFORE INSERT ON sync_processed_ops FOR EACH ROW EXECUTE FUNCTION sync_test_fail()');
      try {
        const failed = await h.push(device, body, { batchId: 'forced' });
        assert.equal(failed.status, 500);
        assert.equal(code(failed), 'internal');
        assert.equal((await h.rows(accountId))['tasks']?.find((r) => r['id'] === T1)?.['title'], 'Prepare');
        assert.equal((await h.prisma.$queryRaw<{ n: number }[]>`SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = ${accountId}::uuid`)[0]?.n, 0);
        assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
      } finally {
        await h.prisma.$executeRawUnsafe('DROP TRIGGER IF EXISTS sync_test_record ON sync_processed_ops');
        await h.prisma.$executeRawUnsafe('DROP FUNCTION IF EXISTS sync_test_fail()');
      }
      const retried = await h.push(device, body, { batchId: 'forced' });
      assert.equal(ok(retried, 'retry')['revision'], SEED_REVISION + 1);
    });

    await scenario('F1 forced failure: a 23514 trigger on one task row rejects only that op as invariant_conflict, the rest applies in one revision', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      await h.prisma.$executeRawUnsafe(`CREATE FUNCTION sync_test_check() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW.title = 'poison' THEN RAISE EXCEPTION 'forced' USING ERRCODE = '23514'; END IF; RETURN NEW; END $$`);
      await h.prisma.$executeRawUnsafe('CREATE TRIGGER sync_test_task BEFORE UPDATE ON tasks FOR EACH ROW EXECUTE FUNCTION sync_test_check()');
      try {
        const reply = await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'poison'), title('o2', T2, 'Confirm', 'fine')] });
        const results = ok(reply, 'mixed')['results'] as Json[];
        matches(results, [{ opId: 'o1', status: 'rejected', code: 'invariant_conflict' }, { opId: 'o2', status: 'applied', revision: SEED_REVISION + 1 }], 'results');
        assert.equal(reply.json['revision'], SEED_REVISION + 1);
        const tasks = (await h.rows(accountId))['tasks'] ?? [];
        assert.equal(tasks.find((r) => r['id'] === T1)?.['title'], 'Prepare');
        assert.equal(tasks.find((r) => r['id'] === T2)?.['title'], 'fine');
      } finally {
        await h.prisma.$executeRawUnsafe('DROP TRIGGER IF EXISTS sync_test_task ON tasks');
        await h.prisma.$executeRawUnsafe('DROP FUNCTION IF EXISTS sync_test_check()');
      }
    });

    await scenario('logging: planner values and tokens of a push never reach a log line', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const secret = `Zq-private-${randomUUID()}`;
      ok(await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', secret)] }), 'push');
      const text = h.log.text();
      assert.ok(!text.includes(secret), 'a task title was logged');
      assert.ok(!text.includes(device.token), 'a bearer token was logged');
    });
  } finally {
    await h.close();
  }
}
