// Seeding for the push benchmark (V3-07 F002, plan 028 §A2). The template account is built with
// set-based INSERT … SELECT generate_series in the run schema; a noise account is a clone of it;
// every measured run clones the template into a fresh account with its own device and session
// and deletes that account afterwards. Entity IDs are md5-derived UUIDs, so the workloads know
// them without reading the database (`ids`). Nothing here prints or stores a connection detail.
import { createHash, randomBytes, randomUUID } from 'node:crypto';

import type { Client } from 'pg';

/** The revision of every seeded row and the template's last_revision. */
export const SEED_REVISION = 100;
export const CREATED_AT = '2027-01-01T22:15:00.000Z';
/** Template shape (plan 026 §A2). */
export const TEMPLATE = {
  categories: 20,
  goals: 5,
  lists: 30,
  listItems: 50,
  series: 200,
  /** Occurrences per series (tasks 1 … series × occurrences are occurrences). */
  occurrences: 20,
  tasks: 20_000,
  tombstones: 5_000,
} as const;
/** Tasks after the occurrences: 4001 … 20000. */
export const FIRST_PLAIN_TASK = TEMPLATE.series * TEMPLATE.occurrences + 1;

/** Planner tables in foreign-key order; tombstones last. */
export const PLANNER_TABLES = [
  'categories', 'goals', 'lists', 'task_series', 'tasks', 'task_checklist_items', 'series_checklist_items', 'list_items', 'tombstones',
] as const;
export type PlannerTable = (typeof PLANNER_TABLES)[number];

/** PostgreSQL `md5(seed)::uuid` as text. */
export function md5Uuid(seed: string): string {
  const h = createHash('md5').update(seed).digest('hex');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
}

/** Template IDs, equal to the SQL below. */
export const ids = {
  category: (k: number): string => (k === 1 ? 'work_tasks' : md5Uuid(`cat${k}`)),
  goal: (k: number): string => md5Uuid(`goal${k}`),
  series: (s: number): string => md5Uuid(`ser${s}`),
  seriesItem: (s: number, j: number): string => md5Uuid(`sci${s}-${j}`),
  task: (i: number): string => md5Uuid(`task${i}`),
  item: (i: number, j: number): string => md5Uuid(`tci${i}-${j}`),
  list: (l: number): string => md5Uuid(`list${l}`),
  listItem: (l: number, j: number): string => md5Uuid(`li${l}-${j}`),
};

/** Category index of plain task i and of series s (1-based, 1 = work_tasks). */
export const categoryOfTask = (i: number): number => 1 + (i % TEMPLATE.categories);
export const categoryOfSeries = (s: number): number => 1 + (s % TEMPLATE.categories);
/** Plain task i: notes mode (no items) when i % 4 = 0; items (i, 1), (i, 2) when i % 3 = 0, (i, 3) when i % 5 = 0. */
export const isNotesTask = (i: number): boolean => i % 4 === 0;
export const isCompleted = (i: number): boolean => i % 10 === 0;
export const COMPLETED_AT = '2027-01-05T10:00:00.000Z';

function day(base: string, days: number): string {
  return new Date(Date.parse(`${base}T00:00:00.000Z`) + days * 86_400_000).toISOString().slice(0, 10);
}
/** The Monday on or before `date`. */
export function mondayOf(date: string): string {
  const weekday = new Date(`${date}T00:00:00.000Z`).getUTCDay() || 7;
  return day(date, 1 - weekday);
}
export { day as addDays };
/** Week and due date of plain task i. */
export function plainSchedule(i: number): { week_start: string; due_date: string } {
  const week = day('2027-01-04', 7 * (i % 50));
  return { week_start: week, due_date: day(week, i % 7) };
}
/** Piece A (odd s) runs 2027-01-04 … 2027-02-28; piece B (even s, same chain) from 2027-03-01, open-ended. */
export function seriesShape(s: number): { chain: string; start: string; until: string | null; generatedThrough: string } {
  return s % 2 === 1
    ? { chain: ids.series(s), start: '2027-01-04', until: '2027-02-28', generatedThrough: '2027-01-23' }
    : { chain: ids.series(s - 1), start: '2027-03-01', until: null, generatedThrough: '2027-03-20' };
}

const CATEGORY_ID = (k: string): string => `CASE WHEN ${k} = 1 THEN 'work_tasks' ELSE md5('cat' || ${k})::uuid::text END`;

/** The set-based template inserts; $1 = account, $2 = origin device. */
const TEMPLATE_SQL = [
  `INSERT INTO categories (account_id, id, name, name_key, icon, color, sort_key, created_at, origin_device_id, revision)
   SELECT $1::uuid, ${CATEGORY_ID('k')}, 'Category ' || k, 'category ' || k, 'label', 'plum', 'a' || k || 'z', '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.categories}) k`,
  `INSERT INTO goals (account_id, id, name, kind, target_hundredths, current_hundredths, unit, created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('goal' || k)::uuid::text, 'Goal ' || k, 'numeric', 10000, 0, 'km', '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.goals}) k`,
  `INSERT INTO lists (account_id, id, name, kind, created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('list' || l)::uuid::text, 'List ' || l, 'list', '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.lists}) l`,
  `INSERT INTO task_series (account_id, id, chain_id, title, category_id, notes, repeat_rule, anchor_date, start_date, until_date,
     generated_through, reminder_offset_days, reminder_time, content_mode, weekdays, due_offset_days, priority, planned_time, end_count,
     created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('ser' || s)::uuid::text,
     CASE WHEN s % 2 = 1 THEN md5('ser' || s)::uuid::text ELSE md5('ser' || (s - 1))::uuid::text END,
     'Series ' || s, ${CATEGORY_ID('(1 + s % ' + TEMPLATE.categories + ')')}, NULL, 'daily',
     CASE WHEN s % 2 = 1 THEN DATE '2027-01-04' ELSE DATE '2027-03-01' END,
     CASE WHEN s % 2 = 1 THEN DATE '2027-01-04' ELSE DATE '2027-03-01' END,
     CASE WHEN s % 2 = 1 THEN DATE '2027-02-28' ELSE NULL END,
     CASE WHEN s % 2 = 1 THEN DATE '2027-01-23' ELSE DATE '2027-03-20' END,
     NULL, NULL, 'checklist', NULL, 0, 'medium', NULL, NULL, '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.series}) s`,
  `INSERT INTO tasks (account_id, id, title, category_id, notes, week_start, completed_at, due_date, series_id, occurrence_date,
     reminder_at, reopened_at, content_mode, priority, planned_time, goal_id, created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('task' || i)::uuid::text, CASE WHEN s IS NULL THEN 'Task ' || i ELSE 'Series ' || s END,
     ${CATEGORY_ID(`(1 + coalesce(s, i) % ${TEMPLATE.categories})`)},
     CASE WHEN s IS NULL AND i % 4 = 0 THEN 'Note ' || i END,
     CASE WHEN s IS NULL THEN DATE '2027-01-04' + 7 * (i % 50) ELSE occ - (extract(isodow FROM occ)::int - 1) END,
     CASE WHEN s IS NULL AND i % 10 = 0 THEN TIMESTAMPTZ '${COMPLETED_AT}' END,
     CASE WHEN s IS NULL THEN DATE '2027-01-04' + 7 * (i % 50) + i % 7 ELSE occ END,
     CASE WHEN s IS NOT NULL THEN md5('ser' || s)::uuid::text END, occ,
     NULL, NULL, CASE WHEN s IS NOT NULL OR i % 4 <> 0 THEN 'checklist' ELSE 'notes' END, 'medium', NULL, NULL,
     '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.tasks}) i
   CROSS JOIN LATERAL (SELECT CASE WHEN i < ${FIRST_PLAIN_TASK} THEN (i - 1) / ${TEMPLATE.occurrences} + 1 END AS s) series
   CROSS JOIN LATERAL (SELECT CASE WHEN s IS NOT NULL THEN
       (CASE WHEN s % 2 = 1 THEN DATE '2027-01-04' ELSE DATE '2027-03-01' END) + (i - 1) % ${TEMPLATE.occurrences} END AS occ) occurrence`,
  `INSERT INTO task_checklist_items (account_id, id, task_id, title, sort_key, checked_at, checked_by_completion, source_list_id, source_item_id,
     created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('tci' || i || '-' || j)::uuid::text, md5('task' || i)::uuid::text, 'Step ' || j, 'a' || j || 'z', NULL, false, NULL, NULL,
     '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(${FIRST_PLAIN_TASK}, ${TEMPLATE.tasks}) i CROSS JOIN generate_series(1, 3) j
   WHERE i % 4 <> 0 AND (j = 1 OR (j = 2 AND i % 3 = 0) OR (j = 3 AND i % 5 = 0))`,
  `INSERT INTO series_checklist_items (account_id, id, series_id, title, sort_key, source_list_id, source_item_id, created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('sci' || s || '-' || j)::uuid::text, md5('ser' || s)::uuid::text, 'Step ' || j, 'a' || j || 'z', NULL, NULL,
     '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.series}) s CROSS JOIN generate_series(1, 2) j`,
  `INSERT INTO list_items (account_id, id, list_id, title, sort_key, checked_at, linked_task_id, created_at, origin_device_id, revision)
   SELECT $1::uuid, md5('li' || l || '-' || j)::uuid::text, md5('list' || l)::uuid::text, 'Item ' || j, 'a' || j || 'z', NULL, NULL,
     '${CREATED_AT}', $2::uuid, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.lists}) l CROSS JOIN generate_series(1, ${TEMPLATE.listItems}) j`,
  `INSERT INTO tombstones (account_id, id, entity, reason, replaced_by, revision)
   SELECT $1::uuid, md5('dead' || k)::uuid::text, 'tasks', 'deleted', NULL, ${SEED_REVISION}
   FROM generate_series(1, ${TEMPLATE.tombstones}) k`,
];

async function newAccount(sql: Client): Promise<string> {
  const id = randomUUID();
  await sql.query('INSERT INTO accounts (id) VALUES ($1::uuid)', [id]);
  return id;
}

/** Creates the template account and returns its ID; the caller runs ANALYZE afterwards. */
export async function seedTemplate(sql: Client): Promise<string> {
  const account = await newAccount(sql);
  const origin = randomUUID();
  for (const statement of TEMPLATE_SQL) await sql.query(statement, statement.includes('$2') ? [account, origin] : [account]);
  await sql.query(`INSERT INTO account_sync (account_id, last_revision, data_generation, pruned_through) VALUES ($1::uuid, ${SEED_REVISION}, 1, 0)`, [account]);
  return account;
}

const columnCache = new Map<string, string[]>();

async function columnsOf(sql: Client, schema: string, table: string): Promise<string[]> {
  const key = `${schema}.${table}`;
  const cached = columnCache.get(key);
  if (cached) return cached;
  const { rows } = await sql.query<{ name: string }>(
    'SELECT column_name AS name FROM information_schema.columns WHERE table_schema = $1 AND table_name = $2 AND column_name <> $3 ORDER BY ordinal_position',
    [schema, table, 'account_id'],
  );
  const columns = rows.map((row) => `"${row.name}"`);
  columnCache.set(key, columns);
  return columns;
}

/** A copy of every planner row and the sync state of `template` under a new account. */
export async function cloneAccount(sql: Client, schema: string, template: string): Promise<string> {
  const account = await newAccount(sql);
  for (const table of PLANNER_TABLES) {
    const columns = (await columnsOf(sql, schema, table)).join(', ');
    await sql.query(`INSERT INTO ${table} (account_id, ${columns}) SELECT $1::uuid, ${columns} FROM ${table} WHERE account_id = $2::uuid`, [account, template]);
  }
  await sql.query(
    `INSERT INTO account_sync (account_id, last_revision, data_generation, pruned_through)
     SELECT $1::uuid, last_revision, data_generation, pruned_through FROM account_sync WHERE account_id = $2::uuid`,
    [account, template],
  );
  return account;
}

export interface BenchDevice {
  installationId: string;
  token: string;
}

/** A device with a session valid for 30 days, renewed now (so a push never renews it). */
export async function addDevice(sql: Client, account: string): Promise<BenchDevice> {
  const installationId = randomUUID();
  const token = randomBytes(32).toString('base64url');
  const now = Date.now();
  await sql.query('INSERT INTO devices (installation_id, account_id) VALUES ($1::uuid, $2::uuid)', [installationId, account]);
  await sql.query(
    `INSERT INTO sessions (installation_id, token_hash, created_at, renewed_at, expires_at, absolute_expires_at)
     VALUES ($1::uuid, $2, $3, $3, $4, $5)`,
    [installationId, createHash('sha256').update(token).digest('hex'), new Date(now), new Date(now + 30 * 86_400_000), new Date(now + 300 * 86_400_000)],
  );
  return { installationId, token };
}

/** Deletes an account; every planner, sync and device row cascades. */
export async function deleteAccount(sql: Client, account: string): Promise<void> {
  await sql.query('DELETE FROM accounts WHERE id = $1::uuid', [account]);
}

/** What a rolled-back push must leave unchanged. */
export interface AccountSnapshot {
  lastRevision: string;
  processed: number;
  rows: Record<string, number>;
}

export async function snapshotAccount(sql: Client, account: string): Promise<AccountSnapshot> {
  const counts = PLANNER_TABLES.map((table) => `(SELECT count(*)::int FROM ${table} WHERE account_id = $1::uuid) AS ${table}`).join(', ');
  const { rows } = await sql.query<Record<string, number | string>>(
    `SELECT (SELECT last_revision::text FROM account_sync WHERE account_id = $1::uuid) AS last_revision,
       (SELECT count(*)::int FROM sync_processed_ops WHERE account_id = $1::uuid) AS processed, ${counts}`,
    [account],
  );
  const row = rows[0] ?? {};
  return {
    lastRevision: String(row['last_revision']),
    processed: Number(row['processed']),
    rows: Object.fromEntries(PLANNER_TABLES.map((table) => [table, Number(row[table])])),
  };
}

/** pg_total_relation_size of every table in the run schema, in bytes. */
export async function tableSizes(sql: Client, schema: string): Promise<Record<string, number>> {
  const { rows } = await sql.query<{ name: string; bytes: string }>(
    `SELECT c.relname AS name, pg_total_relation_size(c.oid)::text AS bytes FROM pg_class c
     JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = $1 AND c.relkind = 'r' ORDER BY c.relname`,
    [schema],
  );
  return Object.fromEntries(rows.map((row) => [row.name, Number(row.bytes)]));
}

/**
 * ANALYZE of the planner tables (F002 H3): a freshly cloned or grown account is otherwise unknown
 * to the statistics, and the planner then picks any account-prefixed index and filters the whole
 * account instead of using the primary key. Production accounts grow through pushes, which
 * autovacuum's ANALYZE follows.
 */
export async function analyzePlanner(sql: Client): Promise<void> {
  for (const table of PLANNER_TABLES) await sql.query(`ANALYZE ${table}`);
}

/** VACUUM (ANALYZE) or ANALYZE of every table in the run schema (outside a transaction). */
export async function maintain(sql: Client, schema: string, vacuum: boolean): Promise<void> {
  const { rows } = await sql.query<{ name: string }>(
    `SELECT c.relname AS name FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE n.nspname = $1 AND c.relkind = 'r'`,
    [schema],
  );
  for (const { name } of rows) await sql.query(`${vacuum ? 'VACUUM (ANALYZE)' : 'ANALYZE'} "${schema}"."${name.replace(/"/g, '""')}"`);
}
