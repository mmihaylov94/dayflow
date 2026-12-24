import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { LOGGER } from '../common/logger.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';

/** The planner tables whose statistics a large import or replace changes (V3-07 F002, V3_TASKS V3-09). */
export const ANALYZED_TABLES = [
  'categories', 'goals', 'lists', 'task_series', 'series_checklist_items', 'tasks', 'task_checklist_items', 'list_items', 'tombstones',
] as const;

/**
 * The ANALYZE seam (plan §2.7): refreshes the planner statistics after a large migration commit,
 * outside the commit transaction so the account lock is not held longer and ANALYZE sees committed
 * data. Best effort: a failure is logged with the error name only and never changes the response.
 * It relies on the application role owning the tables (D-169).
 */
@Injectable()
export class PlannerStatistics {
  constructor(@Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient, @Inject(LOGGER) private readonly logger: Logger) {}

  async refresh(requestId: string): Promise<void> {
    try {
      await this.prisma.$executeRawUnsafe(`ANALYZE ${ANALYZED_TABLES.join(', ')}`);
    } catch (error) {
      this.logger.warn({ requestId, error: error instanceof Error ? error.name : 'unknown' }, 'Planner statistics refresh failed');
    }
  }
}
