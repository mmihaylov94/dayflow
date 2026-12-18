// The shared integration suite (AC-BE3, AC-BE6, AC-BE7, P-58), run against dayflow_test by
// external.test.ts (the owner's server) and container.test.ts (CI). Each run works in its own
// schemas, dft_<run id>_m (migrated) and _f (fresh), plus one _x<n> scratch schema per drift
// mutation, under a cross-checkout advisory lock; all are dropped in after(), and leftovers of an
// interrupted run are dropped by the next one. Nothing is ever skipped: a missing or unsafe
// configuration, or an unreachable server, fails before().
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { readdirSync } from 'node:fs';
import path from 'node:path';
import { after, before, describe, test } from 'node:test';

import { Client } from 'pg';

import { AppModule } from '../../src/app.module.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { BACKEND_ROOT, memoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { type Catalog, diffCatalogs, migrationTable, readCatalog } from '../support/catalog.js';
import { loadContract } from '../support/contract.js';
import { createRunClient, type OpenSession, openSession, prismaCommand, startTcpProxy, type TcpProxy } from '../support/database-session.js';
import {
  assertPublicEmpty,
  type DatabaseTarget,
  dropTestSchema,
  INTEGRATION_LOCK_KEY,
  newRunId,
  recoverStaleSchemas,
  runSchema,
  schemaIdentifier,
  schemaUrl,
  withRedaction,
} from '../support/database-target.js';

const SCHEMA_FILE = 'prisma/schema.prisma';
const DRIFT_CHECK = ['migrate', 'diff', '--from-config-datasource', '--to-schema', SCHEMA_FILE, '--exit-code'];

/** The committed migration directories, in order. */
function committedMigrations(): string[] {
  return readdirSync(path.join(BACKEND_ROOT, 'prisma', 'migrations'), { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name)
    .sort();
}

/** One drift self-test mutation: SQL on the scratch schema and the object the comparison must name. */
interface Mutation {
  name: string;
  sql: (table: string) => string;
  object: RegExp;
  /** Prisma's drift check covers structure only; it is asserted (exit 2) only where Prisma models the property. */
  prismaDetects: boolean;
}

const MUTATIONS: Mutation[] = [
  {
    name: 'a dropped column default',
    sql: (t) => `ALTER TABLE ${t} ALTER COLUMN created_at DROP DEFAULT`,
    object: /column accounts\.created_at /,
    prismaDetects: true,
  },
  { name: 'an added column', sql: (t) => `ALTER TABLE ${t} ADD COLUMN drift_probe integer`, object: /column accounts\.drift_probe /, prismaDetects: true },
  {
    name: 'a dropped primary key',
    sql: (t) => `ALTER TABLE ${t} DROP CONSTRAINT accounts_pkey`,
    object: /constraint accounts_pkey |index accounts_pkey /,
    prismaDetects: true,
  },
  {
    name: 'a changed timestamp precision',
    sql: (t) => `ALTER TABLE ${t} ALTER COLUMN created_at TYPE timestamptz(3)`,
    object: /column accounts\.created_at .*type=timestamp\(3\) with time zone/,
    prismaDetects: true,
  },
  // Prisma's drift check ignores comments and storage parameters, so these two are caught by the
  // catalog comparison only; nothing is asserted about migrate diff for them.
  {
    name: 'a column comment',
    sql: (t) => `COMMENT ON COLUMN ${t}.created_at IS 'drift probe'`,
    object: /comment on column accounts\.created_at: drift probe/,
    prismaDetects: false,
  },
  {
    name: 'a table storage parameter',
    sql: (t) => `ALTER TABLE ${t} SET (fillfactor = 70)`,
    object: /relation accounts .*options=\{fillfactor=70\}/,
    prismaDetects: false,
  },
];

export function defineDatabaseSuite(name: string, openTarget: () => Promise<DatabaseTarget>): void {
  describe(name, () => {
    let target: DatabaseTarget | undefined;
    let open: OpenSession | undefined;
    let prisma: PrismaClient | undefined;
    let running: RunningApp | undefined;
    let proxy: TcpProxy | undefined;
    const runId = newRunId();
    const migrated = runSchema(runId, 'm');
    const fresh = runSchema(runId, 'f');
    const stale = `dft_stale${runId}`;
    const created = new Set<string>([migrated, fresh, stale]);
    let migratedCatalog: Catalog | undefined;

    const redact = (text: string): string => (target ? target.redact(text) : text);
    /** C1: every hook and test body runs through the redacting wrapper. */
    const guarded = (body: () => Promise<void>) => () => withRedaction(redact, body);
    const ready = (): { target: DatabaseTarget; open: OpenSession } => {
      assert.ok(target && open, 'the suite did not start');
      return { target, open };
    };
    const prismaAt = (schema: string, args: string[]) => {
      const { target: t, open: o } = ready();
      return prismaCommand(o.session, t, schemaUrl(t.url, schema), args);
    };

    before(
      guarded(async () => {
        target = await openTarget();
        open = await openSession(target);
        await assertPublicEmpty(open.client);
        const { dropped, skipped } = await recoverStaleSchemas(open.session);
        if (dropped.length > 0) process.stderr.write(`Dropped ${dropped.length} leftover dft_ schema(s) of an interrupted run.\n`);
        if (skipped.length > 0) process.stderr.write(`Left ${skipped.length} dft_ schema(s) that do not match the test pattern: ${skipped.join(', ')}.\n`);
      }),
    );

    after(
      guarded(async () => {
        const failures: string[] = [];
        const attempt = async (what: string, body: () => Promise<unknown>): Promise<void> => {
          try {
            await body();
          } catch (error) {
            failures.push(`${what}: ${redact(error instanceof Error ? error.message : String(error))}`);
          }
        };
        const [app, tcp, client, opened, started] = [running, proxy, prisma, open, target];
        if (app) await attempt('close the app', () => app.close());
        if (tcp) await attempt('close the proxy', () => tcp.close());
        if (client) await attempt('disconnect Prisma', () => client.$disconnect());
        if (opened) {
          const session = opened.session;
          // Fail closed: with anything in public, nothing is dropped and the schemas stay for inspection.
          let publicEmpty = false;
          await attempt('check public', async () => {
            await assertPublicEmpty(session.connection);
            publicEmpty = true;
          });
          if (publicEmpty) {
            for (const schema of created) await attempt(`drop ${schema}`, () => dropTestSchema(session, schema));
          }
          await attempt('release the lock', () => opened.close());
        }
        if (started) await attempt('stop the target', () => started.close());
        assert.deepEqual(failures, [], 'cleanup failed');
      }),
    );

    test(
      'the integration lock is exclusive: a second session cannot take it while this run holds it',
      guarded(async () => {
        const { target: t, open: o } = ready();
        await o.session.assertHeld();
        const other = new Client({ connectionString: t.url });
        other.on('error', () => undefined);
        await other.connect();
        try {
          const { rows } = await other.query<{ locked: boolean }>('SELECT pg_try_advisory_lock($1::bigint) AS locked', [INTEGRATION_LOCK_KEY]);
          assert.equal(rows[0]?.locked, false);
        } finally {
          await other.end();
        }
      }),
    );

    test(
      'a leftover dft_ schema of an interrupted run is dropped under the lock',
      guarded(async () => {
        const { open: o } = ready();
        await o.session.assertHeld();
        await o.client.query(`CREATE SCHEMA ${stale}`);
        await o.client.query(`CREATE TABLE ${stale}.leftover (id integer)`);
        const { dropped } = await recoverStaleSchemas(o.session, new Set([migrated, fresh]));
        assert.ok(dropped.includes(stale), 'the leftover schema was not dropped');
        const { rows } = await o.client.query('SELECT 1 FROM pg_namespace WHERE nspname = $1', [stale]);
        assert.equal(rows.length, 0);
      }),
    );

    test(
      'prisma migrate deploy applies the committed migrations into the run schema and a second deploy changes nothing',
      guarded(async () => {
        const { target: t } = ready();
        const first = await prismaAt(migrated, ['migrate', 'deploy']);
        assert.equal(first.exitCode, 0, first.output);
        for (const migration of committedMigrations()) assert.match(first.output, new RegExp(migration));

        const second = await prismaAt(migrated, ['migrate', 'deploy']);
        assert.equal(second.exitCode, 0, second.output);
        assert.match(second.output, /No pending migrations to apply/);

        const rows = await migrationTable(t.url, migrated);
        assert.deepEqual(
          rows,
          committedMigrations().map((migration) => ({ migration_name: migration, finished: true, rolled_back: false })),
        );
      }),
    );

    // AC-BE3. With one migration this is a harness: it becomes meaningful from the second migration.
    test(
      'a fresh schema built from schema.prisma alone equals the migrated schema',
      guarded(async () => {
        const { target: t } = ready();
        const push = await prismaAt(fresh, ['db', 'push']);
        assert.equal(push.exitCode, 0, push.output);
        assert.equal(await migrationTable(t.url, fresh), undefined, 'db push must not create _prisma_migrations');

        migratedCatalog = await readCatalog(t.url, migrated);
        const freshCatalog = await readCatalog(t.url, fresh);
        assert.ok((migratedCatalog['relations'] ?? []).some((line) => line.startsWith('relation accounts ')), 'accounts is missing');
        assert.ok(!JSON.stringify(migratedCatalog).includes('_prisma_migrations'), '_prisma_migrations must not be compared');
        assert.deepEqual(diffCatalogs(migratedCatalog, freshCatalog, 'migrated', 'fresh'), []);
      }),
    );

    test(
      'the migrated and fresh schemas have no drift from schema.prisma',
      guarded(async () => {
        for (const schema of [migrated, fresh]) {
          const diff = await prismaAt(schema, DRIFT_CHECK);
          assert.equal(diff.exitCode, 0, `drift between the database and schema.prisma:\n${diff.output}`);
        }
      }),
    );

    test(
      'the comparison names every drift self-test mutation, and the Prisma drift check catches every structural one',
      guarded(async () => {
        const { target: t, open: o } = ready();
        assert.ok(migratedCatalog, 'the migrated catalog was not read');
        for (const [index, mutation] of MUTATIONS.entries()) {
          const scratch = runSchema(runId, `x${index + 1}`);
          created.add(scratch);
          const push = await prismaAt(scratch, ['db', 'push']);
          assert.equal(push.exitCode, 0, push.output);
          await o.session.assertHeld();
          await o.client.query(mutation.sql(`${schemaIdentifier(scratch)}.accounts`));

          const differences = diffCatalogs(migratedCatalog, await readCatalog(t.url, scratch), 'migrated', 'mutated');
          assert.ok(
            differences.some((line) => mutation.object.test(line)),
            `${mutation.name} was not reported by object name:\n${differences.join('\n')}`,
          );
          if (mutation.prismaDetects) {
            const diff = await prismaAt(scratch, DRIFT_CHECK);
            assert.equal(diff.exitCode, 2, `prisma migrate diff missed ${mutation.name}:\n${diff.output}`);
          }

          assert.equal(await dropTestSchema(o.session, scratch), true);
        }
      }),
    );

    test(
      'an accounts row round-trips with database defaults in the run schema',
      guarded(async () => {
        const { target: t, open: o } = ready();
        prisma = createRunClient(t.url, migrated);
        const account = await prisma.account.create({ data: {} });
        assert.match(account.id, /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/);
        assert.ok(account.createdAt instanceof Date);
        assert.ok(account.updatedAt instanceof Date);

        const found = await prisma.account.findUniqueOrThrow({ where: { id: account.id } });
        assert.deepEqual(found, account);
        // The row is in the run schema; raw SQL sees the same table through search_path.
        const { rows } = await o.client.query(`SELECT 1 FROM ${schemaIdentifier(migrated)}.accounts WHERE id = $1::uuid`, [account.id]);
        assert.equal(rows.length, 1);
        const raw = await prisma.$queryRaw<{ count: number }[]>`SELECT count(*)::int AS count FROM accounts WHERE id = ${account.id}::uuid`;
        assert.deepEqual(raw, [{ count: 1 }]);
      }),
    );

    test(
      'SELECT ... FOR UPDATE inside an interactive transaction holds the row lock',
      guarded(async () => {
        assert.ok(prisma, 'the run client was not created');
        const client = prisma;
        const { id } = await client.account.create({ data: {} });

        await client.$transaction(async (tx) => {
          const locked = await tx.$queryRaw<{ id: string }[]>`SELECT id::text FROM accounts WHERE id = ${id}::uuid FOR UPDATE`;
          assert.deepEqual(locked, [{ id }]);

          // Another connection cannot take the same lock while the transaction holds it.
          await assert.rejects(client.$queryRaw`SELECT id FROM accounts WHERE id = ${id}::uuid FOR UPDATE NOWAIT`, /55P03|could not obtain lock/);

          await tx.account.update({ where: { id }, data: { updatedAt: new Date() } });
        });

        // The lock is released at commit.
        const afterCommit = await client.$queryRaw<{ id: string }[]>`SELECT id::text FROM accounts WHERE id = ${id}::uuid FOR UPDATE NOWAIT`;
        assert.deepEqual(afterCommit, [{ id }]);
      }),
    );

    // AC-BE6 without stopping the server: the app reaches the database through a local TCP proxy,
    // the test cuts the proxy (503) and then restores it (200 again).
    test(
      'GET /health/ready answers 200, then 503 while the connection is cut, then 200 again after recovery',
      guarded(async () => {
        const { target: t } = ready();
        const upstream = new URL(t.url);
        proxy = await startTcpProxy(upstream.hostname.replace(/^\[|\]$/g, ''), Number(upstream.port === '' ? 5432 : upstream.port));
        running = await startApp(
          AppModule.register(testConfig({ databaseUrl: proxy.through(t.url), readinessTimeoutMs: 2000 }), memoryLogger().logger),
        );
        const contract = await loadContract();
        const requestIdPattern = new RegExp(String(contract.schema('RequestId')['pattern']));
        const readyUrl = `${running.baseUrl}/health/ready`;

        // Status, media type, body and the required X-Request-Id header, against the contract.
        const up = await fetch(readyUrl);
        assert.equal(up.status, 200);
        assert.match(up.headers.get('x-request-id') ?? '', requestIdPattern);
        assert.deepEqual(await contract.checkResponse('GET', '/health/ready', up), { status: 'ok' });

        await proxy.cut();
        const notReady = await fetch(readyUrl);
        assert.equal(notReady.status, 503);
        assert.equal(notReady.headers.get('content-type'), 'application/problem+json; charset=utf-8');
        assert.match(notReady.headers.get('x-request-id') ?? '', requestIdPattern);
        const problem = (await contract.checkResponse('GET', '/health/ready', notReady)) as { code: string; requestId: string };
        assert.equal(problem.code, 'not_ready');
        assert.equal(problem.requestId, notReady.headers.get('x-request-id'));

        await proxy.restore();
        let status = 0;
        for (let attempt = 0; attempt < 20 && status !== 200; attempt++) {
          if (attempt > 0) await new Promise((resolve) => setTimeout(resolve, 500));
          const recovered = await fetch(readyUrl);
          status = recovered.status;
          await recovered.arrayBuffer();
        }
        assert.equal(status, 200, 'readiness did not recover after the connection was restored');
      }),
    );
  });
}
