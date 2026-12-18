// Container mode only (CI): destructive-path negative scenarios that need objects the owner's
// databases must never hold (an arbitrary dft_ schema, another role, a schema outside the run
// naming convention). They run in a throw-away Testcontainers database, where dayflow_test is
// the image's superuser and may create roles; nothing here ever runs against the external server.
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { after, before, describe, test } from 'node:test';

import { type ContainerTarget, requireContainerTarget, startContainerTarget } from '../support/container-target.js';
import { type OpenSession, openSession } from '../support/database-session.js';
import {
  DependencyError,
  dropTestSchema,
  newRunId,
  recoverStaleSchemas,
  runSchema,
  SafetyError,
  schemaIdentifier,
  withRedaction,
} from '../support/database-target.js';

describe('cleanup guards against foreign schemas (container only)', () => {
  let target: ContainerTarget | undefined;
  let open: OpenSession | undefined;

  const redact = (text: string): string => (target ? target.redact(text) : text);
  const guarded = (body: () => Promise<void>) => () => withRedaction(redact, body);
  const ready = (): OpenSession => {
    assert.ok(target && open, 'the suite did not start');
    return open;
  };
  const exists = async (schema: string): Promise<boolean> =>
    (await ready().client.query('SELECT 1 FROM pg_namespace WHERE nspname = $1', [schema])).rows.length === 1;
  const relationExists = async (qualified: string): Promise<boolean> =>
    (await ready().client.query('SELECT to_regclass($1) IS NOT NULL AS present', [qualified])).rows[0]?.['present'] === true;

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
      await open?.close();
      await target?.close();
    }),
  );

  test(
    'recovery preserves dft_ schemas that are not run schemas, even when dayflow_test owns them',
    guarded(async () => {
      const o = ready();
      for (const schema of ['dft_backup', 'dft_manual']) {
        await o.client.query(`CREATE SCHEMA ${schema}`);
        await o.client.query(`CREATE TABLE ${schema}.keepsake (id integer)`);
      }
      const { dropped, skipped } = await recoverStaleSchemas(o.session);
      assert.deepEqual(dropped, []);
      assert.deepEqual(skipped, ['dft_backup', 'dft_manual']);
      for (const schema of ['dft_backup', 'dft_manual']) {
        assert.equal(await relationExists(`${schema}.keepsake`), true, `${schema} was touched`);
        await assert.rejects(dropTestSchema(o.session, schema), SafetyError);
      }
    }),
  );

  test(
    'a run-named schema owned by another role is refused by dropTestSchema and ignored by recovery',
    guarded(async () => {
      const o = ready();
      const foreign = runSchema(newRunId(), 'x5');
      await o.client.query('CREATE ROLE dft_other_owner NOLOGIN');
      await o.client.query(`CREATE SCHEMA ${schemaIdentifier(foreign)} AUTHORIZATION dft_other_owner`);
      await o.client.query(`CREATE TABLE ${schemaIdentifier(foreign)}.owned (id integer)`);

      const { dropped } = await recoverStaleSchemas(o.session);
      assert.ok(!dropped.includes(foreign));
      await assert.rejects(dropTestSchema(o.session, foreign), /not owned by dayflow_test/);
      assert.equal(await exists(foreign), true);
      assert.equal(await relationExists(`${foreign}.owned`), true);
    }),
  );

  test(
    'a run schema that an unrelated schema depends on is refused, and both survive',
    guarded(async () => {
      const o = ready();
      const run = runSchema(newRunId(), 'x6');
      await o.client.query(`CREATE SCHEMA ${schemaIdentifier(run)}`);
      await o.client.query(`CREATE TABLE ${schemaIdentifier(run)}.source (id integer, body text)`);
      await o.client.query('CREATE SCHEMA reporting');
      await o.client.query(`CREATE VIEW reporting.source_view AS SELECT id, body FROM ${schemaIdentifier(run)}.source`);

      await assert.rejects(dropTestSchema(o.session, run), (error: unknown) => {
        assert.ok(error instanceof DependencyError, String(error));
        assert.ok(error.objects.some((line) => line.includes('reporting.source_view')), error.message);
        return true;
      });
      assert.equal(await relationExists(`${run}.source`), true);
      assert.equal(await relationExists('reporting.source_view'), true);
      await assert.rejects(dropTestSchema(o.session, 'reporting'), SafetyError);
      assert.equal(await exists('reporting'), true);
    }),
  );
});
