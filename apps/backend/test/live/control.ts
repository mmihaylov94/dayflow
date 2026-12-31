// The control server of the live backend: a plain HTTP server on its own loopback port, for the person or
// script that drives the emulator check. It is a separate server with its own routes, so nothing here can be
// reached through the application, and it lives in test/, which the production build does not compile.
import { createServer, type IncomingMessage, type Server } from 'node:http';

import { z } from 'zod';

import type { RetentionRunResult } from '../../src/sync/retention.service.js';
import { type Failure, type LiveClock, MIGRATION_STEPS, type MigrationFailure, type MigrationStep, type PendingFaults } from './faults.js';
import type { CapturedCode } from './lifecycle.js';
import { listenError } from './lifecycle.js';
import { isPersonaEmail, LOOPBACK, PERSONAS } from './settings.js';

/** An account's sync state in numbers, without content; `entities` has every synced entity by its wire name. */
export interface AccountCounts {
  accountId: string;
  lastRevision: number;
  dataGeneration: number;
  entities: Record<string, { rows: number; tombstones: number }>;
}

type ClockReport = ReturnType<LiveClock['report']>;

/** What the routes do; the database behind it is not the control server's concern. Counts are changed rows. */
export interface LiveActions {
  secondsLeft(): number;
  latestCode(email: string): CapturedCode | undefined;
  googleToken(persona: string, nonce: string): Promise<string>;
  expireSessions(email: string, installationId?: string): Promise<number>;
  revokeSessions(email: string, installationId?: string): Promise<number>;
  /** Returns the purge instant, or undefined when there is no account that can be scheduled. */
  scheduleDeletion(email: string): Promise<string | undefined>;
  ageCode(email: string, purpose?: CapturedCode['purpose']): Promise<number>;
  clock(): ClockReport;
  /** `expire` lets live sessions and codes age with the clock; `kept` counts the ones that did not. */
  advanceClock(seconds: number, expire: boolean): Promise<ClockReport & { kept: { sessions: number; codes: number } }>;
  pending(): PendingFaults;
  /** Answers the next `count` sync requests with `failure`; 0 cancels. */
  failSync(count: number, failure: Failure): void;
  /** False when the persona has no account or the installation is not one of its devices. */
  dropPushResponse(email: string, installationId?: string): Promise<boolean>;
  /** The same two for the migration upload. */
  failMigration(count: number, failure: MigrationFailure): void;
  dropMigrationResponse(email: string, installationId?: string, step?: MigrationStep): Promise<boolean>;
  /** Returns the number of deleted accounts. */
  purge(): Promise<number>;
  retention(): Promise<RetentionRunResult>;
  /** Undefined when there is no active account. */
  raiseGeneration(email: string): Promise<{ dataGeneration: number; lastRevision: number } | undefined>;
  accountCounts(email: string): Promise<AccountCounts | undefined>;
}

/** The names a caller on this computer or in the emulator uses; anything else is a page trying to reach localhost. */
const HOSTS = new Set([LOOPBACK, 'localhost', '10.0.2.2']);
const MAX_BODY = 16 * 1024;

class ControlError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

const email = z.string().trim().toLowerCase().refine(isPersonaEmail);
const duration = z.int().min(0).max(100_000).optional();
const session = z.strictObject({ email, installationId: z.uuid().optional() });
const step = z.enum(MIGRATION_STEPS).optional();
const answers = ['busy', 'timeout', 'upgrade_required'] as const;
const failure = z.strictObject({ count: z.int().min(0).max(1000), answer: z.enum(answers), retryAfterSeconds: z.int().min(0).max(86_400).optional() });
const noRetryAfterUpgrade = ({ answer, retryAfterSeconds }: { answer: string; retryAfterSeconds?: number | undefined }) =>
  answer !== 'upgrade_required' || retryAfterSeconds === undefined;
const bodies = {
  googleToken: z.strictObject({ persona: z.string().refine((name) => PERSONAS.has(name)), nonce: z.string().regex(/^[A-Za-z0-9_-]{43}$/) }),
  session,
  deletion: z.strictObject({ email }),
  code: z.strictObject({ email, purpose: z.enum(['verification', 'reset', 'deletion']).optional() }),
  clock: z.strictObject({ days: z.int().min(0).max(3650).optional(), hours: duration, minutes: duration, seconds: duration, expire: z.boolean().default(false) })
    .transform(({ days = 0, hours = 0, minutes = 0, seconds = 0, expire }) => ({ seconds: ((days * 24 + hours) * 60 + minutes) * 60 + seconds, expire }))
    .refine(({ seconds }) => seconds > 0, { path: ['duration'] }),
  failure: failure.refine(noRetryAfterUpgrade, { path: ['retryAfterSeconds'] }),
  migrationFailure: failure.extend({ answer: z.enum([...answers, 'gateway']), step })
    .refine(noRetryAfterUpgrade, { path: ['retryAfterSeconds'] })
    .refine((input) => input.answer !== 'timeout' || input.step === undefined || input.step === 'commit', { path: ['step'] }),
  migrationDrop: session.extend({ step }),
  nothing: z.strictObject({}),
};

/** Names the invalid fields only, never their values. */
function parse<T>(schema: z.ZodType<T>, value: unknown): T {
  const result = schema.safeParse(value);
  if (result.success) return result.data;
  const fields = [...new Set(result.error.issues.map((issue) => String(issue.path[0] ?? 'body')))];
  const hint = fields.some((field) => field === 'email' || field === 'persona') ? ' Only the personas listed by GET /status are accepted.' : '';
  throw new ControlError(400, `Invalid or unknown: ${fields.join(', ')}.${hint}`);
}

async function readJson(request: IncomingMessage): Promise<unknown> {
  if (request.headers['content-type']?.split(';', 1)[0]?.trim().toLowerCase() !== 'application/json') {
    throw new ControlError(415, 'Send application/json.');
  }
  const chunks: Buffer[] = [];
  let size = 0;
  for await (const chunk of request as AsyncIterable<Buffer>) {
    size += chunk.length;
    if (size > MAX_BODY) throw new ControlError(413, 'The body is too large.');
    chunks.push(chunk);
  }
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8')) as unknown;
  } catch {
    throw new ControlError(400, 'The body is not valid JSON.');
  }
}

function changed(count: number): object {
  if (count === 0) throw new ControlError(404, 'Nothing matched, so nothing changed.');
  return { changed: count };
}

async function route(request: IncomingMessage, actions: LiveActions): Promise<object> {
  const url = new URL(request.url ?? '/', `http://${LOOPBACK}`);
  switch (`${request.method} ${url.pathname}`) {
    case 'GET /status':
      return { secondsLeft: actions.secondsLeft(), clock: actions.clock(), pending: actions.pending(), personas: Object.fromEntries(PERSONAS) };
    case 'GET /codes/latest': {
      const latest = actions.latestCode(parse(bodies.deletion, { email: url.searchParams.get('email') }).email);
      if (!latest) throw new ControlError(404, 'No message was sent to this address.');
      return latest;
    }
    case 'POST /google/token': {
      const { persona, nonce } = parse(bodies.googleToken, await readJson(request));
      return { idToken: await actions.googleToken(persona, nonce), nonce };
    }
    case 'POST /sessions/expire': {
      const input = parse(bodies.session, await readJson(request));
      return changed(await actions.expireSessions(input.email, input.installationId));
    }
    case 'POST /sessions/revoke': {
      const input = parse(bodies.session, await readJson(request));
      return changed(await actions.revokeSessions(input.email, input.installationId));
    }
    case 'POST /deletion/schedule': {
      const purgeAt = await actions.scheduleDeletion(parse(bodies.deletion, await readJson(request)).email);
      if (purgeAt === undefined) throw new ControlError(404, 'No active account has this address.');
      return { purgeAt };
    }
    case 'POST /codes/age': {
      const input = parse(bodies.code, await readJson(request));
      return changed(await actions.ageCode(input.email, input.purpose));
    }
    case 'GET /account': {
      const counts = await actions.accountCounts(parse(bodies.deletion, { email: url.searchParams.get('email') }).email);
      if (!counts) throw new ControlError(404, 'No account has this address.');
      return counts;
    }
    case 'POST /clock/advance': {
      const { seconds, expire } = parse(bodies.clock, await readJson(request));
      return actions.advanceClock(seconds, expire);
    }
    // The two jobs run whether or not they find work, so zero is an answer here, not a 404.
    case 'POST /purge/run':
      parse(bodies.nothing, await readJson(request));
      return { purged: await actions.purge() };
    case 'POST /retention/run':
      parse(bodies.nothing, await readJson(request));
      return actions.retention();
    case 'POST /generation/raise': {
      const raised = await actions.raiseGeneration(parse(bodies.deletion, await readJson(request)).email);
      if (!raised) throw new ControlError(404, 'No active account has this address.');
      return raised;
    }
    case 'POST /sync/drop-response': {
      const input = parse(bodies.session, await readJson(request));
      if (!await actions.dropPushResponse(input.email, input.installationId)) throw new ControlError(404, 'No account or device matched, so nothing changed.');
      return actions.pending();
    }
    case 'POST /sync/fail': {
      const { count, ...failure } = parse(bodies.failure, await readJson(request));
      actions.failSync(count, failure);
      return actions.pending();
    }
    case 'POST /migration/drop-response': {
      const input = parse(bodies.migrationDrop, await readJson(request));
      if (!await actions.dropMigrationResponse(input.email, input.installationId, input.step)) throw new ControlError(404, 'No account or device matched, so nothing changed.');
      return actions.pending();
    }
    case 'POST /migration/fail': {
      const { count, ...armed } = parse(bodies.migrationFailure, await readJson(request));
      actions.failMigration(count, armed);
      return actions.pending();
    }
    default:
      throw new ControlError(404, 'Unknown control route. See "Live backend" in AGENTS.md.');
  }
}

/** Refuses browsers: a page would send an Origin header, or its own host name after DNS rebinding. */
function assertLocalCaller(request: IncomingMessage): void {
  const host = (request.headers.host ?? '').replace(/:\d+$/, '').toLowerCase();
  if (!HOSTS.has(host) || request.headers.origin !== undefined) throw new ControlError(403, 'Refused.');
}

/** Listens on 127.0.0.1:`port`. `actions` returns undefined until the application is ready (503). */
export async function startControl(port: number, actions: () => LiveActions | undefined): Promise<{ server: Server; close: () => Promise<void> }> {
  const server = createServer((request, response) => {
    const answer = async (): Promise<[number, object]> => {
      assertLocalCaller(request);
      const current = actions();
      if (!current) throw new ControlError(503, 'The live backend is starting or stopping.');
      return [200, await route(request, current)];
    };
    void answer()
      // Any other error may quote a query or a value: answer with a fixed text.
      .catch((error: unknown): [number, object] =>
        error instanceof ControlError ? [error.status, { error: error.message }] : [500, { error: 'The action failed.' }])
      .then(([status, body]) => {
        response.writeHead(status, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', Connection: 'close' });
        response.end(`${JSON.stringify(body)}\n`);
      });
  });
  await new Promise<void>((resolve, reject) => {
    server.once('error', (error) => reject(listenError(error, port) as Error));
    server.listen(port, LOOPBACK, resolve);
  });
  return {
    server,
    close: () => new Promise((resolve) => {
      server.close(() => resolve());
      server.closeAllConnections();
    }),
  };
}
