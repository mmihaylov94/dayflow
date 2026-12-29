// The controlled time and failures of the live backend (V3 run 2): a clock that only moves forward, and a
// guard that answers sync requests with a problem or drops a push response. The problems are thrown as the
// application throws its own, so its filter, headers and access log produce the answer.
import type { IncomingMessage, ServerResponse } from 'node:http';

import type { CanActivate, ExecutionContext } from '@nestjs/common';

import { Clock } from '../../src/common/clock.js';
import { ProblemException } from '../../src/common/problem.js';
import { SyncController } from '../../src/sync/sync.controller.js';

/** The application's clock: the real time plus an offset that only grows. */
export class LiveClock extends Clock {
  private offsetMs = 0;

  override now(): Date {
    return new Date(Date.now() + this.offsetMs);
  }

  advance(seconds: number): void {
    this.offsetMs += seconds * 1000;
  }

  report(): { offsetSeconds: number; now: string } {
    return { offsetSeconds: this.offsetMs / 1000, now: this.now().toISOString() };
  }
}

export type FailureAnswer = 'busy' | 'timeout' | 'upgrade_required';

export interface Failure {
  answer: FailureAnswer;
  /** Seconds in `Retry-After`; without it the header is left out. */
  retryAfterSeconds?: number;
}

export interface DropTarget {
  accountId: string;
  email: string;
  /** Without it, a push from any device of the account. */
  installationId?: string;
}

export interface PendingFaults {
  failures: (Failure & { remaining: number }) | null;
  droppedResponses: Omit<DropTarget, 'accountId'>[];
}

function problemOf({ answer, retryAfterSeconds }: Failure): ProblemException {
  if (answer === 'upgrade_required') return new ProblemException('client_upgrade_required');
  return new ProblemException('sync_busy', undefined, undefined, {
    extensions: { reason: answer },
    ...(retryAfterSeconds !== undefined && { headers: { 'Retry-After': String(retryAfterSeconds) } }),
  });
}

/** A global guard: it runs after the request ID, the protocol headers and body parsing, before the controller. */
export class FaultGuard implements CanActivate {
  private failures: PendingFaults['failures'] = null;
  private drops: DropTarget[] = [];

  /** Replaces the pending failures; a count of 0 cancels them. */
  fail(count: number, failure: Failure): void {
    this.failures = count === 0 ? null : { ...failure, remaining: count };
  }

  /** Arms one drop per target; arming the same target again changes nothing. */
  dropNext(target: DropTarget): void {
    if (!this.drops.some((drop) => drop.accountId === target.accountId && drop.installationId === target.installationId)) this.drops.push(target);
  }

  pending(): PendingFaults {
    return {
      failures: this.failures && { ...this.failures },
      droppedResponses: this.drops.map(({ email, installationId }) => ({ email, ...(installationId && { installationId }) })),
    };
  }

  canActivate(context: ExecutionContext): boolean {
    const request = context.switchToHttp().getRequest<IncomingMessage & { body?: unknown }>();
    const response = context.switchToHttp().getResponse<ServerResponse>();
    // HttpURLConnection silently repeats a request that fails on a reused connection, which would hide the
    // drop from the client. While one is armed, no connection is kept for reuse.
    if (this.drops.length > 0) response.setHeader('Connection', 'close');
    if (context.getClass() !== SyncController) return true;
    const push = context.getHandler().name === 'push';
    // The server gives the reason `timeout` for a push only, so a read passes and is not counted.
    if (this.failures && (push || this.failures.answer !== 'timeout')) {
      const failure = this.failures;
      this.failures = failure.remaining > 1 ? { ...failure, remaining: failure.remaining - 1 } : null;
      throw problemOf(failure);
    }
    if (push && this.drops.length > 0) this.watch(request, response);
    return true;
  }

  /** The controller ends a 200 only after the push committed, so that is where the connection is closed. */
  private watch(request: { body?: unknown }, response: ServerResponse): void {
    const end = response.end.bind(response) as (...args: unknown[]) => ServerResponse;
    response.end = ((...args: unknown[]) => {
      if (response.statusCode === 200 && Buffer.isBuffer(args[0]) && this.take(args[0], request.body)) {
        response.socket?.destroy();
        return response;
      }
      return end(...args);
    }) as typeof response.end;
  }

  private take(answer: Buffer, body: unknown): boolean {
    const { accountId } = JSON.parse(answer.toString('utf8')) as { accountId: string };
    const { deviceId } = body as { deviceId: string };
    const index = this.drops.findIndex((drop) =>
      drop.accountId === accountId && (drop.installationId === undefined || drop.installationId === deviceId));
    if (index < 0) return false;
    this.drops.splice(index, 1);
    return true;
  }
}
