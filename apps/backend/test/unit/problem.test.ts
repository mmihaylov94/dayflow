// Problem details (AC-BE5), request IDs (AC-BE6) and the /v1 prefix (AC-BE1).
import assert from 'node:assert/strict';
import { STATUS_CODES } from 'node:http';
import { after, before, describe, test } from 'node:test';

import { HttpException, Module } from '@nestjs/common';

import { AppModule } from '../../src/app.module.js';
import { problemFor, ProblemException } from '../../src/common/problem.js';
import { FRAMEWORK_STATUS_CODES, PROBLEM_CODES } from '../../src/common/problem-codes.js';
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
