import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { LOGGER } from '../common/logger.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';

@Injectable()
export class HealthService {
  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    @Inject(LOGGER) private readonly logger: Logger,
  ) {}

  /** Runs `SELECT 1`; false when it fails or takes longer than READINESS_TIMEOUT_MS. */
  async isDatabaseReachable(): Promise<boolean> {
    let timer: NodeJS.Timeout | undefined;
    const timeout = new Promise<string>((resolve) => {
      timer = setTimeout(() => resolve('timeout'), this.config.readinessTimeoutMs);
    });
    const query = this.prisma.$queryRaw`SELECT 1`.then(
      () => undefined,
      (error: unknown) => (error instanceof Error ? error.name : 'error'),
    );
    try {
      const failure = await Promise.race([query, timeout]);
      if (failure === undefined) return true;
      // Only the failure kind is logged: the error text can name the database host.
      this.logger.warn({ reason: failure }, 'Readiness check failed: the database is unreachable.');
      return false;
    } finally {
      clearTimeout(timer);
    }
  }
}
