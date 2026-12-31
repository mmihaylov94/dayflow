// Starts the HTTP application for tests exactly as main.ts does (configureApp), on a free port.
import 'reflect-metadata';

import path from 'node:path';

import type { DynamicModule, Type } from '@nestjs/common';
import { NestFactory } from '@nestjs/core';
import type { NestExpressApplication } from '@nestjs/platform-express';
import type { Logger } from 'pino';

import { createLogger } from '../../src/common/logger.js';
import type { AppConfig } from '../../src/config/config.js';
import { configureApp } from '../../src/configure-app.js';
import { DEFAULT_MAX_BATCH_WORK } from '../../src/sync/protocol.js';

/** The backend package root (tests run from dist-test/test/<kind>/). */
export const BACKEND_ROOT = path.resolve(import.meta.dirname, '..', '..', '..');

/** Nothing listens on port 1, so the database is unreachable and the app still starts. */
export const UNREACHABLE_DATABASE_URL = 'postgresql://dayflow:not-a-secret@127.0.0.1:1/dayflow';

export function testConfig(overrides: Partial<AppConfig> = {}): AppConfig {
  return {
    databaseUrl: UNREACHABLE_DATABASE_URL,
    authSecret: 'b'.repeat(64),
    registrationEmails: ['invitee@example.invalid'],
    smtp: { host: '127.0.0.1', port: 1, security: 'plain', from: 'test@example.invalid' },
    host: '127.0.0.1',
    port: 0,
    trustedProxyAddresses: [],
    logLevel: 'info',
    readinessTimeoutMs: 1000,
    syncRetentionDays: 180,
    syncTransactionTimeoutMs: 60_000,
    // The production budget (F4); a test that needs more sets it explicitly.
    syncMaxBatchWork: DEFAULT_MAX_BATCH_WORK,
    // Every test app cross-checks the sync after-images against a database re-read (F002 P1).
    syncCheckAfterImages: true,
    // syncMaxChanges and syncMaxGroupChanges stay unset: the production MAX_CHANGES and
    // MAX_GROUP_CHANGES (D-173). A test lowers or lifts them through `overrides`.
    // V3-08: no retention timer in tests; a test runs RetentionService.run itself.
    syncRetentionIntervalMinutes: 0,
    // V3-09: the production limits, and no cleanup timer; a test runs MigrationCleanupService.run itself.
    migrationMaxUploadBytes: 33_554_432,
    migrationMaxChunkBytes: 4_194_304,
    migrationCommitTimeoutMs: 300_000,
    migrationCleanupIntervalMinutes: 0,
    ...overrides,
  };
}

export interface MemoryLogger {
  logger: Logger;
  /** Every line written so far, parsed. */
  lines(): Record<string, unknown>[];
  /** Every line written so far, as written. */
  text(): string;
}

/** A logger with the production configuration that writes into memory. */
export function memoryLogger(level: AppConfig['logLevel'] = 'trace'): MemoryLogger {
  const written: string[] = [];
  const logger = createLogger(level, { write: (line: string) => void written.push(line) });
  return {
    logger,
    lines: () => written.join('').split('\n').filter((line) => line !== '').map((line) => JSON.parse(line) as Record<string, unknown>),
    text: () => written.join(''),
  };
}

export interface RunningApp {
  app: NestExpressApplication;
  baseUrl: string;
  close(): Promise<void>;
}

/** Creates, configures and starts `module` on 127.0.0.1 with an ephemeral port. */
export async function startApp(module: DynamicModule | Type): Promise<RunningApp> {
  const app = await NestFactory.create<NestExpressApplication>(module, { bufferLogs: true });
  await configureApp(app);
  await app.listen(0, '127.0.0.1');
  const baseUrl = (await app.getUrl()).replace('[::1]', '127.0.0.1');
  return { app, baseUrl, close: () => app.close() };
}
