// Removes build output directories inside the backend package before a build, so no stale file
// from a deleted source survives. Usage: node scripts/clean.ts <dir> [<dir> ...]
import { rmSync } from 'node:fs';
import path from 'node:path';

const packageRoot = path.resolve(import.meta.dirname, '..');
const allowed = new Set(['dist', 'dist-test']);
for (const dir of process.argv.slice(2)) {
  if (!allowed.has(dir)) {
    console.error(`clean.ts only removes ${[...allowed].join(' or ')}, not "${dir}".`);
    process.exit(1);
  }
  rmSync(path.join(packageRoot, dir), { recursive: true, force: true });
}
