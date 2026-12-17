// Application boundary check (docs/MONOREPO.md section 3, AC-MR3). No dependencies.
//
// Usage: node tools/boundaries/check.ts [root]
// - Without a root it scans the repository: the files `git ls-files` reports (tracked, plus
//   untracked files that are not ignored, so a new file is checked before its first commit).
// - With a root (a boundary-case fixture) it walks that directory and does not use git.
//
// Every application is a directory apps/<app>; every package is packages/<package>. Files under
// them with a scanned extension are split into tokens (text between whitespace, quotes and code
// delimiters, comments included). A file in apps/<a> violates the boundary when a line or token:
//   1. contains the path segment apps/<x> with x != a;
//   2. is a path (after an optional workspace:, npm:, link:, file: or portal: prefix) that
//      resolves to apps/<x> with x != a, or to apps itself. It uses the three readings of
//      .github/ci/mobile-boundary.sh (this checker also accepts \ separators and the prefixes
//      above, so it can only be stricter): a token with a . or .. segment is resolved (a) whole,
//      against the file's directory ("<rootDir>/src/../../<x>"), and (b) from its first . or ..
//      segment, against the file's directory ("$rootDir/../<x>"); a token with an apps/ segment
//      is resolved (c) from its first apps/ segment, against the repository root
//      ("$rootDir/apps/a/../<x>"). Any of the three landing in another application is a violation;
//   3. equals the package.json name of another application, or continues it with "/" or "@"
//      (also after one of those prefixes, so pnpm aliases such as workspace:<name>@* and
//      npm:<name>@1.0.0 are caught).
// A file in packages/<p> violates it for any application. Packages may be used by everyone.
//
// The check is conservative: a harmless string can be reported. It does not see computed
// specifiers (template strings such as `../${name}`, concatenation), and it does not resolve a
// variable prefix followed by extra plain segments, such as "$rootDir/x/y/../../../backend"
// (none of the three readings lands in apps/backend). In Kotlin, Kotlin Gradle
// scripts, TOML and .properties files a single quote is not a delimiter (Kotlin uses it for
// characters), so a path inside single quotes there is read as part of a longer token.
// Only these extensions are scanned: ts, tsx, mts, cts, js, jsx, mjs, cjs, json, jsonc, kt, kts,
// toml, properties, gradle, xml, yaml and yml. Other files (for example .vue, .svelte, .astro,
// .html, .css, .scss, .java, .sh and files without an extension) are not checked; extend
// DELIMITERS_BY_EXTENSION when an application adds such sources.
// It fails when it finds no application or no package, or when any application or package has
// no scanned file (so a dropped extension cannot silently empty a unit).
import { execFileSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';

export interface Violation {
  file: string;
  line: number;
  message: string;
}

export interface ScanResult {
  apps: string[];
  packages: string[];
  /** Scanned file count per unit, such as `apps/mobile` or `packages/contracts`. */
  filesPerUnit: Record<string, number>;
  filesScanned: number;
  violations: Violation[];
  /** Reasons the scan itself is invalid (no application, package or file). */
  errors: string[];
}

const DELIMITERS_JS = String.raw`\s"'\x60(){}\[\],;<>=`;
const DELIMITERS_NO_SINGLE_QUOTE = String.raw`\s"(){}\[\],;<>=`;
const DELIMITERS_WITH_SINGLE_QUOTE = String.raw`\s"'(){}\[\],;<>=`;

const DELIMITERS_BY_EXTENSION: Record<string, string> = {
  ts: DELIMITERS_JS,
  tsx: DELIMITERS_JS,
  mts: DELIMITERS_JS,
  cts: DELIMITERS_JS,
  js: DELIMITERS_JS,
  jsx: DELIMITERS_JS,
  mjs: DELIMITERS_JS,
  cjs: DELIMITERS_JS,
  json: DELIMITERS_JS,
  jsonc: DELIMITERS_JS,
  kt: DELIMITERS_NO_SINGLE_QUOTE,
  kts: DELIMITERS_NO_SINGLE_QUOTE,
  toml: DELIMITERS_NO_SINGLE_QUOTE,
  properties: DELIMITERS_NO_SINGLE_QUOTE,
  gradle: DELIMITERS_WITH_SINGLE_QUOTE, // Groovy uses single-quoted strings
  xml: DELIMITERS_WITH_SINGLE_QUOTE,
  yaml: DELIMITERS_WITH_SINGLE_QUOTE,
  yml: DELIMITERS_WITH_SINGLE_QUOTE,
};

export const SCANNED_EXTENSIONS = Object.keys(DELIMITERS_BY_EXTENSION);

// apps/<segment> not preceded by a name character, so "myapps/x" does not match.
const APP_SEGMENT = /(?:^|[^A-Za-z0-9_.-])apps[\\/]+([^\\/\s"'\x60(){}\[\],;<>=]+)/g;
const PATH_PROTOCOL = /^(?:workspace|npm|link|file|portal):/;

interface Unit {
  kind: 'apps' | 'packages';
  name: string;
}

function unitOf(file: string): Unit | undefined {
  const parts = file.split('/');
  if (parts.length < 3) return undefined;
  if (parts[0] === 'apps' || parts[0] === 'packages') {
    const name = parts[1];
    if (name === undefined || name === '') return undefined;
    return { kind: parts[0], name };
  }
  return undefined;
}

function extensionOf(file: string): string {
  const base = file.slice(file.lastIndexOf('/') + 1);
  const dot = base.lastIndexOf('.');
  return dot <= 0 ? '' : base.slice(dot + 1).toLowerCase();
}

/** Resolves a relative token against a directory; undefined when it leaves the root. */
function resolveRelative(directory: string, token: string): string | undefined {
  const stack = directory === '' ? [] : directory.split('/');
  for (const part of token.replaceAll('\\', '/').split('/')) {
    if (part === '' || part === '.') continue;
    if (part === '..') {
      if (stack.length === 0) return undefined;
      stack.pop();
    } else {
      stack.push(part);
    }
  }
  return stack.join('/');
}

/** Returns why `text` (one line of `file`) crosses the boundary of `unit`, if it does. */
function checkLine(
  file: string,
  unit: Unit,
  line: string,
  delimiters: string,
  appNames: Map<string, string>,
): string[] {
  const messages: string[] = [];
  const isForeignApp = (app: string): boolean => unit.kind === 'packages' || app !== unit.name;

  for (const match of line.matchAll(APP_SEGMENT)) {
    const app = match[1] ?? '';
    if (isForeignApp(app)) messages.push(`references apps/${app}`);
  }

  const directory = file.slice(0, file.lastIndexOf('/'));
  for (const raw of line.split(new RegExp(`[${delimiters}]+`))) {
    if (raw === '') continue;
    const token = raw.replace(PATH_PROTOCOL, '');
    // The three-way rule shared with .github/ci/mobile-boundary.sh (see the header): (a) the whole
    // token and (b) the token from its first . or .. segment, both against the file's directory;
    // (c) the token from its first apps/ segment, against the repository root.
    const segments = token.replaceAll('\\', '/').split('/');
    const dot = segments.findIndex((part) => part === '.' || part === '..');
    const apps = segments.findIndex((part, index) => part === 'apps' && index < segments.length - 1);
    const targets: (string | undefined)[] = [];
    if (dot > 0) targets.push(resolveRelative(directory, segments.join('/')));
    if (dot >= 0) targets.push(resolveRelative(directory, segments.slice(dot).join('/')));
    if (apps >= 0) targets.push(resolveRelative('', segments.slice(apps).join('/')));
    for (const target of targets) {
      if (target !== undefined) {
        const [top, app] = target.split('/');
        if (top === 'apps' && app === undefined) {
          messages.push(`path "${raw}" resolves to apps`);
        } else if (top === 'apps' && app !== undefined && isForeignApp(app)) {
          messages.push(`path "${raw}" resolves into apps/${app}`);
        }
      }
    }
    for (const [app, packageName] of appNames) {
      if (!isForeignApp(app)) continue;
      const usesName = (text: string): boolean =>
        text === packageName || text.startsWith(`${packageName}/`) || text.startsWith(`${packageName}@`);
      if (usesName(raw) || usesName(token)) {
        messages.push(`uses "${raw}", the package of apps/${app}`);
      }
    }
  }
  return messages;
}

/** Scans `files` (paths relative to `root`, with "/" separators). */
export function scan(root: string, files: readonly string[]): ScanResult {
  const apps = new Set<string>();
  const packages = new Set<string>();
  for (const file of files) {
    const unit = unitOf(file);
    if (unit?.kind === 'apps') apps.add(unit.name);
    if (unit?.kind === 'packages') packages.add(unit.name);
  }

  const appNames = new Map<string, string>();
  for (const app of apps) {
    const manifest = path.join(root, 'apps', app, 'package.json');
    if (!existsSync(manifest)) continue;
    try {
      const name = (JSON.parse(readFileSync(manifest, 'utf8')) as { name?: unknown }).name;
      if (typeof name === 'string' && name !== '') appNames.set(app, name);
    } catch {
      // An unreadable manifest is still scanned as a file below.
    }
  }

  const filesPerUnit: Record<string, number> = {};
  const violations: Violation[] = [];
  let filesScanned = 0;
  for (const file of [...files].sort()) {
    const unit = unitOf(file);
    const delimiters = DELIMITERS_BY_EXTENSION[extensionOf(file)];
    if (unit === undefined || delimiters === undefined) continue;
    const absolute = path.join(root, ...file.split('/'));
    if (!existsSync(absolute)) continue; // deleted in the working tree
    const key = `${unit.kind}/${unit.name}`;
    filesPerUnit[key] = (filesPerUnit[key] ?? 0) + 1;
    filesScanned += 1;
    readFileSync(absolute, 'utf8')
      .split(/\r?\n/)
      .forEach((line, index) => {
        for (const message of new Set(checkLine(file, unit, line, delimiters, appNames))) {
          violations.push({ file, line: index + 1, message });
        }
      });
  }

  const errors: string[] = [];
  if (apps.size === 0) errors.push('no application found under apps/');
  if (packages.size === 0) errors.push('no package found under packages/');
  if (filesScanned === 0) errors.push('no file was scanned');
  for (const [kind, names] of [['apps', apps], ['packages', packages]] as const) {
    for (const name of [...names].sort()) {
      if ((filesPerUnit[`${kind}/${name}`] ?? 0) === 0) errors.push(`${kind}/${name} has no scanned file`);
    }
  }
  return { apps: [...apps].sort(), packages: [...packages].sort(), filesPerUnit, filesScanned, violations, errors };
}

/** Lists every file under `root` (relative, "/" separators), skipping node_modules and .git. */
export function listFiles(root: string, directory = ''): string[] {
  const files: string[] = [];
  for (const entry of readdirSync(path.join(root, directory), { withFileTypes: true })) {
    const relative = directory === '' ? entry.name : `${directory}/${entry.name}`;
    if (entry.isDirectory()) {
      if (entry.name !== 'node_modules' && entry.name !== '.git') files.push(...listFiles(root, relative));
    } else if (entry.isFile()) {
      files.push(relative);
    }
  }
  return files;
}

/** Lists the repository's tracked and untracked, not ignored, files under apps/ and packages/. */
export function listRepositoryFiles(root: string): string[] {
  const output = execFileSync(
    'git',
    ['-C', root, 'ls-files', '-z', '--cached', '--others', '--exclude-standard', '--deduplicate', '--', 'apps', 'packages'],
    { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 },
  );
  return output.split('\0').filter((file) => file !== '');
}

export function report(result: ScanResult): string[] {
  const lines = result.violations.map((v) => `${v.file}:${v.line}: ${v.message}`);
  for (const error of result.errors) lines.push(`error: ${error}`);
  const counts = Object.entries(result.filesPerUnit)
    .map(([unit, count]) => `${unit} ${count}`)
    .join(', ');
  lines.push(
    `Scanned ${result.filesScanned} file(s) (${counts || 'none'}); ` +
      `${result.violations.length} violation(s).`,
  );
  return lines;
}

if (import.meta.main) {
  const fixtureRoot = process.argv[2];
  let result: ScanResult;
  try {
    const root = fixtureRoot === undefined ? path.resolve(import.meta.dirname, '..', '..') : path.resolve(fixtureRoot);
    result = scan(root, fixtureRoot === undefined ? listRepositoryFiles(root) : listFiles(root));
  } catch (error) {
    console.error(`error: ${(error as Error).message}`);
    process.exit(1);
  }
  const lines = report(result);
  const failed = result.violations.length > 0 || result.errors.length > 0;
  for (const line of lines) (failed ? console.error : console.log)(line);
  process.exitCode = failed ? 1 : 0;
}
