// V3-09 migration upload and account replace on PostgreSQL (revision 2 §4). Small fixtures built
// from the shared baseline; expiry uses the harness clock; concurrency uses a held account lock and
// pg_blocking_pids, never a sleep or a timing assertion.
import assert from 'node:assert/strict';
import { createHash, randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import { MigrationCleanupService } from '../../src/migration/cleanup.service.js';
import { PlannerStatistics } from '../../src/migration/statistics.js';
import { MigrationUploads } from '../../src/migration/upload.service.js';
import type { Entity } from '../../src/planner/model.js';
import { ENTITY_ORDER, WIRE_ENTITIES, wireColumns, type WireEntity } from '../../src/sync/wire.js';
import { RetentionService } from '../../src/sync/retention.service.js';
import { readConformance } from '../support/contract.js';
import { withRedaction } from '../support/database-target.js';
import { holdAccountLock, openObserver, track, waitForBlocked } from '../support/sync-locks.js';
import { pullChanges, pullSnapshot } from './sync-pull-scenarios.js';
import { createHarness, type Device, type Harness, matches, SEED_REVISION } from './sync-scenarios.js';

type Json = Record<string, unknown>;
type Row = { id: string; values: Json; origin?: string; untouched?: boolean };
type Doc = Record<WireEntity, Row[]> & Json;

const DAY = 86_400_000;
const UPLOADS = '/v1/migration/uploads';
const T1 = '10000000-0000-4000-8000-000000000001';
const T2 = '10000000-0000-4000-8000-000000000002';
const S4 = '10000000-0000-4000-8000-000000000004';
const id = (n: number) => `30000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const baseline = readConformance<Record<string, Json[]>>('baseline');

/** The baseline as an upload document (every synced section, wire columns only). */
export function baseDoc(): Doc {
  const doc = {} as Doc;
  for (const wire of ENTITY_ORDER) {
    const entity = WIRE_ENTITIES[wire];
    doc[wire] = (baseline[entity] ?? []).map(row => ({
      id: String(row['id']), values: Object.fromEntries(wireColumns(entity).filter(c => Object.hasOwn(row, c)).map(c => [c, row[c]])),
    }));
  }
  return doc;
}
const task0 = () => structuredClone(baseDoc().task[0] as Row);
const taskRow = (rowId: string, patch: Json = {}, extra: Partial<Row> = {}): Row => ({ ...task0(), id: rowId, values: { ...task0().values, ...patch }, ...extra });
const itemRow = (rowId: string, taskId: string): Row => ({ ...structuredClone(baseDoc().task_checklist_item[0] as Row), id: rowId, values: { ...(baseDoc().task_checklist_item[0] as Row).values, task_id: taskId } });
const storedTask = (rowId: string, patch: Json) => ({ ...(baseline['tasks']?.[0] ?? {}), ...patch, id: rowId });

export function encode(doc: Json): Buffer {
  return Buffer.from(JSON.stringify({ format: 'app.dayflow.upload', version: 1, sections: doc }), 'utf8');
}

interface Reply { status: number; text: string; json: Json; bytes: Buffer }

export async function runMigrationScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const small = await createHarness(url, schema, { migrationWriteChunk: 2 });
  const analyzing = await createHarness(url, schema, { migrationAnalyzeThreshold: 5 });
  const observer = await openObserver(url, schema);
  const scenario = (name: string, body: () => Promise<void>) =>
    context.test(name, () => withRedaction(redact, async () => {
      const start = h.clock.time;
      try {
        await body();
      } finally {
        h.clock.time = start;
        h.app.get(MigrationUploads, { strict: false }).testHooks = {};
        small.app.get(MigrationUploads, { strict: false }).testHooks = {};
      }
    }));

  async function call(x: Harness, device: Device, method: string, template: string, path: string, body?: Buffer | Json, headers: Record<string, string> = {}): Promise<Reply> {
    const raw = Buffer.isBuffer(body);
    const response = await fetch(x.base + path, {
      method, body: body === undefined ? undefined : raw ? new Uint8Array(body) : JSON.stringify(body),
      headers: {
        authorization: `Bearer ${device.token}`, 'dayflow-sync-protocol': '1',
        ...(body === undefined ? {} : { 'content-type': raw ? 'application/octet-stream' : 'application/json' }), ...headers,
      },
    });
    const bytes = Buffer.from(await response.clone().arrayBuffer());
    await x.contract.checkResponse(method, template, response);
    const text = bytes.toString('utf8');
    return { status: response.status, text, json: text ? JSON.parse(text) as Json : {}, bytes };
  }
  const open = (x: Harness, d: Device, body: Json) => call(x, d, 'POST', UPLOADS, UPLOADS, body);
  const chunk = (x: Harness, d: Device, upload: string, index: number, bytes: Buffer) =>
    call(x, d, 'PUT', `${UPLOADS}/{uploadId}/chunks/{index}`, `${UPLOADS}/${upload}/chunks/${index}`, bytes);
  const commit = (x: Harness, d: Device, upload: string) => call(x, d, 'POST', `${UPLOADS}/{uploadId}/commit`, `${UPLOADS}/${upload}/commit`);
  const abort = (x: Harness, d: Device, upload: string) => call(x, d, 'POST', `${UPLOADS}/{uploadId}/abort`, `${UPLOADS}/${upload}/abort`);

  /** Opens a session for `bytes` in `parts` chunks; sends the chunks named by `send` (all by default). */
  async function stage(x: Harness, d: Device, mode: string, bytes: Buffer, options: { restoreId?: string; parts?: number; send?: number[]; sha?: string } = {}): Promise<{ upload: string; slices: Buffer[] }> {
    const parts = options.parts ?? 2;
    const size = Math.ceil(bytes.length / parts);
    const slices = Array.from({ length: parts }, (_, i) => bytes.subarray(i * size, (i + 1) * size));
    const opened = await open(x, d, {
      mode, ...(options.restoreId && { restoreId: options.restoreId }), totalBytes: bytes.length, chunkCount: parts,
      sha256: options.sha ?? createHash('sha256').update(bytes).digest('hex'),
    });
    assert.equal(opened.status, 201, opened.text);
    const upload = String(opened.json['uploadId']);
    for (const i of options.send ?? slices.map((_, n) => n)) assert.equal((await chunk(x, d, upload, i, slices[i] as Buffer)).status, 200);
    return { upload, slices };
  }

  async function emptyAccount(x: Harness): Promise<{ accountId: string; device: Device }> {
    const { id: accountId } = await x.prisma.account.create({ data: { email: `migration.${randomUUID()}@example.invalid` } });
    return { accountId, device: await x.addDevice(accountId, 'M') };
  }
  async function seeded(x: Harness, before: Parameters<Harness['seedAccount']>[0] = {}): Promise<{ accountId: string; device: Device }> {
    const accountId = await x.seedAccount(before);
    return { accountId, device: await x.addDevice(accountId, 'M') };
  }
  const count = async (x: Harness, sql: string, ...args: unknown[]) => (await x.prisma.$queryRawUnsafe<{ n: number }[]>(sql, ...args))[0]?.n ?? -1;
  const chunksOf = (x: Harness, upload: string) => count(x, 'SELECT count(*)::int AS n FROM migration_upload_chunks WHERE upload_id = $1::uuid', upload);
  const stateOf = async (x: Harness, upload: string) => (await x.prisma.$queryRawUnsafe<{ state: string }[]>('SELECT state FROM migration_uploads WHERE id = $1::uuid', upload))[0]?.state;
  const newTask = (opId: string, rowId: string, title: string): Json => ({ opId, entity: 'task', id: rowId, kind: 'create', origin: 'user', values: { ...taskRow(rowId).values, title } });
  /** Every change of a pull run from `cursor` to the end, by `entity/id`, with the generation sent. */
  async function pullAll(x: Harness, d: Device, cursor: number, generation: number): Promise<{ changes: Map<string, Json>; lastRevision: number }> {
    const changes = new Map<string, Json>();
    let next = cursor;
    for (let page = 0; page < 50; page++) {
      const reply = await pullChanges(x, d, { cursor: next }, { generation: String(generation) });
      assert.equal(reply.status, 200, reply.text);
      for (const change of reply.json['changes'] as Json[]) changes.set(`${String(change['entity'])}/${String(change['id'])}`, change);
      next = Number(reply.json['nextCursor']);
      if (reply.json['hasMore'] !== true) return { changes, lastRevision: Number(reply.json['lastRevision']) };
    }
    return assert.fail('the pull did not end');
  }
  /** Every snapshot page (without a generation on the first page): rows and tombstones by `entity/id`. */
  async function snapshotAll(x: Harness, d: Device): Promise<{ rows: Map<string, Json>; tombstones: Map<string, Json>; startRevision: number; dataGeneration: number }> {
    const rows = new Map<string, Json>();
    const tombstones = new Map<string, Json>();
    let after: string | undefined;
    let startRevision = -1;
    let dataGeneration = -1;
    for (let page = 0; page < 50; page++) {
      const reply = await pullSnapshot(x, d, { after, limit: 1000 }, { generation: after === undefined ? null : String(dataGeneration) });
      assert.equal(reply.status, 200, reply.text);
      if (after === undefined) { startRevision = Number(reply.json['startRevision']); dataGeneration = Number(reply.json['dataGeneration']); }
      for (const row of reply.json['rows'] as Json[]) rows.set(`${String(row['entity'])}/${String(row['id'])}`, row);
      for (const row of reply.json['tombstones'] as Json[]) tombstones.set(`${String(row['entity'])}/${String(row['id'])}`, row);
      if (reply.json['hasMore'] !== true) return { rows, tombstones, startRevision, dataGeneration };
      after = String(reply.json['next']);
    }
    return assert.fail('the snapshot did not end');
  }
  /** The account's live rows and tombstones in the database, as `entity/id` keys in wire entity names. */
  async function accountKeys(x: Harness, accountId: string): Promise<{ rows: string[]; tombstones: string[] }> {
    const stored = await x.rows(accountId);
    const wireOf = new Map(ENTITY_ORDER.map(wire => [WIRE_ENTITIES[wire] as string, wire]));
    const rows = ENTITY_ORDER.flatMap(wire => (stored[WIRE_ENTITIES[wire]] ?? []).map(r => `${wire}/${String(r['id'])}`)).sort();
    const tombstones = (await x.tombstones(accountId)).map(t => `${wireOf.get(String(t['entity'])) ?? '?'}/${String(t['id'])}`).sort();
    return { rows, tombstones };
  }

  try {
    // C9: the language-independent cases of conformance/migration-upload.json.
    const fixture = readConformance<{ cases: { name: string; account: 'empty' | 'seeded'; steps: Json[] }[] }>('migration-upload');
    for (const spec of fixture.cases) {
      await scenario(`conformance: ${spec.name}`, async () => {
        const { device } = spec.account === 'empty' ? await emptyAccount(h) : await seeded(h);
        const start = h.clock.time;
        let upload = '';
        let slices: Buffer[] = [];
        let committed: Buffer | undefined;
        for (const [index, step] of spec.steps.entries()) {
          const where = `${spec.name} step ${index}`;
          const expect = (step['expect'] ?? {}) as Json;
          let reply: Reply | undefined;
          if (typeof step['clock'] === 'string') {
            const match = /^\+(\d+)d(?:\+(\d+)ms)?$/.exec(step['clock']);
            assert.ok(match, `${where}: clock`);
            h.clock.time = start + Number(match[1]) * DAY + Number(match[2] ?? 0);
            continue;
          }
          if (step['open']) {
            const options = step['open'] as Json;
            const source = step['document'];
            const doc: Json = source === 'baseline' ? baseDoc() : { ...baseDoc(), ...((source as Json)['extraSections'] as Json) };
            const bytes = encode(doc);
            const parts = Number(options['parts'] ?? 1);
            const size = Math.ceil(bytes.length / parts);
            slices = Array.from({ length: parts }, (_, i) => bytes.subarray(i * size, (i + 1) * size));
            reply = await open(h, device, {
              mode: options['mode'], ...(options['restoreId'] !== undefined && { restoreId: options['restoreId'] }),
              totalBytes: bytes.length, chunkCount: parts, sha256: createHash('sha256').update(bytes).digest('hex'),
            });
            if (reply.status === 201) { upload = String(reply.json['uploadId']); committed = undefined; }
          } else if (step['chunks'] !== undefined) {
            const indices = step['chunks'] === 'all' ? slices.map((_, i) => i) : step['chunks'] as number[];
            for (const i of indices) {
              reply = await chunk(h, device, upload, i, slices[i] as Buffer);
              if (reply.status !== 200) break;
            }
          } else if (step['commit']) {
            reply = await commit(h, device, upload);
            if (expect['identical'] === true) assert.ok(committed && reply.bytes.equals(committed), `${where}: identical`);
            if (reply.status === 200) committed = reply.bytes;
          } else if (step['abort']) {
            reply = await abort(h, device, upload);
          }
          assert.ok(reply, `${where}: unknown step`);
          assert.equal(reply.status, expect['http'], `${where}: ${reply.text.slice(0, 300)}`);
          if (expect['body']) matches(reply.json, expect['body'], where);
          if (expect['problem']) assert.equal(reply.json['code'], expect['problem'], where);
          if (expect['errors']) assert.deepEqual(reply.json['errors'], expect['errors'], where);
        }
      });
    }

    // Decision 004 (SYNC_PROTOCOL §10): migration validates with the backup rules, so legacy values are stored unchanged.
    const LT = id(50); const LN = id(51); const LI = id(52); const LC = id(53);
    const legacyRows = (): { task: Row[]; item: Row } => ({
      task: [
        // T1 (a time without a planned day), T2 (a non-Monday week), T4 (an occurrence date without a series), long title.
        taskRow(LT, { planned_time: '10:00', due_date: null, week_start: '2027-01-06', occurrence_date: '2027-01-06', title: 'L'.repeat(300) }),
        // T5/C1: a notes task with notes that also holds a checklist item.
        taskRow(LN, { content_mode: 'notes', notes: 'Old note' }),
        // T5: a checklist task that keeps notes.
        taskRow(LC, { content_mode: 'checklist', notes: 'Both', week_start: '2027-01-04', due_date: '2027-01-20' }),
      ],
      item: itemRow(LI, LN),
    });
    const legacyDoc = (doc = baseDoc()): Doc => {
      const { task, item } = legacyRows();
      doc.task = [...doc.task, ...task];
      doc.task_checklist_item = [...doc.task_checklist_item, item];
      return doc;
    };
    async function assertLegacyStored(x: Harness, accountId: string): Promise<void> {
      const rows = await x.rows(accountId);
      const byId = new Map(rows['tasks']?.map(r => [r['id'], r]));
      matches(byId.get(LT), { planned_time: '10:00', due_date: null, week_start: '2027-01-06', occurrence_date: '2027-01-06', series_id: null, title: 'L'.repeat(300) }, 'T1/T2/T4');
      matches(byId.get(LN), { content_mode: 'notes', notes: 'Old note' }, 'T5/C1 parent');
      matches(byId.get(LC), { content_mode: 'checklist', notes: 'Both', due_date: '2027-01-20' }, 'T5 and T2 range');
      assert.ok(rows['task_checklist_items']?.some(r => r['id'] === LI && r['task_id'] === LN), 'C1: the item under a notes task is stored');
    }

    await scenario('decision 004: initial, merge and replace store legacy values unchanged; a broken hard reference is still refused', async () => {
      const empty = await emptyAccount(h);
      const initial = await commit(h, empty.device, (await stage(h, empty.device, 'initial', encode(legacyDoc()))).upload);
      assert.equal(initial.status, 200, initial.text);
      await assertLegacyStored(h, empty.accountId);

      const merged = await seeded(h);
      const merge = await commit(h, merged.device, (await stage(h, merged.device, 'merge', encode(legacyDoc()))).upload);
      assert.equal(merge.status, 200, merge.text);
      assert.deepEqual((merge.json['conflicts'] as Json[]).map(e => (e['result'] as Json)['opId']), [], 'no legacy row is refused');
      await assertLegacyStored(h, merged.accountId);

      const replaced = await seeded(h);
      const replace = await commit(h, replaced.device, (await stage(h, replaced.device, 'replace', encode(legacyDoc()), { restoreId: 'legacy' })).upload);
      assert.equal(replace.status, 200, replace.text);
      await assertLegacyStored(h, replaced.accountId);

      const broken = legacyDoc();
      broken.task_checklist_item = [...broken.task_checklist_item, itemRow(id(58), id(57))];
      for (const mode of ['initial', 'merge', 'replace'] as const) {
        const account = mode === 'initial' ? await emptyAccount(h) : await seeded(h);
        const reply = await commit(h, account.device, (await stage(h, account.device, mode, encode(broken), mode === 'replace' ? { restoreId: 'broken' } : {})).upload);
        assert.equal(reply.status, 400, `${mode}: ${reply.text.slice(0, 200)}`);
        assert.deepEqual(reply.json['errors'], [{ field: `sections.task_checklist_item[${broken.task_checklist_item.length - 1}].values.task_id`, code: 'unknown_reference' }], mode);
      }
    });

    // Decision 005 (choice): a list item's link to a task not live after the commit is stored as null.
    const listItemRow = (rowId: string, linked: string | null, title: string): Row => {
      const base = baseDoc().list_item[0] as Row;
      return { ...base, id: rowId, values: { ...base.values, title, sort_key: 'H', linked_task_id: linked, checked_at: null } };
    };
    async function storedItem(x: Harness, accountId: string, rowId: string): Promise<Json | undefined> {
      return (await x.rows(accountId))['list_items']?.find(r => r['id'] === rowId);
    }

    await scenario('decision 005: initial, merge and replace store a dangling list-item link as null with the item kept; merge keeps a link to a task live in the account and unlinks one to a refused task', async () => {
      const DI = id(60); const MISSING = id(61);
      const withDangling = (): Doc => {
        const doc = legacyDoc();
        doc.list_item = [...doc.list_item, listItemRow(DI, MISSING, 'Dangling link')];
        return doc;
      };
      for (const mode of ['initial', 'replace'] as const) {
        const account = mode === 'initial' ? await emptyAccount(h) : await seeded(h);
        const reply = await commit(h, account.device, (await stage(h, account.device, mode, encode(withDangling()), mode === 'replace' ? { restoreId: 'dangling' } : {})).upload);
        assert.equal(reply.status, 200, `${mode}: ${reply.text.slice(0, 300)}`);
        assert.deepEqual(reply.json['conflicts'], [], mode);
        matches(await storedItem(h, account.accountId, DI), { linked_task_id: null, title: 'Dangling link', sort_key: 'H', checked_at: null }, mode);
      }
      // Merge: a link to a task only the account holds is kept; links to a missing task and to a task
      // this merge refused (a `deleted` tombstone) are stored unlinked; neither adds an entry.
      const TS = id(62); const TD = id(63); const KI = id(64); const RI = id(65);
      const account = await seeded(h, {
        tasks: [storedTask(TS, { title: 'Server only' })],
        tombstones: [{ entity: 'tasks', id: TD, reason: 'deleted', replaced_by: null }],
      });
      const doc = withDangling();
      doc.task = [...doc.task, taskRow(TD, { title: 'Deleted on the server' })];
      doc.list_item = [...doc.list_item, listItemRow(KI, TS, 'Kept link'), listItemRow(RI, TD, 'Refused parent link')];
      const reply = await commit(h, account.device, (await stage(h, account.device, 'merge', encode(doc))).upload);
      assert.equal(reply.status, 200, reply.text.slice(0, 300));
      const opIds = (reply.json['conflicts'] as Json[]).map(e => (e['result'] as Json)['opId']);
      assert.deepEqual(opIds, [`task:${TD}`], 'only the Deleted task is an entry');
      matches(await storedItem(h, account.accountId, DI), { linked_task_id: null, title: 'Dangling link' }, 'missing task');
      matches(await storedItem(h, account.accountId, KI), { linked_task_id: TS, title: 'Kept link' }, 'server task');
      matches(await storedItem(h, account.accountId, RI), { linked_task_id: null, title: 'Refused parent link' }, 'refused task');
    });

    await scenario('A14: ANALYZE runs once for a commit at or above the threshold (test-only threshold 5), and never for its replay', async () => {
      const statistics = analyzing.app.get(PlannerStatistics, { strict: false });
      const refresh = statistics.refresh.bind(statistics);
      let analyzed = 0;
      statistics.refresh = async (requestId: string) => { analyzed += 1; await refresh(requestId); };
      try {
        const { device } = await emptyAccount(analyzing);
        const { upload } = await stage(analyzing, device, 'initial', encode(baseDoc()));
        assert.equal((await commit(analyzing, device, upload)).status, 200);
        assert.equal(analyzed, 1, 'the baseline writes more than 5 rows');
        assert.equal((await commit(analyzing, device, upload)).status, 200);
        assert.equal(analyzed, 1, 'a replay does not refresh again');
      } finally {
        statistics.refresh = refresh;
      }
    });

    await scenario('initial: an empty account gets every row with unchanged IDs at one revision; rowRevisions; then a push works and a pull returns the uploaded rows', async () => {
      const { accountId, device } = await emptyAccount(h);
      const statistics = h.app.get(PlannerStatistics, { strict: false });
      let analyzed = 0;
      const refresh = statistics.refresh.bind(statistics);
      statistics.refresh = async (requestId: string) => { analyzed += 1; await refresh(requestId); };
      const doc = baseDoc();
      const { upload } = await stage(h, device, 'initial', encode(doc));
      const reply = await commit(h, device, upload);
      assert.equal(reply.status, 200, reply.text);
      matches(reply.json, { mode: 'initial', accountId, dataGeneration: 1, revision: 1, conflicts: [] }, 'initial');
      const total = ENTITY_ORDER.reduce((sum, wire) => sum + doc[wire].length, 0);
      assert.equal((reply.json['rowRevisions'] as Json[]).length, total);
      assert.ok((reply.json['rowRevisions'] as Json[]).every(r => r['revision'] === 1));
      const rows = await h.rows(accountId);
      for (const wire of ENTITY_ORDER) assert.deepEqual(rows[WIRE_ENTITIES[wire]]?.map(r => r['id']).sort(), doc[wire].map(r => r.id).sort(), wire);
      assert.equal((await h.state(accountId))?.lastRevision, 1);
      assert.equal(analyzed, 0, 'a small commit does not refresh the statistics');
      const again = await commit(h, device, upload);
      assert.ok(again.bytes.equals(reply.bytes), 'a re-sent commit returns the stored bytes');
      assert.equal(analyzed, 0, 'a replay never refreshes the statistics');
      statistics.refresh = refresh;
      const pushed = await h.push(device, { cursor: 1, changes: [newTask('p1', id(1), 'After initial')] });
      assert.equal(pushed.status, 200, pushed.text);
      assert.equal((pushed.json['results'] as Json[])[0]?.['status'], 'applied');
      // F1: a pull from 0 returns every uploaded row at the commit revision with its uploaded values, then the push.
      const pulled = await pullAll(h, device, 0, 1);
      assert.equal(pulled.lastRevision, 2);
      for (const wire of ENTITY_ORDER) {
        for (const row of doc[wire]) {
          const change = pulled.changes.get(`${wire}/${row.id}`);
          assert.equal(change?.['revision'], 1, `${wire}/${row.id} is pulled at the commit revision`);
          matches(change?.['values'], row.values, `${wire}/${row.id} values`);
        }
      }
      assert.equal(pulled.changes.get(`task/${id(1)}`)?.['revision'], 2, 'the push follows at the next revision');
      assert.equal(pulled.changes.size, total + 1);
      // A15: no account ID or planner content anywhere; the upload ID appears only in the access log's
      // request path (a path parameter), never in a migration service line.
      const lines = h.log.text();
      for (const [label, secret] of [['account ID', accountId], ['category name', 'Работа'], ['task title', 'Prepare']] as const) {
        assert.ok(!lines.includes(secret), `a log line holds the ${label}`);
      }
      const service = h.log.lines().filter(line => line['msg'] === 'Migration upload' || line['msg'] === 'Planner statistics refresh failed');
      assert.ok(service.length > 0);
      assert.ok(!JSON.stringify(service).includes(upload), 'a migration service line holds the upload ID');
    });

    await scenario('initial: an account with a live row, or with only a tombstone, is 409 account_not_empty, writes nothing and stays open; the document then commits as merge', async () => {
      const a = await seeded(h);
      const { upload } = await stage(h, a.device, 'initial', encode(baseDoc()));
      const refused = await commit(h, a.device, upload);
      assert.equal(refused.status, 409);
      assert.equal(refused.json['code'], 'account_not_empty');
      assert.equal(await stateOf(h, upload), 'open');
      assert.equal((await h.state(a.accountId))?.lastRevision, SEED_REVISION);
      const b = await emptyAccount(h);
      await h.prisma.tombstone.create({ data: { account_id: b.accountId, entity: 'tasks', id: id(2), reason: 'deleted', revision: 1n, deleted_at: new Date(h.clock.time) } });
      const tombstoned = await stage(h, b.device, 'initial', encode(baseDoc()));
      assert.equal((await commit(h, b.device, tombstoned.upload)).json['code'], 'account_not_empty');
      const merged = await stage(h, b.device, 'merge', encode(baseDoc()));
      const reply = await commit(h, b.device, merged.upload);
      assert.equal(reply.status, 200, reply.text);
      assert.equal(reply.json['mode'], 'merge');
    });

    // An account that holds only tombstones: the app opens `initial` (or `merge` at once) and falls
    // back to `merge` on `account_not_empty`. The state is inserted: a push always leaves one category.
    type Gone = { entity: Entity; id: string; reason?: 'deleted' | 'replaced'; replaced_by?: string };
    const GONE_REVISION = 7;
    async function goneAccount(gone: Gone[]): Promise<{ accountId: string; device: Device; second: Device }> {
      const { accountId, device } = await emptyAccount(h);
      await h.prisma.accountSync.create({ data: { account_id: accountId, last_revision: BigInt(GONE_REVISION) } });
      await h.prisma.tombstone.createMany({ data: gone.map(t => ({
        account_id: accountId, entity: t.entity, id: t.id, reason: t.reason ?? 'deleted', replaced_by: t.replaced_by ?? null,
        revision: BigInt(GONE_REVISION), deleted_at: new Date(h.clock.time),
      })) });
      return { accountId, device, second: await h.addDevice(accountId, 'N') };
    }
    const minimumOf = async (accountId: string) => (await h.prisma.accountSync.findUnique({ where: { account_id: accountId } }))?.min_protocol;
    const keysOf = (doc: Doc) => ENTITY_ORDER.flatMap(wire => doc[wire].map(row => `${wire}/${row.id}`)).sort();
    const V2 = { 'dayflow-sync-protocol': '2' };
    /** `initial` is refused and stores nothing; the same bytes commit as `merge`; the repeat is identical. */
    async function refusedThenMerged(account: { accountId: string; device: Device }, doc: Doc, headers: Record<string, string> = {}): Promise<Reply> {
      const { accountId, device } = account;
      const bytes = encode(doc);
      const end = (upload: string) => call(h, device, 'POST', `${UPLOADS}/{uploadId}/commit`, `${UPLOADS}/${upload}/commit`, undefined, headers);
      const before = await accountKeys(h, accountId);
      assert.deepEqual(before.rows, []);
      const initial = await stage(h, device, 'initial', bytes);
      const refused = await end(initial.upload);
      assert.equal(refused.status, 409, refused.text);
      assert.equal(refused.json['code'], 'account_not_empty');
      assert.equal(await stateOf(h, initial.upload), 'open');
      assert.deepEqual(await accountKeys(h, accountId), before, 'the refused initial stored something');
      assert.equal((await h.state(accountId))?.lastRevision, GONE_REVISION);
      assert.equal(await minimumOf(accountId), 1, 'the refused initial raised the protocol');
      const { upload } = await stage(h, device, 'merge', bytes);
      const merged = await end(upload);
      assert.equal(merged.status, 200, merged.text.slice(0, 500));
      matches(merged.json, { mode: 'merge', accountId, dataGeneration: 1 }, 'merge');
      const stored = await accountKeys(h, accountId);
      const again = await end(upload);
      assert.equal(again.status, 200);
      assert.ok(again.bytes.equals(merged.bytes), 'a repeated commit returns the stored bytes');
      assert.deepEqual(await accountKeys(h, accountId), stored, 'the repeat wrote something');
      assert.equal((await h.state(accountId))?.lastRevision, merged.json['revision']);
      // Nothing is dropped silently: every uploaded row is live or in an entry.
      const reported = (merged.json['conflicts'] as Json[]).flatMap(e => (e['uploaded'] as Json[]).map(row => `${String(row['entity'])}/${String(row['id'])}`));
      const known = new Set([...stored.rows, ...reported]);
      assert.deepEqual(keysOf(doc).filter(key => !known.has(key)), [], 'rows neither stored nor reported');
      return merged;
    }
    /** The row keys a device sees in its snapshot, with any repeated row kept. */
    async function snapshotKeys(device: Device, headers: Record<string, string> = {}): Promise<string[]> {
      const reply = await pullSnapshot(h, device, { limit: 1000 }, { generation: null, headers });
      assert.equal(reply.status, 200, reply.text);
      assert.equal(reply.json['hasMore'], false);
      return (reply.json['rows'] as Json[]).map(row => `${String(row['entity'])}/${String(row['id'])}`).sort();
    }
    const entriesOf = (reply: Reply) => new Map((reply.json['conflicts'] as Json[]).map(e => [String((e['result'] as Json)['opId']), e]));

    await scenario('only tombstones: initial is refused and stores nothing; merge stores every new ID, reports the deleted ones, replays and reaches a second device once', async () => {
      const TD = id(90); const ID = id(91); const GD = id(92); const TG = id(93); const TR = id(94); const OTHER = id(95);
      const account = await goneAccount([
        { entity: 'tasks', id: TD }, { entity: 'goals', id: GD }, { entity: 'tasks', id: TR, reason: 'replaced' }, { entity: 'tasks', id: OTHER },
      ]);
      const doc = baseDoc();
      doc.goal = [...doc.goal, { ...(doc.goal[0] as Row), id: GD }];
      doc.task = [...doc.task, taskRow(TD, { content_mode: 'checklist', title: 'Deleted before' }), taskRow(TG, { goal_id: GD }), taskRow(TR)];
      doc.task_checklist_item = [...doc.task_checklist_item, itemRow(ID, TD)];
      const reply = await refusedThenMerged(account, doc);
      assert.equal(reply.json['revision'], GONE_REVISION + 1);
      const refused = new Set([`task/${TD}`, `task_checklist_item/${ID}`, `goal/${GD}`]);
      const live = keysOf(doc).filter(key => !refused.has(key));
      const stored = await accountKeys(h, account.accountId);
      assert.deepEqual(stored.rows, live, 'every row with a new or a replaced ID is stored');
      assert.deepEqual(stored.tombstones, [`goal/${GD}`, `task/${OTHER}`, `task/${TD}`].sort(), 'only the replaced tombstone is cleared');
      const entries = entriesOf(reply);
      assert.deepEqual([...entries.keys()].sort(), [`goal:${GD}`, `task:${TD}`, `task:${TG}`].sort());
      matches(entries.get(`task:${TD}`), { result: { status: 'rejected', code: 'deleted' }, uploaded: [{ id: TD, values: { title: 'Deleted before' } }, { id: ID }] }, 'deleted task');
      matches(entries.get(`goal:${GD}`), { result: { status: 'rejected', code: 'deleted' }, uploaded: [{ id: GD }] }, 'deleted goal');
      matches(entries.get(`task:${TG}`), { result: { status: 'adjusted', code: 'goal_deleted' } }, 'a task of the deleted goal is stored without it');
      assert.deepEqual((reply.json['rowRevisions'] as Json[]).map(r => `${String(r['entity'])}/${String(r['id'])}`).sort(), live);
      assert.ok((reply.json['rowRevisions'] as Json[]).every(r => r['revision'] === GONE_REVISION + 1));
      assert.equal(await minimumOf(account.accountId), 1, 'a document without new data keeps protocol 1');
      assert.deepEqual(await snapshotKeys(account.second), live);
    });

    await scenario('only tombstones: a deleted category is reported and its tasks move to a live one; with no live category left every row is still reported', async () => {
      const CN = id(96);
      const doc = baseDoc();
      doc.category = [...doc.category, { id: CN, values: { ...(doc.category[0] as Row).values, name: 'Home' } }];
      const account = await goneAccount([{ entity: 'categories', id: 'work_tasks' }]);
      const reply = await refusedThenMerged(account, doc);
      const live = keysOf(doc).filter(key => key !== 'category/work_tasks');
      assert.deepEqual((await accountKeys(h, account.accountId)).rows, live);
      const entries = entriesOf(reply);
      matches(entries.get('category:work_tasks'), { result: { status: 'rejected', code: 'deleted' } }, 'deleted category');
      for (const key of [`task:${T1}`, `task:${T2}`, `task_series:${S4}`]) matches(entries.get(key), { result: { status: 'adjusted', code: 'category_replaced' } }, key);
      assert.ok((await h.rows(account.accountId))['tasks']?.every(row => row['category_id'] === CN));
      assert.deepEqual(await snapshotKeys(account.second), live);
      // C6: without a live category no planner row can be stored. refusedThenMerged checks that each one is reported.
      const bare = await goneAccount([{ entity: 'categories', id: 'work_tasks' }]);
      const none = await refusedThenMerged(bare, baseDoc());
      assert.equal(none.json['revision'], GONE_REVISION, 'nothing is written');
      assert.deepEqual(none.json['rowRevisions'], []);
      assert.ok((none.json['conflicts'] as Json[]).every(e => (e['result'] as Json)['status'] === 'rejected'));
      // That state is not reachable by sync: a push cannot delete the last category.
      const last = await seeded(h);
      const pushed = await h.push(last.device, { cursor: SEED_REVISION, changes: [
        { opId: 'o1', entity: 'category', id: 'work_tasks', kind: 'delete', baseRevision: SEED_REVISION, values: { replaced_by: CN } },
      ] });
      assert.equal(pushed.status, 200, pushed.text);
      matches((pushed.json['results'] as Json[])[0], { status: 'rejected', code: 'invariant_conflict' }, 'the last category');
      assert.deepEqual((await h.rows(last.accountId))['categories']?.map(row => row['id']), ['work_tasks']);
    });

    await scenario('only tombstones: an outcome goal or a custom color raises the account to protocol 2 with the merge, not with the refused initial', async () => {
      const GO = id(97);
      const outcome = baseDoc();
      outcome.goal = [...outcome.goal, { id: GO, values: {
        ...(outcome.goal[0] as Row).values, name: 'Learn', kind: 'outcome', target_hundredths: 0, unit: null, current_hundredths: 0,
        description: 'Why', plan: 'First', start_date: '2027-02-01', target_date: null, status: 'active',
      } }];
      const colored = baseDoc();
      (colored.category[0] as Row).values['color'] = '#3A7BD5';
      for (const [label, doc] of [['outcome goal', outcome], ['custom color', colored]] as const) {
        const account = await goneAccount([{ entity: 'tasks', id: id(98) }]);
        const reply = await refusedThenMerged(account, doc, V2);
        assert.deepEqual(reply.json['conflicts'], [], label);
        assert.equal(await minimumOf(account.accountId), 2, label);
        assert.deepEqual(await snapshotKeys(account.second, V2), keysOf(doc), label);
        assert.equal((await pullSnapshot(h, account.second, {}, { generation: null })).status, 426, label);
      }
    });

    await scenario('chunks: interrupted, resumed, duplicated and replaced chunks; incomplete, size and digest problems keep the session open', async () => {
      const { accountId, device } = await emptyAccount(h);
      const bytes = encode(baseDoc());
      const { upload, slices } = await stage(h, device, 'initial', bytes, { parts: 3, send: [0, 2] });
      const incomplete = await commit(h, device, upload);
      assert.equal(incomplete.status, 400);
      assert.deepEqual(incomplete.json['errors'], [{ field: 'chunks', code: 'incomplete' }]);
      const wrong = Buffer.from(slices[1] as Buffer);
      wrong[0] = wrong[0] === 0x20 ? 0x0a : 0x20;
      assert.equal((await chunk(h, device, upload, 1, wrong)).status, 200);
      assert.deepEqual((await commit(h, device, upload)).json['errors'], [{ field: 'sha256', code: 'mismatch' }]);
      const first = await chunk(h, device, upload, 1, slices[1] as Buffer);
      const second = await chunk(h, device, upload, 1, slices[1] as Buffer);
      assert.deepEqual(second.json, first.json, 'a re-sent chunk gives the same receipt');
      assert.equal(first.json['receivedChunks'], 3);
      assert.equal((await chunk(h, device, upload, 3, Buffer.from('x'))).status, 400, 'index out of range');
      const reply = await commit(h, device, upload);
      assert.equal(reply.status, 200, reply.text);
      assert.equal((await h.rows(accountId))['tasks']?.length, baseDoc().task.length, 'no duplicate rows');
      assert.equal(await chunksOf(h, upload), 0, 'chunks are deleted at commit');
      const lost = await abort(h, device, upload);
      assert.equal(lost.json['status'], 'already_committed');
      assert.deepEqual(lost.json['result'], reply.json, 'abort after a lost commit response returns the stored result');
      assert.equal((await chunk(h, device, upload, 0, slices[0] as Buffer)).json['code'], 'aborted');
    });

    await scenario('invalid documents and hard references are 400 invalid in every mode and write nothing; device-local sections are named', async () => {
      const a = await seeded(h);
      const dangling = baseDoc();
      dangling.task = [...dangling.task, taskRow(id(3), { category_id: 'nowhere' })];
      const local = { ...baseDoc(), editorDraft: [] };
      const cases: [string, Buffer, Json][] = [
        ['initial', Buffer.from('{bad', 'utf8'), { field: 'document', code: 'malformed' }],
        ['merge', encode(dangling), { field: 'sections.task[2].values.category_id', code: 'unknown_reference' }],
        ['replace', encode(dangling), { field: 'sections.task[2].values.category_id', code: 'unknown_reference' }],
        ['replace', encode(local), { field: 'sections.editorDraft', code: 'device_local_section' }],
        ['merge', encode({ ...baseDoc(), widget: [] }), { field: 'sections', code: 'unknown_section' }],
      ];
      for (const [index, [mode, bytes, error]] of cases.entries()) {
        const { upload } = await stage(h, a.device, mode, bytes, { parts: 1, ...(mode === 'replace' && { restoreId: `bad-${index}` }) });
        if (index === 0) assert.equal((await h.state(a.accountId))?.lastRevision, SEED_REVISION);
        const reply = await commit(h, a.device, upload);
        assert.equal(reply.status, 400, `${mode} ${JSON.stringify(error)}`);
        assert.deepEqual(reply.json['errors'], [error]);
        assert.equal(await stateOf(h, upload), 'open');
      }
      // The sync state row is created by the first lock; nothing else changed.
      assert.deepEqual(await h.state(a.accountId), { lastRevision: SEED_REVISION, dataGeneration: 1, prunedThrough: 0 }, 'nothing written; the generation is unchanged');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM tasks WHERE account_id = $1::uuid', a.accountId), baseline['tasks']?.length);
    });

    await scenario('F3: each of the seven hard references, unresolved, is 400 unknown_reference in initial, merge and replace and writes nothing', async () => {
      const NOWHERE = id(79);
      const base = baseDoc();
      const series = base.task_series[0] as Row;
      const seriesItem = base.series_checklist_item[0] as Row;
      const listItem = base.list_item[0] as Row;
      const broken: [string, WireEntity, (doc: Doc) => Row][] = [
        ['task.category_id', 'task', () => taskRow(id(70), { category_id: 'missing_category' })],
        ['task_series.category_id', 'task_series', () => ({ id: id(71), values: { ...series.values, chain_id: id(71), category_id: 'missing_category' } })],
        ['task.goal_id', 'task', () => taskRow(id(72), { goal_id: NOWHERE })],
        ['task.series_id', 'task', () => taskRow(id(73), { series_id: NOWHERE, occurrence_date: '2027-01-04' })],
        ['task_checklist_item.task_id', 'task_checklist_item', () => itemRow(id(74), NOWHERE)],
        ['series_checklist_item.series_id', 'series_checklist_item', () => ({ id: id(75), values: { ...seriesItem.values, series_id: NOWHERE } })],
        ['list_item.list_id', 'list_item', () => ({ id: id(76), values: { ...listItem.values, list_id: NOWHERE } })],
      ];
      const accounts = { initial: await emptyAccount(h), merge: await seeded(h), replace: await seeded(h) };
      const before = { initial: await h.state(accounts.initial.accountId), merge: await h.state(accounts.merge.accountId), replace: await h.state(accounts.replace.accountId) };
      for (const [reference, wire, make] of broken) {
        const doc = baseDoc();
        doc[wire] = [...doc[wire], make(doc)];
        const field = `sections.${wire}[${doc[wire].length - 1}].values.${reference.split('.')[1] ?? ''}`;
        for (const mode of ['initial', 'merge', 'replace'] as const) {
          const { device } = accounts[mode];
          const { upload } = await stage(h, device, mode, encode(doc), { parts: 1, ...(mode === 'replace' && { restoreId: `ref-${reference}` }) });
          const reply = await commit(h, device, upload);
          assert.equal(reply.status, 400, `${reference} ${mode}: ${reply.text.slice(0, 300)}`);
          assert.deepEqual(reply.json['errors'], [{ field, code: 'unknown_reference' }], `${reference} ${mode}`);
          assert.equal(await stateOf(h, upload), 'open', `${reference} ${mode}`);
          await abort(h, device, upload);
        }
      }
      for (const mode of ['initial', 'merge', 'replace'] as const) {
        const after = await h.state(accounts[mode].accountId);
        // The sync row is created by the first lock, at the highest stored revision (0 when empty).
        const created = { lastRevision: mode === 'initial' ? 0 : SEED_REVISION, dataGeneration: 1, prunedThrough: 0 };
        assert.deepEqual(after, before[mode] ?? created, `${mode}: nothing written`);
      }
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM tasks WHERE account_id = $1::uuid', accounts.initial.accountId), 0);
    });

    await scenario('merge: same ID equal or different, Deleted conflict with children, name collision, (series, date) detach with children, watermark cutoff', async () => {
      const TD = id(10); const ID = id(11); const TC = id(12); const IC = id(13); const TG = id(14); const TH = id(15); const TL = id(16); const CN = id(17); const TO = id(18);
      const { accountId, device } = await seeded(h, {
        tasks: [storedTask(TO, { series_id: S4, occurrence_date: '2027-01-05', title: 'Repeat' })],
        tombstones: [{ entity: 'tasks', id: TD, reason: 'deleted', replaced_by: null }],
      });
      const doc = baseDoc();
      (doc.task_series[0] as Row).values['generated_through'] = '2027-01-10';
      const generated = { origin: 'generated', untouched: true };
      doc.task = [
        taskRow(T1, { title: 'Prepare offline' }), doc.task[1] as Row,
        taskRow(TD, { content_mode: 'checklist' }),
        taskRow(TC, { series_id: S4, occurrence_date: '2027-01-05', content_mode: 'checklist', title: 'Collides' }),
        taskRow(TG, { series_id: S4, occurrence_date: '2027-01-04' }, generated),
        taskRow(TH, { series_id: S4, occurrence_date: '2027-01-06' }, generated),
        taskRow(TL, { series_id: S4, occurrence_date: '2027-01-04', title: 'Legacy' }),
      ];
      doc.task_checklist_item = [...doc.task_checklist_item, itemRow(ID, TD), itemRow(IC, TC)];
      doc.category = [...doc.category, { id: CN, values: { ...(doc.category[0] as Row).values, name: 'работа' } }];
      const reply = await commit(h, device, (await stage(h, device, 'merge', encode(doc))).upload);
      assert.equal(reply.status, 200, reply.text);
      const entries = new Map((reply.json['conflicts'] as Json[]).map(e => [String((e['result'] as Json)['opId']), e]));
      matches(entries.get(`task:${T1}`), { result: { status: 'conflict', code: 'field_conflict', field: 'title', row: { values: { title: 'Prepare' } } }, uploaded: [{ id: T1 }] }, 'field conflict');
      matches(entries.get(`task:${TD}`), { result: { status: 'rejected', code: 'deleted' }, uploaded: [{ id: TD }, { id: ID }] }, 'deleted with child');
      assert.ok(!entries.has(`task_checklist_item:${ID}`), 'the child folds into its parent');
      matches(entries.get(`category:${CN}`), { result: { status: 'adjusted', code: 'name_taken' } }, 'name collision');
      matches(entries.get(`task:${TC}`), { result: { status: 'adjusted', code: 'natural_key_conflict', existingId: TO, row: { values: { series_id: null, occurrence_date: null } } } }, 'detached');
      matches(entries.get(`task:${TG}`), { result: { status: 'rejected', code: 'already_generated' } }, 'stored cutoff');
      matches(entries.get(`task_series:${S4}`), { result: { status: 'conflict', code: 'field_conflict' } }, 'series watermark differs');
      for (const equal of [`category:work_tasks`, `task:${T2}`]) assert.ok(!entries.has(equal), `${equal}: equal same-ID rows add no entry`);
      const rows = await h.rows(accountId);
      const live = new Set(rows['tasks']?.map(r => r['id']));
      for (const kept of [TC, TH, TL]) assert.ok(live.has(kept), `${kept} is created`);
      for (const dropped of [TD, TG]) assert.ok(!live.has(dropped), `${dropped} is not created`);
      assert.equal(rows['tasks']?.find(r => r['id'] === T1)?.['title'], 'Prepare', 'server values are kept');
      assert.ok(rows['task_checklist_items']?.some(r => r['id'] === IC && r['task_id'] === TC), 'the detached task keeps its checklist item');
      assert.equal(rows['categories']?.filter(r => r['name'] === 'работа (2)' || r['id'] === CN).length, 1);
      assert.equal(reply.json['dataGeneration'], 1);
      const revisions = new Map((reply.json['rowRevisions'] as Json[]).map(r => [r['id'], r['revision']]));
      assert.equal(revisions.get(T1), SEED_REVISION);
      assert.equal(revisions.get(TC), reply.json['revision']);
      assert.ok(!revisions.has(TD));
      // F1: a pull from the pre-merge cursor returns exactly the rows the merge wrote, at its revision.
      const pulled = await pullAll(h, device, SEED_REVISION, 1);
      assert.equal(pulled.lastRevision, reply.json['revision']);
      for (const written of [`task/${TC}`, `task/${TH}`, `task/${TL}`, `task_checklist_item/${IC}`, `category/${CN}`]) {
        assert.equal(pulled.changes.get(written)?.['revision'], reply.json['revision'], `${written} is pulled`);
      }
      matches(pulled.changes.get(`task/${TC}`)?.['values'], { title: 'Collides', series_id: null, occurrence_date: null }, 'the detached task as stored');
      for (const unchanged of [`task/${T1}`, `task/${T2}`, `task/${TD}`, `task/${TG}`, `category/work_tasks`]) assert.ok(!pulled.changes.has(unchanged), `${unchanged} is not pulled`);
      const pushed = await h.push(device, { cursor: Number(reply.json['revision']), changes: [newTask('p1', id(19), 'After merge')] });
      assert.equal(pushed.status, 200, pushed.text);
    });

    await scenario('F4/F5 merge: a same-ID untouched generated row adds no entry; a Deleted list and a Deleted series fold their uploaded children; a same-ID list item with a dangling link compares as unlinked', async () => {
      const TU = id(80); const LD = id(81); const LDI = id(82); const SD = id(83); const SDI = id(84);
      const base = baseDoc();
      const BUY = (base.list_item[0] as Row).id; const SEND = (base.list_item[1] as Row).id;
      const { accountId, device } = await seeded(h, {
        tasks: [storedTask(TU, { series_id: S4, occurrence_date: '2027-01-05', title: 'Repeat' })],
        tombstones: [{ entity: 'lists', id: LD, reason: 'deleted', replaced_by: null }, { entity: 'task_series', id: SD, reason: 'deleted', replaced_by: null }],
      });
      const doc = baseDoc();
      // F4: the same ID, different values, but generated and untouched: the server row stands, no entry.
      doc.task = [...doc.task, taskRow(TU, { series_id: S4, occurrence_date: '2027-01-05', title: 'Regenerated' }, { origin: 'generated', untouched: true })];
      // F4: a Deleted list and a Deleted series, each with an uploaded child.
      doc.list = [...doc.list, { id: LD, values: { ...(doc.list[0] as Row).values, name: 'Deleted list' } }];
      doc.list_item = [
        { ...(doc.list_item[0] as Row), values: { ...(doc.list_item[0] as Row).values, linked_task_id: id(89) } },
        { ...(doc.list_item[1] as Row), values: { ...(doc.list_item[1] as Row).values, linked_task_id: T1 } },
        { id: LDI, values: { ...(doc.list_item[0] as Row).values, list_id: LD, title: 'Under the deleted list' } },
      ];
      doc.task_series = [...doc.task_series, { id: SD, values: { ...(doc.task_series[0] as Row).values, chain_id: SD, title: 'Deleted series' } }];
      doc.series_checklist_item = [...doc.series_checklist_item, { id: SDI, values: { ...(doc.series_checklist_item[0] as Row).values, series_id: SD } }];
      const reply = await commit(h, device, (await stage(h, device, 'merge', encode(doc))).upload);
      assert.equal(reply.status, 200, reply.text.slice(0, 300));
      const entries = new Map((reply.json['conflicts'] as Json[]).map(e => [String((e['result'] as Json)['opId']), e]));
      assert.ok(!entries.has(`task:${TU}`), 'a same-ID untouched generated row adds no entry');
      matches(entries.get(`list:${LD}`), { result: { status: 'rejected', code: 'deleted' }, uploaded: [{ id: LD }, { id: LDI }] }, 'Deleted list with its item');
      matches(entries.get(`task_series:${SD}`), { result: { status: 'rejected', code: 'deleted' }, uploaded: [{ id: SD }, { id: SDI }] }, 'Deleted series with its item');
      for (const child of [`list_item:${LDI}`, `series_checklist_item:${SDI}`]) assert.ok(!entries.has(child), `${child} folds into its parent`);
      // F5: the dangling link is stored as null, so the same-ID item (server link null) is equal: no entry.
      assert.ok(!entries.has(`list_item:${BUY}`), 'a dangling link is compared as unlinked, no false field_conflict');
      // Control: a link to a live task on a same-ID item whose server link is null is a real difference.
      matches(entries.get(`list_item:${SEND}`), { result: { status: 'conflict', code: 'field_conflict', field: 'link' } }, 'a live link differs');
      assert.equal(entries.size, 3, [...entries.keys()].join(', '));
      const rows = await h.rows(accountId);
      assert.equal(rows['tasks']?.find(r => r['id'] === TU)?.['title'], 'Repeat', 'the server row stands');
      for (const [table, rowId] of [['lists', LD], ['list_items', LDI], ['task_series', SD], ['series_checklist_items', SDI]] as const) {
        assert.ok(!rows[table]?.some(r => r['id'] === rowId), `${table}/${rowId} is not created`);
      }
      assert.equal(rows['list_items']?.find(r => r['id'] === BUY)?.['linked_task_id'], null);
    });

    await scenario('F4 replace: the children of absent rows get replaced tombstones at the commit revision', async () => {
      const { accountId, device } = await seeded(h, { tombstones: [] });
      const doc = baseDoc();
      const removed: WireEntity[] = ['list', 'list_item', 'task_series', 'series_checklist_item', 'task', 'task_checklist_item'];
      const expected = removed.flatMap(wire => doc[wire].map(row => `${WIRE_ENTITIES[wire]}/${row.id}`)).sort();
      for (const wire of removed) doc[wire] = [];
      const reply = await commit(h, device, (await stage(h, device, 'replace', encode(doc), { restoreId: 'children' })).upload);
      assert.equal(reply.status, 200, reply.text.slice(0, 300));
      const revision = SEED_REVISION + 1;
      assert.equal(reply.json['revision'], revision);
      const markers = await h.prisma.tombstone.findMany({ where: { account_id: accountId } });
      assert.deepEqual(markers.map(t => `${t.entity}/${t.id}`).sort(), expected, 'every absent row and every child of one');
      for (const marker of markers) {
        assert.equal(marker.reason, 'replaced', `${marker.entity}/${marker.id}`);
        assert.equal(marker.replaced_by, null);
        assert.equal(Number(marker.revision), revision, `${marker.entity}/${marker.id}`);
      }
      for (const table of ['task_checklist_items', 'series_checklist_items', 'list_items', 'tasks', 'task_series', 'lists']) {
        assert.equal(await count(h, `SELECT count(*)::int AS n FROM ${table} WHERE account_id = $1::uuid`, accountId), 0, table);
      }
    });

    await scenario('replace: replaced tombstones, restored IDs, watermark reset, one generation bump, D-174 record deletion, old-generation push refused, idempotent by restore ID', async () => {
      const TX = id(20); const TY = id(21);
      const { accountId, device } = await seeded(h, {
        task_series: [{ id: S4, generated_through: '2027-01-20' }],
        tombstones: [{ entity: 'tasks', id: TX, reason: 'deleted', replaced_by: null }, { entity: 'tasks', id: TY, reason: 'deleted', replaced_by: null }],
      });
      const old = await h.push(device, { cursor: SEED_REVISION, changes: [newTask('o1', id(22), 'Before replace')] });
      assert.equal(old.status, 200, old.text);
      const doc = baseDoc();
      doc.task = [doc.task[1] as Row, taskRow(TX, { title: 'Restored' })];
      const bytes = encode(doc);
      const { upload } = await stage(h, device, 'replace', bytes, { restoreId: 'restore-1' });
      const before = await h.state(accountId);
      const reply = await commit(h, device, upload);
      assert.equal(reply.status, 200, reply.text);
      const revision = Number(before?.lastRevision) + 1;
      matches(reply.json, { mode: 'replace', accountId, dataGeneration: 2, revision, conflicts: [], $absent: ['rowRevisions'] }, 'replace');
      const rows = await h.rows(accountId);
      assert.deepEqual(rows['tasks']?.map(r => r['id']).sort(), [T2, TX].sort());
      assert.equal(rows['task_series']?.[0]?.['generated_through'], '2027-01-04', 'the watermark goes down to the uploaded value');
      const markers = await h.prisma.tombstone.findMany({ where: { account_id: accountId } });
      const marker = (rowId: string) => markers.find(t => t.id === rowId);
      assert.equal(marker(T1)?.reason, 'replaced');
      assert.equal(Number(marker(T1)?.revision), revision);
      assert.equal(marker(id(22))?.reason, 'replaced');
      assert.equal(marker(TX), undefined, 'the restored ID has no tombstone');
      assert.equal(Number(marker(TY)?.revision), SEED_REVISION, 'an untouched tombstone keeps its revision');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = $1::uuid', accountId), 0, 'D-174');
      const replayed = await h.push(device, { cursor: SEED_REVISION, changes: [newTask('o1', id(22), 'Before replace')] }, { batchId: old.batchId });
      assert.equal(replayed.status, 409);
      assert.equal(replayed.json['code'], 'resetRequired');
      assert.ok(!(await h.rows(accountId))['tasks']?.some(r => r['id'] === id(22)), 'the old batch is not re-executed');
      // F6 (D-183): the old frozen batch re-sent with the new generation header and its original cursor
      // meets pruned_through (moved up to the replace's last revision) and is never executed.
      assert.deepEqual(await h.state(accountId), { lastRevision: revision, dataGeneration: 2, prunedThrough: revision }, 'pruned_through covers every removed record');
      const resent = await h.push(device, { cursor: SEED_REVISION, changes: [newTask('o1', id(22), 'Before replace')] }, { batchId: old.batchId, headers: { 'dayflow-data-generation': '2' } });
      assert.equal(resent.status, 409, resent.text);
      matches(resent.json, { code: 'resetRequired', dataGeneration: 2, accountId }, 'resent with generation 2');
      assert.ok(!(await h.rows(accountId))['tasks']?.some(r => r['id'] === id(22)), 'the old batch is not executed with the new generation');
      assert.deepEqual((await h.state(accountId))?.lastRevision, revision, 'nothing was committed');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = $1::uuid', accountId), 0, 'no record is stored');
      // F1: old-generation pull and snapshot are 409; a pull from a pre-replace cursor with generation 2 too.
      for (const [label, reply] of [
        ['old-generation pull', await pullChanges(h, device, { cursor: revision }, { generation: '1' })],
        ['old-generation snapshot', await pullSnapshot(h, device, {}, { generation: '1' })],
        ['pre-replace cursor', await pullChanges(h, device, { cursor: SEED_REVISION }, { generation: '2' })],
      ] as const) {
        assert.equal(reply.status, 409, `${label}: ${reply.text}`);
        matches(reply.json, { code: 'resetRequired', dataGeneration: 2 }, label);
      }
      // F1: the snapshot at the new generation plus its catch-up pull reproduces the account, `replaced` tombstones included.
      const snapshot = await snapshotAll(h, device);
      assert.equal(snapshot.startRevision, revision);
      assert.equal(snapshot.dataGeneration, 2);
      const catchUp = await pullAll(h, device, snapshot.startRevision, 2);
      assert.equal(catchUp.changes.size, 0, 'nothing changed after the snapshot');
      assert.equal(catchUp.lastRevision, revision);
      const keys = await accountKeys(h, accountId);
      assert.deepEqual([...snapshot.rows.keys()].sort(), keys.rows, 'snapshot rows');
      assert.deepEqual([...snapshot.tombstones.keys()].sort(), keys.tombstones, 'snapshot tombstones');
      matches(snapshot.tombstones.get(`task/${T1}`), { deleted: true, reason: 'replaced', revision }, 'a replaced tombstone');
      matches(snapshot.tombstones.get(`task/${id(22)}`), { deleted: true, reason: 'replaced', revision }, 'the old batch row is replaced');
      matches(snapshot.rows.get(`task/${TX}`), { revision, values: { title: 'Restored' } }, 'the restored row');
      const again = await commit(h, device, upload);
      assert.ok(again.bytes.equals(reply.bytes));
      const reopened = await open(h, device, { mode: 'replace', restoreId: 'restore-1', totalBytes: bytes.length, chunkCount: 1, sha256: createHash('sha256').update(bytes).digest('hex') });
      assert.equal(reopened.status, 200);
      matches(reopened.json, { uploadId: upload, state: 'committed', result: reply.json }, 'reopen');
      assert.equal((await h.state(accountId))?.dataGeneration, 2, 'exactly once');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM migration_uploads WHERE account_id = $1::uuid', accountId), 1);
      const fresh = await h.push(device, { cursor: revision, changes: [newTask('n1', id(23), 'After replace')] }, { headers: { 'dayflow-data-generation': '2' } });
      assert.equal(fresh.status, 200, fresh.text);
      // F001: a replace that writes nothing still commits a new revision and bumps the generation once.
      const same = await stage(h, device, 'replace', encode(baseDocFrom(await h.rows(accountId))), { restoreId: 'restore-2' });
      const nothing = await commit(h, device, same.upload);
      assert.equal(nothing.status, 200, nothing.text);
      assert.equal(nothing.json['revision'], revision + 2, 'the fresh push used revision + 1; the identical replace commits revision + 2');
      assert.equal(nothing.json['dataGeneration'], 3);
      assert.deepEqual(await h.state(accountId), { lastRevision: revision + 2, dataGeneration: 3, prunedThrough: revision + 2 }, 'pruned_through is the new revision');
      const stale = await h.push(device, { cursor: revision + 1, changes: [newTask('n2', id(24), 'Generation 2 batch')] }, { headers: { 'dayflow-data-generation': '3' } });
      assert.equal(stale.status, 409, 'a generation-2 cursor below the new pruned_through');
      // F6: the V3-08 retention job after a replace: it removes the expired tombstones, pruned_through only rises,
      // and the snapshot plus catch-up still work.
      const beforeRetention = await h.state(accountId);
      await h.app.get(RetentionService, { strict: false }).run({ now: new Date(h.clock.time + 181 * DAY) });
      const afterRetention = await h.state(accountId);
      assert.equal(afterRetention?.lastRevision, beforeRetention?.lastRevision, 'retention never moves last_revision');
      assert.ok(Number(afterRetention?.prunedThrough) >= Number(beforeRetention?.prunedThrough) && Number(afterRetention?.prunedThrough) <= Number(afterRetention?.lastRevision));
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM tombstones WHERE account_id = $1::uuid', accountId), 0, 'expired tombstones are removed');
      const later = await snapshotAll(h, device);
      assert.equal(later.startRevision, afterRetention?.lastRevision);
      assert.equal((await pullAll(h, device, later.startRevision, 3)).changes.size, 0);
    });

    await scenario('F001 (D-174): an identical replace commits a revision boundary, so an old batch that committed nothing is 409 with the new generation and never evaluated again', async () => {
      const { accountId, device } = await seeded(h);
      const R = SEED_REVISION;
      const titleOf = async () => (await h.prisma.$queryRaw<{ title: string; revision: bigint }[]>`
        SELECT title, revision FROM tasks WHERE account_id = ${accountId}::uuid AND id = ${T1}`)[0];
      /** Every planner row's and tombstone's revision, to prove that nothing was written. */
      const revisions = async () => {
        const result: Record<string, string[]> = {};
        for (const table of ['categories', 'goals', 'lists', 'task_series', 'series_checklist_items', 'tasks', 'task_checklist_items', 'list_items', 'tombstones']) {
          const rows = await h.prisma.$queryRawUnsafe<{ id: string; revision: bigint }[]>(`SELECT id::text AS id, revision FROM "${table}" WHERE account_id = $1::uuid ORDER BY id`, accountId);
          result[table] = rows.map(row => `${row.id}@${String(row.revision)}`);
        }
        return result;
      };
      // 1-2: revision R, generation 1; a batch with cursor R whose update already holds its `to` value is a noop
      // and stores a record with a null revision.
      const oldBody = { cursor: R, changes: [{ opId: 'u1', entity: 'task', id: T1, kind: 'update', baseRevision: R, fields: { title: { from: 'Earlier', to: 'Prepare' } } }] };
      const old = await h.push(device, oldBody);
      assert.equal(old.status, 200, old.text);
      assert.equal((old.json['results'] as Json[])[0]?.['status'], 'noop');
      assert.deepEqual(await h.state(accountId), { lastRevision: R, dataGeneration: 1, prunedThrough: 0 }, '1: revision R, generation 1');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = $1::uuid AND revision IS NULL', accountId), 1, '2: a record without a revision');
      // 3: a replace whose planner data is identical to the account.
      const rowsBefore = await h.rows(accountId);
      const tombstonesBefore = await h.tombstones(accountId);
      const revisionsBefore = await revisions();
      const bytes = encode(baseDocFrom(rowsBefore));
      const { upload } = await stage(h, device, 'replace', bytes, { restoreId: 'identical' });
      const reply = await commit(h, device, upload);
      assert.equal(reply.status, 200, reply.text.slice(0, 300));
      // 4: one generation bump, a new revision boundary, older records gone, nothing written.
      matches(reply.json, { mode: 'replace', accountId, dataGeneration: 2, revision: R + 1, conflicts: [] }, '4: result');
      assert.deepEqual(await h.state(accountId), { lastRevision: R + 1, dataGeneration: 2, prunedThrough: R + 1 }, '4: boundary');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = $1::uuid', accountId), 0, '4: older-generation records removed');
      assert.deepEqual(await h.rows(accountId), rowsBefore, '4: planner rows keep their values');
      assert.deepEqual(await h.tombstones(accountId), tombstonesBefore, '4: no tombstone added or removed');
      assert.deepEqual(await revisions(), revisionsBefore, '4: no row or tombstone written at the new revision');
      // 8: a pull from the pre-replace cursor with the new generation is 409.
      const prePull = await pullChanges(h, device, { cursor: R }, { generation: '2' });
      assert.equal(prePull.status, 409, prePull.text);
      matches(prePull.json, { code: 'resetRequired', dataGeneration: 2, accountId }, '8');
      // 9: a fresh snapshot at the new generation and its catch-up pull are accepted.
      const snapshot = await snapshotAll(h, device);
      assert.equal(snapshot.startRevision, R + 1, '9: the snapshot starts at the boundary');
      assert.equal(snapshot.dataGeneration, 2);
      const keys = await accountKeys(h, accountId);
      assert.deepEqual([...snapshot.rows.keys()].sort(), keys.rows, '9: snapshot rows');
      assert.deepEqual([...snapshot.tombstones.keys()].sort(), keys.tombstones, '9: snapshot tombstones');
      const catchUp = await pullAll(h, device, snapshot.startRevision, 2);
      assert.equal(catchUp.changes.size, 0, '9: the revision without rows pulls nothing');
      assert.equal(catchUp.lastRevision, R + 1);
      // 7: a legitimate edit sets the title back to the old update's `from`, so M2 would apply the old update again.
      const edit = await h.push(device, { cursor: R + 1, changes: [{ opId: 'e1', entity: 'task', id: T1, kind: 'update', baseRevision: R, fields: { title: { from: 'Prepare', to: 'Earlier' } } }] }, { headers: { 'dayflow-data-generation': '2' } });
      assert.equal(edit.status, 200, edit.text);
      assert.equal((edit.json['results'] as Json[])[0]?.['status'], 'applied');
      assert.equal(edit.json['revision'], R + 2);
      // 5-6: the original batch (same ID, body and cursor R) with the new generation header is 409 before evaluation.
      const resent = await h.push(device, oldBody, { batchId: old.batchId, headers: { 'dayflow-data-generation': '2' } });
      assert.equal(resent.status, 409, resent.text);
      matches(resent.json, { code: 'resetRequired', dataGeneration: 2, accountId }, '6');
      assert.equal(await count(h, 'SELECT count(*)::int AS n FROM sync_processed_ops WHERE account_id = $1::uuid AND batch_id = $2', accountId, old.batchId), 0, '6: no record is stored');
      const kept = await titleOf();
      assert.equal(kept?.title, 'Earlier', '7: the legitimate edit is kept');
      assert.equal(Number(kept?.revision), R + 2, '7: at its own revision');
      assert.equal((await h.state(accountId))?.lastRevision, R + 2, '6: nothing was committed');
      // 10: later pushes and pulls work normally.
      const pulled = await pullAll(h, device, R + 1, 2);
      assert.deepEqual([...pulled.changes.keys()], [`task/${T1}`], '10: the edit is pulled');
      matches(pulled.changes.get(`task/${T1}`), { revision: R + 2, values: { title: 'Earlier' } }, '10');
      const next = await h.push(device, { cursor: R + 2, changes: [newTask('n1', id(90), 'After the boundary')] }, { headers: { 'dayflow-data-generation': '2' } });
      assert.equal(next.status, 200, next.text);
      assert.equal(next.json['revision'], R + 3);
      assert.equal((await pullAll(h, device, R + 2, 2)).changes.get(`task/${id(90)}`)?.['revision'], R + 3, '10: the new push is pulled');
      // 11: re-committing the upload and re-opening the restore ID advance neither the revision nor the generation.
      const settled = await h.state(accountId);
      const again = await commit(h, device, upload);
      assert.equal(again.status, 200);
      assert.ok(again.bytes.equals(reply.bytes), '11: the stored bytes');
      const reopened = await open(h, device, { mode: 'replace', restoreId: 'identical', totalBytes: bytes.length, chunkCount: 1, sha256: createHash('sha256').update(bytes).digest('hex') });
      assert.equal(reopened.status, 200, reopened.text);
      matches(reopened.json, { uploadId: upload, state: 'committed', result: reply.json }, '11: reopen');
      assert.deepEqual(await h.state(accountId), settled, '11: revision and generation unchanged');
      assert.deepEqual(settled, { lastRevision: R + 3, dataGeneration: 2, prunedThrough: R + 1 });
    });

    await scenario('abort, supersession, expiry, the open-session cap and account isolation', async () => {
      const a = await seeded(h);
      const bytes = encode(baseDoc());
      const s1 = await stage(h, a.device, 'replace', bytes, { restoreId: 'r1', send: [0] });
      const s2 = await stage(h, a.device, 'replace', bytes, { restoreId: 'r1', send: [0] });
      assert.equal(await stateOf(h, s1.upload), 'superseded');
      assert.equal(await chunksOf(h, s1.upload), 0, 'superseded chunks are deleted');
      assert.equal((await chunk(h, a.device, s1.upload, 1, s1.slices[1] as Buffer)).json['code'], 'aborted');
      assert.equal((await commit(h, a.device, s1.upload)).json['code'], 'aborted');
      const aborted = await abort(h, a.device, s2.upload);
      assert.deepEqual(aborted.json, { uploadId: s2.upload, status: 'aborted' });
      assert.equal(await chunksOf(h, s2.upload), 0);
      assert.equal((await commit(h, a.device, s2.upload)).json['code'], 'aborted', 'commit after abort');
      assert.equal((await chunk(h, a.device, s2.upload, 1, s2.slices[1] as Buffer)).json['code'], 'aborted');
      // Expiry under the controlled clock; the same restore ID opens again and commits.
      const s3 = await stage(h, a.device, 'replace', bytes, { restoreId: 'r2' });
      h.clock.time += 7 * DAY + 1;
      assert.equal((await chunk(h, a.device, s3.upload, 0, s3.slices[0] as Buffer)).json['code'], 'aborted');
      assert.equal((await commit(h, a.device, s3.upload)).json['code'], 'aborted');
      const s4 = await stage(h, a.device, 'replace', bytes, { restoreId: 'r2' });
      assert.equal((await commit(h, a.device, s4.upload)).status, 200);
      assert.equal((await commit(h, a.device, s3.upload)).status, 200, 'an ended session of a committed restore ID answers its result');
      // Isolation: another account sees 404 and opens its own session for the same restore ID.
      const b = await seeded(h);
      const s5 = await stage(h, a.device, 'merge', bytes, { send: [0] });
      for (const reply of [await chunk(h, b.device, s5.upload, 1, s5.slices[1] as Buffer), await commit(h, b.device, s5.upload), await abort(h, b.device, s5.upload)]) {
        assert.equal(reply.status, 404);
      }
      assert.equal(await stateOf(h, s5.upload), 'open');
      assert.equal((await stage(h, b.device, 'replace', bytes, { restoreId: 'r2' })).upload.length, 36);
      // The cap: a sixth open session without a restore ID supersedes the oldest one.
      const opened: string[] = [s5.upload];
      for (let n = 0; n < 5; n++) {
        h.clock.time += 1;
        opened.push((await stage(h, a.device, 'merge', bytes, { send: [] })).upload);
      }
      assert.equal(await stateOf(h, s5.upload), 'superseded');
      assert.equal((await commit(h, a.device, s5.upload)).json['code'], 'aborted');
      assert.equal(await stateOf(h, opened[1] as string), 'open');
    });

    await scenario('cleanup job: expires open sessions and deletes their chunks, skips a busy account, removes ended sessions after retention but keeps committed replaces', async () => {
      await h.prisma.$executeRaw`DELETE FROM migration_uploads`;
      const a = await seeded(h);
      const bytes = encode(baseDoc());
      const stale = await stage(h, a.device, 'merge', bytes, { send: [0] });
      const replaced = await stage(h, a.device, 'replace', bytes, { restoreId: 'keep' });
      assert.equal((await commit(h, a.device, replaced.upload)).status, 200);
      const ended = await stage(h, a.device, 'merge', bytes, { send: [] });
      await abort(h, a.device, ended.upload);
      const cleanup = h.app.get(MigrationCleanupService, { strict: false });
      const holder = await holdAccountLock(url, schema, a.accountId);
      try {
        const busy = await cleanup.run({ now: new Date(h.clock.time + 7 * DAY + 1) });
        assert.equal(busy.skipped, 1, 'a busy account is skipped');
      } finally {
        await holder.release();
      }
      const first = await cleanup.run({ now: new Date(h.clock.time + 7 * DAY + 1) });
      assert.equal(first.expired, 1);
      assert.equal(await stateOf(h, stale.upload), 'expired');
      assert.equal(await chunksOf(h, stale.upload), 0);
      const later = await cleanup.run({ now: new Date(h.clock.time + 190 * DAY) });
      assert.equal(later.removed, 2, 'the aborted and the expired session are removed');
      assert.equal(await stateOf(h, replaced.upload), 'committed', 'a committed replace is never removed');
    });

    await scenario('F4 cleanup: committed initial and merge sessions are removed after retention, a committed replace survives', async () => {
      await h.prisma.$executeRaw`DELETE FROM migration_uploads`;
      const empty = await emptyAccount(h);
      const initial = await stage(h, empty.device, 'initial', encode(baseDoc()));
      assert.equal((await commit(h, empty.device, initial.upload)).status, 200);
      const a = await seeded(h);
      const merged = await stage(h, a.device, 'merge', encode(baseDoc()));
      assert.equal((await commit(h, a.device, merged.upload)).status, 200);
      const replaced = await stage(h, a.device, 'replace', encode(baseDoc()), { restoreId: 'keep-f4' });
      assert.equal((await commit(h, a.device, replaced.upload)).status, 200);
      const cleanup = h.app.get(MigrationCleanupService, { strict: false });
      const early = await cleanup.run({ now: new Date(h.clock.time + 179 * DAY) });
      assert.equal(early.removed, 0, 'within retention every committed session stays');
      for (const upload of [initial.upload, merged.upload, replaced.upload]) assert.equal(await stateOf(h, upload), 'committed');
      const later = await cleanup.run({ now: new Date(h.clock.time + 181 * DAY) });
      assert.equal(later.removed, 2, 'the committed initial and merge sessions are removed');
      assert.equal(await stateOf(h, initial.upload), undefined);
      assert.equal(await stateOf(h, merged.upload), undefined);
      assert.equal(await stateOf(h, replaced.upload), 'committed', 'a committed replace is never removed');
    });

    await scenario('concurrency: commit and abort queued on the account lock resolve in arrival order, both ways', async () => {
      for (const order of ['commit-first', 'abort-first'] as const) {
        const { accountId, device } = await seeded(h);
        const { upload } = await stage(h, device, 'merge', encode(baseDoc()));
        const holder = await holdAccountLock(url, schema, accountId);
        try {
          const first = track(order === 'commit-first' ? commit(h, device, upload) : abort(h, device, upload));
          await waitForBlocked(observer, holder.pid, 1);
          const second = track(order === 'commit-first' ? abort(h, device, upload) : commit(h, device, upload));
          await waitForBlocked(observer, holder.pid, 2);
          await holder.release();
          const [one, two] = [await first.promise, await second.promise];
          if (order === 'commit-first') {
            assert.equal(one.status, 200);
            assert.equal(two.json['status'], 'already_committed');
            assert.deepEqual(two.json['result'], one.json);
          } else {
            assert.equal(one.json['status'], 'aborted');
            assert.equal(two.status, 409);
            assert.equal(two.json['code'], 'aborted');
          }
        } finally {
          await holder.release();
        }
      }
    });

    await scenario('rollback: a failure after the chunked writes leaves data, revision and generation unchanged and the session open (initial, merge, replace)', async () => {
      const uploads = small.app.get(MigrationUploads, { strict: false });
      for (const mode of ['initial', 'merge', 'replace'] as const) {
        const { accountId, device } = mode === 'initial' ? await emptyAccount(small) : await seeded(small);
        const doc = baseDoc();
        doc.task = [...doc.task, taskRow(id(40)), taskRow(id(41))];
        const { upload } = await stage(small, device, mode, encode(doc), mode === 'replace' ? { restoreId: 'rb' } : {});
        const before = { state: await small.state(accountId), rows: await small.rows(accountId), tombstones: await small.tombstones(accountId) };
        uploads.testHooks = { afterWrite: () => { throw new Error('injected failure'); } };
        const failed = await commit(small, device, upload);
        assert.equal(failed.status, 500, mode);
        uploads.testHooks = {};
        assert.deepEqual({ state: await small.state(accountId), rows: await small.rows(accountId), tombstones: await small.tombstones(accountId) }, before, mode);
        assert.equal(await stateOf(small, upload), 'open');
        const ok = await commit(small, device, upload);
        assert.equal(ok.status, 200, ok.text);
      }
    });
  } finally {
    await observer.close();
    await small.close();
    await analyzing.close();
    await h.close();
  }
}

/** The account's rows (as `Harness.rows` reads them) as an upload document. */
function baseDocFrom(rows: Record<string, Json[]>): Doc {
  const doc = {} as Doc;
  for (const wire of ENTITY_ORDER) {
    const entity: Entity = WIRE_ENTITIES[wire];
    doc[wire] = (rows[entity] ?? []).map(row => ({
      id: String(row['id']), values: Object.fromEntries(wireColumns(entity).map(c => [c, row[c] ?? null])),
    }));
  }
  return doc;
}
