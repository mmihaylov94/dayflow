// Contract tests in both directions (AC-MR5, backend part): every documented operation is served
// and answers only documented statuses, media types, bodies and headers, and every route the
// application registers is documented. The document comes from @dayflow/contracts.
import assert from 'node:assert/strict';
import { after, before, describe, test } from 'node:test';

import { Module } from '@nestjs/common';

import { AppModule } from '../../src/app.module.js';
import { memoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { type Contract, loadContract, object } from '../support/contract.js';
import { discoverRoutes } from '../support/routes.js';
import { TestOnlyModule } from '../support/test-only.module.js';

let contract: Contract;
let production: RunningApp;
let withTestRoutes: RunningApp;

before(async () => {
  contract = await loadContract();
  production = await startApp(AppModule.register(testConfig(), memoryLogger().logger));
  @Module({ imports: [AppModule.register(testConfig(), memoryLogger().logger), TestOnlyModule] })
  class TestRootModule {}
  withTestRoutes = await startApp(TestRootModule);
});

after(async () => {
  await production.close();
  await withTestRoutes.close();
});

describe('contract to application', () => {
  test('every documented operation is served and answers as documented (no database: ready is 503)', async () => {
    const operations = contract.operations();
    assert.ok(operations.length > 0, 'the contract documents no operation');
    for (const { method, path } of operations) {
      const response = await fetch(`${production.baseUrl}${path}`, { method });
      await contract.checkResponse(method, path, response);
    }
  });

  test('the 503 body agrees with its documented example in code, status and title', async () => {
    const operation = contract.operations().find((candidate) => candidate.path === '/health/ready');
    assert.ok(operation, '/health/ready is not documented');
    const responses = object(operation.spec['responses'], 'responses');
    const media = object(object(object(responses['503'], '503')['content'], 'content')['application/problem+json'], 'media');
    const example = object(object(Object.values(object(media['examples'], 'examples'))[0], 'example')['value'], 'value');

    const response = await fetch(`${production.baseUrl}/health/ready`);
    const body = object(await response.json(), 'body');
    for (const key of ['code', 'status', 'title']) assert.equal(body[key], example[key], key);
  });

  test('every problem the application emits matches the Problem schema and RequestId', async () => {
    const json = { 'content-type': 'application/json' };
    const cases: [string, RequestInit, number][] = [
      ['/nope', {}, 404],
      ['/v1/nope', {}, 404],
      ['/v1/x/boom', {}, 500],
      ['/v1/x/fields', { method: 'POST', headers: json, body: '{}' }, 400],
      ['/v1/x/fields', { method: 'POST', headers: json, body: '{bad' }, 400],
      ['/v1/x/fields', { method: 'POST', headers: json, body: JSON.stringify({ text: 'x'.repeat(200 * 1024) }) }, 413],
      ['/v1/x/fields', { method: 'POST', headers: { 'content-type': 'application/json; charset=latin1' }, body: '{}' }, 415],
    ];
    for (const [path, init, status] of cases) {
      const response = await fetch(`${withTestRoutes.baseUrl}${path}`, init);
      assert.equal(response.status, status, path);
      assert.equal(response.headers.get('content-type'), 'application/problem+json; charset=utf-8', path);
      contract.validate(contract.schema('RequestId'), response.headers.get('x-request-id'), `${path} X-Request-Id`);
      contract.validate(contract.schema('Problem'), await response.json(), `${path} problem (${status})`);
    }
  });

  test('the sync push problems that need no database match the contract, with the protocol range headers', async () => {
    const cases: [string, number][] = [['0', 426], ['2', 400], ['x', 400]];
    for (const [protocol, status] of cases) {
      const response = await fetch(`${production.baseUrl}/v1/sync/push`, {
        method: 'POST',
        headers: { 'content-type': 'application/json', 'dayflow-sync-protocol': protocol },
        body: '{}',
      });
      assert.equal(response.status, status, protocol);
      assert.equal(response.headers.get('dayflow-sync-protocol-min'), '1');
      assert.equal(response.headers.get('dayflow-sync-protocol-max'), '1');
      await contract.checkResponse('POST', '/v1/sync/push', response);
    }
  });
});

describe('application to contract', () => {
  test('every registered route is documented, and every documented operation is registered', () => {
    const routes = discoverRoutes(production.app).map(({ method, path }) => `${method} ${path}`).sort();
    const documented = contract.operations().map(({ method, path }) => `${method} ${path}`).sort();
    assert.deepEqual(routes, documented);
  });
});
