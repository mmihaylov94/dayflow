// Integration tests on a real PostgreSQL 18 (AC-BE7) started by Testcontainers. Needs Docker.
// Covers migrations and schema equality (AC-BE3), the Prisma adapter with raw-SQL row locks
// (P-58) and readiness against a real database (AC-BE6).
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { createRequire } from 'node:module';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, test } from 'node:test';
import { promisify } from 'node:util';

import { PostgreSqlContainer, type StartedPostgreSqlContainer } from '@testcontainers/postgresql';

import { AppModule } from '../../src/app.module.js';
import { createPrismaClient } from '../../src/database/prisma.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { BACKEND_ROOT, memoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { loadContract } from '../support/contract.js';
import { POSTGRES_IMAGE } from '../support/postgres.js';

const run = promisify(execFile);
const prismaCli = createRequire(import.meta.url).resolve('prisma/build/index.js');
const INIT = '20261217000000_init';

let container: StartedPostgreSqlContainer;
let containerStopped = false;
let databaseUrl: string;
let prisma: PrismaClient;
let running: RunningApp;

/** Runs the Prisma CLI against `url` and returns its output and exit code. */
async function prismaCommand(url: string, args: string[]): Promise<{ output: string; exitCode: number }> {
  try {
    const { stdout, stderr } = await run(process.execPath, [prismaCli, ...args], {
      cwd: BACKEND_ROOT,
      env: { ...process.env, DATABASE_URL: url, CHECKPOINT_DISABLE: '1' },
      maxBuffer: 16 * 1024 * 1024,
    });
    return { output: `${stdout}\n${stderr}`, exitCode: 0 };
  } catch (error) {
    const failed = error as { code?: unknown; stdout?: string; stderr?: string };
    if (typeof failed.code !== 'number') throw error;
    return { output: `${failed.stdout ?? ''}\n${failed.stderr ?? ''}`, exitCode: failed.code };
  }
}

/** Runs a command inside the database container (never on the host) and returns its stdout. */
async function inContainer(command: string[]): Promise<string> {
  const result = await container.exec(command);
  assert.equal(result.exitCode, 0, `${command.join(' ')} failed: ${result.output}`);
  return result.stdout;
}

/** The schema of `database` without Prisma's migration table and pg_dump's random restrict key. */
async function schemaDump(database: string): Promise<string> {
  const dump = await inContainer([
    'pg_dump',
    '--schema-only',
    '--no-owner',
    '--exclude-table=public._prisma_migrations',
    '-U',
    container.getUsername(),
    '-d',
    database,
  ]);
  return dump
    .split('\n')
    .filter((line) => !/^\\(un)?restrict /.test(line))
    .join('\n');
}

before(async () => {
  container = await new PostgreSqlContainer(POSTGRES_IMAGE).start();
  databaseUrl = container.getConnectionUri();
  prisma = createPrismaClient({ databaseUrl, readinessTimeoutMs: 2000 });
});

after(async () => {
  await running?.close();
  await prisma?.$disconnect();
  if (!containerStopped) await container?.stop();
});

test('prisma migrate deploy applies the migrations and a second deploy changes nothing', async () => {
  const first = await prismaCommand(databaseUrl, ['migrate', 'deploy']);
  assert.equal(first.exitCode, 0, first.output);
  assert.match(first.output, new RegExp(INIT));

  const second = await prismaCommand(databaseUrl, ['migrate', 'deploy']);
  assert.equal(second.exitCode, 0, second.output);
  assert.match(second.output, /No pending migrations to apply/);

  const rows = await prisma.$queryRaw<{ migration_name: string; finished: boolean }[]>`
    SELECT migration_name, finished_at IS NOT NULL AS finished FROM _prisma_migrations ORDER BY migration_name`;
  assert.deepEqual(rows, [{ migration_name: INIT, finished: true }]);
});

// AC-BE3. With one migration this is a harness: it becomes meaningful from the second migration.
test('a fresh database built from the schema equals the migrated database', async () => {
  const fresh = 'fresh';
  await inContainer(['psql', '-v', 'ON_ERROR_STOP=1', '-U', container.getUsername(), '-d', container.getDatabase(), '-c', `CREATE DATABASE ${fresh}`]);
  const directory = mkdtempSync(path.join(tmpdir(), 'dayflow-fresh-'));
  let sql: string;
  try {
    const file = path.join(directory, 'fresh.sql');
    const script = await prismaCommand(databaseUrl, ['migrate', 'diff', '--from-empty', '--to-schema', 'prisma/schema.prisma', '--script', '-o', file]);
    assert.equal(script.exitCode, 0, script.output);
    sql = readFileSync(file, 'utf8');
  } finally {
    rmSync(directory, { recursive: true, force: true });
  }
  assert.match(sql, /CREATE TABLE "accounts"/);
  await inContainer(['psql', '-v', 'ON_ERROR_STOP=1', '-U', container.getUsername(), '-d', fresh, '-c', sql]);

  assert.equal(await schemaDump(fresh), await schemaDump(container.getDatabase()));
});

test('the migrated database has no drift from the Prisma schema', async () => {
  const diff = await prismaCommand(databaseUrl, ['migrate', 'diff', '--from-config-datasource', '--to-schema', 'prisma/schema.prisma', '--exit-code']);
  assert.equal(diff.exitCode, 0, `drift between the migrations and schema.prisma:\n${diff.output}`);
});

test('an accounts row round-trips with database defaults', async () => {
  const created = await prisma.account.create({ data: {} });
  assert.match(created.id, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/);
  assert.ok(created.createdAt instanceof Date);

  const found = await prisma.account.findUniqueOrThrow({ where: { id: created.id } });
  assert.deepEqual(found, created);
});

test('SELECT ... FOR UPDATE inside an interactive transaction holds the row lock', async () => {
  const { id } = await prisma.account.create({ data: {} });

  await prisma.$transaction(async (tx) => {
    const locked = await tx.$queryRaw<{ id: string }[]>`SELECT id::text FROM accounts WHERE id = ${id}::uuid FOR UPDATE`;
    assert.deepEqual(locked, [{ id }]);

    // Another connection cannot take the same lock while the transaction holds it.
    await assert.rejects(
      prisma.$queryRaw`SELECT id FROM accounts WHERE id = ${id}::uuid FOR UPDATE NOWAIT`,
      /55P03|could not obtain lock/,
    );

    await tx.account.update({ where: { id }, data: { updatedAt: new Date() } });
  });

  // The lock is released at commit.
  const afterCommit = await prisma.$queryRaw<{ id: string }[]>`SELECT id::text FROM accounts WHERE id = ${id}::uuid FOR UPDATE NOWAIT`;
  assert.deepEqual(afterCommit, [{ id }]);
});

test('GET /health/ready answers 200 with the database up and 503 after it stops', async () => {
  running = await startApp(AppModule.register(testConfig({ databaseUrl }), memoryLogger().logger));

  const contract = await loadContract();
  const requestIdPattern = new RegExp(String(contract.schema('RequestId')['pattern']));

  // Status, media type, body and the required X-Request-Id header, against the contract.
  const ready = await fetch(`${running.baseUrl}/health/ready`);
  assert.equal(ready.status, 200);
  assert.match(ready.headers.get('x-request-id') ?? '', requestIdPattern);
  assert.deepEqual(await contract.checkResponse('GET', '/health/ready', ready), { status: 'ok' });

  await prisma.$disconnect();
  await container.stop();
  containerStopped = true;

  const notReady = await fetch(`${running.baseUrl}/health/ready`);
  assert.equal(notReady.status, 503);
  assert.equal(notReady.headers.get('content-type'), 'application/problem+json; charset=utf-8');
  assert.match(notReady.headers.get('x-request-id') ?? '', requestIdPattern);
  const problem = (await contract.checkResponse('GET', '/health/ready', notReady)) as { code: string; requestId: string };
  assert.equal(problem.code, 'not_ready');
  assert.equal(problem.requestId, notReady.headers.get('x-request-id'));
});
