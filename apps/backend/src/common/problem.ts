import type { IncomingMessage, ServerResponse } from 'node:http';
import { STATUS_CODES } from 'node:http';

import { type ArgumentsHost, Catch, type ExceptionFilter, HttpException } from '@nestjs/common';
import type { Logger } from 'pino';

import { FRAMEWORK_STATUS_CODES, PROBLEM_CODES, type ProblemCode } from './problem-codes.js';
import { requestIdOf } from './request-id.js';

export const PROBLEM_CONTENT_TYPE = 'application/problem+json';

/** One invalid field of a validation problem (contract `ProblemFieldError`). */
export interface ProblemFieldError {
  field: string;
  code: string;
}

/** Why a push answered `sync_busy` (V3-07 F002): nothing committed (`timeout`) or not known (`busy`). */
export type SyncBusyReason = 'busy' | 'timeout';

/**
 * Contract extension members of `Problem`: `resetRequired` carries `dataGeneration` and
 * `accountId`; `batch_too_large` carries `maxChanges`, `batch_too_complex` `processedChanges`, and
 * a push's `sync_busy` `reason` (V3-07 F002).
 */
export interface ProblemExtensions {
  dataGeneration?: number;
  accountId?: string;
  maxChanges?: number;
  processedChanges?: number;
  reason?: SyncBusyReason;
}

/** Optional parts of a {@link ProblemException} beyond the body's `detail` and `errors`. */
export interface ProblemOptions {
  extensions?: ProblemExtensions;
  /** Extra response headers, for example `Retry-After` on `sync_busy`. */
  headers?: Readonly<Record<string, string>>;
}

/** RFC 9457 problem details with Dayflow's `code`, `requestId` and `errors` (contract `Problem`). */
export interface Problem {
  type: string;
  title: string;
  status: number;
  code: ProblemCode;
  requestId: string;
  detail?: string;
  errors?: ProblemFieldError[];
  dataGeneration?: number;
  accountId?: string;
  maxChanges?: number;
  processedChanges?: number;
  reason?: SyncBusyReason;
}

/** An error answered as a problem. The status comes from the code's catalogue entry. */
export class ProblemException extends HttpException {
  readonly code: ProblemCode;
  readonly detail: string | undefined;
  readonly errors: readonly ProblemFieldError[] | undefined;
  readonly extensions: ProblemExtensions | undefined;
  readonly headers: Readonly<Record<string, string>> | undefined;

  constructor(code: ProblemCode, detail?: string, errors?: readonly ProblemFieldError[], options?: ProblemOptions) {
    const { status } = PROBLEM_CODES[code];
    super(detail ?? STATUS_CODES[status] ?? code, status);
    this.code = code;
    this.detail = detail;
    this.errors = errors !== undefined && errors.length > 0 ? errors : undefined;
    this.extensions = options?.extensions;
    this.headers = options?.headers;
  }
}

/** Builds the problem body; `type` stays `about:blank` until a problem-type base URI exists. */
export function buildProblem(
  code: ProblemCode,
  requestId: string,
  detail: string | undefined = PROBLEM_CODES[code].detail,
  errors?: readonly ProblemFieldError[],
  extensions?: ProblemExtensions,
): Problem {
  const { status } = PROBLEM_CODES[code];
  const problem: Problem = { type: 'about:blank', title: STATUS_CODES[status] ?? 'Error', status, code, requestId };
  if (detail !== undefined) problem.detail = detail;
  if (errors !== undefined && errors.length > 0) problem.errors = errors.map(({ field, code: reason }) => ({ field, code: reason }));
  // Only the contract's members, never arbitrary keys of the caller's object.
  if (extensions?.dataGeneration !== undefined) problem.dataGeneration = extensions.dataGeneration;
  if (extensions?.accountId !== undefined) problem.accountId = extensions.accountId;
  if (extensions?.maxChanges !== undefined) problem.maxChanges = extensions.maxChanges;
  if (extensions?.processedChanges !== undefined) problem.processedChanges = extensions.processedChanges;
  if (extensions?.reason !== undefined) problem.reason = extensions.reason;
  return problem;
}

/** Writes `problem` as `application/problem+json`, unless a response is already under way. */
export function sendProblem(response: ServerResponse, problem: Problem, headers?: Readonly<Record<string, string>>): void {
  if (response.headersSent) {
    response.end();
    return;
  }
  const body = JSON.stringify(problem);
  response.statusCode = problem.status;
  for (const [name, value] of Object.entries(headers ?? {})) response.setHeader(name, value);
  response.setHeader('Content-Type', `${PROBLEM_CONTENT_TYPE}; charset=utf-8`);
  response.setHeader('Content-Length', Buffer.byteLength(body));
  response.end(body);
}

/** Maps any error to a problem: catalogue codes, explicit framework statuses, else `internal`. */
export function problemFor(exception: unknown, requestId: string): Problem {
  if (exception instanceof ProblemException) {
    return buildProblem(exception.code, requestId, exception.detail ?? PROBLEM_CODES[exception.code].detail, exception.errors,
      exception.extensions);
  }
  if (exception instanceof HttpException) {
    const code = FRAMEWORK_STATUS_CODES[exception.getStatus()];
    if (code !== undefined) return buildProblem(code, requestId);
  }
  return buildProblem('internal', requestId);
}

const PRISMA_CODE = /^P\d{4}$/;
const SQL_STATE = /^[0-9A-Z]{5}$/;

function field(value: unknown, key: string): unknown {
  return typeof value === 'object' && value !== null ? (value as Record<string, unknown>)[key] : undefined;
}

/**
 * The Prisma error code and PostgreSQL SQLSTATE of an unexpected error, for the 500 log (review
 * m5). Reads only these two code-shaped values; never the message, meta values or the query.
 * SQLSTATE comes from Prisma's `meta.driverAdapterError.cause.originalCode` or a raw driver error.
 */
export function errorCodes(error: unknown): { prismaCode?: string; sqlState?: string } {
  const codes: { prismaCode?: string; sqlState?: string } = {};
  const seen = new Set<unknown>();
  const pending: unknown[] = [error];
  while (pending.length && seen.size < 8) {
    const current = pending.shift();
    if (typeof current !== 'object' || current === null || seen.has(current)) continue;
    seen.add(current);
    const code = field(current, 'code');
    if (codes.prismaCode === undefined && typeof code === 'string' && PRISMA_CODE.test(code)) codes.prismaCode = code;
    const original = field(current, 'originalCode');
    const raw = field(current, 'severity') === undefined ? undefined : code;
    for (const state of [original, raw]) {
      if (codes.sqlState === undefined && typeof state === 'string' && SQL_STATE.test(state)) codes.sqlState = state;
    }
    pending.push(field(field(current, 'meta'), 'driverAdapterError'), field(current, 'cause'));
  }
  return codes;
}

/** Answers every error as `application/problem+json`; unexpected errors are logged, never sent. */
@Catch()
export class ProblemFilter implements ExceptionFilter {
  constructor(private readonly logger: Logger) {}

  catch(exception: unknown, host: ArgumentsHost): void {
    const http = host.switchToHttp();
    const request = http.getRequest<IncomingMessage>();
    const response = http.getResponse<ServerResponse>();
    const requestId = requestIdOf(request);
    const problem = problemFor(exception, requestId);
    if (problem.code === 'internal') {
      this.logger.error({ requestId, ...errorCodes(exception) }, 'Unhandled error');
    }
    sendProblem(response, problem, exception instanceof ProblemException ? exception.headers : undefined);
  }
}

/** Express fallback after every route: unknown paths outside `/v1` also get a 404 problem. */
export function notFoundFallback(request: IncomingMessage, response: ServerResponse): void {
  sendProblem(response, buildProblem('not_found', requestIdOf(request)));
}
