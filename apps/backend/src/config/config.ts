// Configuration from environment variables, validated once at startup (P-61). An invalid or
// missing value stops the process; errors name the variable, never its value (AC-BE4).
import { z } from 'zod';

export const LOG_LEVELS = ['fatal', 'error', 'warn', 'info', 'debug', 'trace', 'silent'] as const;
export type LogLevel = (typeof LOG_LEVELS)[number];

export interface AppConfig {
  /** PostgreSQL connection URL for the Prisma adapter. Never logged. */
  readonly databaseUrl: string;
  readonly host: string;
  readonly port: number;
  readonly logLevel: LogLevel;
  /** The longest a readiness probe (and a new pool connection) waits for the database. */
  readonly readinessTimeoutMs: number;
}

/** Injection token for the validated {@link AppConfig}. */
export const APP_CONFIG = Symbol('AppConfig');

/** Defaults for the optional variables. DATABASE_URL has none. */
export const CONFIG_DEFAULTS = {
  HOST: '127.0.0.1',
  PORT: '3000',
  LOG_LEVEL: 'info',
  READINESS_TIMEOUT_MS: '2000',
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

const schema = z.object({
  DATABASE_URL: z.string().refine(isPostgresUrl),
  HOST: z.string().regex(/^\S+$/),
  PORT: integer(0, 65535),
  LOG_LEVEL: z.enum(LOG_LEVELS),
  READINESS_TIMEOUT_MS: integer(1, 60000),
});

/** Validates `env`; throws a {@link ConfigError} listing every invalid variable name. */
export function loadConfig(env: Readonly<Record<string, string | undefined>>): AppConfig {
  const input = {
    DATABASE_URL: env['DATABASE_URL'],
    HOST: env['HOST'] ?? CONFIG_DEFAULTS.HOST,
    PORT: env['PORT'] ?? CONFIG_DEFAULTS.PORT,
    LOG_LEVEL: env['LOG_LEVEL'] ?? CONFIG_DEFAULTS.LOG_LEVEL,
    READINESS_TIMEOUT_MS: env['READINESS_TIMEOUT_MS'] ?? CONFIG_DEFAULTS.READINESS_TIMEOUT_MS,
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
    host: value.HOST,
    port: value.PORT,
    logLevel: value.LOG_LEVEL,
    readinessTimeoutMs: value.READINESS_TIMEOUT_MS,
  };
}
