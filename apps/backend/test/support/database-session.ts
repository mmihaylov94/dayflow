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

/**
 * Frontend protocol messages counted by the proxy since the last reset: Query (Q, simple
 * protocol), Parse (P), Execute (E) and Sync (S). Statements = Q + E; round trips = Q + S.
 * `encrypted` counts connections that negotiated TLS or GSS encryption since the proxy started;
 * their messages cannot be read, so every count is then unavailable.
 */
export interface ProtocolCounts {
  query: number;
  parse: number;
  execute: number;
  sync: number;
  encrypted: number;
}

/** Statements and round trips from proxy counts, or undefined when a connection was encrypted. */
export function statementCounts(counts: ProtocolCounts): { statements: number; roundTrips: number } | undefined {
  if (counts.encrypted > 0) return undefined;
  return { statements: counts.query + counts.execute, roundTrips: counts.query + counts.sync };
}

const SSL_REQUEST_CODE = 80877103;
const GSSENC_REQUEST_CODE = 80877104;

/**
 * Reads the frontend side of one PostgreSQL connection incrementally: first untyped startup
 * messages (SSLRequest, GSSENCRequest, StartupMessage, CancelRequest), then typed messages
 * (one type byte, an int32 length that includes itself). The backend side is read only for the
 * one-byte answer to an encryption request.
 */
export class FrontendCounter {
  private header = Buffer.alloc(0);
  private skip = 0;
  private typed = false;
  private awaiting: 'ssl' | 'gss' | undefined;
  private encrypted = false;

  constructor(private readonly counts: ProtocolCounts) {}

  /** Bytes the client sent. */
  frontend(chunk: Buffer): void {
    let offset = 0;
    while (offset < chunk.length && !this.encrypted) {
      if (this.skip > 0) {
        const taken = Math.min(this.skip, chunk.length - offset);
        this.skip -= taken;
        offset += taken;
        continue;
      }
      const need = this.typed ? 5 : 8;
      const taken = Math.min(need - this.header.length, chunk.length - offset);
      this.header = Buffer.concat([this.header, chunk.subarray(offset, offset + taken)]);
      offset += taken;
      if (this.header.length < need) return;
      if (this.typed) {
        const type = String.fromCharCode(this.header[0] ?? 0);
        const length = this.header.readInt32BE(1);
        if (type === 'Q') this.counts.query++;
        else if (type === 'P') this.counts.parse++;
        else if (type === 'E') this.counts.execute++;
        else if (type === 'S') this.counts.sync++;
        this.skip = Math.max(0, length - 4);
      } else {
        const length = this.header.readInt32BE(0);
        const code = this.header.readInt32BE(4);
        if (length === 8 && code === SSL_REQUEST_CODE) this.awaiting = 'ssl';
        else if (length === 8 && code === GSSENC_REQUEST_CODE) this.awaiting = 'gss';
        else this.typed = true;
        this.skip = Math.max(0, length - 8);
      }
      this.header = Buffer.alloc(0);
    }
  }

  /** Bytes the server sent; only the answer to an encryption request matters. */
  backend(chunk: Buffer): void {
    if (this.awaiting === undefined || chunk.length === 0) return;
    const answer = String.fromCharCode(chunk[0] ?? 0);
    if ((this.awaiting === 'ssl' && answer === 'S') || (this.awaiting === 'gss' && answer === 'G')) {
      this.encrypted = true;
      this.counts.encrypted++;
    }
    this.awaiting = undefined;
  }
}

/** Server time of one statement shape: normalised SQL text only, never parameter values. */
export interface StatementTiming {
  shape: string;
  count: number;
  totalMs: number;
}

const SHAPE_LENGTH = 160;

/**
 * The shape of a SQL text for attribution: whitespace collapsed, string and numeric literals and
 * runs of `$n` placeholders replaced, savepoint names generalised, truncated. Parameter values
 * never reach the proxy's SQL text (they travel in Bind), and literals are removed here.
 */
export function statementShape(sql: string): string {
  const shape = sql
    .replace(/'(?:[^']|'')*'/g, "'?'")
    // Qualifiers ("schema"."table"."column" → "column") and column lists, so the shape shows the predicate.
    .replace(/(?:"[A-Za-z0-9_]+"\.)+(?=")/g, '')
    .replace(/^\s*SELECT\s[\s\S]*?\sFROM\s/i, 'SELECT … FROM ')
    .replace(/^(\s*INSERT\s+INTO\s+"?[A-Za-z0-9_]+"?\s*)\([^)]*\)/i, '$1(…)')
    .replace(/\bsp_\d+\b/g, 'sp_N')
    .replace(/\$\d+(?:\s*,\s*\$\d+)+/g, '$…')
    .replace(/\b\d+\b/g, 'N')
    .replace(/\s+/g, ' ')
    .trim();
  return shape.length > SHAPE_LENGTH ? `${shape.slice(0, SHAPE_LENGTH - 1)}…` : shape;
}

/**
 * The last executed SQL text and text-format Bind parameters of a shape, kept in memory only so
 * the bench can EXPLAIN it (F002 H3); never printed or stored. `params` is undefined when any
 * parameter was sent in binary format.
 */
export interface StatementSample {
  sql: string;
  params: (string | null)[] | undefined;
}

/** Text-format parameter values of a Bind body after its portal and statement names, or undefined for binary ones. */
function bindParams(body: Buffer<ArrayBufferLike>, offset: number): (string | null)[] | undefined {
  let at = offset;
  const formatCount = body.readInt16BE(at);
  at += 2;
  const formats: number[] = [];
  for (let index = 0; index < formatCount; index++, at += 2) formats.push(body.readInt16BE(at));
  const count = body.readInt16BE(at);
  at += 2;
  const params: (string | null)[] = [];
  for (let index = 0; index < count; index++) {
    const format = formatCount === 0 ? 0 : formatCount === 1 ? formats[0] : formats[index];
    if (format !== 0) return undefined;
    const length = body.readInt32BE(at);
    at += 4;
    if (length === -1) params.push(null);
    else {
      params.push(body.toString('utf8', at, at + length));
      at += length;
    }
  }
  return params;
}

type Pending = { kind: 'execute' | 'simple'; shape: string; start: number } | { kind: 'sync' };

/**
 * Opt-in per-statement server time (F002 H3), for one connection. Reads whole typed messages on
 * both sides after startup. Extended protocol: an Execute is keyed on the SQL text of the Parse
 * of its statement name and timed from the first Parse or Bind of its round trip to its
 * CommandComplete (or EmptyQueryResponse, PortalSuspended); an Execute that never completes
 * (an error before Sync) is dropped. Simple Query: timed from Q to ReadyForQuery. Encrypted
 * connections are not read.
 */
export class StatementTimer {
  private readonly front = new MessageReader(true);
  private readonly back = new MessageReader(false);
  private readonly named = new Map<string, { shape: string; sql: string }>();
  private readonly portals = new Map<string, { shape: string; sql: string; params: (string | null)[] | undefined }>();
  private readonly queue: Pending[] = [];
  private roundStart: number | undefined;
  private encrypted = false;
  private awaiting = false;

  constructor(
    private readonly timings: Map<string, StatementTiming>,
    private readonly now: () => number = () => performance.now(),
    private readonly samples?: Map<string, StatementSample>,
  ) {}

  frontend(chunk: Buffer<ArrayBufferLike>): void {
    if (this.encrypted) return;
    for (const message of this.front.read(chunk)) {
      if (message.startup) {
        if (message.ssl) this.awaiting = true;
        continue;
      }
      const at = this.now();
      const body = message.body;
      if (message.type === 'P') {
        const name = cString(body, 0);
        const sql = cString(body, name.end).text;
        this.named.set(name.text, { shape: statementShape(sql), sql });
        this.roundStart ??= at;
      } else if (message.type === 'B') {
        const portal = cString(body, 0);
        const statement = cString(body, portal.end);
        const parsed = this.named.get(statement.text) ?? { shape: '(unknown statement)', sql: '' };
        this.portals.set(portal.text, { ...parsed, params: this.samples ? bindParams(body, statement.end) : undefined });
        this.roundStart ??= at;
      } else if (message.type === 'E') {
        const portal = this.portals.get(cString(body, 0).text);
        const shape = portal?.shape ?? '(unknown portal)';
        if (portal && this.samples) this.samples.set(shape, { sql: portal.sql, params: portal.params });
        this.queue.push({ kind: 'execute', shape, start: this.roundStart ?? at });
      } else if (message.type === 'S') {
        this.queue.push({ kind: 'sync' });
        this.roundStart = undefined;
      } else if (message.type === 'Q') {
        const sql = cString(body, 0).text;
        const shape = statementShape(sql);
        if (this.samples) this.samples.set(shape, { sql, params: [] });
        this.queue.push({ kind: 'simple', shape, start: at });
      }
    }
  }

  backend(chunk: Buffer<ArrayBufferLike>): void {
    if (this.encrypted) return;
    if (this.awaiting) {
      // The one-byte answer to SSLRequest/GSSENCRequest precedes every typed message.
      this.awaiting = false;
      const answer = String.fromCharCode(chunk[0] ?? 0);
      if (answer === 'S' || answer === 'G') {
        this.encrypted = true;
        return;
      }
      chunk = chunk.subarray(1);
    }
    for (const message of this.back.read(chunk)) {
      if (message.startup) continue;
      const at = this.now();
      if (message.type === 'C' || message.type === 'I' || message.type === 's') {
        const head = this.queue[0];
        if (head?.kind === 'execute') {
          this.queue.shift();
          this.record(head.shape, at - head.start);
        }
      } else if (message.type === 'Z') {
        // Up to and including the Sync or simple Query this ReadyForQuery answers.
        while (this.queue.length) {
          const head = this.queue.shift();
          if (head?.kind === 'sync') break;
          if (head?.kind === 'simple') {
            this.record(head.shape, at - head.start);
            break;
          }
        }
      }
    }
  }

  private record(shape: string, ms: number): void {
    const timing = this.timings.get(shape) ?? { shape, count: 0, totalMs: 0 };
    timing.count++;
    timing.totalMs += ms;
    this.timings.set(shape, timing);
  }
}

/** A NUL-terminated string at `offset`, and the offset after its terminator. */
function cString(body: Buffer<ArrayBufferLike>, offset: number): { text: string; end: number } {
  const end = body.indexOf(0, offset);
  const stop = end === -1 ? body.length : end;
  return { text: body.toString('utf8', offset, stop), end: stop + 1 };
}

/** Splits one direction of a connection into whole messages; the frontend starts untyped. */
class MessageReader {
  private buffer: Buffer<ArrayBufferLike> = Buffer.alloc(0);
  private typed: boolean;

  constructor(private readonly frontendSide: boolean) {
    this.typed = !frontendSide;
  }

  *read(chunk: Buffer<ArrayBufferLike>): Generator<{ startup: false; type: string; body: Buffer<ArrayBufferLike> } | { startup: true; ssl: boolean }> {
    this.buffer = this.buffer.length ? Buffer.concat([this.buffer, chunk]) : chunk;
    for (;;) {
      if (!this.typed) {
        if (this.buffer.length < 8) return;
        const length = this.buffer.readInt32BE(0);
        if (this.buffer.length < length) return;
        const code = this.buffer.readInt32BE(4);
        const ssl = length === 8 && (code === SSL_REQUEST_CODE || code === GSSENC_REQUEST_CODE);
        if (!ssl && this.frontendSide) this.typed = true;
        this.buffer = this.buffer.subarray(length);
        yield { startup: true, ssl };
        continue;
      }
      if (this.buffer.length < 5) return;
      const length = this.buffer.readInt32BE(1);
      if (this.buffer.length < 1 + length) return;
      const type = String.fromCharCode(this.buffer[0] ?? 0);
      const body = this.buffer.subarray(5, 1 + length);
      this.buffer = this.buffer.subarray(1 + length);
      yield { startup: false, type, body };
    }
  }
}

export interface TcpProxy {
  readonly port: number;
  /** Frontend protocol messages since the start or the last resetCounts(). */
  counts(): ProtocolCounts;
  resetCounts(): void;
  /** Server time per statement shape since the last resetTimings(); empty unless the proxy was started with `timeStatements`. */
  timings(): StatementTiming[];
  resetTimings(): void;
  /** With `captureSamples`: the last SQL and text parameters of a shape (in memory only, for EXPLAIN). */
  sample(shape: string): StatementSample | undefined;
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
export async function startTcpProxy(host: string, port: number, options: { timeStatements?: boolean; captureSamples?: boolean } = {}): Promise<TcpProxy> {
  const sockets = new Set<net.Socket>();
  const zero = (): ProtocolCounts => ({ query: 0, parse: 0, execute: 0, sync: 0, encrypted: 0 });
  const counts = zero();
  const timings = new Map<string, StatementTiming>();
  const samples = new Map<string, StatementSample>();
  const server = net.createServer((downstream) => {
    const upstream = net.connect(port, host);
    sockets.add(downstream);
    sockets.add(upstream);
    // Counting reads the same chunks the pipes forward; it never changes them.
    const counter = new FrontendCounter(counts);
    const timer = options.timeStatements ? new StatementTimer(timings, undefined, options.captureSamples ? samples : undefined) : undefined;
    downstream.on('data', (chunk: Buffer) => {
      counter.frontend(chunk);
      timer?.frontend(chunk);
    });
    upstream.on('data', (chunk: Buffer) => {
      counter.backend(chunk);
      timer?.backend(chunk);
    });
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
    counts: () => ({ ...counts }),
    resetCounts() {
      // Connections keep counting into the object they started with; reset in place. An
      // encrypted connection stays unreadable, so `encrypted` is never reset.
      Object.assign(counts, { ...zero(), encrypted: counts.encrypted });
    },
    timings: () => [...timings.values()].map((timing) => ({ ...timing })),
    resetTimings() {
      timings.clear();
      samples.clear();
    },
    sample: (shape) => samples.get(shape),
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
