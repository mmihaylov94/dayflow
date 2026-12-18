// First step of `pnpm run boundaries:check` and `pnpm run infra:validate`: fail fast, with the
// fix, when any workspace root devDependency (for example `yaml`, which tools/infra/check-local.ts
// reads) is not installed. Uses no dependencies, so it runs before `pnpm install`.
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';

const root = path.resolve(import.meta.dirname, '..');
const manifest = JSON.parse(readFileSync(path.join(root, 'package.json'), 'utf8')) as {
  devDependencies?: Record<string, string>;
};
const missing = Object.keys(manifest.devDependencies ?? {}).filter(
  (name) => !existsSync(path.join(root, 'node_modules', ...name.split('/'), 'package.json')),
);
if (missing.length > 0) {
  console.error(`Missing workspace root dependencies: ${missing.join(', ')}.`);
  console.error('run pnpm-install first (pnpm install --frozen-lockfile)');
  process.exit(1);
}
