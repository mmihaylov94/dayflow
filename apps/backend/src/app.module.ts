import { type DynamicModule, Module } from '@nestjs/common';
import type { Logger } from 'pino';

import { AuthModule } from './auth/auth.module.js';
import { MailModule } from './mail/mail.module.js';
import { createLogger } from './common/logger.js';
import { LoggingModule } from './common/logging.module.js';
import type { AppConfig } from './config/config.js';
import { ConfigModule } from './config/config.module.js';
import { DatabaseModule } from './database/database.module.js';
import { HealthModule } from './health/health.module.js';
import { PlannerModule } from './planner/planner.module.js';
import { MigrationModule } from './migration/migration.module.js';
import { SyncModule } from './sync/sync.module.js';

/** The one backend deployable (P-57), built from an already validated configuration. */
@Module({})
export class AppModule {
  /** `logger` defaults to JSON lines on stdout at the configured level. */
  static register(config: AppConfig, logger: Logger = createLogger(config.logLevel)): DynamicModule {
    return {
      module: AppModule,
      imports: [ConfigModule.forRoot(config), LoggingModule.forRoot(logger), DatabaseModule, HealthModule, MailModule, AuthModule, PlannerModule, SyncModule, MigrationModule],
    };
  }
}
