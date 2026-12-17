// First step of the backend scripts: fail fast, with the fix, when the workspace is not installed.
// Uses no dependencies, so it runs before `pnpm install`.
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';

const packageRoot = path.resolve(import.meta.dirname, '..');
const manifest = JSON.parse(readFileSync(path.join(packageRoot, 'package.json'), 'utf8')) as {
  dependencies?: Record<string, string>;
  devDependencies?: Record<string, string>;
};
const missing = [...Object.keys(manifest.dependencies ?? {}), ...Object.keys(manifest.devDependencies ?? {})].filter(
  (name) => !existsSync(path.join(packageRoot, 'node_modules', ...name.split('/'), 'package.json')),
);
if (missing.length > 0) {
  console.error(`Missing dependencies in the backend: ${missing.join(', ')}.`);
  console.error('run pnpm-install first (pnpm install --frozen-lockfile)');
  process.exit(1);
}
