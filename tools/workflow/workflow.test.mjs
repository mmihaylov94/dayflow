import test from 'node:test';
import assert from 'node:assert/strict';
import { execFileSync, spawnSync } from 'node:child_process';
import {
  mkdtempSync, mkdirSync, writeFileSync, readFileSync, rmSync, existsSync, cpSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative, resolve, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { startTask, launchSpec, main } from './start-task.mjs';
import { fingerprint } from './fingerprint.mjs';
import { validate } from './validate.mjs';

const projectRoot = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const date = new Date('2026-12-03T10:20:30.000Z');
const entrypoints = [
  '.claude/skills/dayflow-task/SKILL.md',
  '.claude/agents/dayflow-planner.md',
  'tools/workflow/start-task.mjs',
  'docs/CLAUDE_WORKFLOW.md',
  'docs/WORKFLOW_EXECUTION.md',
];
const taskPath = 'docs/tasks/2026-12-03-example';

function runGit(root, ...args) {
  return execFileSync('git', args, { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
}

function put(root, path, text) {
  const full = join(root, path);
  mkdirSync(dirname(full), { recursive: true });
  writeFileSync(full, text);
}

function fixture(t, { workflow = true, bugWorkflow = true } = {}) {
  const container = mkdtempSync(join(tmpdir(), 'dayflow-workflow-test-'));
  const root = join(container, 'repo');
  mkdirSync(root);
  t.after(() => {
    const target = resolve(container);
    const parent = resolve(tmpdir());
    const rel = relative(parent, target);
    assert.ok(rel.startsWith('dayflow-workflow-test-') && !rel.includes(sep) && !rel.includes('..'),
      'Cleanup must remain inside this test-owned temporary directory');
    rmSync(target, { recursive: true, force: true });
  });
  runGit(root, 'init', '--initial-branch=main');
  runGit(root, 'config', 'user.name', 'Workflow Test');
  runGit(root, 'config', 'user.email', 'workflow-test@example.invalid');
  runGit(root, 'config', 'commit.gpgsign', 'false');
  runGit(root, 'config', 'core.autocrlf', 'false');
  const hooks = join(container, 'empty-hooks');
  mkdirSync(hooks);
  runGit(root, 'config', 'core.hooksPath', hooks);
  const paths = ['source.txt', '.gitignore'];
  put(root, 'source.txt', 'original\n');
  put(root, '.gitignore', '.dayflow/\n');
  if (workflow) {
    for (const path of entrypoints) put(root, path, 'fixture entrypoint\n');
    paths.push(...entrypoints);
    if (bugWorkflow) {
      for (const path of ['.claude/skills/dayflow-bug/SKILL.md', '.claude/agents/dayflow-bug-investigator.md']) {
        put(root, path, 'fixture bug entrypoint');
        paths.push(path);
      }
    }
  }
  runGit(root, 'add', '--', ...paths);
  runGit(root, 'commit', '-m', 'Create test fixture');
  runGit(root, 'update-ref', 'refs/remotes/origin/main', 'HEAD');
  const start = overrides => startTask({
    cwd: root, slug: 'example', prompt: 'Build the requested change.',
    launch: false, fetch: false, now: date, ...overrides,
  });
  return { root, container, start };
}

test('launch specification starts a fresh interactive session without bypass or resume flags', () => {
  for (const platform of ['win32', 'linux', 'darwin']) {
    const spec = launchSpec(taskPath, 'new-session-id', platform, { KEEP_ME: 'yes' });
    assert.equal(spec.command, platform === 'win32' ? 'claude.exe' : 'claude');
    assert.deepEqual(spec.args, ['--session-id', 'new-session-id', '/dayflow-task ' + taskPath]);
    assert.deepEqual(spec.env, { KEEP_ME: 'yes', CLAUDE_CODE_DISABLE_AUTO_MEMORY: '1' });
    assert.ok(!spec.args.some(arg => /resume|continue|fork|skip-permissions|--print/.test(arg)));
  }
});

test('new task preserves the exact prompt and binds its branch and fresh session to the selected base', t => {
  const { root, start } = fixture(t);
  const originalBranch = runGit(root, 'branch', '--show-current');
  const originalHead = runGit(root, 'rev-parse', 'HEAD');
  const prompt = '  Keep my whitespace.\r\nБългарски 😀\n$(literal) and \x60literal\x60\n\n';
  const calls = [];
  const result = start({
    prompt, launch: true,
    runClaude(command, args, options) {
      calls.push({ command, args, options });
      return { status: 0 };
    },
  });
  assert.equal(readFileSync(join(root, taskPath, 'prompts/001.md'), 'utf8'), prompt);
  const record = JSON.parse(readFileSync(join(root, taskPath, 'task.json'), 'utf8'));
  assert.equal(record.base_commit, originalHead);
  assert.equal(record.base_ref, 'origin/main');
  assert.equal(record.created_at, date.toISOString());
  assert.equal(record.branch, 'feat/2026-12-03-example');
  assert.equal(record.initial_state, 'initialized');
  assert.equal(record.delivery, 'pull-request');
  assert.match(record.session_id, /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/);
  assert.equal(record.session_id, result.sessionId);
  assert.equal(runGit(root, 'branch', '--show-current'), record.branch);
  assert.equal(runGit(root, 'rev-parse', originalBranch), originalHead);
  assert.throws(() => runGit(root, 'rev-parse', '--abbrev-ref', '@{upstream}'));
  assert.deepEqual(calls[0].args, ['--version']);
  assert.deepEqual(calls[1].args, ['--session-id', result.sessionId, '/dayflow-task ' + taskPath]);
  assert.equal(calls[1].options.env.CLAUDE_CODE_DISABLE_AUTO_MEMORY, '1');
  assert.equal(calls[1].options.stdio, 'inherit');
  assert.ok(existsSync(join(root, taskPath, 'status.md')));
});

test('an explicit feature base is pinned without moving main or adding an upstream', t => {
  const { root, start } = fixture(t);
  const mainHead = runGit(root, 'rev-parse', 'main');
  runGit(root, 'switch', '-c', 'feat/existing-base');
  put(root, 'source.txt', 'feature base\n');
  runGit(root, 'add', '--', 'source.txt');
  runGit(root, 'commit', '-m', 'Prepare feature base');
  const baseHead = runGit(root, 'rev-parse', 'HEAD');
  start({ base: 'feat/existing-base' });
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), baseHead);
  assert.equal(runGit(root, 'rev-parse', 'main'), mainHead);
  assert.equal(JSON.parse(readFileSync(join(root, taskPath, 'task.json'))).base_commit, baseHead);
});

for (const stage of [false, true]) {
  test('dirty ' + (stage ? 'index' : 'working tree') + ' is preserved and blocks task startup', t => {
    const { root, start } = fixture(t);
    put(root, 'source.txt', 'unfinished user work\n');
    if (stage) runGit(root, 'add', '--', 'source.txt');
    const before = runGit(root, 'status', '--porcelain=v1', '-uall');
    assert.throws(() => start(), /not clean/);
    assert.equal(runGit(root, 'status', '--porcelain=v1', '-uall'), before);
    assert.equal(runGit(root, 'branch', '--show-current'), 'main');
    assert.equal(readFileSync(join(root, 'source.txt'), 'utf8'), 'unfinished user work\n');
    assert.ok(!existsSync(join(root, taskPath)));
  });
}

test('untracked files also block startup', t => {
  const { root, start } = fixture(t);
  put(root, 'new-user-work.txt', 'do not touch\n');
  assert.throws(() => start(), /not clean/);
  assert.equal(readFileSync(join(root, 'new-user-work.txt'), 'utf8'), 'do not touch\n');
});

test('invalid slug, empty prompt and unsafe base fail before Git mutation', t => {
  const { root, start } = fixture(t);
  for (const slug of ['../escape', 'Uppercase', '--bad', 'two words', 'a'.repeat(61)]) {
    assert.throws(() => start({ slug }), /slug/);
  }
  for (const base of ['--help', '../outside', 'main..HEAD', 'main;echo injected']) {
    assert.throws(() => start({ base }), /--base/);
  }
  assert.throws(() => start({ prompt: ' \n\t' }), /prompt/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'status', '--porcelain=v1', '-uall'), '');
});

test('existing task branch is not reused or overwritten', t => {
  const { root, start } = fixture(t);
  runGit(root, 'branch', 'feat/2026-12-03-example');
  assert.throws(() => start(), /already exists/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.ok(!existsSync(join(root, taskPath)));
});

test('a base missing workflow files is refused before switching branches', t => {
  const { root, start } = fixture(t, { workflow: false });
  assert.throws(() => start(), /base lacks the workflow/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'status', '--porcelain=v1', '-uall'), '');
  assert.equal(runGit(root, 'branch', '--list', 'feat/2026-12-03-example'), '');
});

test('a task record present only on the chosen base is not overwritten', t => {
  const { root, start } = fixture(t);
  runGit(root, 'switch', '-c', 'base-with-record');
  put(root, taskPath + '/prompts/001.md', 'existing record\n');
  runGit(root, 'add', '--', taskPath + '/prompts/001.md');
  runGit(root, 'commit', '-m', 'Existing task record');
  runGit(root, 'switch', 'main');
  assert.throws(() => start({ base: 'base-with-record' }), /record already exists/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'show', 'base-with-record:' + taskPath + '/prompts/001.md'), 'existing record');
});

test('missing Claude fails before creating a branch', t => {
  const { root, start } = fixture(t);
  assert.throws(() => start({ launch: true, runClaude: () => ({ status: null, error: new Error('not found') }) }),
    /Claude Code is unavailable/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.ok(!existsSync(join(root, taskPath)));
});

test('interrupted Claude launch preserves the new branch and task for recovery', t => {
  const { root, start } = fixture(t);
  assert.throws(() => start({
    launch: true,
    runClaude: (_command, args) => ({ status: args[0] === '--version' ? 0 : 130 }),
  }), /Task preserved/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'feat/2026-12-03-example');
  assert.equal(readFileSync(join(root, taskPath, 'prompts/001.md'), 'utf8'), 'Build the requested change.');
  assert.ok(existsSync(join(root, taskPath, 'status.md')));
});

test('CLI refuses ambiguous or unknown arguments before changing a repository', () => {
  assert.throws(() => main(['example', '--prompt', 'one', '--prompt-file', 'two']), /exactly one/);
  assert.throws(() => main(['example']), /exactly one/);
  assert.throws(() => main(['example', '--prompt', 'one', '--unknown']), /Unknown option/);
});

test('CLI --prompt-file reads an external file exactly and --no-launch never calls Claude', t => {
  const { root, container } = fixture(t);
  const remote = join(container, 'origin.git');
  runGit(container, 'init', '--bare', remote);
  runGit(root, 'remote', 'add', 'origin', remote);
  runGit(root, 'push', 'origin', 'main');
  const prompt = 'Long prompt with spaces\r\nUnicode: седмица 😀\n';
  const promptFile = join(container, 'my task prompt.md');
  writeFileSync(promptFile, prompt);
  const child = spawnSync(process.execPath, [
    join(projectRoot, 'tools/workflow/start-task.mjs'), 'cli-task',
    '--prompt-file', promptFile, '--no-launch',
  ], { cwd: root, encoding: 'utf8' });
  assert.equal(child.status, 0, child.stderr);
  const match = child.stdout.match(/Task: (docs\/tasks\/[^\r\n]+)/);
  assert.ok(match, child.stdout);
  assert.equal(readFileSync(join(root, match[1], 'prompts/001.md'), 'utf8'), prompt);
});

test('fingerprint detects edits, additions and deletions but ignores audit and ignored output', t => {
  const { root } = fixture(t);
  const initial = fingerprint(root);
  put(root, 'source.txt', 'changed\n');
  const edited = fingerprint(root);
  assert.notEqual(edited, initial);
  put(root, 'new-file.txt', 'new content\n');
  const added = fingerprint(root);
  assert.notEqual(added, edited);
  rmSync(join(root, 'source.txt'));
  const deleted = fingerprint(root);
  assert.notEqual(deleted, added);
  put(root, 'docs/tasks/current/verification.md', 'Checks passed, exact evidence.\n');
  put(root, '.dayflow/build.log', 'generated output\n');
  assert.equal(fingerprint(root), deleted);
});

test('staging and committing the same edited, added and deleted content preserves its fingerprint', t => {
  const { root } = fixture(t);
  put(root, 'new-file.txt', 'new content\n');
  put(root, 'docs/CLAUDE_WORKFLOW.md', 'edited guide\n');
  rmSync(join(root, 'source.txt'));
  const verified = fingerprint(root);
  runGit(root, 'add', '--', 'new-file.txt', 'docs/CLAUDE_WORKFLOW.md', 'source.txt');
  assert.equal(fingerprint(root), verified, 'Staging unchanged working content must not stale evidence');
  runGit(root, 'commit', '-m', 'Commit tested content');
  assert.equal(fingerprint(root), verified, 'The same committed content must retain its evidence hash');
});

test('tooling validator detects writable reviewer tools and permission expansion', t => {
  const { root } = fixture(t);
  cpSync(join(projectRoot, '.claude'), join(root, '.claude'), { recursive: true });
  for (const path of ['AGENTS.md', 'CLAUDE.md', 'docs/WORKFLOW_SOURCES.md',
    'tools/workflow/fingerprint.mjs', 'tools/workflow/workflow.test.mjs',
    'tools/workflow/agent-audit.mjs', 'tools/workflow/audit-report.mjs',
    'tools/workflow/agent-audit.test.mjs', 'docs/AGENT_AUDIT.md',
    'tools/workflow/audit-store.mjs', 'tools/workflow/claude-settings.mjs', 'tools/workflow/collector.mjs',
    'tools/workflow/collector-windows.mjs', 'tools/workflow/collector.test.mjs', 'tools/workflow/collector-lifecycle.test.mjs',
    '.github/workflows/workflow-tools.yml']) put(root, path, 'fixture\n');
  assert.deepEqual(validate(root), []);
  const critic = '.claude/agents/dayflow-plan-critic.md';
  put(root, critic, readFileSync(join(root, critic), 'utf8').replace('Read, Glob, Grep', 'Read, Glob, Grep, Bash'));
  put(root, '.claude/settings.json', JSON.stringify({
    autoMemoryEnabled: false, permissions: { allow: ['Bash(*)'] },
  }));
  const errors = validate(root);
  assert.ok(errors.some(message => /read-only/.test(message)), errors.join('\n'));
  assert.ok(errors.some(message => /permission expansion/.test(message)), errors.join('\n'));
});

function commitFile(root, path, content, message = 'Add fixture work') {
  put(root, path, content);
  runGit(root, 'add', '--', path);
  runGit(root, 'commit', '-m', message);
  return runGit(root, 'rev-parse', 'HEAD');
}

function localOrigin(root, container) {
  const remote = join(container, 'origin.git');
  runGit(container, 'init', '--bare', remote);
  runGit(root, 'remote', 'add', 'origin', remote);
  runGit(root, 'push', 'origin', 'main');
  runGit(root, 'symbolic-ref', 'refs/remotes/origin/HEAD', 'refs/remotes/origin/main');
  return remote;
}

function record(root, path = taskPath) {
  return JSON.parse(readFileSync(join(root, path, 'task.json'), 'utf8'));
}

test('named existing local branch retains its history and records existing-local mode', t => {
  const { root, start } = fixture(t);
  const originalMain = runGit(root, 'rev-parse', 'main');
  runGit(root, 'switch', '-c', 'feat/weekly-view');
  const existingHead = commitFile(root, 'feature.txt', 'existing work\n');
  runGit(root, 'switch', 'main');
  const result = start({ branch: 'feat/weekly-view' });
  assert.equal(result.branchMode, 'existing-local');
  assert.equal(result.sessionId, null, 'No-launch initialization must not invent a resumable session');
  assert.equal(record(root).session_id, null);
  assert.equal(runGit(root, 'branch', '--show-current'), 'feat/weekly-view');
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), existingHead);
  assert.equal(runGit(root, 'rev-parse', 'main'), originalMain);
  assert.equal(readFileSync(join(root, 'feature.txt'), 'utf8'), 'existing work\n');
  assert.equal(record(root).base_ref, 'refs/heads/feat/weekly-view');
  assert.equal(record(root).base_commit, existingHead);
});

test('named local branch ahead of origin keeps the unpushed commit', t => {
  const { root, container, start } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'switch', '-c', 'feat/ahead');
  runGit(root, 'push', 'origin', 'feat/ahead');
  const remoteHead = runGit(root, 'rev-parse', 'origin/feat/ahead');
  const localHead = commitFile(root, 'unpushed.txt', 'keep this\n');
  runGit(root, 'switch', 'main');
  start({ branch: 'feat/ahead' });
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), localHead);
  assert.equal(runGit(root, 'rev-parse', 'origin/feat/ahead'), remoteHead);
  assert.equal(record(root).base_commit, localHead);
});

test('named local branch behind origin is fast-forwarded without a merge commit', t => {
  const { root, container, start } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'branch', 'feat/behind');
  const oldHead = runGit(root, 'rev-parse', 'feat/behind');
  runGit(root, 'switch', '-c', 'prepare-remote');
  const remoteHead = commitFile(root, 'remote-work.txt', 'remote work\n');
  runGit(root, 'push', 'origin', 'HEAD:refs/heads/feat/behind');
  runGit(root, 'switch', 'main');
  start({ branch: 'feat/behind' });
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), remoteHead);
  assert.equal(runGit(root, 'rev-parse', 'HEAD^'), oldHead);
  assert.equal(record(root).base_ref, 'refs/remotes/origin/feat/behind');
  assert.equal(record(root).base_commit, remoteHead);
  assert.equal(record(root).branch_mode, 'existing-local');
});

test('diverged local and origin branches fail without moving either branch or current checkout', t => {
  const { root, container, start } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'switch', '-c', 'feat/diverged');
  const localHead = commitFile(root, 'local.txt', 'local work\n');
  runGit(root, 'switch', '-c', 'prepare-remote', 'main');
  const remoteHead = commitFile(root, 'remote.txt', 'remote work\n');
  runGit(root, 'push', 'origin', 'HEAD:refs/heads/feat/diverged');
  runGit(root, 'switch', 'main');
  assert.throws(() => start({ branch: 'feat/diverged' }), /diverged/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'rev-parse', 'feat/diverged'), localHead);
  assert.equal(runGit(root, 'rev-parse', 'origin/feat/diverged'), remoteHead);
  assert.equal(runGit(root, 'status', '--porcelain=v1', '-uall'), '');
  assert.ok(!existsSync(join(root, taskPath)));
});

test('remote-only named branch becomes a local tracking branch at the same commit', t => {
  const { root, container, start } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'switch', '-c', 'prepare-remote');
  const remoteHead = commitFile(root, 'remote-only.txt', 'preserve origin\n');
  runGit(root, 'push', 'origin', 'HEAD:refs/heads/feat/remote-only');
  runGit(root, 'switch', 'main');
  start({ branch: 'feat/remote-only' });
  assert.equal(runGit(root, 'branch', '--show-current'), 'feat/remote-only');
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), remoteHead);
  assert.equal(runGit(root, 'rev-parse', '--abbrev-ref', '@{upstream}'), 'origin/feat/remote-only');
  assert.equal(record(root).branch_mode, 'existing-remote');
  assert.equal(record(root).base_ref, 'refs/remotes/origin/feat/remote-only');
});

test('a missing named branch is created from the selected base without tracking main', t => {
  const { root, start } = fixture(t);
  runGit(root, 'switch', '-c', 'prepared-base');
  const baseHead = commitFile(root, 'base.txt', 'selected base\n');
  runGit(root, 'switch', 'main');
  start({ branch: 'feat/named-task', base: 'prepared-base' });
  assert.equal(runGit(root, 'branch', '--show-current'), 'feat/named-task');
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), baseHead);
  assert.equal(record(root).branch_mode, 'new');
  assert.equal(record(root).base_ref, 'prepared-base');
  assert.throws(() => runGit(root, 'rev-parse', '--abbrev-ref', '@{upstream}'));
});

test('explicit base conflicts with an existing local or remote-only branch before switching', t => {
  const { root, container, start } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'branch', 'feat/existing-local');
  runGit(root, 'push', 'origin', 'HEAD:refs/heads/feat/existing-remote');
  for (const branch of ['feat/existing-local', 'feat/existing-remote']) {
    assert.throws(() => start({ branch, base: 'origin/main' }), /--base is only for a new branch/);
    assert.equal(runGit(root, 'branch', '--show-current'), 'main');
    assert.ok(!existsSync(join(root, taskPath)));
  }
});

test('default bug task creates bug branch and launches the investigation workflow', t => {
  const { root, start } = fixture(t);
  const calls = [];
  const result = start({
    workflow: 'bug', launch: true,
    runClaude(command, args) {
      calls.push({ command, args });
      return { status: 0 };
    },
  });
  assert.equal(result.branch, 'bug/2026-12-03-example');
  assert.equal(result.workflow, 'bug');
  assert.equal(runGit(root, 'branch', '--show-current'), result.branch);
  assert.equal(record(root).workflow, 'bug');
  assert.equal(record(root).branch_mode, 'new');
  assert.equal(calls[1].args[2], '/dayflow-bug ' + taskPath);
  assert.match(readFileSync(join(root, taskPath, 'status.md'), 'utf8'), /reproduce the bug/);
  assert.throws(() => runGit(root, 'rev-parse', '--abbrev-ref', '@{upstream}'));
});

test('existing bug branch is reused, while bug tasks refuse other branch prefixes', t => {
  const { root, start } = fixture(t);
  for (const branch of ['feat/wrong', 'fix/wrong', 'Bug/wrong']) {
    assert.throws(() => start({ workflow: 'bug', branch }), /bug\/ branch/);
    assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  }
  runGit(root, 'branch', 'bug/editor-failure');
  start({ workflow: 'bug', branch: 'bug/editor-failure' });
  assert.equal(record(root).branch_mode, 'existing-local');
  assert.equal(record(root).workflow, 'bug');
});

test('protected main, master and advertised origin default branches are never selected', t => {
  const { root, start } = fixture(t);
  runGit(root, 'branch', 'master');
  runGit(root, 'branch', 'trunk');
  runGit(root, 'update-ref', 'refs/remotes/origin/trunk', 'HEAD');
  runGit(root, 'symbolic-ref', 'refs/remotes/origin/HEAD', 'refs/remotes/origin/trunk');
  for (const branch of ['main', 'MAIN', 'master', 'Master', 'trunk', 'TRUNK']) {
    assert.throws(() => start({ branch }), /Cannot work on main, master or the origin default branch/);
    assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  }
  assert.equal(runGit(root, 'status', '--porcelain=v1', '-uall'), '');
});

test('invalid branch names and workflow choices fail without side effects', t => {
  const { root, start } = fixture(t);
  for (const branch of ['refs/heads/topic', 'origin/topic', 'HEAD', 'head', '--help', 'one two',
    'feat/../bad', 'feat/trailing.', 'feat/lock.lock', 'feat//double', 'feat/@{1}', 'feat/end/']) {
    assert.throws(() => start({ branch }), /branch/);
  }
  assert.throws(() => start({ workflow: 'unknown' }), /--workflow feature or bug/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'status', '--porcelain=v1', '-uall'), '');
});

test('a branch occupied by another worktree and its unfinished files remain untouched', t => {
  const { root, container, start } = fixture(t);
  runGit(root, 'branch', 'feat/occupied');
  const other = join(container, 'other-worktree');
  runGit(root, 'worktree', 'add', other, 'feat/occupied');
  put(other, 'source.txt', 'unfinished in another worktree\n');
  const before = runGit(other, 'status', '--porcelain=v1', '-uall');
  assert.throws(() => start({ branch: 'feat/occupied' }), /git switch/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(other, 'status', '--porcelain=v1', '-uall'), before);
  assert.equal(readFileSync(join(other, 'source.txt'), 'utf8'), 'unfinished in another worktree\n');
  assert.ok(!existsSync(join(root, taskPath)));
});

test('selected branch lacking bug workflow is refused before moving from the current checkout', t => {
  const { root, start } = fixture(t, { bugWorkflow: false });
  runGit(root, 'branch', 'bug/old-setup');
  assert.throws(() => start({ branch: 'bug/old-setup', workflow: 'bug' }), /base lacks the workflow/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.ok(!existsSync(join(root, taskPath)));
});

test('existing task record on a named branch is never overwritten', t => {
  const { root, start } = fixture(t);
  runGit(root, 'switch', '-c', 'feat/with-record');
  commitFile(root, taskPath + '/prompts/001.md', 'original task, do not replace\n');
  runGit(root, 'switch', 'main');
  assert.throws(() => start({ branch: 'feat/with-record' }), /record already exists/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'show', 'feat/with-record:' + taskPath + '/prompts/001.md'),
    'original task, do not replace');
});

test('default branch name colliding with origin is not silently reused', t => {
  const { root, container, start } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'push', 'origin', 'HEAD:refs/heads/bug/2026-12-03-example');
  assert.throws(() => start({ workflow: 'bug' }), /already exists/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'branch', '--list', 'bug/2026-12-03-example'), '');
});

test('CLI --branch and --workflow bug select the existing branch and preserve the prompt', t => {
  const { root, container } = fixture(t);
  localOrigin(root, container);
  runGit(root, 'branch', 'bug/cli-existing');
  const prompt = 'Fix the observed editor failure.';
  const child = spawnSync(process.execPath, [
    join(projectRoot, 'tools/workflow/start-task.mjs'), 'cli-bug',
    '--branch', 'bug/cli-existing', '--workflow', 'bug', '--prompt', prompt, '--no-launch',
  ], { cwd: root, encoding: 'utf8' });
  assert.equal(child.status, 0, child.stderr);
  assert.match(child.stdout, /Branch: bug\/cli-existing/);
  assert.match(child.stdout, /Workflow: bug/);
  const match = child.stdout.match(/Task: (docs\/tasks\/[^\r\n]+)/);
  assert.ok(match, child.stdout);
  assert.equal(record(root, match[1]).branch_mode, 'existing-local');
  assert.equal(record(root, match[1]).workflow, 'bug');
  assert.equal(record(root, match[1]).session_id, null);
  assert.equal(readFileSync(join(root, match[1], 'prompts/001.md'), 'utf8'), prompt);
});

test('validator enforces the intended model and effort profiles for all seven roles', t => {
  const { root } = fixture(t);
  cpSync(join(projectRoot, '.claude'), join(root, '.claude'), { recursive: true });
  for (const path of ['AGENTS.md', 'CLAUDE.md', 'docs/WORKFLOW_SOURCES.md',
    'tools/workflow/fingerprint.mjs', 'tools/workflow/workflow.test.mjs',
    'tools/workflow/agent-audit.mjs', 'tools/workflow/audit-report.mjs',
    'tools/workflow/agent-audit.test.mjs', 'docs/AGENT_AUDIT.md',
    'tools/workflow/audit-store.mjs', 'tools/workflow/claude-settings.mjs', 'tools/workflow/collector.mjs',
    'tools/workflow/collector-windows.mjs', 'tools/workflow/collector.test.mjs', 'tools/workflow/collector-lifecycle.test.mjs',
    '.github/workflows/workflow-tools.yml']) put(root, path, 'fixture\n');
  assert.deepEqual(validate(root), []);
  const profiles = {
    planner: ['opus', 'high'], 'plan-critic': ['opus', 'xhigh'],
    implementer: ['opus', 'high'], 'test-writer': ['sonnet', 'high'],
    'code-reviewer': ['opus', 'xhigh'], 'docs-updater': ['sonnet', 'medium'],
    'bug-investigator': ['opus', 'xhigh'],
  };
  for (const [role, [model, effort]] of Object.entries(profiles)) {
    const path = '.claude/agents/dayflow-' + role + '.md';
    const original = readFileSync(join(root, path), 'utf8');
    assert.match(original, new RegExp('^model: ' + model + '$', 'm'));
    assert.match(original, new RegExp('^effort: ' + effort + '$', 'm'));
    put(root, path, original.replace('model: ' + model, 'model: inherit'));
    assert.ok(validate(root).some(message => message.startsWith(path) && /model\/effort/.test(message)));
    put(root, path, original.replace('effort: ' + effort, 'effort: low'));
    assert.ok(validate(root).some(message => message.startsWith(path) && /model\/effort/.test(message)));
    put(root, path, original);
  }
  assert.deepEqual(validate(root), []);
});


test('missing execution protocol blocks startup before changing branch or creating a task', t => {
  const { root, start } = fixture(t);
  rmSync(join(root, 'docs/WORKFLOW_EXECUTION.md'));
  runGit(root, 'add', '--', 'docs/WORKFLOW_EXECUTION.md');
  runGit(root, 'commit', '-m', 'Fixture without execution protocol');
  runGit(root, 'update-ref', 'refs/remotes/origin/main', 'HEAD');
  const before = runGit(root, 'rev-parse', 'HEAD');
  assert.throws(() => start(), /base lacks the workflow/);
  assert.equal(runGit(root, 'branch', '--show-current'), 'main');
  assert.equal(runGit(root, 'rev-parse', 'HEAD'), before);
  assert.equal(runGit(root, 'status', '--porcelain'), '');
  assert.ok(!existsSync(join(root, taskPath)));
});
