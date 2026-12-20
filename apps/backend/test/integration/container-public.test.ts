// Container mode only (CI): the production layout. Deploys the migrations into `public` of a
// throw-away container (never the external server, C13) and keeps the database-level comparison
// from before F001 (C4): a separate CREATE DATABASE built from schema.prisma, compared with
// pg_dump inside the container. It also compares `public` with a fresh run schema through the
// catalog comparison used by the shared suite.
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { mkdtempSync, readdirSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, describe, test } from 'node:test';

import { BACKEND_ROOT } from '../support/app.js';
import { type Catalog, diffCatalogs, migrationTable, readCatalog } from '../support/catalog.js';
import { type ContainerTarget, requireContainerTarget, startContainerTarget } from '../support/container-target.js';
import { type OpenSession, openSession, prismaCommand } from '../support/database-session.js';
import { dropTestSchema, newRunId, runSchema, schemaUrl, withRedaction } from '../support/database-target.js';
import { addPlannerProperties, PLANNER_PROPERTIES } from '../support/planner-schema.js';

const SCHEMA_FILE = 'prisma/schema.prisma';
// The empty-public guard does not apply here: this file deploys into public on purpose.
const IN_PUBLIC = { checkPublic: false };

function committedMigrations(): string[] {
  return readdirSync(path.join(BACKEND_ROOT, 'prisma', 'migrations'), { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name)
    .sort();
}

describe('production layout in public (container only)', () => {
  let target: ContainerTarget | undefined;
  let open: OpenSession | undefined;
  const fresh = runSchema(newRunId(), 'f');

  const redact = (text: string): string => (target ? target.redact(text) : text);
  const guarded = (body: () => Promise<void>) => () => withRedaction(redact, body);
  const ready = (): { target: ContainerTarget; open: OpenSession } => {
    assert.ok(target && open, 'the suite did not start');
    return { target, open };
  };

  /** Runs a command inside the database container (never on the host) and returns its stdout. */
  async function inContainer(command: string[]): Promise<string> {
    const { target: t } = ready();
    const result = await t.container.exec(command);
    assert.equal(result.exitCode, 0, redact(`${command.join(' ')} failed: ${result.output}`));
    return result.stdout;
  }

  /** The schema of `database` without Prisma's migration table and pg_dump's random restrict key. */
  async function schemaDump(database: string): Promise<string> {
    const { target: t } = ready();
    const dump = await inContainer([
      'pg_dump',
      '--schema-only',
      '--no-owner',
      '--exclude-table=public._prisma_migrations',
      '-U',
      t.container.getUsername(),
      '-d',
      database,
    ]);
    return dump
      .split('\n')
      .filter((line) => !/^\\(un)?restrict /.test(line))
      .join('\n');
  }

  before(
    guarded(async () => {
      const started = await startContainerTarget();
      requireContainerTarget(started);
      target = started;
      open = await openSession(target);
    }),
  );

  after(
    guarded(async () => {
      if (open) {
        await dropTestSchema(open.session, fresh);
        await open.close();
      }
      await target?.close();
    }),
  );

  test(
    'prisma migrate deploy applies the migrations into public and a second deploy changes nothing',
    guarded(async () => {
      const { target: t, open: o } = ready();
      const first = await prismaCommand(o.session, t, t.url, ['migrate', 'deploy'], IN_PUBLIC);
      assert.equal(first.exitCode, 0, first.output);
      const second = await prismaCommand(o.session, t, t.url, ['migrate', 'deploy'], IN_PUBLIC);
      assert.equal(second.exitCode, 0, second.output);
      assert.match(second.output, /No pending migrations to apply/);
      assert.deepEqual(
        await migrationTable(t.url, 'public'),
        committedMigrations().map((migration) => ({ migration_name: migration, finished: true, rolled_back: false })),
      );
    }),
  );

  test(
    'public has no drift from schema.prisma',
    guarded(async () => {
      const { target: t, open: o } = ready();
      const diff = await prismaCommand(
        o.session,
        t,
        t.url,
        ['migrate', 'diff', '--from-config-datasource', '--to-schema', SCHEMA_FILE, '--exit-code'],
        IN_PUBLIC,
      );
      assert.equal(diff.exitCode, 0, `drift between the migrations and schema.prisma:\n${diff.output}`);
    }),
  );

  // AC-BE3 at the database level, including the PostgreSQL-only planner properties.
  test(
    'a fresh database built from the schema and planner properties equals the migrated database (pg_dump)',
    guarded(async () => {
      const { target: t, open: o } = ready();
      const database = 'fresh';
      const user = t.container.getUsername();
      await inContainer(['psql', '-v', 'ON_ERROR_STOP=1', '-U', user, '-d', t.container.getDatabase(), '-c', `CREATE DATABASE ${database}`]);
      const directory = mkdtempSync(path.join(tmpdir(), 'dayflow-fresh-'));
      let sql: string;
      try {
        const file = path.join(directory, 'fresh.sql');
        const script = await prismaCommand(o.session, t, t.url, ['migrate', 'diff', '--from-empty', '--to-schema', SCHEMA_FILE, '--script', '-o', file], IN_PUBLIC);
        assert.equal(script.exitCode, 0, script.output);
        sql = readFileSync(file, 'utf8');
      } finally {
        rmSync(directory, { recursive: true, force: true });
      }
      assert.match(sql, /CREATE TABLE "accounts"/);
      await inContainer(['psql', '-v', 'ON_ERROR_STOP=1', '-U', user, '-d', database, '-c', sql]);
      await inContainer(['psql', '-v', 'ON_ERROR_STOP=1', '-U', user, '-d', database, '-c', PLANNER_PROPERTIES]);

      assert.equal(await schemaDump(database), await schemaDump(t.container.getDatabase()));
    }),
  );

  test(
    'public equals a fresh run schema in the catalog comparison',
    guarded(async () => {
      const { target: t, open: o } = ready();
      const push = await prismaCommand(o.session, t, schemaUrl(t.url, fresh), ['db', 'push'], IN_PUBLIC);
      assert.equal(push.exitCode, 0, push.output);
      await addPlannerProperties(o, fresh);
      // Every section but `schema`: the ACL and comment of public come with every PostgreSQL database
      // (pg_database_owner, "standard public schema"), not from the migrations, so they cannot equal
      // those of a schema Prisma creates. The shared suite compares that section between two run schemas.
      const withoutSchemaRow = (catalog: Catalog): Catalog => Object.fromEntries(Object.entries(catalog).filter(([section]) => section !== 'schema'));
      const differences = diffCatalogs(
        withoutSchemaRow(await readCatalog(t.url, 'public')),
        withoutSchemaRow(await readCatalog(t.url, fresh)),
        'public',
        'fresh',
      );
      assert.deepEqual(differences, []);
    }),
  );
});
