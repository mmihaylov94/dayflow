// The push benchmark's pure parts (V3-07 F002): the TCP proxy's frontend message counter
// (statements = Q + E, round trips = Q + S; unavailable after TLS) and the report rules (median,
// summaries, N_max). No database is contacted.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { FrontendCounter, type ProtocolCounts, statementCounts, statementShape, StatementTimer, type StatementTiming } from '../support/database-session.js';
import { median, nMax, problemCodeOf, proxyOverhead, type RunRecord, SINGLE_LIMIT_MS, summarize, topStatements } from '../benchmark/report.js';
import { md5Uuid, mondayOf } from '../benchmark/seed.js';

const zero = (): ProtocolCounts => ({ query: 0, parse: 0, execute: 0, sync: 0, encrypted: 0 });

function startup(code = 196608): Buffer {
  const body = Buffer.from('user\0dayflow_test\0\0');
  const header = Buffer.alloc(8);
  header.writeInt32BE(8 + body.length, 0);
  header.writeInt32BE(code, 4);
  return Buffer.concat([header, body]);
}

function message(type: string, body = Buffer.alloc(0)): Buffer {
  const header = Buffer.alloc(5);
  header.write(type, 0, 'latin1');
  header.writeInt32BE(4 + body.length, 1);
  return Buffer.concat([header, body]);
}

function sslRequest(): Buffer {
  const request = Buffer.alloc(8);
  request.writeInt32BE(8, 0);
  request.writeInt32BE(80877103, 4);
  return request;
}

const extended = (): Buffer => Buffer.concat([
  message('P', Buffer.from('\0SELECT 1\0\0\0')), message('B', Buffer.alloc(10)), message('D', Buffer.from('P\0')),
  message('E', Buffer.from('\0\0\0\0\0')), message('S'),
]);

test('the proxy counter reads startup, simple and extended protocol messages', () => {
  const counts = zero();
  const counter = new FrontendCounter(counts);
  counter.frontend(Buffer.concat([startup(), message('p', Buffer.from('secret\0')), message('Q', Buffer.from('BEGIN\0')), extended(), message('X')]));
  assert.deepEqual(counts, { query: 1, parse: 1, execute: 1, sync: 1, encrypted: 0 });
  assert.deepEqual(statementCounts(counts), { statements: 2, roundTrips: 2 });
});

test('the proxy counter is independent of how the stream is split into chunks', () => {
  const stream = Buffer.concat([startup(), message('Q', Buffer.from('SELECT 1\0')), extended(), extended(), message('Q', Buffer.alloc(300))]);
  for (const size of [1, 2, 3, 5, 7, 64]) {
    const counts = zero();
    const counter = new FrontendCounter(counts);
    for (let offset = 0; offset < stream.length; offset += size) counter.frontend(stream.subarray(offset, offset + size));
    assert.deepEqual(counts, { query: 2, parse: 2, execute: 2, sync: 2, encrypted: 0 }, `chunks of ${size}`);
  }
});

test('a refused SSLRequest is followed by a readable startup; an accepted one makes counts unavailable', () => {
  const refused = zero();
  const plain = new FrontendCounter(refused);
  plain.frontend(sslRequest());
  plain.backend(Buffer.from('N'));
  plain.frontend(Buffer.concat([startup(), message('Q', Buffer.from('SELECT 1\0'))]));
  assert.deepEqual(statementCounts(refused), { statements: 1, roundTrips: 1 });

  const accepted = zero();
  const tls = new FrontendCounter(accepted);
  tls.frontend(sslRequest());
  tls.backend(Buffer.from('S'));
  tls.frontend(Buffer.from([0x16, 0x03, 0x01, 0x02, 0x00, 0x01, 0x00, 0x01, 0xfc, 0x03, 0x03]));
  assert.equal(accepted.encrypted, 1);
  assert.equal(accepted.query + accepted.execute, 0);
  assert.equal(statementCounts(accepted), undefined);
});

const cstr = (text: string) => Buffer.from(`${text}\0`);

test('statement shapes keep SQL structure only: literals, placeholder runs and savepoint names are generalised', () => {
  assert.equal(statementShape(`SELECT *  FROM "tasks"\n WHERE "id" IN ($1,$2, $3) AND x = 'secret' LIMIT 5`), `SELECT … FROM "tasks" WHERE "id" IN ($…) AND x = '?' LIMIT N`);
  assert.equal(statementShape('RELEASE SAVEPOINT sp_12'), 'RELEASE SAVEPOINT sp_N');
  assert.equal(statementShape('SELECT "s"."t"."a", "s"."t"."b" FROM "s"."t" WHERE ("s"."t"."account_id" = $1 AND "s"."t"."id" IN ($2))'),
    'SELECT … FROM "t" WHERE ("account_id" = $N AND "id" IN ($N))');
  assert.equal(statementShape('INSERT INTO "s"."t" ("a","b") VALUES ($1,$2)'), 'INSERT INTO "t" (…) VALUES ($…)');
  assert.ok(statementShape('x'.repeat(500)).length <= 160);
});

test('the statement timer attributes extended executes to their Parse text, times simple queries to ReadyForQuery and drops failed executes', () => {
  let clock = 0;
  const timings = new Map<string, StatementTiming>();
  const timer = new StatementTimer(timings, () => clock);
  timer.frontend(startup());
  timer.backend(Buffer.concat([message('R', Buffer.alloc(4)), message('Z', Buffer.from('I'))]));
  const round = (sql: string) => Buffer.concat([
    message('P', Buffer.concat([cstr(''), cstr(sql), Buffer.alloc(2)])), message('B', Buffer.concat([cstr(''), cstr(''), Buffer.alloc(6)])),
    message('D', Buffer.from('P\0')), message('E', Buffer.concat([cstr(''), Buffer.alloc(4)])), message('S'),
  ]);
  timer.frontend(round('SELECT v FROM t WHERE id = $1'));
  clock = 3;
  // Split across chunks on purpose.
  const reply = Buffer.concat([message('1'), message('2'), message('C', cstr('SELECT 1')), message('Z', Buffer.from('T'))]);
  timer.backend(reply.subarray(0, 4));
  timer.backend(reply.subarray(4));
  timer.frontend(message('Q', cstr('SAVEPOINT sp_7')));
  clock = 4;
  timer.backend(message('C', cstr('SAVEPOINT')));
  clock = 5;
  timer.backend(message('Z', Buffer.from('T')));
  timer.frontend(round('INSERT INTO t VALUES ($1)'));
  clock = 9;
  timer.backend(Buffer.concat([message('1'), message('2'), message('E', Buffer.from('SERROR\0\0')), message('Z', Buffer.from('E'))]));
  assert.deepEqual([...timings.values()], [
    { shape: 'SELECT … FROM t WHERE id = $N', count: 1, totalMs: 3 },
    { shape: 'SAVEPOINT sp_N', count: 1, totalMs: 2 },
  ]);
  assert.deepEqual(topStatements([{ shape: 'a', count: 1, totalMs: 1 }, { shape: 'b', count: 2, totalMs: 5 }]).map((t) => t.shape), ['b', 'a']);
});

function record(workload: string, size: number, wallMs: number, status: RunRecord['status'] = 200): RunRecord {
  return {
    workload, size, changes: size, phase: 'measured', parallel: 1, status, wallMs, requestBytes: 10, responseBytes: 20,
    statuses: { applied: size }, adjustments: 0, unexpected: [], peakRssMb: 100, peakHeapMb: 50, statements: size * 14, roundTrips: size * 12,
  };
}

test('median, min and max only; summaries count failures and keep optional medians only when every run has them', () => {
  assert.equal(median([3, 1, 2]), 2);
  assert.equal(median([4, 1, 3, 2]), 2.5);
  const summary = summarize([record('W1', 100, 30), record('W1', 100, 10), { ...record('W1', 100, 20), statements: undefined }]);
  assert.ok(summary);
  assert.deepEqual(summary.wall, { min: 10, median: 20, max: 30 });
  assert.equal(summary.statementsMedian, undefined);
  assert.equal(summary.roundTripsMedian, 1200);
  assert.equal(summary.failures, 0);
  assert.equal(summarize([]), undefined);
});

test('direct timing: statement and round-trip medians come from the separate proxied runs when given', () => {
  const direct = { ...record('W3', 100, 40), statements: undefined, roundTrips: undefined, via: 'direct' as const };
  const counts = { ...record('W3', 100, 90), phase: 'counts' as const, via: 'proxy' as const, statements: 900, roundTrips: 800 };
  const summary = summarize([direct, { ...direct, wallMs: 60 }], undefined, [counts]);
  assert.ok(summary);
  assert.deepEqual(summary.wall, { min: 40, median: 50, max: 60 });
  assert.equal(summary.statementsMedian, 900);
  assert.equal(summary.roundTripsMedian, 800);
  assert.equal(summarize([direct])?.statementsMedian, undefined);
});

test('work units: the summary keeps the largest batch and the costliest ordinary operation of the runs that logged them', () => {
  const summary = summarize([{ ...record('W1', 100, 10), workUnits: 2_000, maxOpUnits: 25 }, { ...record('W1', 100, 20), workUnits: 2_400, maxOpUnits: 31 }, record('W1', 100, 30)]);
  assert.equal(summary?.workUnitsMax, 2_400);
  assert.equal(summary?.maxOpUnits, 31);
  const none = summarize([record('W1', 100, 10)]);
  assert.ok(none && !('workUnitsMax' in none) && !('maxOpUnits' in none));
});

test('a failed prepare push reports the problem code only, never the body', () => {
  assert.equal(problemCodeOf(JSON.stringify({ type: 'about:blank', code: 'sync_busy', detail: 'private detail', reason: 'busy' })), 'sync_busy');
  assert.equal(problemCodeOf(''), undefined);
  assert.equal(problemCodeOf('not json'), undefined);
  assert.equal(problemCodeOf('null'), undefined);
  assert.equal(problemCodeOf(JSON.stringify({ code: 7 })), undefined);
});

test('proxy overhead compares median direct measured runs with the proxied runs of the same workload and size', () => {
  const runs: RunRecord[] = [
    record('W3', 100, 100), record('W3', 100, 300), { ...record('W3', 100, 900), status: 503 },
    { ...record('W3', 100, 250), phase: 'proxied' }, { ...record('W3', 100, 350), phase: 'proxied' },
    record('W2', 100, 100),
  ];
  assert.deepEqual(proxyOverhead(runs), [{ workload: 'W3', size: 100, direct: 200, proxied: 300, ratio: 1.5 }]);
});

test('N_max is the largest size before the first size where any workload fails, is too slow or did not run', () => {
  const ok = (workload: string, size: number, wall: number) => summarize([record(workload, size, wall)]);
  const summaries = [ok('W1', 100, 100), ok('W2', 100, 200), ok('W1', 500, 900), ok('W2', 500, SINGLE_LIMIT_MS), ok('W1', 1000, 2000), ok('W2', 1000, SINGLE_LIMIT_MS + 1)]
    .filter((summary) => summary !== undefined);
  assert.equal(nMax(summaries, [100, 500, 1000], ['W1', 'W2']).size, 500);
  assert.equal(nMax(summaries, [100, 500], ['W1', 'W2', 'W3']).size, undefined);
  const failed = summarize([record('W1', 100, 50, 503)]);
  assert.ok(failed);
  assert.equal(nMax([failed], [100], ['W1']).size, undefined);
});

test('template IDs match PostgreSQL md5(text)::uuid and weeks start on Monday', () => {
  assert.match(md5Uuid('task1'), /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/);
  assert.equal(md5Uuid(''), 'd41d8cd9-8f00-b204-e980-0998ecf8427e');
  assert.equal(mondayOf('2027-01-04'), '2027-01-04');
  assert.equal(mondayOf('2027-01-10'), '2027-01-04');
  assert.equal(mondayOf('2027-03-21'), '2027-03-15');
});
