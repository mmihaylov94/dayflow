import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';

import type { PrismaClient } from '../../src/generated/prisma/client.js';
import type { Change, Group } from '../../src/planner/domain.js';
import { compareOrder } from '../../src/planner/ordering.js';
import { Planner } from '../../src/planner/planner.module.js';

const deviceId = randomUUID();
const created_at = new Date('2027-01-03T22:30:00.000Z');
const day = new Date('2027-01-04T00:00:00.000Z');
const stamp = { revision: 1n, origin_device_id: deviceId, created_at };
const category_id = 'work_tasks';
const series_id = randomUUID();
const task_id = randomUUID();
const list_id = randomUUID();
const goal_id = randomUUID();
const item = randomUUID();
const common = { title: 'Pack', sort_key: 'V', ...stamp };

/** Same IDs, names, dates, links and tombstones under different account roots. */
export async function seedPlanner(db: PrismaClient, account_id: string) {
  const base = { account_id, ...stamp };
  await db.category.create({ data: {
    ...base, id: category_id, name: 'Work', name_key: 'work', icon: 'work', sort_key: 'A',
  } });
  await db.goal.create({ data: {
    ...base, id: goal_id, name: 'Count', kind: 'linked_tasks', target_hundredths: 100n, current_hundredths: 0n,
  } });
  await db.taskSeries.create({ data: {
    ...base, id: series_id, category_id, chain_id: series_id, title: 'Repeat', repeat_rule: 'daily',
    anchor_date: day, start_date: day, generated_through: day, content_mode: 'checklist',
  } });
  await db.task.create({ data: {
    ...base, id: task_id, category_id, goal_id, title: 'First', series_id, occurrence_date: day,
    week_start: day, due_date: day, planned_time: '00:01', reminder_at: '2027-01-03T23:59', content_mode: 'checklist',
  } });
  await db.taskChecklistItem.create({ data: { ...common, account_id, id: item, task_id } });
  await db.seriesChecklistItem.create({ data: { ...common, account_id, id: item, series_id } });
  await db.list.create({ data: { ...base, id: list_id, name: 'Prepare', kind: 'list' } });
  await db.listItem.create({ data: { ...common, account_id, id: item, list_id, linked_task_id: task_id } });
  await db.tombstone.create({ data: {
    account_id, id: 'events', entity: 'categories', reason: 'deleted', replaced_by: category_id, revision: 1n,
  } });
}

export async function assertPlannerCount(db: PrismaClient, account_id: string, count: number) {
  const args = { where: { account_id } };
  const counts = await Promise.all([
    db.category.count(args), db.goal.count(args), db.taskSeries.count(args), db.task.count(args),
    db.taskChecklistItem.count(args), db.seriesChecklistItem.count(args), db.list.count(args),
    db.listItem.count(args), db.tombstone.count(args),
  ]);
  assert.deepEqual(counts, Array(9).fill(count));
}

export async function runPlannerScenarios(db: PrismaClient) {
  const planner = new Planner(db);
  const { id: account_id } = await db.account.create({ data: {} });
  const { id: other } = await db.account.create({ data: {} });
  await seedPlanner(db, account_id);
  const context = { accountId: account_id, deviceId };
  const apply = (kind: Exclude<Group['kind'], 'convert'>, ...changes: Change[]) => planner.apply(context, { kind, changes });
  const create = (entity: Change['entity'], id: string, values: Change['values']): Change =>
    ({ entity, id, action: 'create', values: { ...values, created_at: created_at.toISOString() } });
  const own = (id: string) => ({ account_id_id: { account_id, id } });
  const task = () => db.task.findUniqueOrThrow({ where: own(task_id) });
  const lastRevision = async (id = account_id) =>
    (await db.accountSync.findUniqueOrThrow({ where: { account_id: id } })).last_revision;

  // Exercise physical constraints without the service, including every FK edge.
  const key = { code: 'P2003' };
  const foreign = { ...stamp, account_id: other };
  const one = { ...foreign, id: randomUUID(), category_id: 'fitness', title: 'Foreign' };
  await assert.rejects(db.task.create({ data: { ...one, category_id } }), key);
  await db.category.create({ data: { ...foreign, id: 'fitness', name: 'Sport', name_key: 'sport', icon: 'eco', sort_key: 'a' } });
  await assert.rejects(db.task.create({ data: { ...one, series_id, occurrence_date: day, week_start: day } }), key);
  await assert.rejects(db.task.create({ data: { ...one, goal_id } }), key);
  await assert.rejects(db.taskSeries.create({ data: {
    ...foreign, id: series_id, chain_id: series_id, category_id, title: 'Bad', repeat_rule: 'daily',
    anchor_date: day, start_date: day, generated_through: day,
  } }), key);
  const child = { ...common, account_id: other, id: randomUUID() };
  await assert.rejects(db.taskChecklistItem.create({ data: { ...child, task_id } }), key);
  await assert.rejects(db.seriesChecklistItem.create({ data: { ...child, series_id } }), key);
  await assert.rejects(db.listItem.create({ data: { ...child, list_id } }), key);
  await db.list.create({ data: { ...foreign, id: list_id, kind: 'list', name: 'Other' } });
  await assert.rejects(db.listItem.create({ data: { ...child, list_id, linked_task_id: task_id } }), key);
  const duplicate = { code: 'P2002' };
  await assert.rejects(db.listItem.create({ data: { ...common, account_id, list_id, id: randomUUID(), linked_task_id: task_id } }), duplicate);
  await assert.rejects(db.task.create({ data: {
    ...stamp, account_id, id: randomUUID(), title: 'Duplicate', category_id, series_id, occurrence_date: day, week_start: day,
  } }), duplicate);

  const templates = path.dirname(createRequire(import.meta.url).resolve('@dayflow/contracts/package.json'));
  const order: { rows: { id: string; sort_key: string }[]; expected: string[] } =
    JSON.parse(readFileSync(path.join(templates, 'conformance', 'ordering.json'), 'utf8'));
  const { id: fixture } = await db.account.create({ data: {} });
  await db.category.createMany({ data: order.rows.map(r => ({
    ...stamp, account_id: fixture, ...r, name: r.id, name_key: r.id, icon: 'label',
  })) });
  const ordered = await db.category.findMany({
    where: { account_id: fixture }, orderBy: [{ sort_key: 'asc' }, { id: 'asc' }], select: { id: true },
  });
  assert.deepEqual(ordered.map(r => r.id), order.expected);
  assert.deepEqual(order.rows.toSorted(compareOrder).map(r => r.id), order.expected);

  // The domain never uses another account's parent or replacement.
  const missing = await planner.apply({ ...context, accountId: other }, { kind: 'edit', changes: [
    create('task_checklist_items', randomUUID(), { title: 'No', sort_key: 'X', task_id }),
  ] });
  assert.equal(missing.ok, false);
  // V3-07: apply allocates its own revision under lockAccount. The counter row is created
  // on demand from the highest stored revision, and a rejection allocates none.
  assert.ok(!('revision' in missing));
  assert.equal(await lastRevision(other), 1n);
  const add = (id: string, name: string) => apply('edit', create('categories', id, { name, icon: 'work', sort_key: 'Z' }));
  const names = await Promise.all([add('random', 'РАБОТА'), add('shopping', 'работа')]);
  assert.ok(names.every(r => r.ok));
  assert.equal(names.filter(r => r.ok && r.adjustments.some(a => a.code === 'name_taken')).length, 1);
  // Concurrent writers serialize on account_sync: distinct, contiguous revisions.
  const allocated = names.map(r => (r.ok ? r.revision : undefined));
  assert.deepEqual(allocated.toSorted((a, b) => Number((a ?? 0n) - (b ?? 0n))), [2n, 3n]);
  assert.equal(await lastRevision(), 3n);
  // An accepted group that changes nothing writes nothing and allocates no revision.
  const unchanged = await apply('edit', { entity: 'categories', id: 'random', action: 'update', values: { icon: 'work' } });
  assert.ok(unchanged.ok && unchanged.revision === undefined);
  assert.equal(await lastRevision(), 3n);
  // A single replacement can affect many invisible tasks. Preserve their
  // unrelated values, including an out-of-week legacy day (T2).
  const bulk = Array.from({ length: 16 }, () => randomUUID());
  await db.task.createMany({ data: bulk.map((id, index) => ({
    ...stamp, account_id, id, category_id, goal_id, title: 'Legacy ' + index,
    week_start: day, due_date: new Date('2027-01-19'), planned_time: '10:00',
  })) });
  // Force a failure after the reference changes and before history is saved.
  // Tombstones are written by one raw INSERT, so the hook intercepts $executeRaw.
  const interrupted = db.$extends({ query: { async $executeRaw({ args, query }) {
    if (JSON.stringify(args, (_key, value) => (typeof value === 'bigint' ? value.toString() : value)).includes('INSERT INTO tombstones')) throw new Error('injected history failure');
    return query(args);
  } } });
  await assert.rejects(new Planner(interrupted as unknown as PrismaClient).apply(context, {
    kind: 'delete', changes: [{ entity: 'categories', id: category_id, action: 'delete', replaced_by: 'random' }],
  }), /injected history failure/);
  assert.equal(await db.task.count({ where: { account_id, category_id } }), bulk.length + 1);
  assert.equal((await task()).revision, 1n);
  assert.equal(await lastRevision(), 3n);
  assert.equal(await db.category.count({ where: { account_id } }), 3);

  const remove = (id: string, replaced_by: string) => apply('delete', { entity: 'categories', action: 'delete', id, replaced_by });
  const moves = await Promise.all([remove(category_id, 'random'), remove('random', 'shopping')]);
  assert.ok(moves.every(r => r.ok));
  assert.equal((await task()).category_id, 'shopping');
  assert.equal((await db.taskSeries.findUniqueOrThrow({ where: own(series_id) })).category_id, 'shopping');
  assert.ok((await add('personal_development', 'Other')).ok);
  const race = await Promise.all([remove('shopping', 'personal_development'), remove('personal_development', 'shopping')]);
  assert.equal(race.filter(r => r.ok).length, 1);
  assert.equal(await db.category.count({ where: { account_id } }), 1);
  const survivor = (await task()).category_id;
  const goalDeleted = await apply('delete', { entity: 'goals', id: goal_id, action: 'delete' });
  assert.ok(goalDeleted.ok);
  const { revision } = goalDeleted;
  assert.ok(revision !== undefined);
  assert.equal(await lastRevision(), revision);
  const remaining = await task();
  assert.equal(remaining.goal_id, null);
  assert.equal(remaining.revision, revision);
  assert.equal(await db.tombstone.count({ where: { account_id, entity: 'goals', id: goal_id, revision } }), 1);
  assert.equal(await db.task.count({ where: {
    account_id, id: { in: bulk }, category_id: survivor, goal_id: null, revision,
    due_date: new Date('2027-01-19'), planned_time: '10:00',
  } }), bulk.length);
  assert.equal(remaining.week_start?.toISOString(), day.toISOString());
  assert.equal(remaining.planned_time, '00:01');
  assert.equal(remaining.reminder_at, '2027-01-03T23:59');

  const occurrence = () => apply('edit', create('tasks', randomUUID(), {
    title: 'Next', category_id: 'events', goal_id, series_id, occurrence_date: '2027-01-05', week_start: '2027-01-04',
  }));
  const generated = await Promise.all([occurrence(), occurrence()]);
  assert.equal(generated.filter(r => r.ok).length, 1);
  assert.ok(generated.some(r => !r.ok && r.code === 'natural_key_conflict'));
  const next = await db.task.findFirstOrThrow({ where: { account_id, occurrence_date: new Date('2027-01-05') } });
  assert.equal(next.category_id, survivor);
  assert.equal(next.goal_id, null);

  const free = randomUUID();
  await db.listItem.create({ data: { ...common, account_id, list_id, id: free } });
  const schedule = (id: string) => apply('schedule',
    create('tasks', id, { title: 'From list', category_id: survivor }),
    { entity: 'list_items', id: free, action: 'update', values: { linked_task_id: id, checked_at: null } });
  const pair = [randomUUID(), randomUUID()];
  const linked = await Promise.all(pair.map(schedule));
  assert.ok(linked.every(r => r.ok));
  assert.equal(linked.filter(r => r.ok && r.adjustments.some(a => a.code === 'link_taken')).length, 1);
  assert.equal(await db.task.count({ where: { account_id, id: { in: pair } } }), 2);
  assert.equal(await db.listItem.count({ where: { account_id, linked_task_id: { in: pair } } }), 1);

  const invalid = await apply('content',
    { entity: 'tasks', id: task_id, action: 'update', values: { content_mode: 'notes', notes: 'New' } },
    { entity: 'task_checklist_items', id: item, action: 'delete' },
    create('task_checklist_items', randomUUID(), { title: 'Invalid', task_id, sort_key: 'Y' }));
  assert.ok(!invalid.ok);
  assert.equal((await task()).content_mode, 'checklist');
  assert.equal(await db.taskChecklistItem.count({ where: { account_id, task_id } }), 1);
  // Vacating the old slot must not erase the unchanged series ID.
  const moved = await apply('edit', { entity: 'tasks', id: next.id, action: 'update',
    values: { series_id, occurrence_date: '2027-01-06' } });
  assert.ok(moved.ok);
  assert.equal((await db.task.findUniqueOrThrow({ where: own(next.id) })).series_id, series_id);
  const removed = await apply('delete', { entity: 'tasks', action: 'delete', id: next.id });
  assert.ok(removed.ok);
  assert.equal(await db.tombstone.count({ where: { account_id, entity: 'tasks', id: next.id, reason: 'deleted' } }), 1);
  assert.equal((await apply('edit', create('tasks', next.id, { title: 'No return', category_id: survivor }))).ok, false);
}
