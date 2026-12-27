// The fixed settings of the live backend (V3-14): addresses, ports, the time limit and the synthetic
// personas. Nothing here comes from the environment; the only option is a shorter time limit.
import path from 'node:path';

import { BACKEND_ROOT } from '../support/app.js';

/** Both servers bind this address only. The Android emulator reaches it as 10.0.2.2. */
export const LOOPBACK = '127.0.0.1';
/** The application's own port, the default of the Android dev build. */
export const API_PORT = 3000;
/** The control server's port. The application knows nothing of it. */
export const CONTROL_PORT = 3001;

/** Below the 15 minutes another integration run waits for the shared lock. */
export const MAX_MINUTES = 14;
/** Time to close, drop the schema and release the lock; after it the process ends anyway. */
export const CLEANUP_GRACE_MS = 50_000;
/** How long a live run waits for the shared lock (an integration run waits 15 minutes). */
export const LOCK_WAIT_MS = 60_000;

/** Git-ignored (`.dayflow/` in the root .gitignore) and outside dist-test, which every build wipes. */
export const LIVE_DIRECTORY = path.join(BACKEND_ROOT, '.dayflow', 'live');
export const CODES_FILE = path.join(LIVE_DIRECTORY, 'codes.json');
export const STOP_FILE = path.join(LIVE_DIRECTORY, 'stop');

/** The audience of the local ID tokens; not a real OAuth client. */
export const GOOGLE_AUDIENCE = '123456789-test.apps.googleusercontent.com';

export interface Persona {
  readonly email: string;
  /** The Google subject in this persona's ID tokens. */
  readonly sub: string;
  /** Workspace domain: Google is then authoritative for the address, so no mailbox code is needed. */
  readonly hd?: string;
  readonly emailVerified: boolean;
  /** On the registration allow-list. */
  readonly invited: boolean;
}

const persona = (name: string, overrides: Partial<Persona> = {}): [string, Persona] =>
  [name, { email: `${name}@example.invalid`, sub: `live-${name}`, emailVerified: true, invited: true, ...overrides }];

export const PERSONAS: ReadonlyMap<string, Persona> = new Map([
  ...Array.from({ length: 8 }, (_, index) => persona(`user${index + 1}`)),
  persona('workspace', { hd: 'example.invalid' }),
  persona('unverified', { emailVerified: false }),
  persona('uninvited', { invited: false }),
]);

export const invitedEmails = (): string[] => [...PERSONAS.values()].filter((p) => p.invited).map((p) => p.email);
export const isPersonaEmail = (email: string): boolean => [...PERSONAS.values()].some((p) => p.email === email);

/** An error whose message is safe to print as it is. */
export class LiveError extends Error {}

/** `[]` or `['--minutes', '<1-14>']`; anything else is a usage error. Returns the time limit. */
export function parseMinutes(args: readonly string[]): number {
  if (args.length === 0) return MAX_MINUTES;
  const [name, value = ''] = args;
  const minutes = /^\d{1,2}$/.test(value) ? Number(value) : 0;
  if (args.length !== 2 || name !== '--minutes' || minutes < 1 || minutes > MAX_MINUTES) {
    throw new LiveError(`The only option of the live backend is --minutes <1-${MAX_MINUTES}>.`);
  }
  return minutes;
}
