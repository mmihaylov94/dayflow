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
