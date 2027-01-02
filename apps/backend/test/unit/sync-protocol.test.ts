// Header checks, envelope limits, the canonical request hash, idempotency expiry and wire formats of
// POST /v1/sync/push (plan §2.1, §2.9, §2.10, §4). No database and no HTTP.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ProblemException } from '../../src/common/problem.js';
import { canonicalJson, expired, requestHash } from '../../src/sync/idempotency.js';
import {
  batchTooComplex,
  batchTooLarge,
  checkBatchSize,
  checkEnvelope,
  checkProtocol,
  countChanges,
  DEFAULT_MAX_BATCH_WORK,
  type Envelope,
  FIXED_OP_COST,
  type GroupLimits,
  MAX_CHANGES,
  MAX_GROUP_CHANGES,
  MAX_INTENT_BYTES,
  MAX_ORDINARY_ROWS,
  MIN_MAX_CHANGES,
  oversizedGroup,
  parseDataGeneration,
  SCHEMA_MAX_CHANGES,
  SYNC_PROTOCOL,
  TOKEN,
  WorkBudget,
  requireAccountProtocol,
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

test('protocols 1 and 2 are supported and the header is strictly parsed (AC-SY7, D-219)', () => {
  assert.deepEqual(SYNC_PROTOCOL, { min: 1, max: 2 });
  assert.equal(checkProtocol('1'), 1);
  assert.equal(checkProtocol(' 2 '), 2);
  assert.equal(problem(() => checkProtocol('0')).code, 'client_upgrade_required');
  assert.equal(problem(() => checkProtocol('-3')).code, 'client_upgrade_required');
  assert.equal(problem(() => checkProtocol('3')).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('999999999')).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('9999999999')).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('9'.repeat(40))).code, 'unsupported_protocol');
  assert.equal(problem(() => checkProtocol('-9999999999')).code, 'client_upgrade_required');
  for (const bad of [undefined, '', 'one', '1.5', '1e0', '0x1', '1 2']) {
    assert.equal(problem(() => checkProtocol(bad)).code, 'invalid', String(bad));
  }
});

test('D-219: a protocol below the account minimum needs an upgrade', () => {
  requireAccountProtocol(1, { minProtocol: 1 });
  requireAccountProtocol(2, { minProtocol: 1 });
  requireAccountProtocol(2, { minProtocol: 2 });
  assert.equal(problem(() => requireAccountProtocol(1, { minProtocol: 2 })).code, 'client_upgrade_required');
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

// Replaces 'the change limit counts group members and the intent limit counts serialized bytes' (F002 step 4): the envelope no longer
// answers 400 too_many / too_large; both limits are checked after the idempotency lookup (checkBatchSize, oversizedGroup).
test('the envelope no longer limits the number of changes or the intent size (F002 A4)', () => {
  const many = (count: number) => Array.from({ length: count }, (_, index) => op(`o${index}`));
  checkEnvelope(body(many(MAX_CHANGES + 1)), 'b1');
  const padded = (bytes: number) => ({ kind: 'edit', note: 'x'.repeat(bytes - JSON.stringify({ kind: 'edit', note: '' }).length) });
  checkEnvelope(body([{ groupId: 'g', intent: padded(MAX_INTENT_BYTES + 1), changes: [op('o1')] }]), 'b1');
});

test('the change limit counts group members after the lookup: max passes, max + 1 is batch_too_large (F002)', () => {
  const many = (count: number) => Array.from({ length: count }, (_, index) => op(`o${index}`));
  checkBatchSize(many(MAX_CHANGES));
  assert.equal(problem(() => checkBatchSize(many(MAX_CHANGES + 1))).code, 'batch_too_large');
  // Half as top-level ops, half as members: MAX_CHANGES + 1 in total is over the limit.
  const half = MAX_CHANGES / 2;
  const mixed: Envelope['changes'] = [...many(half), { groupId: 'g', intent: { kind: 'edit' }, changes: Array.from({ length: half + 1 }, (_, index) => op(`m${index}`)) }];
  assert.equal(problem(() => checkBatchSize(mixed)).code, 'batch_too_large');
});

test('the intent limit counts serialized UTF-8 bytes per group (F002)', () => {
  const padded = (bytes: number) => ({ kind: 'edit', note: 'x'.repeat(bytes - JSON.stringify({ kind: 'edit', note: '' }).length) });
  assert.equal(Buffer.byteLength(JSON.stringify(padded(MAX_INTENT_BYTES))), MAX_INTENT_BYTES);
  assert.equal(oversizedGroup({ intent: padded(MAX_INTENT_BYTES), changes: [op('o1')] }), undefined);
  assert.deepEqual(oversizedGroup({ intent: padded(MAX_INTENT_BYTES + 1), changes: [op('o1')] }), [{ field: 'intent', code: 'too_large' }]);
  const wide = { kind: 'edit', note: 'я'.repeat(MAX_INTENT_BYTES / 2) };
  assert.equal(oversizedGroup({ intent: wide, changes: [op('o1')] })?.[0]?.code, 'too_large');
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

// F002 J1 (plan 028 sections A3 and A4): limits checked after the idempotency lookup, and the work budget.
const ops = (count: number, prefix = 'o') => Array.from({ length: count }, (_, index) => op(`${prefix}${index}`));
const small: GroupLimits = { maxGroupChanges: 3, maxIntentBytes: 40 };

test('oversizedGroup names the field that is over its limit and nothing within the limits', () => {
  assert.equal(oversizedGroup({ intent: { kind: 'edit' }, changes: ops(3) }, small), undefined);
  assert.deepEqual(oversizedGroup({ intent: { kind: 'edit' }, changes: ops(4) }, small), [{ field: 'changes', code: 'too_large' }]);
  assert.deepEqual(oversizedGroup({ intent: { kind: 'edit', note: 'x'.repeat(60) }, changes: ops(1) }, small), [{ field: 'intent', code: 'too_large' }]);
  assert.deepEqual(oversizedGroup({ intent: { note: 'x'.repeat(60) }, changes: ops(4) }, small)?.map((e) => e.field), ['changes', 'intent']);
  assert.equal(oversizedGroup({ changes: ops(MAX_GROUP_CHANGES) }), undefined);
  assert.equal(oversizedGroup({}), undefined);
});

test('the intent limit counts UTF-8 bytes of the serialized intent', () => {
  const limits: GroupLimits = { maxGroupChanges: 10, maxIntentBytes: 25 };
  assert.equal(oversizedGroup({ intent: { n: 'я'.repeat(8) } }, limits), undefined);
  assert.equal(oversizedGroup({ intent: { n: 'я'.repeat(9) } }, limits)?.[0]?.field, 'intent');
});

test('countChanges counts top-level ops and group members and skips oversized groups', () => {
  const changes: Envelope['changes'] = [op('a'), { groupId: 'g1', intent: { kind: 'edit' }, changes: ops(3, 'm') }, { groupId: 'g2', intent: { kind: 'edit' }, changes: ops(4, 'n') }];
  assert.equal(countChanges(changes, small), 4);
  assert.equal(countChanges(changes), 8);
  assert.equal(countChanges([]), 0);
});

test('checkBatchSize accepts exactly the maximum and answers 413 batch_too_large with maxChanges above it', () => {
  checkBatchSize(ops(5), 5);
  const error = problem(() => checkBatchSize(ops(6), 5));
  assert.equal(error.code, 'batch_too_large');
  assert.deepEqual(error.extensions, { maxChanges: 5 });
  // An oversized group does not count: it is rejected on its own, not by the batch limit.
  checkBatchSize([...ops(5), { groupId: 'g', intent: { kind: 'edit' }, changes: ops(4, 'm') }], 5, small);
  // Without an explicit limit the default applies.
  assert.deepEqual(problem(() => checkBatchSize(ops(MAX_CHANGES + 1))).extensions, { maxChanges: MAX_CHANGES });
});

test('the final limits (D-173): 400 changes, 10,000 members per group, a budget of 40,000 units', () => {
  assert.equal(MAX_CHANGES, 400);
  // Floor guarantee (D-173 rule 9): never below 400 within protocol 1.
  assert.equal(MIN_MAX_CHANGES, 400);
  assert.ok(MAX_CHANGES >= MIN_MAX_CHANGES);
  assert.equal(MAX_GROUP_CHANGES, 10_000);
  assert.equal(FIXED_OP_COST, 10);
  assert.equal(MAX_ORDINARY_ROWS, 90);
  assert.equal(DEFAULT_MAX_BATCH_WORK, 40_000);
  // The schema's limit is never tightened within protocol 1; the server limits stay within it.
  assert.equal(SCHEMA_MAX_CHANGES, 10_000);
  assert.ok(MAX_CHANGES <= SCHEMA_MAX_CHANGES);
  assert.ok(MAX_GROUP_CHANGES <= SCHEMA_MAX_CHANGES);
});

test('single-change exemption (D-173): one top-level change is never batch_too_large', () => {
  const group = (count: number, groupId = 'g') => ({ groupId, intent: { kind: 'edit' }, changes: ops(count, `${groupId}m`) });
  // One group of MAX_CHANGES + 1 (401) and of MAX_GROUP_CHANGES (10,000) members passes.
  checkBatchSize([group(MAX_CHANGES + 1)]);
  checkBatchSize([group(MAX_GROUP_CHANGES)]);
  // So does one group over the group limit: it is answered per group instead.
  checkBatchSize([group(MAX_GROUP_CHANGES + 1)]);
  checkBatchSize([group(4)], 1, small);
  // One ordinary operation passes even against a limit of 0 (reachable only through the override).
  checkBatchSize([op('o1')], 0);
  // Two top-level changes totalling MAX_CHANGES + 1 (401) are over the limit.
  const two = problem(() => checkBatchSize([op('o1'), group(MAX_CHANGES)]));
  assert.equal(two.code, 'batch_too_large');
  assert.deepEqual(two.extensions, { maxChanges: MAX_CHANGES });
  assert.equal(problem(() => checkBatchSize([group(200, 'a'), group(201, 'b')])).code, 'batch_too_large');
  // Two changes within the limit pass.
  checkBatchSize([op('o1'), group(MAX_CHANGES - 1)]);
});

test('batch_too_large and batch_too_complex are 413 and processedChanges is at least 1', () => {
  assert.equal(batchTooLarge().getStatus(), 413);
  assert.equal(batchTooComplex(0).getStatus(), 413);
  assert.deepEqual(batchTooComplex(0).extensions, { processedChanges: 1 });
  assert.deepEqual(batchTooComplex(7).extensions, { processedChanges: 7 });
});

test('WorkBudget never refuses before MIN_MAX_CHANGES evaluated changes, however far over the budget (D-173 F1)', () => {
  const budget = new WorkBudget(1);
  budget.admit();
  budget.charge(1, 1_000_000);
  assert.equal(budget.changes, 1);
  assert.equal(budget.spent, FIXED_OP_COST + 1_000_000);
  // A non-group transaction of up to 400 entries always runs whole.
  for (let index = 1; index < MIN_MAX_CHANGES; index++) {
    budget.admit();
    budget.charge(1, 100);
  }
  assert.equal(budget.changes, MIN_MAX_CHANGES);
  // From 400 evaluated changes on, an exceeded budget refuses with processedChanges ≥ 400.
  const error = problem(() => budget.admit());
  assert.equal(error.code, 'batch_too_complex');
  assert.deepEqual(error.extensions, { processedChanges: MIN_MAX_CHANGES });
});

test('a first group larger than the floor is admitted, and the next change is refused when the budget is exceeded', () => {
  const budget = new WorkBudget(1_000);
  budget.admit();
  budget.charge(MAX_GROUP_CHANGES, 0);
  assert.equal(problem(() => budget.admit()).extensions?.processedChanges, MAX_GROUP_CHANGES);
});

test('WorkBudget charges members times the fixed cost plus rows and, past the floor, admits up to exactly the maximum', () => {
  const budget = new WorkBudget(FIXED_OP_COST * (MIN_MAX_CHANGES + 2) + 6);
  budget.admit();
  budget.charge(2, 4);
  assert.equal(budget.spent, FIXED_OP_COST * 2 + 4);
  for (let index = 2; index < MIN_MAX_CHANGES; index++) {
    budget.admit();
    budget.charge(1, 0);
  }
  budget.admit();
  budget.charge(1, 2);
  assert.equal(budget.changes, MIN_MAX_CHANGES + 1);
  // Exactly at the maximum is still within the budget; the next unit of work is over it.
  budget.admit();
  budget.charge(1, 0);
  assert.equal(budget.spent, FIXED_OP_COST * (MIN_MAX_CHANGES + 2) + 6);
  budget.admit();
  budget.charge(0, 1);
  assert.equal(problem(() => budget.admit()).extensions?.processedChanges, MIN_MAX_CHANGES + 2);
});

test('the budget invariant: the default budget admits a maximal batch of ordinary operations (028 A3)', () => {
  assert.ok(DEFAULT_MAX_BATCH_WORK >= MAX_CHANGES * (FIXED_OP_COST + MAX_ORDINARY_ROWS));
  const budget = new WorkBudget(DEFAULT_MAX_BATCH_WORK);
  for (let index = 0; index < MAX_CHANGES; index++) {
    budget.admit();
    budget.charge(1, MAX_ORDINARY_ROWS);
  }
  assert.equal(budget.changes, MAX_CHANGES);
});
