// Safety layer for the PostgreSQL integration tests (F001). The tests run against a database named
// dayflow_test as the role dayflow_test: the owner's external server locally, a Testcontainers
// container in CI. Every guard here fails closed. No function connects to, or drops anything in,
// any other database; the development database is never a target, not even of a negative test.
//
// - Mode: each entry point refuses to run unless DAYFLOW_INTEGRATION_MODE names its mode, which
//   only scripts/integration.ts sets.
// - Configuration: TEST_DATABASE_URL from the environment, else this checkout's apps/backend/.env,
//   else the main worktree's apps/backend/.env. Never DATABASE_URL.
// - URL rules before connecting, then SQL identity checks and a cross-checkout advisory lock on a
//   dedicated connection before anything is created or dropped.
// - Only dropTestSchema drops, and only dft_ schemas owned by dayflow_test, under the lock.
// - Every error that can carry connection details passes through a redactor first.
import { execFileSync } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import path from 'node:path';

export const MODE_VARIABLE = 'DAYFLOW_INTEGRATION_MODE';
/** Test-only override of the checkout whose .env files are read (the runner test points it at a temporary directory). */
export const CHECKOUT_VARIABLE = 'DAYFLOW_INTEGRATION_CHECKOUT';
export const LOCK_TIMEOUT_VARIABLE = 'DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS';
export const INTEGRATION_MODES = ['external', 'container'] as const;
export type IntegrationMode = (typeof INTEGRATION_MODES)[number];

export const TEST_DATABASE = 'dayflow_test';
export const TEST_ROLE = 'dayflow_test';
export const DEVELOPMENT_DATABASE = 'dayflow';
/** The bigint key of the cross-checkout advisory lock. */
export const INTEGRATION_LOCK_KEY = '7311046538271117';
/** Prisma's own migrate advisory lock; the harness must never use it. */
export const PRISMA_MIGRATE_LOCK_KEY = '72707369';
export const DEFAULT_LOCK_TIMEOUT_MS = 15 * 60_000;
const LOCK_POLL_MS = 2000;
/** Schemas a run creates: dft_<12 [a-z0-9]>_m (migrated), _f (fresh), _x<n> (drift scratch). */
export const RUN_SCHEMA_PATTERN = /^dft_[a-z0-9]{12}_(m|f|x[0-9]{1,2})$/;
/** Leftovers of an interrupted run (and the stale-cleanup check's own schema). */
export const STALE_SCHEMA_PATTERN = /^dft_[a-z0-9_]+$/;
const ALLOWED_URL_PARAMETERS = new Set(['sslmode', 'sslrootcert', 'uselibpqcompat', 'connect_timeout', 'application_name']);
/** Shorter values are not redacted (they would shred the text), so URLs must not contain them. */
export const MIN_REDACTABLE_LENGTH = 3;
const SERVER_VERSION_MIN = 180000;
const SERVER_VERSION_LIMIT = 190000;
/** Role names fixed by the setup (README, .env.example); they are not secret and stay readable. */
const PUBLIC_ROLE_NAMES = new Set([TEST_ROLE, DEVELOPMENT_DATABASE]);

/** A failed safety check. Its message never contains a URL, host, port, user or password. */
export class SafetyError extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'IntegrationSafetyError';
  }
}

// ---------------------------------------------------------------------------------------------
// Mode

/** Throws unless DAYFLOW_INTEGRATION_MODE is exactly `mode`. */
export function requireMode(mode: IntegrationMode, env: NodeJS.ProcessEnv = process.env): void {
  const actual = env[MODE_VARIABLE];
  if (actual === undefined || actual === '') {
    throw new SafetyError(
      `${MODE_VARIABLE} is not set. Run the integration tests with "pnpm run test:integration:${mode}", which sets it.`,
    );
  }
  if (actual !== mode) {
    throw new SafetyError(`${MODE_VARIABLE} is "${actual}", but this entry point runs only in "${mode}" mode.`);
  }
}

// ---------------------------------------------------------------------------------------------
// Redaction (C1)

function decode(value: string): string {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

/** True for an IPv6-looking token; plain clock times such as 12:30:45 are left alone. */
function looksLikeIpv6(token: string): boolean {
  return token.includes('::') || /[a-f]/i.test(token) || (token.match(/:/g) ?? []).length >= 5;
}

/**
 * Returns a function that removes every connection detail of `urls` from a text: the full URLs,
 * any postgres:// URL, hosts, passwords, non-standard user names, explicit ports and IP addresses.
 * Values shorter than three characters are not replaced (they would shred the text).
 */
export function createRedactor(urls: readonly (string | undefined)[], hosts: readonly string[] = []): (text: string) => string {
  const secrets = new Set<string>();
  const ports = new Set<string>();
  const add = (value: string | undefined): void => {
    if (value !== undefined && value.length >= MIN_REDACTABLE_LENGTH) secrets.add(value);
  };
  for (const raw of urls) {
    if (raw === undefined || raw === '') continue;
    add(raw);
    let url: URL;
    try {
      url = new URL(raw);
    } catch {
      continue;
    }
    add(url.host);
    add(url.hostname);
    add(url.hostname.replace(/^\[|\]$/g, ''));
    add(url.password);
    add(decode(url.password));
    const user = decode(url.username);
    if (!PUBLIC_ROLE_NAMES.has(user)) {
      add(url.username);
      add(user);
    }
    if (url.port !== '') ports.add(url.port);
  }
  for (const host of hosts) add(host);
  const ordered = [...secrets].sort((a, b) => b.length - a.length);
  return (text: string): string => {
    let out = String(text).replace(/postgres(?:ql)?:\/\/[^\s"'`]*/gi, '<redacted-url>');
    for (const secret of ordered) out = out.split(secret).join('<redacted>');
    for (const port of ports) out = out.replace(new RegExp(`(?<![0-9])${port}(?![0-9])`, 'g'), '<port>');
    out = out.replace(/(?<![0-9.])(?:[0-9]{1,3}\.){3}[0-9]{1,3}(?![0-9.])/g, '<ip>');
    out = out.replace(/\[?(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}\]?/gi, (token) => (looksLikeIpv6(token) ? '<ip>' : token));
    return out;
  };
}

/** The message of any thrown value, including AggregateError members and a string `code`. */
function describeError(error: unknown): string {
  if (!(error instanceof Error)) return String(error);
  const code = (error as { code?: unknown }).code;
  let text = `${error.name}: ${error.message}${typeof code === 'string' ? ` [${code}]` : ''}`;
  if (error instanceof AggregateError) text += ` (${error.errors.map(describeError).join('; ')})`;
  return text;
}

/**
 * A new Error whose message is the redacted description of `error`: no cause, no stack from the
 * original error and no other property (system errors carry `address` and `port`).
 */
export function redactedError(error: unknown, redact: (text: string) => string): Error {
  return new Error(redact(describeError(error)));
}

/** Runs `body`; anything it throws is replaced by {@link redactedError}. */
export async function withRedaction<T>(redact: (text: string) => string, body: () => T | Promise<T>): Promise<T> {
  try {
    return await body();
  } catch (error) {
    throw redactedError(error, redact);
  }
}

// ---------------------------------------------------------------------------------------------
// Configuration sources (C9)

/** Host, port, database and user of a URL; never its password. */
export interface DatabaseIdentity {
  host: string;
  port: string;
  database: string;
  user: string;
}

/** A development DATABASE_URL seen in some source, for the separation checks only. */
export interface DevelopmentReference {
  source: string;
  /** The full URL when it came from the environment or this checkout; absent for the main worktree. */
  raw?: string;
  identity: DatabaseIdentity;
}

export type ConfigSource = 'environment' | 'checkout .env' | 'main worktree .env';

export interface ExternalConfig {
  testUrl: string;
  source: ConfigSource;
  developments: DevelopmentReference[];
}

export interface ConfigOptions {
  env: NodeJS.ProcessEnv;
  /** Root of this checkout (the directory holding apps/backend). */
  checkoutRoot: string;
  /** `git rev-parse --git-common-dir` run in `checkoutRoot`; relative results are resolved against it. */
  gitCommonDir?: (checkoutRoot: string) => string;
}

/** Reads only `keys` from dotenv text (KEY=value, optional quotes and `export`). */
export function readEnvKeys(text: string, keys: readonly string[]): Map<string, string> {
  const found = new Map<string, string>();
  for (const line of text.split(/\r?\n/)) {
    const match = /^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/.exec(line);
    if (match === null || !keys.includes(match[1] ?? '')) continue;
    let value = match[2] ?? '';
    if (/^(["']).*\1$/.test(value)) value = value.slice(1, -1);
    if (value !== '') found.set(match[1] ?? '', value);
  }
  return found;
}

export function identityOf(url: URL): DatabaseIdentity {
  return {
    host: url.hostname.toLowerCase(),
    port: url.port === '' ? '5432' : url.port,
    database: decode(url.pathname.replace(/^\//, '')),
    user: decode(url.username),
  };
}

function developmentReference(source: string, raw: string, keepRaw: boolean): DevelopmentReference {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new SafetyError(`DATABASE_URL in the ${source} is not a valid URL, so the test target cannot be proven separate from it.`);
  }
  return keepRaw ? { source, raw, identity: identityOf(url) } : { source, identity: identityOf(url) };
}

export function defaultGitCommonDir(checkoutRoot: string): string {
  return execFileSync('git', ['rev-parse', '--git-common-dir'], {
    cwd: checkoutRoot,
    encoding: 'utf8',
    stdio: ['ignore', 'pipe', 'ignore'],
  }).trim();
}

const MISSING_TEST_URL =
  'TEST_DATABASE_URL is not set: not in the environment, not in this checkout\'s apps/backend/.env and not in the main ' +
  'worktree\'s apps/backend/.env. Set it to the dayflow_test database (see apps/backend/.env.example). DATABASE_URL is never used instead.';

/**
 * Finds TEST_DATABASE_URL: the environment, then `<checkout>/apps/backend/.env`, then the main
 * worktree's `apps/backend/.env` (`<dirname of git common dir>`). From the main worktree only
 * TEST_DATABASE_URL and the identity of DATABASE_URL (password discarded) are read. Every
 * DATABASE_URL seen is returned for the separation checks; it is never a fallback.
 */
export function loadExternalConfig(options: ConfigOptions): ExternalConfig {
  const { env, checkoutRoot } = options;
  const developments: DevelopmentReference[] = [];
  const envDevelopment = env['DATABASE_URL'];
  if (envDevelopment !== undefined && envDevelopment !== '') developments.push(developmentReference('environment', envDevelopment, true));

  const ownFile = path.join(checkoutRoot, 'apps', 'backend', '.env');
  const own = existsSync(ownFile) ? readEnvKeys(readFileSync(ownFile, 'utf8'), ['TEST_DATABASE_URL', 'DATABASE_URL']) : new Map<string, string>();
  const ownDevelopment = own.get('DATABASE_URL');
  if (ownDevelopment !== undefined) developments.push(developmentReference("checkout's apps/backend/.env", ownDevelopment, true));

  const fromEnv = env['TEST_DATABASE_URL'];
  if (fromEnv !== undefined && fromEnv !== '') return { testUrl: fromEnv, source: 'environment', developments };
  const fromOwn = own.get('TEST_DATABASE_URL');
  if (fromOwn !== undefined) return { testUrl: fromOwn, source: 'checkout .env', developments };

  let commonDir: string;
  try {
    commonDir = (options.gitCommonDir ?? defaultGitCommonDir)(checkoutRoot);
  } catch {
    throw new SafetyError(`${MISSING_TEST_URL} (The main worktree could not be located: this checkout is not a git repository.)`);
  }
  const absoluteCommonDir = path.resolve(checkoutRoot, commonDir);
  if (path.basename(absoluteCommonDir) !== '.git') {
    throw new SafetyError(`${MISSING_TEST_URL} (The git common directory does not end in .git, so the main worktree is unknown.)`);
  }
  const mainFile = path.join(path.dirname(absoluteCommonDir), 'apps', 'backend', '.env');
  if (path.resolve(mainFile) === path.resolve(ownFile) || !existsSync(mainFile)) throw new SafetyError(MISSING_TEST_URL);
  const main = readEnvKeys(readFileSync(mainFile, 'utf8'), ['TEST_DATABASE_URL', 'DATABASE_URL']);
  const mainDevelopment = main.get('DATABASE_URL');
  if (mainDevelopment !== undefined) developments.push(developmentReference("main worktree's apps/backend/.env", mainDevelopment, false));
  main.delete('DATABASE_URL');
  const fromMain = main.get('TEST_DATABASE_URL');
  if (fromMain === undefined) throw new SafetyError(MISSING_TEST_URL);
  return { testUrl: fromMain, source: 'main worktree .env', developments };
}

// ---------------------------------------------------------------------------------------------
// URL rules

/** Checks TEST_DATABASE_URL before any connection. Messages name the rule, never the value. */
export function validateTestUrl(raw: string): URL {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new SafetyError('TEST_DATABASE_URL is not a valid URL.');
  }
  if (url.protocol !== 'postgres:' && url.protocol !== 'postgresql:') {
    throw new SafetyError('TEST_DATABASE_URL must use the postgres or postgresql scheme.');
  }
  if (url.hostname === '') throw new SafetyError('TEST_DATABASE_URL must name a host.');
  // The redactor ignores values shorter than three characters, so such a host or password could leak.
  if (url.hostname.replace(/^\[|\]$/g, '').length < MIN_REDACTABLE_LENGTH) {
    throw new SafetyError(`TEST_DATABASE_URL must name a host of at least ${MIN_REDACTABLE_LENGTH} characters, so that redaction covers it.`);
  }
  const password = decode(url.password);
  if (password !== '' && (password.length < MIN_REDACTABLE_LENGTH || url.password.length < MIN_REDACTABLE_LENGTH)) {
    throw new SafetyError(`TEST_DATABASE_URL must use a password of at least ${MIN_REDACTABLE_LENGTH} characters (or none), so that redaction covers it.`);
  }
  const { database, user } = identityOf(url);
  if (database === DEVELOPMENT_DATABASE || user === DEVELOPMENT_DATABASE) {
    throw new SafetyError('TEST_DATABASE_URL names the development database or role "dayflow"; it must name dayflow_test.');
  }
  if (database !== TEST_DATABASE) throw new SafetyError('TEST_DATABASE_URL must name the database dayflow_test exactly.');
  if (user !== TEST_ROLE) throw new SafetyError('TEST_DATABASE_URL must connect as the role dayflow_test exactly.');
  for (const name of url.searchParams.keys()) {
    if (!ALLOWED_URL_PARAMETERS.has(name)) {
      throw new SafetyError(
        `TEST_DATABASE_URL has the query parameter "${name}", which is not allowed (allowed: ${[...ALLOWED_URL_PARAMETERS].join(', ')}).`,
      );
    }
  }
  return url;
}

/** Rejects a test URL that is, or could be, the development target. */
export function assertSeparateFromDevelopment(testRaw: string, developments: readonly DevelopmentReference[]): void {
  const test = identityOf(validateTestUrl(testRaw));
  for (const development of developments) {
    const where = `DATABASE_URL in the ${development.source}`;
    if (development.raw !== undefined && development.raw === testRaw) {
      throw new SafetyError(`TEST_DATABASE_URL is identical to ${where}.`);
    }
    const dev = development.identity;
    if (dev.host === test.host && dev.port === test.port && dev.database === test.database) {
      throw new SafetyError(`TEST_DATABASE_URL names the same host, port and database as ${where}.`);
    }
    if (dev.database === test.database) throw new SafetyError(`${where} names the test database dayflow_test.`);
    if (dev.user === test.user) throw new SafetyError(`${where} uses the test role dayflow_test.`);
  }
}

// ---------------------------------------------------------------------------------------------
// Targets

export interface DatabaseTarget {
  readonly mode: IntegrationMode;
  /** The validated dayflow_test URL, without a schema parameter. */
  readonly url: string;
  readonly redact: (text: string) => string;
  /** Stops what the target started (the container); nothing for the external server. */
  close(): Promise<void>;
}

export function checkoutRootOf(backendRoot: string, env: NodeJS.ProcessEnv = process.env): string {
  const override = env[CHECKOUT_VARIABLE];
  return override !== undefined && override !== '' ? path.resolve(override) : path.resolve(backendRoot, '..', '..');
}

/** The external server target. Refuses to run outside external mode or with an unsafe configuration. */
export function resolveExternalTarget(backendRoot: string, env: NodeJS.ProcessEnv = process.env): DatabaseTarget {
  requireMode('external', env);
  const config = loadExternalConfig({ env, checkoutRoot: checkoutRootOf(backendRoot, env) });
  const url = validateTestUrl(config.testUrl);
  assertSeparateFromDevelopment(config.testUrl, config.developments);
  const redact = createRedactor([config.testUrl, url.toString()], config.developments.map((d) => d.identity.host));
  return { mode: 'external', url: config.testUrl, redact, close: async () => undefined };
}

// ---------------------------------------------------------------------------------------------
// SQL identity

/** What a session can run; a pg.Client satisfies it, and unit tests pass recording fakes. */
export interface Querier {
  query(sql: string, params?: unknown[]): Promise<{ rows: Record<string, unknown>[] }>;
}

export interface IdentityToken {
  readonly database: string;
  readonly user: string;
  readonly serverVersion: number;
}

const verifiedTokens = new WeakSet<IdentityToken>();

export const IDENTITY_SQL =
  "SELECT current_database() AS database, current_user AS current_user, session_user AS session_user, current_setting('server_version_num')::int AS version";

/** Checks the connected database, roles and server major (18) with SQL. */
export async function verifyIdentity(querier: Querier): Promise<IdentityToken> {
  const row = (await querier.query(IDENTITY_SQL)).rows[0] ?? {};
  if (row['database'] !== TEST_DATABASE) throw new SafetyError('The connected database is not dayflow_test.');
  if (row['current_user'] !== TEST_ROLE || row['session_user'] !== TEST_ROLE) {
    throw new SafetyError('The connected role (current_user and session_user) is not dayflow_test.');
  }
  const version = Number(row['version']);
  if (!Number.isInteger(version) || version < SERVER_VERSION_MIN || version >= SERVER_VERSION_LIMIT) {
    throw new SafetyError('The server is not PostgreSQL 18.');
  }
  const token: IdentityToken = Object.freeze({ database: TEST_DATABASE, user: TEST_ROLE, serverVersion: version });
  verifiedTokens.add(token);
  return token;
}

// ---------------------------------------------------------------------------------------------
// Cross-checkout lock (C2)

/** The dedicated lock connection: a pg.Client. */
export interface LockConnection extends Querier {
  on(event: 'error', listener: (error: Error) => void): unknown;
  on(event: 'end', listener: () => void): unknown;
}

export interface LockSession {
  readonly mode: IntegrationMode;
  readonly connection: Querier;
  readonly token: IdentityToken;
  /** Throws unless this session still holds the lock (pg_locks for its own backend pid). */
  assertHeld(): Promise<void>;
  release(): Promise<void>;
}

export interface LockOptions {
  timeoutMs?: number;
  pollMs?: number;
  key?: string;
  now?: () => number;
  sleep?: (ms: number) => Promise<void>;
  /** Called once when the lock is busy. */
  onWait?: (message: string) => void;
  /** Called when the lock connection reports an error or ends (the session opener fails the process). */
  onLost?: (message: string) => void;
}

const lockSessions = new WeakSet<LockSession>();

export const HELD_LOCK_SQL =
  "SELECT count(*)::int AS held FROM pg_locks WHERE locktype = 'advisory' AND granted AND objsubid = 1 " +
  'AND ((classid::bigint << 32) | objid::bigint) = $1::bigint AND pid = pg_backend_pid()';

function lockName(key: string): string {
  return `the Dayflow integration lock (PostgreSQL advisory lock ${key})`;
}

/** DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS, else 15 minutes. */
export function lockTimeoutFrom(env: NodeJS.ProcessEnv = process.env): number {
  const raw = env[LOCK_TIMEOUT_VARIABLE];
  if (raw === undefined || raw === '') return DEFAULT_LOCK_TIMEOUT_MS;
  const value = Number(raw);
  if (!Number.isInteger(value) || value < 1) throw new SafetyError(`${LOCK_TIMEOUT_VARIABLE} must be a positive whole number of milliseconds.`);
  return value;
}

/**
 * Takes the session-level advisory lock on `connection`, polling until `timeoutMs`. The lock lives
 * as long as the connection: it is released by `release()` or when the process or connection dies.
 * An `error` or `end` event marks the session lost, so every later step fails.
 */
export async function acquireIntegrationLock(
  mode: IntegrationMode,
  connection: LockConnection,
  token: IdentityToken,
  options: LockOptions = {},
): Promise<LockSession> {
  if (!verifiedTokens.has(token)) throw new SafetyError('The lock needs a verified dayflow_test identity.');
  const key = options.key ?? INTEGRATION_LOCK_KEY;
  if (!/^[0-9]+$/.test(key) || key === PRISMA_MIGRATE_LOCK_KEY) throw new SafetyError('Invalid integration lock key.');
  const timeoutMs = options.timeoutMs ?? DEFAULT_LOCK_TIMEOUT_MS;
  const now = options.now ?? Date.now;
  const sleep = options.sleep ?? ((ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms)));

  let lost: string | undefined;
  let acquired = false;
  let released = false;
  // Events before the lock is taken (a lock-wait timeout ends the client) are not a lost lock.
  const markLost = (why: string): void => {
    if (!acquired || lost !== undefined || released) return;
    lost = `The connection holding ${lockName(key)} ${why}; the run is aborted.`;
    options.onLost?.(lost);
  };
  connection.on('error', () => markLost('failed'));
  connection.on('end', () => markLost('ended'));

  const started = now();
  let warned = false;
  for (;;) {
    const row = (await connection.query('SELECT pg_try_advisory_lock($1::bigint) AS locked', [key])).rows[0];
    if (row?.['locked'] === true) {
      acquired = true;
      break;
    }
    if (now() - started >= timeoutMs) {
      throw new SafetyError(
        `Timed out after ${Math.round(timeoutMs / 1000)} s waiting for ${lockName(key)}: another integration run (this or another checkout) holds it. ` +
          `If no run is active, a dropped connection can hold it until the server notices; retry later. ${LOCK_TIMEOUT_VARIABLE} changes the wait.`,
      );
    }
    if (!warned) {
      warned = true;
      options.onWait?.(
        `Waiting for ${lockName(key)}: another integration run (this or another checkout) holds it. Giving up after ${Math.round(timeoutMs / 1000)} s.`,
      );
    }
    await sleep(options.pollMs ?? LOCK_POLL_MS);
  }

  const session: LockSession = {
    mode,
    connection,
    token,
    async assertHeld() {
      if (released) throw new SafetyError(`${lockName(key)} was released; no further database step may run.`);
      if (lost !== undefined) throw new SafetyError(lost);
      const held = (await connection.query(HELD_LOCK_SQL, [key])).rows[0]?.['held'];
      if (held !== 1) throw new SafetyError(`This run no longer holds ${lockName(key)}.`);
    },
    async release() {
      if (released) return;
      released = true;
      if (lost === undefined) await connection.query('SELECT pg_advisory_unlock($1::bigint)', [key]);
    },
  };
  lockSessions.add(session);
  await session.assertHeld();
  return session;
}

// ---------------------------------------------------------------------------------------------
// Schemas

export function newRunId(): string {
  const alphabet = 'abcdefghijklmnopqrstuvwxyz0123456789';
  return Array.from(randomBytes(12), (byte) => alphabet[byte % alphabet.length]).join('');
}

/** `dft_<runId>_<suffix>`, checked against the run pattern. */
export function runSchema(runId: string, suffix: string): string {
  const name = `dft_${runId}_${suffix}`;
  if (!RUN_SCHEMA_PATTERN.test(name)) throw new SafetyError(`"${name}" is not a valid run schema name.`);
  return name;
}

/** A pattern-checked run schema name as an SQL identifier (the pattern needs no quoting). */
export function schemaIdentifier(name: string): string {
  if (!RUN_SCHEMA_PATTERN.test(name)) throw new SafetyError(`"${name}" is not a run schema.`);
  return `"${name}"`;
}

/** The target URL with `schema=<name>`, which Prisma uses for the migrate and db commands. */
export function schemaUrl(baseUrl: string, name: string): string {
  if (!RUN_SCHEMA_PATTERN.test(name)) throw new SafetyError(`"${name}" is not a run schema.`);
  const url = new URL(baseUrl);
  url.searchParams.set('schema', name);
  return url.toString();
}

/**
 * In external mode the Prisma CLI may only target a run schema: the URL must carry a `schema=`
 * that matches the run pattern, so a command can never reach `public` of dayflow_test. Container
 * mode also deploys into `public` of its throw-away database (container-public.test.ts).
 */
export function assertPrismaTarget(mode: IntegrationMode, url: string): void {
  if (mode !== 'external') return;
  let schema: string | null;
  try {
    schema = new URL(url).searchParams.get('schema');
  } catch {
    throw new SafetyError('The Prisma CLI URL is not a valid URL.');
  }
  if (schema === null || !RUN_SCHEMA_PATTERN.test(schema)) {
    throw new SafetyError('In external mode the Prisma CLI runs only against a run schema (schema=dft_<12 characters>_m, _f or _x<n>).');
  }
}

function assertDroppableName(name: string): void {
  const reserved = name === 'public' || name === 'information_schema' || name.startsWith('pg_');
  if (reserved || !(RUN_SCHEMA_PATTERN.test(name) || STALE_SCHEMA_PATTERN.test(name))) {
    throw new SafetyError(`Refusing to drop schema ${JSON.stringify(name)}: only dft_ test schemas may be dropped.`);
  }
}

/**
 * The only destructive operation: `DROP SCHEMA <name> CASCADE` for a dft_ schema owned by
 * dayflow_test, on the lock session, after the mode, identity, name, lock and owner checks.
 * Returns false when the schema does not exist.
 */
export async function dropTestSchema(session: LockSession, name: string, env: NodeJS.ProcessEnv = process.env): Promise<boolean> {
  if (!lockSessions.has(session)) throw new SafetyError('dropTestSchema needs a session from acquireIntegrationLock.');
  requireMode(session.mode, env);
  if (!verifiedTokens.has(session.token)) throw new SafetyError('dropTestSchema needs a verified dayflow_test identity.');
  assertDroppableName(name);
  await session.assertHeld();
  const owner = (await session.connection.query('SELECT pg_get_userbyid(nspowner) AS owner FROM pg_namespace WHERE nspname = $1', [name])).rows[0];
  if (owner === undefined) return false;
  if (owner['owner'] !== TEST_ROLE) throw new SafetyError(`Refusing to drop schema "${name}": it is not owned by dayflow_test.`);
  const sql = (await session.connection.query("SELECT format('DROP SCHEMA %I CASCADE', $1::text) AS sql", [name])).rows[0]?.['sql'];
  if (sql !== `DROP SCHEMA ${name} CASCADE`) throw new SafetyError(`Refusing to drop schema "${name}": unexpected statement.`);
  await session.connection.query(sql);
  return true;
}

/** Drops every leftover dft_ schema owned by dayflow_test except `keep`; runs under the lock. */
export async function recoverStaleSchemas(
  session: LockSession,
  keep: ReadonlySet<string> = new Set(),
  env: NodeJS.ProcessEnv = process.env,
): Promise<{ dropped: string[]; skipped: string[] }> {
  await session.assertHeld();
  const rows = (
    await session.connection.query(
      "SELECT nspname AS name FROM pg_namespace WHERE nspname LIKE 'dft\\_%' AND pg_get_userbyid(nspowner) = $1 ORDER BY 1",
      [TEST_ROLE],
    )
  ).rows;
  const dropped: string[] = [];
  const skipped: string[] = [];
  for (const row of rows) {
    const name = String(row['name']);
    if (keep.has(name)) continue;
    if (!STALE_SCHEMA_PATTERN.test(name)) {
      skipped.push(name);
      continue;
    }
    if (await dropTestSchema(session, name, env)) dropped.push(name);
  }
  return { dropped, skipped };
}

export const PUBLIC_OBJECTS_SQL = `
  SELECT 'relation ' || c.relname AS object FROM pg_class c WHERE c.relnamespace = 'public'::regnamespace
  UNION ALL SELECT 'type ' || t.typname FROM pg_type t WHERE t.typnamespace = 'public'::regnamespace
  UNION ALL SELECT 'function ' || p.proname FROM pg_proc p WHERE p.pronamespace = 'public'::regnamespace
  ORDER BY 1`;

/** Fails closed when `public` in dayflow_test holds any relation, type or function. */
export async function assertPublicEmpty(querier: Querier): Promise<void> {
  const objects = (await querier.query(PUBLIC_OBJECTS_SQL)).rows.map((row) => String(row['object']));
  if (objects.length > 0) {
    throw new SafetyError(
      `The public schema of dayflow_test is not empty (${objects.join(', ')}). The run stops and drops nothing; ` +
        'see apps/backend/AGENTS.md for the corrective SQL.',
    );
  }
}
