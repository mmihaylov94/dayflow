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
