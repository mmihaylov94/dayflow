// Header checks, envelope limits, the canonical request hash, idempotency expiry and wire formats of
// POST /v1/sync/push (plan §2.1, §2.9, §2.10, §4). No database and no HTTP.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ProblemException } from '../../src/common/problem.js';
import { canonicalJson, expired, requestHash } from '../../src/sync/idempotency.js';
import {
  checkEnvelope,
  checkProtocol,
  type Envelope,
  MAX_CHANGES,
  MAX_INTENT_BYTES,
  parseDataGeneration,
  SYNC_PROTOCOL,
  TOKEN,
} from '../../src/sync/protocol.js';
import { checkWireValue, ENTITY_WIRE, toEntity, toWireRow, toWireTombstone, WIRE_ENTITIES, wireColumns } from '../../src/sync/wire.js';

function problem(action: () => void): ProblemException {
  try {
    action();
  } catch (error) {
    assert.ok(error instanceof ProblemException, `expected a ProblemException, got ${String(error)}`);
    return error;
  }
  assert.fail('expected a ProblemException');
}

test('protocol 1 is the only supported version and the header is strictly parsed (AC-SY7)', () => {
  assert.deepEqual(SYNC_PROTOCOL, { min: 1, max: 1 });
  checkProtocol('1');
  assert.equal(problem(() => checkProtocol('0')).code, 'client_upgrade_required');
  assert.equal(problem(() => checkProtocol('-3')).code, 'client_upgrade_required');
  assert.equal(problem(() => checkProtocol('2')).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('999999999')).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('9999999999')).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('9'.repeat(40))).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('-9999999999')).code, 'client_upgrade_required');
  for (const bad of [undefined, '', 'one', '1.5', '1e0', '0x1', '1 2']) {
    assert.equal(problem(() => checkProtocol(bad)).code, 'invalid', String(bad));
  }
});

test('the data generation header must be an integer of at least 1', () => {
  assert.equal(parseDataGeneration('1'), 1);
  assert.equal(parseDataGeneration('42'), 42);
  for (const bad of [undefined, '0', '-1', 'x', '1.0']) assert.equal(problem(() => parseDataGeneration(bad)).code, 'invalid', String(bad));
});

const op = (opId: string) => ({ opId });
const body = (changes: Envelope['changes'], batchId = 'b1'): Envelope => ({ batchId, changes });

test('the Idempotency-Key must be a token equal to batchId', () => {
  checkEnvelope(body([op('o1')]), 'b1');
  for (const key of [undefined, '', 'b 1', 'b/1', 'x'.repeat(65)]) assert.equal(problem(() => checkEnvelope(body([op('o1')], String(key)), key)).code, 'invalid', String(key));
  assert.equal(problem(() => checkEnvelope(body([op('o1')]), 'other')).code, 'invalid');
  assert.match('a'.repeat(64), TOKEN);
  assert.doesNotMatch('a'.repeat(65), TOKEN);
  assert.match('A.b_c:d-1', TOKEN);
});

test('duplicate opIds and groupIds are refused, also across a group and its members', () => {
  const duplicateOps = problem(() => checkEnvelope(body([op('o1'), op('o1')]), 'b1'));
  assert.equal(duplicateOps.code, 'invalid');
  assert.equal(duplicateOps.errors?.[0]?.code, 'duplicate');
  assert.equal(problem(() => checkEnvelope(body([{ groupId: 'g1', intent: { kind: 'edit' }, changes: [op('o1')] }, op('o1')]), 'b1')).code, 'invalid');
  assert.equal(problem(() => checkEnvelope(body([{ groupId: 'g1', intent: { kind: 'edit' }, changes: [op('o1'), op('o1')] }]), 'b1')).code, 'invalid');
  assert.equal(
    problem(() => checkEnvelope(body([{ groupId: 'g1', intent: {}, changes: [op('o1')] }, { groupId: 'g1', intent: {}, changes: [op('o2')] }]), 'b1')).code,
    'invalid',
  );
});

test('the change limit counts group members and the intent limit counts serialized bytes', () => {
  const many = (count: number) => Array.from({ length: count }, (_, index) => op(`o${index}`));
  checkEnvelope(body(many(MAX_CHANGES)), 'b1');
  assert.equal(problem(() => checkEnvelope(body(many(MAX_CHANGES + 1)), 'b1')).errors?.[0]?.code, 'too_many');
  // Half as top-level ops, half as members: 10,001 in total is over the limit.
  const mixed: Envelope['changes'] = [...many(5_000), { groupId: 'g', intent: { kind: 'edit' }, changes: Array.from({ length: 5_001 }, (_, index) => op(`m${index}`)) }];
  assert.equal(problem(() => checkEnvelope(body(mixed), 'b1')).errors?.[0]?.code, 'too_many');

  const padded = (bytes: number) => ({ kind: 'edit', note: 'x'.repeat(bytes - JSON.stringify({ kind: 'edit', note: '' }).length) });
  assert.equal(Buffer.byteLength(JSON.stringify(padded(MAX_INTENT_BYTES))), MAX_INTENT_BYTES);
  checkEnvelope(body([{ groupId: 'g', intent: padded(MAX_INTENT_BYTES), changes: [op('o1')] }]), 'b1');
  assert.equal(problem(() => checkEnvelope(body([{ groupId: 'g', intent: padded(MAX_INTENT_BYTES + 1), changes: [op('o1')] }]), 'b1')).errors?.[0]?.code, 'too_large');
  // Multi-byte text counts in UTF-8 bytes, not characters.
  const wide = { kind: 'edit', note: 'я'.repeat(MAX_INTENT_BYTES / 2) };
  assert.equal(problem(() => checkEnvelope(body([{ groupId: 'g', intent: wide, changes: [op('o1')] }]), 'b1')).errors?.[0]?.code, 'too_large');
});

test('the canonical JSON sorts keys recursively and the hash ignores key order and whitespace (AC-SY3)', () => {
  assert.equal(canonicalJson({ b: 1, a: { d: [1, { z: 1, y: 2 }], c: null } }), '{"a":{"c":null,"d":[1,{"y":2,"z":1}]},"b":1}');
  const first = { deviceId: 'd', batchId: 'b', cursor: 5, changes: [{ opId: 'o1', fields: { title: { from: 'a', to: 'b' } } }] };
  const reordered = JSON.parse('{"changes":[{"fields":{"title":{"to":"b","from":"a"}},"opId":"o1"}],"cursor":5,"batchId":"b","deviceId":"d"}') as unknown;
  assert.deepEqual(requestHash(first), requestHash(reordered));
  assert.equal(requestHash(first).length, 32);
  // Array order, values and types are all part of the request.
  assert.notDeepEqual(requestHash({ a: [1, 2] }), requestHash({ a: [2, 1] }));
  assert.notDeepEqual(requestHash({ a: 1 }), requestHash({ a: '1' }));
  assert.notDeepEqual(requestHash({ a: null }), requestHash({}));
  assert.notDeepEqual(requestHash(first), requestHash({ ...first, cursor: 6 }));
});

test('a record is expired only past the retention period (exactly the boundary still replays)', () => {
  const day = 86_400_000;
  const created = new Date('2027-01-01T00:00:00.000Z');
  const at = (ms: number) => new Date(created.getTime() + ms);
  assert.equal(expired(created, at(180 * day), 180), false);
  assert.equal(expired(created, at(180 * day + 1), 180), true);
  assert.equal(expired(created, at(0), 180), false);
  assert.equal(expired(created, at(day + 1), 1), true);
  assert.equal(expired(created, at(day), 1), false);
});

test('wire entity names are the singular names, one-to-one with the planner tables', () => {
  assert.deepEqual(Object.keys(WIRE_ENTITIES).sort(), ['category', 'goal', 'list', 'list_item', 'series_checklist_item', 'task', 'task_checklist_item', 'task_series']);
  for (const [wire, entity] of Object.entries(WIRE_ENTITIES)) {
    assert.equal(toEntity(wire), entity);
    assert.equal(ENTITY_WIRE[entity], wire);
  }
  assert.equal(toEntity('tasks'), undefined);
  assert.equal(toEntity('widget'), undefined);
  assert.equal(toEntity('__proto__'), undefined);
  assert.equal(toEntity('constructor'), undefined);
});

test('wire value formats: dates, instants, wall-clock reminders, times and amounts (plan §2.9)', () => {
  const ok = (column: string, value: unknown, entity: Parameters<typeof checkWireValue>[0] = 'tasks') => assert.equal(checkWireValue(entity, column, value), undefined, `${column} ${String(value)}`);
  const bad = (column: string, value: unknown, entity: Parameters<typeof checkWireValue>[0] = 'tasks') =>
    assert.notEqual(checkWireValue(entity, column, value), undefined, `${column} ${String(value)}`);
  ok('due_date', '2027-01-04');
  for (const value of ['2027-1-4', '2027-02-30', '2027-01-04T00:00:00.000Z', '04.01.2027', 4]) bad('due_date', value);
  ok('completed_at', '2027-01-04T10:00:00.000Z');
  for (const value of ['2027-01-04T10:00:00Z', '2027-01-04T10:00:00.000+02:00', '2027-01-04T10:00', '2027-01-04 10:00:00.000Z', '2027-01-04T24:00:00.000Z']) bad('completed_at', value);
  ok('reminder_at', '2027-01-04T09:00');
  for (const value of ['2027-01-04T09:00Z', '2027-01-04T09:00:00', '2027-01-04T9:00', '2027-01-04T25:00']) bad('reminder_at', value);
  ok('planned_time', '09:30');
  for (const value of ['9:30', '24:00', '09:60', '09:30:00']) bad('planned_time', value);
  ok('target_hundredths', 1000, 'goals');
  bad('target_hundredths', 10.5, 'goals');
  bad('target_hundredths', '1000', 'goals');
  for (const column of ['title', 'completed_at', 'goal_id']) ok(column, null);
  assert.equal(checkWireValue('tasks', 'bogus', 'x'), 'unknown_field');
  assert.equal(checkWireValue('tasks', 'title', { nested: true }), 'invalid_type');
  assert.equal(checkWireValue('tasks', 'title', 'bad\0nul'), 'invalid_format');
  assert.equal(checkWireValue('tasks', 'title', '\ud800'), 'invalid_format');
});

test('error codes of a wire check never repeat the value', () => {
  const secret = 'private-notes-value';
  for (const column of ['due_date', 'completed_at', 'reminder_at', 'planned_time', 'target_hundredths']) {
    const code = checkWireValue(column === 'target_hundredths' ? 'goals' : 'tasks', column, secret);
    assert.ok(code === undefined || !code.includes(secret));
  }
});

test('a stored row is written to the wire with every captured and create-only column and no server metadata', () => {
  const stored = { id: 'c', created_at: '2027-01-01T22:15:00.000Z', name: 'Work', name_key: 'work', icon: 'work', color: 'plum', sort_key: 'A' };
  const wire = toWireRow({ entity: 'categories', id: 'c', revision: 7n, values: stored });
  assert.deepEqual(wire, {
    entity: 'category', id: 'c', revision: 7,
    values: { name: 'Work', icon: 'work', color: 'plum', sort_key: 'A', created_at: '2027-01-01T22:15:00.000Z' },
  });
  assert.deepEqual(Object.keys('values' in wire ? wire.values : {}).sort(), [...wireColumns('categories')].sort());
  assert.ok(!('name_key' in ('values' in wire ? wire.values : {})));
  assert.deepEqual(toWireTombstone({ entity: 'tasks', id: 't', reason: 'deleted', replaced_by: null, revision: 9n }), {
    entity: 'task', id: 't', revision: 9, deleted: true, reason: 'deleted',
  });
  assert.deepEqual(toWireTombstone({ entity: 'categories', id: 'a', reason: 'replaced', replaced_by: 'b', revision: 3n }), {
    entity: 'category', id: 'a', revision: 3, deleted: true, reason: 'replaced', replacedBy: 'b',
  });
});
