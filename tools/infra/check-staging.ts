// Private staging check (Kordrun command "infra-validate", `pnpm run infra:staging:validate`).
//
// Usage: node tools/infra/check-staging.ts [--require-docker]
//
// 1. Static checks of infrastructure/staging (no Docker, no network, no secret needed):
//    - Compose: exactly the expected services, networks, fixed addresses and mounts; only allowed
//      keys, so no privileged mode, host network or published port (one overlay publishes the
//      backend on 127.0.0.1); every container hardened and limited; images by required variable;
//    - Dockerfiles: base images pinned by digest and equal to the versions the repository tests
//      with, an unprivileged user, a deny-all .dockerignore;
//    - configuration: every variable of config.ts is set or an accepted default, every template
//      variable has a source, no placeholder is a valid value, mail uses 587 with STARTTLS;
//    - public repository (B18): no key, secret-shaped value, account ID, mail address, public IP
//      address or foreign host name in any staging file, the deployment or the CI rehearsal;
//    - migrations: each one is classified in schema-compat.txt (B19) and is one transaction;
//    - proxy limits not below the backend limits; IAM without wildcards outside a short list;
//    - monitoring: exact log filters for messages the source really logs, every alarm has a source
//      and reports, no published value is unwatched;
//    - scripts: LF, strict mode, no tracing, nothing that deletes a volume or a directory tree.
//    Messages name the file and the setting, never a found value.
// 2. `docker compose config --quiet` for both proxy variants, with and without the CloudWatch
//    overlay, and for the restore project, when Docker is installed. CI passes --require-docker.
import { spawnSync } from 'node:child_process';
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { parseDocument } from 'yaml';
import { POSTGRES_PIN_FILE, readPostgresPin } from './check-local.ts';

export const STAGING = 'infrastructure/staging';
export const SKIPPED_LINE = 'SKIPPED: docker compose config for staging (Docker not installed; CI runs it)';
const DEPLOYMENT = '.github/workflows/deploy-staging.yml';
const REHEARSAL = '.github/ci/staging';
const CONFIG = 'apps/backend/src/config/config.ts';
const BODY_LIMITS = 'apps/backend/src/configure-app.ts';
const MIGRATIONS = 'apps/backend/prisma/migrations';
/** Where the messages of the log filters come from. */
const LOG_SOURCES = [
  'apps/backend/src/purge.ts',
  'apps/backend/src/mail/mail.service.ts',
  'apps/backend/src/migration/cleanup.scheduler.ts',
  'apps/backend/src/migration/cleanup.service.ts',
  'apps/backend/src/sync/retention.scheduler.ts',
  'apps/backend/src/sync/retention.service.ts',
];
const OUTSIDE = [POSTGRES_PIN_FILE, CONFIG, BODY_LIMITS, '.node-version', 'package.json', ...LOG_SOURCES];

/** Repository path to text, and the names of the migration directories. */
export interface Inputs {
  files: Record<string, string>;
  migrations: readonly string[];
}

type Mapping = Record<string, unknown>;
const isMapping = (value: unknown): value is Mapping => typeof value === 'object' && value !== null && !Array.isArray(value);
const mapping = (value: unknown): Mapping => (isMapping(value) ? value : {});
const list = (value: unknown): unknown[] => (Array.isArray(value) ? value : value === undefined ? [] : [value]);
const same = (left: unknown, right: unknown): boolean => JSON.stringify(left) === JSON.stringify(right);
const lines = (text: string): string[] => text.split('\n').filter((line) => line !== '' && !line.startsWith('#'));

export function readInputs(root: string): Inputs {
  const files: Record<string, string> = {};
  const read = (file: string): string => readFileSync(path.join(root, ...file.split('/')), 'utf8');
  const walk = (directory: string): void => {
    for (const entry of readdirSync(path.join(root, ...directory.split('/')), { withFileTypes: true })) {
      const file = `${directory}/${entry.name}`;
      if (entry.isDirectory()) walk(file);
      else files[file] = read(file);
    }
  };
  walk(STAGING);
  walk(REHEARSAL);
  for (const name of readdirSync(path.join(root, '.github', 'ci'))) {
    if (/^staging-.*\.sh$/.test(name)) files[`.github/ci/${name}`] = read(`.github/ci/${name}`);
  }
  for (const file of [DEPLOYMENT, ...OUTSIDE]) files[file] = read(file).replaceAll('\r\n', '\n');
  const migrations = readdirSync(path.join(root, ...MIGRATIONS.split('/')), { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name);
  for (const name of migrations) files[`${MIGRATIONS}/${name}/migration.sql`] = read(`${MIGRATIONS}/${name}/migration.sql`).replaceAll('\r\n', '\n');
  return { files, migrations };
}

// ---- Compose ------------------------------------------------------------------------------------

const RUNTIME = '${DAYFLOW_RUNTIME_DIR:?}';
const POSTGRES_IMAGE = '${DAYFLOW_POSTGRES_IMAGE:?set in host.env}';
const BACKEND_IMAGE = '${DAYFLOW_BACKEND_IMAGE:?use bin/deploy.sh}';
const SERVICE_KEYS = [
  'init', 'read_only', 'cap_drop', 'security_opt', 'pids_limit', 'mem_limit', 'shm_size', 'stop_grace_period', 'logging', 'image', 'user',
  'restart', 'tmpfs', 'environment', 'env_file', 'volumes', 'networks', 'healthcheck', 'depends_on', 'profiles', 'command',
];

interface Service {
  image: string;
  user: string;
  networks: Mapping;
  /** Long-running services restart after a crash and have a healthcheck; jobs have neither. */
  kind: 'service' | 'job' | 'copy';
  mounts?: string[];
  envFile?: string;
  environment?: Mapping;
  /** Fixed parts of the command; the image's command when absent. */
  command?: string[];
}

const database = (directory: string, hba: string): string[] => [
  `${directory} -> /var/lib/postgresql`,
  `${RUNTIME}/${hba} -> /etc/dayflow/pg_hba.conf:ro`,
  `${RUNTIME}/database-password -> /etc/dayflow/database-password:ro`,
  `${RUNTIME}/pgbackrest.conf -> /etc/pgbackrest/pgbackrest.conf:ro`,
];
const at = (prefix: string, host: number): Mapping => ({ private: { ipv4_address: `\${DAYFLOW_${prefix}_PREFIX:?}.${host}` } });
const backend = { image: BACKEND_IMAGE, user: '1000:1000', envFile: 'backend.env' };
const postgres = { image: POSTGRES_IMAGE, user: '999:999' };

const PROJECTS: Record<string, { name: string; services: Record<string, Service>; networks: string[] }> = {
  'compose.yaml': {
    name: 'dayflow-staging',
    services: {
      postgres: {
        ...postgres,
        kind: 'service',
        networks: { ...at('PRIVATE', 2), egress: {} },
        mounts: database('${DAYFLOW_PG_DIR:?}', 'pg_hba.conf'),
        environment: { POSTGRES_PASSWORD_FILE: '/etc/dayflow/database-password' },
      },
      backend: { ...backend, kind: 'service', networks: { ...at('PRIVATE', 10), edge: {} } },
      migrate: {
        ...backend,
        kind: 'job',
        envFile: 'migrate.env',
        networks: at('PRIVATE', 11),
        command: ['node', 'node_modules/prisma/build/index.js', 'migrate', 'deploy'],
      },
      purge: { ...backend, kind: 'job', networks: at('PRIVATE', 12), command: ['node', 'dist/purge.js'] },
    },
    networks: ['private', 'egress', 'edge'],
  },
  'compose.restore.yaml': {
    name: 'dayflow-restore',
    services: {
      restore: { ...postgres, kind: 'job', networks: { egress: {} }, mounts: database('${DAYFLOW_RESTORE_DIR:?}', 'pg_hba.restore.conf') },
      postgres: {
        ...postgres,
        kind: 'copy',
        networks: { ...at('RESTORE', 2), egress: {} },
        mounts: database('${DAYFLOW_RESTORE_DIR:?}', 'pg_hba.restore.conf'),
        // Without this the copy would write its WAL into the live backup repository.
        command: ['postgres', '-c', 'config_file=/etc/dayflow/postgresql.conf', '-c', 'archive_mode=off'],
      },
      // No way out: it holds the real mail configuration.
      backend: { ...backend, kind: 'copy', networks: at('RESTORE', 10) },
    },
    networks: ['private', 'egress'],
  },
};

const LOGGING = {
  logging: {
    driver: 'awslogs',
    options: {
      'awslogs-region': '${DAYFLOW_REGION:?}',
      'awslogs-group': '${DAYFLOW_LOG_GROUP:?}',
      tag: '{{.Name}}/{{.ID}}',
      mode: 'non-blocking',
      'max-buffer-size': '4m',
    },
  },
};
/** The overlays hold these values and nothing else. */
const OVERLAYS: Record<string, Mapping> = {
  'compose.proxy-host.yaml': { services: { backend: { ports: ['127.0.0.1:${DAYFLOW_BACKEND_PORT:?}:3000'] } } },
  'compose.proxy-network.yaml': {
    services: { backend: { networks: { proxy: { aliases: ['dayflow-backend'] } } } },
    networks: { proxy: { name: '${DAYFLOW_PROXY_NETWORK:?}', external: true } },
  },
  'compose.aws.yaml': { services: { backend: LOGGING, migrate: LOGGING, purge: LOGGING } },
};

function checkService(where: string, service: Mapping, expected: Service): string[] {
  const errors: string[] = [];
  const must = (ok: boolean, message: string): void => {
    if (!ok) errors.push(`${where}: ${message}`);
  };
  for (const key of Object.keys(service)) must(SERVICE_KEYS.includes(key), `${key} is not allowed`);
  must(service.image === expected.image, `image must be ${expected.image}`);
  must(service.user === expected.user, `user must be "${expected.user}"`);
  must(service.init === true && service.read_only === true, 'init and read_only must be true');
  must(same(service.cap_drop, ['ALL']), 'cap_drop must be [ALL]');
  must(same(service.security_opt, ['no-new-privileges:true']), 'security_opt must be no-new-privileges:true');
  must(typeof service.pids_limit === 'number' && service.pids_limit > 0, 'pids_limit must be set');
  must(/^[1-9][0-9]*m$/.test(String(service.mem_limit)), 'mem_limit must be set in megabytes');
  // The backend finishes its requests for up to 60 s after SIGTERM.
  must(Number(/^([0-9]+)s$/.exec(String(service.stop_grace_period))?.[1] ?? 0) >= 75, 'stop_grace_period must be at least 75s');
  const logging = mapping(service.logging);
  must(logging.driver === 'json-file' && 'max-size' in mapping(logging.options) && 'max-file' in mapping(logging.options), 'logs must be limited');

  must(same(service.networks, expected.networks), 'the networks or fixed addresses differ from the reviewed ones');
  const mounts = list(service.volumes).map((volume) => {
    if (!isMapping(volume)) return volume;
    const safe = volume.type === 'bind' && mapping(volume.bind).create_host_path === false;
    return `${String(volume.source)}${safe ? ' ->' : ' (may be created) ->'} ${String(volume.target)}${volume.read_only === true ? ':ro' : ''}`;
  });
  must(same(mounts, expected.mounts ?? []), 'the mounts differ from the reviewed ones');
  must(same(service.environment, expected.environment), 'environment must not hold other values (secrets come from files)');
  const envFile = expected.envFile === undefined ? undefined : [{ path: `${RUNTIME}/${expected.envFile}`, format: 'raw' }];
  must(same(service.env_file, envFile), 'env_file must be the rendered file with format raw');
  must(same(service.command, expected.command), 'the command differs from the reviewed one');

  const health = mapping(service.healthcheck);
  if (expected.kind === 'job') {
    must(!('restart' in service) && !('healthcheck' in service) && same(service.profiles, ['jobs']), 'a job must not restart and belongs to the profile jobs');
  } else {
    must(Array.isArray(health.test) && health.disable !== true, 'a healthcheck is required');
    // Never "always": Docker would start it before the secrets are rendered after a reboot.
    must(service.restart === (expected.kind === 'service' ? 'on-failure' : undefined), 'the restart policy differs from the reviewed one');
  }
  return errors;
}

function parseYaml(file: string, text: string, errors: string[]): Mapping {
  const document = parseDocument(text, { uniqueKeys: true, prettyErrors: false, merge: true });
  for (const error of document.errors) errors.push(`${file} does not parse: ${error.message}`);
  return document.errors.length > 0 ? {} : mapping(document.toJS());
}

/** Drops the x- templates, which the anchors have already filled in. */
const withoutTemplates = (root: Mapping): Mapping => Object.fromEntries(Object.entries(root).filter(([key]) => !key.startsWith('x-')));

function checkCompose(files: Record<string, string>): string[] {
  const errors: string[] = [];
  for (const [file, expected] of Object.entries(PROJECTS)) {
    const root = withoutTemplates(parseYaml(file, files[`${STAGING}/${file}`] ?? '', errors));
    if (!same(Object.keys(root).sort(), ['name', 'networks', 'services'])) errors.push(`${file}: only name, services and networks are allowed`);
    if (root.name !== expected.name) errors.push(`${file}: the project name must be ${expected.name}`);
    const services = mapping(root.services);
    if (!same(Object.keys(services).sort(), Object.keys(expected.services).sort())) {
      errors.push(`${file}: services must be exactly ${Object.keys(expected.services).join(', ')}`);
    }
    for (const [name, service] of Object.entries(expected.services)) {
      if (name in services) errors.push(...checkService(`${file} ${name}`, mapping(services[name]), service));
    }
    const networks = mapping(root.networks);
    if (!same(Object.keys(networks), expected.networks)) errors.push(`${file}: networks must be exactly ${expected.networks.join(', ')}`);
    if (mapping(networks.private).internal !== true) errors.push(`${file}: the network private must be internal`);
  }
  for (const [file, expected] of Object.entries(OVERLAYS)) {
    const root = withoutTemplates(parseYaml(file, files[`${STAGING}/${file}`] ?? '', errors));
    if (!same(root, expected)) errors.push(`${file}: differs from the reviewed overlay (tools/infra/check-staging.ts)`);
  }

  // Every variable is a documented host setting or part of the recorded release.
  const known = new Set([...(files[`${STAGING}/host.env.example`] ?? '').matchAll(/^#?(DAYFLOW_[A-Z_]+)=/gm)].map((match) => match[1]));
  for (const name of ['DAYFLOW_BACKEND_IMAGE', 'DAYFLOW_PG_DIR', 'DAYFLOW_RESTORE_DIR']) known.add(name);
  for (const file of [...Object.keys(PROJECTS), ...Object.keys(OVERLAYS)]) {
    for (const [, name, rest] of (files[`${STAGING}/${file}`] ?? '').matchAll(/(?<!\$)\$\{([A-Za-z_]+)([^}]*)\}/g)) {
      if (!known.has(name)) errors.push(`${file}: ${name} is missing in host.env.example`);
      if (!rest?.startsWith(':?')) errors.push(`${file}: ${name} must be required (:?)`);
    }
  }
  return errors;
}

// ---- Images -------------------------------------------------------------------------------------

function checkImages(files: Record<string, string>): string[] {
  const errors: string[] = [];
  const backendFile = files[`${STAGING}/backend.Dockerfile`] ?? '';
  const postgresFile = files[`${STAGING}/postgres.Dockerfile`] ?? '';
  for (const [name, text] of [['backend.Dockerfile', backendFile], ['postgres.Dockerfile', postgresFile]] as const) {
    const stages = new Set<string>();
    for (const [, image = '', stage] of text.matchAll(/^FROM (\S+)(?: AS (\S+))?$/gm)) {
      if (!stages.has(image) && !/^[a-z0-9./-]+:[A-Za-z0-9_.-]+@sha256:[0-9a-f]{64}$/.test(image)) {
        errors.push(`${name}: every base image must be pinned as <repository>:<tag>@sha256:<digest>`);
      }
      if (stage !== undefined) stages.add(stage);
    }
    const user = [...text.matchAll(/^USER (\S+)$/gm)].at(-1)?.[1];
    if (user === undefined || user === 'root' || user === '0') errors.push(`${name}: the last USER must be unprivileged`);
    if (/^(?:ARG|ENV) .*(?:PASSWORD|SECRET|TOKEN|DATABASE_URL)/m.test(text)) errors.push(`${name}: no secret in ARG or ENV`);
  }
  const node = (files['.node-version'] ?? '').trim();
  if (!backendFile.includes(`\nFROM node:${node}-`)) errors.push(`backend.Dockerfile: the Node version must equal .node-version (${node})`);
  const manager = String(mapping(JSON.parse(files['package.json'] ?? '{}')).packageManager);
  if (!backendFile.includes(`npm install --global ${manager}\n`)) errors.push(`backend.Dockerfile: the pnpm version must equal packageManager (${manager})`);
  const pin = readPostgresPin(files[POSTGRES_PIN_FILE] ?? '');
  if (pin.error !== undefined) errors.push(pin.error);
  else if (!postgresFile.includes(`\nFROM ${pin.image}\n`)) errors.push(`postgres.Dockerfile: the base must equal POSTGRES_IMAGE in ${POSTGRES_PIN_FILE}`);

  const ignore = lines(files[`${STAGING}/backend.Dockerfile.dockerignore`] ?? '');
  if (ignore[0] !== '*') errors.push('backend.Dockerfile.dockerignore: the first rule must exclude everything (*)');
  for (const rule of ['**/.env', '**/.env.*']) {
    if (ignore.indexOf(rule) < ignore.findLastIndex((line) => line.startsWith('!'))) errors.push(`backend.Dockerfile.dockerignore: ${rule} must follow every ! rule`);
  }
  return errors;
}

// ---- Configuration ------------------------------------------------------------------------------

/** Variables of config.ts whose default is right for staging. */
const ACCEPTED_DEFAULTS = [
  'READINESS_TIMEOUT_MS', 'SYNC_RETENTION_DAYS', 'SYNC_TRANSACTION_TIMEOUT_MS', 'SYNC_MAX_BATCH_WORK', 'SYNC_RETENTION_INTERVAL_MINUTES',
  'MIGRATION_MAX_UPLOAD_BYTES', 'MIGRATION_MAX_CHUNK_BYTES', 'MIGRATION_COMMIT_TIMEOUT_MS', 'MIGRATION_CLEANUP_INTERVAL_MINUTES',
];
/** Template variables that bin/render-config.sh takes from host.env. */
const HOST_VARIABLES = [
  'SMTP_HOST', 'TRUSTED_PROXY', 'REGION', 'PREFIX', 'BACKUP_BUCKET', 'BACKUP_ENDPOINT', 'BACKUP_PORT', 'BACKUP_URI_STYLE', 'BACKUP_CA_FILE',
];
const CONSUMERS = ['backend', 'migrate', 'purge', 'postgres'];

export interface Parameter {
  name: string;
  type: string;
  required: boolean;
  variable: string;
  pattern: RegExp;
}

export function readInventory(text: string, errors: string[] = []): Parameter[] {
  const parameters: Parameter[] = [];
  for (const line of lines(text)) {
    const [name = '', type = '', required = '', variable = '', consumers = '', pattern = '', placeholder = '', rotation = '', ...rest] = line.split('\t');
    const wrong = (message: string): void => void errors.push(`parameters.tsv ${name}: ${message}`);
    if (rotation === '' || rest.length > 0) wrong('needs exactly 8 columns');
    if (!/^[a-z][a-z0-9-]*$/.test(name) || !/^[A-Z][A-Z_]*$/.test(variable)) wrong('invalid name or variable');
    if (parameters.some((other) => other.name === name || other.variable === variable)) wrong('listed twice');
    // Only a public identifier may be readable without decryption.
    if (type !== (name === 'google-web-client-id' ? 'String' : 'SecureString')) wrong('the type must be SecureString');
    if (required !== 'yes' && required !== 'no') wrong('required must be yes or no');
    if (consumers.split(', ').some((consumer) => !CONSUMERS.includes(consumer))) wrong(`consumers must be from ${CONSUMERS.join(', ')}`);
    if (!pattern.startsWith('^') || !pattern.endsWith('$')) wrong('the pattern must be anchored');
    const expression = new RegExp(pattern);
    if (!placeholder.includes('<') || expression.test(placeholder)) wrong('the placeholder must look like one and must not be a valid value');
    parameters.push({ name, type, required: required === 'yes', variable, pattern: expression });
  }
  return parameters;
}

function checkConfiguration(files: Record<string, string>): string[] {
  const errors: string[] = [];
  const inventory = readInventory(files[`${STAGING}/parameters.tsv`] ?? '', errors);
  const template = new Map(
    lines(files[`${STAGING}/config/backend.env.template`] ?? '').map((line) => {
      const index = line.indexOf('=');
      return [line.slice(0, index), line.slice(index + 1)] as const;
    }),
  );
  const variables = new Set([...(files[CONFIG] ?? '').matchAll(/env\['([A-Z_]+)'\]/g)].map((match) => match[1] ?? ''));
  if (variables.size === 0) errors.push(`${CONFIG}: no variables found`);
  for (const name of variables) {
    if (template.has(name) === ACCEPTED_DEFAULTS.includes(name)) {
      errors.push(`backend.env.template: ${name} must either be set or be an accepted default (tools/infra/check-staging.ts)`);
    }
  }
  for (const name of template.keys()) if (!variables.has(name)) errors.push(`backend.env.template: ${name} is unknown to ${CONFIG}`);
  for (const [name, value] of [['SMTP_PORT', '587'], ['SMTP_SECURITY', 'starttls'], ['TRUSTED_PROXY_ADDRESSES', '@TRUSTED_PROXY@']] as const) {
    if (template.get(name) !== value) errors.push(`backend.env.template: ${name} must be ${value}`);
  }

  const known = new Set([...inventory.map((parameter) => parameter.variable), ...HOST_VARIABLES]);
  const used = new Set<string>();
  for (const [file, text] of Object.entries(files)) {
    if (!file.startsWith(STAGING) || !file.endsWith('.template')) continue;
    for (const [, name = ''] of lines(text).join('\n').matchAll(/@([A-Z_]+)@/g)) {
      used.add(name);
      if (!known.has(name)) errors.push(`${file.slice(STAGING.length + 1)}: @${name}@ has no source`);
    }
  }
  for (const name of known) if (!used.has(name)) errors.push(`no template uses ${name}`);

  // A copy that nobody edited must be refused, so every owner value is a placeholder.
  const host = files[`${STAGING}/host.env.example`] ?? '';
  for (const name of ['REGION', 'ALERT_TOPIC_ARN', 'BACKEND_REPOSITORY', 'POSTGRES_IMAGE', 'BACKUP_BUCKET', 'BACKUP_ENDPOINT']) {
    if (!new RegExp(`^DAYFLOW_${name}=.*<[a-z0-9-]+>`, 'm').test(host)) errors.push(`host.env.example: DAYFLOW_${name} must be a placeholder`);
  }
  const hba = lines(files[`${STAGING}/postgres/pg_hba.conf.template`] ?? '').map((line) => line.split(/\s+/).join(' '));
  const rules = [
    'local all postgres peer',
    ...[10, 11, 12].map((address) => `host dayflow dayflow @PREFIX@.${address}/32 scram-sha-256`),
    'host all all 0.0.0.0/0 reject',
    'host all all ::/0 reject',
  ];
  if (!same(hba, rules)) errors.push('pg_hba.conf.template: only the backend and the two jobs may connect');
  const settings = lines(files[`${STAGING}/postgres/postgresql.conf`] ?? '');
  for (const setting of ["archive_mode = 'on'", "archive_timeout = '300s'", "log_statement = 'none'", "log_min_error_statement = 'panic'", "log_error_verbosity = 'terse'"]) {
    if (!settings.includes(setting)) errors.push(`postgresql.conf: ${setting} is required`);
  }
  const backups = lines(files[`${STAGING}/postgres/pgbackrest.conf.template`] ?? '');
  for (const setting of ['repo1-cipher-type=aes-256-cbc', 'repo1-retention-full-type=time', 'repo1-retention-full=14']) {
    if (!backups.includes(setting)) errors.push(`pgbackrest.conf.template: ${setting} is required`);
  }
  if (backups.some((line) => line.startsWith('archive-push-queue-max'))) errors.push('pgbackrest.conf.template: archive-push-queue-max would drop WAL');
  return errors;
}

// ---- Public repository (B18) --------------------------------------------------------------------

const HOSTS = [
  /^ghcr\.io$/,
  /^dayflow-api\.mihaylov\.io$/, /^smtp\.gmail\.com$/, /(?:^|\.)amazonaws\.com$/, /^apps\.googleusercontent\.com$/, /^token\.actions\.githubusercontent\.com$/,
  /^(?:apt-archive|www)\.postgresql\.org$/, /^docs\.aws\.amazon\.com$/, /^github\.com$/, /^pgbackrest\.org$/, /^www\.prisma\.io$/, /^hub\.docker\.com$/, /^myaccount\.google\.com$/,
];
const PRIVATE_ADDRESS = /^(?:0\.|10\.|127\.|169\.254\.|192\.168\.|172\.(?:1[6-9]|2[0-9]|3[01])\.)/;

/** What must never stand in a public file. Returns the kinds found, never the value. */
export function scanLine(line: string): string[] {
  const found: string[] = [];
  if (/-----BEGIN|\b(?:AKIA|ASIA)[A-Z0-9]{16}\b|\bgh[pousr]_[A-Za-z0-9]{20,}|\bGOCSPX-/.test(line)) found.push('a key or token');
  if (/(?<!sha256:)(?<![0-9a-f])[0-9a-fA-F]{64}(?![0-9a-f])/.test(line)) found.push('a secret-shaped value (64 hex digits)');
  if (/:\/\/[^\s:/@<]+:[^\s@<$]+@/.test(line)) found.push('a URL with a password');
  if (/(?<![0-9A-Za-z.])[0-9]{12}(?![0-9])/.test(line)) found.push('an AWS account ID');
  for (const [, domain = ''] of line.matchAll(/[A-Za-z0-9._+-]+@([A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[a-z]{2,})\b/g)) {
    if (!/\.(?:invalid|service|timer)$/.test(domain)) found.push('a mail address');
  }
  for (const [address] of line.matchAll(/(?<![0-9.])(?:[0-9]{1,3}\.){3}[0-9]{1,3}(?![0-9.])/g)) {
    if (!PRIVATE_ADDRESS.test(address)) found.push('a public IP address');
  }
  for (const [name] of line.matchAll(/(?<![A-Za-z0-9@.-])(?:[A-Za-z0-9-]+\.)+(?:com|org|net|io|dev|eu|bg|de|cloud|app)(?![A-Za-z0-9.-]*[A-Za-z0-9])/g)) {
    if (!HOSTS.some((host) => host.test(name))) found.push('a host name that is not on the list');
  }
  return found;
}

function checkPublic(files: Record<string, string>): string[] {
  return Object.entries(files)
    .filter(([file]) => file.startsWith(`${STAGING}/`) || file.startsWith('.github/'))
    .flatMap(([file, text]) => text.split('\n').flatMap((line, index) => scanLine(line).map((kind) => `${file}:${index + 1} holds ${kind} (B18)`)));
}

// ---- Migrations, proxy --------------------------------------------------------------------------

/**
 * Prisma sends the statements one by one. Only a transaction of its own makes a migration "all or
 * nothing", and RECOVERY.md builds on that. The first migration has none and needs none: of its two
 * statements the first, CREATE SCHEMA IF NOT EXISTS, changes nothing.
 */
const FIRST_MIGRATION = '20261217000000_init';
function isOneTransaction(sql: string): boolean {
  const code = sql.replace(/^\s*--.*$/gm, '').trim();
  return /^BEGIN;/.test(code) && /\nCOMMIT;$/.test(code) && (code.match(/^\s*(?:BEGIN|START TRANSACTION|COMMIT|ROLLBACK)\b[^;]*;/gim) ?? []).length === 2;
}

function checkMigrations({ files, migrations }: Inputs): string[] {
  const errors: string[] = [];
  const classified = new Map<string, number>();
  for (const line of lines(files[`${STAGING}/schema-compat.txt`] ?? '')) {
    const name = /^(?:compatible|breaking) ([0-9]{14}_[a-z0-9_]+)$/.exec(line)?.[1];
    if (name === undefined) errors.push(`schema-compat.txt: "${line}" is not "<compatible|breaking> <migration>"`);
    else classified.set(name, (classified.get(name) ?? 0) + 1);
  }
  for (const name of migrations) if (classified.get(name) !== 1) errors.push(`schema-compat.txt: classify the migration ${name} exactly once (B19)`);
  for (const name of migrations) {
    const sql = files[`${MIGRATIONS}/${name}/migration.sql`];
    if (sql !== undefined && name !== FIRST_MIGRATION && !isOneTransaction(sql)) {
      errors.push(`${name}: BEGIN; must open the migration and COMMIT; must end it, or a failure leaves half of it (RECOVERY.md, a migration did not finish)`);
    }
  }
  for (const name of classified.keys()) if (!migrations.includes(name)) errors.push(`schema-compat.txt: the migration ${name} does not exist`);
  return errors;
}

function checkProxy(files: Record<string, string>): string[] {
  const errors: string[] = [];
  const text = files[`${STAGING}/proxy/nginx.conf.example`] ?? '';
  const config = files[CONFIG] ?? '';
  const location = (route: string): string => new RegExp(`location (?:= )?${route} \\{([^}]*)\\}`).exec(text)?.[1] ?? '';
  const megabytes = (block: string): number => Number(/client_max_body_size ([0-9]+)m;/.exec(block)?.[1] ?? 0) * 1024 * 1024;
  const push = Number(/SYNC_PUSH_BODY_LIMIT = '([0-9]+)mb'/.exec(files[BODY_LIMITS] ?? '')?.[1] ?? 'NaN') * 1024 * 1024;
  const chunk = Number((/MIGRATION_MAX_CHUNK_BYTES: integer\([^,]+, ([0-9_]+)\)/.exec(config)?.[1] ?? 'NaN').replaceAll('_', ''));
  const commit = Number(/MIGRATION_COMMIT_TIMEOUT_MS: '([0-9]+)'/.exec(config)?.[1] ?? 'NaN') / 1000;
  if (!(megabytes(location('/v1/sync/push')) > push)) errors.push('nginx.conf.example: /v1/sync/push must accept the largest push');
  if (!(megabytes(location('/v1/migration/')) > chunk)) errors.push('nginx.conf.example: /v1/migration/ must accept the largest chunk');
  if (!(Number(/proxy_read_timeout ([0-9]+)s;/.exec(location('/v1/migration/'))?.[1] ?? 0) > commit)) {
    errors.push('nginx.conf.example: /v1/migration/ must wait longer than a commit may run');
  }
  if (!text.includes('proxy_set_header X-Forwarded-For $remote_addr;') || text.includes('$proxy_add_x_forwarded_for')) {
    errors.push('nginx.conf.example: X-Forwarded-For must be the connecting peer only');
  }
  if ([...text.matchAll(/^\s*listen (.*);$/gm)].some((match) => match[1] !== '443 ssl')) errors.push('nginx.conf.example: only 443 ssl may be used');
  return errors;
}

// ---- AWS ----------------------------------------------------------------------------------------

/** Actions for which AWS offers no narrower resource, or where a condition narrows it. */
const ANY_RESOURCE = ['ecr:GetAuthorizationToken', 'ssm:GetCommandInvocation', 'cloudwatch:PutMetricData'];
const FILTER = /^\{ \$\.(?:level|msg|event) = "[^"*]+"(?: \|\| \$\.(?:level|msg|event) = "[^"*]+")* \}$/;
const NAMESPACE = 'Dayflow/Staging';
/** Published for the owner to look at, without an alarm of its own. */
const UNWATCHED = ['BackupSuccess', 'RecoveryWindowDays'];

/** The filter patterns of monitoring.yaml by metric name. */
export function logFilters(text: string): Map<string, string> {
  const filters = new Map<string, string>();
  for (const resource of Object.values(mapping(parseYaml('monitoring.yaml', text, []).Resources)).map(mapping)) {
    if (resource.Type !== 'AWS::Logs::MetricFilter') continue;
    const properties = mapping(resource.Properties);
    filters.set(String(mapping(list(properties.MetricTransformations)[0]).MetricName), String(properties.FilterPattern));
  }
  return filters;
}

function checkAws(files: Record<string, string>): string[] {
  const errors: string[] = [];
  const templates = ['foundation.yaml', 'monitoring.yaml', 'uptime.yaml'].map((name) => {
    const resources = mapping(parseYaml(`aws/${name}`, files[`${STAGING}/aws/${name}`] ?? '', errors).Resources);
    if (Object.keys(resources).length === 0) errors.push(`aws/${name}: no resources found`);
    return { name, resources };
  });

  const visit = (where: string, value: unknown): void => {
    if (Array.isArray(value)) value.forEach((item) => visit(where, item));
    if (!isMapping(value)) return;
    if (value.Effect === 'Allow') {
      const actions = list(value.Action).map(String);
      if (actions.length === 0 || actions.some((action) => action.includes('*'))) errors.push(`${where}: every allowed action must be named`);
      if (value.Principal === '*' || mapping(value.Principal).AWS === '*') errors.push(`${where}: nothing is allowed for everybody`);
      const open = list(value.Resource).some((resource) => typeof resource === 'string' && /^\*|:\*$/.test(resource));
      if (open && !actions.every((action) => ANY_RESOURCE.includes(action))) errors.push(`${where}: ${actions.join(', ')} must name its resources`);
      if (actions.includes('cloudwatch:PutMetricData') && !same(value.Condition, { StringEquals: { 'cloudwatch:namespace': NAMESPACE } })) {
        errors.push(`${where}: cloudwatch:PutMetricData must be limited to ${NAMESPACE}`);
      }
    }
    for (const item of Object.values(value)) visit(where, item);
  };
  for (const { name, resources } of templates) for (const [id, resource] of Object.entries(resources)) visit(`aws/${name} ${id}`, resource);

  const bucket = mapping(mapping(templates[0]?.resources.BackupBucket).Properties);
  if (Object.values(mapping(bucket.PublicAccessBlockConfiguration)).filter((value) => value === true).length !== 4) {
    errors.push('aws/foundation.yaml BackupBucket: every public access must be blocked');
  }
  if (mapping(templates[0]?.resources.BackupBucket).DeletionPolicy !== 'Retain') errors.push('aws/foundation.yaml BackupBucket: DeletionPolicy must be Retain');
  if (Object.values(templates[0]?.resources ?? {}).some((resource) => mapping(resource).Type === 'AWS::IAM::AccessKey')) {
    errors.push('aws/foundation.yaml: an access key would stand in the stack state; create it by hand');
  }

  // The workflow and the runbook send the operator to the journal, so the output has to go there.
  if (!/- !Sub "systemd-cat --identifier=dayflow-deploy bash \/opt\/dayflow\/staging\/bin\/deploy\.sh /.test(files[`${STAGING}/aws/foundation.yaml`] ?? '')) {
    errors.push('aws/foundation.yaml DeployDocument: deploy.sh must write to the journal (systemd-cat --identifier=dayflow-deploy)');
  }

  const monitoring = files[`${STAGING}/aws/monitoring.yaml`] ?? '';
  const filters = logFilters(monitoring);
  const sources = LOG_SOURCES.map((file) => files[file] ?? '').join('\n');
  for (const [metric, pattern] of filters) {
    if (!FILTER.test(pattern)) errors.push(`aws/monitoring.yaml ${metric}: compare whole fields only, without wildcards`);
    for (const [, field, value] of pattern.matchAll(/\$\.(\w+) = "([^"]*)"/g)) {
      if (field !== 'level' && !sources.includes(`'${value}'`)) errors.push(`aws/monitoring.yaml ${metric}: the backend never logs this ${field}`);
    }
  }
  const scripts = Object.entries(files).filter(([file]) => file.startsWith(`${STAGING}/bin/`)).map(([, text]) => text).join('\n');
  const published = new Set([...scripts.matchAll(/^\s*(?:if .* then )?metric ([A-Z][A-Za-z]+) /gm)].map((match) => match[1] ?? ''));
  const watched = new Set<string>();
  for (const { name, resources } of templates) {
    for (const [id, resource] of Object.entries(resources)) {
      if (mapping(resource).Type !== 'AWS::CloudWatch::Alarm') continue;
      const alarm = mapping(mapping(resource).Properties);
      const metric = String(alarm.MetricName);
      if (list(alarm.AlarmActions).length === 0) errors.push(`aws/${name} ${id}: an alarm must report`);
      const failures = filters.get(metric) !== undefined && alarm.ComparisonOperator === 'GreaterThanOrEqualToThreshold';
      if (alarm.TreatMissingData !== (failures || metric === 'BackendRestarts' ? 'notBreaching' : 'breaching')) {
        errors.push(`aws/${name} ${id}: a missing measurement must count as a failure`);
      }
      if (alarm.Namespace !== NAMESPACE) continue;
      watched.add(metric);
      if (!published.has(metric) && !filters.has(metric)) errors.push(`aws/${name} ${id}: nothing publishes ${metric}`);
    }
  }
  for (const metric of [...published, ...filters.keys()]) {
    if (!watched.has(metric) && !UNWATCHED.includes(metric)) errors.push(`aws/monitoring.yaml: no alarm watches ${metric}`);
  }
  return errors;
}

// ---- Scripts and units --------------------------------------------------------------------------

const DESTRUCTIVE =
  /\bdown\b[^\n]*(?:\s-v\b|--volumes)|\bvolume (?:rm|prune)\b|\bsystem prune\b|\brm\s+(?:-[a-zA-Z]*[rR]|--recursive)|\bfind\b[^\n]*-delete|\bDROP (?:DATABASE|SCHEMA|TABLE)\b|\bstanza-delete\b|\bmkfs/;

/** The only unit without a script: it must work before the bundle and its settings are on the host. */
const FIREWALL_UNIT = 'systemd/dayflow-metadata.service';

function checkScripts(files: Record<string, string>): string[] {
  const errors: string[] = [];
  for (const [path_, text] of Object.entries(files)) {
    if (!path_.startsWith(`${STAGING}/`)) continue;
    const file = path_.slice(STAGING.length + 1);
    if (text.includes('\r')) errors.push(`${file}: must have LF line endings`);
    if (file.startsWith('systemd/') && file !== FIREWALL_UNIT) {
      for (const [, script] of text.matchAll(/^Exec\w+=(?:\/usr\/bin\/bash \/opt\/dayflow\/staging\/)?(\S+)/gm)) {
        if (files[`${STAGING}/${script}`] === undefined) errors.push(`${file}: ${script} is not a script of this bundle`);
      }
      if (file.endsWith('.service') && !/^TimeoutStartSec=[0-9]+$/m.test(text)) errors.push(`${file}: TimeoutStartSec is required`);
    }
    if (!file.endsWith('.sh')) continue;
    const code = lines(text).filter((line) => !line.trimStart().startsWith('#')).join('\n');
    if (file.startsWith('bin/') && file !== 'bin/lib.sh') {
      if (!code.startsWith('source "$(dirname "${BASH_SOURCE[0]}")/lib.sh"\n')) errors.push(`${file}: must source lib.sh first`);
    } else if (!code.startsWith('set -euo pipefail\n')) errors.push(`${file}: must start with set -euo pipefail`);
    if (/\bset\s+-[a-wyz]*x|\bxtrace\b|\bbash\s+-[a-wyz]*x/.test(code)) errors.push(`${file}: tracing would print secrets`);
    if (DESTRUCTIVE.test(code)) errors.push(`${file}: must not delete a volume, a database or a directory tree`);
  }
  return errors;
}

/** Runs every static check; returns the problems found. */
export function checkStatic(inputs: Inputs): string[] {
  const { files } = inputs;
  return [
    ...checkCompose(files),
    ...checkImages(files),
    ...checkConfiguration(files),
    ...checkPublic(files),
    ...checkMigrations(inputs),
    ...checkProxy(files),
    ...checkAws(files),
    ...checkScripts(files),
  ];
}

// ---- docker compose config ----------------------------------------------------------------------

export const COMPOSE_VARIANTS = [
  ['compose.yaml', 'compose.proxy-host.yaml'],
  ['compose.yaml', 'compose.proxy-network.yaml'],
  ['compose.yaml', 'compose.proxy-host.yaml', 'compose.aws.yaml'],
  ['compose.restore.yaml'],
];

/** Example values for every variable of the Compose files. */
function exampleEnvironment(runtime: string): Record<string, string> {
  const digest = `@sha256:${'0'.repeat(64)}`;
  return {
    DAYFLOW_RUNTIME_DIR: runtime,
    DAYFLOW_PG_DIR: '/srv/dayflow/pg-initial',
    DAYFLOW_RESTORE_DIR: '/srv/dayflow/pg-example',
    DAYFLOW_BACKEND_IMAGE: `registry.invalid/backend${digest}`,
    DAYFLOW_POSTGRES_IMAGE: `registry.invalid/postgres${digest}`,
    DAYFLOW_PRIVATE_PREFIX: '172.30.240',
    DAYFLOW_EDGE_PREFIX: '172.30.241',
    DAYFLOW_RESTORE_PREFIX: '172.30.242',
    DAYFLOW_BACKEND_PORT: '3180',
    DAYFLOW_PROXY_NETWORK: 'dayflow-proxy',
    DAYFLOW_PROXY_ADDRESS: '172.30.243.2',
    DAYFLOW_REGION: 'eu-west-1',
    DAYFLOW_LOG_GROUP: '/dayflow/staging/backend',
  };
}

/** Undefined when every variant is valid; "skipped" when the command does not exist. */
export function composeConfig(root: string, docker = 'docker'): string | undefined {
  const runtime = mkdtempSync(path.join(tmpdir(), 'dayflow-staging-'));
  try {
    for (const name of ['backend.env', 'migrate.env']) writeFileSync(path.join(runtime, name), '');
    for (const variant of COMPOSE_VARIANTS) {
      const files = variant.flatMap((file) => ['-f', `${STAGING}/${file}`]);
      const args = ['compose', '--env-file', path.join(runtime, 'migrate.env'), ...files, '--profile', '*', 'config', '--quiet'];
      const result = spawnSync(docker, args, { cwd: root, encoding: 'utf8', env: { ...process.env, ...exampleEnvironment(runtime) } });
      if ((result.error as NodeJS.ErrnoException | undefined)?.code === 'ENOENT') return 'skipped';
      if (result.error !== undefined) return `could not start ${docker}: ${result.error.message}`;
      if (result.status !== 0) return `docker compose config failed for ${variant.join(' + ')} (exit ${result.status ?? result.signal}): ${result.stderr.trim()}`;
    }
    return undefined;
  } finally {
    rmSync(runtime, { recursive: true, force: true });
  }
}

export function main(argv: readonly string[], root: string, docker = 'docker'): number {
  const requireDocker = argv.length === 1 && argv[0] === '--require-docker';
  if (argv.length > 0 && !requireDocker) {
    console.error(`usage: node tools/infra/check-staging.ts [--require-docker] (got: ${argv.join(' ')})`);
    return 2;
  }
  let errors: string[];
  try {
    errors = checkStatic(readInputs(root));
  } catch (error) {
    errors = [(error as Error).message];
  }
  if (errors.length > 0) {
    for (const error of errors) console.error(`error: ${error}`);
    console.error(`${STAGING}: ${errors.length} problem(s).`);
    return 1;
  }
  console.log(`${STAGING}: static checks passed.`);

  const outcome = composeConfig(root, docker);
  if (outcome === undefined) {
    console.log('docker compose config --quiet: passed for every staging variant.');
    return 0;
  }
  if (outcome === 'skipped') {
    if (requireDocker) {
      console.error('error: Docker is not installed, and --require-docker was given.');
      return 1;
    }
    console.log(SKIPPED_LINE);
    return 0;
  }
  console.error(`error: ${outcome}`);
  return 1;
}

if (import.meta.main) {
  process.exitCode = main(process.argv.slice(2), path.resolve(import.meta.dirname, '..', '..'));
}
