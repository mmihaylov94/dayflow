import type { IncomingMessage, ServerResponse } from 'node:http';

import type { Logger } from 'pino';
import { pinoHttp } from 'pino-http';

import { stripQuery } from './logger.js';
import { REQUEST_ID_HEADER, resolveRequestId } from './request-id.js';

/**
 * The only request headers written to the log. An allow-list, so a credential-bearing header
 * (authorization, cookie, proxy-authorization, x-api-key, ...) never reaches a log line.
 */
export const LOGGED_REQUEST_HEADERS = ['host', 'user-agent', 'content-type', 'content-length', 'accept', 'x-request-id'] as const;

function allowedHeaders(headers: Record<string, unknown> | undefined): Record<string, unknown> {
  const kept: Record<string, unknown> = {};
  for (const name of LOGGED_REQUEST_HEADERS) {
    const value = headers?.[name];
    if (value !== undefined) kept[name] = value;
  }
  return kept;
}

interface SerializedRequest {
  id?: unknown;
  method?: string;
  url?: string;
  headers?: Record<string, unknown>;
}

interface SerializedResponse {
  statusCode?: number;
  headers?: Record<string, unknown>;
}

/**
 * Request ID and access log middleware. It assigns the request ID (a well-formed incoming
 * `X-Request-Id` or a new UUID), echoes it on the response, binds it as `requestId` to every
 * request log line, and logs one line per response without bodies, query strings or request
 * headers outside {@link LOGGED_REQUEST_HEADERS}. Response headers are logged with
 * `set-cookie` redacted by the logger.
 */
export function createHttpLogger(logger: Logger) {
  return pinoHttp<IncomingMessage, ServerResponse>({
    logger,
    quietReqLogger: true,
    customAttributeKeys: { reqId: 'requestId' },
    genReqId: (request, response) => {
      const id = resolveRequestId(request.headers['x-request-id']);
      response.setHeader(REQUEST_ID_HEADER, id);
      return id;
    },
    customLogLevel: (_request, response, error) =>
      error !== undefined || response.statusCode >= 500 ? 'error' : response.statusCode >= 400 ? 'warn' : 'info',
    serializers: {
      req: (request: SerializedRequest) => ({
        method: request.method,
        url: stripQuery(request.url),
        headers: allowedHeaders(request.headers),
      }),
      res: (response: SerializedResponse) => ({ statusCode: response.statusCode, headers: response.headers }),
    },
  });
}
