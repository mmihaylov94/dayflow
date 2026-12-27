// Runs the PostgreSQL integration tests in one explicit mode (F001, C5):
//   node scripts/integration.ts external   the owner's server, dayflow_test (TEST_DATABASE_URL); no Docker
//   node scripts/integration.ts container  a Testcontainers PostgreSQL 18 (CI); needs Docker
// It generates API types, validation schemas and the Prisma client, compiles the tests into dist-test and runs exactly that mode's
// entry files with `node --test --test-concurrency=1` and DAYFLOW_INTEGRATION_MODE=<mode>, the
// opt-in every entry point checks. `--skip-build` reuses dist-test (the runner's own unit test).
// `--suite bench` (external mode only) runs the push benchmark (test/benchmark/sync-push.bench.ts)
// instead of the integration entries; `pnpm run bench:sync` uses it.
// `--suite live [--minutes <1-14>]` (external mode only) starts the real application on 127.0.0.1:3000
// for a manual emulator check (test/live/main.ts), as a plain program instead of a test run.
// The exit code is the test run's; nothing is ever skipped.
import { spawn, spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';

const packageRoot = path.resolve(import.meta.dirname, '..');
const ENTRIES = {
  external: ['external.test.js'],
  container: ['container.test.js', 'container-public.test.js', 'container-safety.test.js'],
} as const;
type Mode = keyof typeof ENTRIES;
/** The benchmark entry, relative to dist-test/test; only external mode runs it. */
const BENCH_ENTRY = path.join('benchmark', 'sync-push.bench.js');
/** The live backend's program, relative to dist-test/test; only external mode runs it. */
const LIVE_ENTRY = path.join('live', 'main.js');
const USAGE = `Usage: node scripts/integration.ts <external|container> [--skip-build] [--suite bench]
       node scripts/integration.ts external --suite live [--minutes <1-14>] [--skip-build]`;

const [modeArgument, ...rest] = process.argv.slice(2);
const options: string[] = [];
let suite: 'integration' | 'bench' | 'live' = 'integration';
let minutes: string | undefined;
let usageError: string | undefined;
for (let index = 0; index < rest.length; index++) {
  const option = rest[index];
  if (option === '--skip-build' && !options.includes(option)) options.push(option);
  else if (option === '--suite' && suite === 'integration' && (rest[index + 1] === 'bench' || rest[index + 1] === 'live')) {
    suite = rest[index + 1] as 'bench' | 'live';
    index++;
  } else if (option === '--minutes' && minutes === undefined && /^([1-9]|1[0-4])$/.test(rest[index + 1] ?? '')) {
    // The program checks the limit again (test/live/settings.ts).
    minutes = rest[index + 1];
    index++;
  } else if (option === '--minutes') usageError = '--minutes needs a whole number from 1 to 14, once.';
  else usageError = `Unknown or repeated option ${JSON.stringify(option)}.`;
}
if (minutes !== undefined && suite !== 'live') usageError ??= '--minutes belongs to --suite live.';
if (modeArgument === undefined || !Object.hasOwn(ENTRIES, modeArgument) || usageError !== undefined) {
  if (usageError !== undefined) console.error(usageError);
  console.error(USAGE);
  process.exit(2);
}
const mode = modeArgument as Mode;
if (suite !== 'integration' && mode !== 'external') {
  console.error(`--suite ${suite} runs only in external mode (the local PostgreSQL 18 test database).`);
  console.error(USAGE);
  process.exit(2);
}

function step(args: string[]): void {
  const result = spawnSync(process.execPath, args, { cwd: packageRoot, stdio: 'inherit' });
  if (result.status !== 0) process.exit(result.status ?? 1);
}

if (!options.includes('--skip-build')) {
  step(['scripts/preflight.ts']);
  step(['scripts/generate-contract.ts']);
  const require = createRequire(path.join(packageRoot, 'package.json'));
  step([require.resolve('prisma/build/index.js'), 'generate']);
  step(['scripts/clean.ts', 'dist-test']);
  step([path.join(packageRoot, 'node_modules', '@typescript', 'native', 'bin', 'tsc'), '-p', 'tsconfig.test.json']);
}

const files =
  suite !== 'integration'
    ? [path.join('dist-test', 'test', suite === 'bench' ? BENCH_ENTRY : LIVE_ENTRY)]
    : ENTRIES[mode].map((file) => path.join('dist-test', 'test', 'integration', file));
const missing = files.filter((file) => !existsSync(path.join(packageRoot, file)));
if (missing.length > 0) {
  console.error(`Compiled tests are missing (${missing.join(', ')}); run without --skip-build.`);
  process.exit(1);
}

const env: NodeJS.ProcessEnv = { ...process.env, DAYFLOW_INTEGRATION_MODE: mode };
// A run started from inside another node:test process must report on its own.
delete env['NODE_TEST_CONTEXT'];
if (suite === 'live') {
  const args = [...files, ...(minutes === undefined ? [] : ['--minutes', minutes])];
  const child = spawn(process.execPath, args, { cwd: packageRoot, env, stdio: 'inherit' });
  // Outlive the program: on Ctrl+C the terminal signals both processes, and the program still has to drop
  // its schema. Elsewhere the signal is passed on; on Windows kill() would end the program at once.
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP', 'SIGBREAK'] as const) {
    process.on(signal, () => {
      if (process.platform !== 'win32') child.kill(signal);
    });
  }
  child.on('error', () => process.exit(1));
  child.on('exit', (code) => process.exit(code ?? 1));
} else {
  const result = spawnSync(process.execPath, ['--test', '--test-concurrency=1', ...files], { cwd: packageRoot, env, stdio: 'inherit' });
  process.exit(result.status ?? 1);
}
