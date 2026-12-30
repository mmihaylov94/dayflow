// Tests for tools/infra/check-acceptance.ts. Run with `node --test tools/infra/check-acceptance.test.ts`.
// Each case is a miniature repository with one valid row, and one edit of it.
import assert from 'node:assert/strict';
import path from 'node:path';
import { test } from 'node:test';
import { checkAcceptance, main, MATRIX, openRepository, type Outcome, SPEC } from './check-acceptance.ts';

const repositoryRoot = path.resolve(import.meta.dirname, '..', '..');
const KOTLIN = 'apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/sync/PullTest.kt';
const HEADER = [
  '| Acceptance ID | Requirement | Implementation reference | Test or other evidence | Verification status | Outstanding release-stage requirement |',
  '| --- | --- | --- | --- | --- | --- |',
].join('\n');
const FIRST = '| AC-SY1 | Works | `sync/pull.ts` | `PullTest.works`, `ci.yml › Run the tests` | Verified automatically | None |';
const SECOND = '| AC-SY2 | Later | | | Deferred to private staging | Step D2 |';
const FILES: Record<string, string> = {
  [SPEC]: '- **AC-SY1 [C]** Works.\n- **AC-SY2 [P-1]** Later, unlike AC-SY1.\n',
  [MATRIX]: `# Matrix\n\n${HEADER}\n${FIRST}\n${SECOND}\n`,
  [KOTLIN]: 'class PullTest {\n    @Test\n    fun works() = 1\n\n    @Ignore("x")\n    @Test\n    fun first() = 1\n\n    @Test\n    @Ignore\n    fun ignored() = 1\n\n    private fun helper() = 1\n}\n',
  'apps/backend/src/sync/pull.ts': '',
  '.github/workflows/ci.yml': '      - name: Run the tests\n',
};

function check(search = '', replacement = '', file = MATRIX): Outcome {
  const files = { ...FILES, [file]: (FILES[file] ?? '').replace(search, () => replacement) };
  assert.ok(search === '' || files[file] !== FILES[file], 'the edit did not apply');
  return checkAcceptance({ files: Object.keys(files), read: (name) => files[name] ?? '' });
}

test('a complete matrix passes and counts its statuses', () => {
  const outcome = check();
  assert.deepEqual(outcome.errors, []);
  assert.deepEqual(outcome.pending, []);
  assert.equal(outcome.ids, 2);
  assert.deepEqual([...outcome.statuses], [['Verified automatically', 1], ['Deferred to private staging', 1]]);
});

const cases: [string, string, string, RegExp, string?][] = [
  ['a missing ID', SECOND, '', /AC-SY2 has 0 rows/],
  ['a second row for an ID', SECOND, `${SECOND}\n${SECOND}`, /AC-SY2 has 2 rows/],
  ['an unknown ID', '# Matrix', '# Matrix for AC-SY3', /AC-SY3 is not in/],
  ['a new ID in the specification', '- **AC-SY2', '- **AC-SY9 [C]** New.\n- **AC-SY2', /AC-SY9 has 0 rows/, SPEC],
  ['a specification without IDs', FILES[SPEC] ?? '', '', /no acceptance ID found/, SPEC],
  ['another status word', 'Verified automatically', 'Done', /"Done" is not an allowed status/],
  ['a status with a comment', 'Verified automatically', 'Verified automatically (host)', /is not an allowed status/],
  ['a repeated status', 'Verified automatically', 'Verified automatically; Verified automatically', /a status is repeated/],
  ['an empty status', 'Verified automatically', '', /"" is not an allowed status/],
  ['a missing cell', ' | None |', ' |', /5 cells, expected 6/],
  ['a missing test class', 'PullTest.works', 'PushTest.works', /no test class PushTest/],
  ['a missing test', 'PullTest.works', 'PullTest.fails', /no test PullTest\.fails/],
  ['a helper instead of a test', 'PullTest.works', 'PullTest.helper', /no test PullTest\.helper/],
  ['an ignored test', 'PullTest.works', 'PullTest.ignored', /PullTest\.ignored is ignored/],
  ['a missing CI step', 'Run the tests', 'Run no tests', /ci\.yml does not contain "Run no tests"/],
  ['a missing file of a step', 'ci.yml ›', 'cd.yml ›', /no file cd\.yml/],
  ['a missing implementation file', 'sync/pull.ts', 'sync/push.ts', /no file sync\/push\.ts/],
  ['a reference in another form', '`PullTest.works`', '`PullTest works`', /is no reference that can be checked/],
  ['verified without evidence', '`PullTest.works`, `ci.yml › Run the tests`', 'Read the code', /verified without named evidence/],
  ['deferred with nothing left', 'Step D2', 'None', /nothing is outstanding/],
];
for (const [name, search, replacement, expected, file] of cases) {
  test(`${name} is reported`, () => assert.match(check(search, replacement, file).errors.join('\n'), expected));
}

test('a waiting row is no error, but it is counted', () => {
  const { errors, pending } = check('Verified automatically', 'Verified automatically; PENDING: live');
  assert.deepEqual(errors, []);
  assert.equal(pending.length, 1);
  assert.match(check('Verified automatically', 'PENDING: soon').errors.join(), /not an allowed status/);
});

test('the matrix of this repository passes, and --final refuses exactly what waits', () => {
  const { errors, pending } = checkAcceptance(openRepository(repositoryRoot));
  assert.deepEqual(errors, []);
  assert.equal(main([], repositoryRoot), 0);
  assert.equal(main(['--final'], repositoryRoot), pending.length > 0 ? 1 : 0);
  assert.equal(main(['--other'], repositoryRoot), 2);
});
