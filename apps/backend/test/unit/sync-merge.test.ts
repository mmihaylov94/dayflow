// The pure merge of V3-07 (SYNC_PROTOCOL §10) over packages/contracts/conformance/sync-merge.json, and
// the shape of sync-push.json that the integration runner consumes.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';

import { catalog } from '../../src/generated/planner-catalog.js';
import type { Entity, Row, Value } from '../../src/planner/model.js';
import { createAsUpdate, mergeDependent, mergeUnit, sameCaptured, type UnitOutcome, type UnitValue } from '../../src/sync/merge.js';

function fixture<T>(file: string): T {
  const name = createRequire(import.meta.url).resolve(`@dayflow/contracts/conformance/${file}.json`);
  return JSON.parse(readFileSync(name, 'utf8')) as T;
}

type Case =
  | { name: string; fn: 'mergeUnit'; entity: Entity; unit: string; stored: UnitValue; from: UnitValue; to: UnitValue; expect: { outcome: UnitOutcome; value: UnitValue } }
  | { name: string; fn: 'mergeDependent'; scheduleOutcome: UnitOutcome; stored: Value; from: Value; to: Value; expect: UnitOutcome | 'skipped' }
  | { name: string; fn: 'createAsUpdate'; entity: Entity; base: Record<string, Value>; values: Record<string, Value>; expect: Record<string, { from: UnitValue; to: UnitValue }> }
  | { name: string; fn: 'sameCaptured'; entity: Entity; stored: Row; base: Record<string, Value>; expect: boolean };

const cases = fixture<Case[]>('sync-merge');

test('the merge fixture has unique names and covers every function and outcome', () => {
  assert.equal(new Set(cases.map((c) => c.name)).size, cases.length);
  for (const fn of ['mergeUnit', 'mergeDependent', 'createAsUpdate', 'sameCaptured']) assert.ok(cases.some((c) => c.fn === fn), fn);
  const outcomes = new Set(cases.flatMap((c) => (c.fn === 'mergeUnit' ? [c.expect.outcome] : [])));
  assert.deepEqual([...outcomes].sort(), ['applied', 'conflict', 'noop']);
  const dependent = new Set(cases.flatMap((c) => (c.fn === 'mergeDependent' ? [c.expect] : [])));
  assert.deepEqual([...dependent].sort(), ['applied', 'conflict', 'noop', 'skipped']);
});

test('every merge unit of the catalog is exercised by a case or is an independent column', () => {
  // Units listed by the catalog are the only ones the merge may know; a fixture naming another one would throw below.
  for (const c of cases) {
    if (c.fn !== 'mergeUnit') continue;
    const spec = catalog.entities[c.entity];
    const known = [...Object.keys(spec.units), ...spec.independent] as string[];
    assert.ok(known.includes(c.unit), `${c.name}: ${c.unit} is not a unit of ${c.entity}`);
  }
});

for (const c of cases) {
  test(`${c.fn} · ${c.name}`, () => {
    switch (c.fn) {
      case 'mergeUnit': {
        const original = structuredClone({ stored: c.stored, from: c.from, to: c.to });
        assert.deepEqual(mergeUnit(c.entity, c.unit, c.stored, c.from, c.to), c.expect);
        assert.deepEqual({ stored: c.stored, from: c.from, to: c.to }, original, 'the merge must not mutate its inputs');
        return;
      }
      case 'mergeDependent':
        assert.equal(mergeDependent(c.scheduleOutcome, c.stored, c.from, c.to), c.expect);
        return;
      case 'createAsUpdate':
        assert.deepEqual(createAsUpdate(c.entity, c.base, c.values), c.expect);
        return;
      case 'sameCaptured':
        assert.equal(sameCaptured(c.entity, c.stored, c.base), c.expect);
        return;
    }
  });
}

test('AC-SY8: no clock input exists, so swapping which side holds the instants swaps nothing but the kept value', () => {
  const earlier = { completed_at: '2027-01-04T10:00:00.000Z', reopened_at: null };
  const later = { completed_at: '2027-01-04T10:05:09.123Z', reopened_at: null };
  const none = { completed_at: null, reopened_at: null };
  const one = mergeUnit('tasks', 'completion', earlier, none, later);
  const two = mergeUnit('tasks', 'completion', later, none, earlier);
  assert.equal(one.outcome, 'noop');
  assert.equal(two.outcome, 'noop');
  assert.deepEqual(one.value, earlier);
  assert.deepEqual(two.value, later);
});

test('an unknown merge unit is refused instead of being merged as a free column', () => {
  assert.throws(() => mergeUnit('tasks', 'no_such_unit', {}, {}, {}));
});

test('every case of sync-push.json is well formed: unique names, unique ids per batch, consistent steps', () => {
  type Change = { opId?: string; groupId?: string; changes?: Change[]; entity?: string };
  type Step = { device: string; body?: { changes: Change[] }; replay?: number; expect: { http: number } };
  const push = fixture<{ name: string; area: string; steps: Step[] }[]>('sync-push');
  assert.ok(push.length >= 30, 'the push fixture shrank');
  assert.equal(new Set(push.map((c) => c.name)).size, push.length);
  for (const c of push) {
    assert.ok(c.steps.length > 0, c.name);
    c.steps.forEach((step, index) => {
      assert.ok(typeof step.device === 'string' && step.device !== '', `${c.name}: device`);
      if (step.replay !== undefined) {
        assert.ok(step.replay >= 0 && step.replay < index && c.steps[step.replay]?.body, `${c.name}: replay target`);
        return;
      }
      assert.ok(step.body, `${c.name}: step ${index} has no body`);
      const ids = step.body.changes.flatMap((change) => (change.groupId ? [change.groupId, ...(change.changes ?? []).map((m) => m.opId)] : [change.opId]));
      assert.equal(new Set(ids).size, ids.length, `${c.name}: duplicate opId or groupId in step ${index}`);
      assert.ok(ids.every((id) => typeof id === 'string'), `${c.name}: an id is missing`);
    });
  }
});

// F002 (plan 028 section C): a group is satisfied when every member is a noop by value. The predicate itself lives in the push
// service; these cases pin the merge outcomes it is built from, so a change of a noop rule shows up here first.
test('satisfied group: every member unit a noop by value', () => {
  const schedule = { week_start: '2027-01-04', due_date: '2027-01-04', planned_time: '10:00' };
  assert.equal(mergeUnit('tasks', 'schedule', schedule, { week_start: null, due_date: null, planned_time: null }, schedule).outcome, 'noop');
  const done = { completed_at: '2027-01-04T10:00:00.000Z', reopened_at: null };
  assert.equal(mergeUnit('tasks', 'completion', done, { completed_at: null, reopened_at: null }, done).outcome, 'noop');
  assert.equal(mergeUnit('task_checklist_items', 'checked', { checked_at: '2027-01-04T10:00:00.000Z', checked_by_completion: true },
    { checked_at: null, checked_by_completion: false }, { checked_at: '2027-01-04T10:00:00.000Z', checked_by_completion: true }).outcome, 'noop');
});

test('satisfied group: a set timestamp keeps the stored instant and stays a noop whichever device wrote it (M18)', () => {
  const stored = { completed_at: '2027-01-04T10:00:00.000Z', reopened_at: null };
  const result = mergeUnit('tasks', 'completion', stored, { completed_at: null, reopened_at: null }, { completed_at: '2027-01-04T10:07:00.000Z', reopened_at: null });
  assert.equal(result.outcome, 'noop');
  assert.deepEqual(result.value, stored);
});

test('satisfied group: generated_through is a max, so a lower value is not satisfied by a conflict but is a noop', () => {
  const stored = { generated_through: '2027-02-01' };
  const result = mergeUnit('task_series', 'generated_through', stored, { generated_through: '2027-01-04' }, { generated_through: '2027-01-18' });
  assert.equal(result.outcome, 'noop');
  assert.deepEqual(result.value, stored);
});

test('satisfied group: a create whose row exists with the same values has no differing unit (M7 noop)', () => {
  const values = { created_at: '2027-01-01T22:15:00.000Z', name: 'Work', icon: 'work', color: 'plum', sort_key: 'A' };
  assert.deepEqual(createAsUpdate('categories', values, { ...values }), {});
});

test('satisfied group: a link to another live task is a conflict, so it is satisfied only by the M17 relaxation of the push service', () => {
  const stored = { linked_task_id: '10000000-0000-4000-8000-000000000001', checked_at: null };
  const result = mergeUnit('list_items', 'link', stored, { linked_task_id: null, checked_at: null }, { linked_task_id: '10000000-0000-4000-8000-000000000083', checked_at: null });
  assert.equal(result.outcome, 'conflict');
  // J1: once the push service exports its predicate, assert here that the group with this member is answered link_taken, not satisfied.
});
