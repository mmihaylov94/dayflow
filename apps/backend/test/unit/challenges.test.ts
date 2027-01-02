import 'reflect-metadata';

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { Challenges } from '../../src/auth/challenges.js';
import { DAY, HOUR, MINUTE, type Tx } from '../../src/auth/storage.js';
import type { EmailChallenge } from '../../src/generated/prisma/client.js';
import { testConfig } from '../support/app.js';

const now = new Date(Date.UTC(2032, 0, 1));
const ago = (ms: number) => new Date(now.getTime() - ms);

// Compare operation sequences, not wall-clock timings. Preserve the actual update
// arguments to catch any changes to a suppressed recipient's outstanding proof.
async function issue(prior: EmailChallenge | null, eligible: boolean) {
  const calls: string[] = [];
  let stored = structuredClone(prior);
  const tx = {
    emailChallenge: {
      findUnique() {
        calls.push('read');
        return structuredClone(stored);
      },
      upsert({ create, update }: { create: EmailChallenge; update: Partial<EmailChallenge> }) {
        calls.push('upsert');
        stored = stored ? { ...stored, ...update } : create;
      },
    },
    $executeRaw() {
      calls.push('cleanup');
    },
  };
  const flow = new Challenges(testConfig(), { now: () => now });
  const result = await flow.issue(tx as unknown as Tx, 'probe@example.invalid', 'reset', eligible);
  assert.deepEqual(calls, ['read', 'upsert', 'cleanup']);
  return { stored, issued: result !== null };
}

test('dummy and eligible reset requests both read, upsert and clean up', async () => {
  const dummy = await issue(null, false);
  assert.ok(!dummy.issued && dummy.stored?.codeHash === null && dummy.stored.sentAt.length === 0);
  const real = await issue(null, true);
  assert.ok(real.issued && real.stored?.codeHash && real.stored.sentAt.length === 1);
});

const existing: EmailChallenge = {
  emailKey: 'key',
  purpose: 'reset',
  googleAttemptHash: null,
  googleSub: null,
  googleEmail: null,
  googleInstallationId: null,
  googleName: null,
  codeHash: 'pending-proof',
  expiresAt: new Date(now.getTime() + MINUTE),
  attempts: 2,
  lockedUntil: null,
  codeHistory: ['old-proof', 'pending-proof'],
  sentAt: [ago(DAY + 1), ago(MINUTE)],
  failedAt: [ago(20_000), ago(10_000)],
};

for (const [reason, prior] of [
  ['hourly cap', { ...existing, sentAt: Array.from({ length: 5 }, (_, i) => ago((i + 1) * MINUTE)) }],
  ['daily cap', { ...existing, sentAt: Array.from({ length: 10 }, (_, i) => ago((i + 1) * HOUR)) }],
  ['lock', { ...existing, codeHash: null, lockedUntil: new Date(now.getTime() + HOUR) }],
] as const) {
  test(`suppressed reset request at ${reason} keeps the complete challenge on the same query path`, async () => {
    for (const eligible of [true, false]) {
      const { issued, stored } = await issue(prior, eligible);
      assert.ok(!issued);
      assert.deepEqual(stored, prior);
    }
  });
}
