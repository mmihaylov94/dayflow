import assert from 'node:assert/strict';
import { describe, test } from 'node:test';

import { CONFIG_DEFAULTS, ConfigError, loadConfig } from '../../src/config/config.js';
import { DEFAULT_MAX_BATCH_WORK } from '../../src/sync/protocol.js';

const URL = 'postgresql://dayflow:dayflow-local-only@127.0.0.1:55432/dayflow';

const settings = {
  AUTH_SECRET: 'b'.repeat(64),
  REGISTRATION_EMAILS: ' Test@Example.invalid ,test@example.invalid',
  SMTP_HOST: 'localhost',
  SMTP_FROM: 'from@example.invalid',
};

const expected = {
  authSecret: settings.AUTH_SECRET,
  googleWebClientId: undefined,
  registrationEmails: ['test@example.invalid'],
  smtp: { host: 'localhost', port: 1025, security: 'starttls', from: settings.SMTP_FROM, auth: undefined },
};

function failure(env: Record<string, string | undefined>): ConfigError {
  try {
    loadConfig({ ...settings, ...env });
  } catch (error) {
    assert.ok(error instanceof ConfigError);
    return error;
  }
  assert.fail('loadConfig accepted an invalid environment');
}

describe('loadConfig', () => {
  test('normalizes and deduplicates invitations and defaults to required STARTTLS', () => {
    assert.deepEqual(loadConfig({ ...settings, DATABASE_URL: URL }), {
      ...expected,
      databaseUrl: URL,
      host: '127.0.0.1',
      port: 3000,
      trustedProxyAddresses: [],
      logLevel: 'info',
      readinessTimeoutMs: 2000,
      syncRetentionDays: 180,
      syncTransactionTimeoutMs: 60000,
      syncMaxBatchWork: DEFAULT_MAX_BATCH_WORK,
      syncRetentionIntervalMinutes: 1440,
      migrationMaxUploadBytes: 33554432,
      migrationMaxChunkBytes: 4194304,
      migrationCommitTimeoutMs: 300000,
      migrationCleanupIntervalMinutes: 60,
    });
  });

  test('reads every variable', () => {
    const config = loadConfig({
      ...settings,
      DATABASE_URL: 'postgres://u:p@db.example:5432/x',
      HOST: '0.0.0.0',
      PORT: '8080',
      TRUSTED_PROXY_ADDRESSES: '192.0.2.1, 2001:db8::1',
      GOOGLE_WEB_CLIENT_ID: '123456789-test.apps.googleusercontent.com',
      LOG_LEVEL: 'debug',
      READINESS_TIMEOUT_MS: '500',
      SYNC_RETENTION_DAYS: '30',
      SYNC_TRANSACTION_TIMEOUT_MS: '5000',
      SYNC_MAX_BATCH_WORK: '250',
      SYNC_RETENTION_INTERVAL_MINUTES: '60',
      MIGRATION_MAX_UPLOAD_BYTES: '1048576',
      MIGRATION_MAX_CHUNK_BYTES: '65536',
      MIGRATION_COMMIT_TIMEOUT_MS: '1000',
      MIGRATION_CLEANUP_INTERVAL_MINUTES: '0',
    });
    assert.deepEqual(config, {
      ...expected,
      databaseUrl: 'postgres://u:p@db.example:5432/x',
      host: '0.0.0.0',
      port: 8080,
      trustedProxyAddresses: ['192.0.2.1', '2001:db8::1'],
      googleWebClientId: '123456789-test.apps.googleusercontent.com',
      logLevel: 'debug',
      readinessTimeoutMs: 500,
      syncRetentionDays: 30,
      syncTransactionTimeoutMs: 5000,
      syncMaxBatchWork: 250,
      syncRetentionIntervalMinutes: 60,
      migrationMaxUploadBytes: 1048576,
      migrationMaxChunkBytes: 65536,
      migrationCommitTimeoutMs: 1000,
      migrationCleanupIntervalMinutes: 0,
    });
  });

  test('V3-09: the migration variables accept their bounds and refuse values outside them, naming only the variable', () => {
    const bounds: [string, string, string, string][] = [
      ['MIGRATION_MAX_UPLOAD_BYTES', '1048576', '268435456', '1048575'],
      ['MIGRATION_MAX_CHUNK_BYTES', '65536', '16777216', '16777217'],
      ['MIGRATION_COMMIT_TIMEOUT_MS', '1000', '900000', '999'],
      ['MIGRATION_CLEANUP_INTERVAL_MINUTES', '0', '10080', '10081'],
    ];
    for (const [name, low, high, outside] of bounds) {
      for (const value of [low, high]) loadConfig({ ...settings, DATABASE_URL: URL, [name]: value });
      for (const bad of [outside, '', '-1', '1.5']) {
        try {
          loadConfig({ ...settings, DATABASE_URL: URL, [name]: bad });
          assert.fail(`${name}=${bad} was accepted`);
        } catch (error) {
          assert.ok(error instanceof ConfigError, name);
          assert.deepEqual(error.variables, [name]);
        }
      }
    }
  });

  test('the sync transaction timeout and work budget accept their bounds; the budget default is the protocol default', () => {
    // F6: capped at 60000, the measured basis of the push limits (D-173).
    for (const ms of [1000, 60000]) {
      assert.equal(loadConfig({ ...settings, DATABASE_URL: URL, SYNC_TRANSACTION_TIMEOUT_MS: String(ms) }).syncTransactionTimeoutMs, ms);
    }
    for (const work of [1, 999999999]) {
      assert.equal(loadConfig({ ...settings, DATABASE_URL: URL, SYNC_MAX_BATCH_WORK: String(work) }).syncMaxBatchWork, work);
    }
    assert.equal(CONFIG_DEFAULTS.SYNC_MAX_BATCH_WORK, String(DEFAULT_MAX_BATCH_WORK));
  });

  test('the test-only sync overrides are never read from the environment (D-173)', () => {
    const config = loadConfig({
      ...settings, DATABASE_URL: URL,
      SYNC_MAX_CHANGES: '10000', SYNC_MAX_GROUP_CHANGES: '3', SYNC_CHECK_AFTER_IMAGES: 'true',
      syncMaxChanges: '10000', syncMaxGroupChanges: '3', syncCheckAfterImages: 'true',
    });
    for (const key of ['syncMaxChanges', 'syncMaxGroupChanges', 'syncCheckAfterImages']) {
      assert.ok(!(key in config), `${key} came from the environment`);
    }
  });

  test('SYNC_RETENTION_DAYS accepts the bounds 1 and 3650', () => {
    for (const days of [1, 3650]) {
      assert.equal(loadConfig({ ...settings, DATABASE_URL: URL, SYNC_RETENTION_DAYS: String(days) }).syncRetentionDays, days);
    }
  });

  test('SYNC_RETENTION_INTERVAL_MINUTES accepts 0 (disabled) and 10080, and defaults to 1440', () => {
    for (const minutes of [0, 1, 10080]) {
      assert.equal(loadConfig({ ...settings, DATABASE_URL: URL, SYNC_RETENTION_INTERVAL_MINUTES: String(minutes) }).syncRetentionIntervalMinutes, minutes);
    }
    assert.equal(loadConfig({ ...settings, DATABASE_URL: URL }).syncRetentionIntervalMinutes, 1440);
    assert.equal(CONFIG_DEFAULTS.SYNC_RETENTION_INTERVAL_MINUTES, '1440');
  });

  test('V3-18: an empty TRUSTED_PROXY_ADDRESSES trusts no proxy; four addresses are the most', () => {
    assert.deepEqual(loadConfig({ ...settings, DATABASE_URL: URL, TRUSTED_PROXY_ADDRESSES: '' }).trustedProxyAddresses, []);
    const four = ['192.0.2.1', '192.0.2.2', '192.0.2.3', '2001:db8::1'];
    assert.deepEqual(loadConfig({ ...settings, DATABASE_URL: URL, TRUSTED_PROXY_ADDRESSES: four.join(',') }).trustedProxyAddresses, four);
  });

  test('a missing DATABASE_URL is named', () => {
    assert.deepEqual(failure({}).variables, ['DATABASE_URL']);
  });

  test('every invalid variable is named, never its value', () => {
    const error = failure({
      DATABASE_URL: 'mysql://root:hunter2@db/x',
      HOST: 'two words',
      PORT: '70000',
      LOG_LEVEL: 'loud',
      READINESS_TIMEOUT_MS: '0',
    });
    assert.deepEqual(error.variables, ['DATABASE_URL', 'HOST', 'PORT', 'LOG_LEVEL', 'READINESS_TIMEOUT_MS']);
    for (const value of ['hunter2', 'mysql', 'two words', '70000', 'loud']) {
      assert.ok(!error.message.includes(value), `the message leaks ${value}`);
    }
  });

  test('validates SMTP authentication as a pair, exclusively with TLS', () => {
    const input = { ...settings, DATABASE_URL: URL, SMTP_PORT: '465', SMTP_SECURITY: 'tls', SMTP_USER: 'demo' };
    assert.deepEqual(failure(input).variables, ['SMTP_PASSWORD']);
    const authenticated = { ...input, SMTP_PASSWORD: 'fixture' };
    assert.deepEqual(failure({ ...authenticated, SMTP_SECURITY: 'plain' }).variables, ['SMTP_SECURITY']);
    const smtp = loadConfig(authenticated).smtp;
    assert.equal(smtp.auth?.user, 'demo');
    assert.equal(smtp.port, 465);
  });

  test('required settings fail closed without quoting rejected values', () => {
    assert.throws(() => loadConfig({ DATABASE_URL: URL }), (error) =>
      error instanceof ConfigError && Object.keys(settings).every((key) => error.variables.includes(key)));
    const error = failure({ DATABASE_URL: URL, AUTH_SECRET: 'short fixture', REGISTRATION_EMAILS: 'private' });
    assert.ok(!error.message.includes('short fixture') && !error.message.includes('private'));
  });

  for (const [name, value] of [
    ['SMTP_FROM', 'bad'],
    ['SMTP_HOST', 'https://example.invalid'],
    ['SMTP_PORT', '0'],
    ['SMTP_SECURITY', 'optional'],
    ['REGISTRATION_EMAILS', ''],
    ['REGISTRATION_EMAILS', 'test@example.invalid,'],
    ['REGISTRATION_EMAILS', '*'],
    ['GOOGLE_WEB_CLIENT_ID', ''],
    ['GOOGLE_WEB_CLIENT_ID', '123-test.apps.googleusercontent.com.invalid'],
    ['GOOGLE_WEB_CLIENT_ID', '123.apps.googleusercontent.com,456.apps.googleusercontent.com'],
    ['DATABASE_URL', 'not a url'],
    ['DATABASE_URL', 'postgresql:///no-host'],
    ['TRUSTED_PROXY_ADDRESSES', '192.0.2.0/24'],
    ['TRUSTED_PROXY_ADDRESSES', 'proxy.example.invalid'],
    ['TRUSTED_PROXY_ADDRESSES', '192.0.2.1,'],
    ['TRUSTED_PROXY_ADDRESSES', '192.0.2.1,192.0.2.2,192.0.2.3,192.0.2.4,192.0.2.5'],
    ['PORT', ''],
    ['PORT', '-1'],
    ['PORT', '3000.5'],
    ['READINESS_TIMEOUT_MS', '60001'],
    ['READINESS_TIMEOUT_MS', 'abc'],
    ['SYNC_RETENTION_DAYS', '0'],
    ['SYNC_RETENTION_DAYS', '3651'],
    ['SYNC_RETENTION_DAYS', '180.5'],
    ['SYNC_RETENTION_DAYS', ''],
    ['SYNC_RETENTION_INTERVAL_MINUTES', '10081'],
    ['SYNC_RETENTION_INTERVAL_MINUTES', '-1'],
    ['SYNC_RETENTION_INTERVAL_MINUTES', ''],
    ['SYNC_RETENTION_INTERVAL_MINUTES', '1.5'],
    ['SYNC_TRANSACTION_TIMEOUT_MS', '999'],
    ['SYNC_TRANSACTION_TIMEOUT_MS', '60001'],
    ['SYNC_TRANSACTION_TIMEOUT_MS', '600000'],
    ['SYNC_TRANSACTION_TIMEOUT_MS', '1e4'],
    ['SYNC_MAX_BATCH_WORK', '0'],
    ['SYNC_MAX_BATCH_WORK', '1000000000'],
    ['SYNC_MAX_BATCH_WORK', ''],
    ['HOST', ''],
  ] as const) {
    test(`rejects ${name}=${JSON.stringify(value)}`, () => {
      assert.deepEqual(failure({ DATABASE_URL: URL, [name]: value }).variables, [name]);
    });
  }
});
