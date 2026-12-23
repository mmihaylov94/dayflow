// V3-08 contract tests for GET /v1/sync/changes and /v1/sync/snapshot: the operations are documented
// as the plan says, the responses carry the documented shapes, and every response the conformance
// fixture can expect is a status the operation documents. Behaviour runs in the integration suite.
import assert from 'node:assert/strict';
import { before, describe, test } from 'node:test';

import { type Contract, type JsonObject, loadContract, object, readConformance } from '../support/contract.js';

const ROUTES = { syncChanges: '/v1/sync/changes', syncSnapshot: '/v1/sync/snapshot' } as const;
let contract: Contract;
const specs = new Map<string, JsonObject>();

before(async () => {
  contract = await loadContract();
  for (const [id, path] of Object.entries(ROUTES)) {
    const operation = contract.operations().find((candidate) => candidate.method === 'GET' && candidate.path === path);
    assert.ok(operation, `GET ${path} is not documented`);
    assert.equal(operation.spec['operationId'], id);
    specs.set(id, operation.spec);
  }
});

const spec = (id: string) => specs.get(id) ?? assert.fail(id);
const statuses = (id: string) => Object.keys(object(spec(id)['responses'], 'responses')).sort();
const parameterNames = (id: string) =>
  (spec(id)['parameters'] as JsonObject[]).map((p) => `${String(p['in'])}:${String(p['name'])}`);

describe('the documented operations', () => {
  test('both require a bearer session and the protocol header; changes also requires the generation header', () => {
    for (const id of Object.keys(ROUTES)) {
      assert.ok(Array.isArray(spec(id)['security']) && (spec(id)['security'] as unknown[]).length > 0, `${id}: security`);
      assert.ok(parameterNames(id).includes('header:Dayflow-Sync-Protocol'), id);
    }
    assert.deepEqual(parameterNames('syncChanges').sort(), ['header:Dayflow-Data-Generation', 'header:Dayflow-Sync-Protocol', 'query:cursor', 'query:limit', 'query:upTo']);
    assert.deepEqual(parameterNames('syncSnapshot').sort(), ['header:Dayflow-Data-Generation', 'header:Dayflow-Sync-Protocol', 'query:after', 'query:limit']);
  });

  test('both document 200, 400, 401, 409, 426, 503 and the default problem', () => {
    for (const id of Object.keys(ROUTES)) {
      assert.deepEqual(statuses(id), ['200', '400', '401', '409', '426', '503', 'default'], id);
    }
  });

  test('the snapshot generation header is optional and documents the first-page rule', () => {
    const header = (spec('syncSnapshot')['parameters'] as JsonObject[]).find((p) => p['name'] === 'Dayflow-Data-Generation');
    assert.ok(header);
    assert.notEqual(header['required'], true);
    assert.match(String(header['description']), /first page/i);
  });
});

describe('the response schemas', () => {
  const page = { accountId: '2d4e6f80-1a3c-4b5d-8e7f-9a0b1c2d3e4f', dataGeneration: 1, upTo: 5, changes: [], nextCursor: 5 };

  test('a pull response needs lastRevision exactly when hasMore is false', () => {
    const schema = contract.schema('SyncChangesResponse');
    contract.validate(schema, { ...page, hasMore: false, lastRevision: 5 }, 'final page');
    contract.validate(schema, { ...page, nextCursor: 3, hasMore: true }, 'middle page');
    assert.throws(() => contract.validate(schema, { ...page, hasMore: false }, 'final without lastRevision'));
    assert.throws(() => contract.validate(schema, { ...page, hasMore: true, lastRevision: 5 }, 'middle with lastRevision'));
    assert.throws(() => contract.validate(schema, { ...page, hasMore: false, lastRevision: 5, extra: 1 }, 'extra member'));
  });

  test('a snapshot response has rows, tombstones and hasMore; next is present exactly when hasMore is true', () => {
    const schema = contract.schema('SyncSnapshotResponse');
    const base = { accountId: page.accountId, dataGeneration: 1, rows: [], tombstones: [], hasMore: false };
    contract.validate(schema, base, 'empty');
    contract.validate(schema, { ...base, startRevision: 0 }, 'first page');
    contract.validate(schema, { ...base, hasMore: true, next: 'category:work_tasks' }, 'hasMore with next');
    assert.throws(() => contract.validate(schema, { ...base, hasMore: true }, 'hasMore without next'));
    assert.throws(() => contract.validate(schema, { ...base, next: 'category:work_tasks' }, 'next without hasMore'));
    assert.throws(() => contract.validate(schema, { accountId: page.accountId, dataGeneration: 1, hasMore: false }, 'missing rows'));
    assert.throws(() => contract.validate(schema, { ...base, extra: 1 }, 'extra member'));
  });

  test('a deleted tombstone entry is a SyncDeletedRow and a live row is a SyncLiveRow, not each other', () => {
    const live = { entity: 'task', id: '10000000-0000-4000-8000-000000000001', revision: 3, values: { title: 'x' } };
    const dead = { entity: 'task', id: '10000000-0000-4000-8000-000000000001', revision: 4, deleted: true, reason: 'deleted' };
    contract.validate(contract.schema('SyncLiveRow'), live, 'live');
    contract.validate(contract.schema('SyncDeletedRow'), dead, 'deleted');
    assert.throws(() => contract.validate(contract.schema('SyncLiveRow'), dead, 'deleted as live'));
    assert.throws(() => contract.validate(contract.schema('SyncDeletedRow'), live, 'live as deleted'));
  });
});

describe('the conformance fixture', () => {
  interface Step { pull?: unknown; snapshot?: unknown; expect?: { http?: number } }
  const cases = readConformance<{ name: string; steps: Step[] }[]>('sync-pull');

  test('every expected status of a pull or snapshot step is one the operation documents', () => {
    let checked = 0;
    for (const { name, steps } of cases) {
      steps.forEach((step, index) => {
        const id = step.pull ? 'syncChanges' : step.snapshot ? 'syncSnapshot' : undefined;
        if (!id) return;
        assert.ok(statuses(id).includes(String(step.expect?.http)), `${name} step ${index}: ${String(step.expect?.http)} is not documented for ${id}`);
        checked++;
      });
    }
    assert.ok(checked > 0);
  });
});
