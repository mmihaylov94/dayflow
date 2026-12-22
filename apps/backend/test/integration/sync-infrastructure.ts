// V3-07 infrastructure on PostgreSQL (plan §6 "II"): the real Prisma/driver-adapter error shapes
// that classifyDbError relies on, savepoint recovery, lockAccount, commitRevision and the
// revisions Planner.apply allocates. test/unit/savepoint.test.ts pins the same shapes without a
// database; if this scenario reports another shape, correct classifyDbError and that unit test.
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';

import { commitRevision, lockAccount } from '../../src/database/account-lock.js';
import { classifyDbError, isLockTimeout, withSavepoint } from '../../src/database/savepoint.js';
import type { Prisma, PrismaClient } from '../../src/generated/prisma/client.js';
import { Planner } from '../../src/planner/planner.module.js';
import { seedPlanner } from './planner-scenarios.js';

type Tx = Prisma.TransactionClient;

interface Shape {
  prismaCode: unknown;
  kind: unknown;
  originalCode: unknown;
}

function shape(error: unknown): Shape {
  const e = error as { code?: unknown; meta?: { driverAdapterError?: { name?: unknown; cause?: { kind?: unknown; originalCode?: unknown } } } };
  const adapter = e.meta?.driverAdapterError;
  assert.equal(adapter?.name, 'DriverAdapterError', 'meta.driverAdapterError is not a DriverAdapterError');
  return { prismaCode: e.code, kind: adapter?.cause?.kind, originalCode: adapter?.cause?.originalCode };
}

/** Runs `statement` inside its own savepoint and returns the error it raised. */
async function capture(tx: Tx, statement: () => Promise<unknown>): Promise<unknown> {
  await tx.$executeRawUnsafe('SAVEPOINT spike');
  try {
    await statement();
  } catch (error) {
    await tx.$executeRawUnsafe('ROLLBACK TO SAVEPOINT spike');
    return error;
  }
  assert.fail('the statement did not fail');
}

const stamp = (account_id: string) => ({
  account_id, revision: 1n, origin_device_id: randomUUID(), created_at: new Date('2027-01-03T00:00:00.000Z'),
});

export async function runSyncInfrastructureScenarios(prisma: PrismaClient): Promise<void> {
  const { id: accountId } = await prisma.account.create({ data: {} });
  await seedPlanner(prisma, accountId);
  const seeded = await prisma.task.findFirstOrThrow({ where: { account_id: accountId, series_id: { not: null } } });

  // 1. Error shapes, each in a savepoint of one transaction that stays usable afterwards.
  await prisma.$transaction(async (tx) => {
    const unique = await capture(tx, () => tx.task.create({ data: {
      ...stamp(accountId), id: randomUUID(), title: 'Twin', category_id: seeded.category_id,
      series_id: seeded.series_id, occurrence_date: seeded.occurrence_date, week_start: seeded.week_start,
    } }));
    assert.deepEqual(shape(unique), { prismaCode: 'P2002', kind: 'UniqueConstraintViolation', originalCode: '23505' });
    assert.deepEqual(classifyDbError(unique), {
      sqlState: '23505', constraint: 'tasks_account_id_series_id_occurrence_date_key', code: 'natural_key_conflict',
    });

    const name = await capture(tx, () => tx.category.create({ data: {
      ...stamp(accountId), id: randomUUID(), name: 'Work', name_key: 'work', icon: 'work', sort_key: 'B',
    } }));
    assert.deepEqual(shape(name), { prismaCode: 'P2002', kind: 'UniqueConstraintViolation', originalCode: '23505' });
    assert.equal(classifyDbError(name)?.code, 'invariant_conflict');

    const foreign = await capture(tx, () => tx.task.create({ data: {
      ...stamp(accountId), id: randomUUID(), title: 'Orphan', category_id: 'no_such_category',
    } }));
    assert.deepEqual(shape(foreign), { prismaCode: 'P2003', kind: 'ForeignKeyConstraintViolation', originalCode: '23503' });
    assert.equal(classifyDbError(foreign)?.code, 'invariant_conflict');

    const check = await capture(tx, () => tx.category.create({ data: {
      ...stamp(accountId), id: randomUUID(), name: 'Bad key', name_key: 'bad key', icon: 'work', sort_key: 'A0',
    } }));
    assert.deepEqual(shape(check), { prismaCode: 'P2039', kind: 'postgres', originalCode: '23514' });
    assert.deepEqual(classifyDbError(check), { sqlState: '23514', constraint: 'categories_sort_check', code: 'invariant_conflict' });

    const data = await capture(tx, () => tx.$queryRaw`SELECT 'not a number'::int`);
    assert.deepEqual(shape(data), { prismaCode: 'P2010', kind: 'InvalidInputValue', originalCode: '22P02' });
    assert.equal(classifyDbError(data)?.code, 'invalid');

    const raised = await capture(tx, () => tx.$executeRawUnsafe(`DO $$ BEGIN RAISE EXCEPTION 'spike'; END $$`));
    assert.deepEqual(shape(raised), { prismaCode: 'P2010', kind: 'postgres', originalCode: 'P0001' });
    assert.equal(classifyDbError(raised), undefined);
    assert.equal(isLockTimeout(raised), false);

    // The transaction is still usable after every rolled-back savepoint.
    assert.equal(await tx.task.count({ where: { account_id: accountId } }), 1);
  });

  // 2. withSavepoint: keep:false and a classified failure roll back only that body; anything
  // else is rethrown.
  await assert.rejects(prisma.$transaction(async (tx) => {
    const kept = await withSavepoint(tx, 0, async () => {
      await tx.list.updateMany({ where: { account_id: accountId }, data: { name: 'Dropped' } });
      return { keep: false, value: 'discarded' };
    });
    assert.deepEqual(kept, { ok: true, value: 'discarded' });
    assert.equal((await tx.list.findFirstOrThrow({ where: { account_id: accountId } })).name, 'Prepare');
    const failed = await withSavepoint(tx, 1, async () => {
      await tx.category.create({ data: { ...stamp(accountId), id: randomUUID(), name: 'W', name_key: 'work', icon: 'work', sort_key: 'C' } });
      return { keep: true, value: null };
    });
    assert.ok(!failed.ok && failed.failure.code === 'invariant_conflict' && failed.failure.sqlState === '23505');
    const written = await withSavepoint(tx, 2, async () => {
      await tx.list.updateMany({ where: { account_id: accountId }, data: { name: 'Kept' } });
      return { keep: true, value: 1 };
    });
    assert.deepEqual(written, { ok: true, value: 1 });
    // Rethrown: the whole transaction rolls back, including the kept body above.
    await withSavepoint(tx, 3, () => Promise.reject(new Error('not a database error')));
  }), /not a database error/);
  assert.equal((await prisma.list.findFirstOrThrow({ where: { account_id: accountId } })).name, 'Prepare',
    'an unclassified error must roll the whole transaction back');

  // 3. lockAccount creates the counter row from the highest stored revision, or 0.
  const { id: empty } = await prisma.account.create({ data: {} });
  const [seededState, emptyState, missing] = await prisma.$transaction(async (tx) => [
    await lockAccount(tx, accountId), await lockAccount(tx, empty), await lockAccount(tx, randomUUID()),
  ]);
  assert.equal(seededState?.lastRevision, 1n);
  assert.equal(seededState?.dataGeneration, 1);
  assert.equal(seededState?.prunedThrough, 0n);
  assert.equal(seededState?.purgeAt, null);
  assert.equal(seededState?.accountId, accountId);
  assert.equal(emptyState?.lastRevision, 0n);
  assert.equal(missing, null);

  // 4. commitRevision advances by exactly one and refuses a stale revision.
  const now = new Date('2027-01-05T10:00:00.000Z');
  await prisma.$transaction(async (tx) => {
    const state = await lockAccount(tx, empty);
    assert.ok(state);
    await commitRevision(tx, empty, state.lastRevision + 1n, now);
  });
  await assert.rejects(prisma.$transaction(async (tx) => {
    await lockAccount(tx, empty);
    await commitRevision(tx, empty, 1n, now);
  }), /without the account lock/);
  const advanced = await prisma.accountSync.findUniqueOrThrow({ where: { account_id: empty } });
  assert.equal(advanced.last_revision, 1n);
  assert.equal(advanced.updated_at.toISOString(), now.toISOString());

  // 5. A held account lock makes a writer with a lock timeout fail with 55P03.
  let timedOut: unknown;
  await prisma.$transaction(async (holder) => {
    await lockAccount(holder, accountId);
    timedOut = await prisma.$transaction(async (tx) => {
      await tx.$executeRawUnsafe(`SET LOCAL lock_timeout = '200ms'`);
      await lockAccount(tx, accountId);
    }).then(() => undefined, (error: unknown) => error);
  }, { timeout: 15_000 });
  assert.ok(timedOut, 'the second writer did not wait for the held lock');
  assert.deepEqual(shape(timedOut), { prismaCode: 'P2010', kind: 'postgres', originalCode: '55P03' });
  assert.ok(isLockTimeout(timedOut));
  assert.equal(classifyDbError(timedOut), undefined);

  // 6. Planner.apply allocates last_revision + 1 under the lock and commits it; a purge-pending
  // account is unavailable and nothing moves.
  const planner = new Planner(prisma);
  const context = { accountId, deviceId: randomUUID() };
  const applied = await planner.apply(context, {
    kind: 'edit', changes: [{ entity: 'lists', id: (await prisma.list.findFirstOrThrow({ where: { account_id: accountId } })).id, action: 'update', values: { name: 'Renamed' } }],
  });
  assert.ok(applied.ok && applied.revision === 2n);
  assert.equal((await prisma.accountSync.findUniqueOrThrow({ where: { account_id: accountId } })).last_revision, 2n);
  await prisma.account.update({ where: { id: accountId }, data: { purgeAt: new Date(Date.now() + 86_400_000) } });
  const blocked = await planner.apply(context, {
    kind: 'edit', changes: [{ entity: 'categories', id: 'work_tasks', action: 'update', values: { name: 'Blocked' } }],
  });
  assert.deepEqual(blocked, { ok: false, code: 'account_unavailable' });
  assert.equal((await prisma.accountSync.findUniqueOrThrow({ where: { account_id: accountId } })).last_revision, 2n);

  // 7. Deleting the account cascades the sync state.
  await prisma.account.delete({ where: { id: accountId } });
  assert.equal(await prisma.accountSync.count({ where: { account_id: accountId } }), 0);
}
