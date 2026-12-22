// The lifecycle of one database run, shared by the integration suite (test/integration/suite.ts)
// and the push benchmark (test/benchmark/sync-push.bench.ts): open the target and the lock
// session, check that public is empty, drop leftover run schemas of interrupted runs, track the
// schemas this run creates, and on finish close everything and drop those schemas, failing closed.
// Every hook and body runs through the redacting wrapper (C1).
import assert from 'node:assert/strict';
import type { TestContext } from 'node:test';

import { type CommandResult, type OpenSession, openSession, prismaCommand } from './database-session.js';
import { assertPublicEmpty, type DatabaseTarget, dropTestSchemas, newRunId, recoverStaleSchemas, schemaUrl, withRedaction } from './database-target.js';

export interface DatabaseRun {
  /** This run's identifier, for runSchema(runId, suffix). */
  readonly runId: string;
  /** Every schema this run may create; finish() drops each that exists. */
  readonly created: Set<string>;
  redact(text: string): string;
  /** `body` wrapped for a hook or test without a context. */
  guarded(body: () => Promise<void>): () => Promise<void>;
  /** `body` wrapped for a test that needs its context. */
  guardedTest(body: (context: TestContext) => Promise<void>): (context: TestContext) => Promise<void>;
  /** The target and lock session; throws when start() has not run. */
  ready(): { target: DatabaseTarget; open: OpenSession };
  /** The Prisma CLI against one of this run's schemas. */
  prismaAt(schema: string, args: string[]): Promise<CommandResult>;
  /** Registers a resource to close in finish(), before the schemas are dropped; the last one registered closes first. */
  onClose(what: string, close: () => Promise<unknown>): void;
  /** Opens the target and the lock session, checks public and recovers stale schemas. */
  start(): Promise<void>;
  /** Closes resources, drops this run's schemas, verifies, releases the lock and stops the target; throws when any step failed. */
  finish(): Promise<void>;
}

export function createDatabaseRun(openTarget: () => Promise<DatabaseTarget>, runId: string = newRunId()): DatabaseRun {
  let target: DatabaseTarget | undefined;
  let open: OpenSession | undefined;
  const created = new Set<string>();
  const closers: { what: string; close: () => Promise<unknown> }[] = [];

  const redact = (text: string): string => (target ? target.redact(text) : text);
  const ready = (): { target: DatabaseTarget; open: OpenSession } => {
    assert.ok(target && open, 'the suite did not start');
    return { target, open };
  };

  return {
    runId,
    created,
    redact,
    guarded: (body) => () => withRedaction(redact, body),
    guardedTest: (body) => (context) => withRedaction(redact, () => body(context)),
    ready,
    prismaAt(schema, args) {
      const { target: t, open: o } = ready();
      return prismaCommand(o.session, t, schemaUrl(t.url, schema), args);
    },
    onClose(what, close) {
      closers.push({ what, close });
    },
    async start() {
      target = await openTarget();
      open = await openSession(target);
      await assertPublicEmpty(open.client);
      const { dropped, skipped } = await recoverStaleSchemas(open.session);
      if (dropped.length > 0) process.stderr.write(`Dropped ${dropped.length} leftover run schema(s) of an interrupted run.\n`);
      if (skipped.length > 0) process.stderr.write(`Preserved dft_ schema(s) that are not run schemas: ${skipped.join(', ')}.\n`);
    },
    async finish() {
      const failures: string[] = [];
      const attempt = async (what: string, body: () => Promise<unknown>): Promise<void> => {
        try {
          await body();
        } catch (error) {
          failures.push(`${what}: ${redact(error instanceof Error ? error.message : String(error))}`);
        }
      };
      for (const closer of closers.splice(0).reverse()) await attempt(closer.what, closer.close);
      const [opened, started] = [open, target];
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
    },
  };
}
