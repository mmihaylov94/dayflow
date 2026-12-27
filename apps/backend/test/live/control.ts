// The control server of the live backend: a plain HTTP server on its own loopback port, for the person or
// script that drives the emulator check. It is a separate server with its own routes, so nothing here can be
// reached through the application, and it lives in test/, which the production build does not compile.
import { createServer, type IncomingMessage, type Server } from 'node:http';

import { z } from 'zod';

import type { CapturedCode } from './lifecycle.js';
import { listenError } from './lifecycle.js';
import { isPersonaEmail, LOOPBACK, PERSONAS } from './settings.js';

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
const session = z.strictObject({ email, installationId: z.uuid().optional() });
const bodies = {
  googleToken: z.strictObject({ persona: z.string().refine((name) => PERSONAS.has(name)), nonce: z.string().regex(/^[A-Za-z0-9_-]{43}$/) }),
  session,
  deletion: z.strictObject({ email }),
  code: z.strictObject({ email, purpose: z.enum(['verification', 'reset', 'deletion']).optional() }),
};

/** Names the invalid fields only, never their values. */
function parse<T>(schema: z.ZodType<T>, value: unknown): T {
  const result = schema.safeParse(value);
  if (result.success) return result.data;
  const fields = [...new Set(result.error.issues.map((issue) => String(issue.path[0] ?? 'body')))];
  throw new ControlError(400, `Invalid or unknown: ${fields.join(', ')}. Only the personas listed by GET /status are accepted.`);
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
      return { secondsLeft: actions.secondsLeft(), personas: Object.fromEntries(PERSONAS) };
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
