import { Module } from '@nestjs/common';

import { AuthModule } from '../auth/auth.module.js';
import { PlannerModule } from '../planner/planner.module.js';
import { PushService } from './push.service.js';
import { SyncController } from './sync.controller.js';

/** POST /v1/sync/push (V3-07). Pull, snapshot and upload belong to later tasks. */
@Module({
  imports: [AuthModule, PlannerModule],
  controllers: [SyncController],
  providers: [PushService],
})
export class SyncModule {}
