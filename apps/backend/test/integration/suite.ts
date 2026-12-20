// The shared integration suite (AC-BE3, AC-BE6, AC-BE7, P-58), run against dayflow_test by
// external.test.ts (the owner's server) and container.test.ts (CI). Each run works in its own
// schemas, dft_<run id>_m (migrated) and _f (fresh), plus one _x<n> scratch schema per drift
// mutation, under a cross-checkout advisory lock; all are dropped in after(), and leftovers of an
// interrupted run are dropped by the next one. Nothing is ever skipped: a missing or unsafe
// configuration, or an unreachable server, fails before().
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import path from 'node:path';
import { after, before, describe, test, type TestContext } from 'node:test';

import { Client } from 'pg';

import { runPlannerScenarios } from './planner-scenarios.js';
import { AppModule } from '../../src/app.module.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { BACKEND_ROOT, memoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { type Catalog, diffCatalogs, migrationTable, readCatalog } from '../support/catalog.js';
import { loadContract } from '../support/contract.js';
import { createRunClient, type OpenSession, openSession, prismaCommand, startTcpProxy, type TcpProxy } from '../support/database-session.js';
import {
  assertPublicEmpty,
  type DatabaseTarget,
  DependencyError,
  dropTestSchema,
  dropTestSchemas,
  INTEGRATION_LOCK_KEY,
  newRunId,
  recoverStaleSchemas,
  runSchema,
  schemaDependents,
  schemaIdentifier,
  schemaUrl,
  withRedaction,
} from '../support/database-target.js';
import { addPlannerProperties } from '../support/planner-schema.js';
import { runAuthScenarios } from './auth-scenarios.js';
import { runGoogleScenarios } from './google-scenarios.js';
import { runSyncConcurrencyScenarios } from './sync-concurrency.js';
import { runSyncInfrastructureScenarios } from './sync-infrastructure.js';
import { runSyncScenarios } from './sync-scenarios.js';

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
  sql: (table: string, schema: string) => string;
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
    // Remove only these dependencies in this scratch schema. Never use CASCADE to mutate a fixture.
    sql: (t, schema) => `ALTER TABLE ${schema}.password_identities DROP CONSTRAINT password_identities_account_id_fkey;
      ALTER TABLE ${schema}.devices DROP CONSTRAINT devices_account_id_fkey;
      ALTER TABLE ${schema}.google_identities DROP CONSTRAINT google_identities_account_id_fkey;
      ALTER TABLE ${schema}.cancellations DROP CONSTRAINT cancellations_account_id_fkey;
      ALTER TABLE ${schema}.deleted_sessions DROP CONSTRAINT deleted_sessions_account_id_fkey;
      ALTER TABLE ${schema}.tasks DROP CONSTRAINT tasks_account_id_fkey;
      ALTER TABLE ${schema}.categories DROP CONSTRAINT categories_account_id_fkey;
      ALTER TABLE ${schema}.task_series DROP CONSTRAINT task_series_account_id_fkey;
      ALTER TABLE ${schema}.task_checklist_items DROP CONSTRAINT task_checklist_items_account_id_fkey;
      ALTER TABLE ${schema}.series_checklist_items DROP CONSTRAINT series_checklist_items_account_id_fkey;
      ALTER TABLE ${schema}.lists DROP CONSTRAINT lists_account_id_fkey;
      ALTER TABLE ${schema}.list_items DROP CONSTRAINT list_items_account_id_fkey;
      ALTER TABLE ${schema}.goals DROP CONSTRAINT goals_account_id_fkey;
      ALTER TABLE ${schema}.tombstones DROP CONSTRAINT tombstones_account_id_fkey;
      ALTER TABLE ${schema}.account_sync DROP CONSTRAINT account_sync_account_id_fkey;
      ALTER TABLE ${schema}.sync_processed_ops DROP CONSTRAINT sync_processed_ops_account_id_fkey;
      ALTER TABLE ${t} DROP CONSTRAINT accounts_pkey`,
    object: /constraint accounts_pkey |index accounts_pkey /,
    prismaDetects: true,
  },
  {
    name: 'a changed timestamp precision',
    sql: (t) => `ALTER TABLE ${t} ALTER COLUMN created_at TYPE timestamptz(3)`,
    object: /column accounts\.created_at .*type=timestamp\(3\) with time zone/,
    prismaDetects: true,
  },
  // PostgreSQL-only properties must be caught by the catalog even if migrate diff is silent.
  {
    name: 'a fractional key using the database default collation',
    sql: (_, schema) => `ALTER TABLE ${schema}.categories ALTER COLUMN sort_key TYPE text COLLATE "default"`,
    object: /column categories\.sort_key .*collation=C /,
    prismaDetects: false,
  },
  {
    name: 'a missing tombstone reason check',
    sql: (_, schema) => `ALTER TABLE ${schema}.tombstones DROP CONSTRAINT tombstones_reason_check`,
    object: /constraint tombstones_reason_check on tombstones /,
    prismaDetects: false,
  },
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
    // A legitimate leftover: a generated run schema of another (interrupted) run.
    const leftover = runSchema(newRunId(), 'x99');
    // This run's own schemas that recovery must keep, and the two schemas of the dependency test.
    const kept = runSchema(runId, 'x98');
    const dependedOn = runSchema(runId, 'x20');
    const dependent = runSchema(runId, 'x21');
    const ownedInside = runSchema(runId, 'x22');
    const ownerOutside = runSchema(runId, 'x23');
    const created = new Set<string>([migrated, fresh, leftover, kept, dependedOn, dependent, ownedInside, ownerOutside]);
    let migratedCatalog: Catalog | undefined;

    const redact = (text: string): string => (target ? target.redact(text) : text);
    /** C1: every hook and test body runs through the redacting wrapper. */
    const guarded = (body: () => Promise<void>) => () => withRedaction(redact, body);
    const guardedTest = (body: (context: TestContext) => Promise<void>) => (context: TestContext) => withRedaction(redact, () => body(context));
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
        if (dropped.length > 0) process.stderr.write(`Dropped ${dropped.length} leftover run schema(s) of an interrupted run.\n`);
        if (skipped.length > 0) process.stderr.write(`Preserved dft_ schema(s) that are not run schemas: ${skipped.join(', ')}.\n`);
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
          // Repeated passes, so a schema that another one depends on is dropped after it.
          if (publicEmpty) {
            await attempt('drop the run schemas', () => dropTestSchemas(session, [...created]));
            await attempt('verify cleanup', async () => {
              await session.assertHeld();
              await assertPublicEmpty(session.connection);
              const remaining = await opened.client.query('SELECT 1 FROM pg_namespace WHERE nspname = ANY($1::text[])', [[...created]]);
              assert.equal(remaining.rows.length, 0, 'a schema from this run remains');
            });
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
      'a leftover run schema of an interrupted run is dropped under the lock, and this run keeps its own',
      guarded(async () => {
        const { open: o } = ready();
        await o.session.assertHeld();
        for (const schema of [leftover, kept]) {
          await o.client.query(`CREATE SCHEMA ${schemaIdentifier(schema)}`);
          await o.client.query(`CREATE TABLE ${schemaIdentifier(schema)}.leftover (id integer, body text)`);
        }
        const ownSchemas = new Set([...created].filter((schema) => schema !== leftover));
        const { dropped } = await recoverStaleSchemas(o.session, ownSchemas);
        assert.ok(dropped.includes(leftover), 'the leftover schema was not dropped');
        assert.ok(!dropped.includes(kept), "this run's schema was dropped");
        const exists = async (schema: string): Promise<boolean> =>
          (await o.client.query('SELECT 1 FROM pg_namespace WHERE nspname = $1', [schema])).rows.length === 1;
        assert.equal(await exists(leftover), false);
        assert.equal(await exists(kept), true);
      }),
    );

    // The CASCADE guard against real PostgreSQL, with run schemas only: B depends on A through a
    // view (a rewrite rule), a column of A's domain type and a default that uses A's sequence.
    test(
      'a run schema that objects in another schema depend on is not dropped; normal cleanup still drops both, TOAST included',
      guardedTest(async (context) => {
        const { open: o } = ready();
        const a = schemaIdentifier(dependedOn);
        const b = schemaIdentifier(dependent);
        await o.session.assertHeld();
        for (const sql of [
          `CREATE SCHEMA ${a}`,
          `CREATE SCHEMA ${b}`,
          `CREATE SEQUENCE ${a}.counter`,
          `CREATE DOMAIN ${a}.positive AS integer CHECK (VALUE > 0)`,
          `CREATE TABLE ${a}.notes (id integer PRIMARY KEY DEFAULT nextval('${dependedOn}.counter'), body text NOT NULL CHECK (body <> ''))`,
          `CREATE FUNCTION ${a}.touch() RETURNS trigger LANGUAGE plpgsql AS 'BEGIN RETURN NEW; END'`,
          `CREATE TRIGGER notes_touch BEFORE UPDATE ON ${a}.notes FOR EACH ROW EXECUTE FUNCTION ${a}.touch()`,
          `CREATE POLICY notes_all ON ${a}.notes USING (true)`,
          `CREATE RULE notes_no_delete AS ON DELETE TO ${a}.notes WHERE false DO INSTEAD NOTHING`,
          `COMMENT ON COLUMN ${a}.notes.body IS 'probe'`,
          `CREATE VIEW ${b}.recent_notes AS SELECT id, body FROM ${a}.notes`,
          `CREATE TABLE ${b}.tallies (amount ${a}.positive, ticket integer DEFAULT nextval('${dependedOn}.counter'))`,
        ]) {
          await o.client.query(sql);
        }

        // What pg_identify_object reports, kept in the test output (schema names are not secret).
        const dependents = await schemaDependents(o.client, dependedOn);
        for (const row of dependents) {
          context.diagnostic(
            `${row.catalog} | ${row.type} | schema=${row.schema ?? 'NULL'} | in_target=${row.inTarget} | toast=${row.toastOfTarget} | ${row.identity}`,
          );
        }
        assert.ok(dependents.some((row) => row.toastOfTarget), "A's TOAST table was not found by OID");
        assert.ok(dependents.every((row) => row.toastOfTarget === (row.schema === 'pg_toast')), 'TOAST handling disagrees with the catalog');

        await assert.rejects(dropTestSchema(o.session, dependedOn), (error: unknown) => {
          assert.ok(error instanceof DependencyError, String(error));
          assert.match(error.message, /The run stops and drops nothing/);
          for (const object of ['recent_notes', 'tallies']) {
            assert.ok(error.objects.some((line) => line.includes(`${dependent}.${object}`)), `${object} is not named:\n${error.message}`);
          }
          assert.ok(!error.objects.some((line) => line.includes(`${dependedOn}.`) && !line.includes(dependent)), `an object of A is listed:\n${error.message}`);
          return true;
        });
        const survivors = await o.client.query<{ name: string }>(
          `SELECT c.relname AS name FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
           WHERE n.nspname = ANY($1::text[]) AND c.relkind IN ('r', 'v', 'S') ORDER BY 1`,
          [[dependedOn, dependent]],
        );
        assert.deepEqual(
          survivors.rows.map((row) => row.name),
          ['counter', 'notes', 'recent_notes', 'tallies'],
        );

        const toast = await o.client.query<{ toast: string }>(
          `SELECT c.reltoastrelid AS toast FROM pg_class c WHERE c.relnamespace = $1::regnamespace AND c.relname = 'notes'`,
          [dependedOn],
        );
        const toastOid = toast.rows[0]?.toast;
        assert.ok(toastOid !== undefined && toastOid !== '0', 'notes has no TOAST table');

        assert.deepEqual(await dropTestSchemas(o.session, [dependedOn, dependent]), [dependent, dependedOn]);
        const gone = await o.client.query('SELECT 1 FROM pg_class WHERE oid = $1::oid', [toastOid]);
        assert.equal(gone.rows.length, 0, "A's TOAST table survived");
      }),
    );

    // F2-M1: an object inside A that is internally owned by something outside it. The multirange
    // A.mr belongs to the range B.r, so DROP SCHEMA A CASCADE would drop B.r and B's column of it.
    test(
      'a run schema holding an object owned by something outside it is not dropped (multirange owned by a range in another schema)',
      guardedTest(async (context) => {
        const { open: o } = ready();
        const a = schemaIdentifier(ownedInside);
        const b = schemaIdentifier(ownerOutside);
        const unlinkErrors: string[] = [];
        try {
          await o.session.assertHeld();
          for (const sql of [
            `CREATE SCHEMA ${a}`,
            `CREATE SCHEMA ${b}`,
            `CREATE TYPE ${b}.r AS RANGE (subtype = int4, multirange_type_name = ${a}.mr)`,
            `CREATE TABLE ${b}.spans (span ${b}.r)`,
          ]) {
            await o.client.query(sql);
          }
          for (const row of await schemaDependents(o.client, ownedInside)) {
            context.diagnostic(
              `${row.catalog} | ${row.type} | schema=${row.schema ?? 'NULL'} | in_target=${row.inTarget} | toast=${row.toastOfTarget} | ${row.identity}`,
            );
          }

          let outcome: unknown = 'dropped';
          try {
            await dropTestSchema(o.session, ownedInside);
          } catch (error) {
            outcome = error;
          }
          const state = (
            await o.client.query<Record<string, boolean>>(
              `SELECT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = $1) AS a,
                      EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = $2) AS b,
                      to_regtype($3) IS NOT NULL AS range,
                      to_regtype($4) IS NOT NULL AS multirange,
                      EXISTS (SELECT 1 FROM pg_attribute WHERE attrelid = to_regclass($5) AND attname = 'span' AND NOT attisdropped) AS span_column`,
              [ownedInside, ownerOutside, `${ownerOutside}.r`, `${ownedInside}.mr`, `${ownerOutside}.spans`],
            )
          ).rows[0];
          context.diagnostic(`outcome: ${outcome instanceof Error ? `${outcome.name}: ${outcome.message}` : String(outcome)}`);
          context.diagnostic(`after the attempt: ${JSON.stringify(state)}`);

          assert.ok(outcome instanceof DependencyError, `dropTestSchema(A) was not refused: ${String(outcome)}`);
          // B.r must be reached as an object of its own (the internal owner of A.mr), not only
          // as part of the signature of a constructor function or a cast that PostgreSQL adds.
          assert.ok(outcome.objects.includes(`type ${ownerOutside}.r`), `B.r is not listed as an object:\n${outcome.message}`);
          assert.deepEqual(state, { a: true, b: true, range: true, multirange: true, span_column: true });
        } finally {
          // The link runs both ways (B.r owns A.mr, so dropping B would also reach into A), so the
          // guard refuses either schema, and two linked leftovers would block each other. The
          // unlink therefore always runs, also after a failed lock check or a failed CREATE:
          // each step on its own, without CASCADE, and IF EXISTS for objects (or the schema B)
          // that were never created. It only touches this run's own schema B.
          for (const sql of [`DROP TABLE IF EXISTS ${b}.spans`, `DROP TYPE IF EXISTS ${b}.r`]) {
            try {
              await o.client.query(sql);
            } catch (error) {
              unlinkErrors.push(`${sql}: ${redact(error instanceof Error ? error.message : String(error))}`);
            }
          }
          for (const line of unlinkErrors) context.diagnostic(`unlink failed: ${line}`);
        }
        // Reached only when the body passed; a failed unlink is then a failure of its own.
        assert.deepEqual(unlinkErrors, [], 'the multirange fixture could not be unlinked');
        assert.deepEqual(await dropTestSchemas(o.session, [ownerOutside, ownedInside]), [ownerOutside, ownedInside]);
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

    // AC-BE3. Compare the full forward history with the current model.
    test(
      'a fresh schema built from schema.prisma and PostgreSQL planner properties equals the migrated schema',
      guarded(async () => {
        const { target: t, open: o } = ready();
        const push = await prismaAt(fresh, ['db', 'push']);
        assert.equal(push.exitCode, 0, push.output);
        await addPlannerProperties(o, fresh);
        assert.equal(await migrationTable(t.url, fresh), undefined, 'db push must not create _prisma_migrations');

        migratedCatalog = await readCatalog(t.url, migrated);
        const freshCatalog = await readCatalog(t.url, fresh);
        assert.ok((migratedCatalog['relations'] ?? []).some((line) => line.startsWith('relation accounts ')), 'accounts is missing');
        assert.ok(!JSON.stringify(migratedCatalog).includes('_prisma_migrations'), '_prisma_migrations must not be compared');
        assert.deepEqual(diffCatalogs(migratedCatalog, freshCatalog, 'migrated', 'fresh'), []);
      }),
    );

    test(
      'a populated V3-03 schema upgrades without changing existing accounts and matches a full deployment',
      guarded(async () => {
        const { target: t, open: o } = ready();
        assert.ok(migratedCatalog, 'the migrated catalog was not read');
        const upgrade = runSchema(runId, 'x30');
        created.add(upgrade);
        const name = schemaIdentifier(upgrade);
        const baseline = '20261217000000_init';
        const sql = readFileSync(path.join(BACKEND_ROOT, 'prisma', 'migrations', baseline, 'migration.sql'), 'utf8');
        await o.session.assertHeld();
        await o.client.query('BEGIN');
        try {
          await o.client.query(`CREATE SCHEMA ${name}`);
          await o.client.query(`SET LOCAL search_path = ${name}`);
          await o.client.query(sql);
          await o.client.query(`INSERT INTO ${name}.accounts DEFAULT VALUES`);
          await o.client.query('COMMIT');
        } catch (error) {
          await o.client.query('ROLLBACK');
          throw error;
        }
        // Baseline just this scratch schema with the actual V3-03 SQL. The upgrade itself
        // uses migrate deploy, the same Prisma command as an existing installation.
        const select = `SELECT id, created_at::text, updated_at::text FROM ${name}.accounts`;
        const original = await o.client.query(select);
        assert.equal(original.rows.length, 1);
        const resolve = await prismaAt(upgrade, ['migrate', 'resolve', '--applied', baseline]);
        assert.equal(resolve.exitCode, 0, resolve.output);
        const deploy = await prismaAt(upgrade, ['migrate', 'deploy']);
        assert.equal(deploy.exitCode, 0, deploy.output);
        assert.deepEqual((await o.client.query(select)).rows, original.rows);
        assert.deepEqual(await migrationTable(t.url, upgrade), await migrationTable(t.url, migrated));
        assert.deepEqual(diffCatalogs(migratedCatalog, await readCatalog(t.url, upgrade), 'migrated', 'upgraded'), []);
      }),
    );

    for (const version of ['V3-04', 'V3-05', 'V3-05 F001']) {
      const withGoogle = version !== 'V3-04';
      const withMailbox = version === 'V3-05 F001';
      test(
        `a populated ${version} upgrade preserves credentials, challenges, devices and sessions`,
        guarded(async () => {
          const { target: t, open: o } = ready();
          assert.ok(migratedCatalog);
          const upgrade = runSchema(runId, withMailbox ? 'x33' : withGoogle ? 'x32' : 'x31');
          created.add(upgrade);
          const name = schemaIdentifier(upgrade);
          const baselines = ['20261217000000_init', '20261219113000_authentication'];
          await o.session.assertHeld();
          await o.client.query(`CREATE SCHEMA ${name}`);
          // The historical migrations manage their own transactions. Scope the search path to this scratch schema.
          try {
            await o.client.query(`SET search_path = ${name}`);
            for (const baseline of baselines) {
              const sql = readFileSync(path.join(BACKEND_ROOT, 'prisma', 'migrations', baseline, 'migration.sql'), 'utf8');
              await o.client.query(sql);
            }
            await o.client.query(`
              INSERT INTO accounts DEFAULT VALUES;
              INSERT INTO password_identities SELECT id, 'verified@example.invalid', 'existing-hash' FROM accounts;
              INSERT INTO pending_registrations VALUES ('pending@example.invalid', 'pending-hash');
              INSERT INTO email_challenges
                SELECT purpose, purpose, 'digest', now() + interval '10 minutes', 2, NULL,
                       ARRAY['digest'], ARRAY[now()], ARRAY[now()]
                FROM (VALUES ('verification'), ('reset')) AS purposes(purpose);
              INSERT INTO devices SELECT gen_random_uuid(), id FROM accounts;
              INSERT INTO sessions SELECT installation_id, 'session-digest', now(), now(),
                now() + interval '60 days', now() + interval '365 days' FROM devices;
            `);
            if (withGoogle) {
              const google = '20261219180000_google_deletion';
              await o.client.query(readFileSync(path.join(BACKEND_ROOT, 'prisma', 'migrations', google, 'migration.sql'), 'utf8'));
              baselines.push(google);
              await o.client.query("INSERT INTO google_identities SELECT 'synthetic-subject', id FROM accounts");
            }
            if (withMailbox) {
              const mailbox = '20261219210000_google_mailbox';
              await o.client.query(readFileSync(path.join(BACKEND_ROOT, 'prisma', 'migrations', mailbox, 'migration.sql'), 'utf8'));
              baselines.push(mailbox);
              await o.client.query(`
                INSERT INTO accounts (email, purge_at) VALUES ('deleting@example.invalid', now() + interval '20 days');
                INSERT INTO deleted_sessions SELECT 'revoked-digest', id FROM accounts WHERE purge_at IS NOT NULL;
                INSERT INTO cancellations SELECT 'cancel-digest', id, now() + interval '5 minutes' FROM accounts WHERE purge_at IS NOT NULL;
                UPDATE email_challenges SET google_attempt_hash = 'attempt-digest', google_email = 'other@example.invalid',
                  google_sub = 'pending-subject', google_installation_id = gen_random_uuid() WHERE purpose = 'verification';
              `);
            }
          } catch (error) {
            await o.client.query('ROLLBACK');
            throw error;
          } finally {
            await o.client.query('RESET search_path');
          }
          const snapshot = async () => {
            const values = [];
            const tables = ['password_identities', 'pending_registrations', 'email_challenges', 'devices', 'sessions'];
            if (withGoogle) tables.push('google_identities', 'accounts');
            if (withMailbox) tables.push('deleted_sessions', 'cancellations');
            for (const table of tables) {
              // Compare all original fields. Check the four new nullable columns separately.
              const fields = !withMailbox && table === 'email_challenges'
                ? 'email_key, purpose, code_hash, expires_at, attempts, locked_until, code_history, sent_at, failed_at'
                : '*';
              const { rows } = await o.client.query(`SELECT row_to_json(r)::text FROM (SELECT ${fields} FROM ${name}.${table}) r ORDER BY 1`);
              assert.equal(rows.length, table === 'email_challenges' || (withMailbox && table === 'accounts') ? 2 : 1);
              values.push(rows);
            }
            return JSON.stringify(values);
          };
          const beforeUpgrade = await snapshot();
          for (const baseline of baselines) {
            const resolve = await prismaAt(upgrade, ['migrate', 'resolve', '--applied', baseline]);
            assert.equal(resolve.exitCode, 0, resolve.output);
          }
          const deploy = await prismaAt(upgrade, ['migrate', 'deploy']);
          assert.equal(deploy.exitCode, 0, deploy.output);
          assert.ok(await snapshot() === beforeUpgrade, 'pre-existing auth state changed');
          const bound = await o.client.query(`SELECT 1 FROM ${name}.email_challenges
            WHERE num_nonnulls(google_attempt_hash, google_email, google_sub, google_installation_id) <> 0`);
          assert.equal(bound.rowCount, withMailbox ? 1 : 0);
          const verified = await o.client.query(`SELECT 1 FROM ${name}.accounts a JOIN ${name}.password_identities p
            ON a.id = p.account_id AND a.email = p.email WHERE a.purge_at IS NULL`);
          assert.equal(verified.rowCount, 1);
          assert.deepEqual(await migrationTable(t.url, upgrade), await migrationTable(t.url, migrated));
          assert.deepEqual(diffCatalogs(migratedCatalog, await readCatalog(t.url, upgrade), 'migrated', 'upgraded'), []);
        }),
      );
    }

    // V3-07: the account_sync backfill on a populated V3-06 schema (plan section 3).
    test(
      'a populated V3-06 upgrade backfills account_sync from the highest planner revision and keeps planner rows',
      guarded(async () => {
        const { target: t, open: o } = ready();
        assert.ok(migratedCatalog, 'the migrated catalog was not read');
        const upgrade = runSchema(runId, 'x34');
        created.add(upgrade);
        const name = schemaIdentifier(upgrade);
        const baselines = [
          '20261217000000_init',
          '20261219113000_authentication',
          '20261219180000_google_deletion',
          '20261219210000_google_mailbox',
          '20261220010000_planner',
        ];
        await o.session.assertHeld();
        await o.client.query(`CREATE SCHEMA ${name}`);
        try {
          await o.client.query(`SET search_path = ${name}`);
          for (const baseline of baselines) {
            await o.client.query(readFileSync(path.join(BACKEND_ROOT, 'prisma', 'migrations', baseline, 'migration.sql'), 'utf8'));
          }
          await o.client.query(`
            INSERT INTO accounts (email) VALUES ('rows@example.invalid'), ('tombstone@example.invalid'), ('empty@example.invalid');
            INSERT INTO categories (account_id, id, name, name_key, icon, sort_key, created_at, origin_device_id, revision)
              SELECT id, 'work_tasks', 'Work', 'work', 'work', 'A', now(), gen_random_uuid(), 7 FROM accounts WHERE email = 'rows@example.invalid';
            INSERT INTO tasks (account_id, id, title, category_id, created_at, origin_device_id, revision)
              SELECT id, 't1', 'Task', 'work_tasks', now(), gen_random_uuid(), 12 FROM accounts WHERE email = 'rows@example.invalid';
            INSERT INTO tombstones (account_id, id, entity, reason, revision)
              SELECT id, 'gone', 'tasks', 'deleted', 20 FROM accounts WHERE email = 'rows@example.invalid';
            INSERT INTO tombstones (account_id, id, entity, reason, revision)
              SELECT id, 'gone', 'tasks', 'deleted', 5 FROM accounts WHERE email = 'tombstone@example.invalid';
          `);
        } finally {
          await o.client.query('RESET search_path');
        }
        const plannerRows = `SELECT row_to_json(r)::text AS j FROM ${name}.tasks r ORDER BY 1`;
        const rowsBefore = (await o.client.query(plannerRows)).rows;
        assert.equal(rowsBefore.length, 1);
        for (const baseline of baselines) {
          const resolve = await prismaAt(upgrade, ['migrate', 'resolve', '--applied', baseline]);
          assert.equal(resolve.exitCode, 0, resolve.output);
        }
        const deploy = await prismaAt(upgrade, ['migrate', 'deploy']);
        assert.equal(deploy.exitCode, 0, deploy.output);
        assert.deepEqual((await o.client.query(plannerRows)).rows, rowsBefore, 'planner rows changed');
        const sync = await o.client.query<{ email: string; last_revision: string; data_generation: number; pruned_through: string }>(
          `SELECT a.email, s.last_revision::text, s.data_generation, s.pruned_through::text FROM ${name}.accounts a
           JOIN ${name}.account_sync s ON s.account_id = a.id ORDER BY a.email`,
        );
        assert.deepEqual(sync.rows, [
          { email: 'empty@example.invalid', last_revision: '0', data_generation: 1, pruned_through: '0' },
          { email: 'rows@example.invalid', last_revision: '20', data_generation: 1, pruned_through: '0' },
          { email: 'tombstone@example.invalid', last_revision: '5', data_generation: 1, pruned_through: '0' },
        ]);
        const missing = await o.client.query(
          `SELECT 1 FROM ${name}.accounts a WHERE NOT EXISTS (SELECT 1 FROM ${name}.account_sync s WHERE s.account_id = a.id)`,
        );
        assert.equal(missing.rowCount, 0, 'an account has no account_sync row');
        assert.equal((await o.client.query(`SELECT 1 FROM ${name}.sync_processed_ops`)).rowCount, 0);
        assert.deepEqual(await migrationTable(t.url, upgrade), await migrationTable(t.url, migrated));
        assert.deepEqual(diffCatalogs(migratedCatalog, await readCatalog(t.url, upgrade), 'migrated', 'upgraded'), []);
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
          await addPlannerProperties(o, scratch);
          assert.deepEqual(diffCatalogs(migratedCatalog, await readCatalog(t.url, scratch), 'migrated', 'before mutation'), []);
          await o.session.assertHeld();
          await o.client.query(mutation.sql(`${schemaIdentifier(scratch)}.accounts`, schemaIdentifier(scratch)));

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

    test(
      'planner account isolation, collation, concurrent replacements, occurrences and scheduling',
      guarded(async () => {
        const { open } = ready();
        await open.session.assertHeld();
        assert.ok(prisma);
        await runPlannerScenarios(prisma);
        await open.session.assertHeld();
        await assertPublicEmpty(open.client);
      }),
    );

    test(
      'account operations through the Dayflow HTTP contract',
      guardedTest(async (context) => {
        const { target: t, open: o } = ready();
        await o.session.assertHeld();
        await runAuthScenarios(t.url, migrated, context, redact);
        await o.session.assertHeld();
        await runGoogleScenarios(t.url, migrated, context, redact);
        await o.session.assertHeld();
        await assertPublicEmpty(o.client);
      }),
    );

    test(
      'sync infrastructure: savepoints, error shapes, lockAccount, commitRevision and Planner.apply revisions',
      guarded(async () => {
        const { open } = ready();
        await open.session.assertHeld();
        assert.ok(prisma);
        await runSyncInfrastructureScenarios(prisma);
        await open.session.assertHeld();
        await assertPublicEmpty(open.client);
      }),
    );

    test(
      'POST /v1/sync/push through the Dayflow HTTP contract (conformance cases and coded scenarios)',
      guardedTest(async (context) => {
        const { target: t, open: o } = ready();
        await o.session.assertHeld();
        await runSyncScenarios(t.url, migrated, context, redact);
        await o.session.assertHeld();
        await assertPublicEmpty(o.client);
      }),
    );

    test(
      'sync concurrency: the account lock orders push, Planner.apply, deletion, cancellation and purge',
      guardedTest(async (context) => {
        const { target: t, open: o } = ready();
        await o.session.assertHeld();
        await runSyncConcurrencyScenarios(t.url, migrated, context, redact);
        await o.session.assertHeld();
        await assertPublicEmpty(o.client);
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
