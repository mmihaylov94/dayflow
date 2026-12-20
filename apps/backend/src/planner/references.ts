import { catalog } from '../generated/planner-catalog.js';

import { changed, requireValid, validId, type Adjustment, type Row, type State } from './model.js';
import { compareOrder } from './ordering.js';
import { nameKey } from './validation.js';

function nextName(name: string, keys: Set<string>): string {
  const base = [...name];
  // Truncation can recreate the original name. Try one more suffix than occupied keys.
  for (let n = 2; n <= keys.size + 2; n++) {
    const suffix = ' (' + n + ')';
    const candidate = base.slice(0, catalog.limits.category - suffix.length).join('').trimEnd() + suffix;
    if (!keys.has(nameKey(candidate))) return candidate;
  }
  throw new Error('No available category name');
}

function resolveNames(before: State, after: State, adjustments: Adjustment[]): void {
  const previous = new Map(before.categories.map(row => [row.id, row]));
  const keys = new Set<string>();
  const edited: Row[] = [];
  for (const row of after.categories) {
    if (changed(previous.get(row.id), row, 'name')) edited.push(row);
    else keys.add(String(row.name_key));
  }
  for (const row of edited) {
    requireValid(typeof row.name === 'string', 'C6');
    if (keys.has(nameKey(row.name))) {
      row.name = nextName(row.name, keys);
      adjustments.push({ entity: 'categories', id: row.id, code: 'name_taken' });
    }
    row.name_key = nameKey(row.name);
    keys.add(row.name_key);
  }
  requireValid(keys.size === after.categories.length, 'C6');
}

// C4–C6. Each index is confined to the caller's account. Missing or expired
// history resolves to the first live category. A cycle is never a fallback.
export function resolveReferences(before: State, after: State, adjustments: Adjustment[]): void {
  requireValid(after.categories.length > 0, 'C6');
  resolveNames(before, after, adjustments);
  const live = new Set(after.categories.map(row => row.id));
  const history = new Map(after.tombstones.filter(t => t.entity === 'categories').map(t => [t.id, t.replaced_by]));
  const resolved = new Map<string, string>();
  let fallback: string | undefined;
  function replacement(id: string): string {
    const seen = new Set<string>();
    let target: string | null = id;
    while (target && !live.has(target) && !resolved.has(target)) {
      requireValid(!seen.has(target), 'C6');
      seen.add(target);
      target = history.get(target) ?? null;
    }
    if (!target && !fallback) {
      const first = after.categories.reduce((a, b) => compareOrder(
        { id: a.id, sort_key: String(a.sort_key) }, { id: b.id, sort_key: String(b.sort_key) },
      ) <= 0 ? a : b);
      fallback = first.id;
    }
    const result = target ? resolved.get(target) ?? target : fallback;
    requireValid(result, 'C6');
    for (const key of seen) resolved.set(key, result);
    return result;
  }

  const prior = new Set(before.tombstones.filter(t => t.entity === 'categories' && t.reason === 'deleted').map(t => t.id));
  for (const [id, target] of history) {
    if (prior.has(id) || target === null) continue;
    // A new delete must name a known replacement, even when it moves no tasks.
    requireValid(target && (live.has(target) || history.has(target)), 'C6');
    replacement(id);
  }

  const goals = new Set(after.goals.map(row => row.id));
  for (const entity of ['tasks', 'task_series'] as const) {
    for (const row of after[entity]) {
      if (typeof row.category_id === 'string' && !live.has(row.category_id)) {
        row.category_id = replacement(row.category_id);
        adjustments.push({ entity, id: row.id, code: 'category_replaced' });
      }
      if (entity === 'tasks' && typeof row.goal_id === 'string' && !goals.has(row.goal_id)) {
        row.goal_id = null;
        adjustments.push({ entity, id: row.id, code: 'goal_deleted' });
      }
    }
  }
}

/** C3. Preserve established links before considering new claims, even in a race. */
export function resolveLinks(before: State, after: State, adjustments: Adjustment[]): void {
  const previous = new Map(before.list_items.map(row => [row.id, row]));
  const tasks = new Map(before.tasks.map(row => [row.id, row]));
  const live = new Set(after.tasks.map(row => row.id));
  const lists = new Map(after.lists.map(row => [row.id, row]));
  const claimed = new Set<string>();
  const claims: Row[] = [];
  for (const row of after.list_items) {
    const old = previous.get(row.id);
    const task = row.linked_task_id;
    if (typeof task === 'string' && tasks.has(task) && !live.has(task)) {
      row.linked_task_id = null;
      // D-46: once detached the item displays the task's last completion.
      row.checked_at = tasks.get(task)?.completed_at ?? null;
    }
    if (changed(old, row, 'list_id', 'linked_task_id', 'checked_at')) {
      const list = lists.get(String(row.list_id));
      requireValid(list, 'C2');
      requireValid(list.kind === 'list' || (row.linked_task_id === null && row.checked_at === null), 'C3');
      if (row.linked_task_id !== null) {
        requireValid(validId(row.linked_task_id) && live.has(row.linked_task_id) && row.checked_at === null, 'C3');
      }
    }
    if (typeof row.linked_task_id !== 'string') continue;
    if (changed(old, row, 'linked_task_id')) claims.push(row);
    else claimed.add(row.linked_task_id);
  }
  for (const row of claims) {
    const id = row.linked_task_id;
    requireValid(typeof id === 'string', 'C3');
    if (claimed.has(id)) {
      const old = previous.get(row.id);
      row.linked_task_id = old?.linked_task_id ?? null;
      row.checked_at = old?.checked_at ?? null;
      adjustments.push({ entity: 'list_items', id: row.id, code: 'link_taken' });
    } else claimed.add(id);
  }
  const linked = after.list_items.flatMap(row => typeof row.linked_task_id === 'string' ? [row.linked_task_id] : []);
  requireValid(new Set(linked).size === linked.length, 'C3');
}
