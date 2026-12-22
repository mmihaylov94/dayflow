// Results of the push benchmark: raw runs, per workload and size summaries (min, median and max
// only; no percentiles), the N_max rule of plan 028 §A3, and the JSON and markdown output. The
// output names the server version and the schema, never a URL, host or credential.
import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';

import type { StatementTiming } from '../support/database-session.js';

/** How many statement shapes a run keeps. */
export const TOP_STATEMENTS = 15;

/** The shapes with the most server time first, at most {@link TOP_STATEMENTS}. */
export function topStatements(timings: readonly StatementTiming[]): StatementTiming[] {
  return [...timings].sort((a, b) => b.totalMs - a.totalMs || a.shape.localeCompare(b.shape)).slice(0, TOP_STATEMENTS);
}

/** The problem `code` of an error reply, without the rest of the body; undefined when there is none. */
export function problemCodeOf(text: string): string | undefined {
  try {
    const code = (JSON.parse(text) as { code?: unknown } | null)?.code;
    return typeof code === 'string' ? code : undefined;
  } catch {
    return undefined;
  }
}

/** One push as measured by the harness. */
export interface RunRecord {
  workload: string;
  size: number;
  /** Changes in the batch, group members counted. */
  changes: number;
  /**
   * warmup and measured: the timed runs; counts: one extra run through the counting proxy whose
   * statements and round trips the summary reports when the timed runs went direct; proxied: the
   * timed runs repeated through the proxy to measure its overhead (DAYFLOW_BENCH_VIA=both);
   * control: the fixed control push run before every workload, to make machine noise visible.
   */
  phase: 'warmup' | 'measured' | 'counts' | 'proxied' | 'control' | 'concurrency';
  /** How the app reached PostgreSQL: directly, or through the counting TCP proxy. */
  via?: 'direct' | 'proxy';
  /** Concurrency level (1 outside the concurrency run). */
  parallel: number;
  status: number | 'aborted' | 'error';
  problemCode?: string;
  reason?: string;
  wallMs: number;
  serverMs?: number;
  /** From the server's push log (plan 028 §A3): the batch's work units and its costliest ordinary operation's. */
  workUnits?: number;
  maxOpUnits?: number;
  statements?: number;
  roundTrips?: number;
  requestBytes: number;
  responseBytes: number;
  statuses: Record<string, number>;
  adjustments: number;
  unexpected: string[];
  peakRssMb: number;
  peakHeapMb: number;
  /** Proxied runs with DAYFLOW_BENCH_STATEMENTS=1: the shapes with the most server time (SQL text only). */
  topStatements?: StatementTiming[];
  /** DAYFLOW_BENCH_EXPLAIN=1: plans of the costliest data statements (literals redacted). */
  explains?: { shape: string; plan: string[] }[];
  /** After a 503 or an abort: nothing committed (true), something committed (false). */
  rollbackOk?: boolean;
  rollbackDetail?: string;
}

export interface Summary {
  workload: string;
  size: number;
  changes: number;
  runs: number;
  failures: number;
  wall: { min: number; median: number; max: number };
  serverMedian?: number;
  /** The most work units of one measured run, and of one ordinary operation in any measured run. */
  workUnitsMax?: number;
  maxOpUnits?: number;
  statementsMedian?: number;
  roundTripsMedian?: number;
  requestBytes: number;
  responseBytesMedian: number;
  statuses: Record<string, number>;
  adjustments: number;
  unexpected: string[];
  peakRssMb: number;
  peakHeapMb: number;
  stopped?: string;
}

export interface BenchReport {
  runId: string;
  startedAt: string;
  finishedAt: string;
  environment: Record<string, unknown>;
  settings: Record<string, unknown>;
  tableSizes: { label: string; bytes: Record<string, number> }[];
  runs: RunRecord[];
  summaries: Summary[];
  /** Why each workload stopped climbing. */
  stops: Record<string, string>;
  nMax: { size: number | undefined; rule: string; detail: string };
  concurrency: RunRecord[];
  /** Per-statement latency probe (N sequential SELECT 1 in one transaction). */
  latency?: LatencyProbe[];
  /** Subtransaction probe (decision 002 §2). */
  subtransactions?: SubtransactionProbe[];
  truncated: boolean;
  notes: string[];
}

/**
 * One transaction with K × (SAVEPOINT, UPDATE one row, RELEASE) on a 1,000-row probe table, then
 * timed reads (pg, direct). `firstMs`/`lastMs`: mean per iteration of the first and last 64.
 */
export interface SubtransactionProbe {
  k: number;
  firstMs: number;
  lastMs: number;
  /** Mean of 200 point SELECTs by primary key in the same transaction. */
  pointMs: number;
  /** Mean of 20 `count(*)` scans of the probe table in the same transaction. */
  scanMs: number;
  /** Mean of 20 `count(*)` scans from a second connection while the transaction is open. */
  otherScanMs: number;
}

/** N sequential `SELECT 1` inside one transaction, by client and path. */
export interface LatencyProbe {
  client: 'pg' | 'prisma';
  via: 'direct' | 'proxy';
  statements: number;
  totalMs: number;
  perStatementMs: number;
}

/** Median wall time of the direct measured runs against the proxied runs of the same workload and size. */
export function proxyOverhead(runs: readonly RunRecord[]): { workload: string; size: number; direct: number; proxied: number; ratio: number }[] {
  const keys = [...new Set(runs.filter((run) => run.phase === 'proxied').map((run) => `${run.workload}|${run.size}`))];
  const rows = [];
  for (const key of keys) {
    const pick = (phase: RunRecord['phase']): number[] => runs
      .filter((run) => `${run.workload}|${run.size}` === key && run.phase === phase && run.status === 200)
      .map((run) => run.wallMs);
    const direct = pick('measured');
    const proxied = pick('proxied');
    if (direct.length === 0 || proxied.length === 0) continue;
    const [workload = '', size = '0'] = key.split('|');
    rows.push({ workload, size: Number(size), direct: median(direct), proxied: median(proxied), ratio: median(proxied) / median(direct) });
  }
  return rows;
}

export function median(values: readonly number[]): number {
  const sorted = [...values].sort((a, b) => a - b);
  if (sorted.length === 0) return Number.NaN;
  const middle = Math.floor(sorted.length / 2);
  return sorted.length % 2 === 1 ? (sorted[middle] ?? Number.NaN) : ((sorted[middle - 1] ?? 0) + (sorted[middle] ?? 0)) / 2;
}

function defined(values: readonly (number | undefined)[]): number[] {
  return values.filter((value): value is number => value !== undefined);
}

/**
 * The measured runs of one workload and size; undefined when there are none. When `counted` is
 * non-empty (timed runs went direct), the statement and round-trip medians come from it instead.
 */
export function summarize(runs: readonly RunRecord[], stopped?: string, counted: readonly RunRecord[] = []): Summary | undefined {
  const first = runs[0];
  if (!first) return undefined;
  const walls = runs.map((run) => run.wallMs);
  const optionalMedian = (values: readonly (number | undefined)[], of: number = runs.length): number | undefined => {
    const present = defined(values);
    return present.length === of && of > 0 ? median(present) : undefined;
  };
  const countSource = counted.length > 0 ? counted : runs;
  const last = runs[runs.length - 1] ?? first;
  const largest = (values: readonly (number | undefined)[]): number | undefined => {
    const present = defined(values);
    return present.length > 0 ? Math.max(...present) : undefined;
  };
  const workUnitsMax = largest(runs.map((run) => run.workUnits));
  const maxOpUnits = largest(runs.map((run) => run.maxOpUnits));
  return {
    workload: first.workload,
    size: first.size,
    changes: first.changes,
    runs: runs.length,
    failures: runs.filter((run) => run.status !== 200).length,
    wall: { min: Math.min(...walls), median: median(walls), max: Math.max(...walls) },
    serverMedian: optionalMedian(runs.map((run) => run.serverMs)),
    ...(workUnitsMax !== undefined && { workUnitsMax }),
    ...(maxOpUnits !== undefined && { maxOpUnits }),
    statementsMedian: optionalMedian(countSource.map((run) => run.statements), countSource.length),
    roundTripsMedian: optionalMedian(countSource.map((run) => run.roundTrips), countSource.length),
    requestBytes: first.requestBytes,
    responseBytesMedian: median(runs.map((run) => run.responseBytes)),
    statuses: last.statuses,
    adjustments: last.adjustments,
    unexpected: [...new Set(runs.flatMap((run) => run.unexpected))],
    peakRssMb: Math.max(...runs.map((run) => run.peakRssMb)),
    peakHeapMb: Math.max(...runs.map((run) => run.peakHeapMb)),
    ...(stopped !== undefined && { stopped }),
  };
}

/** Plan 028 §A3: the slowest measured run of every workload at the size stays within this. */
export const SINGLE_LIMIT_MS = 12_500;
/** Plan 028 §A3: every 2–4-way concurrent push stays within this. */
export const CONCURRENT_LIMIT_MS = 25_000;

/**
 * The largest ladder size at which every workload that ran has no failure and a slowest run
 * within {@link SINGLE_LIMIT_MS}, with every smaller size qualifying too. Workloads that stopped
 * climbing below a size count as failing that size.
 */
export function nMax(summaries: readonly Summary[], sizes: readonly number[], workloads: readonly string[]): { size: number | undefined; detail: string } {
  let best: number | undefined;
  for (const size of sizes) {
    const atSize = summaries.filter((summary) => summary.size === size);
    const missing = workloads.filter((workload) => !atSize.some((summary) => summary.workload === workload));
    const failing = atSize.filter((summary) => summary.failures > 0 || summary.wall.max > SINGLE_LIMIT_MS || summary.unexpected.length > 0);
    if (missing.length > 0 || failing.length > 0) {
      const why = [
        ...missing.map((workload) => `${workload} did not run`),
        ...failing.map((summary) => `${summary.workload} max ${Math.round(summary.wall.max)} ms, ${summary.failures} failure(s)` +
          (summary.unexpected.length > 0 ? `, unexpected ${summary.unexpected.join('/')}` : '')),
      ];
      return { size: best, detail: `size ${size} fails: ${why.join('; ')}` };
    }
    best = size;
  }
  return { size: best, detail: 'every ladder size that ran qualifies' };
}

const kb = (bytes: number): string => (bytes / 1024).toFixed(1);
const ms = (value: number | undefined): string => (value === undefined || Number.isNaN(value) ? 'n/a' : String(Math.round(value)));
const statuses = (counts: Record<string, number>): string =>
  Object.entries(counts).sort(([a], [b]) => a.localeCompare(b)).map(([status, count]) => `${status} ${count}`).join(', ');

export function markdown(report: BenchReport): string {
  const lines: string[] = [];
  const env = report.environment;
  lines.push(`# Sync push benchmark ${report.runId}`, '');
  lines.push(`- Started ${report.startedAt}, finished ${report.finishedAt}${report.truncated ? ' (stopped at the time cap)' : ''}.`);
  lines.push(`- Server: PostgreSQL ${String(env['serverVersion'])}; schema ${String(env['schema'])}; node ${String(env['node'])}; ${String(env['cpu'])} × ${String(env['cpus'])}; RAM ${String(env['memoryGb'])} GB.`);
  lines.push(`- Settings: ${Object.entries(report.settings).map(([key, value]) => `${key}=${JSON.stringify(value)}`).join(', ')}.`);
  lines.push('- The app runs in the harness process, so peak RSS and heap include the load generator. Statements = Query + Execute messages and round trips = Query + Sync messages, counted by the TCP proxy between the app and PostgreSQL.');
  if (report.settings['via'] !== 'proxy') {
    lines.push('- Timing method: the warm-up and measured runs connect the app to PostgreSQL directly; statements and round trips come from one separate run of the same workload and size through the counting proxy (phase "counts", or the "proxied" runs).');
  }
  for (const note of report.notes) lines.push(`- ${note}`);
  lines.push('', '## Ladder (measured runs)', '');
  lines.push('| Size | Workload | Changes | Runs | Wall min / median / max (ms) | Server median (ms) | Statements | Round trips | Request KiB | Response KiB | Statuses (last run) | Adj. | Peak RSS / heap (MiB) | Notes |');
  lines.push('|---:|---|---:|---:|---|---:|---:|---:|---:|---:|---|---:|---|---|');
  for (const s of report.summaries) {
    const notes = [
      s.failures > 0 ? `${s.failures} failed` : '',
      s.unexpected.length > 0 ? `unexpected: ${s.unexpected.join(', ')}` : '',
      s.stopped ?? '',
    ].filter((note) => note !== '').join('; ');
    lines.push(`| ${s.size} | ${s.workload} | ${s.changes} | ${s.runs} | ${ms(s.wall.min)} / ${ms(s.wall.median)} / ${ms(s.wall.max)} | ${ms(s.serverMedian)} | ` +
      `${ms(s.statementsMedian)} | ${ms(s.roundTripsMedian)} | ${kb(s.requestBytes)} | ${kb(s.responseBytesMedian)} | ${statuses(s.statuses)} | ${s.adjustments} | ` +
      `${s.peakRssMb.toFixed(0)} / ${s.peakHeapMb.toFixed(0)} | ${notes} |`);
  }
  const worked = report.summaries.filter((s) => s.workUnitsMax !== undefined);
  if (worked.length > 0) {
    lines.push('', '## Work units (plan 028 §A3; from the server log, measured runs)', '');
    lines.push('| Size | Workload | Changes | Batch units (max) | Units per change | Costliest ordinary operation |');
    lines.push('|---:|---|---:|---:|---:|---:|');
    for (const s of worked) {
      const units = s.workUnitsMax ?? 0;
      lines.push(`| ${s.size} | ${s.workload} | ${s.changes} | ${units} | ${s.changes > 0 ? (units / s.changes).toFixed(1) : 'n/a'} | ${s.maxOpUnits ?? 'n/a'} |`);
    }
  }
  const failed = report.runs.filter((run) => run.status !== 200);
  if (failed.length > 0) {
    lines.push('', '## Failed runs', '');
    lines.push('| Phase | Size | Workload | Answer | Wall (ms) | Nothing committed |');
    lines.push('|---|---:|---|---|---:|---|');
    for (const run of failed) {
      lines.push(`| ${run.phase} | ${run.size} | ${run.workload} | ${String(run.status)}${run.problemCode ? ` ${run.problemCode}` : ''}${run.reason ? ` (${run.reason})` : ''} | ` +
        `${ms(run.wallMs)} | ${run.rollbackOk === undefined ? 'not checked' : run.rollbackOk ? 'yes' : `NO: ${run.rollbackDetail ?? ''}`} |`);
    }
  }
  const overhead = proxyOverhead(report.runs);
  if (overhead.length > 0) {
    lines.push('', '## Proxy overhead (median wall, 200 runs only)', '');
    lines.push('| Workload | Size | Direct (ms) | Through the proxy (ms) | Ratio |');
    lines.push('|---|---:|---:|---:|---:|');
    for (const row of overhead) lines.push(`| ${row.workload} | ${row.size} | ${ms(row.direct)} | ${ms(row.proxied)} | ${row.ratio.toFixed(2)} |`);
  }
  if (report.latency && report.latency.length > 0) {
    lines.push('', '## Per-statement latency (sequential SELECT 1 in one transaction)', '');
    lines.push('| Client | Path | Statements | Total (ms) | Per statement (ms) |');
    lines.push('|---|---|---:|---:|---:|');
    for (const probe of report.latency) {
      lines.push(`| ${probe.client} | ${probe.via} | ${probe.statements} | ${probe.totalMs.toFixed(1)} | ${probe.perStatementMs.toFixed(3)} |`);
    }
  }
  if (report.subtransactions && report.subtransactions.length > 0) {
    lines.push('', '## Subtransactions (K × SAVEPOINT, UPDATE, RELEASE in one transaction, pg direct)', '');
    lines.push('| K | First 64 (ms/iter) | Last 64 (ms/iter) | Point SELECT (ms) | count(*) scan (ms) | Scan from another connection (ms) |');
    lines.push('|---:|---:|---:|---:|---:|---:|');
    const f = (value: number): string => value.toFixed(3);
    for (const p of report.subtransactions) lines.push(`| ${p.k} | ${f(p.firstMs)} | ${f(p.lastMs)} | ${f(p.pointMs)} | ${f(p.scanMs)} | ${f(p.otherScanMs)} |`);
  }
  const timed = report.runs.filter((run) => run.topStatements && run.topStatements.length > 0);
  if (timed.length > 0) {
    lines.push('', '## Top statements by server time (proxied runs; from the first Parse/Bind of a round trip to CommandComplete)', '');
    for (const run of timed) {
      const shapes = run.topStatements ?? [];
      const total = shapes.reduce((sum, timing) => sum + timing.totalMs, 0);
      lines.push(`### ${run.workload} at ${run.size} (${run.phase}, wall ${ms(run.wallMs)} ms, top ${shapes.length} shapes ${ms(total)} ms)`, '');
      lines.push('| Shape | Count | Total (ms) | Mean (ms) |');
      lines.push('|---|---:|---:|---:|');
      for (const timing of shapes) {
        lines.push(`| \`${timing.shape.replace(/\|/g, '\\|').replace(/`/g, "'")}\` | ${timing.count} | ${timing.totalMs.toFixed(1)} | ${(timing.totalMs / timing.count).toFixed(3)} |`);
      }
      lines.push('');
      for (const explain of run.explains ?? []) {
        lines.push(`EXPLAIN (ANALYZE, BUFFERS) of \`${explain.shape.replace(/`/g, "'")}\`:`, '', '```', ...explain.plan, '```', '');
      }
    }
  }
  const controls = report.runs.filter((run) => run.phase === 'control');
  if (controls.length > 0) {
    const walls = controls.map((run) => run.wallMs);
    lines.push('', '## Control push (interleaved before every workload)', '');
    lines.push(`- ${controls[0]?.workload ?? ''} at ${controls[0]?.size ?? ''}: ${controls.length} runs, min / median / max ${ms(Math.min(...walls))} / ${ms(median(walls))} / ${ms(Math.max(...walls))} ms.`);
    lines.push(`- In order: ${controls.map((run) => `${ms(run.wallMs)}${run.status === 200 ? '' : ` (${String(run.status)})`}`).join(', ')}.`);
  }
  lines.push('', '## N_max', '', `- ${report.nMax.rule}`, `- Result: ${report.nMax.size ?? 'none'} (${report.nMax.detail}).`);
  const stops = Object.entries(report.stops);
  if (stops.length > 0) lines.push('', '## Ladder stops', '', ...stops.map(([workload, why]) => `- ${workload}: ${why}`));
  if (report.concurrency.length > 0) {
    lines.push('', '## Concurrency', '');
    lines.push('| Workload | Size | Parallel | Wall per push (ms) | Server per push (ms) | Answers | Max ≤ 25 s |');
    lines.push('|---|---:|---:|---|---|---|---|');
    const keys = [...new Set(report.concurrency.map((run) => `${run.workload}|${run.size}|${run.parallel}`))];
    for (const key of keys) {
      const runs = report.concurrency.filter((run) => `${run.workload}|${run.size}|${run.parallel}` === key);
      const [workload = '', size = '', parallel = ''] = key.split('|');
      const max = Math.max(...runs.map((run) => run.wallMs));
      lines.push(`| ${workload} | ${size} | ${parallel} | ${runs.map((run) => ms(run.wallMs)).join(', ')} | ${runs.map((run) => ms(run.serverMs)).join(', ')} | ` +
        `${runs.map((run) => String(run.status)).join(', ')} | ${max <= CONCURRENT_LIMIT_MS ? 'yes' : 'no'} |`);
    }
  }
  if (report.tableSizes.length > 0) {
    lines.push('', '## Table sizes (pg_total_relation_size, MiB)', '');
    const tables = Object.keys(report.tableSizes[0]?.bytes ?? {}).filter((table) =>
      report.tableSizes.some((entry) => (entry.bytes[table] ?? 0) > 64 * 1024));
    lines.push(`| Point | ${tables.join(' | ')} | Total |`);
    lines.push(`|---|${tables.map(() => '---:').join('|')}|---:|`);
    for (const entry of report.tableSizes) {
      const total = Object.values(entry.bytes).reduce((sum, bytes) => sum + bytes, 0);
      lines.push(`| ${entry.label} | ${tables.map((table) => ((entry.bytes[table] ?? 0) / 1048576).toFixed(1)).join(' | ')} | ${(total / 1048576).toFixed(1)} |`);
    }
  }
  return `${lines.join('\n')}\n`;
}

/** Writes bench-<runId>.json and bench-<runId>.md; returns both paths. */
export function writeReport(report: BenchReport, directory: string): { json: string; markdown: string } {
  mkdirSync(directory, { recursive: true });
  const json = path.join(directory, `bench-${report.runId}.json`);
  const md = path.join(directory, `bench-${report.runId}.md`);
  writeFileSync(json, `${JSON.stringify(report, null, 2)}\n`);
  writeFileSync(md, markdown(report));
  return { json, markdown: md };
}
