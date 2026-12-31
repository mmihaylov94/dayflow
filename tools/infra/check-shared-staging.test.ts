import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { test } from 'node:test';
import { parse } from 'yaml';
import { scanLine } from './check-staging.ts';

const dir = new URL('../../infrastructure/shared-staging/', import.meta.url);
const read = (file: string) => readFileSync(new URL(file, dir), 'utf8').replaceAll('\r\n', '\n');

test('shared staging owns only the API and one-shot jobs', () => {
  const { services, networks } = parse(read('compose.yaml'), { merge: true });
  assert.deepEqual(Object.keys(services).sort(), ['backend', 'migrate']);
  assert.deepEqual(Object.keys(networks).sort(), ['db', 'proxy']);
  for (const net of Object.values(networks)) assert.equal((net as { external: boolean }).external, true);
  const addresses = new Set();
  for (const name of ['backend', 'migrate']) {
    const job = services[name];
    assert.equal(job.image, '${DAYFLOW_IMAGE:-ghcr.io/mmihaylov94/dayflow-backend:latest}');
    for (const key of ['ports', 'build', 'privileged', 'network_mode']) assert.ok(!(key in job));
    assert.deepEqual(Object.keys(job.networks), name === 'backend' ? ['db', 'proxy'] : ['db']);
    addresses.add(job.networks.db.ipv4_address);
    assert.equal(job.env_file, undefined);
    if (name === 'migrate') {
      assert.deepEqual(Object.keys(job.environment), ['DATABASE_URL']);
      assert.deepEqual(job.volumes, ['./postgres/grants.sql:/grants.sql:ro']);
      assert.match(job.environment.DATABASE_URL, /dayflow_migrator:.*MIGRATOR_PASSWORD/);
    } else {
      assert.equal(job.volumes, undefined);
      assert.match(job.environment.DATABASE_URL, /dayflow_runtime:.*RUNTIME_PASSWORD/);
      assert.doesNotMatch(JSON.stringify(job), /MIGRATOR_PASSWORD/);
    }
    assert.equal(job.read_only, true);
    assert.deepEqual(job.cap_drop, ['ALL']);
  }
  assert.equal(addresses.size, 2);
  assert.match(services.backend.healthcheck.test.at(-1), /health\/ready/);
  assert.equal(services.backend.labels['traefik.http.routers.dayflow.tls'], 'true');
  assert.equal(services.backend.labels['traefik.docker.network'], 'dayflow-proxy');
  assert.equal(services.backend.depends_on.migrate.condition, 'service_completed_successfully');
});

test('grants enumerate application tables without schema or migration access', () => {
  const migrations = new URL('../../apps/backend/prisma/migrations/', import.meta.url);
  const tables = readdirSync(migrations, { withFileTypes: true }).filter(e => e.isDirectory())
    .flatMap(e => [...readFileSync(new URL(e.name + '/migration.sql', migrations), 'utf8')
      .matchAll(/CREATE TABLE "(\w+)"/g)].map(m => m[1]));
  const grants = read('postgres/grants.sql');
  assert.ok(tables.length > 0);
  assert.deepEqual(grants.match(/GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE\s+([\w,\s]+?)\s+TO dayflow_runtime;/)?.[1]?.split(/,\s*/).sort(), tables.sort());
  assert.doesNotMatch(grants, /^GRANT .*(?:ALL|CREATE|MAINTAIN|_prisma)/m);
});

test('shared bundle passes the public-file scan', () => {
  for (const item of readdirSync(dir, { recursive: true, withFileTypes: true })) {
    if (!item.isFile()) continue;
    const lines = readFileSync(item.parentPath + '/' + item.name, 'utf8').split('\n');
    lines.forEach((line, n) => assert.deepEqual(scanLine(line.replace(':-ghcr.io/', ':ghcr.io/')), [], item.name + ' line ' + (n + 1)));
  }
});
