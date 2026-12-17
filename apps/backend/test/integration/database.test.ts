// Integration tests on a real PostgreSQL 18 (AC-BE7) started by Testcontainers. Needs Docker.
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { createRequire } from 'node:module';
import path from 'node:path';
import { after, before, test } from 'node:test';
import { promisify } from 'node:util';

import type { INestApplication } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import { PostgreSqlContainer, type StartedPostgreSqlContainer } from '@testcontainers/postgresql';

import { AppModule } from '../../src/app.module.js';
import { configureApp } from '../../src/configure-app.js';
import { createPrismaClient } from '../../src/database/prisma.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { POSTGRES_IMAGE } from '../support/postgres.js';

const run = promisify(execFile);
// Compiled to dist-test/test/integration; the backend package root is three levels up.
const backendRoot = path.resolve(import.meta.dirname, '..', '..', '..');
const prismaCli = createRequire(import.meta.url).resolve('prisma/build/index.js');

let container: StartedPostgreSqlContainer;
let databaseUrl: string;
let prisma: PrismaClient;

async function migrateDeploy(): Promise<string> {
  const { stdout, stderr } = await run(process.execPath, [prismaCli, 'migrate', 'deploy'], {
    cwd: backendRoot,
    env: { ...process.env, DATABASE_URL: databaseUrl, CHECKPOINT_DISABLE: '1' },
  });
  return `${stdout}\n${stderr}`;
}

before(async () => {
  container = await new PostgreSqlContainer(POSTGRES_IMAGE).start();
  databaseUrl = container.getConnectionUri();
  prisma = createPrismaClient({ databaseUrl, host: '127.0.0.1', port: 0 });
});

after(async () => {
  await prisma?.$disconnect();
  await container?.stop();
});

test('prisma migrate deploy applies the migrations and a second deploy changes nothing', async () => {
  const first = await migrateDeploy();
  assert.match(first, /20261217000000_init/);

  const second = await migrateDeploy();
  assert.match(second, /No pending migrations to apply/);

  const rows = await prisma.$queryRaw<{ migration_name: string; finished: boolean }[]>`
    SELECT migration_name, finished_at IS NOT NULL AS finished FROM _prisma_migrations ORDER BY migration_name`;
  assert.deepEqual(rows, [{ migration_name: '20261217000000_init', finished: true }]);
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

test('GET /health/ready answers 200 when the database is reachable', async () => {
  let app: INestApplication | undefined;
  try {
    app = await NestFactory.create(AppModule.register({ databaseUrl, host: '127.0.0.1', port: 0 }), {
      logger: false,
    });
    configureApp(app);
    await app.listen(0, '127.0.0.1');
    const response = await fetch(`${await app.getUrl()}/health/ready`);
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), { status: 'ok' });
  } finally {
    await app?.close();
  }
});
