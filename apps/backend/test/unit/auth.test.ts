import 'reflect-metadata';

import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { test } from 'node:test';

import { hashPassword, matchesPassword } from '../../src/auth/credentials.js';
import { networkKey } from '../../src/auth/rate.guard.js';
import { SmtpMailService } from '../../src/mail/mail.service.js';
import { memoryLogger, testConfig } from '../support/app.js';

test('network limits coalesce mapped IPv4 and all spellings and hosts of an IPv6 /64', () => {
  assert.equal(networkKey('::ffff:192.0.2.1'), networkKey('192.0.2.1'));
  assert.notEqual(networkKey('192.0.2.1'), networkKey('192.0.2.2'));
  assert.equal(networkKey('2001:db8:0:1::1'), networkKey('2001:0db8:0000:0001:ffff:ffff:ffff:ffff'));
  assert.notEqual(networkKey('2001:db8:0:1::1'), networkKey('2001:db8:0:2::1'));
});

test('Argon2id hashes use independent salts and preserve the exact password', async () => {
  const value = ' ' + randomBytes(18).toString('hex') + ' ';
  const first = await hashPassword(value);
  assert.ok(first.startsWith('$argon2id$') && first !== await hashPassword(value));
  assert.ok(await matchesPassword(value, first));
  assert.ok(!await matchesPassword(value.trim(), first));
  assert.ok(!await matchesPassword(value, undefined));
});

test('mail transport failure logs a fixed message only and drains on shutdown', async () => {
  const log = memoryLogger();
  const mail = new SmtpMailService(testConfig(), log.logger);
  const proof = randomBytes(16).toString('hex');
  mail.send('probe@example.invalid', 'reset', proof);
  await mail.onModuleDestroy();
  assert.ok(log.lines().some((line) => line['msg'] === 'Authentication mail delivery failed'));
  assert.ok(!log.text().includes(proof) && !log.text().includes('example.invalid') && !log.text().includes('127.0.0.1'));
});
