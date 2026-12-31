// Configuration from environment variables, validated once at startup (P-61). An invalid or
// missing value stops the process; errors name the variable, never its value (AC-BE4).
import { z } from 'zod';

export const LOG_LEVELS = ['fatal', 'error', 'warn', 'info', 'debug', 'trace', 'silent'] as const;
export type LogLevel = (typeof LOG_LEVELS)[number];

export interface AppConfig {
  /** PostgreSQL connection URL for the Prisma adapter. Never logged. */
  readonly databaseUrl: string;
  readonly authSecret: string;
  /** Only the Web OAuth audience. Omit to keep Google authentication disabled. */
  readonly googleWebClientId?: string;
  readonly registrationEmails: readonly string[];
  readonly smtp: {
    host: string;
    port: number;
    security: 'plain' | 'starttls' | 'tls';
    from: string;
    auth?: { user: string; pass: string };
  };
  readonly host: string;
  readonly port: number;
  /**
   * V3-18: literal addresses of the reverse proxies whose last `X-Forwarded-For` entry is the
   * client address of the rate limits. Empty (the default) ignores the header.
   */
  readonly trustedProxyAddresses: readonly string[];
  readonly logLevel: LogLevel;
  /** The longest a readiness probe (and a new pool connection) waits for the database. */
  readonly readinessTimeoutMs: number;
  /** Retention of tombstones and processed sync batches, in days (P-83; 180 in production). */
  readonly syncRetentionDays: number;
  /** The push transaction's timeout in milliseconds (V3-07 F002; 60000 in production). */
  readonly syncTransactionTimeoutMs: number;
  /**
   * The work budget of one push batch: a fixed cost per change plus the rows each change loads
   * and writes (V3-07 F002, plan 028 §A3). Nothing is refused before MIN_MAX_CHANGES (400)
   * changes have been evaluated (D-173).
   */
  readonly syncMaxBatchWork: number;
  /**
   * Test mode only, never read from the environment (V3-07 F002 P1): re-read every sync write and
   * fail the push unless the after-images equal the database.
   */
  readonly syncCheckAfterImages?: boolean;
  /**
   * Test only, never read from the environment (V3-07 F002 D-173): changes per push batch, counting
   * group members. Unset means `MAX_CHANGES`. The benchmark raises it to measure beyond the limit.
   */
  readonly syncMaxChanges?: number;
  /**
   * Test only, never read from the environment (V3-07 F002 D-173): members of one group. Unset means
   * `MAX_GROUP_CHANGES`. Fixtures lower it to reach the per-group `too_large` rejection.
   */
  readonly syncMaxGroupChanges?: number;
  /**
   * Minutes between runs of the sync retention job (V3-08); 0 disables the scheduler. The first
   * run starts 15 minutes after the application starts. Default 1440 (daily).
   */
  readonly syncRetentionIntervalMinutes: number;
  /**
   * Test only, never read from the environment (V3-08): items per retention transaction. Unset
   * means `RETENTION_CHUNK` (1000). Tests lower it to cover chunking.
   */
  readonly syncRetentionChunk?: number;
  /**
   * Test only, never read from the environment (V3-08): the retention job's lock wait per account in
   * milliseconds. Unset means `RETENTION_LOCK_TIMEOUT_MS` (1000); a busy account is skipped.
   */
  readonly syncRetentionLockTimeoutMs?: number;
  /** V3-09: the largest declared `totalBytes` of a migration upload document. Default 32 MiB. */
  readonly migrationMaxUploadBytes: number;
  /** V3-09: the raw body limit of one migration upload chunk. Default 4 MiB. */
  readonly migrationMaxChunkBytes: number;
  /** V3-09: the migration commit transaction's timeout in milliseconds. Default 300000 (5 min). */
  readonly migrationCommitTimeoutMs: number;
  /** V3-09: minutes between runs of the migration staging cleanup job; 0 disables it. Default 60. */
  readonly migrationCleanupIntervalMinutes: number;
  /**
   * Test only, never read from the environment (V3-09): rows or IDs per statement of the initial
   * and replace writes. Unset means `MIGRATION_WRITE_CHUNK` (1000). Tests lower it to 2.
   */
  readonly migrationWriteChunk?: number;
  /**
   * Test only, never read from the environment (V3-09): the cleanup job's lock wait per account in
   * milliseconds. Unset means 1000; a busy account is skipped.
   */
  readonly migrationCleanupLockTimeoutMs?: number;
  /**
   * Test only, never read from the environment (V3-09 A14): rows a commit must write before ANALYZE
   * runs. Unset means `ANALYZE_THRESHOLD` (1000).
   */
  readonly migrationAnalyzeThreshold?: number;
}

/** Injection token for the validated {@link AppConfig}. */
export const APP_CONFIG = Symbol('AppConfig');

/** Defaults for the optional variables. DATABASE_URL has none. */
export const CONFIG_DEFAULTS = {
  HOST: '127.0.0.1',
  PORT: '3000',
  /** V3-18: no trusted proxy; the rate limits use the socket address. */
  TRUSTED_PROXY_ADDRESSES: '',
  LOG_LEVEL: 'info',
  READINESS_TIMEOUT_MS: '2000',
  SYNC_RETENTION_DAYS: '180',
  SYNC_TRANSACTION_TIMEOUT_MS: '60000',
  /** D-173: 400 changes × 100 units; equals DEFAULT_MAX_BATCH_WORK in src/sync/protocol.ts. */
  SYNC_MAX_BATCH_WORK: '40000',
  /** V3-08: the retention job runs daily; 0 disables it. */
  SYNC_RETENTION_INTERVAL_MINUTES: '1440',
  /** V3-09: 32 MiB, the 20 MiB backup maximum plus headroom for wire key names. */
  MIGRATION_MAX_UPLOAD_BYTES: '33554432',
  /** V3-09: 4 MiB per chunk, below the 16 MiB push body limit. */
  MIGRATION_MAX_CHUNK_BYTES: '4194304',
  /** V3-09: 5 minutes; chosen, not measured. */
  MIGRATION_COMMIT_TIMEOUT_MS: '300000',
  /** V3-09: the staging cleanup job runs hourly; 0 disables it. */
  MIGRATION_CLEANUP_INTERVAL_MINUTES: '60',
} as const;

export class ConfigError extends Error {
  readonly variables: readonly string[];

  constructor(variables: readonly string[]) {
    super(`Invalid or missing environment variables: ${variables.join(', ')}.`);
    this.name = 'ConfigError';
    this.variables = variables;
  }
}

function isPostgresUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return (url.protocol === 'postgres:' || url.protocol === 'postgresql:') && url.hostname !== '';
  } catch {
    return false;
  }
}

const integer = (min: number, max: number) =>
  z
    .string()
    .regex(/^\d{1,9}$/)
    .transform(Number)
    .pipe(z.number().int().min(min).max(max));

const addresses = z.string().transform((list) =>
  [...new Set(list.split(',').map((email) => email.trim().toLowerCase()))],
).pipe(z.array(z.email().max(254)).min(1));

/** At most 4 literal addresses, no networks; an empty value means no trusted proxy (V3-18). */
const proxies = z.string().transform((list) =>
  list.trim() === '' ? [] : list.split(',').map((address) => address.trim()),
).pipe(z.array(z.union([z.ipv4(), z.ipv6()])).max(4));

const schema = z.object({
  DATABASE_URL: z.string().refine(isPostgresUrl),
  HOST: z.string().regex(/^\S+$/),
  PORT: integer(0, 65535),
  TRUSTED_PROXY_ADDRESSES: proxies,
  LOG_LEVEL: z.enum(LOG_LEVELS),
  READINESS_TIMEOUT_MS: integer(1, 60000),
  SYNC_RETENTION_DAYS: integer(1, 3650),
  // At most 60 s, the measured basis of the push limits; raising the cap needs a new measurement and decision (D-173).
  SYNC_TRANSACTION_TIMEOUT_MS: integer(1000, 60000),
  SYNC_MAX_BATCH_WORK: integer(1, 999999999),
  // At most one week between retention runs; 0 disables the scheduler (V3-08).
  SYNC_RETENTION_INTERVAL_MINUTES: integer(0, 10080),
  // V3-09: 1 MiB to 256 MiB, 64 KiB to 16 MiB, 1 s to 15 min, and at most one week between cleanups.
  MIGRATION_MAX_UPLOAD_BYTES: integer(1_048_576, 268_435_456),
  MIGRATION_MAX_CHUNK_BYTES: integer(65_536, 16_777_216),
  MIGRATION_COMMIT_TIMEOUT_MS: integer(1000, 900_000),
  MIGRATION_CLEANUP_INTERVAL_MINUTES: integer(0, 10080),
  AUTH_SECRET: z.string().regex(/^[a-f0-9]{64}$/i),
  REGISTRATION_EMAILS: addresses,
  GOOGLE_WEB_CLIENT_ID: z.string().max(255).regex(/^\d+(?:-[a-zA-Z0-9_-]+)?\.apps\.googleusercontent\.com$/).optional(),
  SMTP_HOST: z.union([z.hostname(), z.ipv4(), z.ipv6()]),
  SMTP_PORT: integer(1, 65535),
  SMTP_SECURITY: z.enum(['plain', 'starttls', 'tls']),
  SMTP_FROM: z.email().max(254),
  SMTP_USER: z.string().trim().min(1).optional(),
  SMTP_PASSWORD: z.string().min(1).optional(),
}).superRefine((value, context) => {
  for (const name of ['SMTP_USER', 'SMTP_PASSWORD'] as const) {
    if ((value.SMTP_USER !== undefined || value.SMTP_PASSWORD !== undefined) && value[name] === undefined) {
      context.addIssue({ code: 'custom', path: [name], message: 'Required for SMTP authentication' });
    }
  }
  if (value.SMTP_USER && value.SMTP_SECURITY === 'plain') {
    context.addIssue({ code: 'custom', path: ['SMTP_SECURITY'], message: 'SMTP authentication requires TLS' });
  }
});

/** Validates `env`; throws a {@link ConfigError} listing every invalid variable name. */
export function loadConfig(env: Readonly<Record<string, string | undefined>>): AppConfig {
  const input = {
    DATABASE_URL: env['DATABASE_URL'],
    AUTH_SECRET: env['AUTH_SECRET'],
    REGISTRATION_EMAILS: env['REGISTRATION_EMAILS'],
    GOOGLE_WEB_CLIENT_ID: env['GOOGLE_WEB_CLIENT_ID'],
    SMTP_HOST: env['SMTP_HOST'],
    SMTP_PORT: env['SMTP_PORT'] ?? '1025',
    SMTP_SECURITY: env['SMTP_SECURITY'] ?? 'starttls',
    SMTP_FROM: env['SMTP_FROM'],
    SMTP_USER: env['SMTP_USER'],
    SMTP_PASSWORD: env['SMTP_PASSWORD'],
    HOST: env['HOST'] ?? CONFIG_DEFAULTS.HOST,
    PORT: env['PORT'] ?? CONFIG_DEFAULTS.PORT,
    TRUSTED_PROXY_ADDRESSES: env['TRUSTED_PROXY_ADDRESSES'] ?? CONFIG_DEFAULTS.TRUSTED_PROXY_ADDRESSES,
    LOG_LEVEL: env['LOG_LEVEL'] ?? CONFIG_DEFAULTS.LOG_LEVEL,
    READINESS_TIMEOUT_MS: env['READINESS_TIMEOUT_MS'] ?? CONFIG_DEFAULTS.READINESS_TIMEOUT_MS,
    SYNC_RETENTION_DAYS: env['SYNC_RETENTION_DAYS'] ?? CONFIG_DEFAULTS.SYNC_RETENTION_DAYS,
    SYNC_TRANSACTION_TIMEOUT_MS: env['SYNC_TRANSACTION_TIMEOUT_MS'] ?? CONFIG_DEFAULTS.SYNC_TRANSACTION_TIMEOUT_MS,
    SYNC_MAX_BATCH_WORK: env['SYNC_MAX_BATCH_WORK'] ?? CONFIG_DEFAULTS.SYNC_MAX_BATCH_WORK,
    SYNC_RETENTION_INTERVAL_MINUTES: env['SYNC_RETENTION_INTERVAL_MINUTES'] ?? CONFIG_DEFAULTS.SYNC_RETENTION_INTERVAL_MINUTES,
    MIGRATION_MAX_UPLOAD_BYTES: env['MIGRATION_MAX_UPLOAD_BYTES'] ?? CONFIG_DEFAULTS.MIGRATION_MAX_UPLOAD_BYTES,
    MIGRATION_MAX_CHUNK_BYTES: env['MIGRATION_MAX_CHUNK_BYTES'] ?? CONFIG_DEFAULTS.MIGRATION_MAX_CHUNK_BYTES,
    MIGRATION_COMMIT_TIMEOUT_MS: env['MIGRATION_COMMIT_TIMEOUT_MS'] ?? CONFIG_DEFAULTS.MIGRATION_COMMIT_TIMEOUT_MS,
    MIGRATION_CLEANUP_INTERVAL_MINUTES: env['MIGRATION_CLEANUP_INTERVAL_MINUTES'] ?? CONFIG_DEFAULTS.MIGRATION_CLEANUP_INTERVAL_MINUTES,
  };
  const result = schema.safeParse(input);
  if (!result.success) {
    // Only the variable names leave this function: issue messages can quote the input.
    const names = new Set(result.error.issues.map((issue) => String(issue.path[0])));
    throw new ConfigError(Object.keys(input).filter((name) => names.has(name)));
  }
  const value = result.data;
  return {
    databaseUrl: value.DATABASE_URL,
    authSecret: value.AUTH_SECRET,
    googleWebClientId: value.GOOGLE_WEB_CLIENT_ID,
    registrationEmails: value.REGISTRATION_EMAILS,
    smtp: {
      host: value.SMTP_HOST,
      port: value.SMTP_PORT,
      from: value.SMTP_FROM,
      security: value.SMTP_SECURITY,
      auth: value.SMTP_USER && value.SMTP_PASSWORD ? { user: value.SMTP_USER, pass: value.SMTP_PASSWORD } : undefined,
    },
    host: value.HOST,
    port: value.PORT,
    trustedProxyAddresses: value.TRUSTED_PROXY_ADDRESSES,
    logLevel: value.LOG_LEVEL,
    readinessTimeoutMs: value.READINESS_TIMEOUT_MS,
    syncRetentionDays: value.SYNC_RETENTION_DAYS,
    syncTransactionTimeoutMs: value.SYNC_TRANSACTION_TIMEOUT_MS,
    syncMaxBatchWork: value.SYNC_MAX_BATCH_WORK,
    syncRetentionIntervalMinutes: value.SYNC_RETENTION_INTERVAL_MINUTES,
    migrationMaxUploadBytes: value.MIGRATION_MAX_UPLOAD_BYTES,
    migrationMaxChunkBytes: value.MIGRATION_MAX_CHUNK_BYTES,
    migrationCommitTimeoutMs: value.MIGRATION_COMMIT_TIMEOUT_MS,
    migrationCleanupIntervalMinutes: value.MIGRATION_CLEANUP_INTERVAL_MINUTES,
  };
}
