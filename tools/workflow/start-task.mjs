#!/usr/bin/env node
// Start a new audited task. Exit 0: initialized/Claude succeeded; 1: failure.
// Uses native Claude Code on Windows (claude.exe), and claude on Linux/macOS.
import { execFileSync, spawnSync } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { parseArgs } from 'node:util';

export function git(cwd, ...args) {
  return execFileSync('git', args, { cwd, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim();
}

export function launchSpec(taskPath, sessionId, platform = process.platform, env = process.env) {
  return {
    command: platform === 'win32' ? 'claude.exe' : 'claude',
    args: ['--session-id', sessionId, '/dayflow-task ' + taskPath],
    env: { ...env, CLAUDE_CODE_DISABLE_AUTO_MEMORY: '1' },
  };
}

export function startTask({
  cwd = process.cwd(), slug, prompt, base = 'origin/main', launch = true,
  fetch = true, now = new Date(), runClaude = spawnSync,
}) {
  if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(slug ?? '') || slug.length > 60) {
    throw new Error('Use a lowercase task slug of at most 60 letters/digits/hyphens.');
  }
  if (typeof prompt !== 'string' || !prompt.trim()) throw new Error('A nonempty task prompt is required.');
  if (!/^[A-Za-z0-9][A-Za-z0-9._/-]*$/.test(base) || base.includes('..')) {
    throw new Error('Use an explicit branch, tag or commit as --base.');
  }
  const root = git(cwd, 'rev-parse', '--show-toplevel');
  if (git(root, 'status', '--porcelain=v1', '-uall')) {
    throw new Error('Working tree is not clean. Finish the current task or use a separate worktree; nothing was stashed.');
  }
  const id = now.toISOString().slice(0, 10) + '-' + slug;
  const branch = 'feat/' + id;
  const taskPath = 'docs/tasks/' + id;
  if (existsSync(join(root, taskPath)) || git(root, 'branch', '--list', branch)) {
    throw new Error('This task or branch already exists. Resume its record or choose a different slug.');
  }
  const sessionId = randomUUID();
  const spec = launchSpec(taskPath, sessionId);
  if (launch) {
    const version = runClaude(spec.command, ['--version'], { cwd: root, encoding: 'utf8' });
    if (version.error || version.status !== 0) {
      throw new Error('Native Claude Code is unavailable. Install it or use --no-launch to prepare only.');
    }
  }
  if (fetch) git(root, 'fetch', 'origin');
  const baseCommit = git(root, 'rev-parse', '--verify', '--end-of-options', base + '^{commit}');
  const basePaths = new Set(git(root, 'ls-tree', '-r', '--name-only', baseCommit).split('\n'));
  const entrypoints = [
    '.claude/skills/dayflow-task/SKILL.md',
    '.claude/agents/dayflow-planner.md',
    'tools/workflow/start-task.mjs',
    'docs/CLAUDE_WORKFLOW.md',
  ];
  if (entrypoints.some(path => !basePaths.has(path))) {
    throw new Error('Selected base lacks the workflow. Merge its setup PR first, or select a base that contains it.');
  }
  if ([...basePaths].some(path => path.startsWith(taskPath + '/'))) {
    throw new Error('The task record already exists on the selected base. Resume it instead.');
  }
  // Pin the resolved commit; do not make a feature branch track origin/main.
  git(root, 'switch', '--no-track', '-c', branch, baseCommit);
  const taskDir = join(root, taskPath);
  mkdirSync(join(taskDir, 'prompts'), { recursive: true });
  const task = {
    id, created_at: now.toISOString(), branch, base_ref: base, base_commit: baseCommit,
    session_id: sessionId, delivery: 'pull-request', initial_state: 'initialized',
  };
  writeFileSync(join(taskDir, 'task.json'), JSON.stringify(task, null, 2) + '\n', { flag: 'wx' });
  writeFileSync(join(taskDir, 'prompts/001.md'), prompt, { flag: 'wx' });
  writeFileSync(join(taskDir, 'status.md'),
    '# Task status\n\nInitialized. Next: read the original prompt, draft the plan, then clarify.\n',
    { flag: 'wx' });
  const result = { root, branch, taskPath, sessionId };
  if (launch) {
    const child = runClaude(spec.command, spec.args, { cwd: root, env: spec.env, stdio: 'inherit' });
    if (child.error || child.status !== 0) {
      throw new Error('Claude stopped or could not start. Task preserved at ' + taskPath +
        '. Resume from its status.md; do not rerun the new-task launcher.');
    }
  }
  return result;
}

export function main(argv = process.argv.slice(2)) {
  const { values, positionals } = parseArgs({
    args: argv, allowPositionals: true, options: {
      prompt: { type: 'string' }, 'prompt-file': { type: 'string' }, base: { type: 'string' },
      'no-launch': { type: 'boolean' }, help: { type: 'boolean' },
    },
  });
  if (values.help) {
    console.log('node tools/workflow/start-task.mjs <slug> --prompt "task" | --prompt-file <file>');
    console.log('Options: --base origin/main (default), --no-launch. Requires a clean checkout.');
    return;
  }
  if (positionals.length !== 1 || Boolean(values.prompt) === Boolean(values['prompt-file'])) {
    throw new Error('Supply one slug and exactly one of --prompt or --prompt-file. See --help.');
  }
  const prompt = values['prompt-file'] ? readFileSync(resolve(values['prompt-file']), 'utf8') : values.prompt;
  const result = startTask({ slug: positionals[0], prompt, base: values.base, launch: !values['no-launch'] });
  console.log('Task: ' + result.taskPath + '\nBranch: ' + result.branch);
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try { main(); } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
