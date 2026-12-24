import { type BeforeApplicationShutdown, Inject, Injectable, type OnApplicationBootstrap } from '@nestjs/common';
import type { Logger } from 'pino';

import { LOGGER } from '../common/logger.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { FIRST_RUN_DELAY_MS } from '../sync/retention.scheduler.js';
import { MigrationCleanupService } from './cleanup.service.js';

/**
 * Runs the migration staging cleanup as a chain of timeouts like the retention scheduler: first
 * 15 minutes after start, then every `MIGRATION_CLEANUP_INTERVAL_MINUTES` after the previous run
 * ended; 0 disables it (and `testConfig` uses 0). Runs never overlap; a failed run is logged with
 * the error class only and the chain continues.
 */
@Injectable()
export class MigrationCleanupScheduler implements OnApplicationBootstrap, BeforeApplicationShutdown {
  private handle: NodeJS.Timeout | undefined;
  private running: Promise<void> | undefined;
  private stopped = false;

  constructor(
    private readonly cleanup: MigrationCleanupService,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    @Inject(LOGGER) private readonly logger: Logger,
  ) {}

  onApplicationBootstrap(): void {
    if (this.config.migrationCleanupIntervalMinutes > 0) this.schedule(FIRST_RUN_DELAY_MS);
  }

  private schedule(ms: number): void {
    if (this.stopped) return;
    this.handle = setTimeout(() => {
      this.running = this.cleanup.run().then(() => undefined, (error: unknown) => {
        this.logger.error({ job: 'migration-cleanup', error: error instanceof Error ? error.name : 'unknown' }, 'Migration staging cleanup failed');
      }).finally(() => {
        this.running = undefined;
        this.schedule(this.config.migrationCleanupIntervalMinutes * 60_000);
      });
    }, ms);
    this.handle.unref();
  }

  async beforeApplicationShutdown(): Promise<void> {
    this.stopped = true;
    if (this.handle) clearTimeout(this.handle);
    this.cleanup.stop();
    await this.running;
  }
}
