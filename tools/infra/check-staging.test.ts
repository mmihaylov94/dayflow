// Tests for tools/infra/check-staging.ts and for the host scripts in infrastructure/staging/bin.
// Run with `node --test tools/infra/check-staging.test.ts`. They need Bash (Git Bash on Windows),
// but no Docker, AWS or network: the scripts run against the fakes at the end of this file. What the
// fakes cannot show (real containers, S3, recovery) is the CI rehearsal's job.
import assert from 'node:assert/strict';
import { execFile, spawn, spawnSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { type AddressInfo, createServer } from 'node:net';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, describe, test } from 'node:test';
import { promisify } from 'node:util';
import { checkStatic, composeConfig, type Inputs, logFilters, main, readInputs, scanLine, STAGING } from './check-staging.ts';

const repositoryRoot = path.resolve(import.meta.dirname, '..', '..');
const INPUTS = readInputs(repositoryRoot);

/** checkStatic with one file edited (the edit must apply). */
function edited(file: string, search: string | RegExp, replacement: string): string[] {
  const name = file in INPUTS.files ? file : `${STAGING}/${file}`;
  const before = INPUTS.files[name] ?? '';
  const text = before.replace(search, () => replacement);
  assert.notEqual(text, before, `the edit of ${file} did not apply`);
  return checkStatic({ ...INPUTS, files: { ...INPUTS.files, [name]: text } });
}

describe('static checks', () => {
  test('the repository bundle passes', () => assert.deepEqual(checkStatic(INPUTS), []));

  const secret = 'ab'.repeat(32);
  const cases: [string, string, string | RegExp, string, RegExp][] = [
    ['a published PostgreSQL port', 'compose.yaml', 'shm_size: 256m', 'shm_size: 256m\n    ports: ["127.0.0.1:5432:5432"]', /postgres: ports is not allowed/],
    ['a backend port on every interface', 'compose.proxy-host.yaml', '127.0.0.1:', '', /compose\.proxy-host\.yaml: differs/],
    ['a PostgreSQL port in an overlay', 'compose.proxy-host.yaml', 'services:', 'services:\n  postgres: { ports: ["5432:5432"] }', /compose\.proxy-host\.yaml: differs/],
    ['privileged mode', 'compose.yaml', 'init: true', 'init: true\n  privileged: true', /privileged is not allowed/],
    ['the host network', 'compose.yaml', 'init: true', 'init: true\n  network_mode: host', /network_mode is not allowed/],
    ['a writable root', 'compose.yaml', 'read_only: true', 'read_only: false', /read_only must be true/],
    ['kept capabilities', 'compose.yaml', 'cap_drop: [ALL]', 'cap_drop: [NET_RAW]', /cap_drop/],
    ['the Docker socket', 'compose.yaml', '    networks:\n      private: { ipv4_address: "${DAYFLOW_PRIVATE_PREFIX:?}.2" }', '      - /var/run/docker.sock:/var/run/docker.sock\n    networks:\n      private: { ipv4_address: "${DAYFLOW_PRIVATE_PREFIX:?}.2" }', /mounts differ/],
    ['a data directory that Docker creates', 'compose.yaml', 'create_host_path: false', 'create_host_path: true', /mounts differ/],
    ['a rendered file that Docker creates', 'compose.yaml', 'read_only: true\n        bind: { create_host_path: false }', 'read_only: true', /mounts differ/],
    ['a writable password file', 'compose.restore.yaml', 'database-password\n      read_only: true', 'database-password', /mounts differ/],
    ['a release without a journal', 'aws/foundation.yaml', 'systemd-cat --identifier=dayflow-deploy ', '', /DeployDocument: deploy\.sh must write to the journal/],
    ['a root user', 'compose.yaml', 'user: "1000:1000"', 'user: "0:0"', /user must be/],
    ['a floating image', 'compose.yaml', '${DAYFLOW_POSTGRES_IMAGE:?set in host.env}', 'postgres:18', /postgres: image must be/],
    ['a password in Compose', 'compose.yaml', 'POSTGRES_PASSWORD_FILE: /etc/dayflow/database-password', 'POSTGRES_PASSWORD: example', /environment must not hold/],
    ['the backend on the egress network', 'compose.yaml', 'edge: {}', 'egress: {}', /backend: the networks/],
    ['a private network with a way out', 'compose.yaml', 'internal: true', 'internal: false', /private must be internal/],
    ['a start before the secrets exist', 'compose.yaml', 'restart: on-failure', 'restart: always', /restart policy/],
    ['an additional service', 'compose.yaml', '\nnetworks:\n  private:', '\n  debug: { image: x }\nnetworks:\n  private:', /services must be exactly/],
    ['an unknown variable', 'compose.yaml', 'DAYFLOW_EDGE_PREFIX:?}.1', 'DAYFLOW_OTHER:?}.1', /DAYFLOW_OTHER is missing/],
    ['an optional variable', 'compose.yaml', 'DAYFLOW_EDGE_PREFIX:?}.1', 'DAYFLOW_EDGE_PREFIX}.1', /DAYFLOW_EDGE_PREFIX must be required/],
    ['a restored copy that archives', 'compose.restore.yaml', ', "-c", "archive_mode=off"', '', /restore\.yaml postgres: the command/],
    ['a restored backend with a way out', 'compose.restore.yaml', '.10" }', '.10" }\n      egress: {}', /restore\.yaml backend: the networks/],
    ['PostgreSQL logs in CloudWatch', 'compose.aws.yaml', 'services:', 'services:\n  postgres: *logging', /compose\.aws\.yaml: differs/],
    ['a base image without a digest', 'backend.Dockerfile', /@sha256:\w+/, '', /backend\.Dockerfile: every base image/],
    ['another Node version', '.node-version', '26.', '27.', /Node version must equal/],
    ['another pnpm version', 'package.json', 'pnpm@11', 'pnpm@12', /pnpm version must equal/],
    ['another PostgreSQL than the tests use', 'apps/backend/test/support/postgres.ts', /postgres:18\.7/, 'postgres:18.8', /base must equal POSTGRES_IMAGE/],
    ['a root image', 'backend.Dockerfile', 'USER node', 'USER root', /USER must be unprivileged/],
    ['a build context with .env files', 'backend.Dockerfile.dockerignore', '**/.env\n', '', /\*\*\/\.env must follow/],
    ['a new setting nobody decided on', 'apps/backend/src/config/config.ts', "env['LOG_LEVEL']", "env['LOG_LEVEL'] ?? env['NEW_LIMIT']", /NEW_LIMIT must either be set/],
    ['mail without STARTTLS', 'config/backend.env.template', 'starttls', 'plain', /SMTP_SECURITY must be starttls/],
    ['a template variable without a source', 'config/backend.env.template', '@SMTP_HOST@', '@MAIL_HOST@', /@MAIL_HOST@ has no source/],
    ['a readable secret type', 'parameters.tsv', 'auth-secret\tSecureString', 'auth-secret\tString', /auth-secret: the type/],
    ['a valid placeholder', 'parameters.tsv', '<16-character-app-password-without-spaces>', 'abcdabcdabcdabcd', /smtp-password: the placeholder/],
    ['an edited host example', 'host.env.example', '<backup-bucket>', 'my-bucket', /BACKUP_BUCKET must be a placeholder/],
    ['a database open to the host', 'postgres/pg_hba.conf.template', 'host  all     all      0.0.0.0/0        reject', 'host  all     all      0.0.0.0/0        scram-sha-256', /pg_hba/],
    ['archiving switched off', 'postgres/postgresql.conf', "archive_mode = 'on'", "archive_mode = 'off'", /archive_mode = 'on' is required/],
    ['statements in the log', 'postgres/postgresql.conf', "log_statement = 'none'", "log_statement = 'all'", /log_statement/],
    ['unencrypted backups', 'postgres/pgbackrest.conf.template', 'aes-256-cbc', 'none', /repo1-cipher-type/],
    ['a shorter backup window', 'postgres/pgbackrest.conf.template', 'retention-full=14', 'retention-full=7', /repo1-retention-full=14/],
    ['a key', 'host.env.example', '# AWS\n', `# AKIA${'A'.repeat(16)}\n`, /host\.env\.example:5 holds a key/],
    ['a secret-shaped value', 'config/backend.env.template', '@AUTH_SECRET@', secret, /secret-shaped value/],
    ['an unclassified migration (B19)', 'schema-compat.txt', 'compatible 20261220010000_planner\n', '', /classify the migration 20261220010000_planner/],
    ['a line for no migration', 'schema-compat.txt', 'compatible 20261220010000_planner', 'compatible 20261220010000_planner\ncompatible 20300101000000_x', /20300101000000_x does not exist/],
    ['a migration without a transaction', 'apps/backend/prisma/migrations/20261220120000_sync_push/migration.sql', '\nBEGIN;\n', '\n', /20261220120000_sync_push: BEGIN; must open/],
    ['a statement after the transaction', 'apps/backend/prisma/migrations/20261220120000_sync_push/migration.sql', /$/, 'SELECT 1;\n', /20261220120000_sync_push: BEGIN; must open/],
    ['two transactions', 'apps/backend/prisma/migrations/20261220120000_sync_push/migration.sql', /\nCOMMIT;/, '\nCOMMIT;\nBEGIN;\nCOMMIT;', /20261220120000_sync_push: BEGIN; must open/],
    ['an unknown class', 'schema-compat.txt', 'compatible 20261220010000_planner', 'fine 20261220010000_planner', /is not "<compatible/],
    ['a small push limit', 'proxy/nginx.conf.example', 'client_max_body_size 17m', 'client_max_body_size 8m', /sync\/push must accept/],
    ['a short commit timeout', 'proxy/nginx.conf.example', '330s', '100s', /wait longer than a commit/],
    ['a forwarded address that the client sets', 'proxy/nginx.conf.example', 'X-Forwarded-For $remote_addr', 'X-Forwarded-For $proxy_add_x_forwarded_for', /connecting peer only/],
    ['a proxy that takes port 80', 'proxy/nginx.conf.example', 'listen 443 ssl;', 'listen 80;', /only 443 ssl/],
    ['every action', 'aws/foundation.yaml', '["ssm:GetParametersByPath"]', '["ssm:*"]', /InstancePolicy: every allowed action/],
    ['every resource', 'aws/foundation.yaml', '"sns:Publish"]\n            Resource: !Ref AlertTopic', '"sns:Publish"]\n            Resource: "*"', /sns:Publish must name its resources/],
    ['metrics of other applications', 'aws/foundation.yaml', 'Condition: { StringEquals: { "cloudwatch:namespace": Dayflow/Staging } }', '', /must be limited to Dayflow\/Staging/],
    ['a public bucket', 'aws/foundation.yaml', 'BlockPublicPolicy: true', 'BlockPublicPolicy: false', /public access must be blocked/],
    ['a deletable bucket', 'aws/foundation.yaml', /(BackupBucket:\n    Type: AWS::S3::Bucket\n    DeletionPolicy: )Retain/, 'BackupBucket:\n    Type: AWS::S3::Bucket\n    DeletionPolicy: Delete', /DeletionPolicy must be Retain/],
    ['a wildcard log filter', 'aws/monitoring.yaml', '$.msg = "Sync retention"', '$.msg = "Sync retention*"', /RetentionSuccess: compare whole fields/],
    ['a message the backend never logs', 'aws/monitoring.yaml', '"Sync retention run failed"', '"Retention failed"', /RetentionFailures: the backend never logs/],
    ['a renamed backend message', 'apps/backend/src/sync/retention.service.ts', "'Sync retention'", "'Retention done'", /RetentionSuccess: the backend never logs/],
    ['a silent heartbeat', 'aws/monitoring.yaml', 'TreatMissingData: breaching', 'TreatMissingData: notBreaching', /missing measurement must count/],
    ['an alarm without a source', 'aws/monitoring.yaml', 'MetricName: WalBytes', 'MetricName: WalSize', /nothing publishes WalSize/],
    ['a measurement nobody watches', 'bin/check.sh', 'metric WalBytes', 'metric WalFiles', /no alarm watches WalFiles/],
    ['CRLF', 'bin/deploy.sh', '\n', '\r\n', /bin\/deploy\.sh: must have LF/],
    ['tracing', 'bin/deploy.sh', 'load_settings\n', 'set -x\nload_settings\n', /tracing/],
    ['no strict mode', 'postgres/app-role.sh', 'set -euo pipefail', 'set -u', /must start with set -euo pipefail/],
    ['deleted volumes', 'bin/stack.sh', 'compose stop <', 'compose down -v <', /must not delete/],
    ['a deleted directory', 'bin/restore.sh', 'restore_compose down <', 'rm -rf "$DAYFLOW_RESTORE_DIR"; restore_compose down <', /must not delete/],
    ['a unit without its script', 'systemd/dayflow-purge.service', 'bin/purge.sh', 'bin/gone.sh', /bin\/gone\.sh is not a script/],
  ];
  for (const [name, file, search, replacement, expected] of cases) {
    test(`rejects ${name}`, () => {
      const errors = edited(file, search, replacement);
      assert.ok(errors.some((error) => expected.test(error)), `expected ${expected}, got ${JSON.stringify(errors)}`);
      assert.ok(!errors.join('\n').includes(secret), 'a message must not repeat the value');
    });
  }

  test('a new migration must be classified before it can be deployed (B19)', () => {
    const errors = checkStatic({ ...INPUTS, migrations: [...INPUTS.migrations, '20300101000000_next'] });
    assert.deepEqual(errors, ['schema-compat.txt: classify the migration 20300101000000_next exactly once (B19)']);
  });

  test('the public-file scan finds live values and accepts placeholders', () => {
    const found = [
      'owner@example.org', `arn:aws:sns:eu-west-1:${'1234'.repeat(3)}:x`, 'postgresql://dayflow:hunter2@postgres:5432/dayflow', '203.0.113.7',
      'https://other.example.com/x', '-----BEGIN PRIVATE KEY-----', `ASIA${'B'.repeat(16)}`,
    ];
    for (const line of found) assert.notDeepEqual(scanLine(line), [], line);
    const accepted = [
      'DATABASE_URL=postgresql://dayflow:@DATABASE_PASSWORD@@postgres:5432/dayflow', 'https://dayflow-api.mihaylov.io/health/ready', 'invitee@example.invalid',
      'Unit=dayflow-backup@full.service', '172.30.240.2', '20261220010000_planner', `node:26@sha256:${'a'.repeat(64)}`, 'RUN npm install --global pnpm@11.29.1',
    ];
    for (const line of accepted) assert.deepEqual(scanLine(line), [], line);
  });

  test('the scan covers the deployment workflow and the CI rehearsal', () => {
    for (const file of ['.github/workflows/deploy-staging.yml', '.github/ci/staging-release.sh', '.github/ci/staging-lib.sh', '.github/ci/staging/client.mjs']) {
      const text = INPUTS.files[file];
      assert.ok(text, file);
      const errors = checkStatic({ ...INPUTS, files: { ...INPUTS.files, [file]: `owner@example.org\n${text}` } });
      assert.deepEqual(errors, [`${file}:1 holds a mail address (B18)`]);
    }
  });

  test('each log filter matches exactly its own messages', () => {
    const filters = logFilters(INPUTS.files[`${STAGING}/aws/monitoring.yaml`] ?? '');
    const matching = (line: Record<string, unknown>): string[] =>
      [...filters].filter(([, pattern]) => [...pattern.matchAll(/\$\.(\w+) = "([^"]*)"/g)].some(([, field = '', value]) => line[field] === value)).map(([metric]) => metric).sort();
    assert.deepEqual(matching({ level: 'info', msg: 'Sync retention', accounts: 3 }), ['RetentionSuccess']);
    assert.deepEqual(matching({ level: 'error', msg: 'Sync retention run failed' }), ['BackendErrors', 'RetentionFailures']);
    assert.deepEqual(matching({ level: 'warn', msg: 'Sync retention skipped a busy account' }), []);
    assert.deepEqual(matching({ level: 'info', msg: 'Migration staging cleanup' }), ['CleanupSuccess']);
    assert.deepEqual(matching({ level: 'error', msg: 'Migration staging cleanup failed' }), ['BackendErrors', 'CleanupFailures']);
    assert.deepEqual(matching({ level: 'error', msg: 'Authentication mail delivery failed' }), ['BackendErrors', 'MailFailures']);
    assert.deepEqual(matching({ event: 'account_purge', count: 1 }), []);
    assert.deepEqual(matching({ event: 'account_purge_failed' }), ['PurgeFailures']);
    assert.deepEqual(matching({ event: 'account_purge_deferred' }), []);
  });

  test('without Docker the Compose step is skipped, but not with --require-docker', () => {
    assert.equal(composeConfig(repositoryRoot, 'dayflow-no-such-command'), 'skipped');
    assert.equal(main([], repositoryRoot, 'dayflow-no-such-command'), 0);
    assert.equal(main(['--require-docker'], repositoryRoot, 'dayflow-no-such-command'), 1);
    assert.equal(main(['--other'], repositoryRoot), 2);
  });
});

// ---- Host scripts -------------------------------------------------------------------------------

/**
 * The directory of Git Bash on Windows, found as in .github/ci/lint.mjs. Not Git's bin/bash.exe: that
 * one puts its own commands before the fakes in PATH.
 */
function gitBash(): string {
  const execPath = spawnSync('git', ['--exec-path'], { encoding: 'utf8' }).stdout.trim();
  return path.join(path.resolve(execPath, '..', '..', '..'), 'usr', 'bin');
}
const TOOLS = process.platform === 'win32' ? gitBash() : undefined;
const BASH = TOOLS === undefined ? 'bash' : path.join(TOOLS, 'bash.exe');
const posix = (file: string): string => (process.platform === 'win32' ? file.replace(/^([A-Za-z]):/, (_, drive: string) => `/${drive.toLowerCase()}`).replaceAll('\\', '/') : file);

const digest = (letter: string): string => `@sha256:${letter.repeat(64)}`;
const REPOSITORY = 'registry.invalid/dayflow-staging-backend';
const OLD = `${REPOSITORY}${digest('a')}`;
const NEW = `${REPOSITORY}${digest('b')}`;
const OLD_REVISION = '1'.repeat(40);
const NEW_REVISION = '2'.repeat(40);
const NOW = Math.floor(Date.now() / 1000);
const DAY = 86_400;

const PARAMETERS: Record<string, string> = {
  'database-password': 'd1'.repeat(32),
  'auth-secret': 'e2'.repeat(32),
  'registration-emails': 'first@example.invalid,second@example.invalid',
  'smtp-user': 'sender@example.invalid',
  'smtp-from': 'sender@example.invalid',
  'smtp-password': 'abcdefghijklmnop',
  'backup-access-key-id': 'EXAMPLEACCESSKEY1',
  'backup-secret-access-key': 'example/secret+access/key/0123456789abcd',
  'backup-cipher-pass': 'f3'.repeat(32),
};

const backup = (type: string, stop: number, error = false): object => ({
  archive: { start: '0', stop: '1' }, backrest: { format: 5, version: '2.60.2' }, error, info: { size: 1 }, label: 'x', timestamp: { start: stop - 60, stop }, type,
});
const info = (...backups: object[]): string => JSON.stringify([{ archive: [], backup: backups, name: 'dayflow', status: { code: 0, message: 'ok' } }]);

const DOCKER = `#!/usr/bin/env bash
line="docker $*" input=''
case "$line" in *" exec -T"*" psql "* | *--password-stdin*) input="$(cat)" ;; esac
entry="$(printf '%s [%s] %s' "$line" "\${DAYFLOW_BACKEND_IMAGE##*:}" "$input" | tr '\\n' ' ')"
printf '%s\\n' "$entry" >> "$FAKE/log"
if [[ -s "$FAKE/fail" ]] && grep -Eqf "$FAKE/fail" <<< "$entry"; then exit 1; fi
if [[ -s "$FAKE/kill" ]] && grep -Eqf "$FAKE/kill" <<< "$entry"; then kill -9 "$(< "$FAKE/pid")"; exit 0; fi
case "$line" in
  *"compose version"*) echo 2.30.1 ;;
  "docker info "*) echo /var/lib/docker ;;
  *" ps -q"*) echo container ;;
  *"docker inspect"*) echo 'healthy 0' ;;
  *"image inspect --format"*) cat "$FAKE/labels" ;;
  *"network inspect --format"*) cat "$FAKE/members" ;;
  *readdirSync*) cat "$FAKE/known" ;;
  *"--entrypoint bash"*) cat "$FAKE/metadata" ;;
  *"--output=json info"*) cat "$FAKE/info" ;;
  *"--verbose verify"*) cat "$FAKE/verify" ;;
esac
case "$input" in
  *pg_switch_wal*) echo 000000010000000000000005 ;;
  *"left(last_archived_wal"*) echo t ;;
  *to_regclass*) echo t ;;
  *"finished_at IS NULL"*) cat "$FAKE/unfinished" ;;
  *"SELECT migration_name"*) cat "$FAKE/applied" ;;
  *pg_ls_archive_statusdir*) cat "$FAKE/archive" ;;
  *pg_ls_waldir*) echo 33554432 ;;
  *"SHOW archive_mode"*) echo on ;;
  *"SELECT pg_is_in_recovery"*) echo f ;;
  *"UPDATE accounts"*) echo 1 ;;
  *"count(*) FROM accounts WHERE"*) echo 2 ;;
  *"count(*) FROM accounts"*) echo 5 ;;
esac
exit 0
`;
const AWS = `#!/usr/bin/env bash
printf 'aws %s\\n' "$*" >> "$FAKE/log"
if [[ -s "$FAKE/fail" ]] && grep -Eqf "$FAKE/fail" <<< "aws $*"; then exit 1; fi
case "$*" in *get-parameters-by-path*) cat "$FAKE/parameters" ;; esac
exit 0
`;
const logged = (name: string): string => `#!/usr/bin/env bash\nprintf '${name} %s\\n' "$*" >> "$FAKE/log"\n`;
const COMMANDS: Record<string, string> = {
  docker: DOCKER,
  aws: AWS,
  systemctl: logged('systemctl'),
  chown: logged('chown'),
  install: `${logged('install')}mkdir -p "\${@: -1}"\n`,
  // Another operation held the lock and changed the release meanwhile.
  flock: '#!/usr/bin/env bash\n[[ ! -s "$FAKE/meanwhile" ]] || cp "$FAKE/meanwhile" "$FAKE/../state/release.env"\n',
  sync: logged('sync'),
  // Every file system is half full; only the free space of Docker's disk can be set.
  df: `#!/usr/bin/env bash
free=99999999
if [[ "\${@: -1}" == /var/lib/docker ]]; then free="$(< "$FAKE/docker-free")"; fi
printf 'Filesystem blocks Used Available Capacity Mounted\\nfake 1 1 %s 50%% /\\n' "$free"
`,
  sleep: '#!/usr/bin/env bash\nexit 0\n',
  mountpoint: '#!/usr/bin/env bash\n[[ ! -e "$FAKE/unmounted" ]]\n',
  ss: '#!/usr/bin/env bash\ncat "$FAKE/listening"\n',
  // Only the preflight uses it, for its question as an ordinary user.
  runuser: `${logged('runuser')}cat "$FAKE/metadata-host"\n`,
};

/** A staging host whose release OLD is serving, or an empty one. */
class Host {
  readonly root = mkdtempSync(path.join(tmpdir(), 'dayflow-host-'));
  readonly environment: Record<string, string>;

  constructor(settings: Record<string, string> = {}, release = true) {
    for (const directory of ['bin', 'fake', 'state', release ? 'data/pg-initial/18/docker' : 'data']) mkdirSync(path.join(this.root, directory), { recursive: true });
    for (const [name, text] of Object.entries(COMMANDS)) {
      writeFileSync(path.join(this.root, 'bin', name), text);
      chmodSync(path.join(this.root, 'bin', name), 0o755);
    }
    if (release) this.write('data/pg-initial/18/docker/PG_VERSION', '18\n');
    const values: Record<string, string> = {
      REGION: 'eu-west-1', PARAMETER_PREFIX: '/dayflow/staging', ALERT_TOPIC_ARN: `arn:aws:sns:eu-west-1:${'0'.repeat(12)}:alerts`, AWS_LOGS: 'on',
      LOG_GROUP: '/dayflow/staging/backend', BACKEND_REPOSITORY: REPOSITORY, POSTGRES_IMAGE: `registry.invalid/postgres${digest('c')}`,
      DATA_DIR: posix(path.join(this.root, 'data')), STATE_DIR: posix(path.join(this.root, 'state')), RUNTIME_DIR: posix(path.join(this.root, 'run')),
      PROXY_MODE: 'host', BACKEND_PORT: '3180', PRIVATE_PREFIX: '172.30.240', EDGE_PREFIX: '172.30.241', RESTORE_PREFIX: '172.30.242',
      SMTP_HOST: 'smtp.example.invalid', BACKUP_BUCKET: 'example-backups', BACKUP_ENDPOINT: 's3.example.invalid', BACKUP_PORT: '443',
      BACKUP_URI_STYLE: 'host', BACKUP_CA_FILE: '/etc/ssl/certs/ca-certificates.crt', ...settings,
    };
    this.write('host.env', Object.entries(values).map(([name, value]) => `DAYFLOW_${name}=${value}\n`).join(''));
    if (release) {
      this.write('state/release.env', [
        `BACKEND_IMAGE=${OLD}`, `BACKEND_REVISION=${OLD_REVISION}`, 'PREVIOUS_IMAGE=', 'PREVIOUS_REVISION=',
        `PG_DIR=${posix(path.join(this.root, 'data', 'pg-initial'))}`, `INSTALLED_AT=${NOW - 60 * DAY}`,
      ].map((line) => `DAYFLOW_${line}\n`).join(''));
    }
    const migrations = `${INPUTS.migrations.join('\n')}\n`;
    const answers: Record<string, string> = {
      labels: `${NEW_REVISION} 1\n`, applied: migrations, unfinished: '', known: migrations, archive: '1\n', metadata: 'token silent\ndata 401\n', 'metadata-host': 'token refused\ndata refused\n', listening: 'LISTEN\n', members: '', log: '', fail: '', kill: '', meanwhile: '', 'docker-free': '9999999\n',
      info: info(backup('full', NOW - 20 * DAY), backup('full', NOW - 6 * DAY), backup('diff', NOW - 3600)),
      verify: 'stanza: dayflow\nstatus: ok\n',
    };
    for (const [name, text] of Object.entries(answers)) this.write(`fake/${name}`, text);
    this.parameters(PARAMETERS);
    this.environment = {
      ...(process.env as Record<string, string>), PATH: [path.join(this.root, 'bin'), TOOLS, process.env.PATH].filter((part) => part !== undefined).join(path.delimiter),
      FAKE: posix(path.join(this.root, 'fake')), DAYFLOW_HOST_ENV: posix(path.join(this.root, 'host.env')), CI: '',
    };
  }

  write(file: string, text: string): void {
    writeFileSync(path.join(this.root, ...file.split('/')), text);
  }

  read(file: string): string {
    return readFileSync(path.join(this.root, ...file.split('/')), 'utf8');
  }

  has(file: string): boolean {
    return existsSync(path.join(this.root, ...file.split('/')));
  }

  parameters(values: Record<string, string>): void {
    this.write('fake/parameters', Object.entries(values).map(([name, value]) => `/dayflow/staging/${name}\t${value}\n`).join(''));
  }

  log(): string[] {
    return this.read('fake/log').split('\n').filter((line) => line !== '');
  }

  /** Runs a script; no secret may appear in its output or in any argument. fake/kill can end it at any call. */
  async run(script: string, ...args: string[]): Promise<{ status: number | null; output: string }> {
    const start = ['-c', 'echo $$ > "$FAKE/pid"; exec bash "$0" "$@"', posix(path.join(repositoryRoot, STAGING, 'bin', script)), ...args];
    const child = spawn(BASH, start, { env: this.environment, timeout: 240_000, stdio: ['ignore', 'pipe', 'pipe'] });
    let output = '';
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding('utf8').on('data', (text: string) => { output += text; });
    const status = await new Promise<number | null>((resolve, reject) => child.on('error', reject).on('close', resolve));
    for (const value of Object.values(PARAMETERS)) assert.ok(!`${output}${this.read('fake/log')}`.includes(value), `${script} leaks a parameter value`);
    return { status, output };
  }

  async passes(script: string, ...args: string[]): Promise<string> {
    const { status, output } = await this.run(script, ...args);
    assert.equal(status, 0, output);
    return output;
  }

  async fails(expected: RegExp, script: string, ...args: string[]): Promise<string> {
    const { status, output } = await this.run(script, ...args);
    assert.equal(status, 1, output);
    assert.match(output, expected);
    return output;
  }
}

const hosts: Host[] = [];
function host(settings?: Record<string, string>, release?: boolean): Host {
  const created = new Host(settings, release);
  hosts.push(created);
  return created;
}
after(() => hosts.forEach(({ root }) => rmSync(root, { recursive: true, force: true })));

const step = (log: string[], pattern: RegExp): number => {
  const index = log.findIndex((line) => pattern.test(line));
  assert.notEqual(index, -1, `no call matches ${pattern}:\n${log.join('\n')}`);
  return index;
};
const inOrder = (log: string[], ...patterns: RegExp[]): void => {
  const steps = patterns.map((pattern) => step(log, pattern));
  assert.deepEqual(steps, [...steps].sort((left, right) => left - right), `wrong order: ${steps.join(', ')}\n${log.join('\n')}`);
};
const never = (log: string[], pattern: RegExp): void => assert.ok(!log.some((line) => pattern.test(line)), `unexpected call ${pattern}`);
const BACKEND_GONE = /rm --stop --force backend \[/;
const BACKEND_UP = /up -d --no-deps .* backend \[/;
const NEW_UP = /up -d --no-deps .* backend \[b+\]/;
const OLD_UP = /up -d --no-deps .* backend \[a+\]/;

/** Each test has its own host directory; starting processes is slow on Windows. */
const PARALLEL = { concurrency: 8 };

describe('render-config.sh', PARALLEL, () => {
  test('writes every file with its values and leaves out absent optional ones', async () => {
    const h = host();
    await h.passes('render-config.sh');
    const env = h.read('run/backend.env').split('\n');
    assert.ok(env.includes(`DATABASE_URL=postgresql://dayflow:${PARAMETERS['database-password']}@postgres:5432/dayflow`));
    assert.ok(env.includes('TRUSTED_PROXY_ADDRESSES=172.30.241.1'));
    assert.ok(env.includes(`REGISTRATION_EMAILS=${PARAMETERS['registration-emails']}`));
    assert.ok(!env.some((line) => line.startsWith('GOOGLE_WEB_CLIENT_ID')));
    assert.match(h.read('run/pgbackrest.conf'), /^repo1-s3-key-secret=example\/secret\+access\/key\/0123456789abcd$/m);
    assert.match(h.read('run/pg_hba.conf'), /172\.30\.240\.10\/32/);
    assert.match(h.read('run/pg_hba.restore.conf'), /172\.30\.242\.10\/32/);
    assert.equal(readdirSync(path.join(h.root, 'run')).length, 6, 'no temporary file stays');
  });

  test('names every wrong parameter, never a value, and writes nothing', async () => {
    const h = host();
    const { 'auth-secret': _, ...rest } = PARAMETERS;
    h.parameters({ ...rest, 'smtp-password': 'with spaces inside', 'smtp-from': 'other@example.invalid', surprise: 'value-of-surprise' });
    const output = await h.fails(/nothing was changed/, 'render-config.sh');
    for (const expected of ['auth-secret (missing)', 'smtp-password (invalid)', 'smtp-from (must equal smtp-user)', 'surprise (unknown)']) assert.ok(output.includes(expected), output);
    assert.ok(!output.includes('with spaces') && !output.includes('other@') && !output.includes('value-of-surprise'));
    assert.ok(!h.has('run/backend.env'));
  });

  test('stops when a directory stands in the place of a file', async () => {
    const h = host();
    mkdirSync(path.join(h.root, 'run', 'pg_hba.conf'), { recursive: true });
    await h.fails(/pg_hba\.conf/, 'render-config.sh');
    assert.deepEqual(readdirSync(path.join(h.root, 'run', 'pg_hba.conf')), []);
  });

  test('stops when Parameter Store is unreachable', async () => {
    const h = host();
    h.write('fake/fail', 'get-parameters-by-path\n');
    await h.fails(/Parameter Store could not be read/, 'render-config.sh');
  });

  test('refuses an unedited host.env and tracing', async () => {
    await host({ REGION: '<aws-region>' }).fails(/invalid line for DAYFLOW_REGION/, 'render-config.sh');
    const h = host();
    const result = spawnSync(BASH, ['-x', posix(path.join(repositoryRoot, STAGING, 'bin', 'render-config.sh'))], { encoding: 'utf8', env: h.environment });
    assert.equal(result.status, 2);
    assert.match(result.stderr, /refusing to run with tracing/);
  });
});

describe('preflight.sh', PARALLEL, () => {
  test('passes on a prepared host', async () => assert.match(await host().passes('preflight.sh'), /preflight passed/));

  test('stops when a container reaches the instance credentials, or the answer is unclear', async () => {
    const h = host();
    for (const answer of ['token 200\ndata 401\n', 'token silent\ndata 200\n']) {
      h.write('fake/metadata', answer);
      await h.fails(/: containers on the network bridge can reach the instance metadata service/, 'preflight.sh');
    }
    const unclear: [string, RegExp][] = [
      ['', /token request: none, data request: none/], ['token silent\n', /data request: none/],
      ['token 503\ndata 429\n', /container exit 0, token request: 503, data request: 429/], ['token silent\ndata silent\n', /data request: silent/],
      ['token garbled\ndata refused\n', /token request: garbled/],
    ];
    for (const [answer, reason] of unclear) {
      h.write('fake/metadata', answer);
      const output = await h.fails(/: no clear answer whether containers on the network bridge can reach/, 'preflight.sh');
      assert.match(output, reason);
    }
    h.write('fake/metadata', 'token refused\ndata refused\n');
    await h.passes('preflight.sh');
    h.write('fake/fail', '--entrypoint bash');
    await h.fails(/no clear answer .*container exit 1/, 'preflight.sh');
  });

  test('stops when a program of the host that is not root reaches the service, or the answer is unclear', async () => {
    const h = host();
    // Also an answer that refuses: the rule lets no answer through at all.
    for (const answer of ['token 200\ndata 401\n', 'token refused\ndata 401\n', 'token silent\ndata refused\n', 'token 405\ndata 400\n']) {
      h.write('fake/metadata-host', answer);
      await h.fails(/: programs on this host that are not root can reach the instance metadata service/, 'preflight.sh');
    }
    for (const answer of ['', 'token refused\n', 'token error1\ndata refused\n']) {
      h.write('fake/metadata-host', answer);
      await h.fails(/: no clear answer whether programs on this host can reach the instance metadata service/, 'preflight.sh');
    }
    h.write('fake/metadata-host', 'token timeout\ndata unreachable\n');
    assert.match(await h.passes('preflight.sh'), /preflight passed/);
    assert.match(h.read('fake/log'), /^runuser -u nobody -- bash -c /m);
  });

  test('the probe reports one word for each request and nothing of the answer', async () => {
    const script = INPUTS.files[`${STAGING}/bin/preflight.sh`] ?? '';
    const probe = /^probe='\n([^']+)'$/m.exec(script)?.[1];
    assert.ok(probe);
    const ask = async (port: number): Promise<string> =>
      (await promisify(execFile)(BASH, ['-c', probe, '_', '127.0.0.1', String(port)], { env: { ...process.env, PATH: `/usr/bin${path.delimiter}${process.env['PATH'] ?? ''}` } })).stdout;
    // [answer to PUT, answer to GET, expected]
    const cases: [string | undefined, string | undefined, string][] = [
      ['HTTP/1.1 200 OK\r\n\r\nprivate-token', 'HTTP/1.1 401 Unauthorized\r\n\r\nprivate', 'token 200\ndata 401\n'],
      [undefined, 'HTTP/1.0 503 Busy\r\n\r\nprivate', 'token silent\ndata 503\n'],
      ['private nonsense\r\n', '', 'token garbled\ndata garbled\n'],
    ];
    for (const [put, get, expected] of cases) {
      const server = createServer((socket) => {
        socket.on('error', () => undefined);
        socket.once('data', (data) => {
          const answer = data.toString().startsWith('PUT ') ? put : get;
          if (answer !== undefined) socket.end(answer);
        });
      });
      await new Promise<void>((resolve) => { server.listen(0, '127.0.0.1', resolve); });
      const { port } = server.address() as AddressInfo;
      try {
        assert.equal(await ask(port), expected);
      } finally {
        await new Promise((resolve) => { server.close(resolve); });
      }
      if (expected.includes('garbled')) assert.equal(await ask(port), 'token refused\ndata refused\n');
    }
  });

  test('stops without the dedicated file system or its database', async () => {
    const h = host();
    h.write('fake/unmounted', '');
    await h.fails(/not a mounted file system/, 'preflight.sh');
    const empty = host();
    empty.write('data/pg-initial/18/docker/PG_VERSION', '');
    await empty.fails(/holds no PostgreSQL 18 database/, 'preflight.sh');
  });

  test('stops when the disk of the images is nearly full', async () => {
    const h = host();
    h.write('fake/docker-free', '3145727\n');
    await h.fails(/less than 3 GiB free/, 'preflight.sh');
  });

  test('a container proxy must have its address, and nobody else may join its network', async () => {
    const h = host({ PROXY_MODE: 'network', PROXY_NETWORK: 'proxy', PROXY_ADDRESS: '172.30.243.2' });
    h.write('fake/members', 'web-proxy 172.30.243.2/28\ndayflow-staging-backend-1 172.30.243.3/28\n');
    await h.passes('preflight.sh');
    h.write('fake/members', 'web-proxy 172.30.243.2/28\nother-app 172.30.243.4/28\n');
    await h.fails(/other-app must not join proxy/, 'preflight.sh');
    h.write('fake/members', 'web-proxy 172.30.243.9/28\n');
    await h.fails(/must not join|no container has the proxy address/, 'preflight.sh');
  });
});

describe('deploy.sh and rollback.sh', PARALLEL, () => {
  test('checks, migrates and switches in this order, and records both releases', async () => {
    const h = host();
    await h.passes('deploy.sh', NEW, NEW_REVISION);
    const log = h.log();
    inOrder(log, /get-parameters-by-path/, /loadConfig/, /pg_create_restore_point/, /pg_switch_wal/, /run --rm -T migrate \[b+\]/, NEW_UP);
    never(log, /--stop| down /);
    const release = h.read('state/release.env');
    assert.match(release, new RegExp(`^DAYFLOW_BACKEND_IMAGE=${NEW}$`, 'm'));
    assert.match(release, new RegExp(`^DAYFLOW_PREVIOUS_IMAGE=${OLD}$`, 'm'));

    h.write('fake/labels', `${OLD_REVISION} 1\n`);
    await h.passes('rollback.sh');
    assert.match(h.read('state/release.env'), new RegExp(`^DAYFLOW_BACKEND_IMAGE=${OLD}$`, 'm'));
  });

  test('a version that does not become ready gives way to the old one', async () => {
    const h = host();
    const release = h.read('state/release.env');
    h.write('fake/fail', 'up -d --no-deps .* backend \\[b+\\]\n');
    await h.fails(/the old version is serving again/, 'deploy.sh', NEW, NEW_REVISION);
    inOrder(h.log(), NEW_UP, OLD_UP, /aws sns publish/);
    assert.equal(h.read('state/release.env'), release);
  });

  test('a failed migration leaves the old version alone', async () => {
    const h = host();
    h.write('fake/fail', 'run --rm -T migrate\n');
    await h.fails(/the old version is still serving/, 'deploy.sh', NEW, NEW_REVISION);
    never(h.log(), BACKEND_UP);
  });

  test('refuses other repositories, tags, another revision and another bundle', async () => {
    const h = host();
    await h.fails(/the image must be/, 'deploy.sh', `other.invalid/x${digest('b')}`, NEW_REVISION);
    await h.fails(/the image must be/, 'deploy.sh', `${REPOSITORY}:latest`, NEW_REVISION);
    await h.fails(/not built from this revision/, 'deploy.sh', NEW, OLD_REVISION);
    h.write('fake/labels', `${NEW_REVISION} 2\n`);
    await h.fails(/another version of this bundle/, 'deploy.sh', NEW, NEW_REVISION);
    never(h.log(), /migrate \[|up -d/);
  });

  test('refuses to change anything without a recent backup or working archive', async () => {
    const h = host();
    h.write('fake/info', info(backup('full', NOW - 2 * DAY)));
    h.write('fake/archive', '0\n');
    const output = await h.fails(/recovery is not assured/, 'deploy.sh', NEW, NEW_REVISION);
    assert.match(output, /older than 26 hours/);
    assert.match(output, /archiving is failing/);
    never(h.log(), /-T migrate|up -d/);
  });

  test('a migration that breaks the old version needs --maintenance, which removes the backend first (B19)', async () => {
    const h = host();
    const breaking = '20261219180000_google_deletion';
    h.write('fake/applied', `${INPUTS.migrations.filter((name) => name !== breaking).join('\n')}\n`);
    await h.fails(/cannot work with this schema/, 'deploy.sh', NEW, NEW_REVISION);
    never(h.log(), /-T migrate|--stop|up -d/);
    await h.passes('deploy.sh', NEW, NEW_REVISION, '--maintenance');
    inOrder(h.log(), BACKEND_GONE, /-T migrate/, NEW_UP);
    assert.match(h.read('state/release.env'), /^DAYFLOW_MAINTENANCE=$/m);

    // Back over the same migration: refused, also with --maintenance.
    h.write('fake/applied', `${INPUTS.migrations.join('\n')}\n`);
    h.write('fake/known', h.read('fake/applied').replace(`${breaking}\n`, ''));
    h.write('fake/labels', `${OLD_REVISION} 1\n`);
    h.write('fake/log', '');
    await h.fails(/cannot work with the current schema/, 'rollback.sh');
    await h.fails(/cannot work with the current schema/, 'deploy.sh', OLD, OLD_REVISION, '--maintenance');
    never(h.log(), /-T migrate|--stop|up -d/);
  });

  /** A maintenance over a breaking migration; the migration is applied, then the given thing goes wrong. */
  const brokenMaintenance = async (file: 'fail' | 'kill', pattern: string): Promise<Host> => {
    const h = host();
    const known = h.read('fake/known');
    h.write('fake/applied', known.replace('20261219180000_google_deletion\n', ''));
    h.write(`fake/${file}`, `${pattern}\n`);
    const { status } = await h.run('deploy.sh', NEW, NEW_REVISION, '--maintenance');
    assert.notEqual(status, 0);
    // The record is on the disk before the backend goes and before the schema changes.
    inOrder(h.log(), /sync .*release\.env/, BACKEND_GONE, /-T migrate/);
    never(h.log(), OLD_UP);
    assert.match(h.read('state/release.env'), new RegExp(`^DAYFLOW_BACKEND_IMAGE=${OLD}$`, 'm'));
    assert.match(h.read('state/release.env'), new RegExp(`^DAYFLOW_MAINTENANCE=${NEW_REVISION}$`, 'm'));
    h.write(`fake/${file}`, '');
    h.write('fake/applied', known);
    h.write('fake/log', '');
    return h;
  };

  test('after a failed maintenance nothing starts the old version: reboot, apply-config, rollback, purge', async () => {
    for (const [file, pattern] of [['fail', 'up -d --no-deps .* backend \\[b+\\]'], ['kill', '-T migrate'], ['kill', 'up -d --no-deps .* backend \\[b+\\]']] as const) {
      const h = await brokenMaintenance(file, pattern);
      for (const command of ['start', 'apply-config']) assert.match(await h.passes('stack.sh', command), /did not finish: only PostgreSQL runs/);
      inOrder(h.log(), /up -d .* postgres/, BACKEND_GONE);
      await h.fails(/a maintenance did not finish/, 'rollback.sh');
      assert.match(await h.passes('purge.sh'), /nothing was purged/);
      never(h.log(), /up -d --no-deps|-T purge|PurgeSuccess/);
    }
  });

  test('a script that waited for a failing maintenance sees its record', async () => {
    const h = host();
    h.write('fake/meanwhile', `${h.read('state/release.env')}DAYFLOW_MAINTENANCE=${NEW_REVISION}\n`);
    const before = h.read('state/release.env');
    for (const [script, ...args] of [['stack.sh', 'start'], ['purge.sh'], ['deploy.sh', NEW, NEW_REVISION]] as [string, ...string[]][]) {
      h.write('state/release.env', before);
      h.write('fake/fail', 'up -d --no-deps .* backend \\[b+\\]\n');
      await h.run(script, ...args);
    }
    never(h.log(), /-T purge/);
    never(h.log(), OLD_UP);
  });

  test('after a failed maintenance a normal deployment repairs it; if that fails too, the old version stays off', async () => {
    const h = await brokenMaintenance('fail', 'up -d --no-deps .* backend \\[b+\\]');
    const NEXT = `${REPOSITORY}${digest('d')}`;
    const revision = '3'.repeat(40);
    h.write('fake/labels', `${revision} 1\n`);
    h.write('fake/fail', 'up -d --no-deps .* backend \\[d+\\]\n');
    await h.fails(/the backend is stopped/, 'deploy.sh', NEXT, revision);
    h.write('fake/fail', '-T migrate\n');
    await h.fails(/the migration failed; the backend is stopped/, 'deploy.sh', NEXT, revision);
    never(h.log(), OLD_UP);
    assert.match(await h.passes('stack.sh', 'start'), /did not finish/);

    h.write('fake/fail', '');
    await h.passes('deploy.sh', NEXT, revision);
    assert.match(h.read('state/release.env'), /^DAYFLOW_MAINTENANCE=$/m);
    h.write('fake/log', '');
    await h.passes('stack.sh', 'start');
    step(h.log(), BACKEND_UP);
  });

  test('a migration that did not finish stops every release before anything changes (B19)', async () => {
    const h = host();
    h.write('fake/unfinished', '20261219180000_google_deletion\n');
    for (const mode of [[], ['--maintenance']]) await h.fails(/20261219180000_google_deletion did not finish; bin\/migration\.sh/, 'deploy.sh', NEW, NEW_REVISION, ...mode);
    never(h.log(), /pg_create_restore_point|-T migrate|--stop|up -d/);
    assert.doesNotMatch(h.read('state/release.env'), /MAINTENANCE/);
  });

  test('migration.sh shows the unfinished migration and passes on only the answer of the operator', async () => {
    const h = host();
    const open = '20261219180000_google_deletion';
    await h.fails(/every migration is finished/, 'migration.sh', NEW);
    h.write('fake/unfinished', `${open}\n`);
    assert.match(await h.passes('migration.sh', NEW), new RegExp(`unfinished: ${open}`));
    inOrder(h.log(), new RegExp(`cat prisma/migrations/${open}/migration\\.sql`), /-T migrate .* migrate diff --from-config-datasource --to-schema prisma\/schema\.prisma \[b+\]/);
    never(h.log(), /migrate resolve/);
    await h.fails(/the unfinished migration is/, 'migration.sh', NEW, '--applied', '20261220010000_planner');
    await h.fails(/usage/, 'migration.sh', NEW, '--applied');
    await h.fails(/usage/, 'migration.sh', `other.invalid/x${digest('b')}`);
    never(h.log(), /migrate resolve/);
    for (const answer of ['--rolled-back', '--applied']) {
      await h.passes('migration.sh', NEW, answer, open);
      step(h.log(), new RegExp(`-T migrate .* migrate resolve ${answer} ${open} \\[b+\\]`));
    }
    never(h.log(), /--stop|up -d/);
  });

  test('a breaking migration that never happened: the recorded or a corrected version ends the maintenance, without --maintenance (B19)', async () => {
    for (const recorded of [true, false]) {
      const h = host();
      const without = h.read('fake/known').replace('20261219180000_google_deletion\n', '');
      h.write('fake/applied', without);
      h.write('fake/fail', '-T migrate\n');
      await h.fails(new RegExp(`the migration failed; the backend is stopped; next: migration\\.sh '${NEW}'`), 'deploy.sh', NEW, NEW_REVISION, '--maintenance');
      h.write('fake/fail', '');
      if (recorded) {
        h.write('fake/known', without);
        h.write('fake/labels', `${OLD_REVISION} 1\n`);
      }
      await h.passes('deploy.sh', ...(recorded ? [OLD, OLD_REVISION] : [NEW, NEW_REVISION]));
      step(h.log(), recorded ? OLD_UP : NEW_UP);
      assert.match(h.read('state/release.env'), /^DAYFLOW_MAINTENANCE=$/m);
    }
  });

  test('every script that pulls an image checks the space first', async () => {
    const h = host();
    h.write('fake/docker-free', '3145727\n');
    h.write('fake/fail', 'image inspect registry\n');
    h.write('state/release.env', h.read('state/release.env').replace('PREVIOUS_IMAGE=', `PREVIOUS_IMAGE=${NEW}`).replace('PREVIOUS_REVISION=', `PREVIOUS_REVISION=${NEW_REVISION}`));
    for (const [script, ...args] of [['deploy.sh', NEW, NEW_REVISION], ['rollback.sh'], ['stack.sh', 'apply-config'], ['restore.sh', 'case-1', '--latest']] as [string, ...string[]][]) {
      await h.fails(/less than 3 GiB free/, script, ...args);
    }
    never(h.log(), /docker pull|up -d|run --rm -T/);

    // A start after a boot needs no space when the image is there.
    h.write('fake/fail', '');
    await h.passes('stack.sh', 'start');
  });

  test('a stored but unapplied database password stops a release and a rollback before anything changes', async () => {
    const h = host();
    h.write('fake/fail', 'cmp -s\n');
    await h.fails(/password is not applied/, 'deploy.sh', NEW, NEW_REVISION);
    h.write('state/release.env', h.read('state/release.env').replace('PREVIOUS_IMAGE=', `PREVIOUS_IMAGE=${NEW}`).replace('PREVIOUS_REVISION=', `PREVIOUS_REVISION=${NEW_REVISION}`));
    await h.fails(/password is not applied/, 'rollback.sh');
    never(h.log(), /-T migrate|--stop|up -d/);
  });

  test('a migration that is not classified stops the deployment (B19)', async () => {
    const h = host();
    h.write('fake/known', `${INPUTS.migrations.join('\n')}\n20300101000000_next\n`);
    await h.fails(/20300101000000_next is not classified/, 'deploy.sh', NEW, NEW_REVISION, '--maintenance');
    never(h.log(), /-T migrate|--stop|up -d/);
  });

  test('the first installation creates the repository before the migration and backs up at the end', async () => {
    const h = host({}, false);
    h.write('fake/listening', '');
    await h.fails(/--first-install/, 'deploy.sh', NEW, NEW_REVISION);
    await h.passes('deploy.sh', NEW, NEW_REVISION, '--first-install');
    inOrder(h.log(), /up -d .* postgres/, /stanza-create/, /-T migrate/, NEW_UP, /--type=full backup/);
    await h.fails(/already has a release/, 'deploy.sh', NEW, NEW_REVISION, '--first-install');
  });

  test('a first installation never takes over a database without a record', async () => {
    const h = host({}, false);
    h.write('fake/listening', '');
    mkdirSync(path.join(h.root, 'data', 'pg-case-1', '18', 'docker'), { recursive: true });
    h.write('data/pg-case-1/18/docker/PG_VERSION', '18\n');
    await h.fails(/holds a database already/, 'deploy.sh', NEW, NEW_REVISION, '--first-install');
    never(h.log(), /up -d|migrate \[/);
    assert.ok(!h.has('state/release.env'));
  });
});

describe('check.sh and backup.sh', PARALLEL, () => {
  const metrics = async (h: Host): Promise<Record<string, string>> => {
    h.write('fake/log', '');
    await h.passes('check.sh');
    return Object.fromEntries(h.log().flatMap((line) => { const match = /--metric-name (\S+) --value (\S+)/.exec(line); return match === null ? [] : [[match[1], match[2]]]; }));
  };

  test('a healthy stack, also when it is idle', async () => {
    const found = await metrics(host());
    const expected = { BackendReady: '1', PostgresReady: '1', BackendRestarts: '0', ArchiveHealthy: '1', WalBytes: '33554432', BackupAgeHours: '1', RecoveryWindowDays: '20', RecoveryWindowOk: '1', VerifyAgeDays: '60' };
    for (const [name, value] of Object.entries(expected)) assert.equal(found[name], value, name);
  });

  test('old, damaged, missing and unreadable backups count as bad', async () => {
    const h = host();
    h.write('fake/info', info(backup('full', NOW - 10 * DAY), backup('diff', NOW - 3600, true)));
    const aged = await metrics(h);
    assert.equal(aged.BackupAgeHours, '240');
    assert.equal(aged.RecoveryWindowOk, '0');
    h.write('fake/info', '[]');
    assert.equal((await metrics(h)).BackupAgeHours, '999');
    h.write('fake/fail', 'exec -T|docker inspect\n');
    const down = await metrics(h);
    assert.deepEqual([down.BackendReady, down.PostgresReady, down.ArchiveHealthy, down.BackupAgeHours, down.WalBytes], ['0', '0', '0', '999', undefined]);
  });

  test('verify accepts only a complete, clean report', async () => {
    const h = host();
    await h.passes('backup.sh', 'verify');
    assert.equal((await metrics(h)).VerifyAgeDays, '0');
    for (const report of ['', 'stanza: dayflow\nstatus: error\n', 'stanza: dayflow\nstatus: ok\n  backup: x, status: invalid\n']) {
      h.write('fake/verify', report);
      await h.fails(/verification found errors/, 'backup.sh', 'verify');
    }
  });

  test('a failed backup reports no success', async () => {
    const h = host();
    h.write('fake/fail', '--type=diff backup\n');
    await h.fails(/the diff backup failed/, 'backup.sh', 'diff');
    never(h.log(), /BackupSuccess/);
  });
});

describe('restore, promotion and purge', PARALLEL, () => {
  test('a restore goes to a new directory only and never touches the live stack', async () => {
    const h = host();
    await h.fails(/usage/, 'restore.sh', 'case-1', '--time', '2026-12-30 10:00');
    await h.fails(/usage/, 'restore.sh', 'case-1');
    await h.fails(/usage/, 'restore.sh', 'case-1', '--name', 'deploy-1');
    await h.fails(/exists already/, 'restore.sh', 'initial', '--latest');
    await h.passes('restore.sh', 'case-1', '--time', '2026-12-30 10:00:00+00', '--timeline', 'current');
    const log = h.log();
    step(log, /--type=time --target=2026-12-30 10:00:00\+00 --target-action=promote --target-timeline=current restore/);
    never(log, /compose\.yaml .* (?:up|stop|down)/);
    assert.match(h.read('state/release.env'), /pg-initial$/m);
  });

  test('promotion is ordered, stays closed, and the purge waits for the operator (B20)', async () => {
    const h = host();
    mkdirSync(path.join(h.root, 'data', 'pg-case-1', '18', 'docker'), { recursive: true });
    await h.fails(/holds no PostgreSQL 18 database/, 'promote-restore.sh', 'case-1', '--devices-exported');
    h.write('data/pg-case-1/18/docker/PG_VERSION', '18\n');
    await h.fails(/usage/, 'promote-restore.sh', 'case-1');

    // A failure in the middle leaves the stack closed; the same command then finishes.
    h.write('fake/fail', '-T migrate\n');
    await h.fails(/migration of the restored database failed/, 'promote-restore.sh', 'case-1', '--devices-exported');
    await h.fails(/did not finish/, 'stack.sh', 'open');
    h.write('fake/fail', '');
    h.write('fake/log', '');
    await h.passes('promote-restore.sh', 'case-1', '--devices-exported');
    inOrder(h.log(), /systemctl stop dayflow-purge\.timer/, BACKEND_GONE, /up -d .* postgres/, /history/, /pg_switch_wal/, /dayflow-app-role/, /-T migrate/, /reopen_restore=case-1/, /--type=full backup/);
    never(h.log(), BACKEND_UP);
    assert.match(h.read('state/release.env'), /^DAYFLOW_PG_DIR=.*\/pg-case-1$/m);
    assert.ok(h.has('data/pg-initial/18/docker/PG_VERSION'), 'the replaced directory stays');

    // Closed: no deployment, and a reboot starts only PostgreSQL.
    await h.fails(/closed after a restore/, 'deploy.sh', NEW, NEW_REVISION);
    h.write('fake/log', '');
    await h.passes('stack.sh', 'start');
    never(h.log(), BACKEND_UP);
    step(h.log(), BACKEND_GONE);
    await h.fails(/open the stack first/, 'purge.sh', '--confirm-pending', '2');

    // Opening can fail and be repeated; until it is complete, a reboot finds the stack closed.
    h.write('fake/fail', 'up -d --no-deps\n');
    await h.fails(/backend did not become ready/, 'stack.sh', 'open');
    assert.ok(h.has('state/closed'));
    h.write('fake/fail', '');
    await h.passes('stack.sh', 'open');
    inOrder(h.log(), OLD_UP, /systemctl start dayflow-backup-full\.timer/, /--type=diff backup/);
    assert.ok(!h.has('state/closed'));
    assert.match(await h.passes('purge.sh'), /held after a restore/);
    never(h.log(), /-T purge|PurgeSuccess/);
    await h.passes('purge.sh', '--keep', '00000000-0000-4000-8000-000000000001');
    await h.fails(/2 deletions are pending/, 'purge.sh', '--confirm-pending', '1');
    await h.passes('purge.sh', '--confirm-pending', '2');
    await h.passes('purge.sh');
    inOrder(h.log(), /-T purge/, /PurgeSuccess/);
  });

  test('a promotion stops, closed, when the copy holds a migration that did not finish', async () => {
    const h = host();
    mkdirSync(path.join(h.root, 'data', 'pg-case-1', '18', 'docker'), { recursive: true });
    h.write('data/pg-case-1/18/docker/PG_VERSION', '18\n');
    h.write('state/release.env', `${h.read('state/release.env')}DAYFLOW_MAINTENANCE=${NEW_REVISION}\n`);
    h.write('fake/unfinished', '20261219180000_google_deletion\n');
    await h.fails(/did not finish; bin\/migration\.sh/, 'promote-restore.sh', 'case-1', '--devices-exported');
    never(h.log(), /-T migrate|reopen_restore/);
    assert.match(h.read('state/release.env'), new RegExp(`^DAYFLOW_MAINTENANCE=${NEW_REVISION}$`, 'm'));
    assert.ok(h.has('state/closed'));
    h.write('fake/unfinished', '');
    await h.passes('promote-restore.sh', 'case-1', '--devices-exported');
  });

  test('a promotion ends an unfinished maintenance only when the recorded version fits the copy', async () => {
    for (const fits of [true, false]) {
      const h = host();
      mkdirSync(path.join(h.root, 'data', 'pg-case-1', '18', 'docker'), { recursive: true });
      h.write('data/pg-case-1/18/docker/PG_VERSION', '18\n');
      h.write('state/release.env', `${h.read('state/release.env')}DAYFLOW_MAINTENANCE=${NEW_REVISION}\n`);
      const old = h.read('fake/known').replace('20261219180000_google_deletion\n', '');
      h.write('fake/known', old);
      if (fits) h.write('fake/applied', old);
      await h.passes('promote-restore.sh', 'case-1', '--devices-exported');
      if (fits) step(h.log(), /-T migrate/);
      else never(h.log(), /-T migrate/);
      h.write('fake/log', '');
      await h.passes('stack.sh', 'open');
      if (fits) step(h.log(), OLD_UP);
      else never(h.log(), BACKEND_UP);
      assert.ok(!h.has('state/closed'));
    }
  });

  test('pending deletions with their addresses are only shown on a terminal', async () => {
    const h = host();
    await h.fails(/needs a terminal/, 'purge.sh', '--list-pending');
    never(h.log(), /email/);
  });
});
