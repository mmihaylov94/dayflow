import type { IncomingMessage } from 'node:http';

import { createParamDecorator, type ExecutionContext } from '@nestjs/common';
import { Ajv2020 } from 'ajv/dist/2020.js';
import addFormats from 'ajv-formats';

import { ProblemException } from '../common/problem.js';
import type { components, operations } from '../generated/api.js';
import { requests, responses } from '../generated/schemas.js';

type Schemas = components['schemas'];
export type Register = Schemas['Register'];
export type Email = Schemas['Email'];
export type VerifyEmail = Schemas['VerifyEmail'];
export type SignIn = Schemas['SignIn'];
export type ConfirmReset = Schemas['ConfirmReset'];
export type ChangePassword = Schemas['ChangePassword'];
export type Session = Schemas['Session'];
export type Account = Schemas['Account'];
export type Devices = Schemas['Devices'];

const ajv = new Ajv2020({ strict: true, ownProperties: true });
addFormats.default(ajv);

// Express parses both JSON and URL-encoded bodies. Check the original media
// type before passing the parsed value into the generated schema validator.
export const JsonBody = createParamDecorator((_data: unknown, context: ExecutionContext) => {
  const request = context.switchToHttp().getRequest<IncomingMessage & { body?: unknown }>();
  const mediaType = request.headers['content-type']?.split(';', 1)[0]?.trim().toLowerCase();
  if (mediaType !== 'application/json') {
    throw new ProblemException('unsupported_media_type', 'The request body must be application/json.');
  }
  return request.body;
});

// Compile once when the controller loads. Never include a value or a client-supplied
// property name in diagnostics. Required names and known fields come from the schema.
type Input<K extends keyof typeof requests> = operations[K]['requestBody']['content']['application/json'];

export function requestBody<K extends keyof typeof requests>(operation: K) {
  const valid = ajv.compile<Input<K>>(requests[operation]);
  return {
    transform(value: unknown): Input<K> {
      if (value && typeof value === 'object' && 'email' in value && typeof value.email === 'string') {
        value.email = value.email.trim().toLowerCase();
      }
      if (!valid(value)) {
        const error = valid.errors?.[0];
        const field = error?.keyword === 'required' ? String(error.params['missingProperty']) : error?.instancePath.slice(1) || 'body';
        throw new ProblemException('invalid', undefined, [{ field, code: error?.keyword === 'required' ? 'required' : 'invalid' }]);
      }
      return value;
    },
  };
}

type Output<K extends keyof typeof responses> = operations[K]['responses'][200]['content']['application/json'];

export function responseBody<K extends keyof typeof responses>(operation: K) {
  const valid = ajv.compile<Output<K>>(responses[operation]);
  return (value: Output<K>): Output<K> => {
    if (!valid(value)) throw new Error('Invalid authentication response.');
    return value;
  };
}
