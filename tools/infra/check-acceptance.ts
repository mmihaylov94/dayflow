// Acceptance matrix check, part of `pnpm run infra:staging:validate` (Kordrun "infra-validate").
//
// Usage: node tools/infra/check-acceptance.ts [--final]
//
// Checks docs/V3_ACCEPTANCE.md against docs/V3_SPEC.md and the files of this repository:
//    - every acceptance ID of the specification has exactly one matrix row, and no other ID is named;
//    - every table with a "Verification status" column uses only the allowed words;
//    - a "Verified ..." row names evidence, and a deferred or unresolved row says what is left;
//    - every reference exists: `XxxTest` and `XxxTest.method` (a Kotlin test that is not ignored),
//      `file › text` (a file of the repository that contains the text), and `path/file.ext`.
// It cannot see whether a test asserts the requirement, or when it last passed.
//
// A row that still waits for a run says `PENDING: live` or `PENDING: emulator`. That is a warning
// here and an error with --final, which the last check before a release commit uses.
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import path from 'node:path';

export const SPEC = 'docs/V3_SPEC.md';
export const MATRIX = 'docs/V3_ACCEPTANCE.md';
export const STATUSES: readonly string[] = [
  'Verified automatically',
  'Verified on disposable emulators',
  'Verified with a real isolated backend',
  'Verified through simulation',
  'Deferred to private staging',
  'Deferred to physical-device testing',
  'Unresolved or blocked',
];
const PENDING: readonly string[] = ['PENDING: live', 'PENDING: emulator'];

export interface Repository {
  /** Paths with `/`, relative to the root. */
  files: readonly string[];
  read(file: string): string;
}

export interface Outcome {
  errors: string[];
  /** Lines of the matrix that still hold the marker. */
  pending: string[];
  ids: number;
  statuses: Map<string, number>;
}

/** Tracked files and new files that are not ignored. */
export function openRepository(root: string): Repository {
  const git = spawnSync('git', ['ls-files', '-z', '--cached', '--others', '--exclude-standard'], { cwd: root, encoding: 'utf8', maxBuffer: 1 << 26 });
  if (git.status !== 0) throw new Error('git ls-files failed');
  return {
    files: git.stdout.split('\0').filter((file) => file !== ''),
    read: (file) => readFileSync(path.join(root, ...file.split('/')), 'utf8').replaceAll('\r\n', '\n'),
  };
}

const spans = (text: string): string[] => [...text.matchAll(/`([^`]+)`/g)].map((match) => match[1] ?? '');
const cellsOf = (line: string): string[] => line.trim().replace(/^\||\|$/g, '').split(/(?<!\\)\|/).map((cell) => cell.trim());

/** Why [span] names nothing that exists, or undefined. `null` when it is no reference at all. */
export function problemOf(span: string, repository: Repository): string | null | undefined {
  const named = (name: string): string[] => repository.files.filter((file) => file === name || file.endsWith(`/${name}`));
  const test = /^([A-Z]\w*Test)(?:\.(\w+))?$/.exec(span);
  if (test) {
    const [, name, method] = test;
    const files = named(`${name}.kt`).filter((file) => /^apps\/mobile\/.*Test\/kotlin\//.test(file));
    if (files.length === 0) return `no test class ${name}`;
    if (method === undefined) return undefined;
    const found = files.map((file) => new RegExp(`@Test\\b((?:\\s*@\\w+(?:\\([^)]*\\))?)*)\\s+fun ${method}\\(`).exec(repository.read(file))).find(Boolean);
    if (!found) return `no test ${span}`;
    return found[1]?.includes('@Ignore') ? `${span} is ignored` : undefined;
  }
  const text = /^(\S+) › (.+)$/.exec(span);
  if (text) {
    const files = named(text[1] ?? '');
    if (files.length === 0) return `no file ${text[1]}`;
    return files.some((file) => repository.read(file).includes(text[2] ?? '')) ? undefined : `${text[1]} does not contain "${text[2]}"`;
  }
  if (/^[\w./-]+\.(?:kt|kts|ts|sh|yml|yaml|json|xml|prisma|tsv|md)$/.test(span)) return named(span).length > 0 ? undefined : `no file ${span}`;
  return null;
}

export function checkAcceptance(repository: Repository): Outcome {
  const errors: string[] = [];
  const pending: string[] = [];
  const statuses = new Map<string, number>();
  const known = new Set([...repository.read(SPEC).matchAll(/^- \*\*(AC-[A-Z]{2}\d+) /gm)].map((match) => match[1] ?? ''));
  if (known.size === 0) errors.push(`${SPEC}: no acceptance ID found`);
  const rows = new Map<string, number>();
  let header: string[] | undefined;
  let isCode = false;

  for (const [index, line] of repository.read(MATRIX).split('\n').entries()) {
    const at = `${MATRIX}:${index + 1}`;
    if (line.includes('PENDING')) pending.push(`${at}: ${line.replace(/^\| /, '').slice(0, 60)}`);
    if (line.startsWith('```')) isCode = !isCode;
    if (isCode) continue;
    for (const [id] of line.matchAll(/AC-[A-Z]{2}\d+/g)) if (!known.has(id)) errors.push(`${at}: ${id} is not in ${SPEC}`);
    for (const span of spans(line)) {
      const problem = problemOf(span, repository);
      if (problem) errors.push(`${at}: ${problem}`);
    }
    if (!line.startsWith('|')) {
      header = undefined;
      continue;
    }
    const cells = cellsOf(line);
    if (!header) {
      header = cells;
      continue;
    }
    if (/^:?-+:?$/.test(cells[0] ?? '') || !header.includes('Verification status')) continue;
    if (cells.length !== header.length) {
      errors.push(`${at}: ${cells.length} cells, expected ${header.length}`);
      continue;
    }
    const cell = (name: string): string => cells[header?.indexOf(name) ?? -1] ?? '';
    if (header[0] === 'Acceptance ID') rows.set(cells[0] ?? '', (rows.get(cells[0] ?? '') ?? 0) + 1);

    const words = cell('Verification status').split(';').map((word) => word.trim());
    if (new Set(words).size !== words.length) errors.push(`${at}: a status is repeated`);
    for (const word of words) {
      if (!STATUSES.includes(word) && !PENDING.includes(word)) errors.push(`${at}: "${word}" is not an allowed status`);
      else if (header[0] === 'Acceptance ID') statuses.set(word, (statuses.get(word) ?? 0) + 1);
    }
    const evidence = spans(cell('Test or other evidence')).map((span) => ({ span, problem: problemOf(span, repository) }));
    for (const { span, problem } of evidence) if (problem === null) errors.push(`${at}: \`${span}\` is no reference that can be checked`);
    if (words.some((word) => word.startsWith('Verified')) && evidence.length === 0) errors.push(`${at}: verified without named evidence`);
    if (words.some((word) => /^(?:Deferred|Unresolved)/.test(word)) && /^(?:None\.?|-|)$/.test(cell('Outstanding release-stage requirement'))) {
      errors.push(`${at}: deferred or unresolved, but nothing is outstanding`);
    }
  }
  for (const id of known) if (rows.get(id) !== 1) errors.push(`${MATRIX}: ${id} has ${rows.get(id) ?? 0} rows, expected 1`);
  for (const id of rows.keys()) if (!known.has(id)) errors.push(`${MATRIX}: the matrix has a row for "${id}"`);
  return { errors, pending, ids: known.size, statuses };
}

export function main(argv: readonly string[], root: string): number {
  const isFinal = argv.length === 1 && argv[0] === '--final';
  if (argv.length > 0 && !isFinal) {
    console.error(`usage: node tools/infra/check-acceptance.ts [--final] (got: ${argv.join(' ')})`);
    return 2;
  }
  const { errors, pending, ids, statuses } = checkAcceptance(openRepository(root));
  for (const error of errors) console.error(`error: ${error}`);
  for (const line of pending) console.error(`${isFinal ? 'error' : 'warning'}: pending: ${line}`);
  for (const [status, count] of statuses) console.log(`${String(count).padStart(4)}  ${status}`);
  const failed = errors.length > 0 || (isFinal && pending.length > 0);
  console.log(`${MATRIX}: ${ids} acceptance IDs, ${errors.length} problem(s), ${pending.length} pending line(s): ${failed ? 'FAILED' : 'passed'}.`);
  return failed ? 1 : 0;
}

if (import.meta.main) {
  process.exitCode = main(process.argv.slice(2), path.resolve(import.meta.dirname, '..', '..'));
}
