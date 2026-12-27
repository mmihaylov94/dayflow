// The live backend for the emulator sign-in check (V3-14). Started only by
// `node scripts/integration.ts external --suite live`; see "Live backend" in AGENTS.md.
//
// It uses the integration lifecycle (support/external-run.ts) unchanged: the URL and identity checks, the
// cross-checkout lock, one run schema in dayflow_test and the guarded drop. It is a plain program, not a
// node:test file, because the test runner ends its files on Ctrl+C before they can drop their schema.
import 'reflect-metadata';

import assert from 'node:assert/strict';
import { existsSync, rmSync } from 'node:fs';

import { createLogger } from '../../src/common/logger.js';
import { BACKEND_ROOT } from '../support/app.js';
import { createRunClient } from '../support/database-session.js';
import { LOCK_TIMEOUT_VARIABLE, requireMode, resolveExternalTarget, runSchema, TEST_DATABASE } from '../support/database-target.js';
import { createDatabaseRun } from '../support/external-run.js';
import { startBackend } from './backend.js';
import { type LiveActions, startControl } from './control.js';
import { assertPortFree, CodeFileMail, StopRequest, waitForStop } from './lifecycle.js';
import { API_PORT, CLEANUP_GRACE_MS, CODES_FILE, CONTROL_PORT, LOCK_WAIT_MS, LOOPBACK, parseMinutes, STOP_FILE } from './settings.js';

const say = (line: string): void => void process.stderr.write(`[live] ${line}\n`);
const messageOf = (error: unknown): string => (error instanceof Error ? error.message : String(error));

async function live(): Promise<void> {
  const limitAt = Date.now() + parseMinutes(process.argv.slice(2)) * 60_000;
  requireMode('external');
  // Reads and checks the configuration; an unsafe or missing one stops here, before any port or connection.
  const target = resolveExternalTarget(BACKEND_ROOT);

  const stop = new StopRequest();
  for (const signal of ['SIGINT', 'SIGTERM', 'SIGHUP', 'SIGBREAK'] as const) {
    process.on(signal, () => {
      say(stop.reason ? 'Already stopping; wait for the schema to be dropped.' : 'Stopping.');
      stop.request('interrupted');
    });
  }
  for (const event of ['uncaughtException', 'unhandledRejection'] as const) {
    process.on(event, (error: unknown) => {
      say(`Unexpected error: ${target.redact(messageOf(error))}`);
      stop.request('failure');
    });
  }
  // The last resort when a step or the cleanup hangs. The lock dies with the connection, and the
  // next run of any suite drops the schema.
  setTimeout(() => {
    say('Cleanup did not finish in time. The next integration or live run drops the leftover schema.');
    process.exit(1);
  }, limitAt - Date.now() + CLEANUP_GRACE_MS).unref();

  // Holding the control port also keeps a second live run away from this one's files.
  let actions: LiveActions | undefined;
  const control = await startControl(CONTROL_PORT, () => actions);
  const mail = new CodeFileMail(CODES_FILE);
  process.on('exit', () => mail.deleteFile());
  mail.deleteFile();
  rmSync(STOP_FILE, { force: true });

  try {
    await assertPortFree(API_PORT);
    process.env[LOCK_TIMEOUT_VARIABLE] = String(LOCK_WAIT_MS);
    const run = createDatabaseRun(async () => target);
    const schema = runSchema(run.runId, 'm');
    run.created.add(schema);
    try {
      await run.guarded(async () => {
        say(`Checking ${TEST_DATABASE} and taking the shared lock.`);
        await run.start();
        if (stop.reason) return;
        say(`Migrating the disposable schema ${schema}.`);
        const deploy = await run.prismaAt(schema, ['migrate', 'deploy']);
        assert.equal(deploy.exitCode, 0, deploy.output);
        if (stop.reason) return;

        const prisma = createRunClient(target.url, schema);
        run.onClose('disconnect Prisma', () => prisma.$disconnect());
        const [place] = await prisma.$queryRaw<{ database: string; schema: string }[]>`
          SELECT current_database()::text AS database, current_schema()::text AS schema`;
        assert.deepEqual(place, { database: TEST_DATABASE, schema }, 'the application would leave its run schema');
        const backend = await startBackend({ prisma, mail, logger: scrubbedLogger(target.redact, mail), port: API_PORT });
        run.onClose('close the application', () => backend.app.close());
        run.onClose('close the control actions', async () => void (actions = undefined));
        actions = { ...backend.actions, secondsLeft: () => Math.max(0, Math.round((limitAt - Date.now()) / 1000)) };

        say(`Backend: http://${LOOPBACK}:${API_PORT} (from the emulator http://10.0.2.2:${API_PORT}).`);
        say(`Control: http://${LOOPBACK}:${CONTROL_PORT}. Codes: ${CODES_FILE}`);
        say(`Stops at ${new Date(limitAt).toLocaleTimeString()} at the latest, on Ctrl+C, or when this file exists: ${STOP_FILE}`);
        const reason = await waitForStop({
          stop, limitAt,
          now: Date.now,
          sleep: (ms) => new Promise((resolve) => setTimeout(resolve, ms)),
          stopFileExists: () => existsSync(STOP_FILE),
          healthy: () => run.ready().open.session.assertHeld(),
        });
        assert.notEqual(reason, 'failure', 'the run failed or lost the shared lock');
        say(`Stopping (${reason}).`);
      })();
    } catch (error) {
      // Reported here, so that a failing cleanup cannot hide it.
      say(messageOf(error));
      process.exitCode = 1;
    } finally {
      await run.guarded(() => run.finish())();
      say('Cleanup finished: no schema of this run remains and the lock is released.');
    }
  } finally {
    await control.close();
    mail.deleteFile();
    rmSync(STOP_FILE, { force: true });
  }
}

/** The production logger and its redaction, minus every connection detail and the captured codes. */
function scrubbedLogger(redact: (text: string) => string, mail: CodeFileMail) {
  return createLogger('info', {
    write(line: string) {
      let text = redact(line);
      for (const code of mail.codes()) text = text.replaceAll(code, '[code]');
      process.stdout.write(text);
    },
  });
}

try {
  await live();
} catch (error) {
  // Safety, port and usage errors carry no connection detail; the rest passed the run's redactor.
  say(messageOf(error));
  process.exitCode = 1;
}
