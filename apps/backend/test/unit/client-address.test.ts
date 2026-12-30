// The client address of the rate limits behind a reverse proxy (V3-18): only a configured proxy's
// last X-Forwarded-For entry counts.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { clientAddress } from '../../src/auth/client-address.js';

const PROXY = '192.0.2.10';
const CLIENT = '198.51.100.7';

test('without a trusted proxy the header is ignored', () => {
  assert.equal(clientAddress(PROXY, CLIENT, []), PROXY);
  assert.equal(clientAddress(undefined, CLIENT, []), undefined);
  assert.equal(clientAddress(undefined, CLIENT, [PROXY]), undefined);
});

test('an untrusted peer cannot choose its address', () => {
  assert.equal(clientAddress('203.0.113.5', CLIENT, [PROXY]), '203.0.113.5');
});

test('a trusted proxy counts through its last entry only', () => {
  assert.equal(clientAddress(PROXY, CLIENT, [PROXY]), CLIENT);
  assert.equal(clientAddress(PROXY, `203.0.113.99, ${CLIENT}`, [PROXY]), CLIENT);
  assert.equal(clientAddress(PROXY, ['203.0.113.99', ` ${CLIENT} `], ['203.0.113.1', PROXY]), CLIENT);
  assert.equal(clientAddress(PROXY, '2001:DB8::1', [PROXY]), '2001:db8:0:0:0:0:0:1');
});

test('spellings of the same proxy address are equal', () => {
  assert.equal(clientAddress(`::ffff:${PROXY}`, CLIENT, [PROXY]), CLIENT);
  assert.equal(clientAddress('2001:db8::1', CLIENT, ['2001:0db8:0:0::0001']), CLIENT);
});

for (const entry of ['', ' ', `${CLIENT},`, 'unknown', `${CLIENT}:4711`, '[2001:db8::1]', '1', 'fe80::1%a-b', `${CLIENT}/32`]) {
  test(`a malformed last entry ${JSON.stringify(entry)} falls back to the proxy`, () => {
    assert.equal(clientAddress(PROXY, entry, [PROXY]), PROXY);
  });
}

test('a missing header falls back to the proxy', () => {
  assert.equal(clientAddress(PROXY, undefined, [PROXY]), PROXY);
});
