import { type DynamicModule, Global, Module } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { APP_CONFIG, type AppConfig } from './config.js';

/** Provides the configuration validated by `loadConfig` to every module. */
@Global()
@Module({})
export class ConfigModule {
  static forRoot(config: AppConfig): DynamicModule {
    return {
      module: ConfigModule,
      providers: [Clock, { provide: APP_CONFIG, useValue: config }],
      exports: [APP_CONFIG, Clock],
    };
  }
}
