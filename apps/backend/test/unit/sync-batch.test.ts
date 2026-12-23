// The push batch's F002 H2 wiring against a fake planner and transaction (no database): the work
// budget (413 batch_too_complex only past MIN_MAX_CHANGES evaluated changes; the category catalog
// charged once per batch), the after-images that replace the
// re-read (P1) with their test-mode cross-check, and the category cache dropped when a savepoint
// rolls back (P2).
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { ProblemException } from '../../src/common/problem.js';
import type { Entity } from '../../src/planner/model.js';
import type { Applied, Planner, StoredRow, StoredTombstone } from '../../src/planner/planner.module.js';
import { Batch, type BatchDependencies } from '../../src/sync/operations.js';
import { FIXED_OP_COST, MAX_INTENT_BYTES, MIN_MAX_CHANGES } from '../../src/sync/protocol.js';

const ACCOUNT = '00000000-0000-4000-8000-0000000000aa';
const REVISION = 7n;
/** Task IDs ...0001 upwards; enough for a batch past the budget floor (MIN_MAX_CHANGES). */
const ids = Array.from({ length: MIN_MAX_CHANGES + 2 }, (_, index) => `10000000-0000-4000-8000-${String(index + 1).padStart(12, '0')}`);

interface Entry { row?: StoredRow; tombstone?: StoredTombstone }

/** A fake planner over an in-memory "database" of tasks; every apply deletes its task. */
function fakes(options: { cost?: number; catalog?: number; faithful?: boolean; failWith?: unknown } = {}) {
  const db = new Map<string, Entry>(ids.map((id) => [`tasks/${id}`, {
    row: { entity: 'tasks' as Entity, id, revision: 1n, values: { id, title: 'Task' } },
  }]));
  const calls = { forgot: 0, snapshots: 0, statements: [] as string[] };
  const planner = {
    async snapshot(_tx: unknown, _account: string, refs: ReadonlyArray<{ entity: Entity; id: string }>) {
      calls.snapshots++;
      const rows: StoredRow[] = [];
      const tombstones: StoredTombstone[] = [];
      for (const ref of refs) {
        const entry = db.get(`${ref.entity}/${ref.id}`);
        if (entry?.row) rows.push(entry.row);
        if (entry?.tombstone) tombstones.push(entry.tombstone);
      }
      return { rows, tombstones };
    },
    async applyIn(_tx: unknown, _context: unknown, group: { changes: { entity: Entity; id: string }[] }): Promise<Applied> {
      if (options.failWith) throw options.failWith;
      const [change] = group.changes;
      assert.ok(change);
      const tombstone: StoredTombstone = { entity: change.entity, id: change.id, reason: 'deleted', replaced_by: null, revision: REVISION };
      // An unfaithful database keeps the row, so the after-images no longer match it.
      if (options.faithful !== false) db.set(`${change.entity}/${change.id}`, { tombstone });
      return {
        result: { ok: true, adjustments: [], after: {} } as unknown as Applied['result'],
        written: [{ entity: change.entity, id: change.id, kind: 'row' }, { entity: change.entity, id: change.id, kind: 'tombstone' }],
        cost: options.cost ?? 1,
        catalog: options.catalog ?? 0,
        images: { rows: [], tombstones: [tombstone] },
      };
    },
    forgetCategories() {
      calls.forgot++;
    },
  };
  const tx = { async $executeRawUnsafe(sql: string) { calls.statements.push(sql); return 0; } };
  const deps = (extra: Partial<BatchDependencies> = {}): BatchDependencies => ({
    tx: tx as unknown as BatchDependencies['tx'], planner: planner as unknown as Planner,
    context: { accountId: ACCOUNT, deviceId: '20000000-0000-4000-8000-000000000001', revision: REVISION, now: new Date(0) },
    onDbFailure: () => undefined, ...extra,
  });
  return { db, calls, deps };
}

const deletes = (count: number) => ids.slice(0, count).map((id, index) => ({ opId: `o${index + 1}`, entity: 'task', id, kind: 'delete', baseRevision: 1 }));

test('the work budget refuses nothing before MIN_MAX_CHANGES changes, then answers 413 batch_too_complex with processedChanges ≥ 400 (D-173 F1)', async () => {
  // Within the floor every change runs, however far over the budget.
  const within = new Batch(fakes({ cost: 10_000 }).deps({ maxBatchWork: 25 }));
  const results = await within.run(deletes(MIN_MAX_CHANGES) as never);
  assert.equal(results.length, MIN_MAX_CHANGES);
  assert.ok(results.every((result) => result.status === 'applied'));

  // Past the floor, the next change is refused once the budget is exceeded.
  const { deps, db } = fakes({ cost: 50 });
  await assert.rejects(new Batch(deps({ maxBatchWork: 25 })).run(deletes(MIN_MAX_CHANGES + 2) as never), (error: unknown) => {
    assert.ok(error instanceof ProblemException);
    assert.equal(error.code, 'batch_too_complex');
    assert.equal(error.getStatus(), 413);
    assert.equal(error.extensions?.processedChanges, MIN_MAX_CHANGES);
    return true;
  });
  // The first 400 changes ran (rolled back with the transaction by the caller); the next did not.
  assert.ok(db.get(`tasks/${ids[MIN_MAX_CHANGES - 1]}`)?.tombstone);
  assert.ok(db.get(`tasks/${ids[MIN_MAX_CHANGES]}`)?.row);
});

test('the category catalog is charged once per batch, not per change (D-173 F1)', async () => {
  const { deps } = fakes({ cost: 5, catalog: 120 });
  const batch = new Batch(deps());
  await batch.run(deletes(3) as never);
  assert.deepEqual(batch.workSpent, { units: 3 * (FIXED_OP_COST + 5) + 120, maxOpUnits: FIXED_OP_COST + 5 + 120 });
  // The count does not depend on how many changes read the catalog.
  const one = new Batch(fakes({ cost: 5, catalog: 120 }).deps());
  await one.run(deletes(1) as never);
  assert.equal(one.workSpent.units, FIXED_OP_COST + 5 + 120);
});

test('within the budget every change runs; the default budget is used when none is given', async () => {
  const { deps } = fakes({ cost: 50 });
  const results = await new Batch(deps()).run(deletes(3) as never);
  assert.deepEqual(results.map((result) => result.status), ['applied', 'applied', 'applied']);
});

test('workSpent reports the batch units and the costliest ordinary operation (D-173)', async () => {
  const { deps } = fakes({ cost: 50 });
  const batch = new Batch(deps());
  assert.deepEqual(batch.workSpent, { units: 0, maxOpUnits: 0 });
  await batch.run(deletes(3) as never);
  assert.deepEqual(batch.workSpent, { units: 3 * (FIXED_OP_COST + 50), maxOpUnits: FIXED_OP_COST + 50 });
});

test('groupLimits from the test-only override: a group over maxGroupChanges is rejected alone with changes/too_large', async () => {
  const { deps, calls } = fakes();
  const group = { groupId: 'g1', intent: { kind: 'edit' }, changes: deletes(2).map((change, index) => ({ ...change, opId: `m${index}` })) };
  const results = await new Batch(deps({ groupLimits: { maxGroupChanges: 1, maxIntentBytes: MAX_INTENT_BYTES } }))
    .run([group, deletes(3)[2]] as never);
  const [rejected, applied] = results as unknown as [{ status: string; code?: string; errors?: unknown }, { status: string }];
  assert.equal(rejected.status, 'rejected');
  assert.equal(rejected.code, 'invalid');
  assert.deepEqual(rejected.errors, [{ field: 'changes[0].changes', code: 'too_large' }]);
  assert.equal(applied.status, 'applied');
  assert.equal(calls.snapshots, 1);
});

test('P1: a kept write advances the state from its after-images without a re-read, and the test-mode check agrees with the database', async () => {
  const quiet = fakes();
  await new Batch(quiet.deps()).run(deletes(2) as never);
  // One batch-start snapshot only: no re-read after the writes.
  assert.equal(quiet.calls.snapshots, 1);

  const checked = fakes();
  const results = await new Batch(checked.deps({ checkAfterImages: true })).run(deletes(2) as never);
  assert.deepEqual(results.map((result) => result.status), ['applied', 'applied']);
  assert.equal(checked.calls.snapshots, 3);
});

test('P1 test mode: after-images that differ from the database fail the batch, naming entity, id and parts only', async () => {
  const { deps } = fakes({ faithful: false });
  await assert.rejects(new Batch(deps({ checkAfterImages: true })).run(deletes(1) as never), (error: unknown) => {
    assert.ok(error instanceof Error);
    assert.match(error.message, /^After-images differ from the database: tasks\/10000000-0000-4000-8000-000000000001: row missing; tombstone$/);
    assert.doesNotMatch(error.message, /Task/);
    return true;
  });
});

test('P2: a savepoint rolled back by a database rejection drops the cached category catalog', async () => {
  const unique = Object.assign(new Error('duplicate key'), { code: '23505', severity: 'ERROR', constraint: 'some_unique_key' });
  const { deps, calls } = fakes({ failWith: unique });
  const [result] = await new Batch(deps()).run(deletes(1) as never);
  assert.equal(result?.status, 'rejected');
  assert.equal(calls.forgot, 1);
  assert.ok(calls.statements.some((sql) => sql.startsWith('ROLLBACK TO SAVEPOINT')));
});
