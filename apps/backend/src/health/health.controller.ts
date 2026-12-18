import { Controller, Get } from '@nestjs/common';

import { ProblemException } from '../common/problem.js';
import { HealthService } from './health.service.js';

interface Health {
  status: 'ok';
}

/** Liveness and readiness probes, served outside the `/v1` prefix (contract tag `health`). */
@Controller('health')
export class HealthController {
  // Injected by its class type, through the emitted decorator metadata.
  constructor(private readonly health: HealthService) {}

  /** The process runs; checks no dependency. */
  @Get('live')
  live(): Health {
    return { status: 'ok' };
  }

  /** The database answers `SELECT 1` within READINESS_TIMEOUT_MS; otherwise 503 `not_ready`. */
  @Get('ready')
  async ready(): Promise<Health> {
    if (!(await this.health.isDatabaseReachable())) {
      throw new ProblemException('not_ready', 'The database is unreachable.');
    }
    return { status: 'ok' };
  }
}
