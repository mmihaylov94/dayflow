// classifyDbError and withSavepoint without a database (plan §2.3, F1). The error shapes are
// derived from the sources of @prisma/adapter-pg 7.10.1 (convertDriverError, mapDriverError) and
// @prisma/client 7.10.1 (a DriverAdapterError wrapped in PrismaClientKnownRequestError
// `meta.driverAdapterError`: P2002/P2003/P2011/P2000/P2007 by kind for model queries, P2039 for
// other SQLSTATEs, P2010 for raw queries). test/integration/sync-infrastructure.ts captures the
// real shapes on PostgreSQL; if they differ, correct classifyDbError and these cases together.
import assert from 'node:assert/strict';
import { describe, test } from 'node:test';

import { classifyDbError, isLockTimeout, withSavepoint } from '../../src/database/savepoint.js';
import { Prisma } from '../../src/generated/prisma/client.js';

const NATURAL_KEY = 'tasks_account_id_series_id_occurrence_date_key';

// The adapter's error class is not a direct dependency; its shape is name, message and cause.
function driverAdapterError(cause: Record<string, unknown>) {
  return Object.assign(new Error(String(cause['kind'])), { name: 'DriverAdapterError', cause });
}

function prisma(code: string, cause: Record<string, unknown>): Error {
  return new Prisma.PrismaClientKnownRequestError(`fixture ${code}`, {
    code, clientVersion: '7.10.1', meta: { driverAdapterError: driverAdapterError(cause) },
  });
}

const unique = (constraint: Record<string, unknown> | undefined, message = 'duplicate key value') =>
  prisma('P2002', { kind: 'UniqueConstraintViolation', originalCode: '23505', originalMessage: message, constraint, table: 'tasks' });
const postgres = (prismaCode: string, sqlState: string, message: string) =>
  prisma(prismaCode, { kind: 'postgres', code: sqlState, severity: 'ERROR', message, originalCode: sqlState, originalMessage: message });

describe('classifyDbError', () => {
  test('the tasks occurrence key is a natural key conflict, by index or by fields', () => {
    assert.deepEqual(classifyDbError(unique({ index: NATURAL_KEY })), {
      sqlState: '23505', constraint: NATURAL_KEY, code: 'natural_key_conflict',
    });
    assert.equal(classifyDbError(unique({ fields: ['account_id', 'series_id', 'occurrence_date'] }))?.code, 'natural_key_conflict');
  });

  test('every other class 23 violation is an invariant conflict without a rule', () => {
    assert.deepEqual(classifyDbError(unique({ index: 'categories_account_id_name_key_key' })), {
      sqlState: '23505', constraint: 'categories_account_id_name_key_key', code: 'invariant_conflict',
    });
    const foreign = prisma('P2003', { kind: 'ForeignKeyConstraintViolation', originalCode: '23503', originalMessage: 'fk', constraint: { index: 'tasks_account_id_category_id_fkey' } });
    assert.equal(classifyDbError(foreign)?.code, 'invariant_conflict');
    const notNull = prisma('P2011', { kind: 'NullConstraintViolation', originalCode: '23502', originalMessage: 'null' });
    assert.deepEqual(classifyDbError(notNull), { sqlState: '23502', code: 'invariant_conflict' });
    const check = postgres('P2039', '23514', 'new row for relation "categories" violates check constraint "categories_sort_check"');
    assert.deepEqual(classifyDbError(check), { sqlState: '23514', constraint: 'categories_sort_check', code: 'invariant_conflict' });
    // A raw query wraps the same driver error as P2010.
    assert.equal(classifyDbError(postgres('P2010', '23514', 'check'))?.code, 'invariant_conflict');
  });

  test('class 22 is invalid', () => {
    assert.equal(classifyDbError(prisma('P2010', { kind: 'InvalidInputValue', originalCode: '22P02', originalMessage: 'x' }))?.code, 'invalid');
    assert.equal(classifyDbError(prisma('P2000', { kind: 'LengthMismatch', originalCode: '22001', originalMessage: 'x' }))?.code, 'invalid');
    assert.equal(classifyDbError(postgres('P2039', '22008', 'date out of range'))?.code, 'invalid');
  });

  test('a pg DatabaseError and an unwrapped DriverAdapterError are read too', () => {
    const pg = Object.assign(new Error('duplicate'), { code: '23505', severity: 'ERROR', constraint: NATURAL_KEY });
    assert.equal(classifyDbError(pg)?.code, 'natural_key_conflict');
    assert.equal(classifyDbError(new Error('wrapped', { cause: pg }))?.code, 'natural_key_conflict');
    const bare = driverAdapterError({ kind: 'postgres', originalCode: '23514', originalMessage: 'check' });
    assert.equal(classifyDbError(bare)?.code, 'invariant_conflict');
  });

  test('anything else is not deterministic and aborts the batch', () => {
    for (const error of [
      postgres('P2010', 'P0001', 'raised'),
      postgres('P2010', '55P03', 'lock timeout'),
      postgres('P2010', '57014', 'statement timeout'),
      prisma('P2034', { kind: 'TransactionWriteConflict', originalCode: '40001', originalMessage: 'serialization' }),
      prisma('P1001', { kind: 'DatabaseNotReachable' }),
      new Prisma.PrismaClientKnownRequestError('transaction closed', { code: 'P2028', clientVersion: '7.10.1' }),
      new Error('plain'),
      'text',
      null,
    ]) {
      assert.equal(classifyDbError(error), undefined);
    }
    const cyclic: { cause?: unknown } = new Error('cycle');
    cyclic.cause = cyclic;
    assert.equal(classifyDbError(cyclic), undefined);
  });

  test('isLockTimeout recognizes 55P03 and 57014 only', () => {
    assert.ok(isLockTimeout(postgres('P2010', '55P03', 'lock timeout')));
    assert.ok(isLockTimeout(postgres('P2039', '57014', 'statement timeout')));
    assert.ok(!isLockTimeout(postgres('P2010', 'P0001', 'raised')));
    assert.ok(!isLockTimeout(new Error('timeout')));
  });
});

describe('withSavepoint', () => {
  function fakeTx() {
    const statements: string[] = [];
    const tx = { $executeRawUnsafe: async (sql: string) => { statements.push(sql); return 0; } };
    return { statements, tx: tx as unknown as Prisma.TransactionClient };
  }

  test('keep: true releases, keep: false rolls back, both answer ok', async () => {
    const { statements, tx } = fakeTx();
    assert.deepEqual(await withSavepoint(tx, 3, async () => ({ keep: true, value: 'a' })), { ok: true, value: 'a' });
    assert.deepEqual(await withSavepoint(tx, 4, async () => ({ keep: false, value: 'b' })), { ok: true, value: 'b' });
    assert.deepEqual(statements, [
      'SAVEPOINT sp_3', 'RELEASE SAVEPOINT sp_3',
      'SAVEPOINT sp_4', 'ROLLBACK TO SAVEPOINT sp_4', 'RELEASE SAVEPOINT sp_4',
    ]);
  });

  test('a classified failure rolls back and answers ok: false', async () => {
    const { statements, tx } = fakeTx();
    const result = await withSavepoint(tx, 0, () => Promise.reject(unique({ index: NATURAL_KEY })));
    assert.deepEqual(result, { ok: false, failure: { sqlState: '23505', constraint: NATURAL_KEY, code: 'natural_key_conflict' } });
    assert.deepEqual(statements, ['SAVEPOINT sp_0', 'ROLLBACK TO SAVEPOINT sp_0', 'RELEASE SAVEPOINT sp_0']);
  });

  test('any other error is rethrown without touching the savepoint', async () => {
    const { statements, tx } = fakeTx();
    await assert.rejects(withSavepoint(tx, 1, () => Promise.reject(postgres('P2010', 'P0001', 'raised'))), /fixture P2010/);
    assert.deepEqual(statements, ['SAVEPOINT sp_1']);
  });

  test('the savepoint name comes from a non-negative integer only', async () => {
    const { statements, tx } = fakeTx();
    for (const index of [-1, 1.5, Number.NaN]) {
      await assert.rejects(withSavepoint(tx, index, async () => ({ keep: true, value: 0 })), RangeError);
    }
    assert.deepEqual(statements, []);
  });
});
