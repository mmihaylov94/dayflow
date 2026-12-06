#!/usr/bin/env node
// Validate this repository's deliberately small Claude configuration subset.
// Exit 0: valid; 1: invalid. This is not a full YAML parser or Claude runtime test.
import { readdirSync, readFileSync, existsSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

// Model and effort per role. They must equal agents.profiles in the root kordrun.config.json
// (workflow.test.mjs checks this); turn limits are compared with the agent frontmatter there.
export const PROFILES = Object.freeze(Object.fromEntries(Object.entries({
  planner: ['opus', 'high'], 'plan-critic': ['opus', 'xhigh'],
  implementer: ['opus', 'high'], 'test-writer': ['sonnet', 'high'],
  'code-reviewer': ['opus', 'xhigh'], 'docs-updater': ['sonnet', 'medium'],
  'bug-investigator': ['opus', 'xhigh'],
}).map(([role, [model, effort]]) => [role, Object.freeze({ model, effort })])));

export const LEGACY_HOOKS_MESSAGE =
  'legacy hooks; Dayflow captures through the user-level Kordrun plugin, so project settings must not install hooks or reference agent-audit.mjs.';

// settings.local.json is git-ignored per user; it is checked only when it is tracked.
function tracked(root, path) {
  const result = spawnSync('git', ['ls-files', '--error-unmatch', '--', path],
    { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], windowsHide: true });
  return result.status === 0;
}

export function validate(root = resolve(fileURLToPath(new URL('../..', import.meta.url)))) {
  const errors = [];
  const profiles = Object.fromEntries(Object.entries(PROFILES).map(([role, { model, effort }]) => [role, [model, effort]]));
  const agents = Object.keys(profiles).map(name => 'dayflow-' + name);
  const skills = ['task', 'bug', 'audit', 'test', 'commit', 'ci', 'ui-review'].map(name => 'dayflow-' + name);
  const parse = path => {
    const body = readFileSync(join(root, path), 'utf8');
    const match = body.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n/);
    if (!match) { errors.push(path + ': missing frontmatter'); return {}; }
    const fields = {};
    for (const line of match[1].split(/\r?\n/)) {
      const pair = line.match(/^([A-Za-z][A-Za-z-]*): (.+)$/);
      if (!pair) errors.push(path + ': unsupported frontmatter line ' + line);
      else if (Object.hasOwn(fields, pair[1])) errors.push(path + ': duplicate field ' + pair[1]);
      else fields[pair[1]] = pair[2];
    }
    return fields;
  };
  for (const name of agents) {
    const path = '.claude/agents/' + name + '.md';
    if (!existsSync(join(root, path))) { errors.push('Missing ' + path); continue; }
    const fields = parse(path);
    for (const key of Object.keys(fields)) {
      if (!['name', 'description', 'tools', 'model', 'effort', 'maxTurns'].includes(key)) errors.push(path + ': unexpected ' + key);
    }
    if (fields.name !== name || !fields.description) errors.push(path + ': name/description invalid');
    const [model, effort] = profiles[name.slice('dayflow-'.length)];
    if (fields.model !== model || fields.effort !== effort) errors.push(path + ': model/effort profile invalid');
    if (!/^[1-9]\d*$/.test(fields.maxTurns ?? '')) errors.push(path + ': turn bound invalid');
    if (!fields.tools) errors.push(path + ': tools missing');
    if (['dayflow-planner', 'dayflow-plan-critic', 'dayflow-code-reviewer'].includes(name) &&
      fields.tools !== 'Read, Glob, Grep') errors.push(path + ': reviewer tools must be read-only');
  }
  for (const name of skills) {
    const path = '.claude/skills/' + name + '/SKILL.md';
    if (!existsSync(join(root, path))) { errors.push('Missing ' + path); continue; }
    const fields = parse(path);
    if (fields.name !== name || !fields.description) errors.push(path + ': name/description invalid');
    for (const key of Object.keys(fields)) {
      if (!['name', 'description', 'argument-hint'].includes(key)) errors.push(path + ': unexpected ' + key);
    }
  }
  const actualAgents = readdirSync(join(root, '.claude/agents')).filter(name => name.endsWith('.md'));
  if (actualAgents.length !== agents.length) errors.push('Update the validator for added/removed agent definitions.');
  const actualSkills = readdirSync(join(root, '.claude/skills'));
  if (actualSkills.length !== skills.length) errors.push('Update the validator for added/removed skills.');
  const settingsText = readFileSync(join(root, '.claude/settings.json'), 'utf8');
  const settings = JSON.parse(settingsText);
  const legacyHooks = (path, text, value) => {
    if (Object.hasOwn(value ?? {}, 'hooks') || text.includes('agent-audit.mjs')) errors.push(path + ': ' + LEGACY_HOOKS_MESSAGE);
  };
  legacyHooks('.claude/settings.json', settingsText, settings);
  if (settings.autoMemoryEnabled !== false ||
      Object.keys(settings).some(key => !['autoMemoryEnabled', 'hooks'].includes(key))) {
    errors.push('Settings must only disable auto-memory; permission expansion or other settings need review.');
  }
  const local = '.claude/settings.local.json';
  if (existsSync(join(root, local)) && tracked(root, local)) {
    const text = readFileSync(join(root, local), 'utf8');
    let value = null;
    try { value = JSON.parse(text); } catch { errors.push(local + ': invalid JSON'); }
    legacyHooks(local, text, value);
  }
  for (const path of ['AGENTS.md', 'CLAUDE.md', 'docs/CLAUDE_WORKFLOW.md', 'docs/WORKFLOW_EXECUTION.md', 'docs/WORKFLOW_AUDIT_RECORDS.md', 'docs/WORKFLOW_SOURCES.md',
    'tools/workflow/start-task.mjs', 'tools/workflow/task-record.mjs', 'tools/workflow/fingerprint.mjs', 'tools/workflow/workflow.test.mjs',
    'tools/workflow/agent-audit.mjs', 'tools/workflow/audit-report.mjs', 'tools/workflow/agent-audit.test.mjs', 'docs/AGENT_AUDIT.md',
    'tools/workflow/audit-store.mjs', 'tools/workflow/claude-settings.mjs', 'tools/workflow/collector.mjs',
    'tools/workflow/collector-windows.mjs', 'tools/workflow/collector.test.mjs', 'tools/workflow/collector-lifecycle.test.mjs',
    '.github/workflows/workflow-tools.yml']) {
    if (!existsSync(join(root, path))) errors.push('Missing ' + path);
  }
  return errors;
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try {
    const errors = validate();
    if (errors.length) throw new Error(errors.join('\n'));
    console.log('Workflow definitions and required files are valid.');
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
