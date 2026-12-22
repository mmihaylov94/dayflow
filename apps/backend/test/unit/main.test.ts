// The compiled entry point: fail fast on bad configuration (AC-BE4) and graceful shutdown, and the
// body limits configureApp applies (V3-07: 16 MiB on the push route only).
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import path from 'node:path';
import { test } from 'node:test';

import { AppModule } from '../../src/app.module.js';
import { BACKEND_ROOT, memoryLogger, startApp, testConfig, UNREACHABLE_DATABASE_URL } from '../support/app.js';

const MAIN = path.join(BACKEND_ROOT, 'dist', 'main.js');

interface Exit {
  code: number | null;
  signal: NodeJS.Signals | null;
  stdout: string;
  stderr: string;
}

/** Runs dist/main.js with only `env` (plus what Windows needs to start a process). */
function runMain(env: Record<string, string>, onStdout?: (text: string, kill: () => void) => void): Promise<Exit> {
  const base: Record<string, string> = {
    AUTH_SECRET: 'b'.repeat(64), REGISTRATION_EMAILS: 'invitee@example.invalid',
    SMTP_HOST: 'localhost', SMTP_FROM: 'test@example.invalid',
  };
  for (const name of ['SystemRoot', 'SYSTEMROOT', 'PATH']) {
    const value = process.env[name];
    if (value !== undefined) base[name] = value;
  }
  return new Promise((resolve, reject) => {
    const child = spawn(process.execPath, [MAIN], { cwd: BACKEND_ROOT, env: { ...base, ...env } });
    let stdout = '';
    let stderr = '';
    const timer = setTimeout(() => child.kill('SIGKILL'), 20_000);
    child.stdout.setEncoding('utf8').on('data', (chunk: string) => {
      stdout += chunk;
      onStdout?.(stdout, () => child.kill('SIGTERM'));
    });
    child.stderr.setEncoding('utf8').on('data', (chunk: string) => (stderr += chunk));
    child.on('error', reject);
    child.on('exit', (code, signal) => {
      clearTimeout(timer);
      resolve({ code, signal, stdout, stderr });
    });
  });
}

test('invalid configuration stops the process and names the variables, never their values', async () => {
  const result = await runMain({ DATABASE_URL: 'mysql://root:hunter2@db/x', PORT: '70000', LOG_LEVEL: 'loud' });
  assert.equal(result.code, 1);
  const output = result.stdout + result.stderr;
  for (const name of ['DATABASE_URL', 'PORT', 'LOG_LEVEL']) assert.ok(output.includes(name), `${name} is not named`);
  for (const value of ['hunter2', 'mysql', '70000', 'loud']) assert.ok(!output.includes(value), `${value} is leaked`);
});

test('a missing DATABASE_URL stops the process', async () => {
  const result = await runMain({});
  assert.equal(result.code, 1);
  assert.match(result.stderr, /DATABASE_URL/);
});

// Nest's shutdown hook closes the application (and disconnects Prisma) and then re-sends the
// signal to the process, so the process ends by SIGTERM (exit status 143 in a shell); an exit
// code of 0 is accepted too. POSIX signals cannot be delivered this way on Windows.
test('SIGTERM shuts the application down gracefully', { skip: process.platform === 'win32' }, async () => {
  let sent = false;
  const result = await runMain({ DATABASE_URL: UNREACHABLE_DATABASE_URL, PORT: '0', LOG_LEVEL: 'info' }, (stdout, kill) => {
    if (!sent && stdout.includes('"msg":"Backend listening"')) {
      sent = true;
      kill();
    }
  });
  assert.ok(sent, `the backend did not start: ${result.stderr}`);
  assert.ok(result.code === 0 || result.signal === 'SIGTERM', `exit code ${result.code}, signal ${result.signal}`);
  assert.equal(result.stderr, '');
});

test('the push route accepts bodies up to 16 MiB; every other route keeps 100 kB', async () => {
  const running = await startApp(AppModule.register(testConfig(), memoryLogger().logger));
  try {
    const post = (path: string, body: string, protocol = '0') => fetch(`${running.baseUrl}${path}`, {
      method: 'POST', headers: { 'content-type': 'application/json', 'dayflow-sync-protocol': protocol }, body,
    });
    const padded = (bytes: number) => JSON.stringify({ padding: 'x'.repeat(bytes) });
    // Parsed, so the protocol check answers (426 needs no database).
    const large = await post('/v1/sync/push', padded(1024 * 1024));
    assert.equal(large.status, 426);
    assert.equal(large.headers.get('dayflow-sync-protocol-min'), '1');
    assert.equal(large.headers.get('dayflow-sync-protocol-max'), '1');
    await large.text();
    const tooLarge = await post('/v1/sync/push', padded(16 * 1024 * 1024 + 1));
    assert.equal(tooLarge.status, 413);
    assert.equal(tooLarge.headers.get('content-type'), 'application/problem+json; charset=utf-8');
    assert.equal(tooLarge.headers.get('dayflow-sync-protocol-max'), '1');
    assert.equal(((await tooLarge.json()) as { code?: string }).code, 'payload_too_large');
    const malformed = await post('/v1/sync/push', '{bad');
    assert.equal(malformed.status, 400);
    assert.equal(malformed.headers.get('dayflow-sync-protocol-min'), '1');
    await malformed.text();
    const auth = await post('/v1/auth/register', padded(200 * 1024));
    assert.equal(auth.status, 413);
    assert.equal(auth.headers.get('dayflow-sync-protocol-min'), null);
    await auth.text();
  } finally {
    await running.close();
  }
});
