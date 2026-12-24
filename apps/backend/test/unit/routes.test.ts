// AC-BE1 route table: every production route except the two probes is under /v1.
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';

import { AppModule } from '../../src/app.module.js';
import { memoryLogger, type RunningApp, startApp, testConfig } from '../support/app.js';
import { discoverRoutes } from '../support/routes.js';

const PROBES = ['GET /health/live', 'GET /health/ready'];

let running: RunningApp;

before(async () => {
  running = await startApp(AppModule.register(testConfig(), memoryLogger().logger));
});

after(async () => {
  await running.close();
});

test('every route except the two probes starts with /v1/', () => {
  const routes = discoverRoutes(running.app).map(({ method, path }) => `${method} ${path}`);
  assert.ok(routes.length >= PROBES.length, 'route discovery found nothing');
  for (const probe of PROBES) assert.ok(routes.includes(probe), `${probe} is not registered`);
  for (const route of routes) {
    if (PROBES.includes(route)) continue;
    assert.match(route, /^[A-Z]+ \/v1\//, `${route} is outside /v1`);
  }
});

test('every discovered route is served at its discovered path', async () => {
  for (const { method, path } of discoverRoutes(running.app)) {
    const response = await fetch(`${running.baseUrl}${path}`, { method });
    const body = await response.text();
    const notFound = response.status === 404 && body.includes('"code":"not_found"');
    assert.ok(!notFound, `${method} ${path} is not served`);
  }
});

// V3-07: POST /v1/sync/push. The protocol check runs before any database access, so these requests
// need no database (the unreachable test database is never touched).
const PUSH = '/v1/sync/push';
const json = { 'content-type': 'application/json' };
const syncRange = (response: Response, where: string) => {
  assert.equal(response.headers.get('dayflow-sync-protocol-min'), '1', `${where}: Dayflow-Sync-Protocol-Min`);
  assert.equal(response.headers.get('dayflow-sync-protocol-max'), '1', `${where}: Dayflow-Sync-Protocol-Max`);
};

test('POST /v1/sync/push is registered', () => {
  const routes = discoverRoutes(running.app).map(({ method, path }) => `${method} ${path}`);
  assert.ok(routes.includes(`POST ${PUSH}`));
});

test('AC-SY7: an old, new or missing protocol is answered before the database, with the range headers on every problem', async () => {
  const push = (protocol: string | undefined, body = '{}') =>
    fetch(`${running.baseUrl}${PUSH}`, { method: 'POST', headers: { ...json, ...(protocol === undefined ? {} : { 'dayflow-sync-protocol': protocol }) }, body });
  const cases: [string | undefined, number, string][] = [
    ['0', 426, 'client_upgrade_required'],
    ['2', 400, 'unsupported_protocol'],
    [undefined, 400, 'invalid'],
    ['one', 400, 'invalid'],
  ];
  for (const [protocol, status, code] of cases) {
    const response = await push(protocol);
    assert.equal(response.status, status, String(protocol));
    syncRange(response, String(protocol));
    assert.equal(((await response.json()) as { code: string }).code, code, String(protocol));
  }
});

test('the range headers are set on every /v1/sync response, also on 404 and 415, and not on other routes', async () => {
  const missing = await fetch(`${running.baseUrl}/v1/sync/nope`);
  assert.equal(missing.status, 404);
  syncRange(missing, '404');
  await missing.arrayBuffer();
  const media = await fetch(`${running.baseUrl}${PUSH}`, { method: 'POST', headers: { 'content-type': 'text/plain', 'dayflow-sync-protocol': '1' }, body: 'x' });
  assert.equal(media.status, 415);
  syncRange(media, '415');
  await media.arrayBuffer();
  const live = await fetch(`${running.baseUrl}/health/live`);
  assert.equal(live.headers.get('dayflow-sync-protocol-min'), null);
  await live.arrayBuffer();
});

test('Q3: the push body limit is 16 MiB (200 kB passes the parser), other routes keep 100 kB', async () => {
  const padded = (bytes: number) => JSON.stringify({ pad: 'x'.repeat(bytes) });
  const medium = await fetch(`${running.baseUrl}${PUSH}`, { method: 'POST', headers: { ...json, 'dayflow-sync-protocol': '0' }, body: padded(200 * 1024) });
  assert.equal(medium.status, 426, 'the body parser refused 200 kB on the push route');
  await medium.arrayBuffer();

  const huge = await fetch(`${running.baseUrl}${PUSH}`, { method: 'POST', headers: { ...json, 'dayflow-sync-protocol': '1' }, body: padded(16 * 1024 * 1024 + 1024) });
  assert.equal(huge.status, 413);
  syncRange(huge, '413');
  assert.equal(((await huge.json()) as { code: string }).code, 'payload_too_large');

  const auth = await fetch(`${running.baseUrl}/v1/auth/sign-in`, { method: 'POST', headers: json, body: padded(200 * 1024) });
  assert.equal(auth.status, 413);
  assert.equal(((await auth.json()) as { code: string }).code, 'payload_too_large');
  assert.equal(auth.headers.get('dayflow-sync-protocol-min'), null);
});

// V3-08: GET /v1/sync/changes and /v1/sync/snapshot. The protocol and query checks run before any
// database access, so no database is needed here.
for (const route of ['/v1/sync/changes?cursor=0', '/v1/sync/snapshot']) {
  const path = route.split('?')[0] ?? route;

  test(`GET ${path} is registered`, () => {
    const routes = discoverRoutes(running.app).map((found) => `${found.method} ${found.path}`);
    assert.ok(routes.includes(`GET ${path}`));
  });

  test(`GET ${path}: an old, new or missing protocol is answered before the database, with the range headers`, async () => {
    const cases: [string | undefined, number, string][] = [
      ['0', 426, 'client_upgrade_required'],
      ['2', 400, 'unsupported_protocol'],
      [undefined, 400, 'invalid'],
      ['one', 400, 'invalid'],
    ];
    for (const [protocol, status, code] of cases) {
      const response = await fetch(`${running.baseUrl}${route}`, { headers: protocol === undefined ? {} : { 'dayflow-sync-protocol': protocol } });
      assert.equal(response.status, status, String(protocol));
      syncRange(response, String(protocol));
      assert.equal(((await response.json()) as { code: string }).code, code, String(protocol));
    }
  });
}

test('GET /v1/sync/changes: malformed query and headers are 400 invalid before the database, naming the field', async () => {
  const base = { 'dayflow-sync-protocol': '1', 'dayflow-data-generation': '1' };
  const cases: [string, Record<string, string>, string, string][] = [
    ['/v1/sync/changes', base, 'cursor', 'required'],
    ['/v1/sync/changes?cursor=-1', base, 'cursor', 'invalid'],
    ['/v1/sync/changes?cursor=01', base, 'cursor', 'invalid'],
    ['/v1/sync/changes?cursor=1.5', base, 'cursor', 'invalid'],
    ['/v1/sync/changes?cursor=9007199254740992', base, 'cursor', 'invalid'],
    ['/v1/sync/changes?cursor=0&cursor=1', base, 'cursor', 'invalid'],
    ['/v1/sync/changes?cursor=5&upTo=4', base, 'upTo', 'invalid'],
    ['/v1/sync/changes?cursor=0&upTo=x', base, 'upTo', 'invalid'],
    ['/v1/sync/changes?cursor=0&limit=0', base, 'limit', 'invalid'],
    ['/v1/sync/changes?cursor=0&limit=1001', base, 'limit', 'invalid'],
    ['/v1/sync/changes?cursor=0&limit=abc', base, 'limit', 'invalid'],
    ['/v1/sync/changes?cursor=0', { 'dayflow-sync-protocol': '1' }, 'Dayflow-Data-Generation', 'required'],
    ['/v1/sync/changes?cursor=0', { ...base, 'dayflow-data-generation': '0' }, 'Dayflow-Data-Generation', 'invalid'],
  ];
  for (const [target, headers, field, code] of cases) {
    const response = await fetch(`${running.baseUrl}${target}`, { headers });
    assert.equal(response.status, 400, target);
    syncRange(response, target);
    const body = (await response.json()) as { code: string; errors?: { field: string; code: string }[] };
    assert.equal(body.code, 'invalid', target);
    assert.ok(body.errors?.some((e) => e.field === field && e.code === code), `${target}: ${JSON.stringify(body.errors)}`);
  }
});

test('GET /v1/sync/snapshot: malformed query and headers are 400 invalid before the database, naming the field', async () => {
  const proto = { 'dayflow-sync-protocol': '1' };
  const generation = { ...proto, 'dayflow-data-generation': '1' };
  const task = 'task:10000000-0000-4000-8000-000000000001';
  const cases: [string, Record<string, string>, string][] = [
    [`/v1/sync/snapshot?after=${task}`, proto, 'Dayflow-Data-Generation'],
    ['/v1/sync/snapshot?after=widget:1', generation, 'after'],
    ['/v1/sync/snapshot?after=task', generation, 'after'],
    ['/v1/sync/snapshot?after=task:not-a-uuid', generation, 'after'],
    ['/v1/sync/snapshot?limit=0', proto, 'limit'],
    ['/v1/sync/snapshot?limit=1001', proto, 'limit'],
    ['/v1/sync/snapshot', { ...proto, 'dayflow-data-generation': 'x' }, 'Dayflow-Data-Generation'],
  ];
  for (const [target, headers, field] of cases) {
    const response = await fetch(`${running.baseUrl}${target}`, { headers });
    assert.equal(response.status, 400, target);
    syncRange(response, target);
    const body = (await response.json()) as { code: string; errors?: { field: string }[] };
    assert.equal(body.code, 'invalid', target);
    assert.ok(body.errors?.some((e) => e.field === field), `${target}: ${JSON.stringify(body.errors)}`);
  }
});

// V3-09: the migration routes check the protocol before the database, carry the range headers and
// take raw chunk bytes up to the chunk limit.
const UPLOAD = '/v1/migration/uploads/7c9e6679-7425-40de-944b-e07fc1f90ae7';
test('V3-09: migration routes answer protocol problems before the database, with the range headers', async () => {
  const cases: [string, string, Record<string, string>][] = [
    ['POST', '/v1/migration/uploads', { 'content-type': 'application/json' }],
    ['PUT', `${UPLOAD}/chunks/0`, { 'content-type': 'application/octet-stream' }],
    ['POST', `${UPLOAD}/commit`, {}],
    ['POST', `${UPLOAD}/abort`, {}],
  ];
  for (const [method, route, headers] of cases) {
    for (const [protocol, status, code] of [[undefined, 400, 'invalid'], ['0', 426, 'client_upgrade_required'], ['2', 400, 'unsupported_protocol']] as const) {
      const response = await fetch(`${running.baseUrl}${route}`, {
        method, headers: { ...headers, ...(protocol === undefined ? {} : { 'dayflow-sync-protocol': protocol }) }, body: method === 'PUT' ? 'x' : '{}',
      });
      assert.equal(response.status, status, `${method} ${route} ${String(protocol)}`);
      assert.equal(((await response.json()) as { code: string }).code, code);
      syncRange(response, `${method} ${route}`);
    }
  }
});

test('V3-09: a chunk must be application/octet-stream (415) and at most the chunk limit (413)', async () => {
  const wrong = await fetch(`${running.baseUrl}${UPLOAD}/chunks/0`, { method: 'PUT', headers: { 'content-type': 'text/plain', 'dayflow-sync-protocol': '1' }, body: 'x' });
  assert.equal(wrong.status, 415);
  syncRange(wrong, '415');
  const huge = await fetch(`${running.baseUrl}${UPLOAD}/chunks/0`, {
    method: 'PUT', headers: { 'content-type': 'application/octet-stream', 'dayflow-sync-protocol': '1' }, body: Buffer.alloc(4 * 1024 * 1024 + 1),
  });
  assert.equal(huge.status, 413);
  assert.equal(((await huge.json()) as { code: string }).code, 'payload_too_large');
  syncRange(huge, '413');
  const index = await fetch(`${running.baseUrl}${UPLOAD}/chunks/x`, { method: 'PUT', headers: { 'content-type': 'application/octet-stream', 'dayflow-sync-protocol': '1' }, body: 'x' });
  assert.equal(index.status, 400);
});
