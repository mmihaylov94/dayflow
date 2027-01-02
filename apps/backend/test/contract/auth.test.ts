// Exercise every auth operation with its documented examples and the real Nest
// controller. The shared PostgreSQL integration suite exercises service behavior.
import assert from 'node:assert/strict';
import { after, before, test } from 'node:test';

import { Module } from '@nestjs/common';

import { AccountController, AuthController } from '../../src/auth/auth.controller.js';
import { AuthService } from '../../src/auth/auth.service.js';
import { recoveryBody, requestBody, responseBody } from '../../src/auth/contract.js';
import { LoggingModule } from '../../src/common/logging.module.js';
import { ProblemException } from '../../src/common/problem.js';
import { PROBLEM_CODES } from '../../src/common/problem-codes.js';
import { memoryLogger, type RunningApp, startApp } from '../support/app.js';
import { type Contract, type JsonObject, loadContract, object } from '../support/contract.js';

let contract: Contract;
let running: RunningApp;
let called: string | undefined;
let authorizationPassed = false;
const service: Record<string, (...args: unknown[]) => unknown> = {};
const memory = memoryLogger();
const authorization = 'Bearer test-authorization-only';

function example(holder: unknown): JsonObject {
  const content = object(object(holder, 'holder')['content'], 'content');
  const media = object(content['application/json'], 'media');
  const examples = object(media['examples'], 'examples');
  return object(object(Object.values(examples)[0], 'example')['value'], 'value');
}

before(async () => {
  contract = await loadContract();
  for (const { path, spec } of contract.operations()) {
    if (!/^\/v1\/(auth|account)(\/|$)/.test(path)) continue;
    const id = String(spec['operationId']);
    const success = object(spec['responses'], 'responses')['200'];
    service[id] = (...args) => {
      called = id;
      authorizationPassed = args.at(-1) === authorization;
      return success ? example(success) : undefined;
    };
  }
  @Module({
    imports: [LoggingModule.forRoot(memory.logger)],
    controllers: [AccountController, AuthController],
    providers: [{ provide: AuthService, useValue: service }],
  })
  class ControllerFixture {}
  running = await startApp(ControllerFixture);
});

after(async () => {
  await running.close();
});

test('each operation forwards its documented input and bearer requirement and serves the documented success', async () => {
  for (const { method, path, spec } of contract.operations()) {
    if (!/^\/v1\/(auth|account)(\/|$)/.test(path)) continue;
    const input = spec['requestBody'] ? example(spec['requestBody']) : undefined;
    const authenticated = Array.isArray(spec['security']) && spec['security'].length > 0;
    called = undefined;
    const response = await fetch(running.baseUrl + path, {
      method,
      headers: { authorization, 'content-type': 'application/json' },
      body: JSON.stringify(input),
    });
    assert.equal(called, spec['operationId'], path);
    assert.equal(authorizationPassed, authenticated, path);
    assert.ok(response.ok, path);
    if (response.status === 200) assert.equal(response.headers.get('cache-control'), 'no-store');
    await contract.checkResponse(method, path, response);
    if (input) {
      called = undefined;
      const invalid = await fetch(running.baseUrl + path, {
        method,
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ ...input, unexpected: 'invalid-extra-member' }),
      });
      assert.equal(invalid.status, 400, path);
      assert.equal(called, undefined, path);
      const body = await contract.checkResponse(method, path, invalid);
      assert.equal(object(body, 'problem')['code'], 'invalid');
      assert.ok(!JSON.stringify(body).includes('invalid-extra-member'));
    }
  }
  for (const marker of [authorization, 'synthetic.google.example', 'N'.repeat(43), 'M'.repeat(43), 'invalid-extra-member', 'example phrase only', '"code":"012345"', 'A'.repeat(43)]) {
    assert.ok(!memory.text().includes(marker), 'sensitive data in log');
  }
});

test('body-bearing operations reject form submissions before invoking the service', async () => {
  for (const { method, path, spec } of contract.operations()) {
    if (!/^\/v1\/(auth|account)(\/|$)/.test(path) || !spec['requestBody']) continue;
    const input = example(spec['requestBody']);
    const form = new URLSearchParams();
    for (const [field, value] of Object.entries(input)) form.set(field, String(value));
    called = undefined;
    const response = await fetch(running.baseUrl + path, { method, headers: { authorization }, body: form });
    assert.equal(response.status, 415, path);
    assert.equal(called, undefined, path);
    const problem = await contract.checkResponse(method, path, response);
    assert.equal(object(problem, 'problem')['code'], 'unsupported_media_type');
  }
});

test('the generated registration schema counts Unicode code points and normalizes only the email', () => {
  const pipe = requestBody('register');
  const email = ' Reader.Test@Example.invalid ';
  for (const password of [' '.repeat(12), '🌿'.repeat(12), 'z'.repeat(128)]) {
    const input = pipe.transform({ email, password });
    assert.equal(input.email, 'reader.test@example.invalid');
    assert.ok(input.password === password);
  }
  for (const password of ['z'.repeat(11), '🌿'.repeat(129), '\ud800'.repeat(12)]) {
    assert.throws(() => pipe.transform({ email, password }), ProblemException);
  }
  for (const invalid of ['a.b', 'a@@b.invalid', '@host.invalid', 'x@y.invalid\nBCC: z@example.invalid']) {
    assert.throws(() => pipe.transform({ email: invalid, password: 'a'.repeat(12) }), ProblemException);
  }
});

test('D-226: names are normalized, bounded and optional on registration', () => {
  const rename = requestBody('updateAccount');
  assert.deepEqual(rename.transform({ displayName: ' \u00a0Ada \t\n Example ' }), { displayName: 'Ada Example' });
  const long = '\u{1F33F}'.repeat(100);
  assert.equal(rename.transform({ displayName: long }).displayName, long);
  for (const displayName of ['', '   ', long + 'x', 'a\u0007b', 'a\u0085\u0000b', 'a\ud800', null, 1, ['Ada']]) {
    assert.throws(() => rename.transform({ displayName }), ProblemException);
  }
  assert.throws(() => rename.transform({}), ProblemException);
  const register = requestBody('register');
  const input = { email: 'reader@example.invalid', password: 'example phrase only' };
  assert.deepEqual(register.transform({ ...input }), input, 'the 3.0.0 body stays valid');
  assert.equal(register.transform({ ...input, displayName: ' Ada ' }).displayName, 'Ada');
  assert.throws(() => register.transform({ ...input, displayName: '' }), ProblemException);
  const account = responseBody('account');
  const value = { accountId: 'cccbf39a-ac3b-4db8-a87e-2bcf80a494f2', email: 'reader@example.invalid' };
  for (const displayName of [null, 'Ada']) assert.deepEqual(account({ ...value, displayName }), { ...value, displayName });
  assert.throws(() => account(value as Parameters<typeof account>[0]), { message: 'Invalid authentication response.' });
});

test('codes are six-digit strings and installations use canonical UUID syntax', () => {
  const pipe = requestBody('verifyEmail');
  const operation = contract.operations().find(({ spec }) => spec['operationId'] === 'verifyEmail');
  assert.ok(operation);
  const input = example(operation.spec['requestBody']);
  for (const code of [123456, '12345', '1234567', '12345a']) {
    assert.throws(() => pipe.transform({ ...input, code }), ProblemException);
  }
  assert.throws(() => pipe.transform({ ...input, installationId: 'not-a-uuid' }), ProblemException);
});

test('response validation refuses extra members without disclosing their values', () => {
  const verify = responseBody('account');
  const value = { accountId: 'cccbf39a-ac3b-4db8-a87e-2bcf80a494f2', email: 'reader@example.invalid', displayName: null, password: 'private' };
  assert.throws(() => verify(value), { message: 'Invalid authentication response.' });
});

test('the contract records every stable problem code', () => {
  const catalog = String(contract.schema('Problem')['description']);
  for (const code of Object.keys(PROBLEM_CODES)) assert.ok(catalog.includes('`' + code + '`'), code);
});

test('deletion requires exactly one proof and recovery is distinct from a session', () => {
  const deletion = requestBody('requestDeletion');
  const password = 'example phrase only';
  const code = '000000';
  const nonce = 'N'.repeat(43);
  const idToken = 'synthetic.google.example';
  for (const input of [{ password }, { code }, { nonce, idToken }]) deletion.transform(input);
  for (const input of [{}, { password, code }, { nonce }, { idToken }, { idToken, nonce, code }]) {
    assert.throws(() => deletion.transform(input), ProblemException);
  }
  const recovery = { cancellationToken: 'R'.repeat(43), expiresAt: '2026-12-19T13:05:00Z', purgeAt: '2027-01-18T13:00:00Z' };
  for (const id of ['signIn', 'googleSignIn'] as const) {
    recoveryBody(id)(recovery);
    const mixed = { ...recovery, token: nonce };
    assert.throws(() => recoveryBody(id)(mixed));
    const operation = contract.operations().find(({ spec }) => spec['operationId'] === id);
    assert.ok(operation);
    const success = object(operation.spec['responses'], 'responses')['200'];
    const session = example(success);
    assert.ok('token' in session && 'accountId' in session);
    const media = object(object(object(success, 'success')['content'], 'content')['application/json'], 'media');
    assert.throws(() => contract.validate(media['schema'], recovery, 'session'));
  }
});

test('Google mailbox verification accepts only the original attempt, installation and six digits', () => {
  const operation = contract.operations().find(({ spec }) => spec['operationId'] === 'verifyGoogle');
  assert.ok(operation);
  const input = example(operation.spec['requestBody']);
  const pipe = requestBody('verifyGoogle');
  assert.deepEqual(pipe.transform(input), input);
  for (const extra of [
    { code: 123456 }, { code: '12345' }, { challengeToken: 'short' }, { challengeToken: '='.repeat(43) },
    { installationId: 'invalid' }, { email: 'other@example.invalid' }, { sub: 'other' }, { idToken: 'other' },
  ]) assert.throws(() => pipe.transform({ ...input, ...extra }), ProblemException);
});

test('Google 202 requires exactly one of recovery and mailbox verification', () => {
  const google = recoveryBody('googleSignIn');
  const required = { status: 'mailbox_verification_required' as const, challengeToken: 'M'.repeat(43) };
  assert.deepEqual(google(required), required);
  const recovery = { cancellationToken: 'R'.repeat(43), expiresAt: '2026-12-19T13:05:00Z', purgeAt: '2027-01-18T13:00:00Z' };
  const invalid: unknown[] = [
    { ...recovery, ...required }, { ...required, email: 'other@example.invalid' }, { ...required, token: required.challengeToken },
    { ...required, status: 'other' }, { challengeToken: required.challengeToken }, { ...required, challengeToken: 'short' },
  ];
  for (const value of invalid) assert.throws(() => google(value as typeof required));
  // Exercise invalid wire values through the generated validators even when TypeScript would reject them.
  assert.throws(() => recoveryBody('signIn')(required as unknown as typeof recovery));
  for (const id of ['verifyGoogle', 'googleSignIn'] as const) {
    const validate = responseBody(id);
    assert.throws(() => validate(required as unknown as Parameters<typeof validate>[0]));
  }
});
