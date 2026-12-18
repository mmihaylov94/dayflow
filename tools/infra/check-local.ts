// Local stack check (Kordrun command "infra-local-validate", `pnpm run infra:validate`).
//
// Usage: node tools/infra/check-local.ts [--require-docker]
//        node tools/infra/check-local.ts --compose-database-url
//
// The Compose stack is optional for local development (which uses an external PostgreSQL 18,
// apps/backend/AGENTS.md) and is what CI's Local stack smoke runs. Nothing here reads
// apps/backend/.env or .env.example.
//
// 1. Static checks of infrastructure/local/compose.yaml (no Docker needed):
//    - the file parses (duplicate keys are errors); top-level keys are only name, services and
//      volumes; the project name is dayflow-local;
//    - exactly the services postgres and mailpit;
//    - every image is pinned as <repository>:<tag>@sha256:<64 hex>; postgres uses a PostgreSQL
//      18.x tag of the official image and mailpit a v1.x tag of axllent/mailpit;
//    - every port is a short-syntax mapping bound to 127.0.0.1; postgres publishes 5432 and
//      mailpit exactly 1025 and 8025;
//    - every service has an enabled healthcheck;
//    - postgres mounts the named volume dayflow-postgres at /var/lib/postgresql (the PostgreSQL 18
//      image layout), and the volume is declared;
//    - no service uses env_file, build, privileged, network_mode, pid, ipc, cap_add, devices,
//      userns_mode or extends;
//    - postgres sets POSTGRES_USER, POSTGRES_PASSWORD and POSTGRES_DB (non-empty);
//    - the postgres image equals POSTGRES_IMAGE in apps/backend/test/support/postgres.ts, read with
//      an anchored regular expression that must match exactly one line.
//    Messages name the setting, never a credential value.
// 2. `docker compose -f infrastructure/local/compose.yaml config --quiet` when Docker is installed.
//    Without Docker it prints a SKIPPED line and exits 0; --require-docker (CI) makes that a failure.
//
// --compose-database-url runs the static checks and then prints only the connection URL of the
// Compose postgres service (postgresql://<user>:<password>@127.0.0.1:<published port>/<db>) on
// stdout, for .github/ci/local-stack-smoke.sh. It runs no Docker step. Its placeholder
// credentials are non-secret and never deployed (AC-BE4).
//
// tools/ is not scanned by the boundary check, so this tool may read apps/backend files.
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { parseDocument } from 'yaml';

export const COMPOSE_FILE = 'infrastructure/local/compose.yaml';
export const POSTGRES_PIN_FILE = 'apps/backend/test/support/postgres.ts';

export const SKIPPED_LINE = 'SKIPPED: docker compose config (Docker not installed; CI runs it)';

const PROJECT_NAME = 'dayflow-local';
const SERVICES = ['mailpit', 'postgres'];
const TOP_LEVEL_KEYS = ['name', 'services', 'volumes'];
const FORBIDDEN_SERVICE_KEYS = [
  'env_file',
  'build',
  'privileged',
  'network_mode',
  'pid',
  'ipc',
  'cap_add',
  'devices',
  'userns_mode',
  'extends',
];
const PINNED_IMAGE = /^([a-z0-9]+(?:[._/-][a-z0-9]+)*):([A-Za-z0-9_][A-Za-z0-9_.-]*)@sha256:[0-9a-f]{64}$/;
const POSTGRES_TAG = /^18(?:\.[0-9]+)?$/;
const MAILPIT_TAG = /^v1(?:\.[0-9]+){0,2}$/;
const LOCAL_PORT = /^127\.0\.0\.1:([0-9]{1,5}):([0-9]{1,5})(?:\/tcp)?$/;
const POSTGRES_VOLUME = 'dayflow-postgres';
const POSTGRES_VOLUME_TARGET = '/var/lib/postgresql';
const MAILPIT_PORTS = ['1025:1025', '8025:8025'];
/** The one line that pins the image for the integration tests (agents/004 amendment, item 4). */
const POSTGRES_PIN_LINE = /^export const POSTGRES_IMAGE = '([^'\s]+)';\r?$/gm;

export interface Inputs {
  compose: string;
  postgresPin: string;
}

const POSTGRES_CREDENTIALS = ['POSTGRES_USER', 'POSTGRES_PASSWORD', 'POSTGRES_DB'] as const;

type Mapping = Record<string, unknown>;

function isMapping(value: unknown): value is Mapping {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** Returns the POSTGRES_IMAGE value, or an error when the pin line matches zero or several times. */
export function readPostgresPin(text: string): { image?: string; error?: string } {
  const matches = [...text.matchAll(POSTGRES_PIN_LINE)];
  if (matches.length !== 1) {
    return {
      error:
        `${POSTGRES_PIN_FILE} must hold exactly one line "export const POSTGRES_IMAGE = '<image>';" ` +
        `(found ${matches.length})`,
    };
  }
  return { image: matches[0]?.[1] ?? '' };
}

/** Service environment as a map; accepts the mapping and the KEY=VALUE list forms. */
function environmentOf(service: Mapping): Map<string, string> {
  const environment = new Map<string, string>();
  const raw = service.environment;
  if (Array.isArray(raw)) {
    for (const item of raw) {
      if (typeof item !== 'string') continue;
      const index = item.indexOf('=');
      if (index > 0) environment.set(item.slice(0, index), item.slice(index + 1));
    }
  } else if (isMapping(raw)) {
    for (const [key, value] of Object.entries(raw)) {
      if (value !== null && value !== undefined) environment.set(key, String(value));
    }
  }
  return environment;
}

/** Runs every static check; returns the problems found (empty when the stack is consistent). */
export function checkStatic(inputs: Inputs): string[] {
  const errors: string[] = [];
  const document = parseDocument(inputs.compose, { uniqueKeys: true, prettyErrors: false });
  if (document.errors.length > 0) {
    return document.errors.map((error) => `${COMPOSE_FILE} does not parse: ${error.message}`);
  }
  const root: unknown = document.toJS();
  if (!isMapping(root)) return [`${COMPOSE_FILE} must be a mapping`];

  for (const key of Object.keys(root)) {
    if (!TOP_LEVEL_KEYS.includes(key)) errors.push(`top-level key "${key}" is not allowed (only ${TOP_LEVEL_KEYS.join(', ')})`);
  }
  if (root.name !== PROJECT_NAME) errors.push(`the project name must be "${PROJECT_NAME}"`);

  const services = isMapping(root.services) ? root.services : {};
  const names = Object.keys(services).sort();
  if (names.join(',') !== SERVICES.join(',')) {
    errors.push(`services must be exactly ${SERVICES.join(' and ')} (found ${names.join(', ') || 'none'})`);
  }

  const hostPorts = new Map<string, Map<string, string>>(); // service -> container port -> host port
  for (const name of names) {
    const service = services[name];
    if (!isMapping(service)) {
      errors.push(`service ${name} must be a mapping`);
      continue;
    }
    for (const key of FORBIDDEN_SERVICE_KEYS) {
      if (key in service) errors.push(`service ${name} must not use ${key}`);
    }

    const image = typeof service.image === 'string' ? service.image : '';
    const pinned = PINNED_IMAGE.exec(image);
    if (pinned === null) {
      errors.push(`service ${name}: image must be pinned as <repository>:<tag>@sha256:<digest>`);
    } else if (name === 'postgres' && !(pinned[1] === 'postgres' && POSTGRES_TAG.test(pinned[2] ?? ''))) {
      errors.push('service postgres: image must be postgres:18.x (PostgreSQL 18, P-63)');
    } else if (name === 'mailpit' && !(pinned[1] === 'axllent/mailpit' && MAILPIT_TAG.test(pinned[2] ?? ''))) {
      errors.push('service mailpit: image must be axllent/mailpit:v1.x');
    }

    const ports = new Map<string, string>();
    const rawPorts = service.ports ?? [];
    if (!Array.isArray(rawPorts)) {
      errors.push(`service ${name}: ports must be a list`);
    } else {
      for (const port of rawPorts) {
        const match = typeof port === 'string' ? LOCAL_PORT.exec(port) : null;
        if (match === null) {
          errors.push(`service ${name}: port ${JSON.stringify(port)} must be "127.0.0.1:<host>:<container>"`);
        } else {
          ports.set(match[2] ?? '', match[1] ?? '');
        }
      }
    }
    hostPorts.set(name, ports);

    const healthcheck = service.healthcheck;
    const test = isMapping(healthcheck) ? healthcheck.test : undefined;
    const enabled =
      isMapping(healthcheck) &&
      healthcheck.disable !== true &&
      ((Array.isArray(test) && test.length > 1 && test[0] !== 'NONE') || (typeof test === 'string' && test.trim() !== ''));
    if (!enabled) errors.push(`service ${name} must have an enabled healthcheck with a test command`);
  }

  const mailpitPorts = hostPorts.get('mailpit');
  if (mailpitPorts !== undefined) {
    const mappings = [...mailpitPorts].map(([container, host]) => `${host}:${container}`).sort();
    if (mappings.join(',') !== MAILPIT_PORTS.join(',')) {
      errors.push(`service mailpit must publish exactly ${MAILPIT_PORTS.map((p) => `127.0.0.1:${p}`).join(' and ')}`);
    }
  }

  const postgres = isMapping(services.postgres) ? services.postgres : undefined;
  if (postgres !== undefined) {
    const volumes = Array.isArray(postgres.volumes) ? postgres.volumes : [];
    if (!volumes.includes(`${POSTGRES_VOLUME}:${POSTGRES_VOLUME_TARGET}`)) {
      errors.push(`service postgres must mount ${POSTGRES_VOLUME}:${POSTGRES_VOLUME_TARGET} (PostgreSQL 18 image layout)`);
    }
    if (!(isMapping(root.volumes) && POSTGRES_VOLUME in root.volumes)) {
      errors.push(`the volume ${POSTGRES_VOLUME} must be declared under top-level volumes`);
    }
  }

  // The settings --compose-database-url builds the connection URL from.
  if (postgres !== undefined) {
    const environment = environmentOf(postgres);
    for (const variable of POSTGRES_CREDENTIALS) {
      if ((environment.get(variable) ?? '') === '') errors.push(`service postgres must set ${variable}`);
    }
    if (hostPorts.get('postgres')?.get('5432') === undefined) {
      errors.push('service postgres must publish container port 5432 on 127.0.0.1');
    }
  }

  // One image pin for the local stack and the integration tests.
  const pin = readPostgresPin(inputs.postgresPin);
  if (pin.error !== undefined) {
    errors.push(pin.error);
  } else if (postgres !== undefined && postgres.image !== pin.image) {
    errors.push(`service postgres: image must equal POSTGRES_IMAGE in ${POSTGRES_PIN_FILE}`);
  }
  return errors;
}

/**
 * The URL of the Compose postgres service as the host sees it:
 * postgresql://<user>:<password>@127.0.0.1:<published port>/<database>, each part URL-encoded.
 * Undefined when the file does not parse or a part is missing; run checkStatic first for reasons.
 */
export function composeDatabaseUrl(compose: string): string | undefined {
  const document = parseDocument(compose, { uniqueKeys: true, prettyErrors: false });
  if (document.errors.length > 0) return undefined;
  const root: unknown = document.toJS();
  const services = isMapping(root) && isMapping(root.services) ? root.services : {};
  const postgres = services.postgres;
  if (!isMapping(postgres)) return undefined;
  const environment = environmentOf(postgres);
  const [user, password, database] = POSTGRES_CREDENTIALS.map((variable) => environment.get(variable) ?? '');
  let hostPort: string | undefined;
  for (const port of Array.isArray(postgres.ports) ? postgres.ports : []) {
    const match = typeof port === 'string' ? LOCAL_PORT.exec(port) : null;
    if (match?.[2] === '5432') hostPort = match[1];
  }
  if (!user || !password || !database || hostPort === undefined) return undefined;
  const encode = encodeURIComponent;
  return `postgresql://${encode(user)}:${encode(password)}@127.0.0.1:${hostPort}/${encode(database)}`;
}

export type DockerOutcome =
  | { kind: 'ok' }
  | { kind: 'skipped' }
  | { kind: 'failed'; message: string };

/** Runs `<docker> compose -f <file> config --quiet`; "skipped" when the command does not exist. */
export function composeConfig(root: string, docker = 'docker'): DockerOutcome {
  const result = spawnSync(docker, ['compose', '-f', COMPOSE_FILE, 'config', '--quiet'], {
    cwd: root,
    encoding: 'utf8',
  });
  if (result.error !== undefined) {
    if ((result.error as NodeJS.ErrnoException).code === 'ENOENT') return { kind: 'skipped' };
    return { kind: 'failed', message: `could not start ${docker}: ${result.error.message}` };
  }
  if (result.status !== 0) {
    return { kind: 'failed', message: `docker compose config --quiet failed (exit ${result.status ?? result.signal}): ${result.stderr.trim()}` };
  }
  return { kind: 'ok' };
}

const USAGE = 'usage: node tools/infra/check-local.ts [--require-docker] | --compose-database-url';

export function main(argv: readonly string[], root: string, docker = 'docker'): number {
  const printUrl = argv.length === 1 && argv[0] === '--compose-database-url';
  const requireDocker = argv.length === 1 && argv[0] === '--require-docker';
  if (!(argv.length === 0 || printUrl || requireDocker)) {
    console.error(`${USAGE} (got: ${argv.join(' ')})`);
    return 2;
  }

  let errors: string[];
  let compose = '';
  try {
    const read = (file: string): string => readFileSync(path.join(root, ...file.split('/')), 'utf8');
    compose = read(COMPOSE_FILE);
    errors = checkStatic({ compose, postgresPin: read(POSTGRES_PIN_FILE) });
  } catch (error) {
    errors = [(error as Error).message];
  }
  if (errors.length > 0) {
    for (const error of errors) console.error(`error: ${error}`);
    console.error(`${COMPOSE_FILE}: ${errors.length} problem(s).`);
    return 1;
  }

  if (printUrl) {
    // Only the URL goes to stdout, so a caller can capture it without echoing it.
    const url = composeDatabaseUrl(compose);
    if (url === undefined) {
      console.error(`error: ${COMPOSE_FILE}: could not build the postgres connection URL.`);
      return 1;
    }
    process.stdout.write(`${url}\n`);
    return 0;
  }
  console.log(`${COMPOSE_FILE}: static checks passed.`);

  const outcome = composeConfig(root, docker);
  if (outcome.kind === 'ok') {
    console.log('docker compose config --quiet: passed.');
    return 0;
  }
  if (outcome.kind === 'skipped') {
    if (requireDocker) {
      console.error('error: Docker is not installed, and --require-docker was given.');
      return 1;
    }
    console.log(SKIPPED_LINE);
    return 0;
  }
  console.error(`error: ${outcome.message}`);
  return 1;
}

if (import.meta.main) {
  process.exitCode = main(process.argv.slice(2), path.resolve(import.meta.dirname, '..', '..'));
}
