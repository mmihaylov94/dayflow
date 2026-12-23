import { Module } from '@nestjs/common';

import { AuthModule } from '../auth/auth.module.js';
import { PlannerModule } from '../planner/planner.module.js';
import { MigrationCleanupScheduler } from './cleanup.scheduler.js';
import { MigrationCleanupService } from './cleanup.service.js';
import { MigrationController } from './migration.controller.js';
import { PlannerStatistics } from './statistics.js';
import { MigrationUploads } from './upload.service.js';

/** V3-09: migration upload (initial, merge) and account replace, with the staging cleanup job. */
@Module({
  imports: [AuthModule, PlannerModule],
  controllers: [MigrationController],
  providers: [MigrationUploads, PlannerStatistics, MigrationCleanupService, MigrationCleanupScheduler],
  exports: [MigrationCleanupService],
})
export class MigrationModule {}
