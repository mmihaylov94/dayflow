import { Module } from '@nestjs/common';

import { AuthModule } from '../auth/auth.module.js';
import { PlannerModule } from '../planner/planner.module.js';
import { ChangesService } from './changes.service.js';
import { PushService } from './push.service.js';
import { SyncReads } from './read-context.js';
import { RetentionScheduler } from './retention.scheduler.js';
import { RetentionService } from './retention.service.js';
import { SnapshotService } from './snapshot.service.js';
import { SyncController } from './sync.controller.js';

/**
 * POST /v1/sync/push (V3-07); GET /v1/sync/changes, GET /v1/sync/snapshot and the retention job
 * (V3-08). Migration upload and account replace belong to V3-09.
 */
@Module({
  imports: [AuthModule, PlannerModule],
  controllers: [SyncController],
  providers: [PushService, SyncReads, ChangesService, SnapshotService, RetentionService, RetentionScheduler],
  exports: [RetentionService],
})
export class SyncModule {}
