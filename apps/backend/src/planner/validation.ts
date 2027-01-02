import { catalog } from '../generated/planner-catalog.js';

import { changed, requireValid, validId, type Entity, type Row, type Value } from './model.js';
import { validKey } from './ordering.js';

const { vocabulary, limits } = catalog;
const day = 86_400_000;

function member(value: unknown, choices: readonly string[]): boolean {
  return typeof value === 'string' && choices.includes(value);
}

function integer(value: unknown, min: number, max: number): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= min && value <= max;
}

// Match Kotlin Char.isWhitespace, including nonbreaking spaces and control separators.
function trim(value: string): string {
  function whitespace(index: number) {
    const code = value.charCodeAt(index);
    return (code >= 9 && code <= 13) || (code >= 28 && code <= 31) || /\p{Z}/u.test(value.charAt(index));
  }
  let start = 0;
  let end = value.length;
  while (start < end && whitespace(start)) start++;
  while (end > start && whitespace(end - 1)) end--;
  return value.slice(start, end);
}

export function nameKey(value: string): string {
  return trim(value).toLowerCase();
}

function text(value: unknown, max: number): value is string {
  return typeof value === 'string' && value.length > 0 && value === trim(value) && [...value].length <= max;
}

// UTC only supplies a timezone-free Gregorian day number and weekday for ISO dates.
// Never apply a local offset to a calendar date, planned time or reminder.
export function date(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\d$/.test(value) || value.startsWith('0000')) return false;
  const ms = Date.parse(value);
  return Number.isFinite(ms) && new Date(ms).toISOString().slice(0, 10) === value;
}

function time(value: unknown): boolean {
  return typeof value === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(value);
}

function instant(value: unknown): boolean {
  return typeof value === 'string' && date(value.slice(0, 10)) &&
    /^\d{4}-\d\d-\d\dT([01]\d|2[0-3]):[0-5]\d:[0-5]\d(\.\d{1,3})?Z$/.test(value);
}

function weekday(ms: number): number {
  return new Date(ms).getUTCDay() || 7;
}

/**
 * V3-09 tolerant task checks (backup rules): only values the app's task read parses. The week and
 * planned day must be dates and a series task needs an occurrence date (a hard link); T1, T2's
 * Monday and range rules, T3 and an occurrence date without a series are tolerated.
 */
function tolerantTask(row: Row): void {
  const { week_start: week, due_date: due, series_id: series, occurrence_date: occurrence, reminder_at: reminder } = row;
  requireValid(week === null || date(week), 'T2');
  requireValid(due === null || date(due), 'T2');
  requireValid(occurrence === null || date(occurrence), 'T4');
  requireValid(series === null || (validId(series) && date(occurrence)), 'T4');
  requireValid(row.goal_id === null || validId(row.goal_id), 'C5');
  if (reminder !== null) {
    requireValid(typeof reminder === 'string' && date(reminder.slice(0, 10)) && reminder[10] === 'T' && time(reminder.slice(11)));
  }
}

function task(row: Row, old?: Row): void {
  const { week_start: week, due_date: due, planned_time: planned, series_id: series,
    occurrence_date: occurrence, reminder_at: reminder } = row;

  if (changed(old, row, 'planned_time', 'due_date')) requireValid(planned === null || due !== null, 'T1');
  if (changed(old, row, 'week_start', 'due_date')) {
    requireValid(week === null || (date(week) && weekday(Date.parse(week)) === 1), 'T2');
    requireValid(due === null || date(due), 'T2');
    if (week && due) requireValid(week <= due && Date.parse(due) - Date.parse(week) < 7 * day, 'T2');
  }
  if (changed(old, row, 'series_id', 'week_start')) requireValid(series === null || week !== null, 'T3');
  if (changed(old, row, 'series_id', 'occurrence_date')) {
    requireValid(series === null ? occurrence === null : date(occurrence), 'T4');
    requireValid(series === null || validId(series), 'T7');
  }
  if (changed(old, row, 'goal_id')) requireValid(row.goal_id === null || validId(row.goal_id), 'C5');
  if (changed(old, row, 'reminder_at') && reminder !== null) {
    requireValid(typeof reminder === 'string' && date(reminder.slice(0, 10)) && reminder[10] === 'T' && time(reminder.slice(11)));
  }
}

function weekGrid(value: unknown): number[] {
  requireValid(typeof value === 'string' && /^[1-7](,[1-7]){0,6}$/.test(value), 'S1');
  const days = value.split(',').map(Number);
  requireValid(days.every((n, i) => n > (days[i - 1] ?? 0)), 'S1');
  return days;
}

// As in nthOccurrenceDate, skip complete weeks then count at most six days.
function countEnd(anchor: string, count: number, rule: Value | undefined, weekdays: Value | undefined): string {
  let ms = Date.parse(anchor);
  if (rule === 'weekdays') {
    const grid = weekGrid(weekdays);
    requireValid(grid.includes(weekday(ms)), 'S3');
    ms += 7 * day * Math.floor((count - 1) / grid.length);
    let remaining = (count - 1) % grid.length;
    while (remaining > 0) {
      ms += day;
      if (grid.includes(weekday(ms))) remaining--;
    }
  } else {
    ms += day * (count - 1) * (rule === 'weekly' ? 7 : 1);
  }
  return new Date(ms).toISOString().slice(0, 10);
}

function series(row: Row, old?: Row): void {
  const { repeat_rule: rule, weekdays, anchor_date: anchor, until_date: until, end_count: count,
    reminder_offset_days: offset, reminder_time: reminder, due_offset_days: due } = row;
  if (!old) requireValid(validId(row.chain_id));
  if (changed(old, row, 'repeat_rule', 'weekdays')) {
    requireValid(member(rule, vocabulary.repeat_rule), 'S1');
    if (rule === 'weekdays') weekGrid(weekdays);
    else requireValid(weekdays === null, 'S1');
  }
  if (changed(old, row, 'reminder_offset_days', 'reminder_time')) {
    requireValid((offset === null && reminder === null) || (integer(offset, -6, 6) && time(reminder)), 'S2');
  }
  if (changed(old, row, 'start_date')) requireValid(date(row.start_date));
  if (changed(old, row, 'anchor_date', 'generated_through')) {
    requireValid(date(anchor) && date(row.generated_through) && row.generated_through >= anchor);
  }
  if (changed(old, row, 'due_offset_days', 'planned_time')) {
    requireValid(due === null ? row.planned_time === null : integer(due, 0, 6));
  }
  if (changed(old, row, 'until_date', 'anchor_date', 'repeat_rule', 'weekdays', 'end_count')) {
    requireValid(date(anchor) && (until === null || date(until)), 'S3');
    if (old && old.until_date !== until) {
      // Splits and stops can end even before the anchor. They clear an After N count.
      requireValid(typeof until === 'string' && (old.until_date === null ||
        (typeof old.until_date === 'string' && until < old.until_date)), 'S4');
      requireValid(count === null, 'S3');
    }
    if (count !== null) {
      requireValid(integer(count, 1, limits.count) && until === countEnd(anchor, count, rule, weekdays), 'S3');
    } else if (rule === 'weekdays' && changed(old, row, 'anchor_date', 'repeat_rule', 'weekdays')) {
      // Stopping a legacy uncounted piece leaves its original grid untouched.
      requireValid(weekGrid(weekdays).includes(weekday(Date.parse(anchor))), 'S1');
    }
  }
}

/** I-1 uses the piece's position in the chain, even for an anchor moved before the split. */
export function checkOverlap(row: Row, siblings: Row[]): void {
  const start = (r: Row) => Math.max(Date.parse(String(r.start_date)), Date.parse(String(r.anchor_date)));
  const end = (r: Row) => r.until_date === null ? Infinity : Date.parse(String(r.until_date));
  for (const other of siblings) {
    if (other.chain_id !== row.chain_id || other.id === row.id) continue;
    const last = Math.min(end(row), end(other));
    if (last < Math.max(start(row), start(other))) continue;
    requireValid(last <= Date.parse(String(row.generated_through)) && last <= Date.parse(String(other.generated_through)), 'S5');
  }
}

/** The goal columns that only an outcome goal may set (protocol 2, D-218). */
const OUTCOME_COLUMNS = ['status', 'description', 'plan', 'start_date', 'target_date'] as const;

/** A goal description or plan: as task notes, with line breaks kept. A blank text is stored as null. */
function goalText(value: unknown, tolerant: boolean): boolean {
  if (value === null) return true;
  return typeof value === 'string' && (tolerant || (trim(value) !== '' && [...value].length <= limits.goal_text));
}

function goal(row: Row, old?: Row, tolerant = false): void {
  const outcome = row.kind === 'outcome';
  // An outcome has no amount: target 0 and no unit. Other kinds are checked as before.
  if (changed(old, row, 'kind', 'target_hundredths') || (outcome && changed(old, row, 'unit'))) {
    requireValid(member(row.kind, vocabulary.goal_kind) && (outcome
      ? row.target_hundredths === 0 && row.unit === null
      : integer(row.target_hundredths, 1, limits.hundredths) &&
        (row.kind !== 'linked_tasks' || row.target_hundredths % 100 === 0)), 'G1');
  }
  if (changed(old, row, 'kind', 'current_hundredths')) {
    requireValid(integer(row.current_hundredths, 0, limits.hundredths), 'G2');
  }
  if (changed(old, row, 'unit')) requireValid(row.unit === null || text(row.unit, limits.unit), 'G3');
  if (changed(old, row, 'kind', ...OUTCOME_COLUMNS)) {
    // An outcome never turns into another kind, nor another kind into an outcome.
    requireValid(!old || outcome === (old.kind === 'outcome'), 'G4');
    const defaults: Row = { id: row.id, ...catalog.entities.goals.defaults };
    requireValid(outcome || OUTCOME_COLUMNS.every(column => (row[column] ?? defaults[column]) === defaults[column]), 'G4');
  }
  if (!outcome) return;
  if (changed(old, row, 'status')) requireValid(member(row.status, vocabulary.goal_status), 'G5');
  if (changed(old, row, 'start_date', 'target_date')) {
    const { start_date: start, target_date: target } = row;
    requireValid((start === null || date(start)) && (target === null || date(target)), 'G5');
    if (start !== null && target !== null) requireValid(start <= target, 'G5');
  }
  if (changed(old, row, 'description')) requireValid(goalText(row.description, tolerant));
  if (changed(old, row, 'plan')) requireValid(goalText(row.plan, tolerant));
}

/** One of the 32 named colors, or a custom one as upper-case `#RRGGBB` (protocol 2, D-220). */
const CUSTOM_COLOR = new RegExp(catalog.patterns.color);

function color(value: unknown): boolean {
  return member(value, vocabulary.color) || (typeof value === 'string' && CUSTOM_COLOR.test(value));
}

/**
 * Changed inputs only. Inputs shared across rules are compared separately per rule. `tolerant`
 * (V3-09 migration creates only, never with `old`) applies the backup rule set instead.
 */
export function validateRow(entity: Entity, row: Row, old?: Row, tolerant = false): void {
  if (tolerant && !old) {
    tolerantRow(entity, row);
    return;
  }
  if (!old) requireValid(instant(row.created_at));
  for (const field of ['completed_at', 'reopened_at', 'checked_at']) {
    if (field in row && changed(old, row, field)) requireValid(row[field] === null || instant(row[field]));
  }
  if ('title' in row && changed(old, row, 'title')) requireValid(text(row.title, limits.name));
  if ('name' in row && changed(old, row, 'name')) {
    if (entity === 'categories') requireValid(text(row.name, limits.category), 'C6');
    else requireValid(text(row.name, limits.name));
  }
  if ('sort_key' in row && changed(old, row, 'sort_key')) requireValid(validKey(row.sort_key));
  if ('source_list_id' in row && changed(old, row, 'source_list_id', 'source_item_id')) {
    requireValid((row.source_list_id === null && row.source_item_id === null) ||
      (validId(row.source_list_id) && validId(row.source_item_id)));
  }
  if (entity === 'tasks' || entity === 'task_series') {
    if (changed(old, row, 'category_id')) requireValid(validId(row.category_id, true), 'C4');
    if (changed(old, row, 'priority')) requireValid(member(row.priority, vocabulary.priority));
    if (changed(old, row, 'content_mode')) requireValid(member(row.content_mode, vocabulary.content_mode));
    if (changed(old, row, 'content_mode', 'notes') && row.content_mode === 'checklist') {
      requireValid(row.notes === null, 'T5');
    }
    if (changed(old, row, 'notes') && row.notes !== null) {
      requireValid(typeof row.notes === 'string' && trim(row.notes) && [...row.notes].length <= limits.notes);
    }
    if (changed(old, row, 'planned_time') && row.planned_time !== null) requireValid(time(row.planned_time));
    if (entity === 'tasks') task(row, old);
    else series(row, old);
  }
  if (entity === 'categories') {
    if (changed(old, row, 'icon')) requireValid(member(row.icon, vocabulary.icon));
    if (changed(old, row, 'color')) requireValid(color(row.color));
  }
  if (entity === 'goals') goal(row, old);
  if (entity === 'lists' && !old) requireValid(member(row.kind, vocabulary.list_kind));
  if (entity === 'task_checklist_items' && changed(old, row, 'checked_by_completion', 'checked_at')) {
    requireValid(typeof row.checked_by_completion === 'boolean' && (!row.checked_by_completion || row.checked_at !== null));
  }
}

/**
 * V3-09: the backup rule set for a created row (BACKUP_FORMAT "Strictness"): parseable instants,
 * dates and times, known category, priority and content-mode IDs, the series values generation
 * parses (S1 to S3), goals (G1 to G5), a known list kind, non-blank category names and storable sort
 * keys (a database CHECK). Not checked, stored unchanged: text lengths, T1, T2's week rules, T3,
 * T5, an occurrence date without a series, an unknown category color, a blank goal description or
 * plan and the `checked_by_completion` pairing.
 */
function tolerantRow(entity: Entity, row: Row): void {
  requireValid(instant(row.created_at));
  for (const field of ['completed_at', 'reopened_at', 'checked_at']) {
    if (field in row) requireValid(row[field] === null || instant(row[field]));
  }
  if ('title' in row) requireValid(typeof row.title === 'string' && row.title.isWellFormed());
  if ('name' in row) {
    if (entity === 'categories') requireValid(typeof row.name === 'string' && trim(row.name) !== '', 'C6');
    else requireValid(typeof row.name === 'string');
  }
  if ('sort_key' in row) requireValid(validKey(row.sort_key));
  if ('source_list_id' in row) {
    requireValid((row.source_list_id === null || validId(row.source_list_id)) && (row.source_item_id === null || validId(row.source_item_id)));
  }
  if (entity === 'tasks' || entity === 'task_series') {
    requireValid(validId(row.category_id, true), 'C4');
    requireValid(member(row.priority, vocabulary.priority));
    requireValid(member(row.content_mode, vocabulary.content_mode));
    requireValid(row.notes === null || typeof row.notes === 'string');
    requireValid(row.planned_time === null || time(row.planned_time));
    if (entity === 'tasks') tolerantTask(row);
    else series(row);
  }
  if (entity === 'categories') {
    requireValid(member(row.icon, vocabulary.icon));
    requireValid(typeof row.color === 'string');
  }
  if (entity === 'goals') goal(row, undefined, true);
  if (entity === 'lists') requireValid(member(row.kind, vocabulary.list_kind));
  if (entity === 'task_checklist_items') requireValid(typeof row.checked_by_completion === 'boolean');
}
