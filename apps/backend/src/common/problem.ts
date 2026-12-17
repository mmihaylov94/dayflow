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

/** RFC 9457 problem details with Dayflow's `code`, `requestId` and `errors` (contract `Problem`). */
export interface Problem {
  type: string;
  title: string;
  status: number;
  code: ProblemCode;
  requestId: string;
  detail?: string;
  errors?: ProblemFieldError[];
}

/** An error answered as a problem. The status comes from the code's catalogue entry. */
export class ProblemException extends HttpException {
  readonly code: ProblemCode;
  readonly detail: string | undefined;
  readonly errors: readonly ProblemFieldError[] | undefined;

  constructor(code: ProblemCode, detail?: string, errors?: readonly ProblemFieldError[]) {
    const { status } = PROBLEM_CODES[code];
    super(detail ?? STATUS_CODES[status] ?? code, status);
    this.code = code;
    this.detail = detail;
    this.errors = errors !== undefined && errors.length > 0 ? errors : undefined;
  }
}

/** Builds the problem body; `type` stays `about:blank` until a problem-type base URI exists. */
export function buildProblem(
  code: ProblemCode,
  requestId: string,
  detail: string | undefined = PROBLEM_CODES[code].detail,
  errors?: readonly ProblemFieldError[],
): Problem {
  const { status } = PROBLEM_CODES[code];
  const problem: Problem = { type: 'about:blank', title: STATUS_CODES[status] ?? 'Error', status, code, requestId };
  if (detail !== undefined) problem.detail = detail;
  if (errors !== undefined && errors.length > 0) problem.errors = errors.map(({ field, code: reason }) => ({ field, code: reason }));
  return problem;
}

/** Writes `problem` as `application/problem+json`, unless a response is already under way. */
export function sendProblem(response: ServerResponse, problem: Problem): void {
  if (response.headersSent) {
    response.end();
    return;
  }
  const body = JSON.stringify(problem);
  response.statusCode = problem.status;
  response.setHeader('Content-Type', `${PROBLEM_CONTENT_TYPE}; charset=utf-8`);
  response.setHeader('Content-Length', Buffer.byteLength(body));
  response.end(body);
}

/** Maps any error to a problem: catalogue codes, explicit framework statuses, else `internal`. */
export function problemFor(exception: unknown, requestId: string): Problem {
  if (exception instanceof ProblemException) {
    return buildProblem(exception.code, requestId, exception.detail ?? PROBLEM_CODES[exception.code].detail, exception.errors);
  }
  if (exception instanceof HttpException) {
    const code = FRAMEWORK_STATUS_CODES[exception.getStatus()];
    if (code !== undefined) return buildProblem(code, requestId);
  }
  return buildProblem('internal', requestId);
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
      this.logger.error({ requestId, err: exception }, 'Unhandled error');
    }
    sendProblem(response, problem);
  }
}

/** Express fallback after every route: unknown paths outside `/v1` also get a 404 problem. */
export function notFoundFallback(request: IncomingMessage, response: ServerResponse): void {
  sendProblem(response, buildProblem('not_found', requestIdOf(request)));
}
