// A deterministic smoke run of the benchmark workloads (V3-07 F002) at N = 20 on the migrated run schema. It reuses the
// seed and the workload builders of test/benchmark, sends every workload through the real HTTP application (fixed
// clock) and asserts what a regression would break first: HTTP 200, only the statuses the workload expects, a batch
// that is replayed byte for byte, and accounts that are removed again. It measures nothing.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import type { TestContext } from 'node:test';

import { Client } from 'pg';

import { cloneAccount, deleteAccount, seedTemplate, snapshotAccount } from '../benchmark/seed.js';
import { type Json, WORKLOADS, type WorkloadContext } from '../benchmark/workloads.js';
import { withRedaction } from '../support/database-target.js';
import { createHarness } from './sync-scenarios.js';

const N = 20;

export async function runSyncBenchSmoke(url: string, schema: string, context: TestContext, redact: (text: string) => string): Promise<void> {
  const h = await createHarness(url, schema);
  const sql = new Client({ connectionString: url, options: `-c search_path=${schema}` });
  sql.on('error', () => undefined);
  await sql.connect();
  const accounts: string[] = [];
  try {
    const template = await seedTemplate(sql);
    accounts.push(template);
    for (const workload of WORKLOADS) {
      await context.test(`bench smoke · ${workload.id} ${workload.title} at N=${N}`, () => withRedaction(redact, async () => {
        const account = await cloneAccount(sql, schema, template);
        accounts.push(account);
        // The harness device has a session on the harness clock; seed.addDevice would use the real one.
        const device = await h.addDevice(account, 'bench');
        const send = async (changes: Json[], batchId: string, cursor?: number) => {
          const current = cursor ?? Number((await snapshotAccount(sql, account)).lastRevision);
          return { cursor: current, reply: await h.push(device, { cursor: current, changes }, { batchId, check: false }) };
        };
        const workloadContext: WorkloadContext = {
          size: N, account, sql,
          push: async (changes, batchId) => {
            const { cursor, reply } = await send(changes, batchId);
            return { status: reply.status, cursor };
          },
        };
        const prepared = await workload.prepare?.(workloadContext);
        const built = workload.build(workloadContext, prepared);
        const batchId = built.batchId ?? `smoke-${randomUUID()}`;
        const { cursor, reply } = await send(built.changes, batchId, built.cursor);
        assert.equal(reply.status, 200, `${workload.id}: ${reply.text.slice(0, 300)}`);
        const results = reply.json['results'] as Json[];
        assert.ok(results.length > 0, `${workload.id}: no results`);
        for (const result of results) {
          assert.ok(workload.expected.includes(String(result['status'])), `${workload.id}: unexpected ${JSON.stringify(result).slice(0, 200)}`);
        }
        const replay = await h.push(device, { cursor, changes: built.changes }, { batchId, check: false });
        assert.equal(replay.status, 200, `${workload.id}: replay`);
        assert.equal(replay.text, reply.text, `${workload.id}: the replay is not byte-identical`);
      }));
    }
  } finally {
    for (const account of accounts.reverse()) await deleteAccount(sql, account).catch(() => undefined);
    await sql.end();
    await h.close();
  }
}
