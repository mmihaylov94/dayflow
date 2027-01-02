import 'reflect-metadata';

import assert from 'node:assert/strict';
import { test } from 'node:test';

import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT, type JWTVerifyGetKey } from 'jose';

import { GoogleService } from '../../src/auth/google.js';
import { MINUTE } from '../../src/auth/storage.js';
import { ProblemException } from '../../src/common/problem.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { testConfig } from '../support/app.js';

const now = new Date(Date.UTC(2032, 0, 1));
const issued = now.getTime() / 1000;
const clock = { now: () => now };
const audience = '123456789-test.apps.googleusercontent.com';
const config = testConfig({ googleWebClientId: audience });
const { publicKey, privateKey } = await generateKeyPair('RS256');
const kid = 'fixture';
const keys = createLocalJWKSet({ keys: [{ ...await exportJWK(publicKey), kid }] });

// Only the key source is replaced. Production signature and claim checks run
// against each locally signed fixture. PostgreSQL tests cover the actual DELETE.
class LocalGoogle extends GoogleService {
  override signingKeys(): JWTVerifyGetKey { return keys; }
}

const nonce = 'n'.repeat(43);
const sub = 'stable-subject';
const email = 'reader@example.invalid';

function signed(overrides: Record<string, unknown> = {}, key = privateKey, keyId = kid) {
  return new SignJWT({
    aud: audience, iss: 'https://accounts.google.com', iat: issued, exp: issued + 3600,
    sub, email, email_verified: true, nonce, ...overrides,
  }).setProtectedHeader({ alg: 'RS256', kid: keyId }).sign(key);
}

const prisma = { googleNonce: { deleteMany: () => ({ count: 1 }) } } as unknown as PrismaClient;
const google = new LocalGoogle(prisma, config, clock);

function rejected(code: string) {
  return (error: unknown) => error instanceof ProblemException && error.code === code
    && !JSON.stringify(error).includes(email) && !JSON.stringify(error).includes(nonce);
}

test('verified Google subject is stable and authority requires Gmail or hosted domain', async () => {
  for (const [address, hd, authoritative] of [
    ['Reader@GMAIL.COM', undefined, true],
    [email, 'example.invalid', true],
    [email, undefined, false],
    ['reader@gmail.com.example.invalid', undefined, false],
  ] as const) {
    const idToken = await signed({ email: address, hd, iss: 'accounts.google.com' });
    const result = await google.verify({ idToken, nonce }, 'sign_in');
    assert.deepEqual(result, { email: address.toLowerCase(), sub, name: null, authoritative });
  }
});

test('D-226: the name claim is optional, normalized and never fails a verified proof', async () => {
  for (const [name, expected] of [
    [undefined, null], [null, null], [7, null], [{}, null], ['', null], [' \t ', null], ['a\u0007b', null], ['a\u0000b', null],
    ['  Ada \n\u00a0 Example ', 'Ada Example'], ['\u{1F33F}'.repeat(120), '\u{1F33F}'.repeat(100)], ['x'.repeat(99) + ' y', 'x'.repeat(99)],
  ] as const) {
    const result = await google.verify({ idToken: await signed({ name }), nonce }, 'sign_in');
    assert.equal(result.name, expected);
  }
});

for (const [label, overrides] of [
  ['wrong audience', { aud: 'another-client' }],
  ['multiple audiences', { aud: [audience, 'another-client'] }],
  ['missing audience', { aud: undefined }],
  ['wrong issuer', { iss: 'https://accounts.google.com.invalid' }],
  ['expiry boundary', { exp: issued }],
  ['missing expiry', { exp: undefined }],
  ['missing issue time', { iat: undefined }],
  ['future issue time', { iat: issued + 1 }],
  ['future validity', { nbf: issued + 1 }],
  ['missing nonce', { nonce: undefined }],
  ['substituted nonce', { nonce: 'x'.repeat(43) }],
  ['invalid subject', { sub: ' ' }],
  ['missing subject', { sub: undefined }],
  ['invalid email', { email: 'invalid' }],
  ['missing email', { email: undefined }],
  ['unverified Gmail', { email: 'reader@gmail.com', email_verified: false }],
  ['string verified flag', { email_verified: 'true' }],
  ['missing verification', { email_verified: undefined }],
  ['invalid hosted domain', { hd: '' }],
] as const) {
  test('rejects ' + label + ' without leaking claims', async () => {
    const idToken = await signed(overrides);
    await assert.rejects(google.verify({ idToken, nonce }, 'sign_in'), rejected('invalid_credentials'));
  });
}

test('rejects other signing keys, unknown key IDs, algorithm substitution and malformed tokens', async () => {
  const other = await generateKeyPair('RS256');
  const symmetric = await new SignJWT({}).setProtectedHeader({ alg: 'HS256', kid }).sign(new Uint8Array(32));
  for (const idToken of [await signed({}, other.privateKey), await signed({}, privateKey, 'unknown'), symmetric, 'invalid']) {
    await assert.rejects(google.verify({ idToken, nonce }, 'sign_in'), rejected('invalid_credentials'));
  }
});

test('missing configuration and key-service errors fail closed without diagnostics', async () => {
  const disabled = new LocalGoogle(prisma, testConfig(), clock);
  const proof = { nonce, idToken: await signed() };
  await assert.rejects(disabled.issue('sign_in'), rejected('google_unavailable'));
  await assert.rejects(disabled.verify(proof, 'sign_in'), rejected('google_unavailable'));
  const unavailable = new LocalGoogle(prisma, config, clock);
  unavailable.signingKeys = () => async () => { throw new Error(email); };
  await assert.rejects(unavailable.verify(proof, 'sign_in'), rejected('google_unavailable'));
});

test('issuance persists digests only and requires bearer binding on protected purposes', async () => {
  const stored: unknown[] = [];
  const db = { googleNonce: { deleteMany: () => ({ count: 0 }), create: (args: unknown) => stored.push(args) } };
  const service = new LocalGoogle(db as unknown as PrismaClient, config, clock);
  await assert.rejects(service.issue('link'), rejected('session_revoked'));
  const credential = 'b'.repeat(43);
  const first = await service.issue('deletion', 'Bearer ' + credential);
  const second = await service.issue('deletion', 'Bearer ' + credential);
  assert.ok(first.nonce !== second.nonce && /^[A-Za-z0-9_-]{43}$/.test(first.nonce));
  assert.equal(Date.parse(first.expiresAt), now.getTime() + 5 * MINUTE);
  assert.equal(stored.length, 2);
  for (const value of [credential, first.nonce, second.nonce]) assert.ok(!JSON.stringify(stored).includes(value));
});
