import { RequestMethod } from '@nestjs/common';
import type { NestExpressApplication } from '@nestjs/platform-express';
import type { Logger } from 'pino';

import { createHttpLogger } from './common/http-logger.js';
import { LOGGER } from './common/logger.js';
import { PinoNestLogger } from './common/nest-logger.js';
import { notFoundFallback, ProblemFilter } from './common/problem.js';

/** The URI version prefix of every API route (P-59). */
export const API_PREFIX = 'v1';

/** The probes are infrastructure endpoints, not API resources, so they stay outside `/v1`. */
export const UNPREFIXED_ROUTES = [
  { path: 'health/live', method: RequestMethod.GET },
  { path: 'health/ready', method: RequestMethod.GET },
] as const;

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
  app.setGlobalPrefix(API_PREFIX, { exclude: [...UNPREFIXED_ROUTES] });
  app.useGlobalFilters(new ProblemFilter(logger));
  app.enableShutdownHooks();
  await app.init();
  // After every route and Nest's /v1 not-found handler: any other path is a 404 problem too.
  app.use(notFoundFallback);
}
