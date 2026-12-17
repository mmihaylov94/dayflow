// Configuration from environment variables, validated once at startup (P-61). An invalid or
// missing value stops the process; errors name the variable, never its value (AC-BE4).

export interface AppConfig {
  /** PostgreSQL connection URL for the Prisma adapter. Never logged. */
  readonly databaseUrl: string;
  readonly host: string;
  readonly port: number;
}

/** Injection token for the validated {@link AppConfig}. */
export const APP_CONFIG = Symbol('AppConfig');

export class ConfigError extends Error {
  readonly variables: readonly string[];

  constructor(variables: readonly string[]) {
    super(`Invalid or missing environment variables: ${variables.join(', ')}.`);
    this.name = 'ConfigError';
    this.variables = variables;
  }
}

const DEFAULT_HOST = '127.0.0.1';
const DEFAULT_PORT = 3000;

function isPostgresUrl(value: string): boolean {
  try {
    const url = new URL(value);
    return (url.protocol === 'postgres:' || url.protocol === 'postgresql:') && url.hostname !== '';
  } catch {
    return false;
  }
}

function parsePort(value: string): number | undefined {
  if (!/^\d{1,5}$/.test(value)) return undefined;
  const port = Number(value);
  return port <= 65535 ? port : undefined;
}

/** Validates `env`; throws a {@link ConfigError} listing every invalid variable name. */
export function loadConfig(env: Readonly<Record<string, string | undefined>>): AppConfig {
  const invalid: string[] = [];

  const databaseUrl = env['DATABASE_URL'] ?? '';
  if (!isPostgresUrl(databaseUrl)) invalid.push('DATABASE_URL');

  const host = env['HOST'] ?? DEFAULT_HOST;
  if (host.trim() === '') invalid.push('HOST');

  const rawPort = env['PORT'];
  const port = rawPort === undefined ? DEFAULT_PORT : parsePort(rawPort);
  if (port === undefined) invalid.push('PORT');

  if (invalid.length > 0 || port === undefined) throw new ConfigError(invalid);
  return { databaseUrl, host, port };
}
