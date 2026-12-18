// Tests for tools/infra/check-local.ts. Run with `node --test tools/infra/check-local.test.ts`
// (an explicit path, so the run cannot pass by finding no tests). They need no Docker.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import { describe, test } from 'node:test';
import {
  checkStatic,
  COMPOSE_FILE,
  composeConfig,
  composeDatabaseUrl,
  type Inputs,
  main,
  POSTGRES_PIN_FILE,
  readPostgresPin,
  SKIPPED_LINE,
} from './check-local.ts';

const repositoryRoot = path.resolve(import.meta.dirname, '..', '..');
const read = (file: string): string => readFileSync(path.join(repositoryRoot, ...file.split('/')), 'utf8');

const POSTGRES_IMAGE = `postgres:18.7@sha256:${'a'.repeat(64)}`;
const MAILPIT_IMAGE = `axllent/mailpit:v1.35.1@sha256:${'b'.repeat(64)}`;

const COMPOSE = `name: dayflow-local
services:
  postgres:
    image: ${POSTGRES_IMAGE}
    environment:
      POSTGRES_USER: dayflow
      POSTGRES_PASSWORD: placeholder
      POSTGRES_DB: dayflow
    ports:
      - "127.0.0.1:55432:5432"
    volumes:
      - dayflow-postgres:/var/lib/postgresql
    healthcheck:
      test: ["CMD", "pg_isready", "-h", "127.0.0.1"]
  mailpit:
    image: ${MAILPIT_IMAGE}
    ports:
      - "127.0.0.1:1025:1025"
      - "127.0.0.1:8025:8025"
    healthcheck:
      test: ["CMD", "/mailpit", "readyz"]
volumes:
  dayflow-postgres:
`;

const VALID: Inputs = {
  compose: COMPOSE,
  postgresPin: `export const POSTGRES_IMAGE = '${POSTGRES_IMAGE}';\n`,
};

/** Runs checkStatic with the compose text edited by `replace` (which must change it). */
function withCompose(search: string | RegExp, replacement: string): string[] {
  const compose = VALID.compose.replace(search, replacement);
  assert.notEqual(compose, VALID.compose, 'the test edit did not apply');
  return checkStatic({ ...VALID, compose });
}

function assertError(errors: string[], pattern: RegExp): void {
  assert.ok(errors.some((error) => pattern.test(error)), `expected ${pattern}, got ${JSON.stringify(errors)}`);
}

describe('the repository stack', () => {
  test('infrastructure/local/compose.yaml passes the static checks', () => {
    const errors = checkStatic({ compose: read(COMPOSE_FILE), postgresPin: read(POSTGRES_PIN_FILE) });
    assert.deepEqual(errors, []);
  });

  test('the repository stack yields a local postgresql:// URL', () => {
    const url = new URL(composeDatabaseUrl(read(COMPOSE_FILE)) ?? 'invalid:');
    assert.equal(url.protocol, 'postgresql:');
    assert.equal(url.hostname, '127.0.0.1');
    assert.notEqual(url.username, '');
    assert.notEqual(url.password, '');
  });
});

describe('static checks', () => {
  test('a consistent stack passes', () => {
    assert.deepEqual(checkStatic(VALID), []);
  });

  test('the environment list form is accepted', () => {
    const errors = withCompose(
      /    environment:\n(?: {6}.*\n){3}/,
      '    environment:\n      - POSTGRES_USER=dayflow\n      - POSTGRES_PASSWORD=placeholder\n      - POSTGRES_DB=dayflow\n',
    );
    assert.deepEqual(errors, []);
  });

  test('a file that does not parse fails', () => {
    assertError(checkStatic({ ...VALID, compose: 'services: [\n' }), /does not parse/);
  });

  test('a duplicate key fails', () => {
    assertError(withCompose('name: dayflow-local\n', 'name: dayflow-local\nname: other\n'), /does not parse/);
  });

  test('a wrong project name fails', () => {
    assertError(withCompose('name: dayflow-local', 'name: other'), /project name/);
  });

  test('an extra top-level key fails', () => {
    assertError(withCompose('volumes:\n  dayflow-postgres:', 'secrets: {}\nvolumes:\n  dayflow-postgres:'), /top-level key "secrets"/);
  });

  test('an extra service fails', () => {
    assertError(withCompose(/^volumes:$/m, '  redis:\n    image: redis\nvolumes:'), /services must be exactly mailpit and postgres/);
  });

  test('a missing service fails', () => {
    assertError(withCompose(/  mailpit:\n[\s\S]*?(?=volumes:)/, ''), /services must be exactly/);
  });

  test('an image without a digest fails', () => {
    assertError(withCompose(MAILPIT_IMAGE, 'axllent/mailpit:v1.35.1'), /service mailpit: image must be pinned/);
  });

  test('a short or upper-case digest fails', () => {
    assertError(withCompose(MAILPIT_IMAGE, `axllent/mailpit:v1.35.1@sha256:${'B'.repeat(64)}`), /must be pinned/);
    assertError(withCompose(MAILPIT_IMAGE, `axllent/mailpit:v1.35.1@sha256:${'b'.repeat(63)}`), /must be pinned/);
  });

  for (const tag of ['17.6', '180', 'latest', '18.7-alpine']) {
    test(`postgres tag ${tag} fails`, () => {
      assertError(withCompose(POSTGRES_IMAGE, POSTGRES_IMAGE.replace('18.7', tag)), /postgres:18\.x/);
    });
  }

  test('a postgres image from another repository fails', () => {
    assertError(withCompose(POSTGRES_IMAGE, POSTGRES_IMAGE.replace('postgres:', 'bitnami/postgresql:')), /postgres:18\.x/);
  });

  test('a mailpit v2 tag fails', () => {
    assertError(withCompose(MAILPIT_IMAGE, MAILPIT_IMAGE.replace('v1.35.1', 'v2.0.0')), /axllent\/mailpit:v1\.x/);
  });

  for (const port of ['"55432:5432"', '"0.0.0.0:55432:5432"', '"[::]:55432:5432"', '5432']) {
    test(`port ${port} fails`, () => {
      assertError(withCompose('"127.0.0.1:55432:5432"', port), /must be "127\.0\.0\.1:<host>:<container>"/);
    });
  }

  test('long-syntax ports fail', () => {
    const errors = withCompose('- "127.0.0.1:8025:8025"', '- { target: 8025, published: 8025, host_ip: 127.0.0.1 }');
    assertError(errors, /service mailpit: port/);
  });

  test('a missing or changed mailpit port fails', () => {
    assertError(withCompose('      - "127.0.0.1:1025:1025"\n', ''), /must publish exactly/);
    assertError(withCompose('"127.0.0.1:8025:8025"', '"127.0.0.1:18025:8025"'), /must publish exactly/);
  });

  test('a missing healthcheck fails', () => {
    assertError(withCompose(/    healthcheck:\n      test: \["CMD", "\/mailpit", "readyz"\]\n/, ''), /service mailpit must have an enabled healthcheck/);
  });

  test('a disabled healthcheck fails', () => {
    assertError(withCompose('test: ["CMD", "/mailpit", "readyz"]', 'disable: true'), /service mailpit must have an enabled healthcheck/);
    assertError(withCompose('test: ["CMD", "/mailpit", "readyz"]', 'test: ["NONE"]'), /service mailpit must have an enabled healthcheck/);
  });

  test('the PostgreSQL 17 volume target fails', () => {
    assertError(withCompose('dayflow-postgres:/var/lib/postgresql', 'dayflow-postgres:/var/lib/postgresql/data'), /must mount dayflow-postgres:\/var\/lib\/postgresql/);
  });

  test('an undeclared volume fails', () => {
    assertError(withCompose('volumes:\n  dayflow-postgres:\n', 'volumes:\n  other:\n'), /must be declared/);
  });

  for (const line of ['env_file: .env', 'build: .', 'privileged: true', 'network_mode: host', 'pid: host', 'cap_add: [NET_ADMIN]']) {
    test(`a forbidden key fails (${line})`, () => {
      const key = line.slice(0, line.indexOf(':'));
      assertError(withCompose(`    image: ${MAILPIT_IMAGE}\n`, `    image: ${MAILPIT_IMAGE}\n    ${line}\n`), new RegExp(`service mailpit must not use ${key}`));
    });
  }

  for (const variable of ['POSTGRES_USER', 'POSTGRES_PASSWORD', 'POSTGRES_DB']) {
    test(`a missing or empty ${variable} fails without printing a value`, () => {
      for (const replacement of ['', `${variable}: ""`]) {
        const errors = withCompose(new RegExp(`      ${variable}: \\S+\n`), replacement === '' ? '' : `      ${replacement}\n`);
        assertError(errors, new RegExp(`service postgres must set ${variable}`));
        assert.ok(!errors.join('\n').includes('placeholder'), 'a credential value was printed');
      }
    });
  }

  test('postgres without a published 5432 fails', () => {
    assertError(withCompose('"127.0.0.1:55432:5432"', '"127.0.0.1:55432:5433"'), /must publish container port 5432/);
  });

  test('a postgres image that differs from POSTGRES_IMAGE fails', () => {
    const postgresPin = `export const POSTGRES_IMAGE = 'postgres:18.6@sha256:${'c'.repeat(64)}';\n`;
    assertError(checkStatic({ ...VALID, postgresPin }), /must equal POSTGRES_IMAGE/);
  });
});

describe('the POSTGRES_IMAGE pin', () => {
  test('one line is read, also with CRLF', () => {
    assert.deepEqual(readPostgresPin(`// x\r\nexport const POSTGRES_IMAGE = 'a:b';\r\n`), { image: 'a:b' });
  });

  test('no matching line fails', () => {
    assert.match(readPostgresPin('export const POSTGRES_IMAGE = "a:b";\n').error ?? '', /found 0/);
    assert.match(readPostgresPin("  export const POSTGRES_IMAGE = 'a:b';\n").error ?? '', /found 0/);
    assert.match(readPostgresPin("export const POSTGRES_IMAGE = 'a:b'; // x\n").error ?? '', /found 0/);
  });

  test('two matching lines fail', () => {
    const text = "export const POSTGRES_IMAGE = 'a:b';\nexport const POSTGRES_IMAGE = 'a:c';\n";
    assert.match(readPostgresPin(text).error ?? '', /found 2/);
  });
});

describe('the compose database URL', () => {
  test('is built from the postgres environment and the published port', () => {
    assert.equal(composeDatabaseUrl(COMPOSE), 'postgresql://dayflow:placeholder@127.0.0.1:55432/dayflow');
  });

  test('URL-encodes every part', () => {
    const compose = COMPOSE.replace('POSTGRES_PASSWORD: placeholder', 'POSTGRES_PASSWORD: "p@ss:w/rd"');
    assert.equal(composeDatabaseUrl(compose), 'postgresql://dayflow:p%40ss%3Aw%2Frd@127.0.0.1:55432/dayflow');
  });

  test('accepts the environment list form', () => {
    const compose = COMPOSE.replace(
      /    environment:\n(?: {6}.*\n){3}/,
      '    environment:\n      - POSTGRES_USER=u\n      - POSTGRES_PASSWORD=p\n      - POSTGRES_DB=d\n',
    );
    assert.equal(composeDatabaseUrl(compose), 'postgresql://u:p@127.0.0.1:55432/d');
  });

  test('is undefined without a credential, without 5432 or for an unparsable file', () => {
    assert.equal(composeDatabaseUrl(COMPOSE.replace('      POSTGRES_DB: dayflow\n', '')), undefined);
    assert.equal(composeDatabaseUrl(COMPOSE.replace('"127.0.0.1:55432:5432"', '"127.0.0.1:55432:5433"')), undefined);
    assert.equal(composeDatabaseUrl('services: [\n'), undefined);
  });

  test('--compose-database-url prints only the URL and runs no Docker step', (t) => {
    const written: string[] = [];
    t.mock.method(process.stdout, 'write', (chunk: string) => {
      written.push(chunk);
      return true;
    });
    const logged: string[] = [];
    t.mock.method(console, 'log', (line: string) => logged.push(line));
    // A docker command that would fail if it ran: the URL mode must not call it.
    assert.equal(main(['--compose-database-url'], repositoryRoot, process.execPath), 0);
    assert.deepEqual(logged, []);
    assert.equal(written.length, 1);
    assert.match(written[0] ?? '', /^postgresql:\/\/[^\s]+@127\.0\.0\.1:[0-9]+\/[^\s]+\n$/);
  });

  test('--compose-database-url cannot be combined with --require-docker', (t) => {
    t.mock.method(console, 'error', () => undefined);
    assert.equal(main(['--compose-database-url', '--require-docker'], repositoryRoot, 'unused'), 2);
  });
});

describe('docker compose config', () => {
  const missing = 'dayflow-no-such-docker-command';

  test('a missing docker command is reported as skipped', () => {
    assert.deepEqual(composeConfig(repositoryRoot, missing), { kind: 'skipped' });
  });

  test('without Docker the command prints the SKIPPED line and exits 0', (t) => {
    const lines: string[] = [];
    t.mock.method(console, 'log', (line: string) => lines.push(line));
    assert.equal(main([], repositoryRoot, missing), 0);
    assert.ok(lines.includes(SKIPPED_LINE), JSON.stringify(lines));
  });

  test('--require-docker makes a missing Docker a failure', (t) => {
    t.mock.method(console, 'log', () => undefined);
    const errors: string[] = [];
    t.mock.method(console, 'error', (line: string) => errors.push(line));
    assert.equal(main(['--require-docker'], repositoryRoot, missing), 1);
    assert.match(errors.join('\n'), /Docker is not installed/);
  });

  test('an unknown argument exits 2', (t) => {
    t.mock.method(console, 'error', () => undefined);
    assert.equal(main(['--quick'], repositoryRoot, missing), 2);
  });
});
