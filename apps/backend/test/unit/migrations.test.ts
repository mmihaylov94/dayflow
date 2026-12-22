// Forward-only migrations: prisma/migrations/checksums.txt pins every migration.sql. A changed
// migration fails, and so does a migration directory without an entry or an entry without one.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';

import { BACKEND_ROOT } from '../support/app.js';

const MIGRATIONS = path.join(BACKEND_ROOT, 'prisma', 'migrations');

function recorded(): Map<string, string> {
  const entries = new Map<string, string>();
  for (const line of readFileSync(path.join(MIGRATIONS, 'checksums.txt'), 'utf8').split(/\r?\n/)) {
    if (line === '' || line.startsWith('#')) continue;
    const match = /^([0-9a-f]{64}) {2}(\S+)$/.exec(line);
    assert.ok(match, `malformed checksums.txt line: ${line}`);
    const [, hash, directory] = match as unknown as [string, string, string];
    assert.ok(!entries.has(directory), `${directory} is listed twice`);
    entries.set(directory, hash);
  }
  return entries;
}

function migrationDirectories(): string[] {
  return readdirSync(MIGRATIONS)
    .filter((name) => statSync(path.join(MIGRATIONS, name)).isDirectory())
    .sort();
}

function sha256(directory: string): string {
  return createHash('sha256').update(readFileSync(path.join(MIGRATIONS, directory, 'migration.sql'))).digest('hex');
}

test('every migration directory has a migration.sql and a recorded checksum', () => {
  const entries = recorded();
  const directories = migrationDirectories();
  assert.ok(directories.length > 0);
  for (const directory of directories) {
    assert.ok(existsSync(path.join(MIGRATIONS, directory, 'migration.sql')), `${directory} has no migration.sql`);
    assert.ok(entries.has(directory), `add this line to prisma/migrations/checksums.txt: ${sha256(directory)}  ${directory}`);
  }
  for (const directory of entries.keys()) {
    assert.ok(directories.includes(directory), `${directory} is recorded but missing: migrations are never deleted`);
  }
});

test('no recorded migration has changed (forward-only)', () => {
  for (const [directory, hash] of recorded()) {
    if (!existsSync(path.join(MIGRATIONS, directory, 'migration.sql'))) continue;
    assert.equal(sha256(directory), hash, `${directory}/migration.sql changed; add a new migration instead`);
  }
});

test('migrations and their checksums use LF line endings on every platform', () => {
  for (const directory of migrationDirectories()) {
    assert.ok(!readFileSync(path.join(MIGRATIONS, directory, 'migration.sql')).includes(0x0d), `${directory}/migration.sql has CR`);
  }
  assert.ok(!readFileSync(path.join(MIGRATIONS, 'checksums.txt')).includes(0x0d), 'checksums.txt has CR');
});

test('V3-07 adds the sync tables after the planner, expand only', () => {
  const directories = migrationDirectories();
  assert.ok(directories.indexOf('20261220120000_sync_push') > directories.indexOf('20261220010000_planner'));
  const sql = readFileSync(path.join(MIGRATIONS, '20261220120000_sync_push', 'migration.sql'), 'utf8');
  assert.match(sql, /CREATE TABLE "account_sync"/);
  assert.match(sql, /CREATE TABLE "sync_processed_ops"/);
  assert.doesNotMatch(sql, /\b(DROP|ALTER COLUMN|RENAME)\b/i);
});
