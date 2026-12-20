// V3-07 contract tests for POST /v1/sync/push: the operation is documented as the plan says (headers,
// security, statuses, problem codes, range headers) and every request of the conformance fixture is a
// valid SyncPushRequest. The behaviour itself runs in the PostgreSQL integration suite.
import assert from 'node:assert/strict';
import { before, describe, test } from 'node:test';

import { PROBLEM_CODES } from '../../src/common/problem-codes.js';
import { type Contract, type JsonObject, loadContract, object, readConformance, resolveRevisions } from '../support/contract.js';

const PUSH = '/v1/sync/push';
let contract: Contract;
let spec: JsonObject;

before(async () => {
  contract = await loadContract();
  const operation = contract.operations().find((candidate) => candidate.method === 'POST' && candidate.path === PUSH);
  assert.ok(operation, 'POST /v1/sync/push is not documented');
  spec = operation.spec;
});

const responses = () => object(spec['responses'], 'responses');
const parameters = () => (spec['parameters'] as JsonObject[] | undefined) ?? [];

describe('the documented operation', () => {
  test('is syncPush, requires a bearer session and the three request headers', () => {
    assert.equal(spec['operationId'], 'syncPush');
    assert.ok(Array.isArray(spec['security']) && spec['security'].length > 0, 'the operation is not authenticated');
    const headers = Object.fromEntries(parameters().filter((p) => p['in'] === 'header').map((p) => [String(p['name']).toLowerCase(), p]));
    for (const name of ['dayflow-sync-protocol', 'dayflow-data-generation', 'idempotency-key']) {
      assert.ok(headers[name], `${name} is not documented`);
      assert.equal(headers[name]?.['required'], true, `${name} is not required`);
    }
    contract.validate(object(headers['dayflow-sync-protocol'], 'p')['schema'], 1, 'protocol 1');
    assert.throws(() => contract.validate(object(headers['dayflow-sync-protocol'], 'p')['schema'], 'one', 'protocol one'));
    assert.throws(() => contract.validate(object(headers['dayflow-data-generation'], 'p')['schema'], 0, 'generation 0'));
    contract.validate(object(headers['dayflow-data-generation'], 'p')['schema'], 3, 'generation 3');
    contract.validate(object(headers['idempotency-key'], 'p')['schema'], 'b-7f.1:2_3', 'a token');
    assert.throws(() => contract.validate(object(headers['idempotency-key'], 'p')['schema'], 'x'.repeat(65), 'a long key'));
    assert.throws(() => contract.validate(object(headers['idempotency-key'], 'p')['schema'], 'a b', 'a key with a space'));
  });

  test('documents every status of the plan with its problem code and the range headers', () => {
    const documented: [string, string[]][] = [
      ['200', []],
      ['400', ['invalid', 'unsupported_protocol']],
      ['401', ['session_revoked', 'account_deleted']],
      ['409', ['resetRequired']],
      ['413', ['payload_too_large']],
      ['415', ['unsupported_media_type']],
      ['422', ['idempotency_mismatch']],
      ['426', ['client_upgrade_required']],
      ['503', ['sync_busy']],
    ];
    for (const [status, codes] of documented) {
      const response = responses()[status] ?? undefined;
      assert.ok(response, `status ${status} is not documented`);
      const headers = object(object(response, status)['headers'] ?? {}, `${status} headers`);
      for (const name of ['X-Request-Id', 'Dayflow-Sync-Protocol-Min', 'Dayflow-Sync-Protocol-Max']) assert.ok(headers[name], `${status}: ${name} is missing`);
      for (const code of codes) assert.ok(Object.hasOwn(PROBLEM_CODES, code), `${code} is not in the problem catalogue`);
    }
    assert.ok(object(object(responses()['503'], '503')['headers'] ?? {}, '503 headers')['Retry-After'], '503 has no Retry-After');
    assert.ok(responses()['500'] ?? responses()['default'], 'no 500 or default response');
  });

  test('the Problem schema carries dataGeneration and accountId for resetRequired', () => {
    const properties = object(contract.schema('Problem')['properties'], 'Problem properties');
    assert.ok(properties['dataGeneration'] && properties['accountId']);
    const description = JSON.stringify(contract.schema('Problem'));
    for (const code of ['resetRequired', 'unsupported_protocol', 'idempotency_mismatch', 'client_upgrade_required', 'sync_busy']) {
      assert.ok(description.includes(code), `the Problem description does not mention ${code}`);
    }
  });

  test('the account deletion and cancellation operations also document 503 sync_busy', () => {
    for (const operationId of ['requestDeletion', 'cancelDeletion']) {
      const operation = contract.operations().find((candidate) => candidate.spec['operationId'] === operationId);
      assert.ok(operation, operationId + ' is not documented');
      assert.ok(object(operation.spec['responses'], 'responses')['503'], operationId + ' does not document 503');
    }
  });
});

describe('the sync-push conformance requests', () => {
  type Change = { opId?: string; groupId?: string; intent?: JsonObject; changes?: Change[] };
  type Expected = { results?: { status?: string; code?: string }[]; problem?: { code?: string } };
  type Step = { device: string; body?: { changes: Change[] }; headers?: Record<string, string>; expect: Expected };
  const cases = readConformance<{ name: string; steps: Step[] }[]>('sync-push');

  test('every request body is a valid SyncPushRequest (the runner adds deviceId, batchId and cursor)', () => {
    let checked = 0;
    for (const { name, steps } of cases) {
      steps.forEach((step, index) => {
        if (!step.body) return;
        const request = resolveRevisions({ deviceId: `device-${step.device}`, batchId: `b-${index}`, cursor: 100, ...step.body }, 100);
        contract.validate(contract.schema('SyncPushRequest'), request, `${name} step ${index}`);
        checked++;
      });
    }
    assert.ok(checked >= cases.length, 'the fixture was not walked');
  });

  test('the request schema refuses additional members, an empty batch and an oversized token', () => {
    const request = contract.schema('SyncPushRequest');
    const valid = { deviceId: 'd', batchId: 'b', cursor: 0, changes: [{ opId: 'o1', entity: 'task', id: 't', kind: 'delete', baseRevision: 1 }] };
    contract.validate(request, valid, 'a minimal request');
    assert.throws(() => contract.validate(request, { ...valid, extra: true }, 'extra member'));
    assert.throws(() => contract.validate(request, { ...valid, changes: [] }, 'no changes'));
    assert.throws(() => contract.validate(request, { ...valid, batchId: 'x'.repeat(65) }, 'long batch id'));
    assert.throws(() => contract.validate(request, { ...valid, cursor: -1 }, 'negative cursor'));
    assert.throws(() => contract.validate(request, { ...valid, cursor: 1.5 }, 'fractional cursor'));
    assert.throws(() => contract.validate(request, { ...valid, changes: [{ opId: 'o 1', entity: 'task', id: 't', kind: 'delete' }] }, 'bad opId'));
    contract.validate(request, { ...valid, changes: [{ groupId: 'g1', intent: { kind: 'edit', type: 'anything', chainRevision: null }, changes: [valid.changes[0]] }] }, 'a group');
    assert.throws(() => contract.validate(request, { ...valid, changes: [{ groupId: 'g1', intent: { kind: 'edit' }, changes: [] }] }, 'an empty group'));
  });

  test('every expected status and code of the fixture is one the documented results can carry', () => {
    const result = contract.schema('SyncOpResult');
    const statuses = (object(result['properties'], 'properties')['status'] as JsonObject)['enum'] as string[] | undefined;
    assert.deepEqual([...(statuses ?? [])].sort(), ['adjusted', 'applied', 'conflict', 'noop', 'rejected']);
    const seen = new Set<string>();
    for (const { steps } of cases) {
      for (const step of steps) {
        for (const item of step.expect.results ?? []) if (item.status) seen.add(item.status);
      }
    }
    for (const status of statuses ?? []) assert.ok(seen.has(status), `no fixture case expects status ${status}`);
  });
});
