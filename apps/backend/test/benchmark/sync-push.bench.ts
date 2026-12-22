// The POST /v1/sync/push benchmark (V3-07 F002, plan 028 §A2). Run it with `pnpm run bench:sync`
// (scripts/integration.ts external --suite bench): external mode only, against the dayflow_test
// database of the local PostgreSQL 18 through the shared lifecycle (test/support/external-run.ts),
// in its own run schema, which is dropped at the end like every integration run's.
//
// - The app is the real AppModule over HTTP, started twice on the run schema: once with its Prisma
//   client connected directly (timed runs by default) and once through the counting TCP proxy
//   (statements and round trips). The proxy adds latency per round trip, so by default timings
//   come from direct runs and counts from one separate proxied run of the same workload and size.
// - The template and noise accounts are seeded with set-based SQL; every run clones the template
//   into a fresh account with its own device and session, and deletes it afterwards.
// - Breadth-first ladder: every workload at one size before the next size. 1 warm-up plus
//   DAYFLOW_BENCH_RUNS measured runs (default 5). A workload stops climbing after a failed
//   warm-up or a run over 25 s, which is recorded. VACUUM ANALYZE and table sizes between sizes.
// - After any 503 or client abort (90 s) the harness checks that nothing was committed.
// - Then 2, 3 and 4 simultaneous pushes on separate accounts, W3 and W7 at N_max.
// - The app runs with the push limits lifted (BENCH_LIMITS, D-173), so sizes above MAX_CHANGES are
//   measured; the report header says so. The server log's work units are recorded per run.
// - Output: bench-<run id>.json and .md in DAYFLOW_BENCH_OUT, else dist-test/bench.
//
// Settings (environment): DAYFLOW_BENCH_MAX_MINUTES (default 90), DAYFLOW_BENCH_RUNS (5),
// DAYFLOW_BENCH_SIZES (100,500,1000,2500,5000,10000), DAYFLOW_BENCH_MAX_SIZE (no limit),
// DAYFLOW_BENCH_WORKLOADS (W1–W11; the row-heavy W12 and W13 run only when named, with
// DAYFLOW_BENCH_ITEMS checklist items per task), DAYFLOW_BENCH_CONCURRENCY (1; 0 skips the concurrency run),
// DAYFLOW_BENCH_VIA (direct: timed runs connect directly and one extra proxied run per workload
// and size supplies the counts; proxy: every run goes through the proxy; both: the measured runs
// are repeated through the proxy to measure its overhead), DAYFLOW_BENCH_LATENCY (200 sequential
// SELECT 1 per probe of pg and Prisma, direct and proxied; 0 skips it), DAYFLOW_BENCH_SUBXACT
// (0,64,500: the subtransaction probe's K values; none skips it), DAYFLOW_BENCH_CONTROL (W2:50:
// a fixed control push before every workload of the ladder, to make machine noise visible; none
// skips it), DAYFLOW_BENCH_STATEMENTS (1: the proxy times every statement shape, SQL text only,
// and the report lists the top shapes of each proxied run by server time), DAYFLOW_BENCH_EXPLAIN
// (1: also EXPLAIN (ANALYZE, BUFFERS) the costliest data statements of each measured proxied run,
// in rolled-back transactions; parameters stay in memory and literals are redacted),
// DAYFLOW_BENCH_ANALYZE (1: ANALYZE the planner tables after each account is prepared, so the
// planner knows it as it knows a production account; 0 keeps the statistics stale).
// Nothing here prints or stores a URL, host, port or credential.
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';

import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import { Client } from 'pg';

import { AppModule } from '../../src/app.module.js';
import { createLogger } from '../../src/common/logger.js';
import { configureApp } from '../../src/configure-app.js';
import { PRISMA_CLIENT } from '../../src/database/prisma.js';
import { DEFAULT_MAX_BATCH_WORK, MAX_CHANGES, SCHEMA_MAX_CHANGES } from '../../src/sync/protocol.js';
import { BACKEND_ROOT, testConfig } from '../support/app.js';
import { createRunClient, startTcpProxy, statementCounts, type StatementTiming } from '../support/database-session.js';
import { resolveExternalTarget, runSchema } from '../support/database-target.js';
import { createDatabaseRun } from '../support/external-run.js';
import {
  type BenchReport, CONCURRENT_LIMIT_MS, type LatencyProbe, nMax, problemCodeOf, type SubtransactionProbe, type RunRecord, SINGLE_LIMIT_MS, summarize, type Summary,
  topStatements, writeReport,
} from './report.js';
import { addDevice, analyzePlanner, type BenchDevice, cloneAccount, deleteAccount, maintain, seedTemplate, snapshotAccount, tableSizes } from './seed.js';
import { type Json, ROW_HEAVY_WORKLOADS, WORKLOADS, type Workload, type WorkloadContext } from './workloads.js';

const PUSH = '/v1/sync/push';
const STOP_MS = 25_000;
const CLIENT_TIMEOUT_MS = 90_000;
/** How long to wait for the server's last log line of an aborted push before the rollback check. */
const SETTLE_MS = 75_000;
const LADDER = [100, 500, 1000, 2500, 5000, 10_000];
const CONCURRENT_WORKLOADS = ['W3', 'W7'];
/** How many data statement shapes DAYFLOW_BENCH_EXPLAIN explains per run. */
const EXPLAIN_SHAPES = 10;
/**
 * D-173: the bench app lifts the push limits (test-only config, never from the environment), so
 * the ladder measures beyond MAX_CHANGES and no batch trips the work budget.
 */
const BENCH_LIMITS = { syncMaxChanges: SCHEMA_MAX_CHANGES, syncMaxBatchWork: 999_999_999 } as const;
const LIMITS_NOTE = `Limits lifted for measurement: the bench app runs with syncMaxChanges = ${BENCH_LIMITS.syncMaxChanges} ` +
  `(production MAX_CHANGES = ${MAX_CHANGES}) and syncMaxBatchWork = ${BENCH_LIMITS.syncMaxBatchWork} ` +
  `(production default ${DEFAULT_MAX_BATCH_WORK}), so sizes above ${MAX_CHANGES} are measured rather than answered 413.`;

function positive(name: string, fallback: number): number {
  const raw = process.env[name];
  if (raw === undefined || raw === '') return fallback;
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 1) throw new Error(`${name} must be a positive whole number.`);
  return value;
}

function settings() {
  const sizesRaw = process.env['DAYFLOW_BENCH_SIZES'];
  const ladder = sizesRaw ? sizesRaw.split(',').map((size) => Number(size.trim())) : LADDER;
  if (ladder.some((size) => !Number.isInteger(size) || size < 1)) throw new Error('DAYFLOW_BENCH_SIZES must list positive whole numbers.');
  const maxSize = positive('DAYFLOW_BENCH_MAX_SIZE', Number.MAX_SAFE_INTEGER);
  const only = process.env['DAYFLOW_BENCH_WORKLOADS'];
  // The row-heavy W12 and W13 (RH1) run only when named.
  const workloads = only
    ? [...WORKLOADS, ...ROW_HEAVY_WORKLOADS].filter((workload) => only.split(',').map((id) => id.trim()).includes(workload.id))
    : [...WORKLOADS];
  if (workloads.length === 0) throw new Error('DAYFLOW_BENCH_WORKLOADS selects no workload.');
  const via = process.env['DAYFLOW_BENCH_VIA'] || 'direct';
  if (via !== 'direct' && via !== 'proxy' && via !== 'both') throw new Error('DAYFLOW_BENCH_VIA must be direct, proxy or both.');
  const latencyRaw = process.env['DAYFLOW_BENCH_LATENCY'];
  const subRaw = process.env['DAYFLOW_BENCH_SUBXACT'] || '0,64,500';
  const subtransactions = subRaw === 'none' ? [] : subRaw.split(',').map((k) => Number(k.trim()));
  if (subtransactions.some((k) => !Number.isInteger(k) || k < 0 || k > 100_000)) throw new Error('DAYFLOW_BENCH_SUBXACT must list whole numbers from 0 to 100000, or be none.');
  const controlRaw = process.env['DAYFLOW_BENCH_CONTROL'] || 'W2:50';
  let control: { workload: Workload; size: number } | undefined;
  if (controlRaw !== 'none') {
    const [id, size] = controlRaw.split(':');
    const workload = WORKLOADS.find((candidate) => candidate.id === id);
    if (!workload || !Number.isInteger(Number(size)) || Number(size) < 1) throw new Error('DAYFLOW_BENCH_CONTROL must be <workload>:<size>, or none.');
    control = { workload, size: Number(size) };
  }
  return {
    statements: process.env['DAYFLOW_BENCH_STATEMENTS'] === '1' || process.env['DAYFLOW_BENCH_EXPLAIN'] === '1',
    explain: process.env['DAYFLOW_BENCH_EXPLAIN'] === '1',
    analyze: process.env['DAYFLOW_BENCH_ANALYZE'] !== '0',
    subtransactions,
    control,
    via: via as 'direct' | 'proxy' | 'both',
    latency: latencyRaw === '0' ? 0 : positive('DAYFLOW_BENCH_LATENCY', 200),
    sizes: ladder.filter((size) => size <= maxSize),
    runs: positive('DAYFLOW_BENCH_RUNS', 5),
    maxMinutes: positive('DAYFLOW_BENCH_MAX_MINUTES', 90),
    workloads,
    concurrency: process.env['DAYFLOW_BENCH_CONCURRENCY'] !== '0',
    out: process.env['DAYFLOW_BENCH_OUT'] || path.join(BACKEND_ROOT, 'dist-test', 'bench'),
  };
}

/** The server's push log lines by request ID (the harness sends X-Request-Id). */
function pushLog() {
  const finished = new Map<string, { durationMs?: number; workUnits?: number; maxOpUnits?: number; msg: string }>();
  let partial = '';
  const logger = createLogger('info', {
    write(chunk: string) {
      const text = partial + chunk;
      const lines = text.split('\n');
      partial = lines.pop() ?? '';
      for (const line of lines) {
        if (!line.includes('"requestId"')) continue;
        try {
          const record = JSON.parse(line) as {
            requestId?: unknown; durationMs?: unknown; workUnits?: unknown; maxOpUnits?: unknown; msg?: unknown; level?: unknown;
          };
          if (typeof record.requestId !== 'string') continue;
          const msg = String(record.msg);
          if (msg === 'Sync push' || msg.startsWith('Sync push waited') || record.level === 'error' || record.level === 'fatal') {
            finished.set(record.requestId, {
              msg, ...(typeof record.durationMs === 'number' && { durationMs: record.durationMs }),
              ...(typeof record.workUnits === 'number' && { workUnits: record.workUnits }),
              ...(typeof record.maxOpUnits === 'number' && { maxOpUnits: record.maxOpUnits }),
            });
          }
        } catch {
          // Not a JSON line: ignore.
        }
      }
    },
  });
  return { logger, finished };
}

/** Peak RSS and heapUsed of this process (app and load generator), sampled every 100 ms. */
function sampler() {
  let rss = 0;
  let heap = 0;
  const sample = (): void => {
    const usage = process.memoryUsage();
    rss = Math.max(rss, usage.rss);
    heap = Math.max(heap, usage.heapUsed);
  };
  sample();
  const timer = setInterval(sample, 100);
  return {
    stop(): { peakRssMb: number; peakHeapMb: number } {
      clearInterval(timer);
      sample();
      return { peakRssMb: rss / 1048576, peakHeapMb: heap / 1048576 };
    },
  };
}

function countChanges(changes: readonly Json[]): number {
  return changes.reduce((sum, change) => sum + (Array.isArray(change['changes']) ? change['changes'].length : 1), 0);
}

test('POST /v1/sync/push benchmark (external mode, dayflow_test)', { timeout: Infinity }, async () => {
  const config = settings();
  const run = createDatabaseRun(async () => resolveExternalTarget(BACKEND_ROOT));
  const schema = runSchema(run.runId, 'm');
  run.created.add(schema);
  const progress = (line: string): void => void process.stderr.write(`[bench] ${line}\n`);
  const startedAt = new Date();
  const deadline = startedAt.getTime() + config.maxMinutes * 60_000;

  try {
    await run.guarded(() => run.start())();
    await run.guarded(async () => {
      const { target, open } = run.ready();
      progress(`run schema ${schema}; migrating`);
      const deploy = await run.prismaAt(schema, ['migrate', 'deploy']);
      assert.equal(deploy.exitCode, 0, deploy.output);

      const sql = new Client({ connectionString: target.url, options: `-c search_path=${schema}` });
      sql.on('error', () => undefined);
      await sql.connect();
      run.onClose('close the seed connection', () => sql.end());

      progress('seeding the template and noise accounts');
      const template = await seedTemplate(sql);
      const noise = await cloneAccount(sql, schema, template);
      await maintain(sql, schema, false);
      const sizes: BenchReport['tableSizes'] = [{ label: 'seeded', bytes: await tableSizes(sql, schema) }];

      const upstream = new URL(target.url);
      const proxy = await startTcpProxy(upstream.hostname.replace(/^\[|\]$/g, ''), Number(upstream.port === '' ? 5432 : upstream.port),
        { timeStatements: config.statements, captureSamples: config.explain });
      run.onClose('close the proxy', () => proxy.close());
      const log = pushLog();
      // Two apps on the same run schema: one through the counting proxy, one connected directly.
      const startApp = async (via: 'direct' | 'proxy') => {
        const prisma = createRunClient(via === 'proxy' ? proxy.through(target.url) : target.url, schema);
        run.onClose(`disconnect Prisma (${via})`, () => prisma.$disconnect());
        // Production behaviour: no after-image cross-check (it re-reads every write). The push limits
        // are lifted (BENCH_LIMITS) so the ladder can measure beyond MAX_CHANGES.
        const module = await Test.createTestingModule({ imports: [AppModule.register(testConfig({ syncCheckAfterImages: false, ...BENCH_LIMITS }), log.logger)] })
          .overrideProvider(PRISMA_CLIENT).useValue(prisma)
          .compile();
        const app = module.createNestApplication<NestExpressApplication>({ bufferLogs: true });
        await configureApp(app);
        await app.listen(0, '127.0.0.1');
        run.onClose(`close the app (${via})`, () => app.close());
        return { prisma, base: (await app.getUrl()).replace('[::1]', '127.0.0.1') };
      };
      const apps = { proxy: await startApp('proxy'), direct: await startApp('direct') };
      const timedVia: 'direct' | 'proxy' = config.via === 'proxy' ? 'proxy' : 'direct';

      const latency: LatencyProbe[] = [];
      if (config.latency > 0) {
        progress(`latency probe: ${config.latency} × SELECT 1 per client and path`);
        for (const via of ['direct', 'proxy'] as const) {
          const client = new Client({ connectionString: via === 'proxy' ? proxy.through(target.url) : target.url, options: `-c search_path=${schema}` });
          client.on('error', () => undefined);
          await client.connect();
          try {
            const pgRound = async (count: number): Promise<number> => {
              const started = performance.now();
              await client.query('BEGIN');
              for (let index = 0; index < count; index++) await client.query('SELECT 1');
              await client.query('COMMIT');
              return performance.now() - started;
            };
            await pgRound(20);
            const pgMs = await pgRound(config.latency);
            latency.push({ client: 'pg', via, statements: config.latency + 2, totalMs: pgMs, perStatementMs: pgMs / (config.latency + 2) });
          } finally {
            await client.end();
          }
          const prisma = apps[via].prisma;
          const prismaRound = async (count: number): Promise<number> => {
            const started = performance.now();
            await prisma.$transaction(async (tx) => {
              for (let index = 0; index < count; index++) await tx.$queryRaw`SELECT 1`;
            }, { maxWait: 5_000, timeout: 120_000 });
            return performance.now() - started;
          };
          await prismaRound(20);
          const prismaMs = await prismaRound(config.latency);
          latency.push({ client: 'prisma', via, statements: config.latency + 2, totalMs: prismaMs, perStatementMs: prismaMs / (config.latency + 2) });
        }
        for (const probe of latency) progress(`latency ${probe.client} ${probe.via}: ${probe.perStatementMs.toFixed(3)} ms per statement`);
      }

      // Decision 002 §2: does per-statement cost grow with the number of subtransactions that wrote?
      const subtransactions: SubtransactionProbe[] = [];
      if (config.subtransactions.length > 0) {
        progress(`subtransaction probe: K = ${config.subtransactions.join(', ')}`);
        const [writer, reader] = [0, 1].map(() => new Client({ connectionString: target.url, options: `-c search_path=${schema}` }));
        for (const client of [writer, reader]) {
          if (!client) continue;
          client.on('error', () => undefined);
          await client.connect();
        }
        try {
          if (!writer || !reader) throw new Error('probe clients missing');
          await writer.query('CREATE TABLE bench_subxact_probe (id integer PRIMARY KEY, v integer NOT NULL)');
          await writer.query('INSERT INTO bench_subxact_probe SELECT k, 0 FROM generate_series(0, 999) k');
          await writer.query('VACUUM ANALYZE bench_subxact_probe');
          const mean = async (count: number, body: (index: number) => Promise<unknown>): Promise<number> => {
            const started = performance.now();
            for (let index = 0; index < count; index++) await body(index);
            return (performance.now() - started) / count;
          };
          for (const k of config.subtransactions) {
            await writer.query('BEGIN');
            const timings: number[] = [];
            for (let index = 0; index < k; index++) {
              const started = performance.now();
              await writer.query(`SAVEPOINT sp_${index}`);
              await writer.query('UPDATE bench_subxact_probe SET v = v + 1 WHERE id = $1', [index % 1000]);
              await writer.query(`RELEASE SAVEPOINT sp_${index}`);
              timings.push(performance.now() - started);
            }
            const average = (values: number[]): number => (values.length ? values.reduce((sum, value) => sum + value, 0) / values.length : 0);
            const pointMs = await mean(200, (index) => writer.query('SELECT v FROM bench_subxact_probe WHERE id = $1', [(index * 7) % 1000]));
            const scanMs = await mean(20, () => writer.query('SELECT count(*) FROM bench_subxact_probe WHERE v >= 0'));
            const otherScanMs = await mean(20, () => reader.query('SELECT count(*) FROM bench_subxact_probe WHERE v >= 0'));
            await writer.query('ROLLBACK');
            subtransactions.push({ k, firstMs: average(timings.slice(0, 64)), lastMs: average(timings.slice(-64)), pointMs, scanMs, otherScanMs });
            progress(`subtransactions K=${k}: point ${pointMs.toFixed(3)} ms, scan ${scanMs.toFixed(3)} ms, other ${otherScanMs.toFixed(3)} ms`);
            await writer.query('VACUUM bench_subxact_probe');
          }
          await writer.query('DROP TABLE bench_subxact_probe');
        } finally {
          await writer?.end();
          await reader?.end();
        }
      }

      const send = async (via: 'direct' | 'proxy', device: BenchDevice, cursor: number, changes: Json[], batchId: string, requestId: string) => {
        const base = apps[via].base;
        const body = JSON.stringify({ deviceId: device.installationId, batchId, cursor, changes });
        const started = performance.now();
        try {
          const response = await fetch(base + PUSH, {
            method: 'POST',
            headers: {
              authorization: `Bearer ${device.token}`, 'content-type': 'application/json', 'dayflow-sync-protocol': '1',
              'dayflow-data-generation': '1', 'idempotency-key': batchId, 'x-request-id': requestId,
            },
            body,
            signal: AbortSignal.timeout(CLIENT_TIMEOUT_MS),
          });
          const text = await response.text();
          return { status: response.status as RunRecord['status'], text, wallMs: performance.now() - started, requestBytes: Buffer.byteLength(body) };
        } catch (error) {
          const aborted = error instanceof Error && (error.name === 'TimeoutError' || error.name === 'AbortError');
          return { status: (aborted ? 'aborted' : 'error') as RunRecord['status'], text: '', wallMs: performance.now() - started, requestBytes: Buffer.byteLength(body) };
        }
      };

      interface Prepared {
        workload: Workload;
        size: number;
        account: string;
        device: BenchDevice;
        cursor: number;
        changes: Json[];
        batchId: string;
        before: Awaited<ReturnType<typeof snapshotAccount>>;
      }

      const prepare = async (workload: Workload, size: number): Promise<Prepared> => {
        const account = await cloneAccount(sql, schema, template);
        try {
          const device = await addDevice(sql, account);
          const context: WorkloadContext = {
            size, account, sql,
            push: async (changes, batchId) => {
              const cursor = Number((await snapshotAccount(sql, account)).lastRevision);
              const reply = await send('direct', device, cursor, changes, batchId, `bench-prep-${randomUUID()}`);
              return { status: reply.status, cursor, ...(reply.status !== 200 && { problemCode: problemCodeOf(reply.text) }) };
            },
          };
          const prepared = await workload.prepare?.(context);
          const built = workload.build(context, prepared);
          // The account is known to the statistics, as a production account is (see analyzePlanner).
          if (config.analyze) await analyzePlanner(sql);
          const before = await snapshotAccount(sql, account);
          return {
            workload, size, account, device, cursor: built.cursor ?? Number(before.lastRevision), changes: built.changes,
            batchId: built.batchId ?? `bench-${randomUUID()}`, before,
          };
        } catch (error) {
          await deleteAccount(sql, account);
          throw error;
        }
      };

      /** Measures one prepared push; the caller deletes the account. */
      const measure = async (job: Prepared, phase: RunRecord['phase'], parallel: number, via: 'direct' | 'proxy'): Promise<RunRecord> => {
        const requestId = `bench-${randomUUID()}`;
        const reply = await send(via, job.device, job.cursor, job.changes, job.batchId, requestId);
        const record: RunRecord = {
          workload: job.workload.id, size: job.size, changes: countChanges(job.changes), phase, via, parallel, status: reply.status,
          wallMs: reply.wallMs, requestBytes: reply.requestBytes, responseBytes: Buffer.byteLength(reply.text),
          statuses: {}, adjustments: 0, unexpected: [], peakRssMb: 0, peakHeapMb: 0,
        };
        if (reply.status === 200) {
          const results = (JSON.parse(reply.text) as { results: Json[] }).results;
          for (const result of results) {
            const status = String(result['status']);
            const key = `${'groupId' in result ? 'group ' : ''}${status}${typeof result['code'] === 'string' ? `/${result['code']}` : ''}`;
            record.statuses[key] = (record.statuses[key] ?? 0) + 1;
            if (Array.isArray(result['adjustments'])) record.adjustments += result['adjustments'].length;
            if (!job.workload.expected.includes(status) && !record.unexpected.includes(status)) record.unexpected.push(status);
          }
        } else if (reply.text !== '') {
          try {
            const problem = JSON.parse(reply.text) as { code?: unknown; reason?: unknown };
            if (typeof problem.code === 'string') record.problemCode = problem.code;
            if (typeof problem.reason === 'string') record.reason = problem.reason;
          } catch {
            // Not JSON.
          }
        }
        if (reply.status === 'aborted' || reply.status === 'error') {
          // The server may still be working on it: wait for its last log line first.
          const until = Date.now() + SETTLE_MS;
          while (!log.finished.has(requestId) && Date.now() < until) await new Promise((resolve) => setTimeout(resolve, 250));
        }
        const server = log.finished.get(requestId);
        if (server?.durationMs !== undefined) record.serverMs = server.durationMs;
        if (server?.workUnits !== undefined) record.workUnits = server.workUnits;
        if (server?.maxOpUnits !== undefined) record.maxOpUnits = server.maxOpUnits;
        log.finished.delete(requestId);
        if (reply.status === 503 || reply.status === 'aborted' || reply.status === 'error') {
          const after = await snapshotAccount(sql, job.account);
          const differences = [
            after.lastRevision !== job.before.lastRevision ? `last_revision ${job.before.lastRevision} → ${after.lastRevision}` : '',
            after.processed !== job.before.processed ? `sync_processed_ops ${job.before.processed} → ${after.processed}` : '',
            ...Object.keys(after.rows).filter((table) => after.rows[table] !== job.before.rows[table])
              .map((table) => `${table} ${job.before.rows[table]} → ${after.rows[table]}`),
          ].filter((difference) => difference !== '');
          record.rollbackOk = differences.length === 0;
          if (differences.length > 0) record.rollbackDetail = differences.join('; ');
        }
        return record;
      };

      /**
       * F002 H3: EXPLAIN (ANALYZE, BUFFERS) of the costliest data statements of the push just made,
       * with their captured SQL and parameters, each in a rolled-back transaction on the run schema.
       * A task DELETE is re-pointed at a live task of the account without children (the original
       * row is gone). Quoted literals are redacted from the plan text.
       */
      const explainTop = async (shapes: readonly StatementTiming[], account: string): Promise<NonNullable<RunRecord['explains']>> => {
        const explains: NonNullable<RunRecord['explains']> = [];
        for (const { shape } of shapes) {
          if (explains.length >= EXPLAIN_SHAPES || !/^(SELECT|UPDATE|DELETE|INSERT) /.test(shape) || shape.includes('sync_processed_ops') || shape.includes('account_sync') || shape.includes('sessions')) continue;
          const sample = proxy.sample(shape);
          if (!sample?.params) continue;
          const params = [...sample.params];
          if (/^DELETE FROM "tasks"/.test(shape) && params.length === 2) {
            const live = await sql.query<{ id: string }>(
              `SELECT t.id FROM tasks t WHERE t.account_id = $1::uuid
                 AND NOT EXISTS (SELECT 1 FROM task_checklist_items i WHERE i.account_id = t.account_id AND i.task_id = t.id)
                 AND NOT EXISTS (SELECT 1 FROM list_items l WHERE l.account_id = t.account_id AND l.linked_task_id = t.id) LIMIT 1`, [account]);
            if (live.rows[0]) params[1] = live.rows[0].id;
          }
          await sql.query('BEGIN');
          try {
            // Twice: the first shows cold planning (catalog and statistics lookups), the second the steady state.
            const explain = () => sql.query<{ 'QUERY PLAN': string }>(`EXPLAIN (ANALYZE, BUFFERS) ${sample.sql}`, params);
            const first = (await explain()).rows.map((row) => row['QUERY PLAN']).filter((line) => /^(Planning|Execution) Time/.test(line));
            const plan = await explain();
            explains.push({ shape, plan: [`first run: ${first.join(', ')}`, ...plan.rows.map((row) => row['QUERY PLAN'].replace(/'(?:[^']|'')*'/g, "'?'"))] });
          } catch (error) {
            explains.push({ shape, plan: [`EXPLAIN failed: ${error instanceof Error ? run.redact(error.message).replace(/'(?:[^']|'')*'/g, "'?'") : 'unknown'}`] });
          } finally {
            await sql.query('ROLLBACK');
          }
        }
        return explains;
      };

      const single = async (workload: Workload, size: number, phase: RunRecord['phase'], via: 'direct' | 'proxy'): Promise<RunRecord> => {
        const job = await prepare(workload, size);
        try {
          proxy.resetCounts();
          proxy.resetTimings();
          const memory = sampler();
          const record = await measure(job, phase, 1, via);
          Object.assign(record, memory.stop());
          const counts = via === 'proxy' ? statementCounts(proxy.counts()) : undefined;
          if (counts) Object.assign(record, counts);
          if (via === 'proxy' && config.statements) record.topStatements = topStatements(proxy.timings());
          if (via === 'proxy' && config.explain && phase !== 'warmup' && record.topStatements) {
            record.explains = await explainTop(record.topStatements, job.account);
          }
          return record;
        } finally {
          await deleteAccount(sql, job.account);
        }
      };

      const runs: RunRecord[] = [];
      const summaries: Summary[] = [];
      const stops: Record<string, string> = {};
      const notes: string[] = [LIMITS_NOTE];
      let truncated = false;
      const sizesRun: number[] = [];
      const timeUp = (): boolean => {
        if (Date.now() < deadline) return false;
        truncated = true;
        return true;
      };
      const describe = (record: RunRecord): string =>
        `${String(record.status)}${record.problemCode ? ` ${record.problemCode}` : ''} in ${Math.round(record.wallMs)} ms`;

      ladder: for (const size of config.sizes) {
        await open.session.assertHeld();
        let ran = false;
        for (const workload of config.workloads) {
          if (stops[workload.id] !== undefined) continue;
          if (timeUp()) break ladder;
          ran = true;
          if (config.control) {
            try {
              const reference = await single(config.control.workload, config.control.size, 'control', timedVia);
              runs.push(reference);
              progress(`control ${config.control.workload.id} size ${config.control.size}: ${describe(reference)}`);
            } catch (error) {
              notes.push(`A control push failed in the harness: ${run.redact(error instanceof Error ? error.message : String(error))}`);
            }
          }
          const measured: RunRecord[] = [];
          const counted: RunRecord[] = [];
          let stopped: string | undefined;
          try {
            const warm = await single(workload, size, 'warmup', timedVia);
            runs.push(warm);
            progress(`${workload.id} size ${size} warm-up: ${describe(warm)}`);
            if (warm.status !== 200 || warm.wallMs > STOP_MS) {
              stopped = `warm-up at ${size} ${warm.status !== 200 ? 'failed' : 'took over 25 s'} (${describe(warm)}); recorded as the one run`;
              measured.push(warm);
            } else {
              for (let index = 1; index <= config.runs; index++) {
                if (timeUp()) break;
                const record = await single(workload, size, 'measured', timedVia);
                runs.push(record);
                measured.push(record);
                progress(`${workload.id} size ${size} run ${index}/${config.runs}: ${describe(record)}`);
                if (record.status !== 200 || record.wallMs > STOP_MS) {
                  stopped = `run ${index} at ${size} ${record.status !== 200 ? 'failed' : 'took over 25 s'} (${describe(record)})`;
                  break;
                }
              }
              // Counts for direct timing: one proxied run (direct), or the timed runs repeated through the proxy (both).
              const extra = config.via === 'direct' ? 1 : config.via === 'both' ? config.runs : 0;
              for (let index = 1; index <= extra && !timeUp(); index++) {
                const record = await single(workload, size, config.via === 'both' ? 'proxied' : 'counts', 'proxy');
                runs.push(record);
                counted.push(record);
                progress(`${workload.id} size ${size} proxied ${index}/${extra}: ${describe(record)}${record.statements === undefined ? '' : `, ${record.statements} statements`}`);
                if (record.status !== 200 || record.wallMs > STOP_MS) break;
              }
            }
          } catch (error) {
            stopped = `harness error at ${size}: ${run.redact(error instanceof Error ? error.message : String(error))}`;
            progress(`${workload.id} size ${size}: ${stopped}`);
          }
          if (stopped !== undefined) stops[workload.id] = stopped;
          const summary = summarize(measured, stopped, counted);
          if (summary) summaries.push(summary);
        }
        if (!ran) break;
        sizesRun.push(size);
        await maintain(sql, schema, true);
        sizes.push({ label: `after ${size}`, bytes: await tableSizes(sql, schema) });
      }

      const workloadIds = config.workloads.map((workload) => workload.id);
      const limit = nMax(summaries, sizesRun, workloadIds);
      const concurrency: RunRecord[] = [];
      const concurrentSize = limit.size ?? sizesRun[0];
      if (config.concurrency && concurrentSize !== undefined) {
        if (limit.size === undefined) notes.push(`No ladder size met the ${SINGLE_LIMIT_MS / 1000} s rule; the concurrency run used the smallest size, ${concurrentSize}.`);
        const chosen = config.workloads.filter((workload) => CONCURRENT_WORKLOADS.includes(workload.id));
        for (const parallel of [2, 3, 4]) {
          for (const workload of chosen) {
            if (timeUp()) break;
            const jobs: Prepared[] = [];
            try {
              for (let index = 0; index < parallel; index++) jobs.push(await prepare(workload, concurrentSize));
              proxy.resetCounts();
              const memory = sampler();
              const records = await Promise.all(jobs.map((job) => measure(job, 'concurrency', parallel, timedVia)));
              const peaks = memory.stop();
              for (const record of records) Object.assign(record, peaks);
              concurrency.push(...records);
              progress(`concurrency ${workload.id} size ${concurrentSize} × ${parallel}: ${records.map(describe).join(', ')}`);
            } catch (error) {
              notes.push(`Concurrency ${workload.id} × ${parallel} failed in the harness: ${run.redact(error instanceof Error ? error.message : String(error))}`);
            } finally {
              for (const job of jobs) await deleteAccount(sql, job.account);
            }
          }
        }
      }

      await deleteAccount(sql, noise);
      sizes.push({ label: 'end', bytes: await tableSizes(sql, schema) });
      const cpus = os.cpus();
      const report: BenchReport = {
        runId: run.runId,
        startedAt: startedAt.toISOString(),
        finishedAt: new Date().toISOString(),
        environment: {
          serverVersion: open.session.token.serverVersion, schema, node: process.version, platform: `${process.platform} ${os.release()}`,
          cpu: cpus[0]?.model ?? 'unknown', cpus: cpus.length, memoryGb: Math.round(os.totalmem() / 1073741824),
        },
        settings: {
          sizes: config.sizes, warmups: 1, runs: config.runs, maxMinutes: config.maxMinutes, workloads: workloadIds,
          concurrency: config.concurrency, stopMs: STOP_MS, clientTimeoutMs: CLIENT_TIMEOUT_MS, via: config.via,
          analyze: config.analyze, control: config.control ? `${config.control.workload.id}:${config.control.size}` : 'none',
        },
        tableSizes: sizes,
        runs,
        summaries,
        stops,
        latency,
        subtransactions,
        nMax: {
          size: limit.size,
          rule: `N_max: the largest ladder size whose every workload's slowest measured run takes ≤ ${SINGLE_LIMIT_MS / 1000} s with no failure ` +
            `(plan 028 §A3), and whose 2–4-way concurrency run stays ≤ ${CONCURRENT_LIMIT_MS / 1000} s (see Concurrency).`,
          detail: limit.detail,
        },
        concurrency,
        truncated,
        notes,
      };
      const written = writeReport(report, config.out);
      progress(`report: ${written.markdown}`);
      progress(`raw: ${written.json}`);
      const failedRollback = [...runs, ...concurrency].filter((record) => record.rollbackOk === false);
      assert.deepEqual(failedRollback.map((record) => `${record.workload} ${record.size}: ${record.rollbackDetail ?? ''}`), [],
        'a push that answered 503 or was aborted committed something');
    })();
  } finally {
    await run.guarded(() => run.finish())();
  }
});
