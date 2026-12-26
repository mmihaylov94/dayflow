// V3-09 plan §2.2: the upload document validator, without a database.
import assert from 'node:assert/strict';
import { describe, test } from 'node:test';

import { ProblemException } from '../../src/common/problem.js';
import { evaluateWhole, parseDocument } from '../../src/migration/document.js';

function matches(actual: unknown, expected: Record<string, unknown>): void {
  assert.ok(typeof actual === 'object' && actual !== null);
  for (const [key, value] of Object.entries(expected)) assert.deepEqual((actual as Record<string, unknown>)[key], value, key);
}

type Json = Record<string, unknown>;
const CAT = 'work_tasks';
const T1 = '20000000-0000-4000-8000-000000000001';
const I1 = '20000000-0000-4000-8000-000000000002';
const L1 = '20000000-0000-4000-8000-000000000003';
const LI = '20000000-0000-4000-8000-000000000004';
const category = { id: CAT, values: { name: 'Work', icon: 'work', color: 'plum', sort_key: 'm', created_at: '2027-01-01T00:00:00.000Z' }, origin: 'seed' };
const task = (id = T1, extra: Json = {}): Json => ({ id, values: {
  title: 'Prepare', category_id: CAT, priority: 'medium', reminder_at: null, goal_id: null, week_start: null, due_date: null,
  planned_time: null, series_id: null, occurrence_date: null, content_mode: 'checklist', notes: null, completed_at: null,
  reopened_at: null, created_at: '2027-01-01T00:00:00.000Z', ...extra } });
const item = { id: I1, values: { title: 'Step', sort_key: 'v', source_list_id: null, source_item_id: null, task_id: T1, checked_at: null, checked_by_completion: false, created_at: '2027-01-01T00:00:00.000Z' } };
const list = { id: L1, values: { name: 'Groceries', kind: 'list', created_at: '2027-01-01T00:00:00.000Z' } };
const listItem = { id: LI, values: { title: 'Milk', list_id: L1, sort_key: 'v', checked_at: null, linked_task_id: null, created_at: '2027-01-01T00:00:00.000Z' } };
const S1 = '20000000-0000-4000-8000-000000000005';
const SI = '20000000-0000-4000-8000-000000000006';
const series = (extra: Json = {}): Json => ({ id: S1, values: {
  title: 'Repeat', category_id: CAT, content_mode: 'checklist', notes: null, priority: 'medium', chain_id: S1, repeat_rule: 'daily',
  weekdays: null, anchor_date: '2027-01-04', start_date: '2027-01-04', until_date: null, end_count: null, due_offset_days: 0,
  planned_time: '09:00', reminder_offset_days: null, reminder_time: null, generated_through: '2027-01-04', created_at: '2027-01-01T00:00:00.000Z', ...extra } });
const seriesItem = (seriesId = S1): Json => ({ id: SI, values: { title: 'Step', sort_key: 'v', source_list_id: null, source_item_id: null, series_id: seriesId, created_at: '2027-01-01T00:00:00.000Z' } });

function doc(sections: Json = {}, extra: Json = {}): Buffer {
  return Buffer.from(JSON.stringify({ format: 'app.dayflow.upload', version: 1, ...extra, sections: {
    category: [category], goal: [], list: [], task_series: [], series_checklist_item: [], task: [task()], task_checklist_item: [item], list_item: [], ...sections,
  } }), 'utf8');
}

function refused(run: () => unknown): { field: string; code: string }[] {
  try {
    run();
  } catch (error) {
    assert.ok(error instanceof ProblemException);
    assert.equal(error.code, 'invalid');
    return [...(error.errors ?? [])];
  }
  return assert.fail('the document was accepted');
}

describe('parseDocument', () => {
  test('accepts a valid document; origin defaults to user and untouched to false', () => {
    const sections = parseDocument(doc());
    assert.equal(sections.task.length, 1);
    assert.equal(sections.task[0]?.origin, 'user');
    assert.equal(sections.task[0]?.untouched, false);
    assert.equal(sections.category[0]?.origin, 'seed');
  });

  test('malformed JSON, invalid UTF-8, a wrong format or version is invalid', () => {
    assert.deepEqual(refused(() => parseDocument(Buffer.from('{bad'))), [{ field: 'document', code: 'malformed' }]);
    assert.deepEqual(refused(() => parseDocument(Buffer.from([0x7b, 0xff, 0x7d]))), [{ field: 'document', code: 'malformed' }]);
    assert.deepEqual(refused(() => parseDocument(doc({}, { format: 'x' }))), [{ field: 'format', code: 'unsupported' }]);
    assert.deepEqual(refused(() => parseDocument(doc({}, { version: 2 }))), [{ field: 'version', code: 'unsupported' }]);
  });

  test('AC-MG18: a device-local section is device_local_section; any other unknown section is unknown_section without its name', () => {
    assert.deepEqual(refused(() => parseDocument(doc({ editorDraft: [] }))), [{ field: 'sections.editorDraft', code: 'device_local_section' }]);
    assert.deepEqual(refused(() => parseDocument(doc({ 'secret title': [] }))), [{ field: 'sections', code: 'unknown_section' }]);
    assert.deepEqual(refused(() => parseDocument(doc({ goal: undefined }))), [{ field: 'sections.goal', code: 'required' }]);
  });

  test('row shape, wire values, unknown and missing columns, and duplicate IDs are named by path', () => {
    assert.deepEqual(refused(() => parseDocument(doc({ task: [task(T1, { title: [5], week_start: '2027-13-01' })] }))), [
      { field: 'sections.task[0].values.title', code: 'invalid_type' }, { field: 'sections.task[0].values.week_start', code: 'invalid_format' },
    ]);
    const missing = task();
    delete (missing['values'] as Json)['title'];
    assert.deepEqual(refused(() => parseDocument(doc({ task: [missing] }))), [{ field: 'sections.task[0].values.title', code: 'required' }]);
    assert.deepEqual(refused(() => parseDocument(doc({ task: [task(T1, { bogus: 1 })] }))), [{ field: 'sections.task[0].values', code: 'unknown_field' }]);
    assert.deepEqual(refused(() => parseDocument(doc({ task: [task('nope')] }))), [{ field: 'sections.task[0].id', code: 'invalid_format' }]);
    assert.deepEqual(refused(() => parseDocument(doc({ task: [task(), task()] }))), [{ field: 'sections.task[1].id', code: 'duplicate' }]);
  });

  test('every hard reference must resolve inside the document (all seven)', () => {
    const cases: [Json, string][] = [
      [{ category: [category], task: [task(T1, { category_id: 'other' })] }, 'sections.task[0].values.category_id'],
      [{ task_series: [series({ category_id: 'other' })] }, 'sections.task_series[0].values.category_id'],
      [{ task: [task(T1, { goal_id: L1 })] }, 'sections.task[0].values.goal_id'],
      [{ task: [task(T1, { series_id: L1, occurrence_date: '2027-01-04' })] }, 'sections.task[0].values.series_id'],
      [{ task_checklist_item: [{ ...item, values: { ...item.values, task_id: L1 } }] }, 'sections.task_checklist_item[0].values.task_id'],
      [{ task_series: [series()], series_checklist_item: [seriesItem(L1)] }, 'sections.series_checklist_item[0].values.series_id'],
      [{ list_item: [listItem] }, 'sections.list_item[0].values.list_id'],
    ];
    for (const [sections, field] of cases) assert.deepEqual(refused(() => parseDocument(doc(sections))), [{ field, code: 'unknown_reference' }], field);
    assert.equal(parseDocument(doc({ list: [list], list_item: [listItem] })).list_item.length, 1);
    const resolved = parseDocument(doc({ task_series: [series()], series_checklist_item: [seriesItem()] }));
    assert.equal(resolved.series_checklist_item.length, 1, 'a series item under an uploaded series resolves');
  });
});

describe('evaluateWhole (initial and replace)', () => {
  test('a valid document evaluates to the uploaded rows with catalog defaults', () => {
    const state = evaluateWhole(parseDocument(doc()));
    assert.deepEqual(state.tasks.map(row => row.id), [T1]);
    assert.equal(state.task_checklist_items.length, 1);
  });

  test('C6: a document without a category is invalid', () => {
    assert.deepEqual(refused(() => evaluateWhole(parseDocument(doc({ category: [], task: [], task_checklist_item: [] })))), [{ field: 'sections.category', code: 'C6' }]);
  });

  test('decision 004: legacy values the backup rules tolerate are kept unchanged (T1, T2, T3, T4, T5, C1, text length, color)', () => {
    const legacy = task(T1, {
      content_mode: 'notes', notes: 'Old note', planned_time: '10:00', due_date: null, week_start: '2027-01-06',
      occurrence_date: '2027-01-06', title: 'x'.repeat(400),
    });
    const t5 = task('20000000-0000-4000-8000-000000000005', { content_mode: 'checklist', notes: 'Both', week_start: '2027-01-05', due_date: '2027-01-20' });
    const state = evaluateWhole(parseDocument(doc({ category: [{ ...category, values: { ...category.values, color: 'magenta' } }], task: [legacy, t5] })));
    const stored = state.tasks.find(row => row.id === T1);
    assert.equal(stored?.['planned_time'], '10:00');
    assert.equal(stored?.['due_date'], null);
    assert.equal(stored?.['week_start'], '2027-01-06');
    assert.equal(stored?.['occurrence_date'], '2027-01-06');
    assert.equal(state.task_checklist_items.length, 1, 'C1: the item under a notes task is kept');
    assert.equal(state.tasks.find(row => row.id === t5.id)?.['notes'], 'Both');
    assert.equal(state.categories[0]?.['color'], 'magenta');
  });

  test('V2.1: a category with an icon and a color added in V2.1 is accepted and stored unchanged; an unknown icon is refused', () => {
    const state = evaluateWhole(parseDocument(doc({ category: [{ ...category, values: { ...category.values, icon: 'soup_kitchen', color: 'mocha' } }] })));
    matches(state.categories[0], { icon: 'soup_kitchen', color: 'mocha' });
    const kept = evaluateWhole(parseDocument(doc({ category: [{ ...category, values: { ...category.values, icon: 'pets', color: 'magenta' } }] })));
    matches(kept.categories[0], { icon: 'pets', color: 'magenta' });
    assert.ok(refused(() => evaluateWhole(parseDocument(doc({ category: [{ ...category, values: { ...category.values, icon: 'sparkles' } }] })))).length > 0);
  });

  test('decision 004: an unparseable value is still refused', () => {
    assert.deepEqual(refused(() => evaluateWhole(parseDocument(doc({ task: [task(T1, { priority: 'urgent' })] })))), [{ field: 'sections.task[0]', code: 'invalid' }]);
  });

  test('decision 005: a link to a task not in the document is stored unlinked, with the item\'s other values kept; a link to an uploaded task is kept', () => {
    const LI2 = '20000000-0000-4000-8000-000000000006';
    const dangling = { ...listItem, values: { ...listItem.values, linked_task_id: I1, title: 'Kept title', sort_key: 'w' } };
    const linked = { ...listItem, id: LI2, values: { ...listItem.values, linked_task_id: T1 } };
    const state = evaluateWhole(parseDocument(doc({ list: [list], list_item: [dangling, linked] })));
    matches(state.list_items.find(row => row.id === LI), { linked_task_id: null, title: 'Kept title', sort_key: 'w', list_id: L1, checked_at: null });
    assert.equal(state.list_items.find(row => row.id === LI2)?.['linked_task_id'], T1);
  });

  test('duplicate category names are refused, never renamed, for initial and replace', () => {
    const second = { id: '20000000-0000-4000-8000-000000000009', values: { ...category.values, name: 'work' } };
    const errors = refused(() => evaluateWhole(parseDocument(doc({ category: [category, second] }))));
    assert.ok(errors.length >= 1);
  });
});
