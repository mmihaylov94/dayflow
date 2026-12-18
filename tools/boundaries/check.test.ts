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
import { DATABASE_DEPENDENCIES, isDotenv, listFiles, scan } from './check.ts';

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
  'package-json-workspace-alias': 'violation',
  'root-relative-escape': 'violation',
  'jest-rootdir-escape': 'violation',
  'package-imports-app': 'violation',
  'package-references-app-path': 'violation',
  'gradle-srcdir': 'violation',
  'groovy-gradle-single-quotes': 'violation',
  'comment-apostrophe': 'violation',
  'contracts-import-clean': 'clean',
  'own-internals-clean': 'clean',
  'postgres-driver-dependency': 'violation',
  'postgres-url-in-package': 'violation',
  'postgres-jdbc-in-mobile': 'violation',
  'backend-postgres-clean': 'clean',
  'postgres-dotenv-in-app': 'violation',
  'postgres-bundled-dependency': 'violation',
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

  for (const alias of ['workspace:@dayflow/backend@*', 'npm:@dayflow/backend@1.0.0']) {
    test(`a pnpm alias dependency (${alias}) is flagged`, () => {
      const manifest = `{ "name": "@dayflow/web", "dependencies": { "server": "${alias}" } }\n`;
      withTree({ ...BASE, 'apps/web/package.json': manifest }, (root) => {
        assert.deepEqual(scan(root, listFiles(root)).violations, [
          { file: 'apps/web/package.json', line: 1, message: `uses "${alias}", the package of apps/backend` },
        ]);
      });
    });
  }

  test('a name that only shares a prefix with an app package is not flagged', () => {
    withTree({ ...BASE, 'apps/web/package.json': '{ "dependencies": { "x": "npm:@dayflow/backend-sdk@1.0.0" } }\n' }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, []);
    });
  });

  test('a root-relative path is normalised from the repository root', () => {
    const files = {
      ...BASE,
      'apps/web/src/a.ts': 'export const own = "apps/web/src/../lib/b.ts";\nexport const other = "apps/web/../backend/x.ts";\n',
    };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/web/src/a.ts', line: 2, message: 'path "apps/web/../backend/x.ts" resolves into apps/backend' },
      ]);
    });
  });

  test('a . or .. segment inside a token is resolved from the file directory', () => {
    const files = { ...BASE, 'apps/web/jest.config.js': "export default { map: '<rootDir>/../backend/src/$1', own: '<rootDir>/./src/$1' };\n" };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/web/jest.config.js', line: 1, message: 'path "/../backend/src/$1" resolves into apps/backend' },
      ]);
    });
  });

  test('a token is also resolved whole from the file directory', () => {
    const files = {
      ...BASE,
      // In apps/web (not apps/web/src), only the whole-token reading lands in apps/backend.
      'apps/web/a.ts': 'export const p = "src/../../backend/x";\n',
      'apps/web/jest.config.js': "export default { map: '<rootDir>/src/../../backend' };\n",
    };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/web/a.ts', line: 1, message: 'path "src/../../backend/x" resolves into apps/backend' },
        { file: 'apps/web/jest.config.js', line: 1, message: 'path "/src/../../backend" resolves into apps/backend' },
      ]);
    });
  });

  // Known limit (check.ts header): a variable prefix followed by extra plain segments, such as
  // "$rootDir/x/y/../../../backend", is not resolved. Not asserted, so a future fix is not blocked.
  test.todo('a variable prefix followed by extra plain segments ("$rootDir/x/y/../../../backend") is flagged');

  test('an apps/ segment inside a token is resolved from the repository root', () => {
    const files = { ...BASE, 'apps/mobile/build.gradle.kts': 'val p = "$rootDir/apps/mobile/../backend"\n' };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/mobile/build.gradle.kts', line: 1, message: 'path "$rootDir/apps/mobile/../backend" resolves into apps/backend' },
      ]);
    });
  });

  test('tokens that stay inside the own application are clean', () => {
    const files = {
      ...BASE,
      'apps/mobile/composeApp/build.gradle.kts': 'val a = "apps/mobile/../mobile/x"\nval b = "$rootDir/apps/mobile/./src"\nval c = "$projectDir/../shared"\n',
    };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, []);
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

  test('a .sql file is scanned', () => {
    withTree({ ...BASE, 'apps/web/db/seed.sql': "-- copied from '../../backend/prisma/seed.sql'\n" }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/web/db/seed.sql', line: 1, message: 'path "../../backend/prisma/seed.sql" resolves into apps/backend' },
      ]);
    });
  });

  test('a .prisma file is scanned', () => {
    withTree({ ...BASE, 'apps/web/prisma/schema.prisma': 'generator client {\n  output = "../../backend/src/generated"\n}\n' }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/web/prisma/schema.prisma', line: 2, message: 'path "../../backend/src/generated" resolves into apps/backend' },
      ]);
    });
  });

  test('a node_modules directory is not walked', () => {
    withTree({ ...BASE, 'apps/web/node_modules/x/index.js': 'require("@dayflow/backend");\n' }, (root) => {
      assert.ok(!listFiles(root).some((file) => file.includes('node_modules')));
    });
  });
});

describe('database access (AC-MR4)', () => {
  const only = 'only apps/backend may access the database';

  for (const token of ['postgres://', 'postgresql://', 'POSTGRESQL://', 'jdbc:postgresql:', 'org.postgresql']) {
    test(`the token ${token} is flagged outside apps/backend`, () => {
      const files = { ...BASE, 'packages/contracts/x.yaml': `url: ${token}db.example.invalid/app\n` };
      withTree(files, (root) => {
        assert.deepEqual(scan(root, listFiles(root)).violations, [
          { file: 'packages/contracts/x.yaml', line: 1, message: `contains the PostgreSQL token "${token}"; ${only}` },
        ]);
      });
    });
  }

  test('a PostgreSQL URL in another application is flagged', () => {
    withTree({ ...BASE, 'apps/web/src/db.ts': 'export const u = "postgres://db.example.invalid/app";\n' }, (root) => {
      assert.equal(scan(root, listFiles(root)).violations.length, 1);
    });
  });

  test('a .prisma or .sql file outside apps/backend is checked for the tokens', () => {
    const files = {
      ...BASE,
      'apps/web/prisma/schema.prisma': 'datasource db {\n  url = "postgresql://db.example.invalid/app"\n}\n',
      'packages/contracts/db.sql': "-- jdbc:postgresql://db.example.invalid/app\n",
    };
    withTree(files, (root) => {
      assert.deepEqual(
        scan(root, listFiles(root)).violations.map((v) => `${v.file}:${v.line}`),
        ['apps/web/prisma/schema.prisma:2', 'packages/contracts/db.sql:1'],
      );
    });
  });

  test('words such as postgres or postgresql without a URL are clean', () => {
    withTree({ ...BASE, 'packages/contracts/x.yaml': 'description: The backend stores data in PostgreSQL (postgresql provider).\n' }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, []);
    });
  });

  test('apps/backend may use PostgreSQL tokens and dependencies', () => {
    const files = {
      'apps/backend/package.json': '{ "name": "@dayflow/backend", "dependencies": { "pg": "8.16.3", "@prisma/client": "7.10.1" } }\n',
      'apps/backend/.env.ts': 'export const u = "postgresql://127.0.0.1:55432/dayflow";\n',
      'apps/backend/prisma/migrations/1_init/migration.sql': 'CREATE TABLE "accounts" ("id" UUID);\n',
      'packages/contracts/package.json': '{ "name": "@dayflow/contracts" }\n',
    };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, []);
    });
  });

  for (const section of ['dependencies', 'devDependencies', 'peerDependencies', 'optionalDependencies']) {
    test(`a PostgreSQL dependency in ${section} is flagged`, () => {
      const manifest = `{\n  "name": "@dayflow/web",\n  "${section}": {\n    "@prisma/client": "7.10.1"\n  }\n}\n`;
      withTree({ ...BASE, 'apps/web/package.json': manifest }, (root) => {
        assert.deepEqual(scan(root, listFiles(root)).violations, [
          { file: 'apps/web/package.json', line: 4, message: `declares the PostgreSQL dependency "@prisma/client" in ${section}; ${only}` },
        ]);
      });
    });
  }

  test('a package dependency, a bundled dependency and an npm: alias are flagged', () => {
    const manifest =
      '{\n  "name": "@dayflow/contracts",\n  "dependencies": { "db": "npm:postgres@3.4.7" },\n  "bundleDependencies": ["slonik"]\n}\n';
    withTree({ 'apps/backend/package.json': '{}\n', 'packages/contracts/package.json': manifest }, (root) => {
      assert.deepEqual(
        scan(root, listFiles(root)).violations.map((v) => `${v.line}: ${v.message}`),
        [
          `3: declares the PostgreSQL dependency "postgres" in dependencies; ${only}`,
          `4: declares the PostgreSQL dependency "slonik" in bundleDependencies; ${only}`,
        ],
      );
    });
  });

  test('every listed driver or ORM is flagged', () => {
    for (const name of DATABASE_DEPENDENCIES) {
      const manifest = `{ "name": "@dayflow/web", "dependencies": { "${name}": "1.0.0" } }\n`;
      withTree({ ...BASE, 'apps/web/package.json': manifest }, (root) => {
        assert.equal(scan(root, listFiles(root)).violations.length, 1, name);
      });
    }
  });

  for (const name of ['.env', '.env.example', '.env.local', '.env.production.local']) {
    test(`a dotenv file (${name}) outside apps/backend is scanned for the tokens`, () => {
      const files = { ...BASE, [`apps/web/${name}`]: '# local\nDATABASE_URL="postgres://db.example.invalid/app"\n' };
      withTree(files, (root) => {
        assert.deepEqual(scan(root, listFiles(root)).violations, [
          { file: `apps/web/${name}`, line: 2, message: `contains the PostgreSQL token "postgres://"; ${only}` },
        ]);
      });
    });
  }

  test('a dotenv file in a package is scanned, and one in apps/backend is clean', () => {
    const files = {
      ...BASE,
      'apps/backend/.env.example': 'DATABASE_URL=postgresql://127.0.0.1:55432/dayflow\n',
      'packages/contracts/.env': "JDBC='jdbc:postgresql://db.example.invalid/app'\n",
    };
    withTree(files, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'packages/contracts/.env', line: 1, message: `contains the PostgreSQL token "jdbc:postgresql:"; ${only}` },
      ]);
    });
  });

  test('isDotenv matches .env and .env.<suffix> only', () => {
    for (const file of ['.env', 'apps/web/.env', 'apps/web/.env.example', 'packages/x/config/.env.test']) {
      assert.ok(isDotenv(file), file);
    }
    for (const file of ['apps/web/env', 'apps/web/.envrc', 'apps/web/x.env', 'apps/web/.environment', 'apps/web/sample.env.example']) {
      assert.ok(!isDotenv(file), file);
    }
  });

  test('a driver in bundledDependencies is flagged', () => {
    const manifest = '{\n  "name": "@dayflow/contracts",\n  "bundledDependencies": [\n    "pg"\n  ]\n}\n';
    withTree({ 'apps/backend/package.json': '{}\n', 'packages/contracts/package.json': manifest }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'packages/contracts/package.json', line: 4, message: `declares the PostgreSQL dependency "pg" in bundledDependencies; ${only}` },
      ]);
    });
  });

  test('a driver in peerDependenciesMeta is flagged', () => {
    const manifest = '{\n  "name": "@dayflow/web",\n  "peerDependenciesMeta": {\n    "pg-native": { "optional": true }\n  }\n}\n';
    withTree({ ...BASE, 'apps/web/package.json': manifest }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, [
        { file: 'apps/web/package.json', line: 4, message: `declares the PostgreSQL dependency "pg-native" in peerDependenciesMeta; ${only}` },
      ]);
    });
  });

  test('a lookalike dependency name is clean', () => {
    const manifest = '{ "name": "@dayflow/web", "dependencies": { "pg-format-docs": "1.0.0", "@prisma/internals-docs": "1.0.0" } }\n';
    withTree({ ...BASE, 'apps/web/package.json': manifest }, (root) => {
      assert.deepEqual(scan(root, listFiles(root)).violations, []);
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

  test('an application with no scanned file, while others have some', () => {
    withTree({ ...BASE, 'apps/web/README.md': 'x\n', 'apps/web/src/App.vue': '<template />\n' }, (root) => {
      const result = scan(root, listFiles(root));
      assert.deepEqual(result.errors, ['apps/web has no scanned file']);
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
    assert.match(result.stderr, /apps\/web\/src\/main\.ts:1: path "\.\.\/\.\.\/backend\/src\/database\/client\.ts" resolves into apps\/backend/);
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
