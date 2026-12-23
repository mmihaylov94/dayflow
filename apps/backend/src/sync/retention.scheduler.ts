import { type BeforeApplicationShutdown, Inject, Injectable, type OnApplicationBootstrap, Optional } from '@nestjs/common';
import type { Logger } from 'pino';

import { LOGGER } from '../common/logger.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { RetentionService } from './retention.service.js';

/** The timer functions the scheduler uses; tests inject fakes. */
export interface RetentionTimers {
  setTimeout(callback: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
}

/** Optional provider token for {@link RetentionTimers}; the global timers by default. */
export const RETENTION_TIMERS = Symbol('RetentionTimers');

/** The first run starts this long after the application (choice 15). */
export const FIRST_RUN_DELAY_MS = 15 * 60_000;

const MINUTE = 60_000;

const SYSTEM_TIMERS: RetentionTimers = {
  setTimeout(callback, ms) {
    const handle = setTimeout(callback, ms);
    // Never keeps the process alive.
    handle.unref();
    return handle;
  },
  clearTimeout(handle) {
    clearTimeout(handle as NodeJS.Timeout);
  },
};

/** The parts of {@link RetentionService} the scheduler calls. */
export type RetentionRunner = Pick<RetentionService, 'run' | 'stop'>;

/**
 * Runs the retention job (V3-08 plan §4 "Schedule") as a chain of timeouts, so runs never overlap:
 * the first {@link FIRST_RUN_DELAY_MS} after start, then every `SYNC_RETENTION_INTERVAL_MINUTES`
 * after the previous run ended. 0 disables it. A failed run is logged without identifiers and the
 * chain continues. Shutdown stops the chain, asks the running pass to stop after its current chunk
 * and waits for it. Several instances need no coordination: every change is made under the account
 * lock and is idempotent.
 */
@Injectable()
export class RetentionScheduler implements OnApplicationBootstrap, BeforeApplicationShutdown {
  private handle: unknown;
  private running: Promise<void> | undefined;
  private stopped = false;
  private readonly timers: RetentionTimers;

  constructor(
    @Inject(RetentionService) private readonly retention: RetentionRunner,
    @Inject(APP_CONFIG) private readonly config: Pick<AppConfig, 'syncRetentionIntervalMinutes'>,
    @Inject(LOGGER) private readonly logger: Logger,
    @Optional() @Inject(RETENTION_TIMERS) timers?: RetentionTimers,
  ) {
    this.timers = timers ?? SYSTEM_TIMERS;
  }

  onApplicationBootstrap(): void {
    this.start();
  }

  /**
   * Before shutdown, not on it: Nest calls every `beforeApplicationShutdown` before any
   * `onApplicationShutdown`, so a running pass finishes its chunk while the Prisma client is still
   * connected (DatabaseModule disconnects it in `onApplicationShutdown`).
   */
  async beforeApplicationShutdown(): Promise<void> {
    await this.stop();
  }

  /** Schedules the first run unless the interval is 0 or the scheduler already started or stopped. */
  start(): void {
    if (this.stopped || this.handle !== undefined || this.config.syncRetentionIntervalMinutes === 0) return;
    this.schedule(FIRST_RUN_DELAY_MS);
  }

  /** Cancels the next run and waits for a running one, which stops after its current chunk. Idempotent. */
  async stop(): Promise<void> {
    this.stopped = true;
    if (this.handle !== undefined) this.timers.clearTimeout(this.handle);
    this.handle = undefined;
    if (this.running) {
      this.retention.stop();
      await this.running;
    }
  }

  private schedule(ms: number): void {
    this.handle = this.timers.setTimeout(() => {
      this.handle = undefined;
      this.running = this.tick().finally(() => {
        this.running = undefined;
      });
    }, ms);
  }

  private async tick(): Promise<void> {
    if (this.stopped) return;
    try {
      await this.retention.run();
    } catch (error) {
      // Only the error's class name: never an identifier, SQL text or value.
      this.logger.error({ error: error instanceof Error ? error.name : 'unknown' }, 'Sync retention run failed');
    }
    if (!this.stopped) this.schedule(this.config.syncRetentionIntervalMinutes * MINUTE);
  }
}
