// The integration-test safety guards (F001, prompt section 4, C1, C2, C5, C9), with recording
// fakes and temporary directories only: no database, no network, never the owner's .env.
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, describe, test } from 'node:test';

import {
  acquireIntegrationLock,
  assertPrismaTarget,
  assertPublicEmpty,
  assertSeparateFromDevelopment,
  createRedactor,
  DependencyError,
  dropTestSchemas,
  type DatabaseTarget,
  DEFAULT_LOCK_TIMEOUT_MS,
  dropTestSchema,
  identityOf,
  INTEGRATION_LOCK_KEY,
  type LockSession,
  lockTimeoutFrom,
  loadExternalConfig,
  newRunId,
  PRISMA_MIGRATE_LOCK_KEY,
  readEnvKeys,
  recoverStaleSchemas,
  requireMode,
  resolveExternalTarget,
  RUN_SCHEMA_PATTERN,
  runSchema,
  SafetyError,
  SCHEMA_DEPENDENTS_SQL,
  schemaUrl,
  validateTestUrl,
  verifyIdentity,
  withRedaction,
} from '../support/database-target.js';
import { prismaCommand } from '../support/database-session.js';

// Fixture values only; the .invalid top-level domain never resolves.
const TEST_URL = 'postgresql://dayflow_test:test-secret-pw@db.example.invalid:6543/dayflow_test';
const DEV_URL = 'postgresql://dayflow:dev-secret-pw@db.example.invalid:6543/dayflow';
const EXTERNAL = { DAYFLOW_INTEGRATION_MODE: 'external' };

type Rows = Record<string, unknown>[];

/** A connection that records every statement and answers like a healthy dayflow_test session. */
class FakeConnection {
  readonly statements: string[] = [];
  private readonly listeners: Record<string, ((error: Error) => void)[]> = {};

  constructor(private readonly overrides: (sql: string, params: unknown[]) => Rows | undefined = () => undefined) {}

  async query(sql: string, params: unknown[] = []): Promise<{ rows: Rows }> {
    this.statements.push(sql);
    const override = this.overrides(sql, params);
    if (override !== undefined) return { rows: override };
    if (sql.includes('current_database()')) {
      return { rows: [{ database: 'dayflow_test', current_user: 'dayflow_test', session_user: 'dayflow_test', version: 180006 }] };
    }
    if (sql.includes('pg_try_advisory_lock')) return { rows: [{ locked: true }] };
    if (sql.includes('FROM pg_locks')) return { rows: [{ held: 1 }] };
    if (sql.includes('pg_get_userbyid(nspowner) AS owner')) return { rows: [{ owner: 'dayflow_test' }] };
    if (sql.includes("format('DROP SCHEMA %I CASCADE'")) return { rows: [{ sql: `DROP SCHEMA ${String(params[0])} CASCADE` }] };
    return { rows: [] };
  }

  on(event: string, listener: (error: Error) => void): this {
    (this.listeners[event] ??= []).push(listener);
    return this;
  }

  emit(event: string, error = new Error(event)): void {
    for (const listener of this.listeners[event] ?? []) listener(error);
  }

  drops(): string[] {
    return this.statements.filter((sql) => /^\s*DROP\b/i.test(sql));
  }
}

async function lockedSession(connection = new FakeConnection()): Promise<{ connection: FakeConnection; session: LockSession }> {
  const token = await verifyIdentity(connection);
  const session = await acquireIntegrationLock('external', connection, token);
  return { connection, session };
}

const temporary: string[] = [];
after(() => {
  for (const directory of temporary) rmSync(directory, { recursive: true, force: true });
});

/** A temporary main checkout (with .git) and optionally a linked worktree, each with an optional .env. */
function checkouts(files: { main?: string; worktree?: string }): { main: string; worktree: string } {
  const root = mkdtempSync(path.join(tmpdir(), 'dayflow-guard-'));
  temporary.push(root);
  const main = path.join(root, 'main');
  const worktree = path.join(root, 'worktree');
  mkdirSync(path.join(main, '.git'), { recursive: true });
  for (const [dir, content] of [
    [main, files.main],
    [worktree, files.worktree],
  ] as const) {
    mkdirSync(path.join(dir, 'apps', 'backend'), { recursive: true });
    if (content !== undefined) writeFileSync(path.join(dir, 'apps', 'backend', '.env'), content);
  }
  return { main, worktree };
}

function assertNoSecret(text: string): void {
  for (const secret of ['test-secret-pw', 'dev-secret-pw', 'db.example.invalid', '6543', 'postgresql://']) {
    assert.ok(!text.includes(secret), `"${secret}" leaked into: ${text}`);
  }
}

function rejectsSafely(body: () => unknown, pattern: RegExp): void {
  assert.throws(body, (error: unknown) => {
    assert.ok(error instanceof SafetyError, String(error));
    assert.match(error.message, pattern);
    assertNoSecret(error.message);
    return true;
  });
}

describe('explicit mode (C5)', () => {
  test('a missing DAYFLOW_INTEGRATION_MODE is refused', () => {
    rejectsSafely(() => requireMode('external', {}), /DAYFLOW_INTEGRATION_MODE is not set/);
  });

  test('a mismatched DAYFLOW_INTEGRATION_MODE is refused', () => {
    rejectsSafely(() => requireMode('external', { DAYFLOW_INTEGRATION_MODE: 'container' }), /runs only in "external" mode/);
    rejectsSafely(() => requireMode('container', EXTERNAL), /runs only in "container" mode/);
  });

  test('resolveExternalTarget refuses to run without external mode, before reading any configuration', () => {
    rejectsSafely(() => resolveExternalTarget('/nonexistent/apps/backend', { TEST_DATABASE_URL: TEST_URL }), /is not set/);
    rejectsSafely(
      () => resolveExternalTarget('/nonexistent/apps/backend', { DAYFLOW_INTEGRATION_MODE: 'container', TEST_DATABASE_URL: TEST_URL }),
      /runs only in "external" mode/,
    );
  });

  test('dropTestSchema refuses to run when the mode does not match the session', async () => {
    const { connection, session } = await lockedSession();
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'm'), {}), SafetyError);
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'm'), { DAYFLOW_INTEGRATION_MODE: 'container' }), SafetyError);
    assert.deepEqual(connection.drops(), []);
  });
});

describe('configuration sources (C9)', () => {
  const gitCommonDirOf = (main: string) => () => path.join(main, '.git');

  test('a missing TEST_DATABASE_URL fails and names only the variable', () => {
    const { main, worktree } = checkouts({});
    rejectsSafely(() => loadExternalConfig({ env: {}, checkoutRoot: worktree, gitCommonDir: gitCommonDirOf(main) }), /TEST_DATABASE_URL is not set/);
  });

  test('DATABASE_URL alone is never used as the test database', () => {
    const { main, worktree } = checkouts({ worktree: `DATABASE_URL=${DEV_URL}\n`, main: `DATABASE_URL=${DEV_URL}\n` });
    rejectsSafely(
      () => loadExternalConfig({ env: { DATABASE_URL: DEV_URL }, checkoutRoot: worktree, gitCommonDir: gitCommonDirOf(main) }),
      /TEST_DATABASE_URL is not set.*never used instead/,
    );
  });

  test('the environment wins over the checkout .env, which wins over the main worktree .env', () => {
    const other = TEST_URL.replace('test-secret-pw', 'other-pw');
    const { main, worktree } = checkouts({ worktree: `TEST_DATABASE_URL=${other}\n`, main: `TEST_DATABASE_URL="${TEST_URL}"\n` });
    const options = { checkoutRoot: worktree, gitCommonDir: gitCommonDirOf(main) };
    assert.deepEqual(
      { ...loadExternalConfig({ ...options, env: { TEST_DATABASE_URL: TEST_URL } }), developments: [] },
      { testUrl: TEST_URL, source: 'environment', developments: [] },
    );
    const own = loadExternalConfig({ ...options, env: {} });
    assert.equal(own.source, 'checkout .env');
    assert.equal(own.testUrl, other);
    rmSync(path.join(worktree, 'apps', 'backend', '.env'));
    const fromMain = loadExternalConfig({ ...options, env: {} });
    assert.equal(fromMain.source, 'main worktree .env');
    assert.equal(fromMain.testUrl, TEST_URL);
  });

  test("from the main worktree only TEST_DATABASE_URL and DATABASE_URL's identity are kept; the password is discarded", () => {
    const { main, worktree } = checkouts({ main: `DATABASE_URL=${DEV_URL}\nTEST_DATABASE_URL=${TEST_URL}\nOTHER=value\n` });
    const config = loadExternalConfig({ env: {}, checkoutRoot: worktree, gitCommonDir: gitCommonDirOf(main) });
    assert.deepEqual(config.developments, [
      { source: "main worktree's apps/backend/.env", identity: { host: 'db.example.invalid', port: '6543', database: 'dayflow', user: 'dayflow' } },
    ]);
    assert.ok(!JSON.stringify(config.developments).includes('dev-secret-pw'));
  });

  test('a relative git common directory is resolved against the checkout', () => {
    const { main, worktree } = checkouts({ main: `TEST_DATABASE_URL=${TEST_URL}\n` });
    const relative = path.relative(worktree, path.join(main, '.git'));
    const config = loadExternalConfig({ env: {}, checkoutRoot: worktree, gitCommonDir: () => relative });
    assert.equal(config.source, 'main worktree .env');
  });

  test('fails closed when the common directory does not end in .git', () => {
    const { main, worktree } = checkouts({ main: `TEST_DATABASE_URL=${TEST_URL}\n` });
    rejectsSafely(() => loadExternalConfig({ env: {}, checkoutRoot: worktree, gitCommonDir: () => main }), /does not end in \.git/);
  });

  test('fails closed when the main worktree has no apps/backend/.env', () => {
    const { main, worktree } = checkouts({});
    rejectsSafely(() => loadExternalConfig({ env: {}, checkoutRoot: worktree, gitCommonDir: gitCommonDirOf(main) }), /TEST_DATABASE_URL is not set/);
  });

  test('fails closed outside a git repository', () => {
    const { worktree } = checkouts({});
    const notARepository = (): string => {
      throw new Error('fatal: not a git repository');
    };
    rejectsSafely(() => loadExternalConfig({ env: {}, checkoutRoot: worktree, gitCommonDir: notARepository }), /not a git repository/);
  });

  test('the main checkout does not read its own .env twice', () => {
    const { main } = checkouts({ main: `DATABASE_URL=${DEV_URL}\n` });
    rejectsSafely(() => loadExternalConfig({ env: {}, checkoutRoot: main, gitCommonDir: () => '.git' }), /TEST_DATABASE_URL is not set/);
  });

  test('readEnvKeys reads only the requested keys', () => {
    const keys = readEnvKeys('# c\nexport A="1"\nB=2\nC=\'3\'\nD=4\n', ['A', 'C']);
    assert.deepEqual([...keys], [
      ['A', '1'],
      ['C', '3'],
    ]);
  });
});

describe('URL rules', () => {
  test('a valid test URL with allowed parameters passes', () => {
    validateTestUrl(`${TEST_URL}?sslmode=require&uselibpqcompat=true&connect_timeout=5&application_name=x&sslrootcert=ca.pem`);
    validateTestUrl(TEST_URL.replace('postgresql:', 'postgres:'));
  });

  test('the development database supplied as the test database is refused', () => {
    rejectsSafely(() => validateTestUrl(DEV_URL), /development database or role "dayflow"/);
    rejectsSafely(() => validateTestUrl(DEV_URL.replace(/\/dayflow$/, '/dayflow_test')), /development database or role "dayflow"/);
  });

  test('an incorrect database name is refused', () => {
    for (const database of ['dayflow_test2', 'postgres', 'Dayflow_test', '']) {
      rejectsSafely(() => validateTestUrl(TEST_URL.replace(/\/dayflow_test$/, `/${database}`)), /database dayflow_test exactly/);
    }
  });

  test('an incorrect role is refused', () => {
    for (const user of ['postgres', 'dayflow_tester']) {
      rejectsSafely(() => validateTestUrl(TEST_URL.replace('dayflow_test:', `${user}:`)), /role dayflow_test exactly/);
    }
  });

  test('a forbidden or unknown query parameter is refused', () => {
    for (const parameter of ['schema=public', 'options=-c%20search_path%3Dpublic', 'host=elsewhere', 'dbname=dayflow', 'sslcert=x', 'foo=1']) {
      rejectsSafely(() => validateTestUrl(`${TEST_URL}?${parameter}`), /query parameter .* not allowed/);
    }
  });

  test('a host or password shorter than 3 characters is refused, because redaction would not cover it', () => {
    rejectsSafely(() => validateTestUrl('postgresql://dayflow_test:test-secret-pw@db:6543/dayflow_test'), /host of at least 3 characters/);
    for (const password of ['x', 'ab', '%41%42']) {
      assert.throws(
        () => validateTestUrl(`postgresql://dayflow_test:${password}@db.example.invalid/dayflow_test`),
        (error: unknown) => error instanceof SafetyError && /password of at least 3 characters/.test(error.message) && !error.message.includes(password),
        password,
      );
    }
    validateTestUrl('postgresql://dayflow_test:abc@db.example.invalid/dayflow_test');
    validateTestUrl('postgresql://dayflow_test@db.example.invalid/dayflow_test');
  });

  test('a non-PostgreSQL, hostless or unparsable URL is refused', () => {
    rejectsSafely(() => validateTestUrl(TEST_URL.replace('postgresql:', 'mysql:')), /postgres or postgresql scheme/);
    rejectsSafely(() => validateTestUrl('postgresql:///dayflow_test'), /must name a host/);
    rejectsSafely(() => validateTestUrl('not a url test-secret-pw'), /not a valid URL/);
  });
});

describe('separation from the development database', () => {
  const development = (raw: string, keepRaw = true) => {
    const url = new URL(raw);
    const identity = identityOf(url);
    return keepRaw ? { source: 'environment', raw, identity } : { source: 'environment', identity };
  };

  test('identical development and test URLs are refused', () => {
    rejectsSafely(() => assertSeparateFromDevelopment(TEST_URL, [development(TEST_URL)]), /identical/);
  });

  test('the same host, port and database with other credentials is refused', () => {
    const sameTarget = 'postgresql://someone:pw@DB.example.invalid:6543/dayflow_test';
    rejectsSafely(() => assertSeparateFromDevelopment(TEST_URL, [development(sameTarget, false)]), /same host, port and database/);
  });

  test('a development URL that names the test database or role is refused', () => {
    rejectsSafely(
      () => assertSeparateFromDevelopment(TEST_URL, [development('postgresql://dayflow:pw@other.example.invalid/dayflow_test')]),
      /names the test database/,
    );
    rejectsSafely(
      () => assertSeparateFromDevelopment(TEST_URL, [development('postgresql://dayflow_test:pw@db.example.invalid:6543/dayflow')]),
      /uses the test role/,
    );
  });

  test('a separate development database passes, and so does none at all', () => {
    assertSeparateFromDevelopment(TEST_URL, [development(DEV_URL)]);
    assertSeparateFromDevelopment(TEST_URL, []);
  });

  test('resolveExternalTarget applies the separation checks to DATABASE_URL from the environment', () => {
    rejectsSafely(
      () => resolveExternalTarget('/nonexistent/apps/backend', { ...EXTERNAL, TEST_DATABASE_URL: TEST_URL, DATABASE_URL: TEST_URL }),
      /identical/,
    );
    rejectsSafely(
      () => resolveExternalTarget('/nonexistent/apps/backend', { ...EXTERNAL, TEST_DATABASE_URL: TEST_URL, DATABASE_URL: 'not a url' }),
      /not a valid URL/,
    );
    const target = resolveExternalTarget('/nonexistent/apps/backend', { ...EXTERNAL, TEST_DATABASE_URL: TEST_URL, DATABASE_URL: DEV_URL });
    assert.equal(target.mode, 'external');
    assertNoSecret(target.redact(`${TEST_URL} ${DEV_URL} at "db.example.invalid:6543"`));
  });
});

describe('SQL identity before anything destructive', () => {
  const mismatches: [string, Record<string, unknown>][] = [
    ['database', { database: 'dayflow' }],
    ['current_user', { current_user: 'dayflow' }],
    ['session_user', { session_user: 'postgres' }],
    ['version 17', { version: 170005 }],
    ['version 19', { version: 190000 }],
  ];
  for (const [name, change] of mismatches) {
    test(`an identity mismatch (${name}) fails closed and never reaches the lock or a DROP`, async () => {
      const connection = new FakeConnection((sql) =>
        sql.includes('current_database()')
          ? [{ database: 'dayflow_test', current_user: 'dayflow_test', session_user: 'dayflow_test', version: 180006, ...change }]
          : undefined,
      );
      await assert.rejects(verifyIdentity(connection), SafetyError);
      assert.equal(connection.statements.length, 1);
      assert.deepEqual(connection.drops(), []);
    });
  }
});

describe('cross-checkout lock (C2)', () => {
  test("the lock key is not Prisma's migrate lock, which is refused", async () => {
    assert.notEqual(INTEGRATION_LOCK_KEY, PRISMA_MIGRATE_LOCK_KEY);
    const connection = new FakeConnection();
    const token = await verifyIdentity(connection);
    await assert.rejects(acquireIntegrationLock('external', connection, token, { key: PRISMA_MIGRATE_LOCK_KEY }), SafetyError);
  });

  test('a lock held by another run fails after the deadline with a message that names the lock, never the server', async () => {
    const connection = new FakeConnection((sql) => (sql.includes('pg_try_advisory_lock') ? [{ locked: false }] : undefined));
    const token = await verifyIdentity(connection);
    let clock = 0;
    const waits: string[] = [];
    await assert.rejects(
      acquireIntegrationLock('external', connection, token, {
        timeoutMs: 10_000,
        now: () => clock,
        sleep: async (ms) => void (clock += ms),
        onWait: (message) => waits.push(message),
      }),
      (error: unknown) => {
        assert.ok(error instanceof SafetyError);
        assert.match(error.message, /Timed out after 10 s waiting for the Dayflow integration lock .*another integration run/);
        assertNoSecret(error.message);
        return true;
      },
    );
    assert.equal(waits.length, 1);
    assert.match(waits[0] ?? '', /Waiting for the Dayflow integration lock/);
    assert.deepEqual(connection.drops(), []);
  });

  test('a lock-wait timeout, and the client ending afterwards, is not reported as a lost lock', async () => {
    const connection = new FakeConnection((sql) => (sql.includes('pg_try_advisory_lock') ? [{ locked: false }] : undefined));
    const token = await verifyIdentity(connection);
    let clock = 0;
    const lost: string[] = [];
    const acquiring = acquireIntegrationLock('external', connection, token, {
      timeoutMs: 4000,
      now: () => clock,
      sleep: async (ms) => {
        clock += ms;
        connection.emit('error', new Error('noise while waiting'));
      },
      onLost: (message) => lost.push(message),
    });
    await assert.rejects(acquiring, /Timed out/);
    connection.emit('end');
    assert.deepEqual(lost, []);
  });

  test('a forged identity token cannot take the lock', async () => {
    const forged = { database: 'dayflow_test', user: 'dayflow_test', serverVersion: 180006 };
    await assert.rejects(acquireIntegrationLock('external', new FakeConnection(), forged), SafetyError);
  });

  test('an error or end event on the lock connection aborts every later step', async () => {
    for (const event of ['error', 'end']) {
      const connection = new FakeConnection();
      const token = await verifyIdentity(connection);
      const lost: string[] = [];
      const session = await acquireIntegrationLock('external', connection, token, { onLost: (message) => lost.push(message) });
      connection.emit(event, new Error('connection to db.example.invalid:6543 lost'));
      assert.equal(lost.length, 1);
      assertNoSecret(lost[0] ?? '');
      await assert.rejects(session.assertHeld(), /run is aborted/);
      await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'f'), EXTERNAL), /run is aborted/);
      assert.deepEqual(connection.drops(), []);
    }
  });

  test('the lock deadline defaults to 15 minutes and is set by DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS', () => {
    assert.equal(lockTimeoutFrom({}), DEFAULT_LOCK_TIMEOUT_MS);
    assert.equal(DEFAULT_LOCK_TIMEOUT_MS, 900_000);
    assert.equal(lockTimeoutFrom({ DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS: '5000' }), 5000);
    rejectsSafely(() => lockTimeoutFrom({ DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS: 'soon' }), /positive whole number/);
  });
});

describe('dropTestSchema: the only destructive operation', () => {
  test('drops a run schema in one transaction: lock, owner, statement and dependency checks, then DROP and COMMIT', async () => {
    const { connection, session } = await lockedSession();
    const name = runSchema(newRunId(), 'm');
    const before = connection.statements.length;
    assert.equal(await dropTestSchema(session, name, EXTERNAL), true);
    const steps = connection.statements.slice(before);
    assert.equal(steps.length, 7);
    assert.equal(steps[0], 'BEGIN');
    assert.match(steps[1] ?? '', /FROM pg_locks/);
    assert.match(steps[2] ?? '', /pg_get_userbyid\(nspowner\)/);
    assert.match(steps[3] ?? '', /format\('DROP SCHEMA %I CASCADE'/);
    assert.match(steps[4] ?? '', /pg_identify_object/);
    assert.equal(steps[5], `DROP SCHEMA ${name} CASCADE`);
    assert.equal(steps[6], 'COMMIT');
  });

  test('the naming convention: only generated run schema names may be dropped', async () => {
    const id = newRunId();
    for (const suffix of ['m', 'f', 'x0', 'x7', 'x12']) {
      const { connection, session } = await lockedSession();
      assert.equal(await dropTestSchema(session, `dft_${id}_${suffix}`, EXTERNAL), true, suffix);
      assert.deepEqual(connection.drops(), [`DROP SCHEMA dft_${id}_${suffix} CASCADE`]);
    }
    const { connection, session } = await lockedSession();
    const before = connection.statements.length;
    for (const name of [
      'dft_backup',
      'dft_manual',
      'dft_experiment',
      'dft_archive',
      'dft_stale0abc',
      `dft_${id.slice(1)}_m`,
      `dft_${id}a_m`,
      `dft_${'ABCDEFGHIJKL'}_f`,
      `dft_${id}_x`,
      `dft_${id}_x123`,
      `dft_${id}_y`,
      `dft_${id}_mm`,
      ` dft_${id}_m`,
      `dft_${id}_m `,
      `dft_${id}_m\n`,
      `dft_${id.slice(1)}"_m`,
      `dft_${id}_m;`,
      `dft_${id.slice(1)}а_m`,
      'public',
      'information_schema',
      'pg_catalog',
      'pg_toast',
      'pg_temp_1',
    ]) {
      assert.equal(RUN_SCHEMA_PATTERN.test(name), false, name);
      await assert.rejects(dropTestSchema(session, name, EXTERNAL), SafetyError, name);
    }
    assert.equal(connection.statements.length, before, 'a refused name reached the database');
  });

  test('a dependency outside the schema rolls back, drops nothing and lists the objects', async () => {
    const { connection, session } = await lockedSession(
      new FakeConnection((sql) =>
        sql.includes('pg_identify_object')
          ? [
              { catalog: 'pg_class', type: 'table', schema: 'dft_x', identity: 'dft_x.notes', in_target: true, toast_of_target: false },
              { catalog: 'pg_rewrite', type: 'rule', schema: null, identity: '"_RETURN" on reporting.v', in_target: false, toast_of_target: false },
              { catalog: 'pg_cast', type: 'cast', schema: null, identity: '(integer AS text)', in_target: false, toast_of_target: false },
            ]
          : undefined,
      ),
    );
    const name = runSchema(newRunId(), 'x3');
    await assert.rejects(dropTestSchema(session, name, EXTERNAL), (error: unknown) => {
      assert.ok(error instanceof DependencyError);
      assert.deepEqual(error.objects, ['rule "_RETURN" on reporting.v', 'cast (integer AS text)']);
      assert.match(error.message, new RegExp(`Refusing to drop schema "${name}": 2 object\\(s\\) outside it`));
      assert.match(error.message, /The run stops and drops nothing\. Remove or move these objects by hand, then rerun\./);
      return true;
    });
    assert.deepEqual(connection.drops(), []);
    assert.equal(connection.statements.at(-1), 'ROLLBACK');
  });

  test('the dependency query also follows internal and extension owners, and runs as sent', async () => {
    // Real catalog behaviour is proven by the external and container suites; this pins the shape:
    // the recursive step adds the i/e owners of collected objects (not P/S) in one LATERAL union.
    const recursive = SCHEMA_DEPENDENTS_SQL.replace(/\s+/g, ' ');
    assert.match(recursive, /FROM deps p CROSS JOIN LATERAL \(/);
    assert.match(recursive, /WHERE d\.refclassid = p\.classid AND d\.refobjid = p\.objid UNION ALL SELECT d\.refclassid, d\.refobjid, 0 FROM pg_depend d/);
    assert.match(recursive, /WHERE d\.classid = p\.classid AND d\.objid = p\.objid AND d\.deptype IN \('i', 'e'\)/);
    assert.doesNotMatch(recursive, /'P'|'S'/);
    assert.equal((recursive.match(/JOIN deps\b|deps p\b/g) ?? []).length, 1, 'the recursive term references deps once');
    const { connection, session } = await lockedSession();
    await dropTestSchema(session, runSchema(newRunId(), 'x4'), EXTERNAL);
    assert.ok(connection.statements.includes(SCHEMA_DEPENDENTS_SQL), 'dropTestSchema did not send SCHEMA_DEPENDENTS_SQL');
  });

  test('the diagnostic says the objects depend on the schema or own one of its objects', () => {
    const error = new DependencyError(runSchema(newRunId(), 'x22'), ['type other.r']);
    assert.match(error.message, /1 object\(s\) outside it depend on it \(or on its objects\) or own one of its objects, so DROP SCHEMA … CASCADE could reach them: type other\.r\./);
  });

  test('the diagnostic shows at most 20 objects and counts the rest', () => {
    const objects = Array.from({ length: 23 }, (_, index) => `view other.v${index}`);
    const error = new DependencyError(runSchema(newRunId(), 'm'), objects);
    assert.match(error.message, /23 object\(s\)/);
    assert.match(error.message, /view other\.v19; and 3 more\./);
    assert.ok(!error.message.includes('other.v20'));
  });

  test('in-schema dependents and the TOAST exception are safe: the schema is dropped', async () => {
    const { connection, session } = await lockedSession(
      new FakeConnection((sql) =>
        sql.includes('pg_identify_object')
          ? [
              { catalog: 'pg_class', type: 'table', schema: 'dft_x', identity: 'dft_x.notes', in_target: true, toast_of_target: false },
              { catalog: 'pg_attrdef', type: 'default value', schema: null, identity: 'for dft_x.notes.id', in_target: true, toast_of_target: false },
              { catalog: 'pg_class', type: 'toast table', schema: 'pg_toast', identity: 'pg_toast.pg_toast_1', in_target: false, toast_of_target: true },
              { catalog: 'pg_class', type: 'index', schema: 'pg_toast', identity: 'pg_toast.pg_toast_1_index', in_target: false, toast_of_target: true },
            ]
          : undefined,
      ),
    );
    const name = runSchema(newRunId(), 'f');
    assert.equal(await dropTestSchema(session, name, EXTERNAL), true);
    assert.deepEqual(connection.statements.slice(-2), [`DROP SCHEMA ${name} CASCADE`, 'COMMIT']);
  });

  test('a failing query inside the transaction rolls back and drops nothing', async () => {
    const { connection, session } = await lockedSession(
      new FakeConnection((sql) => {
        if (sql.includes('pg_identify_object')) throw new Error('canceling statement due to statement timeout');
        return undefined;
      }),
    );
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'm'), EXTERNAL), /statement timeout/);
    assert.deepEqual(connection.drops(), []);
    assert.equal(connection.statements.at(-1), 'ROLLBACK');
  });

  test('attempts to clean up unauthorized schemas are refused without any statement', async () => {
    const { connection, session } = await lockedSession();
    const before = connection.statements.length;
    for (const name of [
      'public',
      'pg_catalog',
      'pg_toast',
      'information_schema',
      'accounts',
      'dayflow',
      'dft_ABC',
      'dft_x"; DROP SCHEMA public CASCADE; --',
      'dft_abc.accounts',
      '',
    ]) {
      await assert.rejects(dropTestSchema(session, name, EXTERNAL), SafetyError, name);
    }
    assert.equal(connection.statements.length, before);
    assert.deepEqual(connection.drops(), []);
  });

  test('a dft_ schema owned by another role is not dropped', async () => {
    const { connection, session } = await lockedSession(
      new FakeConnection((sql) => (sql.includes('AS owner') ? [{ owner: 'someone_else' }] : undefined)),
    );
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'f'), EXTERNAL), /not owned by dayflow_test/);
    assert.deepEqual(connection.drops(), []);
  });

  test('a missing schema is reported as not dropped', async () => {
    const { connection, session } = await lockedSession(new FakeConnection((sql) => (sql.includes('AS owner') ? [] : undefined)));
    assert.equal(await dropTestSchema(session, runSchema(newRunId(), 'x1'), EXTERNAL), false);
    assert.deepEqual(connection.drops(), []);
  });

  test('nothing is dropped once the lock is no longer held', async () => {
    let held = 1;
    const { connection, session } = await lockedSession(new FakeConnection((sql) => (sql.includes('FROM pg_locks') ? [{ held }] : undefined)));
    held = 0;
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'm'), EXTERNAL), /no longer holds/);
    await session.release();
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'm'), EXTERNAL), /was released/);
    assert.deepEqual(connection.drops(), []);
  });

  test('a session that did not come from acquireIntegrationLock is refused', async () => {
    const connection = new FakeConnection();
    const token = await verifyIdentity(connection);
    const forged: LockSession = { mode: 'external', connection, token, assertHeld: async () => undefined, release: async () => undefined };
    await assert.rejects(dropTestSchema(forged, runSchema(newRunId(), 'm'), EXTERNAL), /needs a session/);
    assert.deepEqual(connection.drops(), []);
  });

  test('an unexpected formatted statement is not executed', async () => {
    const { connection, session } = await lockedSession(
      new FakeConnection((sql) => (sql.includes("format('DROP SCHEMA") ? [{ sql: 'DROP SCHEMA public CASCADE' }] : undefined)),
    );
    await assert.rejects(dropTestSchema(session, runSchema(newRunId(), 'm'), EXTERNAL), /unexpected statement/);
    assert.deepEqual(connection.drops(), []);
  });

});

describe('interrupted-run recovery', () => {
  const listing = (names: string[]) => (sql: string) => (sql.includes("LIKE 'dft") ? names.map((name) => ({ name })) : undefined);

  test('drops valid leftovers, keeps `keep` and skips arbitrary dft_ names without any statement for them', async () => {
    const keep = runSchema(newRunId(), 'm');
    const leftover = runSchema(newRunId(), 'f');
    const arbitrary = ['dft_backup', 'dft_manual', 'dft_experiment', 'dft_archive', 'dft_stale0abc', 'dft_Odd'];
    const { connection, session } = await lockedSession(new FakeConnection(listing([keep, leftover, ...arbitrary])));
    const result = await recoverStaleSchemas(session, new Set([keep]), EXTERNAL);
    assert.deepEqual(result, { dropped: [leftover], skipped: arbitrary });
    assert.deepEqual(connection.drops(), [`DROP SCHEMA ${leftover} CASCADE`]);
    // Only the one eligible leftover reached the owner check; the others got no statement at all.
    assert.equal(connection.statements.filter((sql) => sql.includes('AS owner')).length, 1);
  });

  test('refuses a listed leftover that another role owns', async () => {
    const leftover = runSchema(newRunId(), 'x1');
    const { connection, session } = await lockedSession(
      new FakeConnection((sql, params) => listing([leftover])(sql) ?? (sql.includes('AS owner') && params[0] === leftover ? [{ owner: 'other_owner' }] : undefined)),
    );
    await assert.rejects(recoverStaleSchemas(session, new Set(), EXTERNAL), /not owned by dayflow_test/);
    assert.deepEqual(connection.drops(), []);
  });

  test('a leftover blocked by another leftover that depends on it is dropped in a later pass', async () => {
    const dependedOn = runSchema(newRunId(), 'x1');
    const dependent = runSchema(newRunId(), 'x2');
    let dependentDropped = false;
    const { connection, session } = await lockedSession(
      new FakeConnection((sql, params) => {
        if (sql === `DROP SCHEMA ${dependent} CASCADE`) dependentDropped = true;
        if (sql.includes('pg_identify_object') && params[0] === dependedOn && !dependentDropped) {
          return [{ catalog: 'pg_class', type: 'view', schema: dependent, identity: `${dependent}.v`, in_target: false, toast_of_target: false }];
        }
        return listing([dependedOn, dependent])(sql);
      }),
    );
    const result = await recoverStaleSchemas(session, new Set(), EXTERNAL);
    assert.deepEqual(result.dropped, [dependent, dependedOn]);
    assert.deepEqual(connection.drops(), [`DROP SCHEMA ${dependent} CASCADE`, `DROP SCHEMA ${dependedOn} CASCADE`]);
  });

  test('a permanently blocked leftover fails closed with the diagnostic', async () => {
    const blocked = runSchema(newRunId(), 'x1');
    const other = runSchema(newRunId(), 'x2');
    const { connection, session } = await lockedSession(
      new FakeConnection((sql, params) =>
        sql.includes('pg_identify_object') && params[0] === blocked
          ? [{ catalog: 'pg_class', type: 'view', schema: 'reporting', identity: 'reporting.v', in_target: false, toast_of_target: false }]
          : listing([blocked, other])(sql),
      ),
    );
    await assert.rejects(recoverStaleSchemas(session, new Set(), EXTERNAL), (error: unknown) => {
      assert.ok(error instanceof DependencyError);
      assert.deepEqual(error.objects, ['view reporting.v']);
      return true;
    });
    assert.deepEqual(connection.drops(), [`DROP SCHEMA ${other} CASCADE`]);
  });

  test('dropTestSchemas stops on any other error', async () => {
    const { session } = await lockedSession();
    await assert.rejects(dropTestSchemas(session, [runSchema(newRunId(), 'm'), 'dft_backup'], EXTERNAL), /only run schemas/);
  });
});

describe('Prisma CLI guard (F1-n2, F1-n3)', () => {
  const external: DatabaseTarget = { mode: 'external', url: TEST_URL, redact: createRedactor([TEST_URL]), close: async () => undefined };

  const valid = runSchema(newRunId(), 'm');
  const other = runSchema(newRunId(), 'f');
  const encodedValid = [...valid].map((char) => `%${char.charCodeAt(0).toString(16)}`).join('');
  const rejected: [string, string][] = [
    ['missing', TEST_URL],
    ['empty', `${TEST_URL}?schema=`],
    ['no value', `${TEST_URL}?schema`],
    ['malformed', `${TEST_URL}?schema=dft_short_m`],
    ['wrong suffix', `${TEST_URL}?schema=dft_${newRunId()}_y`],
    ['identical duplicates', `${TEST_URL}?schema=${valid}&schema=${valid}`],
    ['valid then public', `${TEST_URL}?schema=${valid}&schema=public`],
    ['public then valid', `${TEST_URL}?schema=public&schema=${valid}`],
    ['two run schemas', `${TEST_URL}?schema=${valid}&schema=${other}`],
    ['encoded name duplicate (sch%65ma)', `${TEST_URL}?schema=${valid}&sch%65ma=${valid}`],
    ['encoded name duplicate (%73chema)', `${TEST_URL}?%73chema=public&schema=${valid}`],
    ['Schema alongside', `${TEST_URL}?schema=${valid}&Schema=public`],
    ['SCHEMA alongside', `${TEST_URL}?SCHEMA=${valid}&schema=${valid}`],
    ['only a differently cased name', `${TEST_URL}?Schema=${valid}`],
    ['encoded value decoding to public', `${TEST_URL}?schema=%70ublic`],
    ['extra parameter outside the allow-list', `${TEST_URL}?schema=${valid}&options=-c%20search_path%3Dpublic`],
    ['unparsable', 'not a url'],
  ];

  test('in external mode the Prisma CLI URL needs exactly one schema parameter naming a run schema', () => {
    for (const [name, url] of rejected) {
      assert.throws(
        () => assertPrismaTarget('external', url),
        (error: unknown) => error instanceof SafetyError && !error.message.includes(valid) && !error.message.includes('public'),
        name,
      );
    }
    assertPrismaTarget('external', `${TEST_URL}?schema=${valid}`);
    assertPrismaTarget('external', `${TEST_URL}?sslmode=require&schema=${valid}&uselibpqcompat=true`);
    assertPrismaTarget('external', `${TEST_URL}?schema=${encodedValid}`);
    assertPrismaTarget('external', schemaUrl(TEST_URL, runSchema(newRunId(), 'x12')));
    assertPrismaTarget('container', TEST_URL);
    assertPrismaTarget('container', `${TEST_URL}?schema=public&schema=public`);
  });

  test('prismaCommand refuses every such URL before the lock check and before starting the CLI', async () => {
    const { session } = await lockedSession();
    let checks = 0;
    const counting = { ...session, assertHeld: async () => void checks++ };
    for (const [name, url] of rejected) {
      await assert.rejects(prismaCommand(counting, external, url, ['--version']), SafetyError, name);
    }
    assert.equal(checks, 0);
  });

  test('prismaCommand fails closed when the lock is lost while the CLI runs', async () => {
    const { session } = await lockedSession();
    let checks = 0;
    const losing = {
      ...session,
      assertHeld: async () => {
        checks++;
        if (checks > 1) throw new SafetyError('This run no longer holds the Dayflow integration lock.');
      },
    };
    const url = schemaUrl(TEST_URL, runSchema(newRunId(), 'm'));
    await assert.rejects(prismaCommand(losing, external, url, ['--version'], { checkPublic: false }), /no longer holds/);
    assert.equal(checks, 2);
  });
});

describe('schemas and public', () => {
  test('run schema names follow dft_<12>_(m|f|x<n>) and schemaUrl accepts only them', () => {
    const id = newRunId();
    assert.match(id, /^[a-z0-9]{12}$/);
    assert.equal(runSchema(id, 'x12'), `dft_${id}_x12`);
    assert.throws(() => runSchema(id, 'x123'), SafetyError);
    assert.throws(() => runSchema('short', 'm'), SafetyError);
    assert.equal(new URL(schemaUrl(TEST_URL, `dft_${id}_m`)).searchParams.get('schema'), `dft_${id}_m`);
    assert.throws(() => schemaUrl(TEST_URL, 'public'), SafetyError);
  });

  test('a non-empty public schema fails closed and lists the objects', async () => {
    await assertPublicEmpty(new FakeConnection());
    const polluted = new FakeConnection((sql) => (sql.includes("'public'::regnamespace") ? [{ object: 'relation accounts' }] : undefined));
    await assert.rejects(assertPublicEmpty(polluted), /not empty \(relation accounts\)/);
  });
});

describe('redacted failures (C1)', () => {
  const redact = createRedactor([TEST_URL]);

  async function rethrown(error: unknown): Promise<Error> {
    try {
      await withRedaction(redact, () => {
        throw error;
      });
    } catch (caught) {
      assert.ok(caught instanceof Error);
      return caught;
    }
    assert.fail('withRedaction did not rethrow');
  }

  test('a system error with address and port is replaced by a plain redacted Error', async () => {
    const original = Object.assign(new Error('connect ECONNREFUSED 192.0.2.10:6543'), {
      code: 'ECONNREFUSED',
      errno: -111,
      syscall: 'connect',
      address: '192.0.2.10',
      port: 6543,
    });
    const error = await rethrown(original);
    assert.notEqual(error, original);
    assert.equal(error.message, 'Error: connect ECONNREFUSED <ip>:<port> [ECONNREFUSED]');
    assert.deepEqual(Object.keys(error), []);
    assert.equal('cause' in error, false);
    assert.ok(!(error.stack ?? '').includes('192.0.2.10'));
    assert.ok(!(error.stack ?? '').includes((original.stack ?? '').split('\n')[1] ?? '<none>'));
  });

  test('a Prisma "at host:port" line loses its host and port', async () => {
    const error = await rethrown(new Error('Datasource "db": PostgreSQL database "dayflow_test", schema "public" at "db.example.invalid:6543"'));
    assert.equal(error.message, 'Error: Datasource "db": PostgreSQL database "dayflow_test", schema "public" at "<redacted>"');
  });

  test('a full URL, its password and its host disappear', async () => {
    const error = await rethrown(new Error(`cannot use ${TEST_URL}?sslmode=require password test-secret-pw; host db.example.invalid`));
    assertNoSecret(error.message);
    assert.match(error.message, /cannot use <redacted-url> password <redacted>; host <redacted>/);
    assertNoSecret(redact('postgres://anyone:pw@elsewhere.example.invalid:6543/x'));
  });

  test('resolved addresses that the URL does not name are removed too, IPv4 and IPv6', () => {
    const text = redact('connect ETIMEDOUT 198.51.100.7:5432 and 2001:db8::17 at 12:30:45');
    assert.equal(text, 'connect ETIMEDOUT <ip>:5432 and <ip> at 12:30:45');
  });

  test('AggregateError members and non-Error values are redacted as well', async () => {
    const error = await rethrown(new AggregateError([new Error('connect ECONNREFUSED 192.0.2.10:6543')], 'all failed'));
    assert.match(error.message, /all failed \(Error: connect ECONNREFUSED <ip>:<port>\)/);
    assert.equal((await rethrown(`raw ${TEST_URL}`)).message, 'raw <redacted-url>');
  });

  test('user names other than the fixed Dayflow roles are redacted', () => {
    const custom = createRedactor(['postgresql://owner_admin:pw-long-enough@host.example.invalid/dayflow_test']);
    assert.equal(custom('role owner_admin on host.example.invalid; role dayflow_test'), 'role <redacted> on <redacted>; role dayflow_test');
  });
});
