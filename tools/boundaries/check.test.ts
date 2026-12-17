// Tests for tools/boundaries/check.ts. Run with `node --test tools/boundaries/check.test.ts`
// (an explicit path, so the run cannot pass by finding no tests).
//
// The boundary cases are shared with the Bash mobile guard (.github/ci/mobile-boundary.sh): each
// directory under .github/ci/tests/fixtures/boundary-cases is a miniature repository root with an
// `expect` file holding `violation` or `clean`. This checker runs every case; the Bash guard runs
// the `mobile-*` cases. Cases not starting with `mobile-` are owned by this tool.
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { describe, test } from 'node:test';
import { listFiles, scan } from './check.ts';

const repositoryRoot = path.resolve(import.meta.dirname, '..', '..');
const casesRoot = path.join(repositoryRoot, '.github', 'ci', 'tests', 'fixtures', 'boundary-cases');
const checker = path.join(import.meta.dirname, 'check.ts');

// Cases owned by this tool; a missing one fails, so a deleted fixture cannot go unnoticed.
const OWN_CASES = {
  'relative-escape': 'violation',
  'package-name': 'violation',
  'package-name-lookalike-clean': 'clean',
  'tsconfig-paths': 'violation',
  'require-call': 'violation',
  'dynamic-import': 'violation',
  're-export': 'violation',
  'package-json-dependency': 'violation',
  'package-json-link-dependency': 'violation',
  'package-imports-app': 'violation',
  'package-references-app-path': 'violation',
  'gradle-srcdir': 'violation',
  'groovy-gradle-single-quotes': 'violation',
  'comment-apostrophe': 'violation',
  'contracts-import-clean': 'clean',
  'own-internals-clean': 'clean',
} as const;

const cases = readdirSync(casesRoot, { withFileTypes: true })
  .filter((entry) => entry.isDirectory())
  .map((entry) => entry.name)
  .sort();

describe('shared boundary cases', () => {
  test('the case list is present and complete', () => {
    for (const name of Object.keys(OWN_CASES)) assert.ok(cases.includes(name), `missing case ${name}`);
    assert.ok(cases.some((name) => name.startsWith('mobile-')), 'no mobile-* case found');
  });

  for (const name of cases) {
    test(name, () => {
      const root = path.join(casesRoot, name);
      const expected = readFileSync(path.join(root, 'expect'), 'utf8');
      assert.match(expected, /^(violation|clean)\n$/, `${name}/expect must be "violation" or "clean" and a newline`);
      if (name in OWN_CASES) assert.equal(expected.trim(), OWN_CASES[name as keyof typeof OWN_CASES]);
      const result = scan(root, listFiles(root));
      assert.deepEqual(result.errors, [], 'the case must hold an application, a package and a scanned file');
      if (expected.trim() === 'violation') {
        assert.ok(result.violations.length > 0, `${name}: expected a violation, found none`);
      } else {
        assert.deepEqual(result.violations, [], `${name}: expected no violation`);
      }
    });
  }
});

function withTree(files: Record<string, string>, body: (root: string) => void): void {
  const root = mkdtempSync(path.join(tmpdir(), 'dayflow-boundaries-'));
  try {
    for (const [file, content] of Object.entries(files)) {
      mkdirSync(path.dirname(path.join(root, file)), { recursive: true });
      writeFileSync(path.join(root, file), content);
    }
    body(root);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
}

const BASE = {
  'apps/backend/package.json': '{ "name": "@dayflow/backend" }\n',
  'packages/contracts/package.json': '{ "name": "@dayflow/contracts" }\n',
};

describe('rules', () => {
  test('reports the file, line and reason', () => {
    withTree({ ...BASE, 'apps/web/src/a.ts': 'export {};\nimport x from "@dayflow/backend";\n' }, (root) => {
      const result = scan(root, listFiles(root));
      assert.deepEqual(result.violations, [
        { file: 'apps/web/src/a.ts', line: 2, message: 'uses "@dayflow/backend", the package of apps/backend' },
      ]);
    });
  });

  test('a single quote is not a delimiter in Kotlin, but double quotes are', () => {
    const kotlin = "val c = 'x'\nval p = \"../../backend/x\"\n";
    withTree({ ...BASE, 'apps/mobile/src/A.kt': kotlin }, (root) => {
      const result = scan(root, listFiles(root));
      assert.equal(result.violations.length, 1);
      assert.equal(result.violations[0]?.line, 2);
    });
  });

  test('a lookalike segment such as myapps/backend is not an application path', () => {
    withTree({ ...BASE, 'apps/web/src/a.ts': 'const s = "myapps/backend/x";\n' }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, []);
    });
  });

  test('files outside apps/ and packages/ and unscanned extensions are ignored', () => {
    withTree(
      { ...BASE, 'tools/x.ts': 'import "../apps/backend/x.ts";\n', 'apps/web/README.md': 'see apps/backend\n' },
      (root) => {
        assert.deepEqual(scan(root, listFiles(root)).violations, []);
      },
    );
  });

  test('a node_modules directory is not walked', () => {
    withTree({ ...BASE, 'apps/web/node_modules/x/index.js': 'require("@dayflow/backend");\n' }, (root) => {
      assert.ok(!listFiles(root).some((file) => file.includes('node_modules')));
    });
  });
});

describe('an invalid scan fails', () => {
  test('no application', () => {
    withTree({ 'packages/contracts/package.json': '{}\n' }, (root) => {
      assert.ok(scan(root, listFiles(root)).errors.includes('no application found under apps/'));
    });
  });

  test('no package', () => {
    withTree({ 'apps/web/package.json': '{}\n' }, (root) => {
      assert.ok(scan(root, listFiles(root)).errors.includes('no package found under packages/'));
    });
  });

  test('no scanned file', () => {
    withTree({ 'apps/web/README.md': 'x\n', 'packages/contracts/README.md': 'x\n' }, (root) => {
      assert.ok(scan(root, listFiles(root)).errors.includes('no file was scanned'));
    });
  });
});

describe('command line', () => {
  const run = (root: string) => spawnSync(process.execPath, [checker, root], { encoding: 'utf8' });

  test('exits 1 and prints the violation for a violating case', () => {
    const result = run(path.join(casesRoot, 'relative-escape'));
    assert.equal(result.status, 1);
    assert.match(result.stderr, /apps\/web\/src\/main\.ts:1: relative path "\.\.\/\.\.\/backend\/src\/database\/client\.ts" resolves into apps\/backend/);
  });

  test('exits 0 for a clean case', () => {
    const result = run(path.join(casesRoot, 'own-internals-clean'));
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /0 violation\(s\)/);
  });

  test('exits 1 for an empty tree', () => {
    withTree({ 'README.md': 'x\n' }, (root) => {
      const result = run(root);
      assert.equal(result.status, 1);
      assert.match(result.stderr, /error: no application found under apps\//);
    });
  });
});
