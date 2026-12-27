// When a live run stops, which ports it may use, and the captured mail with its code file.
import { mkdirSync, rmSync, writeFileSync } from 'node:fs';
import net from 'node:net';
import path from 'node:path';

import { MailService, type Purpose } from '../../src/mail/mail.service.js';
import { LiveError, LOOPBACK } from './settings.js';

export type StopReason = 'interrupted' | 'stop file' | 'time limit' | 'failure';

/** The first reason wins; asking again changes nothing. */
export class StopRequest {
  private current: StopReason | undefined;

  get reason(): StopReason | undefined {
    return this.current;
  }

  request(reason: StopReason): void {
    this.current ??= reason;
  }
}

export interface StopOptions {
  stop: StopRequest;
  /** The instant, on `now`'s clock, at which the run must stop. */
  limitAt: number;
  now: () => number;
  sleep: (ms: number) => Promise<void>;
  stopFileExists: () => boolean;
  /** Checks that the run still holds the lock. A rejection stops the run; a pending one never delays the limit. */
  healthy: () => Promise<void>;
}

const POLL_MS = 500;
const HEALTH_INTERVAL_MS = 5_000;

/** Waits until something asks the run to stop. Always settles at `limitAt` at the latest. */
export async function waitForStop({ stop, limitAt, now, sleep, stopFileExists, healthy }: StopOptions): Promise<StopReason> {
  let checking = false;
  let nextCheck = now();
  for (;;) {
    if (!stop.reason && stopFileExists()) stop.request('stop file');
    if (now() >= limitAt) stop.request('time limit');
    if (stop.reason) return stop.reason;
    if (!checking && now() >= nextCheck) {
      checking = true;
      void healthy().then(() => {
        checking = false;
        nextCheck = now() + HEALTH_INTERVAL_MS;
      }, () => stop.request('failure'));
    }
    await sleep(Math.min(POLL_MS, limitAt - now()));
  }
}

const portTaken = (port: number): LiveError =>
  new LiveError(`Port ${port} on ${LOOPBACK} is already in use. Stop the program that listens on it (for example a backend started with "pnpm run start"), then try again.`);

/** `error` as the clear message when the port is taken, else unchanged. */
export function listenError(error: unknown, port: number): unknown {
  const code = (error as { code?: unknown } | null)?.code;
  return code === 'EADDRINUSE' || code === 'EACCES' ? portTaken(port) : error;
}

/**
 * Fails when something already serves 127.0.0.1:`port`. It connects as well as binds, because
 * Windows lets a program bind 127.0.0.1 while another one listens on every address.
 */
export async function assertPortFree(port: number): Promise<void> {
  const answered = await new Promise<boolean>((resolve) => {
    const socket = net.connect({ port, host: LOOPBACK });
    const done = (result: boolean) => () => {
      socket.destroy();
      resolve(result);
    };
    socket.setTimeout(1000, done(false));
    socket.once('connect', done(true));
    socket.once('error', done(false));
  });
  if (answered) throw portTaken(port);
  await new Promise<void>((resolve, reject) => {
    const server = net.createServer();
    server.once('error', (error) => reject(listenError(error, port) as Error));
    server.listen(port, LOOPBACK, () => server.close(() => resolve()));
  });
}

export interface CapturedCode {
  email: string;
  purpose: Purpose;
  /** null after a lock notice, which carries no code. */
  code: string | null;
  sentAt: string;
}

/** Keeps the latest message per address in memory and in `file`. It sends nothing. */
export class CodeFileMail extends MailService {
  private readonly latestByEmail = new Map<string, CapturedCode>();

  constructor(private readonly file: string) {
    super();
  }

  send(email: string, purpose: Purpose, code: string | null): void {
    this.latestByEmail.set(email, { email, purpose, code, sentAt: new Date().toISOString() });
    mkdirSync(path.dirname(this.file), { recursive: true });
    writeFileSync(this.file, `${JSON.stringify(Object.fromEntries(this.latestByEmail), null, 2)}\n`, { mode: 0o600 });
  }

  latest(email: string): CapturedCode | undefined {
    return this.latestByEmail.get(email);
  }

  /** Every code sent so far that is still the latest one, for scrubbing the log. */
  codes(): string[] {
    return [...this.latestByEmail.values()].flatMap(({ code }) => (code === null ? [] : [code]));
  }

  deleteFile(): void {
    rmSync(this.file, { force: true });
  }
}
