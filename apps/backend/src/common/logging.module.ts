import { type DynamicModule, Global, Module } from '@nestjs/common';
import type { Logger } from 'pino';

import { LOGGER } from './logger.js';

/** Provides the root pino logger to every module. */
@Global()
@Module({})
export class LoggingModule {
  static forRoot(logger: Logger): DynamicModule {
    return {
      module: LoggingModule,
      providers: [{ provide: LOGGER, useValue: logger }],
      exports: [LOGGER],
    };
  }
}
