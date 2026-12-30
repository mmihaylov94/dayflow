// V3-18: the script that reopens synchronization after a promoted restore
// (infrastructure/staging/postgres/reopen-after-restore.sql) in the run schema. A restore is
// simulated by putting account_sync back to its earlier values. The script changes every account of
// the schema, so this runs after the other synchronization scenarios.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import type { TestContext } from 'node:test';

import { Client } from 'pg';

import { BACKEND_ROOT } from '../support/app.js';
import { schemaIdentifier, withRedaction } from '../support/database-target.js';
import { pullChanges } from './sync-pull-scenarios.js';
import { createHarness, type Device, SEED_REVISION } from './sync-scenarios.js';

const SCRIPT = path.join(BACKEND_ROOT, '..', '..', 'infrastructure', 'staging', 'postgres', 'reopen-after-restore.sql');
const T1 = '10000000-0000-4000-8000-000000000001';

export async function runReopenScenarios(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const script = readFileSync(SCRIPT, 'utf8');
  const title = (from: string, to: string) => [{ opId: 'o1', entity: 'task', id: T1, kind: 'update', baseRevision: SEED_REVISION, fields: { title: { from, to } } }];

  async function reopen(name: string | undefined): Promise<void> {
    const client = new Client({ connectionString: url });
    client.on('error', () => undefined);
    await client.connect();
    try {
      await client.query(`SET search_path TO ${schemaIdentifier(schema)}`);
      if (name !== undefined) await client.query("SELECT set_config('dayflow.reopen_restore', $1, false)", [name]);
      await client.query(script);
    } finally {
      await client.end();
    }
  }
  const stateOf = async (accountId: string) => {
    const state = await h.state(accountId);
    assert.ok(state);
    return state;
  };
  const push = (device: Device, generation: number, cursor: number, from: string, to: string) =>
    h.push(device, { cursor, changes: title(from, to) }, { headers: { 'dayflow-data-generation': String(generation) } });
  async function assertReset(device: Device, generation: number, cursor: number, where: string): Promise<void> {
    for (const reply of [await push(device, generation, cursor, 'x', 'y'), await pullChanges(h, device, { cursor }, { generation: String(generation) })]) {
      assert.equal(reply.status, 409, `${where}: ${reply.text}`);
      assert.equal(reply.json['code'], 'resetRequired', where);
    }
  }

  try {
    await context.test('reopen after restore: refuses without the name of the restore and changes nothing', () => withRedaction(redact, async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      for (const name of [undefined, '', 'Not a label']) await assert.rejects(reopen(name), /set dayflow\.reopen_restore/);
      assert.equal(await h.state(accountId), undefined);
      assert.equal((await pullChanges(h, device, { cursor: SEED_REVISION })).status, 200, 'the session still works');
    }));

    await context.test('reopen after restore: every old cursor is 409 resetRequired, also after new writes and a second restore', () => withRedaction(redact, async () => {
      const accountId = await h.seedAccount();
      const device = await h.addDevice(accountId, 'A');
      const untouched = await h.seedAccount();
      assert.equal(await h.state(untouched), undefined, 'this account never synchronized before the restore point');
      const before = await push(device, 1, SEED_REVISION, 'Prepare', 'Before');
      assert.equal(before.status, 200, before.text);
      const lost = Number(before.json['revision']) + 7;
      const restorePoint = await stateOf(accountId);

      await reopen('case-1');
      const first = await stateOf(accountId);
      assert.ok(first.lastRevision > lost + 1_000_000 && first.prunedThrough === first.lastRevision && first.dataGeneration > 1);
      assert.ok(first.lastRevision < 10 ** 15 && first.dataGeneration < 10 ** 9, 'within the limits of the protocol');
      assert.equal(await h.prisma.syncProcessedOp.count({ where: { account_id: accountId } }), 0);
      assert.equal((await stateOf(untouched)).prunedThrough, (await stateOf(untouched)).lastRevision);
      assert.ok((await stateOf(untouched)).dataGeneration > 1);
      assert.equal(await h.prisma.session.count(), 0);
      assert.equal((await push(device, 1, lost, 'Before', 'x')).status, 401, 'every device signs in again');

      const again = await h.addDevice(accountId, 'B');
      await assertReset(again, 1, lost, 'the old generation');
      await assertReset(again, first.dataGeneration, lost, 'the new generation with a cursor from before');
      const written = await push(again, first.dataGeneration, first.lastRevision, 'Before', 'After');
      assert.equal(written.status, 200, written.text);
      const handedOut = Number(written.json['revision']);
      await assertReset(again, first.dataGeneration, lost, 'after a new write');

      // A second restore, to the same early point: also cursors of the first branch are refused.
      await h.prisma.$executeRaw`UPDATE account_sync SET last_revision = ${restorePoint.lastRevision}, pruned_through = ${restorePoint.prunedThrough},
        data_generation = ${restorePoint.dataGeneration} WHERE account_id = ${accountId}::uuid`;
      await reopen('case-2');
      const second = await stateOf(accountId);
      assert.ok(second.prunedThrough > handedOut);
      const last = await h.addDevice(accountId, 'C');
      await assertReset(last, second.dataGeneration, handedOut, 'a cursor of the first branch');

      // A restore to a point after the reopening still moves both values.
      await reopen('case-3');
      const third = await stateOf(accountId);
      assert.ok(third.lastRevision >= second.lastRevision + 1_000_000 && third.dataGeneration > second.dataGeneration);
    }));
  } finally {
    await h.close();
  }
}
