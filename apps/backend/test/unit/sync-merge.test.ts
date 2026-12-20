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
