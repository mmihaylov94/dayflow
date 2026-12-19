// Tests for scripts/validate-examples.ts. Run with `node --test test/validate-examples.test.ts`
// (an explicit path, so the run cannot pass by finding no tests).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import path from 'node:path';
import { describe, test } from 'node:test';
import { resolveExternalValue, validateExamples } from '../scripts/validate-examples.ts';

const packageRoot = path.resolve(import.meta.dirname, '..');
const fixture = (name: string): string => path.join(packageRoot, 'test', 'fixtures', name);
const script = path.join(packageRoot, 'scripts', 'validate-examples.ts');

async function problemsOf(name: string): Promise<string[]> {
  return (await validateExamples({ packageRoot: fixture(name) })).problems;
}

function assertProblem(problems: string[], pattern: RegExp): void {
  assert.ok(
    problems.some((problem) => pattern.test(problem)),
    `expected a problem matching ${pattern}, got:\n${problems.join('\n')}`,
  );
}

describe('the real contract', () => {
  test('every example is referenced and valid', async () => {
    const result = await validateExamples({ packageRoot });
    assert.deepEqual(result.problems, []);
    assert.equal(result.files, 23);
    assert.equal(result.checked, 25);
  });
});

describe('fixtures', () => {
  test('valid: direct and component examples in nested folders pass', async () => {
    const result = await validateExamples({ packageRoot: fixture('valid') });
    assert.deepEqual(result.problems, []);
    assert.equal(result.checked, 2);
    assert.equal(result.files, 2);
  });

  test('invalid-example: an example that breaks its schema is rejected', async () => {
    const problems = await problemsOf('invalid-example');
    assertProblem(problems, /examples\/thing\.json .*\/id must be string/);
    assertProblem(problems, /must NOT have additional properties/);
  });

  test('unreferenced-file: a file under examples/ that nothing references fails', async () => {
    const problems = await problemsOf('unreferenced-file');
    assert.deepEqual(problems, ['examples/stale.json is not referenced by any externalValue']);
  });

  test('missing-file: an externalValue naming a missing file fails', async () => {
    const problems = await problemsOf('missing-file');
    assertProblem(problems, /externalValue "\.\.\/examples\/missing\.json" names a missing file/);
  });

  test('escaping-path: an externalValue resolving outside examples/ fails', async () => {
    const problems = await problemsOf('escaping-path');
    assert.deepEqual(problems, [
      '#/paths/~1things/get/responses/200/content/application~1json/examples/two: externalValue "../outside.json" resolves outside the examples directory',
    ]);
  });

  test('unknown-keyword: strict mode rejects a schema keyword it does not know', async () => {
    const problems = await problemsOf('unknown-keyword');
    assertProblem(problems, /strict mode: unknown keyword: "maxLenght"/);
  });

  test('zero-examples: a document without examples fails', async () => {
    const problems = await problemsOf('zero-examples');
    assert.deepEqual(problems, ['no examples were checked; every example must be referenced and validated']);
  });

  test('inline-value: an inline example value is rejected', async () => {
    const problems = await problemsOf('inline-value');
    assertProblem(problems, /inline "value" is not allowed/);
  });

  test('parameter-header-valid: examples on Parameter and Header Objects are validated', async () => {
    const result = await validateExamples({ packageRoot: fixture('parameter-header-valid') });
    assert.deepEqual(result.problems, []);
    assert.equal(result.checked, 3);
    assert.equal(result.files, 3);
  });

  test('parameter-header-invalid: invalid, inline and example fields on parameters and headers fail', async () => {
    const problems = await problemsOf('parameter-header-invalid');
    assert.deepEqual(problems, [
      'examples/params/limit.json (#/paths/~1things/get/parameters/0/examples/ten): (root) must be integer',
      '#/paths/~1things/get/parameters/1/examples/inline: inline "value" is not allowed; put the JSON in examples/ and use externalValue',
      '#/paths/~1things/get/responses/200/headers/Request-Id: use "examples" with an externalValue instead of "example"',
      'no examples passed validation',
    ]);
  });

  test('forged-record-key: a hand-written record key is rejected and cannot borrow a record', async () => {
    const problems = await problemsOf('forged-record-key');
    assert.deepEqual(problems, [
      'openapi/openapi.yaml#/paths/~1things/get/responses/200/content/application~1json/examples/forged: the key x-dayflow-external-value-record is reserved for the validator',
      '#/paths/~1things/get/responses/200/content/application~1json/examples/forged: inline "value" is not allowed; put the JSON in examples/ and use externalValue',
    ]);
  });

  test('a missing document fails', async () => {
    const problems = await problemsOf('does-not-exist');
    assertProblem(problems, /openapi\/openapi\.yaml does not exist/);
  });
});

describe('externalValue rules', () => {
  const documentDir = fixture(path.join('valid', 'openapi'));
  const examplesRoot = fixture(path.join('valid', 'examples'));
  const check = (value: string) => resolveExternalValue(value, documentDir, examplesRoot);

  test('accepts a relative .json path inside examples/', () => {
    assert.deepEqual(check('../examples/thing.json'), { file: path.join(examplesRoot, 'thing.json') });
  });

  for (const [value, pattern] of [
    ['https://example.org/thing.json', /must be a relative path/],
    ['file:///etc/thing.json', /must be a relative path/],
    ['/examples/thing.json', /must be a relative path/],
    ['..\\examples\\thing.json', /must not contain/],
    ['../examples/thing.json#/id', /must not contain/],
    ['../examples/thing.yaml', /must name a \.json file/],
    ['../examples/../../outside.json', /resolves outside the examples directory/],
    ['../examples/%zz.json', /not a valid URI reference/],
  ] as const) {
    test(`rejects ${value}`, () => {
      const result = check(value);
      assert.ok('problem' in result, `expected a problem for ${value}`);
      assert.match(result.problem, pattern);
    });
  }
});

describe('command line', () => {
  const run = (root: string) => spawnSync(process.execPath, [script, root], { encoding: 'utf8' });

  test('exits 0 and reports the count for the real contract', () => {
    const result = run(packageRoot);
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /Checked 25 example reference\(s\) in 23 file\(s\); 0 problem\(s\)\./);
  });

  test('exits 1 for a failing fixture', () => {
    const result = run(fixture('invalid-example'));
    assert.equal(result.status, 1);
    assert.match(result.stderr, /error: examples\/thing\.json/);
  });
});
