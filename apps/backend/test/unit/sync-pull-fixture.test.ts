// The shape of packages/contracts/conformance/sync-pull.json that the integration runner consumes
// (V3-08), and the cases the plan requires. No database.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { test } from 'node:test';

type Step = Record<string, unknown>;
interface Case { name: string; area: string; config?: unknown; remove?: unknown; before?: unknown; steps: Step[] }

const name = createRequire(import.meta.url).resolve('@dayflow/contracts/conformance/sync-pull.json');
const cases = JSON.parse(readFileSync(name, 'utf8')) as Case[];
const KINDS = ['body', 'replay', 'pull', 'snapshot', 'converged', 'clock', 'setGeneration', 'retention'];
const kindOf = (step: Step) => KINDS.filter((kind) => Object.hasOwn(step, kind));

test('the pull fixture has unique names and the three areas', () => {
  assert.ok(cases.length > 0);
  assert.equal(new Set(cases.map((c) => c.name)).size, cases.length);
  assert.deepEqual([...new Set(cases.map((c) => c.area))].sort(), ['pull', 'retention', 'snapshot']);
  for (const c of cases) assert.ok(c.steps.length > 0, c.name);
});

test('every step has exactly one known kind; HTTP steps carry an expectation with a status', () => {
  for (const c of cases) {
    for (const [index, step] of c.steps.entries()) {
      const kinds = kindOf(step);
      assert.equal(kinds.length, 1, `${c.name} step ${index}: ${JSON.stringify(Object.keys(step))}`);
      if (['body', 'replay', 'pull', 'snapshot'].includes(kinds[0] ?? '')) {
        assert.equal(typeof (step['expect'] as Step | undefined)?.['http'], 'number', `${c.name} step ${index}: expect.http`);
      }
      if (kinds[0] === 'replay') assert.ok(Number(step['replay']) < index, `${c.name} step ${index}: replay of a later step`);
      if (kinds[0] === 'retention') assert.ok(Object.hasOwn(step['expect'] as Step, 'prunedThrough'), `${c.name} step ${index}`);
    }
  }
});

test('revisions are "+n" seed-relative strings or plain numbers, never other strings in revision positions', () => {
  const bad: string[] = [];
  const visit = (value: unknown, where: string, key?: string): void => {
    if (Array.isArray(value)) value.forEach((item, i) => visit(item, `${where}[${i}]`, key));
    else if (typeof value === 'object' && value !== null) for (const [k, v] of Object.entries(value)) visit(v, `${where}.${k}`, k);
    else if (key && ['revision', 'upTo', 'nextCursor', 'lastRevision', 'startRevision', 'prunedThrough', 'baseRevision'].includes(key)) {
      if (typeof value === 'string' && !/^\+\d+$/.test(value)) bad.push(`${where}=${value}`);
    }
  };
  for (const c of cases) visit(c.steps, c.name);
  assert.deepEqual(bad, []);
});

test('the fixture covers the cases the plan requires', () => {
  const names = new Set(cases.map((c) => c.name));
  for (const required of [
    'pull-empty-account', 'pull-revision-larger-than-page', 'pull-multi-page', 'pull-resume-same-params', 'pull-repeated-edits-once',
    'pull-edit-then-delete', 'pull-multi-entity-revision', 'pull-new-parent-deferred-past-upto', 'pull-row-beyond-upto-deferred',
    'pull-group-member-changed-after-upto', 'pull-cursor-invalid', 'pull-cursor-future', 'pull-upto-future',
    'snapshot-empty', 'snapshot-populated', 'snapshot-deterministic-pages', 'snapshot-page-ends-at-entity-end',
    'snapshot-empty-entity-in-middle', 'snapshot-retained-tombstones', 'snapshot-first-page-generation',
    'snapshot-concurrent-changes-catch-up-complete', 'retention-cursor-below-horizon-resets',
  ]) assert.ok(names.has(required), `missing case ${required}`);
  const actions = new Set(cases.flatMap((c) => c.steps.flatMap(kindOf)));
  for (const kind of ['pull', 'snapshot', 'clock', 'retention', 'converged', 'replay', 'setGeneration']) assert.ok(actions.has(kind), kind);
});
