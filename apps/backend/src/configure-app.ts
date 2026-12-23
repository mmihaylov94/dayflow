import type { IncomingMessage, ServerResponse } from 'node:http';
import { createRequire } from 'node:module';

import { RequestMethod } from '@nestjs/common';
import type { NestExpressApplication } from '@nestjs/platform-express';
import type { Logger } from 'pino';

import { createHttpLogger } from './common/http-logger.js';
import { APP_CONFIG, type AppConfig } from './config/config.js';
import { LOGGER } from './common/logger.js';
import { PinoNestLogger } from './common/nest-logger.js';
import { notFoundFallback, ProblemFilter } from './common/problem.js';
import { SYNC_PROTOCOL } from './sync/protocol.js';

/** The URI version prefix of every API route (P-59). */
export const API_PREFIX = 'v1';

/** The probes are infrastructure endpoints, not API resources, so they stay outside `/v1`. */
export const UNPREFIXED_ROUTES = [
  { path: 'health/live', method: RequestMethod.GET },
  { path: 'health/ready', method: RequestMethod.GET },
] as const;

/** The push body limit (V3-07 Q3). Every other route keeps the default 100 kB. */
export const SYNC_PUSH_BODY_LIMIT = '16mb';

type Next = (error?: unknown) => void;
type Middleware = (request: IncomingMessage, response: ServerResponse, next: Next) => void;

// The same body-parser Nest registers by default (Express's), loaded through
// @nestjs/platform-express so no dependency is added. Its errors (400, 413, 415) are answered
// as problems exactly like the default parser's.
const express = createRequire(createRequire(import.meta.url).resolve('@nestjs/platform-express'))('express') as {
  json(options: { limit: string }): Middleware;
  raw(options: { type: string; limit: number }): Middleware;
};

/** The migration chunk route (V3-09): `PUT /v1/migration/uploads/{uploadId}/chunks/{index}`. */
const CHUNK_PATH = /^\/v1\/migration\/uploads\/[^/]+\/chunks\/[^/]+\/?$/;

/**
 * Applies the application-wide setup and initializes the application. `main.ts` and every test
 * that starts the HTTP application call this, so tests exercise the production configuration.
 * Create the application with `bufferLogs: true` so bootstrap lines also reach the JSON logger.
 */
export async function configureApp(app: NestExpressApplication): Promise<void> {
  const logger = app.get<Logger>(LOGGER);
  app.useLogger(new PinoNestLogger(logger));
  app.disable('x-powered-by');
  // First middleware: the request ID exists before body parsing and routing.
  app.use(createHttpLogger(logger));
  // Every /v1/sync response, problems included, advertises the protocol range (V3-07).
  // V3-09: so does every /v1/migration response.
  app.use(['/v1/sync', '/v1/migration'], function syncProtocolRange(_request: IncomingMessage, response: ServerResponse, next: Next) {
    response.setHeader('Dayflow-Sync-Protocol-Min', String(SYNC_PROTOCOL.min));
    response.setHeader('Dayflow-Sync-Protocol-Max', String(SYNC_PROTOCOL.max));
    next();
  });
  // A larger JSON limit for the push route only, mounted before app.init() registers the
  // default parsers, which skip an already parsed body. The wrapper's name keeps Nest from
  // mistaking it for its own global `jsonParser`.
  const pushJson = express.json({ limit: SYNC_PUSH_BODY_LIMIT });
  app.use('/v1/sync/push', function syncPushJson(request: IncomingMessage, response: ServerResponse, next: Next) {
    pushJson(request, response, next);
  });
  // V3-09: a chunk is raw bytes up to MIGRATION_MAX_CHUNK_BYTES; a larger body is 413 before routing.
  // Created on the first chunk request: Nest's app.get ends the process for a missing provider, and
  // controller fixtures without the configuration never send a chunk.
  let chunkRaw: Middleware | undefined;
  app.use(function migrationChunkRaw(request: IncomingMessage, response: ServerResponse, next: Next) {
    if (request.method !== 'PUT' || !CHUNK_PATH.test((request.url ?? '').split('?', 1)[0] ?? '')) return next();
    chunkRaw ??= express.raw({ type: 'application/octet-stream', limit: app.get<AppConfig>(APP_CONFIG, { strict: false }).migrationMaxChunkBytes });
    chunkRaw(request, response, next);
  });
  app.setGlobalPrefix(API_PREFIX, { exclude: [...UNPREFIXED_ROUTES] });
  app.useGlobalFilters(new ProblemFilter(logger));
  app.enableShutdownHooks();
  await app.init();
  // After every route and Nest's /v1 not-found handler: any other path is a 404 problem too.
  app.use(notFoundFallback);
}
