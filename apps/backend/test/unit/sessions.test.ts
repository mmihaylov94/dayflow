// Sessions.authenticateForSync without a database (V3-07 review M4). A push holds account_sync,
// so it must never wait on the session row: renewal takes the row with SKIP LOCKED and is skipped
// when another transaction holds it, while revoked and expired sessions still fail.
// test/integration covers the same rule against PostgreSQL with a concurrent deletion request.
import assert from 'node:assert/strict';
import { describe, test } from 'node:test';

import { Sessions } from '../../src/auth/sessions.js';
import { ProblemException } from '../../src/common/problem.js';

type Tx = Parameters<Sessions['authenticateForSync']>[0];

const DAY = 24 * 60 * 60 * 1000;
const NOW = new Date('2026-12-20T12:00:00.000Z');
const ACCOUNT = '00000000-0000-4000-8000-000000000001';
const INSTALLATION = '00000000-0000-4000-8000-000000000002';
const BEARER = `Bearer ${'a'.repeat(43)}`;

interface Fixture {
  renewedAt?: Date;
  expiresAt?: Date;
  absoluteExpiresAt?: Date;
  /** Whether the SKIP LOCKED probe finds the session row free. */
  free?: boolean;
  session?: boolean;
}

function fakeTx(fixture: Fixture = {}) {
  const statements: string[] = [];
  const updates: unknown[] = [];
  const query = (strings: TemplateStringsArray) => {
    const sql = strings.join('?');
    statements.push(sql);
    if (sql.includes('SKIP LOCKED')) return Promise.resolve(fixture.free === false ? [] : [{ found: 1 }]);
    if (sql.includes('FOR KEY SHARE')) {
      return Promise.resolve(fixture.session === false ? [] : [{
        installationId: INSTALLATION, accountId: ACCOUNT,
        renewedAt: fixture.renewedAt ?? new Date(NOW.getTime() - 2 * DAY),
        expiresAt: fixture.expiresAt ?? new Date(NOW.getTime() + DAY),
        absoluteExpiresAt: fixture.absoluteExpiresAt ?? new Date(NOW.getTime() + 300 * DAY),
      }]);
    }
    if (sql.includes('FOR UPDATE OF s')) {
      return Promise.resolve([{ account_id: ACCOUNT, last_revision: 4n, data_generation: 1, pruned_through: 0n, purge_at: null }]);
    }
    return Promise.resolve([{ accountId: ACCOUNT }]);
  };
  const tx = {
    $queryRaw: query,
    $executeRaw: (strings: TemplateStringsArray) => { statements.push(strings.join('?')); return Promise.resolve(1); },
    session: { update: (args: unknown) => { updates.push(args); return Promise.resolve({}); } },
    deletedSession: { findUnique: () => Promise.resolve(null) },
  };
  return { tx: tx as unknown as Tx, statements, updates };
}

const sessions = () => new Sessions({ now: () => NOW });

describe('Sessions.authenticateForSync renewal (review M4)', () => {
  test('renews a day-old session when its row is free, probing with SKIP LOCKED after account_sync', async () => {
    const { tx, statements, updates } = fakeTx();
    const result = await sessions().authenticateForSync(tx, BEARER);
    assert.equal(result.accountId, ACCOUNT);
    assert.equal(updates.length, 1);
    const data = (updates[0] as { data: { expiresAt: Date; renewedAt: Date } }).data;
    assert.deepEqual(data.renewedAt, NOW);
    assert.deepEqual(data.expiresAt, new Date(NOW.getTime() + 60 * DAY));
    const lock = statements.findIndex((sql) => sql.includes('FOR UPDATE OF s'));
    const probe = statements.findIndex((sql) => sql.includes('FOR NO KEY UPDATE SKIP LOCKED'));
    assert.ok(lock >= 0 && probe > lock, 'the probe runs after the account lock');
  });

  test('skips the renewal without waiting when another transaction holds the session row', async () => {
    const { tx, updates } = fakeTx({ free: false });
    const result = await sessions().authenticateForSync(tx, BEARER);
    assert.equal(result.installationId, INSTALLATION);
    assert.equal(updates.length, 0);
  });

  test('neither probes nor renews a session renewed within the day', async () => {
    const { tx, statements, updates } = fakeTx({ renewedAt: new Date(NOW.getTime() - DAY + 1) });
    await sessions().authenticateForSync(tx, BEARER);
    assert.equal(updates.length, 0);
    assert.ok(!statements.some((sql) => sql.includes('SKIP LOCKED')));
  });

  test('stays strict: expired, absolutely expired and missing sessions fail whether or not the row is free', async () => {
    for (const fixture of [
      { expiresAt: NOW, free: false },
      { absoluteExpiresAt: new Date(NOW.getTime() - 1), free: true },
      { session: false, free: false },
    ] satisfies Fixture[]) {
      const { tx, updates } = fakeTx(fixture);
      await assert.rejects(sessions().authenticateForSync(tx, BEARER),
        (error: unknown) => error instanceof ProblemException && error.code === 'session_revoked');
      assert.equal(updates.length, 0);
    }
  });
});
