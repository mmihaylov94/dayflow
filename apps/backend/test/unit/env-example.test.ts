// .env.example holds placeholders only (AC-BE4, F001): both database URLs exist, name the right
// database and role, and fail fast if copied unedited.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { test } from 'node:test';

import { CONFIG_DEFAULTS } from '../../src/config/config.js';
import { BACKEND_ROOT } from '../support/app.js';

const lines = readFileSync(path.join(BACKEND_ROOT, '.env.example'), 'utf8').split(/\r?\n/);

function value(key: string): string {
  const matches = lines.filter((line) => line.startsWith(`${key}=`));
  assert.equal(matches.length, 1, `${key} must appear exactly once`);
  return (matches[0] ?? '').slice(key.length + 1);
}

const PLACEHOLDER_URL = /^postgresql:\/\/([a-z_]+):<password>@<host>:5432\/([a-z_]+)$/;

for (const [key, database] of [
  ['DATABASE_URL', 'dayflow'],
  ['TEST_DATABASE_URL', 'dayflow_test'],
] as const) {
  test(`${key} is a placeholder URL for the ${database} database and role`, () => {
    const url = value(key);
    const match = PLACEHOLDER_URL.exec(url);
    assert.ok(match, `${key} must use the <password> and <host> placeholders`);
    assert.equal(match[1], database, 'role');
    assert.equal(match[2], database, 'database');
    assert.throws(() => new URL(url), 'an unedited copy must not be a valid URL');
  });
}

test('no other line holds a connection URL or a server address', () => {
  for (const line of lines) {
    if (line.startsWith('DATABASE_URL=') || line.startsWith('TEST_DATABASE_URL=') || line.startsWith('#')) continue;
    assert.doesNotMatch(line, /postgres(ql)?:\/\//, line);
  }
  const addresses = lines.join('\n').match(/\b(?:[0-9]{1,3}\.){3}[0-9]{1,3}\b/g) ?? [];
  // The loopback default and the Android emulator's alias for it; never a server address.
  assert.deepEqual([...new Set(addresses)].sort(), ['10.0.2.2', '127.0.0.1']);
});

test('the sync retention placeholder is the production default', () => {
  assert.equal(value('SYNC_RETENTION_DAYS'), '180');
});

test('the sync transaction timeout and work budget placeholders are the defaults', () => {
  assert.equal(value('SYNC_TRANSACTION_TIMEOUT_MS'), CONFIG_DEFAULTS.SYNC_TRANSACTION_TIMEOUT_MS);
  assert.equal(value('SYNC_MAX_BATCH_WORK'), CONFIG_DEFAULTS.SYNC_MAX_BATCH_WORK);
  // V3-09: every migration variable has its default as the placeholder.
  for (const name of ['MIGRATION_MAX_UPLOAD_BYTES', 'MIGRATION_MAX_CHUNK_BYTES', 'MIGRATION_COMMIT_TIMEOUT_MS', 'MIGRATION_CLEANUP_INTERVAL_MINUTES'] as const) {
    assert.equal(value(name), CONFIG_DEFAULTS[name], name);
  }
});

test('no proxy is trusted by default (V3-18)', () => {
  assert.equal(value('TRUSTED_PROXY_ADDRESSES'), CONFIG_DEFAULTS.TRUSTED_PROXY_ADDRESSES);
});

test('Google sign-in is opt-in and needs only the public Web client ID', () => {
  assert.ok(lines.includes('# GOOGLE_WEB_CLIENT_ID=<web-client-id>.apps.googleusercontent.com'));
  assert.ok(!lines.some((line) => line.startsWith('GOOGLE_') || line.includes('CLIENT_SECRET')));
});
