import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';

import { catalog } from '../../src/generated/planner-catalog.js';
import { evaluate, progressHundredths } from '../../src/planner/domain.js';
import type { Entity, Group, Row, State, Tombstone } from '../../src/planner/model.js';
import { between, compareOrder, validKey } from '../../src/planner/ordering.js';

function fixture<T>(file: string): T {
  const name = createRequire(import.meta.url).resolve(`@dayflow/contracts/conformance/${file}.json`);
  return JSON.parse(readFileSync(name, 'utf8')) as T;
}

type RowSet = Partial<Record<Entity, Row[]>>;
type Example = {
  area: string;
  name: string;
  before?: RowSet & { tombstones?: Tombstone[] };
  group: Group;
  expected:
    | { code: string; rule?: string }
    | {
        rows?: RowSet;
        absent?: Partial<Record<Entity, string[]>>;
        tombstones?: Tombstone[];
        adjustment?: string;
        progress?: { id: string; hundredths: number };
      };
};

const entities = Object.keys(catalog.entities) as Entity[];
const baseline = fixture<State>('baseline');
const cases = ['tasks', 'series', 'groups', 'references'].flatMap((file) => fixture<Example[]>(file));

test('each catalog rule has a rejection or adjustment example', () => {
  for (const rule of catalog.rules) {
    assert.ok(cases.some(({ area, expected }) => area === rule && (
      'code' in expected ? expected.rule === rule : expected.adjustment
    )), rule);
  }
  assert.equal(new Set(cases.map((c) => c.name)).size, cases.length);
});

// Each example starts independently. Its before rows patch the shared baseline by
// (entity, id), inserting rows with new ids. Tombstones replace the entire set.
function initialState(before: Example['before']): State {
  const state = structuredClone(baseline);
  for (const entity of entities) {
    for (const patch of before?.[entity] ?? []) {
      const current = state[entity].find((r) => r.id === patch.id);
      if (current) Object.assign(current, patch);
      else state[entity].push({ ...patch });
    }
  }
  state.tombstones = structuredClone(before?.tombstones ?? []);
  return state;
}

for (const { area, name, before, group, expected } of cases) {
  test(`${area} · ${name}`, () => {
    const state = initialState(before);
    const original = structuredClone({ state, group });
    const result = evaluate(state, group);
    assert.deepEqual({ state, group }, original, 'the evaluator must leave rows and intent untouched');
    if ('code' in expected) {
      assert.ok(!result.ok, 'expected a rejection');
      assert.equal(result.code, expected.code);
      assert.equal(result.rule, expected.rule);
      assert.deepEqual(result.current, state);
      assert.deepEqual(result.intent, group);
      return;
    }
    assert.ok(result.ok, result.ok ? undefined : `${result.code} ${result.rule ?? ''}`);
    const { after, adjustments } = result;
    for (const entity of entities) {
      for (const patch of expected.rows?.[entity] ?? []) {
        const matches = after[entity].filter((r) => r.id === patch.id);
        assert.equal(matches.length, 1, `${entity} ${patch.id}`);
        assert.partialDeepStrictEqual(matches[0], patch);
      }
      for (const id of expected.absent?.[entity] ?? []) {
        assert.ok(!after[entity].some((r) => r.id === id), `${entity} ${id} should be absent`);
      }
    }
    if (expected.tombstones) {
      assert.equal(after.tombstones.length, expected.tombstones.length);
      for (const tombstone of expected.tombstones) {
        const stored = after.tombstones.find((r) => r.id === tombstone.id && r.entity === tombstone.entity);
        assert.deepEqual(stored, tombstone);
      }
    }
    if (expected.adjustment) {
      assert.ok(adjustments.some((a) => a.code === expected.adjustment), expected.adjustment);
    }
    if (expected.progress) {
      const goal = after.goals.find((r) => r.id === expected.progress?.id);
      assert.ok(goal);
      assert.equal(progressHundredths(goal, after.tasks), expected.progress.hundredths);
    }
  });
}

type Bounds = { left: string | null; right: string | null };
const order = fixture<{
  rows: { id: string; sort_key: string }[];
  expected: string[];
  insertions: (Bounds & { key: string })[];
  repeated: { left: string; right: string; count: number };
  invalid: Bounds[];
}>('ordering');

test('P-78 · ASCII sort order with stable IDs for concurrent inserts', () => {
  for (const row of order.rows) {
    assert.ok(validKey(row.sort_key));
    assert.equal(compareOrder(row, row), 0);
  }
  for (const input of [order.rows, order.rows.toReversed()]) {
    assert.deepEqual(input.toSorted(compareOrder).map((r) => r.id), order.expected);
  }
});

test('P-78 · insertions, concurrent equal keys and inseparable intervals', () => {
  for (const { left, right, key } of order.insertions) {
    assert.equal(between(left, right), key);
    assert.ok(validKey(key));
    assert.ok((left === null || left < key) && (right === null || key < right));
  }
  for (const { left, right } of order.invalid) {
    assert.throws(() => between(left, right), RangeError);
  }
});

test('P-78 · repeated insertion adjacent to either fixed neighbor', () => {
  for (const keepLeft of [true, false]) {
    let { left, right } = order.repeated;
    for (let i = 0; i < order.repeated.count; i++) {
      const key = between(left, right);
      assert.ok(validKey(key) && left < key && key < right);
      if (keepLeft) right = key;
      else left = key;
    }
  }
});
