// Generate both the compile-time types and the JSON Schemas used at runtime from
// the same workspace dependency. The build output needs no YAML or compiler API.
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

import { bundle, createConfig } from '@redocly/openapi-core';
import openapiTS, { astToString } from 'openapi-typescript';

const manifest = createRequire(import.meta.url).resolve('@dayflow/contracts/package.json');
const ref = path.join(path.dirname(manifest), 'openapi', 'openapi.yaml');
const output = path.join(import.meta.dirname, '..', 'src', 'generated');
const types = astToString(await openapiTS(pathToFileURL(ref)));
const config = await createConfig({});
const result = await bundle({ ref, config, dereference: true });
if (result.problems.some((problem) => problem.severity === 'error')) throw new Error('Invalid API contract.');

interface Operation {
  operationId: string;
  requestBody?: { content: { 'application/json'?: { schema: object } } };
  responses: Record<string, { content?: { 'application/json'?: { schema: object } } }>;
}

const { paths } = result.bundle.parsed as { paths: Record<string, Record<string, Operation>> };
const requests: Record<string, object> = {};
const responses: Record<string, object> = {};
const accepted: Record<string, object> = {};
const served = ['/v1/auth/', '/v1/account/', '/v1/sync/', '/v1/migration/'];
// 3.1.0: the account itself (PATCH /v1/account) has no trailing path.
for (const [route, methods] of Object.entries(paths)) {
  if (route !== '/v1/account' && !served.some((prefix) => route.startsWith(prefix))) continue;
  for (const operation of Object.values(methods)) {
    const { operationId, requestBody } = operation;
    // V3-09: a body that is not JSON (the octet-stream migration chunk) has no generated validator.
    const json = requestBody?.content['application/json'];
    if (json) requests[operationId] = json.schema;
    const alternate = operation.responses['202']?.content?.['application/json']?.schema;
    if (alternate) accepted[operationId] = alternate;
    // V3-09: an operation whose success is 201 only would use its schema; migrationOpenUpload has both.
    const response = operation.responses['200'] ?? operation.responses['201'];
    if (response) {
      const schema = response.content?.['application/json']?.schema;
      if (!schema) throw new Error(`Missing response schema for ${operationId}`);
      responses[operationId] = schema;
    }
  }
}

await mkdir(output, { recursive: true });
const catalog = JSON.parse(await readFile(path.join(path.dirname(manifest), 'conformance', 'catalog.json'), 'utf8'));
await writeFile(path.join(output, 'planner-catalog.ts'), `export const catalog = ${JSON.stringify(catalog)} as const;\n`);
await writeFile(path.join(output, 'api.ts'), types);
await writeFile(path.join(output, 'schemas.ts'),
  `export const requests = ${JSON.stringify(requests)};\nexport const accepted = ${JSON.stringify(accepted)};\nexport const responses = ${JSON.stringify(responses)};\n`);
