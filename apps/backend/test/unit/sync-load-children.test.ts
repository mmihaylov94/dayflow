// RH1 (decisions 008 and 009): sync reads a parent's children only when its change can affect a rule that reads them.
// - needsFamily is a table, and a pin against the domain: a change that needsFamily answers false for must evaluate the
//   same without the family, and the ones it answers true for must differ (so a new child-reading rule cannot drift).
// - load(..., 'needed' | 'all') against a fake transaction that records the queries.
// - Batch.apply asks for 'needed'; Planner.apply keeps 'all'.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';

import { evaluate } from '../../src/planner/domain.js';
import { load, needsFamily } from '../../src/planner/load.js';
import type { Entity, Group, State } from '../../src/planner/model.js';
import { Planner } from '../../src/planner/planner.module.js';
import { Batch } from '../../src/sync/operations.js';

const id = (n: number) => `10000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const T1 = id(1), T2 = id(2), S4 = id(4), I6 = id(6), I7 = id(7), LIST = id(9), L11 = id(11);
type Change = Group['changes'][number];
const change = (entity: Entity, action: 'create' | 'update' | 'delete', rowId: string, values?: Record<string, unknown>): Change =>
  ({ entity, id: rowId, action, ...(values && { values }) }) as Change;

test('needsFamily: deletes, content_mode and completed_at need the family; everything else does not', () => {
  const table: [string, Change, boolean][] = [
    ['task delete', change('tasks', 'delete', T2), true],
    ['series delete', change('task_series', 'delete', S4), true],
    ['list delete', change('lists', 'delete', LIST), true],
    ['task content_mode', change('tasks', 'update', T2, { content_mode: 'notes' }), true],
    ['task content unit', change('tasks', 'update', T2, { content_mode: 'checklist', notes: null }), true],
    ['task completion', change('tasks', 'update', T2, { completed_at: '2027-01-04T10:00:00.000Z', reopened_at: null }), true],
    ['task reopen', change('tasks', 'update', T2, { completed_at: null, reopened_at: '2027-01-04T10:06:00.000Z' }), true],
    ['series content_mode', change('task_series', 'update', S4, { content_mode: 'notes', notes: null }), true],
    ['task title', change('tasks', 'update', T2, { title: 'x' }), false],
    ['task category', change('tasks', 'update', T2, { category_id: 'work_tasks' }), false],
    ['task priority', change('tasks', 'update', T2, { priority: 'high' }), false],
    ['task goal', change('tasks', 'update', T2, { goal_id: null }), false],
    ['task reminder', change('tasks', 'update', T2, { reminder_at: null }), false],
    ['task schedule', change('tasks', 'update', T2, { week_start: '2027-01-04', due_date: null, planned_time: null }), false],
    ['task series link', change('tasks', 'update', T2, { series_id: null, occurrence_date: null }), false],
    ['task reopened_at alone', change('tasks', 'update', T2, { reopened_at: null }), false],
    ['task notes alone', change('tasks', 'update', T2, { notes: 'x' }), false],
    ['series title', change('task_series', 'update', S4, { title: 'x' }), false],
    ['series recurrence', change('task_series', 'update', S4, { until_date: '2027-02-01' }), false],
    ['series generated_through', change('task_series', 'update', S4, { generated_through: '2027-01-10' }), false],
    ['list rename', change('lists', 'update', LIST, { name: 'x' }), false],
    ['item update', change('task_checklist_items', 'update', I6, { title: 'x' }), false],
    ['item delete is the item itself', change('list_items', 'update', L11, { linked_task_id: null }), false],
    ['create task', change('tasks', 'create', id(50), { title: 'x', content_mode: 'checklist' }), false],
    ['create series', change('task_series', 'create', id(51), { title: 'x', content_mode: 'checklist' }), false],
    ['create list', change('lists', 'create', id(52), { name: 'x' }), false],
    ['update without values', change('tasks', 'update', T2), false],
  ];
  for (const [name, input, expected] of table) assert.equal(needsFamily(input), expected, name);
});

// -- The pin against the domain ---------------------------------------------------------------------------------
const baseline = JSON.parse(readFileSync(createRequire(import.meta.url).resolve('@dayflow/contracts/conformance/baseline.json'), 'utf8')) as State;
const CHILD_TABLES = ['task_checklist_items', 'series_checklist_items', 'list_items'] as const;

/** The baseline with `patch` applied by id; the list items stay linked or not as given. */
function stateWith(patch: Partial<Record<Entity, Record<string, unknown>[]>> = {}): State {
  const state = structuredClone(baseline);
  for (const [entity, rows] of Object.entries(patch) as [Entity, Record<string, unknown>[]][]) {
    for (const row of rows) {
      const current = state[entity].find((r) => r.id === row['id']);
      if (current) Object.assign(current, row);
      else state[entity].push({ ...row } as never);
    }
  }
  return state;
}

/** What `load(..., 'needed')` leaves of a state for one change: the children of parents that need no family are dropped. */
function neededView(state: State, changes: Change[]): State {
  const view = structuredClone(state);
  const named = (entity: Entity) => changes.filter((c) => c.entity === entity && needsFamily(c)).map((c) => c.id);
  const byId = (entity: Entity) => new Set(changes.filter((c) => c.entity === entity).map((c) => c.id));
  const items = byId('task_checklist_items'), templates = byId('series_checklist_items'), links = byId('list_items');
  const tasks = new Set(named('tasks')), series = new Set(named('task_series')), lists = new Set(named('lists'));
  const linkedToNamed = new Set(changes.filter((c) => c.entity === 'tasks').map((c) => c.id));
  view.task_checklist_items = view.task_checklist_items.filter((r) => items.has(r.id) || tasks.has(String(r.task_id)));
  view.series_checklist_items = view.series_checklist_items.filter((r) => templates.has(r.id) || series.has(String(r.series_id)));
  view.list_items = view.list_items.filter((r) => links.has(r.id) || lists.has(String(r.list_id)) || linkedToNamed.has(String(r.linked_task_id)));
  return view;
}

const outcome = (state: State, group: Group) => {
  const result = evaluate(state, group);
  return result.ok ? { ok: true, rows: Object.fromEntries((['tasks', 'task_series', 'categories', 'goals', 'lists'] as const).map((e) => [e, result.after[e]])) } : { ok: false, code: result.code, rule: result.rule };
};

const checklistTask = { id: T2, content_mode: 'checklist' };
const completedTask = { id: T2, content_mode: 'checklist', completed_at: '2027-01-04T10:00:00.000Z' };
const family = (extra: Record<string, unknown>[] = []) => ({
  task_checklist_items: [{ id: I6, task_id: T2, checked_at: null, checked_by_completion: false }, ...extra],
  series_checklist_items: [{ id: I7, series_id: S4 }],
  list_items: [{ id: L11, list_id: LIST, linked_task_id: null }, { id: id(12), list_id: LIST, linked_task_id: null }],
});

const pins: { name: string; kind: Group['kind']; changes: Change[]; patch: Partial<Record<Entity, Record<string, unknown>[]>> }[] = [
  { name: 'task title', kind: 'edit', changes: [change('tasks', 'update', T2, { title: 'Renamed' })], patch: { tasks: [checklistTask], ...family() } },
  { name: 'task priority', kind: 'edit', changes: [change('tasks', 'update', T2, { priority: 'high' })], patch: { tasks: [checklistTask], ...family() } },
  { name: 'task schedule', kind: 'schedule', changes: [change('tasks', 'update', T2, { week_start: '2027-01-11', due_date: null, planned_time: null })], patch: { tasks: [checklistTask], ...family() } },
  { name: 'series title', kind: 'edit', changes: [change('task_series', 'update', S4, { title: 'Renamed' })], patch: family() },
  { name: 'list rename', kind: 'edit', changes: [change('lists', 'update', LIST, { name: 'Renamed' })], patch: family() },
  { name: 'task delete with its items in the group', kind: 'delete', changes: [change('tasks', 'delete', T2), change('task_checklist_items', 'delete', I6)], patch: { tasks: [checklistTask], ...family() } },
];
const reads: typeof pins = [
  { name: 'task delete without its items (C2)', kind: 'delete', changes: [change('tasks', 'delete', T2)], patch: { tasks: [checklistTask], ...family() } },
  { name: 'series delete without its template items (C2)', kind: 'delete', changes: [change('task_series', 'delete', S4)], patch: family() },
  { name: 'list delete without its items (C2)', kind: 'delete', changes: [change('lists', 'delete', LIST)], patch: family() },
  { name: 'task to notes mode with items left (C1)', kind: 'content', changes: [change('tasks', 'update', T2, { content_mode: 'notes', notes: null })], patch: { tasks: [checklistTask], ...family() } },
  { name: 'series to notes mode with template items left (C1)', kind: 'content', changes: [change('task_series', 'update', S4, { content_mode: 'notes', notes: null })], patch: family() },
  {
    name: 'reopen leaving a checked_by_completion item', kind: 'completion',
    changes: [change('tasks', 'update', T2, { completed_at: null, reopened_at: '2027-01-04T10:06:00.000Z' })],
    patch: { tasks: [completedTask], ...family([]), task_checklist_items: [{ id: I6, task_id: T2, checked_at: '2027-01-04T10:00:00.000Z', checked_by_completion: true }] },
  },
];

test('the pin: a change needsFamily skips evaluates the same without the family of its parents', () => {
  for (const pin of pins) {
    assert.ok(pin.changes.every((c) => !needsFamily(c) || c.action === 'delete'), `${pin.name}: setup`);
    const state = stateWith(pin.patch);
    const group = { kind: pin.kind, changes: pin.changes } as unknown as Group;
    assert.deepEqual(outcome(neededView(state, pin.changes), group), outcome(state, group), pin.name);
  }
});

test('the pin: a change needsFamily answers true for is decided by children, so it evaluates differently without them', () => {
  for (const pin of reads) {
    assert.ok(pin.changes.some(needsFamily), `${pin.name}: needsFamily must be true`);
    const state = stateWith(pin.patch);
    const group = { kind: pin.kind, changes: pin.changes } as unknown as Group;
    const full = outcome(state, group);
    assert.equal(full.ok, false, `${pin.name}: the full family rejects it`);
    // Without the family the domain would accept it: this is exactly the unsafe read needsFamily prevents.
    const stripped = structuredClone(state);
    for (const table of CHILD_TABLES) stripped[table] = [];
    assert.equal(outcome(stripped, group).ok, true, `${pin.name}: without the family it would apply: ${JSON.stringify(outcome(stripped, group))}; with it: ${JSON.stringify(full)}`);
  }
});

// -- load() against a fake transaction ----------------------------------------------------------------------------
type Where = { account_id: string; OR?: Record<string, { in: string[] }>[] };
function fakeTx() {
  const queries: { model: string; where: Where }[] = [];
  const delegate = (model: string) => ({ findMany: async (args: { where: Where }) => { queries.push({ model, where: args.where }); return []; } });
  const tx = Object.fromEntries(['taskChecklistItem', 'seriesChecklistItem', 'listItem', 'task', 'taskSeries', 'goal', 'list', 'category', 'tombstone'].map((m) => [m, delegate(m)]));
  const conditions = (model: string) => queries.filter((q) => q.model === model).flatMap((q) => (q.where.OR ?? []).map((c) => Object.keys(c)[0]));
  return { tx: tx as never, queries, conditions };
}
const run = async (mode: 'all' | 'needed', changes: Change[]) => {
  const fake = fakeTx();
  await load(fake.tx, 'a1', { kind: 'edit', changes } as unknown as Group, {}, mode);
  return fake;
};

test('load needed: a title edit reads no checklist, template or list items by parent; all does', async () => {
  for (const [changes, model, parent] of [
    [[change('tasks', 'update', T2, { title: 'x' })], 'taskChecklistItem', 'task_id'],
    [[change('task_series', 'update', S4, { title: 'x' })], 'seriesChecklistItem', 'series_id'],
    [[change('lists', 'update', LIST, { name: 'x' })], 'listItem', 'list_id'],
  ] as const) {
    assert.ok(!(await run('needed', [...changes])).conditions(model).includes(parent), `needed ${parent}`);
    assert.ok((await run('all', [...changes])).conditions(model).includes(parent), `all ${parent}`);
  }
});

test('load needed: a delete, content_mode or completed_at change still reads the parent family', async () => {
  for (const [changes, model, parent] of [
    [[change('tasks', 'delete', T2)], 'taskChecklistItem', 'task_id'],
    [[change('tasks', 'update', T2, { content_mode: 'notes', notes: null })], 'taskChecklistItem', 'task_id'],
    [[change('tasks', 'update', T2, { completed_at: null, reopened_at: '2027-01-04T10:06:00.000Z' })], 'taskChecklistItem', 'task_id'],
    [[change('task_series', 'delete', S4)], 'seriesChecklistItem', 'series_id'],
    [[change('task_series', 'update', S4, { content_mode: 'notes', notes: null })], 'seriesChecklistItem', 'series_id'],
    [[change('lists', 'delete', LIST)], 'listItem', 'list_id'],
  ] as const) {
    assert.ok((await run('needed', [...changes])).conditions(model).includes(parent), `${parent}: ${JSON.stringify(changes[0])}`);
  }
});

test('load needed: children named by ID and the list items linked to a named task are still read', async () => {
  const named = await run('needed', [change('task_checklist_items', 'update', I6, { title: 'x' }), change('series_checklist_items', 'update', I7, { title: 'x' }),
    change('list_items', 'update', L11, { title: 'x' }), change('tasks', 'update', T2, { title: 'x' })]);
  assert.deepEqual(named.conditions('taskChecklistItem'), ['id']);
  assert.deepEqual(named.conditions('seriesChecklistItem'), ['id']);
  assert.ok(named.conditions('listItem').includes('id'));
  assert.ok(named.conditions('listItem').includes('linked_task_id'), 'the list items linked to the edited task are read');
  const linked = await run('needed', [change('tasks', 'update', T2, { title: 'x' })]);
  assert.deepEqual(linked.conditions('listItem'), ['linked_task_id']);
  assert.deepEqual((await run('all', [change('tasks', 'update', T2, { title: 'x' })])).conditions('listItem'), ['linked_task_id']);
});

test("load: children defaults to 'all'", async () => {
  const fake = fakeTx();
  await load(fake.tx, 'a1', { kind: 'edit', changes: [change('tasks', 'update', T2, { title: 'x' })] } as unknown as Group);
  assert.ok(fake.conditions('taskChecklistItem').includes('task_id'));
});

// -- Who passes what ------------------------------------------------------------------------------------------------
test("Batch.apply asks the planner for 'needed'", async () => {
  const seen: unknown[][] = [];
  const planner = {
    async snapshot() { return { rows: [{ entity: 'tasks', id: T1, revision: 1n, values: { id: T1, title: 'a' } }], tombstones: [] }; },
    async applyIn(...args: unknown[]) {
      seen.push(args);
      return { result: { ok: true, adjustments: [], after: {} }, written: [], cost: 1, catalog: 0, images: { rows: [], tombstones: [] } };
    },
    forgetCategories() { /* not needed */ },
  };
  const tx = { async $executeRawUnsafe() { return 0; } };
  const batch = new Batch({ tx: tx as never, planner: planner as unknown as Planner, context: { accountId: 'a1', deviceId: id(99), revision: 7n, now: new Date(0) }, onDbFailure: () => undefined });
  await batch.run([{ opId: 'o1', entity: 'task', id: T1, kind: 'update', baseRevision: 1, fields: { title: { from: 'a', to: 'b' } } }] as never);
  assert.ok(seen.length > 0, 'the planner was called');
  assert.ok(seen.every((args) => args[4] === 'needed'), JSON.stringify(seen.map((args) => args[4])));
});

test("Planner.apply keeps the full load: it reads the task's checklist for a title edit", async () => {
  const fake = fakeTx();
  const row = { account_id: 'a1', last_revision: 5n, data_generation: 1, pruned_through: 0n, purge_at: null };
  const prisma = { $transaction: async (callback: (tx: unknown) => unknown) => callback({
    ...(fake.tx as object), $executeRaw: async () => 0, $queryRaw: async () => [{ ...row, account_id: 'a1' }],
  }) };
  await new Planner(prisma as never).apply({ accountId: 'a1', deviceId: id(99) } as never, { kind: 'edit', changes: [change('tasks', 'update', T2, { title: 'x' })] } as unknown as Group);
  assert.ok(fake.conditions('taskChecklistItem').includes('task_id'), 'Planner.apply reads every child');
});
