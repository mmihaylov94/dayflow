import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';

import { catalog } from '../../src/generated/planner-catalog.js';
import { evaluate, progressHundredths } from '../../src/planner/domain.js';
import { adjustment, ADJUSTMENT_FIELDS, type AdjustmentCode, type Entity, type Group, type Row, type State, type Tombstone } from '../../src/planner/model.js';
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
    for (const a of adjustments) {
      // Decision 9: every adjustment names the rewritten column and its final value in the evaluated state.
      assert.equal(a.field, ADJUSTMENT_FIELDS[a.code], `${a.code}: field`);
      const row = after[a.entity].find((r) => r.id === a.id);
      assert.ok(row, `${a.code}: the adjusted row is in the after state`);
      assert.equal(a.value, row[a.field] ?? null, `${a.code}: value`);
    }
    if (expected.progress) {
      const goal = after.goals.find((r) => r.id === expected.progress?.id);
      assert.ok(goal);
      assert.equal(progressHundredths(goal, after.tasks), expected.progress.hundredths);
    }
  });
}

// V3-07 (F7): sync compares untouched generated creates with generated_through from before its
// whole batch: a date for a series that existed then, null for one created in the batch.
test('V3-07 · a batch-level generation cutoff replaces the group-level one', () => {
  const example = cases.find((c) => c.name === 'Watermark precedes tombstone for untouched generated rows');
  assert.ok(example);
  const { group } = example;
  const create = group.changes[0];
  assert.ok(create?.generatedUntouched);
  const seriesId = String(create.values?.['series_id']);
  const occurrence = String(create.values?.['occurrence_date']);
  const state = initialState({});
  const series = state.task_series.find((r) => r.id === seriesId);
  assert.ok(series && typeof series.generated_through === 'string' && occurrence <= series.generated_through);
  const code = (result: ReturnType<typeof evaluate>) => (result.ok ? 'ok' : result.code);
  const asked: string[] = [];

  assert.equal(code(evaluate(state, group)), 'already_generated');
  assert.equal(code(evaluate(state, group, { generationCutoff: (id) => { asked.push(id); return undefined; } })), 'already_generated');
  assert.deepEqual(asked, [seriesId]);
  assert.notEqual(code(evaluate(state, group, { generationCutoff: () => null })), 'already_generated');
  const before = '2026-12-31';
  assert.ok(before < occurrence);
  assert.notEqual(code(evaluate(state, group, { generationCutoff: () => before })), 'already_generated');

  // A later batch-start value wins over an earlier value in the evaluated state.
  const earlier = structuredClone(state);
  const piece = earlier.task_series.find((r) => r.id === seriesId);
  assert.ok(piece);
  piece.generated_through = before;
  assert.notEqual(code(evaluate(earlier, group)), 'already_generated');
  assert.equal(code(evaluate(earlier, group, { generationCutoff: () => occurrence })), 'already_generated');
});

type Bounds = { left: string | null; right: string | null };
const order = fixture<{
  rows: { id: string; sort_key: string }[];
  expected: string[];
  insertions: (Bounds & { key: string })[];
  initial: { count: number; keys: string[] }[];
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

test('P-78 · initial keys come from bisection with the same insertion function', () => {
  const spread = (left: string | null, right: string | null, count: number): string[] => {
    if (count === 0) return [];
    const middle = Math.floor(count / 2);
    const key = between(left, right);
    return [...spread(left, key, middle), key, ...spread(key, right, count - middle - 1)];
  };
  assert.ok(order.initial.length > 0);
  for (const { count, keys } of order.initial) {
    assert.equal(keys.length, count);
    assert.deepEqual(spread(null, null, count), keys);
    assert.ok(keys.every((key, i) => validKey(key) && (keys[i - 1] ?? '') < key));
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

test('F002 · adjustment() names the rewritten column and the final value for every code', () => {
  const row = { id: 'r1', category_id: 'work_tasks', goal_id: null, linked_task_id: 't1', name: 'Work (2)' } as unknown as Row;
  const expected: Record<AdjustmentCode, { field: string; value: unknown }> = {
    category_replaced: { field: 'category_id', value: 'work_tasks' },
    goal_deleted: { field: 'goal_id', value: null },
    link_taken: { field: 'linked_task_id', value: 't1' },
    name_taken: { field: 'name', value: 'Work (2)' },
  };
  for (const code of Object.keys(expected) as AdjustmentCode[]) {
    assert.deepEqual(adjustment(code, 'tasks', row), { entity: 'tasks', id: 'r1', code, ...expected[code] });
  }
  // A missing column reads as null, the value a cleared link or goal has.
  assert.equal(adjustment('link_taken', 'list_items', { id: 'r2' } as unknown as Row).value, null);
});

// F002 decision 9 (M17): the adjustment's value is the link the item keeps, which is null when it had none.
test('F002 · link_taken names the kept link: null for an item that had none, its old link otherwise', () => {
  const id = (n: number) => `10000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
  const claim = (state: State) => evaluate(state, {
    kind: 'edit', changes: [{ entity: 'list_items', id: id(12), action: 'update', values: { linked_task_id: id(1), checked_at: null } }],
  } as unknown as Group);
  const base = initialState({ list_items: [{ id: id(11), linked_task_id: id(1), checked_at: null }] });
  const cleared = claim(base);
  assert.ok(cleared.ok);
  assert.deepEqual(cleared.adjustments, [{ entity: 'list_items', id: id(12), code: 'link_taken', field: 'linked_task_id', value: null }]);
  assert.equal(cleared.after.list_items.find((r) => r.id === id(12))?.linked_task_id, null);

  const kept = claim(initialState({ list_items: [{ id: id(11), linked_task_id: id(1), checked_at: null }, { id: id(12), linked_task_id: id(2), checked_at: null }] }));
  assert.ok(kept.ok);
  assert.deepEqual(kept.adjustments, [{ entity: 'list_items', id: id(12), code: 'link_taken', field: 'linked_task_id', value: id(2) }]);
  assert.equal(kept.after.list_items.find((r) => r.id === id(12))?.linked_task_id, id(2));
});

// V2.1 (D-188, D-189): the catalog vocabulary grew to 96 icons and 32 colors; the backend reads it from the generated
// catalog, so a create and an update with a new key are accepted and an unknown key is still refused.
test('V2.1 · categories accept the expanded icon and color vocabulary and still refuse unknown keys', () => {
  assert.equal(catalog.vocabulary.icon.length, 96);
  assert.equal(catalog.vocabulary.color.length, 32);
  assert.deepEqual(catalog.vocabulary.icon.slice(0, 7), ['work', 'eco', 'fitness_center', 'event', 'shopping_cart', 'auto_awesome', 'label']);
  assert.deepEqual(catalog.vocabulary.color.slice(0, 8), ['plum', 'blue', 'teal', 'green', 'amber', 'coral', 'violet', 'slate']);
  const id = '10000000-0000-4000-8000-000000000031';
  const write = (action: 'create' | 'update', target: string, values: Record<string, unknown>) =>
    evaluate(initialState(undefined), { kind: 'edit', changes: [{ entity: 'categories', id: target, action, values }] } as unknown as Group);

  const created = write('create', id, { created_at: '2027-01-01T22:15:00.000Z', name: 'Cooking', icon: 'soup_kitchen', color: 'mocha', sort_key: 'w' });
  assert.ok(created.ok, created.ok ? undefined : `${created.code} ${created.rule ?? ''}`);
  assert.partialDeepStrictEqual(created.after.categories.find((r) => r.id === id), { icon: 'soup_kitchen', color: 'mocha' });

  const updated = write('update', 'work_tasks', { icon: 'groups', color: 'terracotta' });
  assert.ok(updated.ok, updated.ok ? undefined : `${updated.code} ${updated.rule ?? ''}`);
  assert.partialDeepStrictEqual(updated.after.categories.find((r) => r.id === 'work_tasks'), { icon: 'groups', color: 'terracotta' });

  for (const values of [{ icon: 'sparkles' }, { color: 'magenta' }, { color: 'ultraviolet' }, { icon: 'Star' }]) {
    const refused = write('update', 'work_tasks', values);
    assert.ok(!refused.ok, JSON.stringify(values));
    assert.equal(refused.code, 'invalid', JSON.stringify(values));
  }
});

test('protocol 2: an upload checks goal columns with the backup rules and keeps an unknown color', () => {
  const id = '10000000-0000-4000-8000-000000000097';
  const values = { created_at: '2027-01-01T22:15:00.000Z', name: 'Flat', kind: 'outcome', target_hundredths: 0, current_hundredths: 0 };
  const create = (extra: Partial<Row>) => evaluate(structuredClone(baseline), {
    kind: 'edit', changes: [{ entity: 'goals', id, action: 'create', values: { ...values, ...extra } }],
  }, { tolerant: true });
  for (const extra of [{}, { plan: ' ' }, { description: 'x'.repeat(10_001) }, { start_date: '2027-02-01' }, { status: 'paused' }]) {
    assert.ok(create(extra).ok, JSON.stringify(extra).slice(0, 60));
  }
  for (const [extra, rule] of [
    [{ target_hundredths: 100 }, 'G1'], [{ unit: 'km' }, 'G1'], [{ kind: 'numeric', target_hundredths: 100, plan: 'How' }, 'G4'],
    [{ status: 'done' }, 'G5'], [{ start_date: '2027-02-02', target_date: '2027-02-01' }, 'G5'], [{ plan: 7 }, undefined],
  ] as const) {
    const result = create(extra);
    assert.ok(!result.ok, JSON.stringify(extra));
    assert.equal(result.rule, rule);
  }
  for (const color of ['#3A7BD5', '#3a7bd5', 'ultraviolet']) {
    const result = evaluate(structuredClone(baseline), { kind: 'edit', changes: [{ entity: 'categories', id, action: 'create', values: {
      created_at: values.created_at, name: 'Custom', icon: 'work', color, sort_key: 'b',
    } }] }, { tolerant: true });
    assert.ok(result.ok, color);
  }
});
