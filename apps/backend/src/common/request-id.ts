import { randomUUID } from 'node:crypto';
import type { IncomingMessage } from 'node:http';

/** The request ID header: accepted from the client when well formed, and on every response. */
export const REQUEST_ID_HEADER = 'X-Request-Id';

const REQUEST_ID_PATTERN = /^[A-Za-z0-9._:-]{1,128}$/;

/** A well-formed incoming request ID is kept; anything else is replaced by a new UUID. */
export function resolveRequestId(incoming: string | string[] | undefined): string {
  return typeof incoming === 'string' && REQUEST_ID_PATTERN.test(incoming) ? incoming : randomUUID();
}

/** The ID assigned by the HTTP logger middleware, or a new one if the request never had one. */
export function requestIdOf(request: IncomingMessage): string {
  const id: unknown = (request as IncomingMessage & { id?: unknown }).id;
  return typeof id === 'string' ? id : randomUUID();
}
