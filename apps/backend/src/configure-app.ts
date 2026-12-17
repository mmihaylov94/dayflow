import { type INestApplication, RequestMethod } from '@nestjs/common';
import { HttpAdapterHost } from '@nestjs/core';

import { ProblemFilter } from './common/problem.js';

/** The URI version prefix of every API route (P-59). */
export const API_PREFIX = 'v1';

/**
 * Applies the application-wide setup. `main.ts` and every test that starts the HTTP application
 * call this, so tests exercise the production configuration.
 */
export function configureApp(app: INestApplication): void {
  // The probes are infrastructure endpoints, not API resources, so they stay outside /v1.
  app.setGlobalPrefix(API_PREFIX, {
    exclude: [
      { path: 'health/live', method: RequestMethod.GET },
      { path: 'health/ready', method: RequestMethod.GET },
    ],
  });
  app.useGlobalFilters(new ProblemFilter(app.get(HttpAdapterHost)));
  app.enableShutdownHooks();
}
