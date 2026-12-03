#!/usr/bin/env node
// Read-only evidence hash. Exit 0: hash printed; 1: cannot inspect repository.
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { lstatSync, readFileSync, readlinkSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

export function fingerprint(cwd = process.cwd()) {
  const git = (...args) => execFileSync('git', args, { cwd, maxBuffer: 32 * 1024 * 1024 });
  const root = git('rev-parse', '--show-toplevel').toString().trim();
  cwd = root;
  const names = new Set(git('ls-files', '-z', '--cached', '--others', '--exclude-standard')
    .toString().split('\0').filter(Boolean));
  const hash = createHash('sha256');
  for (const name of [...names].sort()) {
    // Audit documents change as checks are recorded; no executable code belongs here.
    if (name.startsWith('docs/tasks/')) continue;
    const path = join(root, name);
    let stat;
    try { stat = lstatSync(path); } catch (error) {
      if (error.code !== 'ENOENT') throw error;
      continue;
    }
    hash.update(name + '\0');
    if (stat.isSymbolicLink()) {
      hash.update('link\0' + readlinkSync(path) + '\0');
    } else if (stat.isFile()) {
      hash.update('file\0' + (stat.mode & 0o111) + '\0');
      hash.update(createHash('sha256').update(readFileSync(path)).digest());
    } else {
      throw new Error('Unsupported tracked path (for example a submodule): ' + name);
    }
  }
  // Review index-only differences separately; staging identical content does not stale test evidence.
  return hash.digest('hex');
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try { console.log(fingerprint()); } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
