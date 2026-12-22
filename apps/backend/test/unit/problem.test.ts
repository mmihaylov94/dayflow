// Problem details (AC-BE5), request IDs (AC-BE6) and the /v1 prefix (AC-BE1).
import assert from 'node:assert/strict';
import { type ServerResponse, STATUS_CODES } from 'node:http';
import { after, before, describe, test } from 'node:test';

import { type ArgumentsHost, HttpException, Module } from '@nestjs/common';

import { AppModule } from '../../src/app.module.js';
import { buildProblem, errorCodes, ProblemFilter, problemFor, ProblemException, sendProblem } from '../../src/common/problem.js';
import { FRAMEWORK_STATUS_CODES, PROBLEM_CODES } from '../../src/common/problem-codes.js';
import { Prisma } from '../../src/generated/prisma/client.js';
import { memoryLogger, type MemoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { TestOnlyModule } from '../support/test-only.module.js';

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

let running: RunningApp;
let memory: MemoryLogger;

before(async () => {
  memory = memoryLogger();
  @Module({ imports: [AppModule.register(testConfig(), memory.logger), TestOnlyModule] })
  class TestRootModule {}
  running = await startApp(TestRootModule);
});

after(async () => {
  await running.close();
});

async function problem(path: string, init?: RequestInit): Promise<{ status: number; type: string | null; id: string | null; body: Record<string, unknown> }> {
  const response = await fetch(`${running.baseUrl}${path}`, init);
  return {
    status: response.status,
    type: response.headers.get('content-type'),
    id: response.headers.get('x-request-id'),
    body: (await response.json()) as Record<string, unknown>,
  };
}

function assertProblem(result: Awaited<ReturnType<typeof problem>>, status: number, code: string): void {
  assert.equal(result.status, status);
  assert.equal(result.type, 'application/problem+json; charset=utf-8');
  assert.equal(result.body['type'], 'about:blank');
  assert.equal(result.body['title'], STATUS_CODES[status]);
  assert.equal(result.body['status'], status);
  assert.equal(result.body['code'], code);
  assert.equal(result.body['requestId'], result.id);
}

describe('the code catalogue', () => {
  test('every framework status maps to a catalogue code with that status', () => {
    for (const [status, code] of Object.entries(FRAMEWORK_STATUS_CODES)) {
      assert.equal(PROBLEM_CODES[code].status, Number(status));
    }
  });

  test('the framework table is total for the statuses Express, body-parser and Nest emit', () => {
    for (const status of [400, 404, 413, 415]) {
      const result = problemFor(new HttpException('framework', status), 'r');
      assert.equal(result.status, status, `status ${status}`);
      assert.notEqual(result.code, 'internal');
    }
    assert.equal(problemFor(new HttpException('other', 418), 'r').code, 'internal');
    assert.equal(problemFor(new Error('x'), 'r').status, 500);
  });

  test('a ProblemException takes its status from the catalogue', () => {
    assert.equal(new ProblemException('not_ready').getStatus(), 503);
    assert.equal(new ProblemException('invalid', 'd', []).errors, undefined);
  });
});

describe('V3-07 sync problems', () => {
  test('the new codes have their contract statuses', () => {
    const statuses: Record<string, number> = {
      unsupported_protocol: 400, resetRequired: 409, idempotency_mismatch: 422, client_upgrade_required: 426, sync_busy: 503,
    };
    for (const [code, status] of Object.entries(statuses)) {
      assert.equal(PROBLEM_CODES[code as keyof typeof PROBLEM_CODES].status, status, code);
    }
  });

  test('extensions reach the body; only the contract members are copied', () => {
    const accountId = '2d4e6f80-1a3c-4b5d-8e7f-9a0b1c2d3e4f';
    const extensions = { dataGeneration: 4, accountId, extra: 'never' } as { dataGeneration: number; accountId: string };
    const problem = problemFor(new ProblemException('resetRequired', undefined, undefined, { extensions }), 'r1');
    assert.deepEqual(problem, {
      type: 'about:blank', title: 'Conflict', status: 409, code: 'resetRequired', requestId: 'r1',
      detail: PROBLEM_CODES.resetRequired.detail, dataGeneration: 4, accountId,
    });
    assert.equal(buildProblem('invalid', 'r2').dataGeneration, undefined);
    assert.ok(!('accountId' in buildProblem('invalid', 'r2')));
  });

  test('headers of a ProblemException are kept for the response and written by sendProblem', () => {
    const exception = new ProblemException('sync_busy', undefined, undefined, { headers: { 'Retry-After': '5' } });
    assert.deepEqual(exception.headers, { 'Retry-After': '5' });
    assert.equal(exception.extensions, undefined);
    const written: Record<string, unknown> = {};
    let body = '';
    const response = {
      headersSent: false, statusCode: 0,
      setHeader(name: string, value: unknown) { written[name.toLowerCase()] = value; },
      end(text?: string) { body = text ?? ''; },
    };
    sendProblem(response as unknown as ServerResponse, problemFor(exception, 'r3'), exception.headers);
    assert.equal(response.statusCode, 503);
    assert.equal(written['retry-after'], '5');
    assert.equal(written['content-type'], 'application/problem+json; charset=utf-8');
    assert.equal(JSON.parse(body).code, 'sync_busy');
  });
});

describe('unexpected database errors in the 500 log (review m5)', () => {
  const SECRET = 'row-secret@example.test';

  function knownRequestError(code: string, sqlState: string): Error {
    const cause = { kind: 'postgres', code: sqlState, severity: 'ERROR', message: SECRET, originalCode: sqlState, originalMessage: SECRET };
    return new Prisma.PrismaClientKnownRequestError(`Invalid query: ${SECRET}`, {
      code, clientVersion: '7.10.1',
      meta: { driverAdapterError: Object.assign(new Error(SECRET), { name: 'DriverAdapterError', cause }), query: `SELECT '${SECRET}'` },
    });
  }

  function catchWith(filter: ProblemFilter, exception: unknown): number {
    const response = { headersSent: false, statusCode: 0, setHeader() {}, end() {} };
    const http = { getRequest: () => ({ id: 'db-1' }), getResponse: () => response };
    filter.catch(exception, { switchToHttp: () => http } as unknown as ArgumentsHost);
    return response.statusCode;
  }

  test('errorCodes reads the Prisma code and the SQLSTATE, and nothing else', () => {
    assert.deepEqual(errorCodes(knownRequestError('P2010', '40P01')), { prismaCode: 'P2010', sqlState: '40P01' });
    assert.deepEqual(errorCodes(new Prisma.PrismaClientKnownRequestError('timeout', { code: 'P2028', clientVersion: '7.10.1' })),
      { prismaCode: 'P2028' });
    assert.deepEqual(errorCodes(Object.assign(new Error(SECRET), { code: '53300', severity: 'FATAL' })), { sqlState: '53300' });
    assert.deepEqual(errorCodes(Object.assign(new Error('x'), { code: SECRET })), {});
    assert.deepEqual(errorCodes(new Error('plain')), {});
    assert.deepEqual(errorCodes('not an error'), {});
  });

  test('the filter logs the request ID, Prisma code and SQLSTATE, never the message, meta or query', () => {
    const log = memoryLogger();
    assert.equal(catchWith(new ProblemFilter(log.logger), knownRequestError('P2010', '40P01')), 500);
    const line = log.lines().find((entry) => entry['msg'] === 'Unhandled error');
    assert.ok(line, 'the error was not logged');
    assert.equal(line['requestId'], 'db-1');
    assert.equal(line['prismaCode'], 'P2010');
    assert.equal(line['sqlState'], '40P01');
    assert.ok(!log.text().includes(SECRET), 'the log leaks the message, meta or query');
  });

  test('a problem exception is not logged', () => {
    const log = memoryLogger();
    assert.equal(catchWith(new ProblemFilter(log.logger), new ProblemException('sync_busy')), 503);
    assert.equal(log.text(), '');
  });
});

describe('problem responses', () => {
  test('an unknown path inside /v1 is a 404 problem', async () => {
    assertProblem(await problem('/v1/does-not-exist'), 404, 'not_found');
  });

  test('an unknown path outside /v1 is a 404 problem too', async () => {
    assertProblem(await problem('/nope'), 404, 'not_found');
    assertProblem(await problem('/v1/health/live'), 404, 'not_found');
  });

  test('a method miss on a probe is a 404 problem', async () => {
    assertProblem(await problem('/health/live', { method: 'DELETE' }), 404, 'not_found');
  });

  test('malformed JSON is a 400 invalid problem without errors', async () => {
    const result = await problem('/v1/x/fields', { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{bad' });
    assertProblem(result, 400, 'invalid');
    assert.equal(result.body['errors'], undefined);
    assert.equal(result.body['detail'], PROBLEM_CODES.invalid.detail);
  });

  test('field errors are reported in errors[] (mechanism level, test-only controller)', async () => {
    const result = await problem('/v1/x/fields', { method: 'POST', headers: { 'content-type': 'application/json' }, body: '{}' });
    assertProblem(result, 400, 'invalid');
    assert.deepEqual(result.body['errors'], [
      { field: 'title', code: 'too_long' },
      { field: 'changes[2].fields.notes.to', code: 'required' },
    ]);
  });

  test('a bad percent-encoding in a path parameter is a 400 invalid problem', async () => {
    assertProblem(await problem('/v1/x/param/%FF'), 400, 'invalid');
  });

  test('an oversized body is a 413 problem', async () => {
    const body = JSON.stringify({ text: 'x'.repeat(200 * 1024) });
    assertProblem(await problem('/v1/x/fields', { method: 'POST', headers: { 'content-type': 'application/json' }, body }), 413, 'payload_too_large');
  });

  test('an unsupported charset is a 415 problem', async () => {
    const result = await problem('/v1/x/fields', {
      method: 'POST',
      headers: { 'content-type': 'application/json; charset=latin1' },
      body: '{}',
    });
    assertProblem(result, 415, 'unsupported_media_type');
  });

  test('an unexpected error is a 500 internal problem with a fixed detail, logged with the request ID', async () => {
    const result = await problem('/v1/x/boom', { headers: { 'x-request-id': 'boom-1' } });
    assertProblem(result, 500, 'internal');
    assert.equal(result.body['detail'], PROBLEM_CODES.internal.detail);
    assert.ok(!JSON.stringify(result.body).includes('internal detail'));
    const logged = memory.lines().find((line) => line['msg'] === 'Unhandled error' && line['requestId'] === 'boom-1');
    assert.ok(logged, 'the error was not logged with its request ID');
    assert.ok(!memory.text().includes('boom-secret'), 'the logged error leaks a credential');
  });

  test('readiness without a database is a 503 not_ready problem', async () => {
    const result = await problem('/health/ready');
    assertProblem(result, 503, 'not_ready');
    assert.equal(result.body['detail'], 'The database is unreachable.');
  });
});

describe('request IDs', () => {
  test('a well-formed incoming X-Request-Id is echoed and used', async () => {
    const response = await fetch(`${running.baseUrl}/health/live`, { headers: { 'x-request-id': 'Abc.123_:-z' } });
    assert.equal(response.headers.get('x-request-id'), 'Abc.123_:-z');
    await response.text();
  });

  for (const [label, value] of [
    ['too long', 'a'.repeat(129)],
    ['a space', 'has space'],
    ['a slash', 'a/b'],
    ['empty', ''],
  ] as const) {
    test(`an incoming ID with ${label} is replaced by a new UUID`, async () => {
      const result = await problem('/nope', { headers: { 'x-request-id': value } });
      assert.match(result.id ?? '', UUID);
      assert.equal(result.body['requestId'], result.id);
    });
  }

  test('a request without an ID gets a new UUID on success responses too', async () => {
    const response = await fetch(`${running.baseUrl}/health/live`);
    assert.match(response.headers.get('x-request-id') ?? '', UUID);
    await response.text();
  });
});

describe('the /v1 prefix (AC-BE1)', () => {
  test('a test-only controller is served at /v1/x and not at /x', async () => {
    const inside = await fetch(`${running.baseUrl}/v1/x`);
    assert.equal(inside.status, 200);
    assert.deepEqual(await inside.json(), { ok: true });
    assertProblem(await problem('/x'), 404, 'not_found');
  });

  test('the probes stay at the root', async () => {
    const live = await fetch(`${running.baseUrl}/health/live`);
    assert.equal(live.status, 200);
    assert.deepEqual(await live.json(), { status: 'ok' });
  });
});

// F002 J1: the 413 codes and the busy reason.
describe('sync size and busy problems', () => {
  test('batch_too_large and batch_too_complex are 413 and carry their extensions into the body', () => {
    assert.equal(PROBLEM_CODES.batch_too_large.status, 413);
    assert.equal(PROBLEM_CODES.batch_too_complex.status, 413);
    const large = problemFor(new ProblemException('batch_too_large', undefined, undefined, { extensions: { maxChanges: 10_000 } }), 'r1');
    assert.equal(large.status, 413);
    assert.equal(large.maxChanges, 10_000);
    const complex = problemFor(new ProblemException('batch_too_complex', undefined, undefined, { extensions: { processedChanges: 12 } }), 'r2');
    assert.equal(complex.processedChanges, 12);
    assert.equal(complex.maxChanges, undefined);
  });

  test('sync_busy carries reason busy or timeout and nothing else is copied', () => {
    for (const reason of ['busy', 'timeout'] as const) {
      const body = problemFor(new ProblemException('sync_busy', undefined, undefined, { extensions: { reason } }), 'r3');
      assert.equal(body.reason, reason);
      assert.equal(body.status, 503);
    }
    const plain = problemFor(new ProblemException('sync_busy'), 'r4');
    assert.equal('reason' in plain && plain.reason !== undefined, false);
  });
});
