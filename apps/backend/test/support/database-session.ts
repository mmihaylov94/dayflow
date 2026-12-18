// I/O around the safety layer: the dedicated lock connection (a pg.Client, C2), the Prisma CLI
// with redacted output, Prisma clients bound to a run schema (C3) and a TCP proxy that simulates
// an outage without touching the server (C10).
import { execFile } from 'node:child_process';
import { createRequire } from 'node:module';
import net from 'node:net';
import { promisify } from 'node:util';

import { PrismaPg } from '@prisma/adapter-pg';
import { Client } from 'pg';

import { PrismaClient } from '../../src/generated/prisma/client.js';
import { BACKEND_ROOT } from './app.js';
import {
  acquireIntegrationLock,
  assertPrismaTarget,
  assertPublicEmpty,
  type DatabaseTarget,
  type LockSession,
  lockTimeoutFrom,
  RUN_SCHEMA_PATTERN,
  SafetyError,
  verifyIdentity,
} from './database-target.js';

const run = promisify(execFile);
const prismaCli = createRequire(import.meta.url).resolve('prisma/build/index.js');

export interface OpenSession {
  session: LockSession;
  /** The lock connection; run guarded statements on it (it is the session's connection). */
  client: Client;
  /** Releases the lock and closes the connection. */
  close(): Promise<void>;
}

/** Connects to the target, verifies the identity with SQL and takes the cross-checkout lock. */
export async function openSession(target: DatabaseTarget): Promise<OpenSession> {
  const client = new Client({ connectionString: target.url });
  client.on('error', () => undefined);
  await client.connect();
  try {
    const token = await verifyIdentity(client);
    const session = await acquireIntegrationLock(target.mode, client, token, {
      timeoutMs: lockTimeoutFrom(),
      onWait: (message) => process.stderr.write(`${message}\n`),
      onLost: (message) => {
        process.exitCode = 1;
        process.stderr.write(`${message}\n`);
      },
    });
    return {
      session,
      client,
      close: async () => {
        try {
          await session.release();
        } finally {
          await client.end();
        }
      },
    };
  } catch (error) {
    await client.end().catch(() => undefined);
    throw error;
  }
}

export interface CommandResult {
  /** stdout and stderr, redacted. */
  output: string;
  exitCode: number;
}

export interface PrismaOptions {
  /** Check that public in dayflow_test is still empty after the command (every mode but the container-only production layout). */
  checkPublic?: boolean;
}

/**
 * Runs the Prisma CLI with DATABASE_URL set to `url` (nothing from any .env file is passed). In
 * external mode `url` must name a run schema. The lock must be held before the command and still
 * be held after it (fail closed otherwise); output is redacted before anyone sees it. Residual
 * window: a lock lost while the child process runs is noticed only when it returns.
 */
export async function prismaCommand(
  session: LockSession,
  target: DatabaseTarget,
  url: string,
  args: string[],
  options: PrismaOptions = { checkPublic: true },
): Promise<CommandResult> {
  assertPrismaTarget(target.mode, url);
  await session.assertHeld();
  const env: NodeJS.ProcessEnv = { ...process.env, DATABASE_URL: url, CHECKPOINT_DISABLE: '1' };
  delete env['TEST_DATABASE_URL'];
  let result: CommandResult;
  try {
    const { stdout, stderr } = await run(process.execPath, [prismaCli, ...args], { cwd: BACKEND_ROOT, env, maxBuffer: 16 * 1024 * 1024 });
    result = { output: target.redact(`${stdout}\n${stderr}`), exitCode: 0 };
  } catch (error) {
    const failed = error as { code?: unknown; stdout?: string; stderr?: string };
    if (typeof failed.code !== 'number') throw error;
    result = { output: target.redact(`${failed.stdout ?? ''}\n${failed.stderr ?? ''}`), exitCode: failed.code };
  }
  await session.assertHeld();
  if (options.checkPublic === true) await assertPublicEmpty(session.connection);
  return result;
}

/**
 * A Prisma client whose generated queries ({ schema }) and raw SQL (search_path) both use the run
 * schema; proof P5/P5b showed each setting alone covers only one of the two.
 */
export function createRunClient(url: string, schema: string): PrismaClient {
  if (!RUN_SCHEMA_PATTERN.test(schema)) throw new SafetyError(`"${schema}" is not a run schema.`);
  return new PrismaClient({ adapter: new PrismaPg({ connectionString: url, options: `-c search_path=${schema}` }, { schema }) });
}

export interface TcpProxy {
  readonly port: number;
  /** `url` with its host and port replaced by the proxy's. */
  through(url: string): string;
  /** The outage: destroys every proxied connection and stops listening. */
  cut(): Promise<void>;
  /** Listens again on the same port. */
  restore(): Promise<void>;
  close(): Promise<void>;
}

/**
 * A byte-for-byte TCP proxy on 127.0.0.1 to `host:port`. TLS, when used, is negotiated inside
 * the stream; a URL that verifies the host name (sslmode=verify-full) would not pass through it.
 */
export async function startTcpProxy(host: string, port: number): Promise<TcpProxy> {
  const sockets = new Set<net.Socket>();
  const server = net.createServer((downstream) => {
    const upstream = net.connect(port, host);
    sockets.add(downstream);
    sockets.add(upstream);
    const done = (): void => {
      downstream.destroy();
      upstream.destroy();
      sockets.delete(downstream);
      sockets.delete(upstream);
    };
    for (const socket of [downstream, upstream]) {
      socket.on('error', done);
      socket.on('close', done);
    }
    downstream.pipe(upstream).pipe(downstream);
  });
  const listen = (onPort: number): Promise<void> =>
    new Promise((resolve, reject) => {
      server.once('error', reject);
      server.listen(onPort, '127.0.0.1', () => {
        server.off('error', reject);
        resolve();
      });
    });
  const stop = (): Promise<void> =>
    new Promise((resolve) => {
      for (const socket of sockets) socket.destroy();
      sockets.clear();
      if (!server.listening) return resolve();
      server.close(() => resolve());
    });
  await listen(0);
  const address = server.address();
  if (address === null || typeof address === 'string') throw new Error('The proxy has no TCP address.');
  const proxyPort = address.port;
  return {
    port: proxyPort,
    through(url) {
      const rewritten = new URL(url);
      rewritten.hostname = '127.0.0.1';
      rewritten.port = String(proxyPort);
      return rewritten.toString();
    },
    cut: stop,
    restore: () => listen(proxyPort),
    close: stop,
  };
}
