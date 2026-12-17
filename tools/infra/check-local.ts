// Local stack check (Kordrun command "infra-local-validate", `pnpm run infra:validate`).
//
// Usage: node tools/infra/check-local.ts [--require-docker]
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
//    - user, password, database and host port agree with DATABASE_URL in apps/backend/.env.example;
//    - the postgres image equals POSTGRES_IMAGE in apps/backend/test/support/postgres.ts, read with
//      an anchored regular expression that must match exactly one line.
//    Messages name the setting, never a credential value.
// 2. `docker compose -f infrastructure/local/compose.yaml config --quiet` when Docker is installed.
//    Without Docker it prints a SKIPPED line and exits 0; --require-docker (CI) makes that a failure.
//
// tools/ is not scanned by the boundary check, so this tool may read apps/backend files.
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { parseDocument } from 'yaml';

export const COMPOSE_FILE = 'infrastructure/local/compose.yaml';
export const ENV_EXAMPLE_FILE = 'apps/backend/.env.example';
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
  envExample: string;
  postgresPin: string;
}

type Mapping = Record<string, unknown>;

function isMapping(value: unknown): value is Mapping {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** Reads KEY=VALUE lines (comments and blank lines ignored; one pair of quotes removed). */
export function parseEnvFile(text: string): Map<string, string> {
  const values = new Map<string, string>();
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.trim();
    if (line === '' || line.startsWith('#')) continue;
    const match = /^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/.exec(line);
    if (match === null) continue;
    let value = match[2] ?? '';
    const quoted = /^(['"])(.*)\1$/.exec(value);
    if (quoted !== null) value = quoted[2] ?? '';
    values.set(match[1] ?? '', value);
  }
  return values;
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

  // Agreement with the backend's documented local settings.
  const databaseUrl = parseEnvFile(inputs.envExample).get('DATABASE_URL');
  let url: URL | undefined;
  try {
    url = databaseUrl === undefined ? undefined : new URL(databaseUrl);
  } catch {
    url = undefined;
  }
  if (url === undefined || (url.protocol !== 'postgresql:' && url.protocol !== 'postgres:')) {
    errors.push(`${ENV_EXAMPLE_FILE} must set DATABASE_URL to a postgresql:// URL`);
  } else if (postgres !== undefined) {
    const environment = environmentOf(postgres);
    const expected: [string, string, string][] = [
      ['POSTGRES_USER', decodeURIComponent(url.username), 'user'],
      ['POSTGRES_PASSWORD', decodeURIComponent(url.password), 'password'],
      ['POSTGRES_DB', decodeURIComponent(url.pathname.replace(/^\//, '')), 'database'],
    ];
    for (const [variable, value, part] of expected) {
      if (value === '' || environment.get(variable) !== value) {
        errors.push(`service postgres: ${variable} must equal the DATABASE_URL ${part} in ${ENV_EXAMPLE_FILE}`);
      }
    }
    if (url.hostname !== '127.0.0.1' && url.hostname !== 'localhost') {
      errors.push(`${ENV_EXAMPLE_FILE}: DATABASE_URL must point at 127.0.0.1`);
    }
    const hostPort = hostPorts.get('postgres')?.get('5432');
    if (hostPort === undefined) {
      errors.push('service postgres must publish container port 5432 on 127.0.0.1');
    } else if (url.port !== hostPort) {
      errors.push(`service postgres: host port ${hostPort} must equal the DATABASE_URL port in ${ENV_EXAMPLE_FILE}`);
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

export function main(argv: readonly string[], root: string, docker = 'docker'): number {
  const requireDocker = argv.includes('--require-docker');
  const unknown = argv.filter((argument) => argument !== '--require-docker');
  if (unknown.length > 0) {
    console.error(`usage: node tools/infra/check-local.ts [--require-docker] (unknown: ${unknown.join(' ')})`);
    return 2;
  }

  let errors: string[];
  try {
    const read = (file: string): string => readFileSync(path.join(root, ...file.split('/')), 'utf8');
    errors = checkStatic({
      compose: read(COMPOSE_FILE),
      envExample: read(ENV_EXAMPLE_FILE),
      postgresPin: read(POSTGRES_PIN_FILE),
    });
  } catch (error) {
    errors = [(error as Error).message];
  }
  if (errors.length > 0) {
    for (const error of errors) console.error(`error: ${error}`);
    console.error(`${COMPOSE_FILE}: ${errors.length} problem(s).`);
    return 1;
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
