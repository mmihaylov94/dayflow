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
}

/** Injection token for the validated {@link AppConfig}. */
export const APP_CONFIG = Symbol('AppConfig');

/** Defaults for the optional variables. DATABASE_URL has none. */
export const CONFIG_DEFAULTS = {
  HOST: '127.0.0.1',
  PORT: '3000',
  LOG_LEVEL: 'info',
  READINESS_TIMEOUT_MS: '2000',
  SYNC_RETENTION_DAYS: '180',
  SYNC_TRANSACTION_TIMEOUT_MS: '60000',
  /** D-173: 400 changes × 100 units; equals DEFAULT_MAX_BATCH_WORK in src/sync/protocol.ts. */
  SYNC_MAX_BATCH_WORK: '40000',
  /** V3-08: the retention job runs daily; 0 disables it. */
  SYNC_RETENTION_INTERVAL_MINUTES: '1440',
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

const schema = z.object({
  DATABASE_URL: z.string().refine(isPostgresUrl),
  HOST: z.string().regex(/^\S+$/),
  PORT: integer(0, 65535),
  LOG_LEVEL: z.enum(LOG_LEVELS),
  READINESS_TIMEOUT_MS: integer(1, 60000),
  SYNC_RETENTION_DAYS: integer(1, 3650),
  // At most 60 s, the measured basis of the push limits; raising the cap needs a new measurement and decision (D-173).
  SYNC_TRANSACTION_TIMEOUT_MS: integer(1000, 60000),
  SYNC_MAX_BATCH_WORK: integer(1, 999999999),
  // At most one week between retention runs; 0 disables the scheduler (V3-08).
  SYNC_RETENTION_INTERVAL_MINUTES: integer(0, 10080),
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
    LOG_LEVEL: env['LOG_LEVEL'] ?? CONFIG_DEFAULTS.LOG_LEVEL,
    READINESS_TIMEOUT_MS: env['READINESS_TIMEOUT_MS'] ?? CONFIG_DEFAULTS.READINESS_TIMEOUT_MS,
    SYNC_RETENTION_DAYS: env['SYNC_RETENTION_DAYS'] ?? CONFIG_DEFAULTS.SYNC_RETENTION_DAYS,
    SYNC_TRANSACTION_TIMEOUT_MS: env['SYNC_TRANSACTION_TIMEOUT_MS'] ?? CONFIG_DEFAULTS.SYNC_TRANSACTION_TIMEOUT_MS,
    SYNC_MAX_BATCH_WORK: env['SYNC_MAX_BATCH_WORK'] ?? CONFIG_DEFAULTS.SYNC_MAX_BATCH_WORK,
    SYNC_RETENTION_INTERVAL_MINUTES: env['SYNC_RETENTION_INTERVAL_MINUTES'] ?? CONFIG_DEFAULTS.SYNC_RETENTION_INTERVAL_MINUTES,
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
    logLevel: value.LOG_LEVEL,
    readinessTimeoutMs: value.READINESS_TIMEOUT_MS,
    syncRetentionDays: value.SYNC_RETENTION_DAYS,
    syncTransactionTimeoutMs: value.SYNC_TRANSACTION_TIMEOUT_MS,
    syncMaxBatchWork: value.SYNC_MAX_BATCH_WORK,
    syncRetentionIntervalMinutes: value.SYNC_RETENTION_INTERVAL_MINUTES,
  };
}
