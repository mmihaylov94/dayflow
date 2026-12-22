// Redaction (AC-BE4) and structured request logs with request IDs (AC-BE6).
import assert from 'node:assert/strict';
import { after, before, describe, test } from 'node:test';

import { Module } from '@nestjs/common';

import { AppModule } from '../../src/app.module.js';
import { LOGGED_REQUEST_HEADERS } from '../../src/common/http-logger.js';
import { maskSecrets, REDACTED, REDACTED_KEYS, stripQuery } from '../../src/common/logger.js';
import { memoryLogger, type MemoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { TestOnlyModule } from '../support/test-only.module.js';

describe('logger redaction', () => {
  test('redacts every listed key at the top level and one level deep', () => {
    const { logger, lines } = memoryLogger();
    const values = Object.fromEntries(REDACTED_KEYS.map((key) => [key, `value-of-${key}`]));
    logger.info({ ...values, nested: { ...values } }, 'keys');
    const [line] = lines();
    for (const key of REDACTED_KEYS) {
      assert.equal(line?.[key], REDACTED, key);
      assert.equal((line?.['nested'] as Record<string, unknown>)[key], REDACTED, `nested.${key}`);
    }
    assert.ok(!JSON.stringify(line).includes('value-of-'));
  });

  test('V3-07: planner values, intents and results are redacted at the top level and one level deep', () => {
    const syncKeys = ['values', 'fields', 'base', 'row', 'rows', 'current', 'chain', 'intent', 'server', 'conflicts', 'changes'];
    for (const key of syncKeys) assert.ok((REDACTED_KEYS as readonly string[]).includes(key), `${key} is not redacted`);
    const { logger, lines, text } = memoryLogger();
    const sample = { title: 'Private task title', notes: 'Private notes' };
    logger.info(
      Object.fromEntries([...syncKeys.map((key) => [key, sample]), ['batch', Object.fromEntries(syncKeys.map((key) => [key, [sample]]))]]),
      'push finished',
    );
    const [line] = lines();
    for (const key of syncKeys) {
      assert.equal(line?.[key], REDACTED, key);
      assert.equal((line?.['batch'] as Record<string, unknown>)[key], REDACTED, `batch.${key}`);
    }
    assert.ok(!text().includes('Private'), 'a planner value was logged');
  });

  test('masks e-mail addresses and PostgreSQL credentials anywhere in a line', () => {
    const { logger, text } = memoryLogger();
    logger.warn(
      { contact: 'alice.smith@example.com', err: new Error('connect postgresql://dayflow:s3cr3t@db.internal:5432/x failed') },
      'mail to bob@mail.example.org, url postgres://user:pw@host/db',
    );
    const output = text();
    for (const secret of ['alice.smith@', 'bob@', 's3cr3t', 'user:pw']) {
      assert.ok(!output.includes(secret), `the log line contains ${secret}`);
    }
    assert.match(output, /a\*\*\*@example\.com/);
    assert.match(output, /b\*\*\*@mail\.example\.org/);
    assert.match(output, /postgresql:\/\/\*\*\*@db\.internal:5432/);
  });

  test('masks a password containing a quote or a backslash, and the line stays valid JSON', () => {
    const { logger, lines, text } = memoryLogger();
    logger.info({ target: 'postgresql://dayflow:pa"ss-quote@db.internal/x' }, 'quote');
    logger.info({ target: 'postgresql://dayflow:pa\\ss-backslash@db.internal/x' }, 'backslash');
    logger.info("failed: postgres://u:it's\"both\\@db.internal/x");
    const output = text();
    for (const secret of ['ss-quote', 'ss-backslash', 'both', 'dayflow:pa', "it's"]) {
      assert.ok(!output.includes(secret), `the log contains ${secret}`);
    }
    const parsed = lines();
    assert.equal(parsed.length, 3);
    assert.equal(parsed[0]?.['target'], 'postgresql://***@db.internal/x');
    assert.equal(parsed[1]?.['target'], 'postgresql://***@db.internal/x');
    assert.equal(parsed[2]?.['msg'], 'failed: postgres://***@db.internal/x');
  });

  test('maskSecrets and stripQuery', () => {
    assert.equal(maskSecrets('postgresql://a:b@h/d and x@y.io'), 'postgresql://***@h/d and x***@y.io');
    assert.equal(maskSecrets('no secrets here'), 'no secrets here');
    assert.equal(stripQuery('/health/live?token=abc#frag'), '/health/live');
    assert.equal(stripQuery('/plain'), '/plain');
  });
});

describe('HTTP request logs', () => {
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

  test('every line is JSON; request lines carry requestId and hide headers, query and body', async () => {
    const response = await fetch(`${running.baseUrl}/health/live?token=query-secret&email=carol@example.com`, {
      headers: {
        authorization: 'Bearer header-secret',
        cookie: 'session=cookie-secret',
        'x-request-id': 'trace-me-1',
      },
    });
    assert.equal(response.status, 200);
    await response.text();

    const lines = memory.lines();
    assert.ok(lines.length > 0);
    const request = lines.find((line) => line['requestId'] === 'trace-me-1');
    assert.ok(request, 'no log line with the request ID');
    const req = request['req'] as { url: string; headers: Record<string, string> };
    assert.equal(req.url, '/health/live');
    assert.deepEqual(Object.keys(req.headers).filter((name) => !(LOGGED_REQUEST_HEADERS as readonly string[]).includes(name)), []);
    const output = memory.text();
    for (const secret of ['query-secret', 'carol', 'header-secret', 'cookie-secret', 'not-a-secret']) {
      assert.ok(!output.includes(secret), `the log contains ${secret}`);
    }
  });

  test('credential-bearing request headers never reach the log (allow-list)', async () => {
    const response = await fetch(`${running.baseUrl}/health/live`, {
      headers: {
        authorization: 'Bearer authorization-secret',
        cookie: 'session=cookie-secret',
        'proxy-authorization': 'Basic proxy-secret',
        'x-api-key': 'api-key-secret',
        'x-request-id': 'headers-1',
      },
    });
    await response.text();
    const line = memory.lines().find((candidate) => candidate['requestId'] === 'headers-1' && candidate['req'] !== undefined);
    assert.ok(line, 'no access log line');
    const logged = JSON.stringify(line).toLowerCase();
    for (const name of ['authorization', 'cookie', 'proxy-authorization', 'x-api-key']) {
      assert.ok(!logged.includes(name), `the access log line contains the header ${name}`);
    }
    const output = memory.text();
    for (const value of ['authorization-secret', 'cookie-secret', 'proxy-secret', 'api-key-secret']) {
      assert.ok(!output.includes(value), `the log contains ${value}`);
    }
  });

  test('a response set-cookie header is redacted in the access log', async () => {
    const response = await fetch(`${running.baseUrl}/v1/x/cookie`, { headers: { 'x-request-id': 'cookie-1' } });
    assert.match(response.headers.get('set-cookie') ?? '', /set-cookie-secret/);
    await response.text();
    const line = memory.lines().find((candidate) => candidate['requestId'] === 'cookie-1' && candidate['res'] !== undefined);
    assert.ok(line, 'no access log line');
    const res = line['res'] as { headers: Record<string, unknown> };
    assert.equal(res.headers['set-cookie'], REDACTED);
    assert.ok(!memory.text().includes('set-cookie-secret'), 'the cookie value was logged');
  });

  test('the readiness failure is logged as a warning without the database URL', async () => {
    const response = await fetch(`${running.baseUrl}/health/ready`);
    assert.equal(response.status, 503);
    await response.text();
    const warning = memory.lines().find((line) => line['msg'] === 'Readiness check failed: the database is unreachable.');
    assert.equal(warning?.['level'], 'warn');
    assert.ok(!memory.text().includes('127.0.0.1:1/'), 'the database URL was logged');
  });
});
