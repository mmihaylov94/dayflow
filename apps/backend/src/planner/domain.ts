import { catalog } from '../generated/planner-catalog.js';

import {
  adjustment, changed, checkShape, Rejection, requireValid, validId, type Adjustment, type Change, type Entity, type EvaluateOptions,
  type Group, type Result, type Row, type State, type Tombstone,
} from './model.js';
import { resolveLinks, resolveReferences } from './references.js';
import { checkOverlap, date, validateRow } from './validation.js';

export type { Adjustment, AdjustmentCode, Change, Entity, EvaluateOptions, Group, Result, Row, State, Tombstone } from './model.js';

export function progressHundredths(goal: Row, tasks: Row[]): number {
  if (goal.kind === 'numeric') return Number(goal.current_hundredths);
  const completed = tasks.filter(task => task.goal_id === goal.id && task.completed_at !== null);
  return new Set(completed.map(task => task.id)).size * 100;
}

function checkGroup(before: State, group: Group): void {
  const { kind, changes } = group;
  requireValid(['edit', 'content', 'convert', 'schedule', 'completion', 'series', 'delete'].includes(kind));
  requireValid(changes.length && Object.keys(group).every(key =>
    key === 'changes' || key === 'kind' || (kind === 'convert' && key === 'sourceTaskId')));
  const seen = new Set<string>();
  for (const change of changes) {
    checkShape(change);
    const key = change.entity + '/' + change.id;
    requireValid(!seen.has(key));
    seen.add(key);
  }

  const creates = changes.filter(c => c.entity === 'tasks' && c.action === 'create');
  if (kind === 'convert') {
    const sources = changes.filter(c => c.entity === 'task_checklist_items' && c.action === 'delete');
    requireValid(validId(group.sourceTaskId) && creates.length > 0 && sources.length === 1);
    // Never consume a source item if the target ID already names a different task.
    if (creates.some(c => lookup(before, 'tasks', c.id))) throw new Rejection('group_conflict');
  }
  if (kind === 'schedule') {
    const link = changes.find(c => c.entity === 'list_items' && c.action === 'update');
    requireValid(changes.length === 2 && creates.length === 1 && link?.values?.linked_task_id === creates[0]?.id &&
      link?.values?.checked_at === null, 'C3');
    if (lookup(before, 'tasks', creates[0]?.id)) throw new Rejection('group_conflict');
  }
  if (kind === 'content') {
    requireValid(changes.some(c => (c.entity === 'tasks' || c.entity === 'task_series') && c.values?.content_mode !== undefined));
  }
}

function lookup(state: State, entity: Entity, id: unknown): Row | undefined {
  return state[entity].find(row => row.id === id);
}

function marker(state: State, entity: Entity, id: unknown): Tombstone | undefined {
  return state.tombstones.find(t => t.entity === entity && t.id === id);
}

/**
 * §9. The generation cutoff is the stored value before any change in this group, unless the
 * caller supplies the value from before its whole batch (`options.generationCutoff`).
 */
function create(before: State, after: State, change: Change, existing: Row | undefined, options: EvaluateOptions): void {
  const { entity, id, values, generatedUntouched } = change;
  // A create merged against a base by sync arrives here as an update.
  if (existing) return;
  const row: Row = { id, ...catalog.entities[entity].defaults, ...values };
  const series = entity === 'tasks' ? lookup(before, 'task_series', row.series_id) : undefined;
  const occurrence = row.occurrence_date;
  const supplied = entity === 'tasks' && typeof row.series_id === 'string'
    ? options.generationCutoff?.(row.series_id)
    : undefined;
  const cutoff = supplied === undefined ? series?.generated_through : supplied;
  if (generatedUntouched && typeof occurrence === 'string' && typeof cutoff === 'string' && occurrence <= cutoff) {
    throw new Rejection('already_generated');
  }
  const prior = marker(before, entity, id);
  if (prior?.reason === 'deleted') throw new Rejection('deleted');
  if (series && row.completed_at === null && typeof occurrence === 'string' &&
    typeof series.until_date === 'string' && occurrence > series.until_date) {
    throw new Rejection('series_ended');
  }
  validateRow(entity, row, undefined, options.tolerant === true);
  if (prior) after.tombstones = after.tombstones.filter(t => t.entity !== entity || t.id !== id);
  after[entity].push(row);
}

function remove(before: State, after: State, change: Change): void {
  const { entity, id, replaced_by } = change;
  if (marker(before, entity, id)?.reason === 'deleted') return;
  after[entity] = after[entity].filter(row => row.id !== id);
  after.tombstones = after.tombstones.filter(t => t.entity !== entity || t.id !== id);
  after.tombstones.push({ entity, id, reason: 'deleted', replaced_by: replaced_by ?? null });
}

function update(before: State, after: State, change: Change, adjustments: Adjustment[], deleting: Set<Entity>): void {
  const { entity, id, values } = change;
  const old = lookup(before, entity, id);
  const row = lookup(after, entity, id);
  if (!row || !old) throw new Rejection(marker(before, entity, id) ? 'deleted' : 'not_found');
  Object.assign(row, values);

  // C4/C5 delete groups carry the device's reassignments. Derive these
  // from current links below, including links the device never saw. A link
  // already moved elsewhere must survive a stale reassignment or clear.
  if (deleting.has('categories') && values?.category_id !== undefined) {
    row.category_id = old.category_id ?? null;
  }
  if (deleting.has('goals') && values?.goal_id === null) row.goal_id = old.goal_id ?? null;

  if (entity === 'task_series' && changed(old, row, 'generated_through')) {
    requireValid(date(row.generated_through) && typeof old.generated_through === 'string');
    if (row.generated_through < old.generated_through) row.generated_through = old.generated_through;
  }
  validateRow(entity, row, old);

  // M17. Keep the winning link as a whole unit. The other task is still created.
  if (entity === 'list_items' && old.linked_task_id && row.linked_task_id &&
    old.linked_task_id !== row.linked_task_id && lookup(before, 'tasks', old.linked_task_id)) {
    requireValid(validId(row.linked_task_id) && row.checked_at === null, 'C3');
    row.linked_task_id = old.linked_task_id;
    row.checked_at = old.checked_at ?? null;
    adjustments.push(adjustment('link_taken', entity, row));
  }
}

function checkOccurrences(after: State): void {
  const series = new Set(after.task_series.map(row => row.id));
  const keys = new Set<string>();
  for (const task of after.tasks) {
    if (task.series_id === null) continue;
    requireValid(series.has(String(task.series_id)), 'T7');
    const key = String(task.series_id) + '/' + String(task.occurrence_date);
    if (keys.has(key)) throw new Rejection('natural_key_conflict', 'T6');
    keys.add(key);
  }
}

function checkChildren(before: State, after: State, tolerant = false): void {
  const children = [
    ['task_checklist_items', 'tasks', 'task_id'],
    ['series_checklist_items', 'task_series', 'series_id'],
    ['list_items', 'lists', 'list_id'],
  ] as const;
  for (const [entity, parent, field] of children) {
    const parents = new Map(after[parent].map(row => [row.id, row]));
    const previous = new Map(before[parent].map(row => [row.id, row]));
    const items = new Map(before[entity].map(row => [row.id, row]));
    for (const item of after[entity]) {
      const row = parents.get(String(item[field]));
      if (!row && marker(before, parent, item[field])) throw new Rejection('deleted', 'C2');
      requireValid(row, 'C2');
      // V3-09 tolerant creates: C1 (items under a notes task) and the completion pairing are legacy values.
      if (parent === 'lists' || tolerant) continue;
      const old = previous.get(row.id);
      const oldItem = items.get(item.id);
      if (changed(oldItem, item, field) || changed(old, row, 'content_mode')) {
        requireValid(row.content_mode === 'checklist', 'C1');
      }
      if (parent === 'tasks' && item.checked_by_completion &&
        (changed(oldItem, item, field, 'checked_by_completion', 'checked_at') || changed(old, row, 'completed_at'))) {
        requireValid(row.completed_at !== null);
      }
    }
  }
}

/**
 * D-180: `value` is the column's final value, after any later rewrite of the same row (a kept M17
 * link whose task this group deletes ends null). One index per entity keeps this linear.
 */
function finalValues(after: State, adjustments: Adjustment[]): void {
  const indexes = new Map<Entity, Map<string, Row>>();
  for (const entry of adjustments) {
    let index = indexes.get(entry.entity);
    if (!index) {
      index = new Map(after[entry.entity].map(row => [row.id, row]));
      indexes.set(entry.entity, index);
    }
    entry.value = index.get(entry.id)?.[entry.field] ?? null;
  }
}

/**
 * Evaluate one already-merged operation or atomic group over the caller's
 * account-scoped validation neighborhood. No change escapes on failure.
 */
export function evaluate(before: State, group: Group, options: EvaluateOptions = {}): Result {
  try {
    checkGroup(before, group);
    const after = structuredClone(before);
    const adjustments: Adjustment[] = [];
    const deleting = new Set(group.changes.filter(c => c.action === 'delete').map(c => c.entity));
    // A generated parent already on the server is a noop, including its
    // generated checklist copies. Never re-add a locally deleted child.
    const alreadyPresent = new Set(group.changes
      .filter(c => c.entity === 'tasks' && c.generatedUntouched && lookup(before, 'tasks', c.id))
      .map(c => c.id));
    for (const change of group.changes) {
      const { entity, id, action } = change;
      // D-94. Save the new task even when the source disappeared or moved.
      // Only remove an item still belonging to the original parent.
      if (group.kind === 'convert' && entity === 'task_checklist_items' && action === 'delete' &&
        lookup(before, entity, id)?.task_id !== group.sourceTaskId) continue;
      if (entity === 'task_checklist_items' && action === 'create' &&
        alreadyPresent.has(String(change.values?.task_id))) continue;
      if (action === 'delete') remove(before, after, change);
      else if (action === 'create') create(before, after, change, lookup(before, entity, id), options);
      else update(before, after, change, adjustments, deleting);
    }

    const priorSeries = new Map(before.task_series.map(row => [row.id, row]));
    for (const row of after.task_series) {
      const old = priorSeries.get(row.id);
      if (changed(old, row, 'anchor_date', 'start_date', 'until_date', 'generated_through')) checkOverlap(row, after.task_series);
    }
    checkOccurrences(after);
    checkChildren(before, after, options.tolerant === true);
    resolveReferences(before, after, adjustments);
    resolveLinks(before, after, adjustments);
    finalValues(after, adjustments);
    return { ok: true, after, adjustments };
  } catch (error) {
    if (!(error instanceof Rejection)) throw error;
    return { ok: false, code: error.message, rule: error.rule, current: before, intent: group };
  }
}
