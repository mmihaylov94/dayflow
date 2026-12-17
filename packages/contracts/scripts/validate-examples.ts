// Validates the JSON examples of the OpenAPI contract: each Example Object on a media type,
// Parameter Object or Header Object, against the schema next to it.
//
// Library: validateExamples({ packageRoot }) returns the number of examples checked and the
// problems found. CLI: `node scripts/validate-examples.ts [packageRoot]` prints both and exits 1
// on any problem. Rules (packages/contracts/README.md):
// - Every Example Object of a media type, Parameter Object or Header Object (including those in
//   components) uses `externalValue`: a relative `.json` path,
//   resolved against the file that holds the Example Object (openapi/openapi.yaml today), that
//   stays inside `examples/` and exists. Inline `value` and the `example` field on those
//   objects are rejected. Examples inside schemas are not checked here. A source Example Object may not carry the validator's internal record key.
// - Every file under `examples/` is referenced at least once.
// - Each referenced file is validated against the schema next to its Example Object (the media
//   type's, parameter's or header's `schema`).
// - Schemas are compiled with Ajv's JSON Schema 2020-12 implementation in strict mode, with
//   ajv-formats. The only extra keywords are the OpenAPI vocabulary keywords `discriminator`,
//   `xml`, `externalDocs` and `example`. A schema may reference only `#/components/schemas/<name>`.
// - Zero checked examples is a failure, so an empty or broken walk cannot pass.
import { existsSync, readdirSync, readFileSync, realpathSync, statSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { bundle, createConfig } from '@redocly/openapi-core';
import type { Plugin, UserContext } from '@redocly/openapi-core';
import { Ajv2020 } from 'ajv/dist/2020.js';
import type { ErrorObject } from 'ajv/dist/2020.js';
import addFormatsModule from 'ajv-formats';

export interface ValidateExamplesOptions {
  /** Directory holding `openapi/` and `examples/`. */
  packageRoot: string;
  /** Root document, relative to packageRoot. Default `openapi/openapi.yaml`. */
  document?: string;
  /** Examples directory, relative to packageRoot. Default `examples`. */
  examplesDir?: string;
}

export interface ValidateExamplesResult {
  /** Example references validated against a schema. */
  checked: number;
  /** Distinct example files validated. */
  files: number;
  problems: string[];
}

type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
type JsonObject = { [key: string]: Json };

interface MediaTypeUse {
  location: string;
  mediaType: JsonObject;
}

/** An externalValue as written in its source file, recorded before bundling inlines it. */
interface ExternalValueRecord {
  externalValue: string;
  /** Absolute path of the file that holds the Example Object. */
  sourceFile: string;
  /** The tagged node; a record only applies to this exact object. */
  node: object;
}

const SCHEMA_ID = 'urn:dayflow:contracts';
// Redocly's bundler replaces `externalValue` with the file's content as `value`. A preprocessor
// runs before that and tags each Example Object with this key, so the bundled document still
// tells an inlined file apart from an inline `value` written by hand.
const RECORD_KEY = 'x-dayflow-external-value-record';
const COMPONENT_SCHEMA_REF = /^#\/components\/schemas\/([^/]+)$/;
const COMPONENT_EXAMPLE_REF = /^#\/components\/examples\/([^/]+)$/;
const HTTP_METHODS = ['get', 'put', 'post', 'delete', 'options', 'head', 'patch', 'trace'];
const OPENAPI_KEYWORDS = ['discriminator', 'xml', 'externalDocs', 'example'];

function isObject(value: Json | undefined): value is JsonObject {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function pointerToken(token: string): string {
  return token.replaceAll('~', '~0').replaceAll('/', '~1');
}

function decodePointerToken(token: string): string {
  return token.replaceAll('~1', '/').replaceAll('~0', '~');
}

/** Resolves `#/components/<section>/<name>` inside the bundled document. */
function resolveComponent(doc: JsonObject, section: string, ref: string): JsonObject | undefined {
  const prefix = `#/components/${section}/`;
  if (!ref.startsWith(prefix)) return undefined;
  const name = decodePointerToken(ref.slice(prefix.length));
  const components = doc['components'];
  if (!isObject(components)) return undefined;
  const entries = components[section];
  if (!isObject(entries)) return undefined;
  const entry = entries[name];
  return isObject(entry) ? entry : undefined;
}

/** Collects every media type object that can carry examples. */
function collectMediaTypes(doc: JsonObject, problems: string[]): MediaTypeUse[] {
  const uses: MediaTypeUse[] = [];

  // Parameter and Header Objects can carry `example`/`examples` directly, next to their `schema`;
  // they follow the same rules as a media type.
  const fromContent = (holder: JsonObject, location: string): void => {
    if (holder['examples'] !== undefined || holder['example'] !== undefined) {
      uses.push({ location, mediaType: holder });
    }
    const content = holder['content'];
    if (content === undefined) return;
    if (!isObject(content)) {
      problems.push(`${location}/content is not an object`);
      return;
    }
    for (const [type, mediaType] of Object.entries(content)) {
      if (isObject(mediaType)) {
        uses.push({ location: `${location}/content/${pointerToken(type)}`, mediaType });
      }
    }
  };

  // A component reference is walked where the component is defined, not where it is used.
  const fromHeaders = (holder: JsonObject, location: string): void => {
    const headers = holder['headers'];
    if (!isObject(headers)) return;
    for (const [name, header] of Object.entries(headers)) {
      if (isObject(header) && typeof header['$ref'] !== 'string') {
        fromContent(header, `${location}/headers/${pointerToken(name)}`);
      }
    }
  };

  const fromResponse = (response: JsonObject, location: string): void => {
    if (typeof response['$ref'] === 'string') return;
    fromContent(response, location);
    fromHeaders(response, location);
  };

  const fromOperation = (operation: JsonObject, location: string): void => {
    const requestBody = operation['requestBody'];
    if (isObject(requestBody) && typeof requestBody['$ref'] !== 'string') {
      fromContent(requestBody, `${location}/requestBody`);
    }
    const parameters = operation['parameters'];
    if (Array.isArray(parameters)) {
      parameters.forEach((parameter, index) => {
        if (isObject(parameter) && typeof parameter['$ref'] !== 'string') {
          fromContent(parameter, `${location}/parameters/${index}`);
        }
      });
    }
    const responses = operation['responses'];
    if (isObject(responses)) {
      for (const [status, response] of Object.entries(responses)) {
        if (isObject(response)) fromResponse(response, `${location}/responses/${pointerToken(status)}`);
      }
    }
    const callbacks = operation['callbacks'];
    if (isObject(callbacks)) {
      for (const [name, callback] of Object.entries(callbacks)) {
        if (isObject(callback) && typeof callback['$ref'] !== 'string') {
          fromPathItems(callback, `${location}/callbacks/${pointerToken(name)}`);
        }
      }
    }
  };

  const fromPathItems = (items: JsonObject, location: string): void => {
    for (const [key, pathItem] of Object.entries(items)) {
      if (!isObject(pathItem) || typeof pathItem['$ref'] === 'string') continue;
      const itemLocation = `${location}/${pointerToken(key)}`;
      const shared = pathItem['parameters'];
      if (Array.isArray(shared)) {
        shared.forEach((parameter, index) => {
          if (isObject(parameter) && typeof parameter['$ref'] !== 'string') {
            fromContent(parameter, `${itemLocation}/parameters/${index}`);
          }
        });
      }
      for (const method of HTTP_METHODS) {
        const operation = pathItem[method];
        if (isObject(operation)) fromOperation(operation, `${itemLocation}/${method}`);
      }
    }
  };

  const paths = doc['paths'];
  if (isObject(paths)) fromPathItems(paths, '#/paths');
  const webhooks = doc['webhooks'];
  if (isObject(webhooks)) fromPathItems(webhooks, '#/webhooks');

  const components = doc['components'];
  if (isObject(components)) {
    const section = (name: string): JsonObject => {
      const value = components[name];
      return isObject(value) ? value : {};
    };
    for (const [name, response] of Object.entries(section('responses'))) {
      if (isObject(response)) fromResponse(response, `#/components/responses/${pointerToken(name)}`);
    }
    for (const [name, body] of Object.entries(section('requestBodies'))) {
      if (isObject(body)) fromContent(body, `#/components/requestBodies/${pointerToken(name)}`);
    }
    for (const [name, parameter] of Object.entries(section('parameters'))) {
      if (isObject(parameter)) fromContent(parameter, `#/components/parameters/${pointerToken(name)}`);
    }
    for (const [name, header] of Object.entries(section('headers'))) {
      if (isObject(header)) fromContent(header, `#/components/headers/${pointerToken(name)}`);
    }
    for (const [name, pathItem] of Object.entries(section('pathItems'))) {
      if (isObject(pathItem)) fromPathItems({ [name]: pathItem }, '#/components/pathItems');
    }
    for (const [name, callback] of Object.entries(section('callbacks'))) {
      if (isObject(callback)) fromPathItems(callback, `#/components/callbacks/${pointerToken(name)}`);
    }
  }
  return uses;
}

/**
 * Copies a schema, rewriting `#/components/schemas/<name>` to `<prefix><name>`.
 * Any other `$ref` is reported, because the validator cannot resolve it.
 */
function rewriteRefs(schema: Json, prefix: string, location: string, problems: string[]): Json {
  if (Array.isArray(schema)) {
    return schema.map((item, index) => rewriteRefs(item, prefix, `${location}/${index}`, problems));
  }
  if (!isObject(schema)) return schema;
  const copy: JsonObject = {};
  for (const [key, value] of Object.entries(schema)) {
    if (key === '$ref' && typeof value === 'string') {
      const match = COMPONENT_SCHEMA_REF.exec(value);
      if (match) {
        copy[key] = `${prefix}${match[1]}`;
      } else {
        problems.push(`${location}: unsupported $ref "${value}" (only #/components/schemas/<name> is allowed)`);
        copy[key] = value;
      }
    } else {
      copy[key] = rewriteRefs(value, prefix, `${location}/${pointerToken(key)}`, problems);
    }
  }
  return copy;
}

function sourcePath(absoluteRef: string): string {
  return absoluteRef.startsWith('file:') ? fileURLToPath(absoluteRef) : path.resolve(absoluteRef);
}

/**
 * A Redocly plugin whose preprocessor records every externalValue with its source file.
 * A source Example Object that already carries the record key is reported in `forged` and the
 * key is removed, so no hand-written key can borrow another example's record.
 */
function recordingPlugin(records: ExternalValueRecord[], forged: { file: string; pointer: string }[]): Plugin {
  const tagged = new WeakSet<object>();
  return {
    id: 'dayflow-examples',
    preprocessors: {
      oas3: {
        // createConfig registers extra plugins without prefixing their keys, so the key carries the
        // plugin ID itself, matching the preprocessors setting below.
        'dayflow-examples/record-external-values': () => ({
          Example: {
            enter(example: object, ctx: UserContext) {
              const node = example as Record<string, unknown>;
              if (tagged.has(example)) return; // the same node reached twice
              if (RECORD_KEY in node) {
                forged.push({ file: sourcePath(ctx.location.source.absoluteRef), pointer: ctx.location.pointer });
                delete node[RECORD_KEY];
              }
              if (typeof node['externalValue'] !== 'string') return;
              tagged.add(example);
              node[RECORD_KEY] = records.length;
              records.push({
                externalValue: node['externalValue'],
                sourceFile: sourcePath(ctx.location.source.absoluteRef),
                node: example,
              });
            },
          },
        }),
      },
    },
  };
}

/** Checks an externalValue and returns the absolute file path, or a problem. */
export function resolveExternalValue(
  externalValue: string,
  documentDir: string,
  examplesRoot: string,
): { file: string } | { problem: string } {
  if (/^[A-Za-z][A-Za-z0-9+.-]*:/.test(externalValue) || externalValue.startsWith('/')) {
    return { problem: `externalValue "${externalValue}" must be a relative path, not a URL or absolute path` };
  }
  if (/[\\?#]/.test(externalValue)) {
    return { problem: `externalValue "${externalValue}" must not contain "\\", "?" or "#"` };
  }
  if (!externalValue.endsWith('.json')) {
    return { problem: `externalValue "${externalValue}" must name a .json file` };
  }
  let decoded: string;
  try {
    decoded = decodeURIComponent(externalValue);
  } catch {
    return { problem: `externalValue "${externalValue}" is not a valid URI reference` };
  }
  const file = path.resolve(documentDir, ...decoded.split('/'));
  const relative = path.relative(examplesRoot, file);
  if (relative === '' || relative.startsWith('..') || path.isAbsolute(relative)) {
    return { problem: `externalValue "${externalValue}" resolves outside the examples directory` };
  }
  if (!existsSync(file) || !statSync(file).isFile()) {
    return { problem: `externalValue "${externalValue}" names a missing file` };
  }
  const real = path.relative(realpathSync(examplesRoot), realpathSync(file));
  if (real === '' || real.startsWith('..') || path.isAbsolute(real)) {
    return { problem: `externalValue "${externalValue}" resolves outside the examples directory through a link` };
  }
  return { file };
}

function listFiles(dir: string): string[] {
  if (!existsSync(dir)) return [];
  const files: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) files.push(...listFiles(full));
    else files.push(full);
  }
  return files;
}

function formatAjvErrors(errors: ErrorObject[] | null | undefined): string {
  return (errors ?? [])
    .map((error) => `${error.instancePath === '' ? '(root)' : error.instancePath} ${error.message ?? 'is invalid'}`)
    .join('; ');
}

export async function validateExamples(options: ValidateExamplesOptions): Promise<ValidateExamplesResult> {
  const packageRoot = path.resolve(options.packageRoot);
  const documentPath = path.resolve(packageRoot, options.document ?? 'openapi/openapi.yaml');
  const examplesRoot = path.resolve(packageRoot, options.examplesDir ?? 'examples');
  const problems: string[] = [];
  const display = (file: string): string => path.relative(packageRoot, file).split(path.sep).join('/');

  if (!existsSync(documentPath)) {
    return { checked: 0, files: 0, problems: [`${display(documentPath)} does not exist`] };
  }

  // Bundle (without dereferencing) so a split document is checked as one; nothing is written.
  const records: ExternalValueRecord[] = [];
  const forged: { file: string; pointer: string }[] = [];
  const config = await createConfig(
    { preprocessors: { 'dayflow-examples/record-external-values': 'on' } },
    { plugins: [recordingPlugin(records, forged)] },
  );
  const bundled = await bundle({ ref: documentPath, config, dereference: false });
  for (const problem of bundled.problems) {
    // A missing example file is reported below with its externalValue.
    if (problem.severity === 'error' && !problem.message.startsWith("Can't resolve $ref")) {
      problems.push(`bundle: ${problem.message}`);
    }
  }
  for (const { file, pointer } of forged) {
    problems.push(`${display(file)}${pointer}: the key ${RECORD_KEY} is reserved for the validator`);
  }
  const doc = bundled.bundle.parsed as Json;
  if (!isObject(doc)) {
    return { checked: 0, files: 0, problems: [...problems, `${display(documentPath)} is not an OpenAPI document`] };
  }
  const version = doc['openapi'];
  if (typeof version !== 'string' || !/^3\.1\.\d+$/.test(version)) {
    problems.push(`openapi must be 3.1.x, found ${JSON.stringify(version ?? null)}`);
  }

  const ajv = new Ajv2020({ strict: true, allErrors: true });
  ajv.addVocabulary(OPENAPI_KEYWORDS);
  addFormatsModule.default(ajv);

  const components = doc['components'];
  const schemas = isObject(components) ? components['schemas'] : undefined;
  const defs = rewriteRefs(isObject(schemas) ? schemas : {}, '#/$defs/', '#/components/schemas', problems);
  try {
    ajv.addSchema({ $id: SCHEMA_ID, $defs: defs as JsonObject });
    // Compile every component schema now, so strict mode reports unused ones too.
    for (const name of Object.keys(defs as JsonObject)) {
      ajv.getSchema(`${SCHEMA_ID}#/$defs/${pointerToken(name)}`);
    }
  } catch (error) {
    problems.push(`#/components/schemas: ${(error as Error).message}`);
    return { checked: 0, files: 0, problems };
  }

  const referenced = new Set<string>();
  let checked = 0;

  for (const { location, mediaType } of collectMediaTypes(doc, problems)) {
    if (mediaType['example'] !== undefined) {
      problems.push(`${location}: use "examples" with an externalValue instead of "example"`);
    }
    const examples = mediaType['examples'];
    if (examples === undefined) continue;
    if (!isObject(examples)) {
      problems.push(`${location}/examples is not an object`);
      continue;
    }
    const schema = mediaType['schema'];
    let validate: ((data: unknown) => boolean) & { errors?: ErrorObject[] | null } | undefined;
    if (schema === undefined) {
      problems.push(`${location}: has examples but no schema`);
    } else {
      const rewritten = rewriteRefs(schema, `${SCHEMA_ID}#/$defs/`, `${location}/schema`, problems);
      try {
        validate = ajv.compile(rewritten as JsonObject | boolean);
      } catch (error) {
        problems.push(`${location}/schema: ${(error as Error).message}`);
      }
    }

    for (const [name, rawExample] of Object.entries(examples)) {
      const exampleLocation = `${location}/examples/${pointerToken(name)}`;
      let example = rawExample;
      if (isObject(example) && typeof example['$ref'] === 'string') {
        const ref = example['$ref'];
        example = COMPONENT_EXAMPLE_REF.test(ref) ? resolveComponent(doc, 'examples', ref) ?? null : null;
        if (example === null) {
          problems.push(`${exampleLocation}: cannot resolve example $ref "${ref}"`);
          continue;
        }
      }
      if (!isObject(example)) {
        problems.push(`${exampleLocation}: is not an Example Object`);
        continue;
      }
      const recordIndex = example[RECORD_KEY];
      const candidate = typeof recordIndex === 'number' ? records[recordIndex] : undefined;
      // The bundler updates the parsed nodes in place, so a genuine record points at this object.
      const record = candidate?.node === example ? candidate : undefined;
      if (record === undefined) {
        problems.push(
          example['value'] !== undefined
            ? `${exampleLocation}: inline "value" is not allowed; put the JSON in examples/ and use externalValue`
            : `${exampleLocation}: has no externalValue`,
        );
        continue;
      }
      const { externalValue, sourceFile } = record;
      const resolved = resolveExternalValue(externalValue, path.dirname(sourceFile), examplesRoot);
      if ('problem' in resolved) {
        problems.push(`${exampleLocation}: ${resolved.problem}`);
        continue;
      }
      referenced.add(resolved.file);
      let data: unknown;
      try {
        data = JSON.parse(readFileSync(resolved.file, 'utf8'));
      } catch (error) {
        problems.push(`${display(resolved.file)}: not valid JSON (${(error as Error).message})`);
        continue;
      }
      if (validate === undefined) continue;
      if (validate(data)) {
        checked += 1;
      } else {
        problems.push(`${display(resolved.file)} (${exampleLocation}): ${formatAjvErrors(validate.errors)}`);
      }
    }
  }

  for (const file of listFiles(examplesRoot)) {
    if (!referenced.has(file)) {
      problems.push(`${display(file)} is not referenced by any externalValue`);
    }
  }
  if (checked === 0 && problems.length === 0) {
    problems.push('no examples were checked; every example must be referenced and validated');
  } else if (checked === 0) {
    problems.push('no examples passed validation');
  }
  return { checked, files: referenced.size, problems };
}

if (import.meta.main) {
  const packageRoot = process.argv[2] ?? path.resolve(import.meta.dirname, '..');
  const result = await validateExamples({ packageRoot });
  for (const problem of result.problems) console.error(`error: ${problem}`);
  console.log(`Checked ${result.checked} example reference(s) in ${result.files} file(s); ${result.problems.length} problem(s).`);
  process.exitCode = result.problems.length === 0 ? 0 : 1;
}
