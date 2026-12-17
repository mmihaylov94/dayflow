import { randomUUID } from 'node:crypto';
import { STATUS_CODES } from 'node:http';

import {
  type ArgumentsHost,
  Catch,
  type ExceptionFilter,
  HttpException,
  HttpStatus,
  Logger,
} from '@nestjs/common';
import type { HttpAdapterHost } from '@nestjs/core';

/** RFC 9457 problem details with Dayflow's `code` and `requestId` members (contract `Problem`). */
export interface Problem {
  type: string;
  title: string;
  status: number;
  code: string;
  requestId: string;
  detail?: string;
}

export const PROBLEM_CONTENT_TYPE = 'application/problem+json';

/** An error answered as a problem with a stable machine `code`. */
export class ProblemException extends HttpException {
  readonly code: string;
  readonly detail: string | undefined;

  constructor(status: HttpStatus, code: string, detail?: string) {
    super(detail ?? STATUS_CODES[status] ?? 'Error', status);
    this.code = code;
    this.detail = detail;
  }
}

/** Framework statuses mapped to a problem code; anything else is answered as `internal`. */
const FRAMEWORK_CODES: Partial<Record<number, string>> = {
  [HttpStatus.NOT_FOUND]: 'not_found',
};

const INTERNAL_DETAIL = 'An unexpected error occurred.';

/** Answers every error as `application/problem+json`. */
@Catch()
export class ProblemFilter implements ExceptionFilter {
  private readonly logger = new Logger(ProblemFilter.name);

  constructor(private readonly adapterHost: HttpAdapterHost) {}

  catch(exception: unknown, host: ArgumentsHost): void {
    const response: unknown = host.switchToHttp().getResponse();
    const problem = this.toProblem(exception);
    const { httpAdapter } = this.adapterHost;
    httpAdapter.setHeader(response, 'Content-Type', PROBLEM_CONTENT_TYPE);
    httpAdapter.reply(response, problem, problem.status);
  }

  private toProblem(exception: unknown): Problem {
    // The request ID middleware replaces this generated value in a later step of V3-03.
    const requestId = randomUUID();
    let status: number = HttpStatus.INTERNAL_SERVER_ERROR;
    let code = 'internal';
    let detail: string | undefined = INTERNAL_DETAIL;

    if (exception instanceof ProblemException) {
      status = exception.getStatus();
      code = exception.code;
      detail = exception.detail;
    } else if (exception instanceof HttpException && FRAMEWORK_CODES[exception.getStatus()] !== undefined) {
      status = exception.getStatus();
      code = FRAMEWORK_CODES[status] ?? 'internal';
      detail = undefined;
    } else {
      this.logger.error(exception instanceof Error ? (exception.stack ?? exception.message) : String(exception));
    }

    const problem: Problem = {
      type: 'about:blank',
      title: STATUS_CODES[status] ?? 'Error',
      status,
      code,
      requestId,
    };
    if (detail !== undefined) problem.detail = detail;
    return problem;
  }
}
