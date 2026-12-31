#!/usr/bin/env node
// Local CI lint (Kordrun command "ci-lint"): docs/CI.md.
//
// 1. actionlint v1.7.12 (go run, needs Go and network on first use) on the three workflow files, with
//    shellcheck and pyflakes off exactly as in CI, so results do not depend on local tool versions.
// 2. The full CI script tests (.github/ci/tests/run.sh) through bash: Git Bash, located from
//    `git --exec-path`, on Windows; `bash` from PATH elsewhere.
// Exits non-zero when any step fails or cannot start.
import { spawnSync } from 'node:child_process';
import { existsSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const workflows = ['.github/workflows/android-ci.yml', '.github/workflows/backend-ci.yml', '.github/workflows/deploy-staging.yml'];

function run(label, command, args) {
  console.log(`\n> ${label}`);
  const result = spawnSync(command, args, { cwd: repoRoot, stdio: 'inherit' });
  if (result.error) {
    console.error(`ci-lint: could not start ${command}: ${result.error.message}`);
    return false;
  }
  if (result.status !== 0) {
    console.error(`ci-lint: ${label} failed (exit ${result.status ?? result.signal})`);
    return false;
  }
  return true;
}

function findBash() {
  if (process.platform !== 'win32') {
    return 'bash';
  }
  const execPath = spawnSync('git', ['--exec-path'], { encoding: 'utf8' });
  if (execPath.error || execPath.status !== 0) {
    throw new Error('git --exec-path failed; install Git for Windows (Git Bash)');
  }
  // <Git>/mingw64/libexec/git-core -> <Git>
  const gitRoot = path.resolve(execPath.stdout.trim(), '..', '..', '..');
  for (const candidate of [path.join(gitRoot, 'bin', 'bash.exe'), path.join(gitRoot, 'usr', 'bin', 'bash.exe')]) {
    if (existsSync(candidate)) {
      return candidate;
    }
  }
  throw new Error(`Git Bash not found under ${gitRoot}`);
}

let ok = run('actionlint v1.7.12 (-shellcheck= -pyflakes=)', 'go', [
  'run',
  'github.com/rhysd/actionlint/cmd/actionlint@v1.7.12',
  '-shellcheck=',
  '-pyflakes=',
  ...workflows,
]);

let bash;
try {
  bash = findBash();
} catch (error) {
  console.error(`ci-lint: ${error.message}`);
  bash = undefined;
}
if (bash === undefined) {
  ok = false;
} else {
  ok = run('CI script tests (.github/ci/tests/run.sh)', bash, ['.github/ci/tests/run.sh']) && ok;
}

console.log(ok ? '\nci-lint: passed' : '\nci-lint: FAILED');
process.exit(ok ? 0 : 1);
