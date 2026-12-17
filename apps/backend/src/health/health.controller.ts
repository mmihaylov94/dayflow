import { Controller, Get, HttpStatus } from '@nestjs/common';

import { ProblemException } from '../common/problem.js';
import { HealthService } from './health.service.js';

interface Health {
  status: 'ok';
}

/** Liveness and readiness probes, served outside the `/v1` prefix (contract: health tag). */
@Controller('health')
export class HealthController {
  // Injected by its class type, through the emitted decorator metadata.
  constructor(private readonly health: HealthService) {}

  @Get('live')
  live(): Health {
    return { status: 'ok' };
  }

  @Get('ready')
  async ready(): Promise<Health> {
    if (!(await this.health.isDatabaseReachable())) {
      throw new ProblemException(HttpStatus.SERVICE_UNAVAILABLE, 'not_ready', 'The database is unreachable.');
    }
    return { status: 'ok' };
  }
}
