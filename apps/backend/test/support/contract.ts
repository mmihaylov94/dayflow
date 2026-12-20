// The API contract from @dayflow/contracts, bundled and dereferenced, with a response checker
// shared by the contract tests and the integration tests.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import path from 'node:path';

import { bundle, createConfig } from '@redocly/openapi-core';
import { Ajv2020 } from 'ajv/dist/2020.js';
import addFormatsModule from 'ajv-formats';

export type JsonObject = Record<string, unknown>;

const HTTP_METHODS = ['get', 'put', 'post', 'delete', 'options', 'head', 'patch', 'trace'];
// OpenAPI vocabulary keywords Ajv does not know (as in packages/contracts).
const OPENAPI_KEYWORDS = ['discriminator', 'xml', 'externalDocs', 'example'];

const contractsRoot = path.dirname(createRequire(import.meta.url).resolve('@dayflow/contracts/package.json'));
const documentPath = path.join(contractsRoot, 'openapi', 'openapi.yaml');

export interface Operation {
  /** Upper-case HTTP method. */
  method: string;
  path: string;
  spec: JsonObject;
}

export function object(value: unknown, where: string): JsonObject {
  assert.ok(typeof value === 'object' && value !== null && !Array.isArray(value), `${where} is not an object`);
  return value as JsonObject;
}

export interface Contract {
  doc: JsonObject;
  /** Every operation of `paths`. */
  operations(): Operation[];
  /** The schema `components.schemas[name]`. */
  schema(name: string): JsonObject;
  /** Asserts that `data` is valid against `schema`. */
  validate(schema: unknown, data: unknown, where: string): void;
  /**
   * Asserts that `response` is documented for the operation `method path`: its status (or
   * `default`), media type, body and every documented header (required ones must be present).
   * Consumes the body; returns it.
   */
  checkResponse(method: string, apiPath: string, response: Response): Promise<unknown>;
}

export async function loadContract(): Promise<Contract> {
  const config = await createConfig({});
  const bundled = await bundle({ ref: documentPath, config, dereference: true });
  const errors = bundled.problems.filter((problem) => problem.severity === 'error');
  assert.deepEqual(errors, [], 'the contract does not bundle');
  const doc = object(bundled.bundle.parsed, 'document');

  const ajv = new Ajv2020({ strict: true, allErrors: true });
  ajv.addVocabulary(OPENAPI_KEYWORDS);
  addFormatsModule.default(ajv);

  const validate = (schema: unknown, data: unknown, where: string): void => {
    const check = ajv.compile(object(schema, `${where} schema`));
    assert.ok(check(data), `${where}: ${ajv.errorsText(check.errors)}`);
  };

  const operations = (): Operation[] => {
    const found: Operation[] = [];
    for (const [apiPath, item] of Object.entries(object(doc['paths'], 'paths'))) {
      for (const method of HTTP_METHODS) {
        const spec = object(item, apiPath)[method];
        if (spec !== undefined) found.push({ method: method.toUpperCase(), path: apiPath, spec: object(spec, `${method} ${apiPath}`) });
      }
    }
    return found;
  };

  const checkResponse = async (method: string, apiPath: string, response: Response): Promise<unknown> => {
    const where = `${method} ${apiPath}`;
    const operation = operations().find((candidate) => candidate.method === method && candidate.path === apiPath);
    assert.ok(operation, `${where} is not documented`);
    const responses = object(operation.spec['responses'], `${where} responses`);
    const status = String(response.status);
    const documented = responses[status] ?? (response.status === 500 ? responses['default'] : undefined);
    assert.ok(documented !== undefined, `${where}: status ${status} is not documented`);
    const spec = object(documented, `${where} ${status}`);

    for (const [name, rawHeader] of Object.entries((spec['headers'] ?? {}) as JsonObject)) {
      const header = object(rawHeader, `${where} header ${name}`);
      const value = response.headers.get(name);
      if (header['required'] === true) assert.ok(value !== null, `${where}: required header ${name} is missing`);
      if (value !== null) validate(header['schema'], value, `${where} header ${name}`);
    }
    if (!spec['content']) {
      assert.ok((await response.text()).length === 0, `${where} ${status}: expected no body`);
      return undefined;
    }
    const contentType = (response.headers.get('content-type') ?? '').split(';')[0]?.trim() ?? '';
    const media = object(spec['content'], `${where} ${status} content`)[contentType];
    assert.ok(media !== undefined, `${where}: media type ${contentType} is not documented for ${status}`);
    const body: unknown = await response.json();
    validate(object(media, contentType)['schema'], body, `${where} ${status} body`);
    if (contentType === 'application/problem+json') {
      const problem = object(body, 'problem');
      assert.ok(problem['status'] === response.status, 'mismatched problem status');
      assert.ok(problem['requestId'] === response.headers.get('x-request-id'), 'mismatched problem ID');
    }
    return body;
  };

  const schema = (name: string): JsonObject =>
    object(object(object(doc['components'], 'components')['schemas'], 'schemas')[name], `schema ${name}`);

  return { doc, operations, schema, validate, checkResponse };
}

/** Reads `conformance/<file>.json` of @dayflow/contracts. */
export function readConformance<T>(file: string): T {
  return JSON.parse(readFileSync(path.join(contractsRoot, 'conformance', `${file}.json`), 'utf8')) as T;
}

/**
 * The sync-push fixtures write revisions as "+n", the seed revision plus n. Returns a copy with every
 * such string (in a request or an expectation) replaced by that number.
 */
export function resolveRevisions<T>(value: T, seed: number): T {
  if (typeof value === 'string') return (/^\+\d+$/.test(value) ? seed + Number(value.slice(1)) : value) as T;
  if (Array.isArray(value)) return value.map((item: unknown) => resolveRevisions(item, seed)) as T;
  if (typeof value === 'object' && value !== null) {
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, resolveRevisions(item, seed)])) as T;
  }
  return value;
}
