// The push benchmark workloads W1–W11 (plan 026 §A2 with the 028 changes: W7 sends the category
// reassignments as group members, W10 has three variants), and the opt-in row-heavy W12 and W13
// (RH1, decision 009). Each builds the `changes` of one
// batch of about `size` changes (members count) from the template IDs in seed.ts; `prepare` runs
// unmeasured SQL on the fresh clone first. No workload exceeds the protocol's 10,000 changes.
import { randomUUID } from 'node:crypto';

import type { Client } from 'pg';

import {
  addDays,
  categoryOfSeries,
  COMPLETED_AT,
  CREATED_AT,
  FIRST_PLAIN_TASK,
  ids,
  isCompleted,
  isNotesTask,
  md5Uuid,
  mondayOf,
  SEED_REVISION,
  seriesShape,
  TEMPLATE,
} from './seed.js';

export type Json = Record<string, unknown>;
/** The protocol's request limit (schema maxItems and MAX_CHANGES at 4ba022f). */
export const MAX_BATCH_CHANGES = 10_000;

export interface WorkloadContext {
  /** The requested ladder size. */
  size: number;
  account: string;
  /** A direct connection to the run schema (not through the counting proxy). */
  sql: Client;
  /** Sends a batch through the app (W9's unmeasured first push) with the account's revision as cursor. */
  push(changes: Json[], batchId: string): Promise<{ status: number | string; cursor: number; problemCode?: string | undefined }>;
}

export interface BuiltBatch {
  changes: Json[];
  /** Fixed batch ID (W9 replays the batch its prepare step sent). */
  batchId?: string;
  /** Fixed cursor (W9: the cursor of the first push); else the account's revision. */
  cursor?: number;
}

export interface Workload {
  id: string;
  title: string;
  /** Statuses the batch is expected to produce; anything else is flagged in the report. */
  expected: readonly string[];
  prepare?(context: WorkloadContext): Promise<unknown>;
  build(context: WorkloadContext, prepared: unknown): BuiltBatch;
}

const NOW = '2027-01-06T09:00:00.000Z';
const BASE = SEED_REVISION;

/** Plain tasks (no series), in order, matching `filter`. */
function plainTasks(filter: (i: number) => boolean, count: number, skip = 0): number[] {
  const out: number[] = [];
  let skipped = 0;
  for (let i = FIRST_PLAIN_TASK; i <= TEMPLATE.tasks && out.length < count; i++) {
    if (!filter(i)) continue;
    if (skipped < skip) {
      skipped++;
      continue;
    }
    out.push(i);
  }
  if (out.length < count) throw new Error(`The template has only ${out.length} matching tasks; ${count} were needed.`);
  return out;
}

const withItems = (i: number): boolean => !isNotesTask(i);
/** Exactly one checklist item (i, 1), not completed. */
const singleItem = (i: number): boolean => !isNotesTask(i) && i % 3 !== 0 && i % 5 !== 0;

function taskValues(overrides: Json = {}): Json {
  return {
    title: 'Bench task', category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null,
    week_start: '2027-01-04', due_date: '2027-01-05', planned_time: null, series_id: null, occurrence_date: null,
    content_mode: 'notes', notes: null, completed_at: null, reopened_at: null, created_at: CREATED_AT, ...overrides,
  };
}

let opCounter = 0;
const op = (prefix = 'o'): string => `${prefix}${++opCounter}`;

function create(entity: string, values: Json, extra: Json = {}): Json {
  return { opId: op(), entity, id: randomUUID(), kind: 'create', origin: 'user', values, ...extra };
}
function update(entity: string, id: string, fields: Json): Json {
  return { opId: op(), entity, id, kind: 'update', baseRevision: BASE, fields };
}
function remove(entity: string, id: string, extra: Json = {}): Json {
  return { opId: op(), entity, id, kind: 'delete', baseRevision: BASE, ...extra };
}
function group(kind: string, changes: Json[], intent: Json = {}): Json {
  return { groupId: op('g'), intent: { kind, type: `bench_${kind}`, ...intent }, changes };
}
const title = (i: number): Json => ({ title: { from: `Task ${i}`, to: `Task ${i} edited` } });

function mixed(size: number): Json[] {
  const creates = Math.ceil(size / 3);
  const updates = Math.floor(size / 3);
  const deletes = size - creates - updates;
  return [
    ...Array.from({ length: creates }, () => create('task', taskValues())),
    ...plainTasks(withItems, updates).map((i) => update('task', ids.task(i), title(i))),
    ...plainTasks(isNotesTask, deletes).map((i) => remove('task', ids.task(i))),
  ];
}

/** Inserts `count` rows of `sql` (one generate_series statement) for the run account. */
async function insert(context: WorkloadContext, statement: string, params: unknown[]): Promise<void> {
  await context.sql.query(statement, [context.account, ...params]);
}

const ORIGIN = '00000000-0000-4000-8000-000000000000';

export const WORKLOADS: readonly Workload[] = [
  {
    id: 'W1', title: 'task creates', expected: ['applied'],
    build: ({ size }) => ({ changes: Array.from({ length: size }, () => create('task', taskValues())) }),
  },
  {
    id: 'W2', title: 'updates of existing tasks', expected: ['applied'],
    build: ({ size }) => ({ changes: plainTasks(() => true, size).map((i) => update('task', ids.task(i), title(i))) }),
  },
  {
    id: 'W3', title: 'mixed creates, updates and deletes', expected: ['applied'],
    build: ({ size }) => ({ changes: mixed(size) }),
  },
  {
    id: 'W4', title: 'checklist and list items', expected: ['applied'],
    build: ({ size }) => {
      const quarter = Math.floor(size / 4);
      const listUpdates = Math.min(size - 3 * quarter, TEMPLATE.lists * TEMPLATE.listItems);
      const listCreates = size - 3 * quarter - listUpdates + quarter;
      const parents = plainTasks(withItems, quarter);
      const checked = plainTasks(withItems, quarter, quarter);
      const changes: Json[] = [
        ...parents.map((i, k) => create('task_checklist_item', {
          task_id: ids.task(i), title: `Bench ${k}`, sort_key: `b${k}z`, checked_at: null, checked_by_completion: false,
          source_list_id: null, source_item_id: null, created_at: CREATED_AT,
        })),
        ...checked.map((i) => update('task_checklist_item', ids.item(i, 1), {
          checked: { from: { checked_at: null, checked_by_completion: false }, to: { checked_at: NOW, checked_by_completion: false } },
        })),
        ...Array.from({ length: listCreates }, (_, k) => create('list_item', {
          list_id: ids.list(1 + (k % TEMPLATE.lists)), title: `Bench ${k}`, sort_key: `b${k}z`, linked_task_id: null, checked_at: null,
          created_at: CREATED_AT,
        })),
        ...Array.from({ length: listUpdates }, (_, k) => {
          const l = 1 + (k % TEMPLATE.lists);
          const j = 1 + Math.floor(k / TEMPLATE.lists);
          return update('list_item', ids.listItem(l, j), { title: { from: `Item ${j}`, to: `Item ${j} edited` } });
        }),
      ];
      return { changes };
    },
  },
  {
    id: 'W5', title: 'groups: completion, content, delete, schedule (2 members each)', expected: ['applied'],
    build: ({ size }) => {
      const groups = Math.floor(size / 2);
      const perKind = [0, 1, 2, 3].map((k) => Math.floor(groups / 4) + (k < groups % 4 ? 1 : 0));
      const [completions = 0, contents = 0, deletes = 0, schedules = 0] = perKind;
      const single = plainTasks(singleItem, completions + deletes);
      const notes = plainTasks((i) => isNotesTask(i) && !isCompleted(i), contents);
      const changes: Json[] = [];
      single.slice(0, completions).forEach((i) => changes.push(group('completion', [
        update('task', ids.task(i), { completion: { from: { completed_at: null, reopened_at: null }, to: { completed_at: NOW, reopened_at: null } } }),
        update('task_checklist_item', ids.item(i, 1), {
          checked: { from: { checked_at: null, checked_by_completion: false }, to: { checked_at: NOW, checked_by_completion: true } },
        }),
      ])));
      notes.forEach((i) => {
        const task = ids.task(i);
        changes.push(group('content', [
          update('task', task, { content: { from: { content_mode: 'notes', notes: `Note ${i}` }, to: { content_mode: 'checklist', notes: null } } }),
          create('task_checklist_item', {
            task_id: task, title: 'First', sort_key: 'V', checked_at: null, checked_by_completion: false,
            source_list_id: null, source_item_id: null, created_at: CREATED_AT,
          }),
        ]));
      });
      single.slice(completions).forEach((i) => changes.push(group('delete', [
        remove('task_checklist_item', ids.item(i, 1)),
        remove('task', ids.task(i)),
      ])));
      for (let k = 0; k < schedules; k++) {
        const l = 1 + (k % TEMPLATE.lists);
        const j = 1 + Math.floor(k / TEMPLATE.lists);
        const task = create('task', taskValues({ title: `Item ${j}`, week_start: null, due_date: null }));
        changes.push(group('schedule', [
          task,
          update('list_item', ids.listItem(l, j), {
            link: { from: { linked_task_id: null, checked_at: null }, to: { linked_task_id: task['id'], checked_at: null } },
          }),
        ]));
      }
      if (size % 2 === 1) {
        const [i = FIRST_PLAIN_TASK] = plainTasks((n) => isNotesTask(n) && !isCompleted(n), 1, contents);
        changes.push(update('task', ids.task(i), title(i)));
      }
      return { changes };
    },
  },
  {
    id: 'W6', title: 'recurrence: generation transactions, 10 splits, 10 stops', expected: ['applied'],
    build: ({ size }) => {
      const changes: Json[] = [];
      const chains = TEMPLATE.series / 2;
      const recurrence = (s: number, until: string | null): Json => {
        const shape = seriesShape(s);
        return {
          repeat_rule: 'daily', weekdays: null, anchor_date: shape.start, start_date: shape.start, until_date: until,
          end_count: null, due_offset_days: 0, planned_time: null,
        };
      };
      // Stops: chains 1–10 end piece A earlier. Splits: chains 11–20 end piece A and start a new piece.
      for (let c = 1; c <= 10; c++) {
        const s = 2 * c - 1;
        changes.push(group('series', [
          update('task_series', ids.series(s), { recurrence: { from: recurrence(s, '2027-02-28'), to: recurrence(s, '2027-02-20') } }),
        ], { chainRevision: BASE }));
      }
      for (let c = 11; c <= 20; c++) {
        const s = 2 * c - 1;
        changes.push(group('series', [
          update('task_series', ids.series(s), { recurrence: { from: recurrence(s, '2027-02-28'), to: recurrence(s, '2027-02-09') } }),
          create('task_series', {
            title: `Series ${s}`, category_id: ids.category(categoryOfSeries(s)), priority: 'medium', chain_id: ids.series(s),
            repeat_rule: 'daily', weekdays: null, anchor_date: '2027-02-10', start_date: '2027-02-10', until_date: '2027-02-28',
            end_count: null, due_offset_days: 0, planned_time: null, reminder_offset_days: null, reminder_time: null,
            content_mode: 'checklist', notes: null, generated_through: '2027-02-10', created_at: CREATED_AT,
          }),
        ], { chainRevision: BASE }));
      }
      // Generation on piece B of chains 21–100: one generated_through advance plus its occurrences.
      const remaining = Math.max(0, size - 30);
      const available = chains - 20;
      const perSeries = Math.max(2, Math.ceil(remaining / available));
      let left = remaining;
      for (let c = 21; c <= chains && left > 0; c++) {
        const s = 2 * c;
        const ops = Math.min(perSeries, left);
        left -= ops;
        const creates = ops - 1;
        const from = seriesShape(s).generatedThrough;
        const last = creates > 0 ? addDays(from, creates) : addDays(from, 1);
        changes.push(update('task_series', ids.series(s), { generated_through: { from, to: last } }));
        for (let k = 1; k <= creates; k++) {
          const date = addDays(from, k);
          changes.push(create('task', taskValues({
            title: `Series ${s}`, category_id: ids.category(categoryOfSeries(s)), week_start: mondayOf(date), due_date: date,
            series_id: ids.series(s), occurrence_date: date, content_mode: 'checklist',
          }), { origin: 'generated', untouched: true }));
        }
      }
      return { changes };
    },
  },
  {
    id: 'W7', title: 'category delete with K reassignments as group members', expected: ['applied', 'adjusted', 'noop'],
    async prepare(context) {
      const k = Math.min(context.size, MAX_BATCH_CHANGES - 1);
      const category = md5Uuid('w7cat');
      await insert(context, `INSERT INTO categories (account_id, id, name, name_key, icon, color, sort_key, created_at, origin_device_id, revision)
        VALUES ($1::uuid, $2, 'Bulk', 'bulk', 'label', 'plum', 'w7z', '${CREATED_AT}', $3::uuid, ${BASE})`, [category, ORIGIN]);
      const tasks = plainTasks(() => true, k).map((i) => ids.task(i));
      await context.sql.query('UPDATE tasks SET category_id = $2 WHERE account_id = $1::uuid AND id = ANY($3::text[])', [context.account, category, tasks]);
      return { category, tasks };
    },
    build: (_, prepared) => {
      const { category, tasks } = prepared as { category: string; tasks: string[] };
      return {
        changes: [group('delete', [
          ...tasks.map((id) => update('task', id, { category_id: { from: category, to: 'work_tasks' } })),
          remove('category', category, { values: { replaced_by: 'work_tasks' } }),
        ])],
      };
    },
  },
  {
    id: 'W8', title: 'conflict-heavy: stale bases (conflict, merged, changed)', expected: ['conflict', 'applied', 'rejected'],
    async prepare(context) {
      const third = Math.ceil(context.size / 3);
      const pool = plainTasks(withItems, 2 * third);
      const conflicts = pool.slice(0, third);
      const merged = pool.slice(third);
      const deletes = plainTasks(isNotesTask, context.size - 2 * third);
      const remote = BASE + 50;
      const run = (statement: string, tasks: number[]) =>
        context.sql.query(statement, [context.account, tasks.map((i) => ids.task(i)), remote]);
      await run("UPDATE tasks SET title = 'Remote ' || id, revision = $3 WHERE account_id = $1::uuid AND id = ANY($2::text[])", conflicts);
      await run("UPDATE tasks SET priority = 'high', revision = $3 WHERE account_id = $1::uuid AND id = ANY($2::text[])", merged);
      await run("UPDATE tasks SET notes = 'Remote', revision = $3 WHERE account_id = $1::uuid AND id = ANY($2::text[])", deletes);
      await context.sql.query('UPDATE account_sync SET last_revision = $2 WHERE account_id = $1::uuid', [context.account, remote]);
      return { tasks: [...conflicts, ...merged], deletes };
    },
    build: (_, prepared) => {
      const { tasks, deletes } = prepared as { tasks: number[]; deletes: number[] };
      return {
        changes: [
          ...tasks.map((i) => update('task', ids.task(i), { title: { from: `Task ${i}`, to: `Mine ${i}` } })),
          ...deletes.map((i) => remove('task', ids.task(i))),
        ],
      };
    },
  },
  {
    id: 'W9', title: 'replay of a committed W3 batch', expected: ['applied'],
    async prepare(context) {
      const changes = mixed(context.size);
      const batchId = `replay-${randomUUID()}`;
      const first = await context.push(changes, batchId);
      // The status and the problem code only, never the body.
      if (first.status !== 200) throw new Error(`The W9 first push answered ${first.status} ${first.problemCode ?? '(no problem code)'}.`);
      return { changes, batchId, cursor: first.cursor };
    },
    build: (_, prepared) => prepared as BuiltBatch,
  },
  {
    id: 'W10a', title: 'one completion group: a task and K checklist items', expected: ['applied'],
    async prepare(context) {
      const k = Math.min(context.size, MAX_BATCH_CHANGES - 1);
      const task = md5Uuid('w10a');
      await insert(context, `INSERT INTO tasks (account_id, id, title, category_id, week_start, due_date, content_mode, created_at, origin_device_id, revision)
        VALUES ($1::uuid, $2, 'Big', 'work_tasks', DATE '2027-01-04', DATE '2027-01-05', 'checklist', '${CREATED_AT}', $3::uuid, ${BASE})`, [task, ORIGIN]);
      await insert(context, `INSERT INTO task_checklist_items (account_id, id, task_id, title, sort_key, created_at, origin_device_id, revision)
        SELECT $1::uuid, md5('w10a-' || k)::uuid::text, $2, 'Step ' || k, 'a' || k || 'z', '${CREATED_AT}', $3::uuid, ${BASE}
        FROM generate_series(1, $4::int) k`, [task, ORIGIN, k]);
      return { task, k };
    },
    build: (_, prepared) => {
      const { task, k } = prepared as { task: string; k: number };
      return {
        changes: [group('completion', [
          update('task', task, { completion: { from: { completed_at: null, reopened_at: null }, to: { completed_at: NOW, reopened_at: null } } }),
          ...Array.from({ length: k }, (_, n) => update('task_checklist_item', md5Uuid(`w10a-${n + 1}`), {
            checked: { from: { checked_at: null, checked_by_completion: false }, to: { checked_at: NOW, checked_by_completion: true } },
          })),
        ])],
      };
    },
  },
  {
    id: 'W10b', title: 'one delete group: a list and its K items', expected: ['applied'],
    async prepare(context) {
      const k = Math.min(context.size, MAX_BATCH_CHANGES - 1);
      const list = md5Uuid('w10b');
      await insert(context, `INSERT INTO lists (account_id, id, name, kind, created_at, origin_device_id, revision)
        VALUES ($1::uuid, $2, 'Big', 'list', '${CREATED_AT}', $3::uuid, ${BASE})`, [list, ORIGIN]);
      await insert(context, `INSERT INTO list_items (account_id, id, list_id, title, sort_key, created_at, origin_device_id, revision)
        SELECT $1::uuid, md5('w10b-' || k)::uuid::text, $2, 'Item ' || k, 'a' || k || 'z', '${CREATED_AT}', $3::uuid, ${BASE}
        FROM generate_series(1, $4::int) k`, [list, ORIGIN, k]);
      return { list, k };
    },
    build: (_, prepared) => {
      const { list, k } = prepared as { list: string; k: number };
      return {
        changes: [group('delete', [
          ...Array.from({ length: k }, (_, n) => remove('list_item', md5Uuid(`w10b-${n + 1}`))),
          remove('list', list),
        ])],
      };
    },
  },
  {
    id: 'W10c', title: 'one delete group: a whole series, its 2 template items and K occurrences', expected: ['applied'],
    async prepare(context) {
      const k = Math.min(context.size, MAX_BATCH_CHANGES - 3);
      const series = md5Uuid('w10c');
      const through = addDays('2027-01-04', k - 1);
      await insert(context, `INSERT INTO task_series (account_id, id, chain_id, title, category_id, repeat_rule, anchor_date, start_date,
          generated_through, content_mode, due_offset_days, created_at, origin_device_id, revision)
        VALUES ($1::uuid, $2, $2, 'Big', 'work_tasks', 'daily', DATE '2027-01-04', DATE '2027-01-04', $3::date, 'notes', 0,
          '${CREATED_AT}', $4::uuid, ${BASE})`, [series, through, ORIGIN]);
      await insert(context, `INSERT INTO series_checklist_items (account_id, id, series_id, title, sort_key, created_at, origin_device_id, revision)
        SELECT $1::uuid, md5('w10c-item-' || j)::uuid::text, $2, 'Step ' || j, 'a' || j || 'z', '${CREATED_AT}', $3::uuid, ${BASE}
        FROM generate_series(1, 2) j`, [series, ORIGIN]);
      await insert(context, `INSERT INTO tasks (account_id, id, title, category_id, week_start, due_date, series_id, occurrence_date,
          content_mode, created_at, origin_device_id, revision)
        SELECT $1::uuid, md5('w10c-' || n)::uuid::text, 'Big', 'work_tasks', d - (extract(isodow FROM d)::int - 1), d, $2, d,
          'notes', '${CREATED_AT}', $3::uuid, ${BASE}
        FROM generate_series(1, $4::int) n CROSS JOIN LATERAL (SELECT DATE '2027-01-04' + (n - 1) AS d) day`, [series, ORIGIN, k]);
      return { series, k };
    },
    build: (_, prepared) => {
      const { series, k } = prepared as { series: string; k: number };
      return {
        changes: [group('delete', [
          remove('series_checklist_item', md5Uuid('w10c-item-1')),
          remove('series_checklist_item', md5Uuid('w10c-item-2')),
          ...Array.from({ length: k }, (_, n) => remove('task', md5Uuid(`w10c-${n + 1}`))),
          remove('task_series', series),
        ])],
      };
    },
  },
  {
    id: 'W11', title: 'W3 on an account grown by 40,000 completed tasks and 10,000 tombstones', expected: ['applied'],
    async prepare(context) {
      await insert(context, `INSERT INTO tasks (account_id, id, title, category_id, week_start, due_date, completed_at, content_mode, created_at,
          origin_device_id, revision)
        SELECT $1::uuid, md5('w11-' || n)::uuid::text, 'History ' || n, 'work_tasks', DATE '2026-01-05' + 7 * (n % 50),
          DATE '2026-01-05' + 7 * (n % 50), TIMESTAMPTZ '${COMPLETED_AT}', 'notes', '${CREATED_AT}', $2::uuid, ${BASE}
        FROM generate_series(1, 40000) n`, [ORIGIN]);
      await insert(context, `INSERT INTO tombstones (account_id, id, entity, reason, revision)
        SELECT $1::uuid, md5('w11-dead-' || n)::uuid::text, 'tasks', 'deleted', ${BASE} FROM generate_series(1, 10000) n`, []);
      return undefined;
    },
    build: ({ size }) => ({ changes: mixed(size) }),
  },
];

/**
 * Checklist items per task of the row-heavy workloads: DAYFLOW_BENCH_ITEMS, else `fallback`
 * (W12 1,000, W13 10,000; D056 R1 and R2).
 */
export function rowHeavyItems(fallback: number, env: NodeJS.ProcessEnv = process.env): number {
  const raw = env['DAYFLOW_BENCH_ITEMS'];
  if (raw === undefined || raw === '') return fallback;
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 1 || value > 100_000) throw new Error('DAYFLOW_BENCH_ITEMS must be a whole number from 1 to 100000.');
  return value;
}

/** Seeds `tasks` checklist-mode tasks `md5(prefix || t)` with `items` checklist items each (set-based). */
async function heavyTasks(context: WorkloadContext, prefix: string, tasks: number, items: number): Promise<string[]> {
  await insert(context, `INSERT INTO tasks (account_id, id, title, category_id, week_start, due_date, content_mode, created_at, origin_device_id, revision)
    SELECT $1::uuid, md5($2 || t)::uuid::text, 'Heavy ' || t, 'work_tasks', DATE '2027-01-04', DATE '2027-01-05', 'checklist', '${CREATED_AT}', $3::uuid, ${BASE}
    FROM generate_series(1, $4::int) t`, [prefix, ORIGIN, tasks]);
  await insert(context, `INSERT INTO task_checklist_items (account_id, id, task_id, title, sort_key, created_at, origin_device_id, revision)
    SELECT $1::uuid, md5($2 || t || '-' || k)::uuid::text, md5($2 || t)::uuid::text, 'Step ' || k, 'a' || k || 'z', '${CREATED_AT}', $3::uuid, ${BASE}
    FROM generate_series(1, $4::int) t, generate_series(1, $5::int) k`, [prefix, ORIGIN, tasks, items]);
  return Array.from({ length: tasks }, (_, t) => md5Uuid(`${prefix}${t + 1}`));
}

/** `per` chained title edits of task `t` (1-based): each from the previous edit's value, all on the stored base. */
function chainedTitles(id: string, t: number, per: number): Json[] {
  const edits: Json[] = [];
  let from = `Heavy ${t}`;
  for (let e = 1; e <= per; e++) {
    const to = `Heavy ${t} edit ${e}`;
    edits.push(update('task', id, { title: { from, to } }));
    from = to;
  }
  return edits;
}

/**
 * RH1 (decision 009): ordinary title edits on tasks with large checklists. Opt-in only: the bench
 * runs them when DAYFLOW_BENCH_WORKLOADS names them, never by default, and the bench smoke never
 * sees them (it iterates {@link WORKLOADS}). DAYFLOW_BENCH_ITEMS sets the items per task.
 */
export const ROW_HEAVY_WORKLOADS: readonly Workload[] = [
  {
    id: 'W12', title: 'title edits on `size` tasks with DAYFLOW_BENCH_ITEMS (1,000) checklist items each', expected: ['applied'],
    prepare: async (context) => heavyTasks(context, 'w12-', context.size, rowHeavyItems(1_000)),
    build: (_, prepared) => ({ changes: (prepared as string[]).map((id, t) => update('task', id, { title: { from: `Heavy ${t + 1}`, to: `Heavy ${t + 1} edited` } })) }),
  },
  {
    id: 'W13', title: '10 chained title edits per task on `size`/10 tasks with DAYFLOW_BENCH_ITEMS (10,000) checklist items each', expected: ['applied'],
    prepare: async (context) => heavyTasks(context, 'w13-', Math.max(1, Math.ceil(context.size / 10)), rowHeavyItems(10_000)),
    build: ({ size }, prepared) => {
      const tasks = prepared as string[];
      const per = Math.max(1, Math.floor(size / tasks.length));
      return { changes: tasks.flatMap((id, t) => chainedTitles(id, t + 1, per)) };
    },
  },
];
