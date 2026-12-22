// scripts/integration.ts (F001, C5; V3-07 F002 `--suite bench`): an unknown mode or option is a
// usage error, and a missing external configuration fails the run with a non-zero exit instead
// of skipping, for the integration entries and the benchmark alike. The checkout is a
// temporary directory (DAYFLOW_INTEGRATION_CHECKOUT), so the owner's .env is never read, and no
// database is contacted. Uses the tests already compiled into dist-test (--skip-build).
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { test } from 'node:test';

import { BACKEND_ROOT } from '../support/app.js';

function runner(args: string[], env: NodeJS.ProcessEnv): { status: number | null; output: string } {
  const result = spawnSync(process.execPath, ['scripts/integration.ts', ...args], { cwd: BACKEND_ROOT, env, encoding: 'utf8', timeout: 120_000 });
  return { status: result.status, output: `${result.stdout}${result.stderr}` };
}

/** The current environment without any database setting or node:test context. */
function cleanEnv(): NodeJS.ProcessEnv {
  const removed = new Set(['TEST_DATABASE_URL', 'DATABASE_URL', 'NODE_TEST_CONTEXT', 'DAYFLOW_INTEGRATION_MODE', 'DAYFLOW_INTEGRATION_CHECKOUT']);
  return Object.fromEntries(Object.entries(process.env).filter(([name]) => !removed.has(name)));
}

test('an unknown mode is a usage error', () => {
  const result = runner(['everything'], cleanEnv());
  assert.equal(result.status, 2);
  assert.match(result.output, /Usage: node scripts\/integration\.ts <external\|container>/);
});

/** Runs `args` in external mode against a temporary checkout without any .env file. */
function withoutConfiguration(args: string[]): { status: number | null; output: string } {
  const parent = mkdtempSync(path.join(tmpdir(), 'dayflow-runner-'));
  try {
    const checkout = path.join(parent, 'checkout');
    mkdirSync(path.join(checkout, 'apps', 'backend'), { recursive: true });
    // Git must not discover a repository above the temporary checkout.
    const env = { ...cleanEnv(), DAYFLOW_INTEGRATION_CHECKOUT: checkout, GIT_CEILING_DIRECTORIES: parent };
    return runner(args, env);
  } finally {
    rmSync(parent, { recursive: true, force: true });
  }
}

test('external mode without TEST_DATABASE_URL exits non-zero and names only the variable', () => {
  const result = withoutConfiguration(['external', '--skip-build']);
  assert.notEqual(result.status, 0, result.output);
  assert.notEqual(result.status, null, 'the runner timed out');
  assert.match(result.output, /TEST_DATABASE_URL is not set/);
  assert.doesNotMatch(result.output, /# skipped [1-9]/);
  assert.doesNotMatch(result.output, /postgres(ql)?:\/\//);
});

test('--suite bench is refused in container mode before anything is built or started', () => {
  const result = runner(['container', '--suite', 'bench', '--skip-build'], cleanEnv());
  assert.equal(result.status, 2, result.output);
  assert.match(result.output, /--suite bench runs only in external mode/);
});

test('an unknown suite, a missing suite name or a repeated option is a usage error', () => {
  for (const args of [['external', '--suite', 'all'], ['external', '--suite'], ['external', '--skip-build', '--skip-build'], ['external', '--suite', 'bench', '--suite', 'bench']]) {
    const result = runner(args, cleanEnv());
    assert.equal(result.status, 2, `${args.join(' ')}: ${result.output}`);
    assert.match(result.output, /Usage: node scripts\/integration\.ts <external\|container> \[--skip-build\] \[--suite bench\]/);
  }
});

test('the benchmark in external mode without TEST_DATABASE_URL exits non-zero and names only the variable', () => {
  const result = withoutConfiguration(['external', '--suite', 'bench', '--skip-build']);
  assert.notEqual(result.status, 0, result.output);
  assert.notEqual(result.status, null, 'the runner timed out');
  assert.match(result.output, /TEST_DATABASE_URL is not set/);
  assert.doesNotMatch(result.output, /Compiled tests are missing/);
  assert.doesNotMatch(result.output, /postgres(ql)?:\/\//);
});

test('bench:sync runs the benchmark suite in external mode', () => {
  const manifest = JSON.parse(readFileSync(path.join(BACKEND_ROOT, 'package.json'), 'utf8')) as { scripts: Record<string, string> };
  assert.equal(manifest.scripts['bench:sync'], 'node scripts/integration.ts external --suite bench');
});
