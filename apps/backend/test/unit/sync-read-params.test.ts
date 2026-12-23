// V3-08 plan §3: the query and header parameters of GET /v1/sync/changes and /v1/sync/snapshot.
// No database and no HTTP.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ProblemException } from '../../src/common/problem.js';
import {
  DEFAULT_PAGE, MAX_PAGE, parseAfter, parseChangesQuery, parseLimit, parseOptionalDataGeneration, parseRevisionParam, parseSnapshotQuery,
} from '../../src/sync/protocol.js';

const ID = '10000000-0000-4000-8000-000000000001';

function problem(run: () => unknown): { code: string; errors: readonly { field: string; code: string }[] } {
  try {
    run();
  } catch (error) {
    assert.ok(error instanceof ProblemException, 'expected a ProblemException');
    return { code: error.code, errors: error.errors ?? [] };
  }
  return assert.fail('accepted an invalid value');
}

test('parseRevisionParam accepts canonical integers up to 2^53-1 only', () => {
  assert.equal(parseRevisionParam('cursor', '0', true), 0n);
  assert.equal(parseRevisionParam('cursor', '9007199254740991', true), 9007199254740991n);
  assert.equal(parseRevisionParam('upTo', undefined), undefined);
  for (const raw of ['', '-1', '01', '1.5', '1e3', ' 1', '0x10', '9007199254740992', '99999999999999999999', ['1', '2'], 1]) {
    assert.deepEqual(problem(() => parseRevisionParam('cursor', raw, true)), { code: 'invalid', errors: [{ field: 'cursor', code: 'invalid' }] }, JSON.stringify(raw));
  }
  assert.deepEqual(problem(() => parseRevisionParam('cursor', undefined, true)), { code: 'invalid', errors: [{ field: 'cursor', code: 'required' }] });
});

test('parseLimit defaults to 500 and accepts 1..1000', () => {
  assert.equal(parseLimit(undefined), DEFAULT_PAGE);
  assert.equal(DEFAULT_PAGE, 500);
  assert.equal(MAX_PAGE, 1000);
  assert.equal(parseLimit('1'), 1);
  assert.equal(parseLimit('1000'), 1000);
  for (const raw of ['0', '1001', '-1', '1.5', 'abc', '', '01', ['1', '2']]) {
    assert.deepEqual(problem(() => parseLimit(raw)), { code: 'invalid', errors: [{ field: 'limit', code: 'invalid' }] }, JSON.stringify(raw));
  }
});

test('parseChangesQuery requires cursor, rejects upTo below cursor and ignores unknown parameters', () => {
  assert.deepEqual(parseChangesQuery({ cursor: '5' }), { cursor: 5n, limit: 500 });
  assert.deepEqual(parseChangesQuery({ cursor: '5', upTo: '5', limit: '2', extra: 'x' }), { cursor: 5n, upTo: 5n, limit: 2 });
  assert.deepEqual(problem(() => parseChangesQuery({})).errors, [{ field: 'cursor', code: 'required' }]);
  assert.deepEqual(problem(() => parseChangesQuery({ cursor: '5', upTo: '4' })).errors, [{ field: 'upTo', code: 'invalid' }]);
  assert.deepEqual(problem(() => parseChangesQuery({ cursor: '5', upTo: ['5', '6'] })).errors, [{ field: 'upTo', code: 'invalid' }]);
});

test('parseAfter splits at the first colon and checks the entity and the ID', () => {
  assert.equal(parseAfter(undefined), undefined);
  assert.deepEqual(parseAfter(`task:${ID}`), { entity: 'tasks', id: ID });
  assert.deepEqual(parseAfter(`category:${ID}`), { entity: 'categories', id: ID });
  assert.deepEqual(parseAfter('category:work_tasks'), { entity: 'categories', id: 'work_tasks' });
  for (const raw of ['', 'task', 'task:', ':x', `widget:${ID}`, `tasks:${ID}`, 'task:not-a-uuid', `task:${ID}:x`, 'task:work_tasks', ['a', 'b']]) {
    assert.deepEqual(problem(() => parseAfter(raw)), { code: 'invalid', errors: [{ field: 'after', code: 'invalid' }] }, JSON.stringify(raw));
  }
});

test('parseOptionalDataGeneration: absent is fine, present must be a positive integer', () => {
  assert.equal(parseOptionalDataGeneration(undefined), undefined);
  assert.equal(parseOptionalDataGeneration('3'), 3);
  for (const raw of ['0', 'x', '', '1.5', '-1']) {
    assert.equal(problem(() => parseOptionalDataGeneration(raw)).errors[0]?.field, 'Dayflow-Data-Generation', raw);
  }
});

test('parseSnapshotQuery: the generation header is optional on the first page and required with after', () => {
  assert.deepEqual(parseSnapshotQuery({}, undefined), { limit: 500 });
  assert.deepEqual(parseSnapshotQuery({ limit: '3' }, '2'), { limit: 3, dataGeneration: 2 });
  assert.deepEqual(parseSnapshotQuery({ after: `list:${ID}` }, '1'), { limit: 500, after: { entity: 'lists', id: ID }, dataGeneration: 1 });
  assert.deepEqual(problem(() => parseSnapshotQuery({ after: `list:${ID}` }, undefined)).errors, [{ field: 'Dayflow-Data-Generation', code: 'required' }]);
  assert.equal(problem(() => parseSnapshotQuery({}, 'x')).errors[0]?.field, 'Dayflow-Data-Generation');
  assert.equal(problem(() => parseSnapshotQuery({ after: 'nope' }, '1')).errors[0]?.field, 'after');
  assert.equal(problem(() => parseSnapshotQuery({ limit: '0' }, undefined)).errors[0]?.field, 'limit');
});
