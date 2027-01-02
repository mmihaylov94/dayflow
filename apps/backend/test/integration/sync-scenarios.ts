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
import type { AppConfig } from '../../src/config/config.js';
import { Planner } from '../../src/planner/planner.module.js';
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
const DATES = new Set(['week_start', 'due_date', 'occurrence_date', 'anchor_date', 'start_date', 'until_date', 'generated_through', 'target_date']);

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

export async function createHarness(url: string, schema: string, config: Partial<AppConfig> = {}): Promise<Harness> {
  const prisma = createRunClient(url, schema);
  const clock = { time: Date.UTC(2033, 0, 1) };
  const log = memoryLogger();
  const mail: MailService = { send: () => undefined };
  const contract = await loadContract();
  const module = await Test.createTestingModule({ imports: [AppModule.register(testConfig(config), log.logger)] })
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
          // V3-08 C1: server stamps follow the harness clock, so retention sees the seeded age.
          deleted_at: new Date(clock.time),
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
  /** A case that needs a server limit the runner cannot configure yet (J2); it is listed but skipped. */
  /** A test-only server setting this case needs (syncMaxGroupChanges ...): the case runs on an app started with it. */
  config?: Partial<AppConfig>;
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
    const configured = new Map<string, Harness>();
    for (const fixture of readConformance<FixtureCase[]>('sync-push')) {
      const key = JSON.stringify(fixture.config ?? {});
      let target = h;
      if (fixture.config) {
        target = configured.get(key) ?? await createHarness(url, schema, fixture.config);
        configured.set(key, target);
      }
      await scenario(`sync-push.json · ${fixture.name}`, () => runFixture(target, fixture));
    }
    for (const extra of configured.values()) await extra.close();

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

    await scenario('limits: 400 changes pass, 401 are 413 batch_too_large, 10,001 top-level changes are 400 (schema maxItems), an intent over 64 KiB is a per-group rejection', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const many = (count: number) => Array.from({ length: count }, (_, i) => ({ opId: `n${i}`, entity: 'widget', id: `w${i}`, kind: 'noop' }));
      const accepted = await h.push(device, { cursor: SEED_REVISION, changes: many(400) });
      const results = ok(accepted, '400 changes')['results'] as Json[];
      assert.equal(results.length, 400);
      assert.ok(results.every((r) => r['status'] === 'rejected' && r['code'] === 'invalid'));
      const over = await h.push(device, { cursor: SEED_REVISION, changes: many(401) });
      assert.equal(over.status, 413);
      assert.equal(code(over), 'batch_too_large');
      assert.equal(over.json['maxChanges'], 400);
      const schemaOver = await h.push(device, { cursor: SEED_REVISION, changes: many(10_001) }, { check: false });
      assert.equal(schemaOver.status, 400);
      const bigIntent = { groupId: 'g', intent: { kind: 'edit', note: 'x'.repeat(65 * 1024) }, changes: [title('o1', T1, 'Prepare', 'x')] };
      const large = await h.push(device, { cursor: SEED_REVISION, changes: [bigIntent] });
      matches(ok(large, 'large intent')['results'], [{ groupId: 'g', status: 'rejected', code: 'invalid', errors: { $contains: [{ field: 'changes[0].intent', code: 'too_large' }] } }], 'results');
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
    // F002 (plan 028 sections B, C, E). Scenarios marked J1 need the server changes of A4/B5 (limits after the lookup, new problem codes).
    await scenario('F002: the same opId in two batches is two operations (the second is a noop by value)', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const first = ok(await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Once')] }, { batchId: 'b1' }), 'first');
      assert.equal(first['revision'], SEED_REVISION + 1);
      const second = ok(await h.push(device, { cursor: SEED_REVISION + 1, changes: [title('o1', T1, 'Prepare', 'Once')] }, { batchId: 'b2' }), 'second');
      assert.equal(second['revision'], SEED_REVISION + 1);
      matches(second['results'], [{ opId: 'o1', status: 'noop', $absent: ['revision'] }], 'second results');
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
    });

    await scenario('F002: a lost acknowledgement is answered by a byte-identical replay, also after the cursor moved on', async () => {
      const accountId = await h.seedAccount();
      const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
      const first = await h.push(a, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Lost ack')] }, { batchId: 'lost' });
      ok(first, 'first');
      ok(await h.push(b, { cursor: SEED_REVISION + 1, changes: [title('o1', T2, 'Confirm', 'Elsewhere', { baseRevision: SEED_REVISION })] }), 'other device');
      const replay = await h.push(a, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Lost ack')] }, { batchId: 'lost' });
      assert.equal(replay.status, 200);
      assert.equal(replay.text, first.text);
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 2);
    });

    await scenario('F002: a record of another data generation is answered 409 resetRequired, not replayed', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      ok(await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Old generation')] }, { batchId: 'old' }), 'first');
      await h.prisma.$executeRaw`UPDATE account_sync SET data_generation = 2 WHERE account_id = ${accountId}::uuid`;
      const replay = await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Old generation')] }, { batchId: 'old', headers: { 'Dayflow-Data-Generation': '1' } });
      assert.equal(replay.status, 409);
      assert.equal(code(replay), 'resetRequired');
    });

    // Final limits (decision 003): 400 changes per batch, one top-level change exempt, a group of up to 10,000 members.
    const bulk = (count: number, from: number): Json[] => Array.from({ length: count }, (_, i) => ({
      opId: `b${from + i}`, entity: 'task', id: `30000000-0000-4000-8000-${String(from + i).padStart(12, '0')}`, kind: 'create', origin: 'user',
      values: { title: `Bulk ${i}`, category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, week_start: null, due_date: null,
        planned_time: null, series_id: null, occurrence_date: null, content_mode: 'notes', notes: null, completed_at: null, reopened_at: null,
        created_at: '2027-01-05T08:00:00.000Z' },
    }));
    const bulkGroup = (count: number, from: number): Json => ({ groupId: 'g1', intent: { kind: 'edit', type: 'edit_bulk' }, changes: bulk(count, from).map((c, i) => ({ ...c, opId: `m${i + 1}` })) });
    const recordsOf = (accountId: string) => h.prisma.$queryRaw<{ n: number }[]>`SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = ${accountId}::uuid`;

    await scenario('F002 J2: 400 ordinary changes are applied; 401 are 413 with maxChanges 400 and nothing stored, and a rebatch of 400 under a new batch ID is applied once', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const big = await h.push(device, { cursor: SEED_REVISION, changes: bulk(401, 1) });
      assert.equal(big.status, 413);
      assert.equal(code(big), 'batch_too_large');
      assert.equal(big.json['maxChanges'], 400);
      assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
      assert.equal((await recordsOf(accountId))[0]?.n, 0, 'a 413 stores no record');
      const first = ok(await h.push(device, { cursor: SEED_REVISION, changes: bulk(400, 1) }), '400');
      assert.equal(first['revision'], SEED_REVISION + 1);
      assert.ok((first['results'] as Json[]).every((r) => r['status'] === 'applied'));
      const second = ok(await h.push(device, { cursor: SEED_REVISION + 1, changes: bulk(1, 401) }), 'the 401st');
      assert.equal(second['revision'], SEED_REVISION + 2);
      assert.equal((await h.rows(accountId))['tasks']?.filter((r) => String(r['id']).startsWith('30000000')).length, 401);
    });

    await scenario('F002 J2: a batch of exactly the maximum replays byte for byte', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const first = await h.push(device, { cursor: SEED_REVISION, changes: bulk(400, 1) }, { batchId: 'max' });
      ok(first, 'max');
      const replay = await h.push(device, { cursor: SEED_REVISION, changes: bulk(400, 1) }, { batchId: 'max' });
      assert.equal(replay.text, first.text);
    });

    for (const members of [401, 10_000]) {
      await scenario(`F002 J2: one group of ${members} members alone is exempt from the batch limit and applied; beside one ordinary change it is 413`, async () => {
        const accountId = await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const beside = await h.push(device, { cursor: SEED_REVISION, changes: [bulkGroup(members, 1), ...bulk(1, 20_000)] });
        assert.equal(beside.status, 413);
        assert.equal(beside.json['maxChanges'], 400);
        assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
        const alone = ok(await h.push(device, { cursor: SEED_REVISION, changes: [bulkGroup(members, 1)] }), 'alone');
        matches(alone['results'], [{ groupId: 'g1', status: 'applied', revision: SEED_REVISION + 1 }], 'results');
        assert.equal((await h.rows(accountId))['tasks']?.filter((r) => String(r['id']).startsWith('30000000')).length, members);
      });
    }

    // F002 section B and the limits. Every scenario here is awaited, so none can be cancelled into a todo.
    const S4 = '10000000-0000-4000-8000-000000000004';
    const I7 = '10000000-0000-4000-8000-000000000007';
    const occurrence = (n: number, date: string): Json => ({
      id: `10000000-0000-4000-8000-${String(1000 + n).padStart(12, '0')}`, title: `Occurrence ${n}`, category_id: 'work_tasks',
      created_at: '2027-01-01T22:15:00.000Z', series_id: S4, occurrence_date: date, week_start: '2027-01-04', due_date: date, planned_time: '09:00',
    });
    const dateOf = (n: number) => new Date(Date.UTC(2027, 0, 5 + n)).toISOString().slice(0, 10);
    const remove = (opId: string, entity: string, id: string): Json => ({ opId, entity, id, kind: 'delete', baseRevision: SEED_REVISION });

    await scenario('F002 B: a whole-series delete over 200 occurrences, two of them uncovered, answers changed with a bounded current and writes nothing', async () => {
      const tasks = Array.from({ length: 200 }, (_, n) => occurrence(n, dateOf(n)) as { id: string } & Json);
      const accountId = await h.seedAccount({ tasks });
      const device = await h.addDevice(accountId, 'A');
      const covered = tasks.slice(2);
      const changes: Json[] = [{
        groupId: 'g1', intent: { kind: 'delete', type: 'delete_series' },
        changes: [remove('m1', 'task_series', S4), remove('m2', 'series_checklist_item', I7), ...covered.map((t, n) => remove(`m${n + 3}`, 'task', String(t['id'])))],
      }];
      const reply = await h.push(device, { cursor: SEED_REVISION, changes });
      const results = ok(reply, 'delete')['results'] as Json[];
      matches(results, [{ groupId: 'g1', status: 'rejected', code: 'changed' }], 'results');
      const current = results[0]?.['current'] as Json[];
      const ids = current.map((row) => String(row['id']));
      assert.ok(ids.includes(String(tasks[0]?.['id'])) && ids.includes(String(tasks[1]?.['id'])), 'both uncovered occurrences are returned');
      assert.ok(ids.includes(S4), 'the series is returned');
      assert.ok(current.length <= 8, `current is bounded by the uncovered family, got ${current.length}`);
      assert.ok(!ids.includes(String(covered[0]?.['id'])), 'a covered occurrence is not returned');
      assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
      assert.equal((await h.rows(accountId))['tasks']?.filter((r) => r['series_id'] === S4).length, 200);
      assert.equal((await h.tombstones(accountId)).length, 0);
    });

    await scenario('F002 B: a whole-series delete with a stale covered member rolls everything back', async () => {
      const tasks = [0, 1, 2].map((n) => occurrence(n, dateOf(n)) as { id: string } & Json);
      const accountId = await h.seedAccount({ tasks });
      const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
      const last = String(tasks[2]?.['id']);
      ok(await h.push(b, { cursor: SEED_REVISION, changes: [title('o1', last, 'Occurrence 2', 'Edited elsewhere')] }), 'edit');
      const group = { groupId: 'g1', intent: { kind: 'delete', type: 'delete_series' }, changes: [
        remove('m1', 'task_series', S4), remove('m2', 'series_checklist_item', I7), ...tasks.map((t, n) => remove(`m${n + 3}`, 'task', String(t['id']))),
      ] };
      const reply = await h.push(a, { cursor: SEED_REVISION + 1, changes: [group] });
      matches(ok(reply, 'delete')['results'], [{ groupId: 'g1', status: 'rejected', code: 'changed' }], 'results');
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
      assert.equal((await h.tombstones(accountId)).length, 0);
      const rows = await h.rows(accountId);
      assert.ok(rows['task_series']?.some((r) => r['id'] === S4));
      assert.equal(rows['tasks']?.filter((r) => r['series_id'] === S4).length, 3);
    });

    await scenario('F002 B: a stop that was read before a remote generation is chain_changed and returns the chain', async () => {
      const accountId = await h.seedAccount();
      const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
      const generated = occurrence(5, '2027-01-05');
      ok(await h.push(b, { cursor: SEED_REVISION, changes: [
        { opId: 'o1', entity: 'task_series', id: S4, kind: 'update', baseRevision: SEED_REVISION, fields: { generated_through: { from: '2027-01-04', to: '2027-01-05' } } },
        { opId: 'o2', entity: 'task', id: generated['id'], kind: 'create', origin: 'generated', untouched: true, values: { ...generated, category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, content_mode: 'notes', notes: null, completed_at: null, reopened_at: null } },
      ] }), 'remote generation');
      const stop = { groupId: 'g1', intent: { kind: 'series', type: 'stop_series', chainRevision: SEED_REVISION }, changes: [
        { opId: 'm1', entity: 'task_series', id: S4, kind: 'update', baseRevision: SEED_REVISION, fields: { recurrence: {
          from: { repeat_rule: 'daily', weekdays: null, anchor_date: '2027-01-04', start_date: '2027-01-04', until_date: null, end_count: null, due_offset_days: 0, planned_time: '09:00' },
          to: { repeat_rule: 'daily', weekdays: null, anchor_date: '2027-01-04', start_date: '2027-01-04', until_date: '2027-01-04', end_count: null, due_offset_days: 0, planned_time: '09:00' } } } },
      ] };
      const reply = await h.push(a, { cursor: SEED_REVISION + 1, changes: [stop] });
      matches(ok(reply, 'stop')['results'], [{ groupId: 'g1', status: 'rejected', code: 'chain_changed', chain: { $contains: [{ entity: 'task_series', id: S4 }] } }], 'results');
    });

    // The limits after the idempotency lookup (F002 A4).
    await scenario('F002 A4: a group with an intent over 64 KiB is rejected invalid/too_large, is stored with the batch and replays byte for byte', async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const big = { groupId: 'g1', intent: { kind: 'edit', type: 'edit_test', padding: 'x'.repeat(65 * 1024) }, changes: [title('m1', T1, 'Prepare', 'In the big group')] };
      const body = { cursor: SEED_REVISION, changes: [big, title('o2', T2, 'Confirm', 'Unrelated')] };
      const first = await h.push(device, body, { batchId: 'too-large' });
      matches(ok(first, 'first')['results'], [
        { groupId: 'g1', status: 'rejected', code: 'invalid', errors: { $contains: [{ field: 'changes[0].intent', code: 'too_large' }] } }, { opId: 'o2', status: 'applied' },
      ], 'results');
      const titles = (await h.rows(accountId))['tasks'] ?? [];
      assert.equal(titles.find((r) => r['id'] === T1)?.['title'], 'Prepare');
      assert.equal(titles.find((r) => r['id'] === T2)?.['title'], 'Unrelated');
      const replay = await h.push(device, body, { batchId: 'too-large' });
      assert.equal(replay.text, first.text);
      assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
    });

    await scenario('F002 B: after a stop, an untouched generated create past the end is series_ended and a completed one is applied', async () => {
      const accountId = await h.seedAccount({ task_series: [{ id: S4, until_date: '2027-01-06' }] });
      const device = await h.addDevice(accountId, 'A');
      const create = (opId: string, n: number, extra: Json, untouched: boolean): Json => ({
        opId, entity: 'task', id: `10000000-0000-4000-8000-${String(2000 + n).padStart(12, '0')}`, kind: 'create', origin: 'generated', ...(untouched && { untouched: true }),
        values: { title: 'Repeat', category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, week_start: '2027-01-11', due_date: '2027-01-12',
          planned_time: '09:00', series_id: S4, occurrence_date: '2027-01-12', content_mode: 'notes', notes: null, completed_at: null, reopened_at: null,
          created_at: '2027-01-12T08:00:00.000Z', ...extra },
      });
      const reply = await h.push(device, { cursor: SEED_REVISION, changes: [
        create('o1', 1, {}, true),
        create('o2', 2, { completed_at: '2027-01-12T09:00:00.000Z' }, false),
      ] });
      matches(ok(reply, 'after the stop')['results'], [{ opId: 'o1', status: 'rejected', code: 'series_ended' }, { opId: 'o2', status: 'applied' }], 'results');
    });

    await scenario('F002: seriesFamily returns the template items, the live occurrences and their items of the named series only, in a stable order', async () => {
      const planner = h.app.get(Planner, { strict: false });
      const mk = (n: number, date: string): { id: string } & Json => ({
        id: `10000000-0000-4000-8000-${String(3000 + n).padStart(12, '0')}`, title: `Occurrence ${n}`, category_id: 'work_tasks',
        created_at: '2027-01-01T22:15:00.000Z', series_id: S4, occurrence_date: date, week_start: '2027-01-04', due_date: date, planned_time: '09:00',
      });
      const tasks = [mk(2, '2027-01-07'), mk(1, '2027-01-06')];
      const accountId = await h.seedAccount({
        tasks, task_checklist_items: [{ id: '10000000-0000-4000-8000-000000003100', task_id: tasks[1]?.['id'] as string, title: 'Step', sort_key: 'v', created_at: '2027-01-01T22:15:00.000Z' }],
      });
      const other = await h.seedAccount({ tasks: [mk(9, '2027-01-06')] });
      const family = await h.prisma.$transaction((tx) => planner.seriesFamily(tx, accountId, [S4]));
      assert.deepEqual(family.templates.map((r) => r.id), [I7]);
      assert.deepEqual(family.occurrences.map((r) => r.id), [tasks[1]?.['id'], tasks[0]?.['id']], 'ordered by occurrence date');
      assert.deepEqual(family.items.map((r) => r.id), ['10000000-0000-4000-8000-000000003100']);
      const none = await h.prisma.$transaction((tx) => planner.seriesFamily(tx, accountId, []));
      assert.deepEqual(none, { templates: [], occurrences: [], items: [] });
      const foreign = await h.prisma.$transaction((tx) => planner.seriesFamily(tx, other, ['10000000-0000-4000-8000-00000000dead']));
      assert.deepEqual(foreign.occurrences, []);
      const mine = await h.prisma.$transaction((tx) => planner.seriesFamily(tx, other, [S4]));
      assert.equal(mine.occurrences.length, 1, 'another account sees only its own occurrence');
    });

    await scenario('F002: Applied.cost counts the rows loaded plus the rows written, and a no-change group costs only its loads', async () => {
      const planner = h.app.get(Planner, { strict: false });
      const accountId = await h.seedAccount();
      const context = { accountId, deviceId: randomUUID(), revision: BigInt(SEED_REVISION + 1), now: new Date(h.clock.time) };
      const run = async (values: Json) => {
        const outcome: { cost: number; written: number } = { cost: 0, written: 0 };
        await h.prisma.$transaction(async (tx) => {
          const applied = await planner.applyIn(tx, context, { kind: 'edit', changes: [{ entity: 'tasks', id: T1, action: 'update', values }] } as never);
          outcome.cost = applied.cost;
          outcome.written = applied.written.length;
          throw new Error('rollback');
        }).catch((error: unknown) => assert.equal((error as Error).message, 'rollback'));
        return outcome;
      };
      const changed = await run({ title: 'Cost check' });
      const same = await run({ title: 'Prepare' });
      assert.ok(changed.written >= 1);
      assert.ok(changed.cost > changed.written, 'the loaded rows are counted');
      assert.equal(same.written, 0);
      assert.equal(changed.cost - changed.written, same.cost - same.written, 'the same group loads the same rows');
    });

    // RH1 (decisions 008 and 009): sync reads a parent's children only when its change can affect a rule that reads them. Every
    // child-dependent invariant must still fire or apply correctly (syncCheckAfterImages is on in testConfig).
    {
      const STAMP = '2027-01-01T22:15:00.000Z';
      const itemsOf = async (accountId: string, taskId: string) => ((await h.rows(accountId))['task_checklist_items'] ?? []).filter((r) => r['task_id'] === taskId);
      const del = (opId: string, entity: string, rowId: string): Json => ({ opId, entity, id: rowId, kind: 'delete', baseRevision: SEED_REVISION });
      const grp = (kind: string, changes: Json[], extra: Json = {}): Json => ({ groupId: 'g1', intent: { kind, type: `${kind}_rh1`, ...extra }, changes });
      const upd = (opId: string, entity: string, rowId: string, fields: Json): Json => ({ opId, entity, id: rowId, kind: 'update', baseRevision: SEED_REVISION, fields });
      const I6 = '10000000-0000-4000-8000-000000000006';
      const LIST = '10000000-0000-4000-8000-000000000009';
      const L11 = '10000000-0000-4000-8000-000000000011';
      const L12 = '10000000-0000-4000-8000-000000000012';
      const results = (reply: Reply, where: string) => ok(reply, where)['results'] as Json[];

      await scenario('RH1 C1: a switch to notes mode with checklist items left is rejected and nothing is written; deleting the items in the group applies', async () => {
        const accountId = await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const toNotes = (opId: string): Json => upd(opId, 'task', T2, { content: { from: { content_mode: 'checklist', notes: null }, to: { content_mode: 'notes', notes: null } } });
        const rejected = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('content', [toNotes('m1')])] }), 'to notes');
        matches(rejected, [{ groupId: 'g1', status: 'rejected', code: 'invariant_conflict', rule: 'C1' }], 'results');
        assert.equal((await itemsOf(accountId, T2)).length, 1);
        assert.equal((await h.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
        const applied = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('content', [toNotes('m1'), del('m2', 'task_checklist_item', I6)])] }), 'with the items');
        matches(applied, [{ groupId: 'g1', status: 'applied' }], 'results');
        assert.equal((await itemsOf(accountId, T2)).length, 0);
      });

      await scenario('RH1: a reopen that leaves checked_by_completion items checked is rejected; the completion group that unchecks them applies', async () => {
        const done = '2027-01-04T10:00:00.000Z';
        const accountId = await h.seedAccount({
          tasks: [{ id: T2, completed_at: done }], task_checklist_items: [{ id: I6, checked_at: done, checked_by_completion: true }],
        });
        const device = await h.addDevice(accountId, 'A');
        const reopen: Json = upd('m1', 'task', T2, { completion: { from: { completed_at: done, reopened_at: null }, to: { completed_at: null, reopened_at: '2027-01-05T09:00:00.000Z' } } });
        const uncheck: Json = upd('m2', 'task_checklist_item', I6, { checked: { from: { checked_at: done, checked_by_completion: true }, to: { checked_at: null, checked_by_completion: false } } });
        const rejected = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('completion', [reopen])] }), 'reopen alone');
        matches(rejected, [{ groupId: 'g1', status: 'rejected' }], 'results');
        assert.equal((await h.rows(accountId))['tasks']?.find((r) => r['id'] === T2)?.['completed_at'], done);
        const applied = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('completion', [reopen, uncheck])] }), 'reopen with the items');
        matches(applied, [{ groupId: 'g1', status: 'applied' }], 'results');
        assert.equal((await itemsOf(accountId, T2))[0]?.['checked_at'], null);
      });

      await scenario('RH1 C2: a task delete without its items is rejected; the delete group with them applies and tombstones both', async () => {
        const accountId = await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const alone = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('delete', [del('m1', 'task', T2)])] }), 'delete alone');
        matches(alone, [{ groupId: 'g1', status: 'rejected' }], 'results');
        assert.ok((await h.rows(accountId))['tasks']?.some((r) => r['id'] === T2), 'the task is still there');
        const group = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('delete', [del('m1', 'task', T2), del('m2', 'task_checklist_item', I6)])] }), 'delete group');
        matches(group, [{ groupId: 'g1', status: 'applied' }], 'results');
        const tombstones = await h.tombstones(accountId);
        assert.ok(tombstones.some((t) => t['id'] === T2) && tombstones.some((t) => t['id'] === I6));
      });

      await scenario('RH1: a list delete group with its items applies; the list alone is rejected', async () => {
        const accountId = await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const alone = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('delete', [del('m1', 'list', LIST)])] }), 'list alone');
        matches(alone, [{ groupId: 'g1', status: 'rejected' }], 'results');
        assert.ok((await h.rows(accountId))['lists']?.some((r) => r['id'] === LIST));
        const group = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('delete', [del('m1', 'list', LIST), del('m2', 'list_item', L11), del('m3', 'list_item', L12)])] }), 'list group');
        matches(group, [{ groupId: 'g1', status: 'applied' }], 'results');
        assert.ok(!(await h.rows(accountId))['list_items']?.some((r) => r['list_id'] === LIST));
      });

      await scenario('RH1: a series content_mode change keeps C1 for its template items', async () => {
        const accountId = await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const toNotes = (opId: string): Json => upd(opId, 'task_series', S4, { series_content: { from: { content_mode: 'checklist', notes: null }, to: { content_mode: 'notes', notes: null } } });
        const rejected = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('content', [toNotes('m1')])] }), 'series to notes');
        matches(rejected, [{ groupId: 'g1', status: 'rejected', rule: 'C1' }], 'results');
        const applied = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('content', [toNotes('m1'), del('m2', 'series_checklist_item', I7)])] }), 'with the template items');
        matches(applied, [{ groupId: 'g1', status: 'applied' }], 'results');
      });

      await scenario('RH1: a subtask conversion group applies on a task whose checklist is not read', async () => {
        const accountId = await h.seedAccount();
        const device = await h.addDevice(accountId, 'A');
        const created: Json = { opId: 'm1', entity: 'task', id: '10000000-0000-4000-8000-000000009001', kind: 'create', origin: 'user', values: {
          title: 'Trip', category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, week_start: null, due_date: null, planned_time: null,
          series_id: null, occurrence_date: null, content_mode: 'notes', notes: null, completed_at: null, reopened_at: null, created_at: '2027-01-05T08:00:00.000Z' } };
        const reply = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('convert', [created, del('m2', 'task_checklist_item', I6)], { sourceTaskId: T2 })] }), 'convert');
        matches(reply, [{ groupId: 'g1', status: 'applied' }], 'results');
        assert.equal((await itemsOf(accountId, T2)).length, 0);
      });

      await scenario('RH1: item operations and a parent title edit in one batch both apply, and the other items are untouched', async () => {
        const accountId = await h.seedAccount({ task_checklist_items: [{ id: '10000000-0000-4000-8000-000000009101', task_id: T2, title: 'Second', sort_key: 'w', created_at: STAMP }] });
        const device = await h.addDevice(accountId, 'A');
        const reply = results(await h.push(device, { cursor: SEED_REVISION, changes: [
          upd('o1', 'task_checklist_item', I6, { title: { from: 'Step', to: 'Renamed step' } }), title('o2', T2, 'Confirm', 'Parent renamed'),
          { opId: 'o3', entity: 'task_checklist_item', id: '10000000-0000-4000-8000-000000009102', kind: 'create', origin: 'user', values: {
            task_id: T2, title: 'Third', sort_key: 'x', checked_at: null, checked_by_completion: false, source_list_id: null, source_item_id: null, created_at: STAMP } },
        ] }), 'batch');
        matches(reply, [{ opId: 'o1', status: 'applied' }, { opId: 'o2', status: 'applied' }, { opId: 'o3', status: 'applied' }], 'results');
        const items = await itemsOf(accountId, T2);
        assert.equal(items.length, 3);
        assert.equal(items.find((r) => r['id'] === '10000000-0000-4000-8000-000000009101')?.['title'], 'Second');
      });

      await scenario('RH1 B: a whole-series delete still returns the family of an uncovered occurrence in current', async () => {
        const occurrence = '10000000-0000-4000-8000-000000009201';
        const item = '10000000-0000-4000-8000-000000009202';
        const accountId = await h.seedAccount({
          tasks: [{ id: occurrence, title: 'Occurrence', category_id: 'work_tasks', created_at: STAMP, content_mode: 'checklist', series_id: S4, occurrence_date: '2027-01-05', week_start: '2027-01-04', due_date: '2027-01-05', planned_time: '09:00' }],
          task_checklist_items: [{ id: item, task_id: occurrence, title: 'Item', sort_key: 'v', created_at: STAMP }],
        });
        const device = await h.addDevice(accountId, 'A');
        const reply = results(await h.push(device, { cursor: SEED_REVISION, changes: [grp('delete', [del('m1', 'task_series', S4), del('m2', 'series_checklist_item', I7)])] }), 'series delete');
        matches(reply, [{ groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [{ entity: 'task', id: occurrence }, { entity: 'task_checklist_item', id: item }] } }], 'results');
      });

      const manyItems = async (accountId: string, taskId: string, count: number, prefix: number) => {
        const origin = randomUUID();
        for (let from = 0; from < count; from += 1000) {
          await h.prisma.taskChecklistItem.createMany({ data: Array.from({ length: Math.min(1000, count - from) }, (_, k) => ({
            id: `60000000-0000-4000-8000-${String(prefix * 100_000 + from + k + 1).padStart(12, '0')}`, account_id: accountId, task_id: taskId, title: `Item ${from + k}`,
            sort_key: `k${String(from + k).padStart(5, '0')}V`, checked_at: null, checked_by_completion: false, source_list_id: null, source_item_id: null,
            created_at: new Date(STAMP), revision: BigInt(SEED_REVISION), origin_device_id: origin,
          })) });
        }
      };

      await scenario('RH1: a title edit on a task with 2,000 checklist items applies, leaves every item as it was, and its cost excludes the items', async () => {
        const accountId = await h.seedAccount({ tasks: [{ id: T1, content_mode: 'checklist' }] });
        await manyItems(accountId, T1, 2000, 1);
        const device = await h.addDevice(accountId, 'A');
        const reply = results(await h.push(device, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Edited with 2,000 items')] }), 'edit');
        matches(reply, [{ opId: 'o1', status: 'applied' }], 'results');
        const items = await itemsOf(accountId, T1);
        assert.equal(items.length, 2000);
        const touched = await h.prisma.taskChecklistItem.count({ where: { account_id: accountId, task_id: T1, revision: { not: BigInt(SEED_REVISION) } } });
        assert.equal(touched, 0, 'no item was written');
        // Applied.cost counts the rows loaded and written: 'needed' leaves the 2,000 items out, 'all' reads them.
        const planner = h.app.get(Planner, { strict: false });
        const cost = async (children: 'all' | 'needed') => {
          let value = -1;
          await h.prisma.$transaction(async (tx) => {
            const group = { kind: 'edit', changes: [{ entity: 'tasks', id: T1, action: 'update', values: { title: `Cost ${children}` } }] } as never;
            value = (await planner.applyIn(tx, { accountId, deviceId: randomUUID(), revision: BigInt(SEED_REVISION + 5), now: new Date(h.clock.time) }, group, undefined, children)).cost;
            throw new Error('rollback');
          }).catch((error: unknown) => assert.equal((error as Error).message, 'rollback'));
          return value;
        };
        const needed = await cost('needed');
        const all = await cost('all');
        assert.ok(needed < 100, `needed cost ${needed}`);
        assert.ok(all >= 2000, `all cost ${all}`);
      });

      await scenario('RH1: 400 title edits across 20 tasks holding 20,000 checklist items are applied with no 413 and no 503', async () => {
        const taskIds = Array.from({ length: 20 }, (_, n) => `61000000-0000-4000-8000-${String(n + 1).padStart(12, '0')}`);
        const accountId = await h.seedAccount({ tasks: taskIds.map((taskId) => ({ id: taskId, title: 'Heavy 0', category_id: 'work_tasks', created_at: STAMP, content_mode: 'checklist' })) });
        for (const [n, taskId] of taskIds.entries()) await manyItems(accountId, taskId, 1000, n + 10);
        const device = await h.addDevice(accountId, 'A');
        const changes = taskIds.flatMap((taskId, t) => Array.from({ length: 20 }, (_, n) => title(`t${t}e${n}`, taskId, `Heavy ${n}`, `Heavy ${n + 1}`)));
        assert.equal(changes.length, 400);
        const reply = await h.push(device, { cursor: SEED_REVISION, changes });
        assert.equal(reply.status, 200, reply.text.slice(0, 300));
        assert.ok((ok(reply, '400 edits')['results'] as Json[]).every((r) => r['status'] === 'applied'));
        assert.equal(await h.prisma.taskChecklistItem.count({ where: { account_id: accountId, revision: { not: BigInt(SEED_REVISION) } } }), 0, 'no item was written');
      });
    }

    // F003 D-177 (§8 Redundant changes inside groups): in a delete group, an update of a row that is already gone is skipped only
    // when every unit it carries cleans up after a deletion in the same group. Any other edit rejects the group, which writes nothing.
    {
      const G = '10000000-0000-4000-8000-000000000013';
      const L11 = '10000000-0000-4000-8000-000000000011';
      const C = '50000000-0000-4000-8000-0000000001f3';
      const GONE = '10000000-0000-4000-8000-0000000001f3'; // a task the server holds only as a tombstone
      const NEVER = '10000000-0000-4000-8000-0000000001f4'; // a task the server never had
      const category = { id: C, created_at: '2027-01-01T22:15:00.000Z', name: 'Errands F003', name_key: 'errands f003', icon: 'label', color: 'blue', sort_key: 'k001V' };
      const goneTask = { entity: 'tasks', id: GONE, reason: 'deleted', replaced_by: null };
      const drop = (opId: string, entity: string, rowId: string, extra: Json = {}): Json => ({ opId, entity, id: rowId, kind: 'delete', baseRevision: SEED_REVISION, ...extra });
      const dropCategory = (opId: string): Json => drop(opId, 'category', C, { values: { replaced_by: 'work_tasks' } });
      const edit = (opId: string, rowId: string, fields: Json, entity = 'task'): Json => ({ opId, entity, id: rowId, kind: 'update', baseRevision: SEED_REVISION, fields });
      const deleteGroup = (changes: Json[]): Json => ({ groupId: 'g1', intent: { kind: 'delete', type: 'delete_f003' }, changes });
      const answers = (reply: Reply, where: string) => ok(reply, where)['results'] as Json[];
      const byKey = (a: Json, b: Json) => `${String(a['entity'])}:${String(a['id'])}`.localeCompare(`${String(b['entity'])}:${String(b['id'])}`);
      // Everything a push can write: every planner row, every tombstone and the account revision.
      const snapshot = async (accountId: string) => {
        const rows = await h.rows(accountId);
        for (const table of Object.keys(rows)) rows[table]?.sort((a, b) => String(a['id']).localeCompare(String(b['id'])));
        return { rows, tombstones: (await h.tombstones(accountId)).sort(byKey), revision: (await h.state(accountId))?.lastRevision ?? SEED_REVISION };
      };
      const goneRow = (entity: string, id: string, revision: number): Json => ({ entity, id, deleted: true, reason: 'deleted', revision });

      await scenario('F003 D-177 1: a delete group whose update of a task deleted elsewhere also edits its title is rejected and writes nothing; the edit alone is rejected deleted', async () => {
        const accountId = await h.seedAccount({ tasks: [{ id: T1, goal_id: G }] });
        const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
        const elsewhere = answers(await h.push(b, { cursor: SEED_REVISION, changes: [deleteGroup([drop('m1', 'goal', G), drop('m2', 'task', T1)])] }), 'deleted elsewhere');
        assert.ok(['applied', 'adjusted'].includes(String(elsewhere[0]?.['status'])), JSON.stringify(elsewhere));
        const before = await snapshot(accountId);
        assert.equal(before.revision, SEED_REVISION + 1);
        const group = deleteGroup([drop('m1', 'goal', G), edit('m2', T1, { goal_id: { from: G, to: null }, title: { from: 'Prepare', to: 'Prepare 2' } })]);
        matches(answers(await h.push(a, { cursor: SEED_REVISION, changes: [group] }), 'group'), [{
          groupId: 'g1', status: 'rejected', code: 'changed',
          current: { $contains: [goneRow('task', T1, SEED_REVISION + 1), goneRow('goal', G, SEED_REVISION + 1)] },
        }], 'group results');
        assert.deepEqual(await snapshot(accountId), before, 'the rejected group wrote nothing');
        matches(answers(await h.push(a, { cursor: SEED_REVISION, changes: [title('o1', T1, 'Prepare', 'Prepare 2')] }), 'alone'), [
          { opId: 'o1', status: 'rejected', code: 'deleted', tombstone: { reason: 'deleted', revision: SEED_REVISION + 1 } },
        ], 'alone results');
        assert.deepEqual(await snapshot(accountId), before);
      });

      await scenario('F003 D-177 2: a goal delete group with a pure goal unlink of a task deleted elsewhere is applied (redundant)', async () => {
        const accountId = await h.seedAccount({ tasks: [{ id: T1, goal_id: G }] });
        const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
        ok(await h.push(b, { cursor: SEED_REVISION, changes: [deleteGroup([drop('m1', 'task', T1)])] }), 'task deleted elsewhere');
        const group = deleteGroup([drop('m1', 'goal', G), edit('m2', T1, { goal_id: { from: G, to: null } })]);
        const reply = ok(await h.push(a, { cursor: SEED_REVISION, changes: [group] }), 'group');
        matches(reply['results'], [{ groupId: 'g1', status: 'applied', revision: SEED_REVISION + 2 }], 'results');
        assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 2);
        assert.ok(!(await h.rows(accountId))['goals']?.some((r) => r['id'] === G), 'the goal is deleted');
        matches(await h.tombstones(accountId), { $contains: [{ entity: 'goals', id: G, reason: 'deleted' }, { entity: 'tasks', id: T1, reason: 'deleted' }] }, 'tombstones');
      });

      await scenario('F003 D-177 3: a category delete group with a pure category reassignment of a task the server never had is applied (redundant)', async () => {
        const accountId = await h.seedAccount({ categories: [category] });
        const device = await h.addDevice(accountId, 'A');
        const group = deleteGroup([dropCategory('m1'), edit('m2', NEVER, { category_id: { from: C, to: 'work_tasks' } })]);
        const reply = ok(await h.push(device, { cursor: SEED_REVISION, changes: [group] }), 'group');
        matches(reply['results'], [{ groupId: 'g1', status: 'applied', revision: SEED_REVISION + 1 }], 'results');
        assert.ok(!(await h.rows(accountId))['categories']?.some((r) => r['id'] === C), 'the category is deleted');
        matches(await h.tombstones(accountId), [{ entity: 'categories', id: C, reason: 'deleted' }], 'tombstones');
      });

      await scenario('F003 D-177 4: a goal delete group with a title-only edit of a task that is gone is rejected and writes nothing', async () => {
        const accountId = await h.seedAccount({ tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        const group = deleteGroup([drop('m1', 'goal', G), edit('m2', GONE, { title: { from: 'Gone', to: 'Gone 2' } })]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [group] }), 'group'), [{
          groupId: 'g1', status: 'rejected', code: 'changed',
          current: { $contains: [goneRow('task', GONE, SEED_REVISION), { entity: 'goal', id: G, revision: SEED_REVISION, values: { name: 'Run' } }] },
        }], 'results');
        assert.deepEqual(await snapshot(accountId), before, 'the rejected group wrote nothing');
      });

      await scenario('F003 D-177 5: a category reassignment together with a title edit of a task that is gone rejects the category delete group', async () => {
        const accountId = await h.seedAccount({ categories: [category], tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        const group = deleteGroup([dropCategory('m1'), edit('m2', GONE, { category_id: { from: C, to: 'work_tasks' }, title: { from: 'Gone', to: 'Gone 2' } })]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [group] }), 'group'), [{
          groupId: 'g1', status: 'rejected', code: 'changed',
          current: { $contains: [goneRow('task', GONE, SEED_REVISION), { entity: 'category', id: C, revision: SEED_REVISION, values: { name: 'Errands F003' } }] },
        }], 'results');
        assert.deepEqual(await snapshot(accountId), before, 'the rejected group wrote nothing');
      });

      await scenario('F003 D-177 6: a clean-up unit naming a goal or category that the group does not delete rejects the group', async () => {
        const accountId = await h.seedAccount({ categories: [category], tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        // A goal unlink inside a category delete group: the goal is not deleted here.
        const unlink = deleteGroup([dropCategory('m1'), edit('m2', GONE, { goal_id: { from: G, to: null } })]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [unlink] }), 'goal unlink'), [{
          groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [goneRow('task', GONE, SEED_REVISION), { entity: 'category', id: C, revision: SEED_REVISION }] },
        }], 'goal unlink results');
        assert.deepEqual(await snapshot(accountId), before, 'the goal unlink group wrote nothing');
        // A category reassignment away from a category that is not deleted here, inside a goal delete group.
        const reassign = deleteGroup([drop('m1', 'goal', G), edit('m2', GONE, { category_id: { from: 'work_tasks', to: C } })]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [reassign] }), 'reassignment'), [{
          groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [goneRow('task', GONE, SEED_REVISION), { entity: 'goal', id: G, revision: SEED_REVISION }] },
        }], 'reassignment results');
        assert.deepEqual(await snapshot(accountId), before, 'the reassignment group wrote nothing');
      });

      await scenario('F003 D-177 7: a rejected delete group rolls back every member and returns current with the live rows and the tombstone', async () => {
        const accountId = await h.seedAccount({ tasks: [{ id: T2, goal_id: G }], tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        const group = deleteGroup([drop('m1', 'goal', G), drop('m2', 'task', T1), edit('m3', GONE, { goal_id: { from: G, to: null }, title: { from: 'Gone', to: 'Gone 2' } })]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [group] }), 'group'), [{
          groupId: 'g1', status: 'rejected', code: 'changed',
          current: { $contains: [
            { entity: 'goal', id: G, revision: SEED_REVISION, values: { name: 'Run' } },
            { entity: 'task', id: T1, revision: SEED_REVISION, values: { title: 'Prepare' } },
            goneRow('task', GONE, SEED_REVISION),
          ] },
        }], 'results');
        const after = await snapshot(accountId);
        assert.deepEqual(after, before, 'neither delete nor the goal_deleted adjustment of the other task was kept');
        assert.equal(after.rows['tasks']?.find((r) => r['id'] === T2)?.['goal_id'], G);
        assert.deepEqual(after.tombstones, [goneTask]);
      });

      await scenario('F003 D-177 8: an unrelated valid operation in the same batch as a rejected delete group is applied', async () => {
        const accountId = await h.seedAccount({ tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const group = deleteGroup([drop('m1', 'goal', G), edit('m2', GONE, { title: { from: 'Gone', to: 'Gone 2' } })]);
        const reply = ok(await h.push(device, { cursor: SEED_REVISION, changes: [group, title('o2', T2, 'Confirm', 'Confirm 2')] }), 'batch');
        matches(reply['results'], [
          { groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [goneRow('task', GONE, SEED_REVISION)] } },
          { opId: 'o2', status: 'applied', revision: SEED_REVISION + 1 },
        ], 'results');
        assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 1);
        const rows = await h.rows(accountId);
        assert.equal(rows['tasks']?.find((r) => r['id'] === T2)?.['title'], 'Confirm 2');
        assert.ok(rows['goals']?.some((r) => r['id'] === G), 'the goal is not deleted');
        assert.deepEqual(await h.tombstones(accountId), [goneTask]);
      });

      await scenario('F003 D-177 9: a task delete group with a list-item unlink of the task, the item deleted elsewhere, is applied (redundant)', async () => {
        const accountId = await h.seedAccount({ list_items: [{ id: L11, linked_task_id: T1 }] });
        const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
        ok(await h.push(b, { cursor: SEED_REVISION, changes: [drop('o1', 'list_item', L11)] }), 'item deleted elsewhere');
        const unlink = edit('m2', L11, { link: { from: { linked_task_id: T1, checked_at: null }, to: { linked_task_id: null, checked_at: null } } }, 'list_item');
        const reply = ok(await h.push(a, { cursor: SEED_REVISION, changes: [deleteGroup([drop('m1', 'task', T1), unlink])] }), 'group');
        matches(reply['results'], [{ groupId: 'g1', status: 'applied', revision: SEED_REVISION + 2 }], 'results');
        assert.ok(!(await h.rows(accountId))['tasks']?.some((r) => r['id'] === T1), 'the task is deleted');
        matches(await h.tombstones(accountId), { $contains: [{ entity: 'tasks', id: T1, reason: 'deleted' }, { entity: 'list_items', id: L11, reason: 'deleted' }] }, 'tombstones');
      });

      // Review D062 (F003-1..3): the remaining conditions of the clean-up rule.
      const DONE = '2027-01-04T10:00:00.000Z';
      const link = (opId: string, from: string, checkedAt: string | null): Json =>
        edit(opId, L11, { link: { from: { linked_task_id: from, checked_at: null }, to: { linked_task_id: null, checked_at: checkedAt } } }, 'list_item');
      // An account whose list item L11, linked to `task`, another device has deleted (revision +1).
      const itemDeletedElsewhere = async (before: Json, task: string) => {
        const accountId = await h.seedAccount({ ...before, list_items: [{ id: L11, linked_task_id: task }] } as never);
        const [a, b] = [await h.addDevice(accountId, 'A'), await h.addDevice(accountId, 'B')];
        ok(await h.push(b, { cursor: SEED_REVISION, changes: [drop('o1', 'list_item', L11)] }), 'item deleted elsewhere');
        return { accountId, a };
      };

      await scenario('F003 D-177 10: a goal_id from the deleted goal to another goal, on a task that is gone, rejects the goal delete group', async () => {
        const accountId = await h.seedAccount({ tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        const group = deleteGroup([drop('m1', 'goal', G), edit('m2', GONE, { goal_id: { from: G, to: '10000000-0000-4000-8000-0000000001f5' } })]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [group] }), 'group'), [{
          groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [goneRow('task', GONE, SEED_REVISION), { entity: 'goal', id: G, revision: SEED_REVISION }] },
        }], 'results');
        assert.deepEqual(await snapshot(accountId), before, 'the rejected group wrote nothing');
      });

      await scenario('F003 D-177 11: deleting a completed task with the D-46 unlink of an item deleted elsewhere (checked at the completion time) is applied (redundant)', async () => {
        const { accountId, a } = await itemDeletedElsewhere({ tasks: [{ id: T1, completed_at: DONE }] }, T1);
        const reply = ok(await h.push(a, { cursor: SEED_REVISION, changes: [deleteGroup([drop('m1', 'task', T1), link('m2', T1, DONE)])] }), 'group');
        matches(reply['results'], [{ groupId: 'g1', status: 'applied', revision: SEED_REVISION + 2 }], 'results');
        assert.ok(!(await h.rows(accountId))['tasks']?.some((r) => r['id'] === T1), 'the task is deleted');
        matches(await h.tombstones(accountId), { $contains: [{ entity: 'tasks', id: T1, reason: 'deleted' }, { entity: 'list_items', id: L11, reason: 'deleted' }] }, 'tombstones');
      });

      await scenario('F003 D-177 12: a list-item unlink of an item that is gone rejects the task delete group when it is not a clean-up of that delete', async () => {
        const cases: { where: string; before: Json; task: string; unlink: Json; deletes: string }[] = [
          { where: 'checked at a time other than the completion', before: { tasks: [{ id: T1, completed_at: DONE }] }, task: T1, unlink: link('m2', T1, '2027-01-05T09:00:00.000Z'), deletes: T1 },
          { where: 'checked on an uncompleted task', before: {}, task: T1, unlink: link('m2', T1, DONE), deletes: T1 },
          { where: 'unlinked from a task the group does not delete', before: {}, task: T2, unlink: link('m2', T2, null), deletes: T1 },
        ];
        for (const { where, before: seed, task, unlink, deletes } of cases) {
          const { accountId, a } = await itemDeletedElsewhere(seed, task);
          const before = await snapshot(accountId);
          matches(answers(await h.push(a, { cursor: SEED_REVISION, changes: [deleteGroup([drop('m1', 'task', deletes), unlink])] }), where), [{
            groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [goneRow('list_item', L11, SEED_REVISION + 1), { entity: 'task', id: deletes, revision: SEED_REVISION }] },
          }], `${where}: results`);
          assert.deepEqual(await snapshot(accountId), before, `${where}: the rejected group wrote nothing`);
        }
        // A task the server no longer has: only an unlink with checked_at null is a clean-up.
        const accountId = await h.seedAccount({ tombstones: [goneTask, { entity: 'list_items', id: L11, reason: 'deleted', replaced_by: null }] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        const unknown = (checkedAt: string | null) => deleteGroup([drop('m1', 'task', GONE), edit('m2', L11, { link: { from: { linked_task_id: GONE, checked_at: null }, to: { linked_task_id: null, checked_at: checkedAt } } }, 'list_item')]);
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [unknown(DONE)] }), 'unknown task, checked'), [{ groupId: 'g1', status: 'rejected', code: 'changed' }], 'unknown task, checked: results');
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [unknown(null)] }), 'unknown task, unchecked'), [{ groupId: 'g1', status: 'applied' }], 'unknown task, unchecked: results');
        assert.deepEqual(await snapshot(accountId), before, 'neither group wrote anything');
      });

      await scenario('F003 D-177 13: in a whole-series delete, the detach of an occurrence that is gone is applied (redundant); its move to another series rejects', async () => {
        const accountId = await h.seedAccount({ tombstones: [goneTask] } as never);
        const device = await h.addDevice(accountId, 'A');
        const before = await snapshot(accountId);
        const series = (to: Json): Json => deleteGroup([drop('m1', 'task_series', S4), drop('m2', 'series_checklist_item', I7),
          edit('m3', GONE, { series_link: { from: { series_id: S4, occurrence_date: '2027-01-05' }, to } })]);
        const moved = series({ series_id: '10000000-0000-4000-8000-0000000001f6', occurrence_date: '2027-01-05' });
        matches(answers(await h.push(device, { cursor: SEED_REVISION, changes: [moved] }), 'move'), [{
          groupId: 'g1', status: 'rejected', code: 'changed', current: { $contains: [goneRow('task', GONE, SEED_REVISION), { entity: 'task_series', id: S4, revision: SEED_REVISION }] },
        }], 'move results');
        assert.deepEqual(await snapshot(accountId), before, 'the rejected move wrote nothing');
        const detached = ok(await h.push(device, { cursor: SEED_REVISION, changes: [series({ series_id: null, occurrence_date: null })] }), 'detach');
        matches(detached['results'], [{ groupId: 'g1', status: 'applied', revision: SEED_REVISION + 1 }], 'detach results');
        assert.ok(!(await h.rows(accountId))['task_series']?.some((r) => r['id'] === S4), 'the series is deleted');
        matches(await h.tombstones(accountId), { $contains: [{ entity: 'task_series', id: S4, reason: 'deleted' }, { entity: 'series_checklist_items', id: I7, reason: 'deleted' }] }, 'tombstones');
      });

      await scenario('F003 D-177 14: completing a task and then deleting it in one batch, with the D-46 unlink of an item deleted elsewhere, is applied (redundant)', async () => {
        const { accountId, a } = await itemDeletedElsewhere({}, T1);
        const complete: Json = { groupId: 'g0', intent: { kind: 'completion', type: 'completion_f003' }, changes: [
          edit('m0', T1, { completion: { from: { completed_at: null, reopened_at: null }, to: { completed_at: DONE, reopened_at: null } } }),
        ] };
        const reply = ok(await h.push(a, { cursor: SEED_REVISION, changes: [complete, deleteGroup([drop('m1', 'task', T1), link('m2', T1, DONE)])] }), 'batch');
        matches(reply['results'], [{ groupId: 'g0', status: 'applied' }, { groupId: 'g1', status: 'applied' }], 'results');
        assert.equal((await h.state(accountId))?.lastRevision, SEED_REVISION + 2);
        assert.ok(!(await h.rows(accountId))['tasks']?.some((r) => r['id'] === T1), 'the task is deleted');
        matches(await h.tombstones(accountId), { $contains: [{ entity: 'tasks', id: T1, reason: 'deleted' }, { entity: 'list_items', id: L11, reason: 'deleted' }] }, 'tombstones');
      });
    }

    // The production budget (DEFAULT_MAX_BATCH_WORK, testConfig's default): a 400-change batch is never refused (review F1, F4).
    await scenario('F002 F1: 400 ordinary changes in an account with 120 categories and category tombstones are applied at the production budget, no 413', async () => {
      const stamp = '2027-01-01T22:15:00.000Z';
      const categories = Array.from({ length: 120 }, (_, n) => ({ id: `50000000-0000-4000-8000-${String(n+1).padStart(12, '0')}`, created_at: stamp, name: `Category ${n}`, name_key: `category ${n}`, icon: 'label', color: 'blue', sort_key: `k${String(n).padStart(3, '0')}V` }));
      const tombstones = Array.from({ length: 30 }, (_, n) => ({ entity: 'categories', id: `gone${n}`, reason: 'deleted', replaced_by: null }));
      const accountId = await h.seedAccount({ categories, tombstones } as never);
      const device = await h.addDevice(accountId, 'A');
      const changes = bulk(400, 1).map((change, n) => ({ ...change, values: { ...(change['values'] as Json), category_id: `50000000-0000-4000-8000-${String((n % 120) + 1).padStart(12, '0')}` } }));
      const reply = ok(await h.push(device, { cursor: SEED_REVISION, changes }), '400 changes');
      const results = reply['results'] as Json[];
      assert.equal(results.length, 400);
      assert.ok(results.every((r) => r['status'] === 'applied'), `every change is applied: ${String(JSON.stringify(results.find((r) => r['status'] !== 'applied'))).slice(0, 400)}`);
    });

    await scenario('F002 F4: 400 changes on tasks with 80 checklist items each are applied at the production budget, no 413', async () => {
      const stamp = '2027-01-01T22:15:00.000Z';
      const taskIds = Array.from({ length: 5 }, (_, n) => `40000000-0000-4000-8000-${String(n + 1).padStart(12, '0')}`);
      const tasks = taskIds.map((id) => ({ id, title: 'Heavy 0', category_id: 'work_tasks', created_at: stamp, content_mode: 'checklist', week_start: null, due_date: null, planned_time: null }));
      const items = taskIds.flatMap((task, t) => Array.from({ length: 80 }, (_, n) => ({
        id: `41000000-0000-4000-8000-${String(t * 100 + n + 1).padStart(12, '0')}`, task_id: task, title: `Item ${n}`, sort_key: `k${String(n).padStart(3, '0')}V`,
        checked_at: null, checked_by_completion: false, source_list_id: null, source_item_id: null, created_at: stamp,
      })));
      const accountId = await h.seedAccount({ tasks, task_checklist_items: items });
      const device = await h.addDevice(accountId, 'A');
      // 80 chained title edits per task: each edit loads the task and its 80 items.
      const changes = taskIds.flatMap((id, t) => Array.from({ length: 80 }, (_, n) => title(`t${t}e${n}`, id, `Heavy ${n}`, `Heavy ${n + 1}`)));
      assert.equal(changes.length, 400);
      const reply = ok(await h.push(device, { cursor: SEED_REVISION, changes }), '400 heavy changes');
      assert.ok((reply['results'] as Json[]).every((r) => r['status'] === 'applied'), JSON.stringify(reply['results']).slice(0, 300));
      assert.equal((await h.rows(accountId))['tasks']?.find((r) => r['id'] === taskIds[0])?.['title'], 'Heavy 80');
    });

    // The work budget refuses only after 400 changes were evaluated (decision 004 rule 1): raise the change limit and lower the budget.
    const small = await createHarness(url, schema, { syncMaxChanges: 1000, syncMaxBatchWork: 5 });
    try {
      await scenario('F002 A3: over the budget, batch_too_complex is 413 after at least 400 evaluated changes, rolls back, stores no record and the prefix rebatches once', async () => {
        const accountId = await small.seedAccount();
        const device = await small.addDevice(accountId, 'A');
        const changes = bulk(450, 1);
        for (let attempt = 0; attempt < 2; attempt++) {
          const reply = await small.push(device, { cursor: SEED_REVISION, changes }, { batchId: 'complex' });
          assert.equal(reply.status, 413);
          assert.equal(code(reply), 'batch_too_complex');
          assert.ok(Number(reply.json['processedChanges']) >= 400, `processedChanges ${String(reply.json['processedChanges'])}`);
          assert.equal((await small.state(accountId))?.lastRevision ?? SEED_REVISION, SEED_REVISION);
          const records = await small.prisma.$queryRaw<{ n: number }[]>`SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = ${accountId}::uuid AND batch_id = 'complex'`;
          assert.equal(records[0]?.n, 0);
          assert.equal((await small.rows(accountId))['tasks']?.filter((r) => String(r['id']).startsWith('30000000')).length, 0, 'the evaluated prefix is rolled back');
        }
        const prefix = ok(await small.push(device, { cursor: SEED_REVISION, changes: changes.slice(0, 400) }), 'prefix of 400');
        assert.equal(prefix['revision'], SEED_REVISION + 1);
        const rest = ok(await small.push(device, { cursor: SEED_REVISION + 1, changes: changes.slice(400) }), 'rest');
        assert.equal(rest['revision'], SEED_REVISION + 2);
        assert.equal((await small.rows(accountId))['tasks']?.filter((r) => String(r['id']).startsWith('30000000')).length, 450);
      });
      await scenario('F002 A3: a one-group batch over the budget is still applied, and a batch under 400 changes is never refused', async () => {
        const accountId = await small.seedAccount();
        const device = await small.addDevice(accountId, 'A');
        const group = { groupId: 'g1', intent: { kind: 'edit', type: 'edit_test' }, changes: [title('m1', T1, 'Prepare', 'A'), title('m2', T2, 'Confirm', 'B')] };
        const alone = ok(await small.push(device, { cursor: SEED_REVISION, changes: [group] }), 'one group');
        matches(alone['results'], [{ groupId: 'g1', status: 'applied' }], 'results');
        assert.equal(alone['revision'], SEED_REVISION + 1);
        const under = ok(await small.push(device, { cursor: SEED_REVISION + 1, changes: bulk(399, 1) }), '399 changes');
        assert.equal((under['results'] as Json[]).length, 399);
      });
    } finally {
      await small.close();
    }
  } finally {
    await h.close();
  }
}
