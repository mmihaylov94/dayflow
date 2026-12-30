// The controlled time and failures of the live backend (V3 run 2): a clock that only moves forward, and a
// guard that answers sync and migration requests with a problem or drops a response. The problems are thrown as
// the application throws its own, so its filter, headers and access log produce the answer.
import { createHash } from 'node:crypto';
import type { IncomingMessage, ServerResponse } from 'node:http';

import type { CanActivate, ExecutionContext } from '@nestjs/common';

import { Clock } from '../../src/common/clock.js';
import { ProblemException } from '../../src/common/problem.js';
import { MigrationController } from '../../src/migration/migration.controller.js';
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

/** The requests of a migration upload, by the name of their controller method. */
export const MIGRATION_STEPS = ['open', 'chunk', 'commit', 'abort'] as const;
export type MigrationStep = (typeof MIGRATION_STEPS)[number];

/** `gateway` is what a proxy answers when it cannot reach the backend: 502 with an HTML page and no problem code. */
export interface MigrationFailure extends Omit<Failure, 'answer'> {
  answer: FailureAnswer | 'gateway';
  /** Without it, every step. */
  step?: MigrationStep;
}

export interface MigrationDropTarget extends DropTarget {
  /** Without it, the next step of any kind that succeeds. */
  step?: MigrationStep;
}

type Pending<F, D> = { failures: (F & { remaining: number }) | null; droppedResponses: Omit<D, 'accountId'>[] };

export interface PendingFaults extends Pending<Failure, DropTarget> {
  migration: Pending<MigrationFailure, MigrationDropTarget>;
}

/** What is armed for one group of routes. */
class ArmedFaults<F extends object, D extends DropTarget> {
  private failures: (F & { remaining: number }) | null = null;
  private drops: D[] = [];

  /** Replaces the pending failures; a count of 0 cancels them. */
  fail(count: number, failure: F): void {
    this.failures = count === 0 ? null : { ...failure, remaining: count };
  }

  /** Uses one pending failure up, if there is one that `applies`. */
  nextFailure(applies: (failure: F) => boolean): F | undefined {
    const failure = this.failures;
    if (!failure || !applies(failure)) return undefined;
    this.failures = failure.remaining > 1 ? { ...failure, remaining: failure.remaining - 1 } : null;
    return failure;
  }

  /** Arms one drop per target; arming the same target again changes nothing. */
  dropNext(target: D, same: (drop: D) => boolean): void {
    if (!this.drops.some(same)) this.drops.push(target);
  }

  get hasDrops(): boolean {
    return this.drops.length > 0;
  }

  /** Uses the first drop that `matches` up. */
  take(matches: (drop: D) => boolean): boolean {
    const index = this.drops.findIndex(matches);
    if (index < 0) return false;
    this.drops.splice(index, 1);
    return true;
  }

  pending(): Pending<F, D> {
    return {
      failures: this.failures && { ...this.failures },
      droppedResponses: this.drops.map((drop) => {
        const { accountId, ...shown } = drop;
        void accountId; // Not shown, as before.
        return shown;
      }),
    };
  }
}

function problemOf({ answer, retryAfterSeconds }: Failure): ProblemException {
  if (answer === 'upgrade_required') return new ProblemException('client_upgrade_required');
  return new ProblemException('sync_busy', undefined, undefined, {
    extensions: { reason: answer },
    ...(retryAfterSeconds !== undefined && { headers: { 'Retry-After': String(retryAfterSeconds) } }),
  });
}

const GATEWAY_PAGE = '<html>\r\n<head><title>502 Bad Gateway</title></head>\r\n<body>\r\n<center><h1>502 Bad Gateway</h1></center>\r\n</body>\r\n</html>\r\n';

/** Answers as a proxy would, so without anything that the application adds to its own answers. */
function sendGatewayError(response: ServerResponse, retryAfterSeconds: number | undefined): void {
  for (const name of ['X-Request-Id', 'Dayflow-Sync-Protocol-Min', 'Dayflow-Sync-Protocol-Max']) response.removeHeader(name);
  response.statusCode = 502;
  if (retryAfterSeconds !== undefined) response.setHeader('Retry-After', String(retryAfterSeconds));
  response.setHeader('Content-Type', 'text/html');
  response.setHeader('Content-Length', Buffer.byteLength(GATEWAY_PAGE));
  response.end(GATEWAY_PAGE);
}

/** The device behind a bearer token, or undefined; the digest is the one that the sessions table holds. */
export type FindDevice = (tokenHash: string) => Promise<{ accountId: string; installationId: string } | undefined>;

type FaultRequest = IncomingMessage & { body?: unknown };

/** A global guard: it runs after the request ID, the protocol headers and body parsing, before the controller. */
export class FaultGuard implements CanActivate {
  readonly sync = new ArmedFaults<Failure, DropTarget>();
  readonly migration = new ArmedFaults<MigrationFailure, MigrationDropTarget>();

  constructor(private readonly findDevice: FindDevice) {}

  pending(): PendingFaults {
    return { ...this.sync.pending(), migration: this.migration.pending() };
  }

  canActivate(context: ExecutionContext): boolean | Promise<boolean> {
    const request = context.switchToHttp().getRequest<FaultRequest>();
    const response = context.switchToHttp().getResponse<ServerResponse>();
    // HttpURLConnection silently repeats a request that fails on a reused connection, which would hide the
    // drop from the client. While one is armed, no connection is kept for reuse.
    if (this.sync.hasDrops || this.migration.hasDrops) response.setHeader('Connection', 'close');
    if (context.getClass() === SyncController) return this.onSync(context.getHandler().name === 'push', request, response);
    if (context.getClass() === MigrationController) return this.onMigration(context.getHandler().name as MigrationStep, request, response);
    return true;
  }

  private onSync(push: boolean, request: FaultRequest, response: ServerResponse): boolean {
    // The server gives the reason `timeout` for a push only, so a read passes and is not counted.
    const failure = this.sync.nextFailure(({ answer }) => push || answer !== 'timeout');
    if (failure) throw problemOf(failure);
    if (push && this.sync.hasDrops) {
      watch(response, [200], (answer) => {
        const { accountId } = JSON.parse(answer.toString('utf8')) as { accountId: string };
        const { deviceId } = request.body as { deviceId: string };
        return this.sync.take((drop) => drop.accountId === accountId && (drop.installationId ?? deviceId) === deviceId);
      });
    }
    return true;
  }

  private async onMigration(step: MigrationStep, request: FaultRequest, response: ServerResponse): Promise<boolean> {
    // Here the server gives the reason `timeout` for a commit only.
    const failure = this.migration.nextFailure((armed) =>
      (armed.step ?? step) === step && (armed.answer !== 'timeout' || step === 'commit'));
    if (failure) {
      if (failure.answer !== 'gateway') throw problemOf({ ...failure, answer: failure.answer });
      sendGatewayError(response, failure.retryAfterSeconds);
      // The request is answered. Refusing it would make the application answer, and log, a second time.
      return new Promise<boolean>(() => undefined);
    }
    if (this.migration.hasDrops) {
      // Not every answer names the account and none the device, so the session tells both, before the work starts.
      const token = /^Bearer (\S+)$/i.exec(request.headers.authorization ?? '')?.[1];
      const device = token === undefined ? undefined : await this.findDevice(createHash('sha256').update(token).digest('hex'));
      if (device) {
        watch(response, [200, 201], () => this.migration.take((drop) => drop.accountId === device.accountId &&
          (drop.installationId ?? device.installationId) === device.installationId && (drop.step ?? step) === step));
      }
    }
    return true;
  }
}

/** The controllers end a success only after the work is committed, so that is where the connection is closed. */
function watch(response: ServerResponse, statuses: readonly number[], take: (answer: Buffer) => boolean): void {
  const end = response.end.bind(response) as (...args: unknown[]) => ServerResponse;
  response.end = ((...args: unknown[]) => {
    if (statuses.includes(response.statusCode) && Buffer.isBuffer(args[0]) && take(args[0])) {
      response.socket?.destroy();
      return response;
    }
    return end(...args);
  }) as typeof response.end;
}
