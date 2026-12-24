// The problem code catalogue (P-60). Codes are part of the contract: never reuse a code for
// another meaning, and never change the status of an existing code. Add new codes here.

export const PROBLEM_CODES = {
  /** The request is malformed or a field is invalid; `errors[]` lists fields when known. */
  invalid: { status: 400, detail: 'The request is invalid.' },
  /** The `Dayflow-Sync-Protocol` version is newer than the server supports (V3-07). */
  unsupported_protocol: { status: 400, detail: 'This sync protocol version is not supported.' },
  invalid_code: { status: 400, detail: 'The verification code or proof is invalid or expired.' },
  invalid_credentials: { status: 401, detail: 'Invalid credentials.' },
  account_deleted: { status: 401, detail: 'Account access is suspended.' },
  identity_conflict: { status: 409, detail: 'Cannot link this identity. Verify your email or sign in with a password first.' },
  google_unavailable: { status: 503, detail: 'Google verification is unavailable.' },
  session_revoked: { status: 401, detail: 'Sign in again to continue.' },
  registration_closed: { status: 403, detail: 'Dayflow registration is invite-only for now.' },
  rate_limited: { status: 429, detail: 'Too many requests. Try again later.' },
  /** The device must resynchronize; carries the `dataGeneration` and `accountId` extensions (V3-07). */
  resetRequired: { status: 409, detail: 'Synchronization must restart from the account data.' },
  /** An `Idempotency-Key` already used for a different request body (V3-07). */
  idempotency_mismatch: { status: 422, detail: 'The idempotency key was already used for a different request.' },
  /** The `Dayflow-Sync-Protocol` version is below the supported minimum (V3-07). */
  client_upgrade_required: { status: 426, detail: 'Update Dayflow to sync.' },
  /** The account is locked by another writer for too long; retry after `Retry-After` (V3-07). */
  sync_busy: { status: 503, detail: 'The account is busy. Try again shortly.' },
  /** A migration upload session can never commit: aborted, superseded or expired (V3-09). */
  aborted: { status: 409, detail: 'This upload can never commit.' },
  /** An `initial` migration commit into an account that holds planner rows or tombstones (V3-09). */
  account_not_empty: { status: 409, detail: 'The account already holds data.' },
  /** No route or resource at this path. */
  not_found: { status: 404, detail: undefined },
  /** The request body exceeds the size limit. */
  payload_too_large: { status: 413, detail: 'The request body is too large.' },
  /** A push batch has more changes, counting group members, than the server takes; carries `maxChanges` (V3-07 F002). */
  batch_too_large: { status: 413, detail: 'The batch has too many changes.' },
  /** A push batch needed more work than the server's budget and was rolled back; carries `processedChanges` (V3-07 F002). */
  batch_too_complex: { status: 413, detail: 'The batch needs too much work.' },
  /** The request body uses an unsupported charset or content encoding. */
  unsupported_media_type: { status: 415, detail: 'The request body encoding is not supported.' },
  /** An unexpected server error; the cause is only logged, with the request ID. */
  internal: { status: 500, detail: 'An unexpected error occurred.' },
  /** The service cannot serve requests yet, for example because the database is unreachable. */
  not_ready: { status: 503, detail: undefined },
} as const satisfies Record<string, { status: number; detail: string | undefined }>;

export type ProblemCode = keyof typeof PROBLEM_CODES;

/**
 * Every status that Express, body-parser or Nest answer on their own (unknown route, malformed
 * or oversized body, unsupported charset or encoding, bad percent-encoding), mapped to its code.
 * Any other framework error is answered as `internal`.
 */
export const FRAMEWORK_STATUS_CODES: Readonly<Record<number, ProblemCode>> = {
  400: 'invalid',
  404: 'not_found',
  413: 'payload_too_large',
  415: 'unsupported_media_type',
};
