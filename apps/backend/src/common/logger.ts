// Structured JSON logs (P-61) with redaction (AC-BE4): no tokens, passwords, codes or task
// content, no request or response bodies, URLs without query strings, masked e-mail addresses
// and no credentials in PostgreSQL URLs. The configuration (DATABASE_URL) is never logged.
import { pino, type DestinationStream, type Logger } from 'pino';

import type { LogLevel } from '../config/config.js';

/** Injection token for the root pino logger. */
export const LOGGER = Symbol('Logger');

/** Keys whose values are replaced, at the top level of a log line and one level deep. */
export const REDACTED_KEYS = [
  // V3-09: migration upload documents and restore IDs (defence in depth; never logged).
  'sections',
  'restoreId',
  'password',
  'currentPassword',
  'newPassword',
  'pass',
  'authSecret',
  'authorization',
  'verificationCode',
  'resetCode',
  'token',
  'accessToken',
  'refreshToken',
  'idToken',
  'nonce',
  'cancellationToken',
  'challengeToken',
  'googleAttemptHash',
  'googleSub',
  'googleEmail',
  'googleInstallationId',
  'googleName',
  'displayName',
  'clientSecret',
  'sub',
  'tokenHash',
  'sessionHash',
  'sessionToken',
  'code',
  'secret',
  'title',
  'notes',
  'description',
  'plan',
  // V3-07 sync payloads and results: planner values never reach a log line.
  'values',
  'fields',
  'base',
  'row',
  'rows',
  'current',
  'chain',
  'intent',
  'server',
  'conflicts',
  'changes',
] as const;

/** Header paths of the request and response objects written by the HTTP logger. */
export const REDACTED_HEADER_PATHS = [
  'req.headers.authorization',
  'req.headers.cookie',
  'res.headers["set-cookie"]',
] as const;

export const REDACTED = '[Redacted]';

// The user information runs up to the last character before '@': any character except '@' and
// whitespace, where a JSON escape (\" or \\) counts as one character. Only an unescaped '"' (the
// end of the JSON string) stops it early, so the masked line stays valid JSON. Each character
// matches exactly one branch, so the pattern stays linear.
const POSTGRES_CREDENTIALS = /(postgres(?:ql)?:\/\/)(?:[^\s@"\\]|\\[^\s])+@/gi;
const EMAIL = /([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,})/g;

/**
 * Masks secrets that can appear anywhere in a serialized line (messages, error text):
 * `postgresql://user:pass@host` becomes `postgresql://***@host`, `alice@example.com` becomes
 * `a***@example.com`.
 */
export function maskSecrets(text: string): string {
  return text.replace(POSTGRES_CREDENTIALS, '$1***@').replace(EMAIL, '$1***@$2');
}

/** The URL path without its query string or fragment. */
export function stripQuery(url: string | undefined): string | undefined {
  return url?.split(/[?#]/, 1)[0];
}

/** Creates the root logger. Every line passes through {@link maskSecrets} before it is written. */
export function createLogger(
  level: LogLevel,
  destination: DestinationStream = pino.destination({ dest: 1, sync: true }),
): Logger {
  const masked: DestinationStream = { write: (line: string) => destination.write(maskSecrets(line)) };
  return pino(
    {
      level,
      base: undefined,
      timestamp: pino.stdTimeFunctions.isoTime,
      formatters: { level: (label) => ({ level: label }) },
      redact: {
        paths: [...REDACTED_HEADER_PATHS, ...REDACTED_KEYS.flatMap((key) => [key, `*.${key}`])],
        censor: REDACTED,
      },
    },
    masked,
  );
}
