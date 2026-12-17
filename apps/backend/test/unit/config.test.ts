import assert from 'node:assert/strict';
import { describe, test } from 'node:test';

import { ConfigError, loadConfig } from '../../src/config/config.js';

const URL = 'postgresql://dayflow:dayflow-local-only@127.0.0.1:55432/dayflow';

function failure(env: Record<string, string | undefined>): ConfigError {
  try {
    loadConfig(env);
  } catch (error) {
    assert.ok(error instanceof ConfigError);
    return error;
  }
  assert.fail('loadConfig accepted an invalid environment');
}

describe('loadConfig', () => {
  test('applies the defaults when only DATABASE_URL is set', () => {
    assert.deepEqual(loadConfig({ DATABASE_URL: URL }), {
      databaseUrl: URL,
      host: '127.0.0.1',
      port: 3000,
      logLevel: 'info',
      readinessTimeoutMs: 2000,
    });
  });

  test('reads every variable', () => {
    const config = loadConfig({
      DATABASE_URL: 'postgres://u:p@db.example:5432/x',
      HOST: '0.0.0.0',
      PORT: '8080',
      LOG_LEVEL: 'debug',
      READINESS_TIMEOUT_MS: '500',
    });
    assert.deepEqual(config, {
      databaseUrl: 'postgres://u:p@db.example:5432/x',
      host: '0.0.0.0',
      port: 8080,
      logLevel: 'debug',
      readinessTimeoutMs: 500,
    });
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

  for (const [name, value] of [
    ['DATABASE_URL', 'not a url'],
    ['DATABASE_URL', 'postgresql:///no-host'],
    ['PORT', ''],
    ['PORT', '-1'],
    ['PORT', '3000.5'],
    ['READINESS_TIMEOUT_MS', '60001'],
    ['READINESS_TIMEOUT_MS', 'abc'],
    ['HOST', ''],
  ] as const) {
    test(`rejects ${name}=${JSON.stringify(value)}`, () => {
      assert.deepEqual(failure({ DATABASE_URL: URL, [name]: value }).variables, [name]);
    });
  }
});
