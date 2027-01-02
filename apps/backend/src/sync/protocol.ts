import { ProblemException, type ProblemFieldError } from '../common/problem.js';
import { type Entity, validId } from '../planner/model.js';
import { toEntity } from './wire.js';

// Protocol §15 and plan §2.1, §4. Header checks touch no database.

/**
 * The range this server speaks. Protocol 2 (3.1.0) adds the outcome goal columns and custom
 * category colors. Each account also has its own minimum: {@link requireAccountProtocol}.
 */
export const SYNC_PROTOCOL = { min: 1, max: 2 } as const;

/** Device and batch identifiers, and the idempotency key. */
export const TOKEN = /^[A-Za-z0-9._:-]{1,64}$/;
/**
 * The request schema's upper limit of changes per batch, counting group members (`maxItems`).
 * Never lowered within protocol 1 (F002 never-tighten rule).
 */
export const SCHEMA_MAX_CHANGES = 10_000;
/**
 * Changes per batch, counting group members, enforced after the idempotency lookup (413
 * `batch_too_large`); a batch of one top-level change is exempt ({@link checkBatchSize}).
 * D-173: the measured worst case under stale and current statistics (500 held only with current ones).
 * Floor guarantee (D-173 rule 9): within protocol 1 it may be raised but never below
 * {@link MIN_MAX_CHANGES}, because devices cut non-group local transactions to at most 400 entries.
 */
export const MAX_CHANGES = 400;
/** The floor of {@link MAX_CHANGES} within protocol 1 (D-173 rule 9). */
export const MIN_MAX_CHANGES = 400;
/**
 * Members of one group; a larger group is rejected `invalid`/`too_large` alone.
 * D-173: every group workload at 10,000 members measured at most 9.6 s.
 */
export const MAX_GROUP_CHANGES = 10_000;
/** The serialized `intent` of one group, in UTF-8 bytes. */
export const MAX_INTENT_BYTES = 64 * 1024;
/**
 * Work units charged per change (operation or group member) on top of its rows.
 * D-173: kept at 10; an ordinary change measured about 7 statements after H3.
 */
export const FIXED_OP_COST = 10;
/**
 * The most rows an ordinary operation loads and writes, for the budget invariant.
 * D-173: kept at 90; the benchmark's ordinary workloads stay within it.
 */
export const MAX_ORDINARY_ROWS = 90;
/**
 * Default `SYNC_MAX_BATCH_WORK` (40,000): the budget applied above the floor (D-173).
 *
 * Progress comes from the floor in {@link WorkBudget.admit}, not from this value: a batch is never
 * refused before MIN_MAX_CHANGES (400) changes, counting group members, have been evaluated, so a
 * valid transaction of up to 400 entries always syncs. This budget only limits rare heavy
 * batches above the floor, and is inert while MAX_CHANGES = MIN_MAX_CHANGES. Do not remove the
 * floor: without it a valid 400-entry transaction could be refused on every retry (D046-F1).
 */
export const DEFAULT_MAX_BATCH_WORK = MAX_CHANGES * (FIXED_OP_COST + MAX_ORDINARY_ROWS);

function header(name: string, value: string | undefined): number {
  if (value === undefined || !/^-?\d{1,9}$/.test(value.trim())) {
    throw new ProblemException('invalid', undefined, [{ field: name, code: value === undefined ? 'required' : 'invalid' }]);
  }
  return Number(value.trim());
}

/**
 * Missing or not a decimal integer → 400 `invalid`; below the minimum → 426; above the maximum,
 * whatever its length → 400 `unsupported_protocol`. Returns the protocol of the request.
 */
export function checkProtocol(value: string | undefined): number {
  const text = value?.trim();
  if (text === undefined || !/^-?\d+$/.test(text)) {
    throw new ProblemException('invalid', undefined, [{ field: 'Dayflow-Sync-Protocol', code: value === undefined ? 'required' : 'invalid' }]);
  }
  const version = BigInt(text);
  if (version < BigInt(SYNC_PROTOCOL.min)) throw new ProblemException('client_upgrade_required');
  if (version > BigInt(SYNC_PROTOCOL.max)) throw new ProblemException('unsupported_protocol');
  return Number(version);
}

/**
 * D-219: 426 when the account holds data this protocol does not know. Call it right after the
 * session is authenticated and before the data generation, the cursor and any stored answer, so an
 * old app is told to update and keeps its outbox instead of starting a resync it cannot finish.
 */
export function requireAccountProtocol(protocol: number, account: { minProtocol: number }): void {
  if (protocol < account.minProtocol) throw new ProblemException('client_upgrade_required');
}

/** `Dayflow-Data-Generation`: an integer of at least 1, else 400 `invalid`. */
export function parseDataGeneration(value: string | undefined): number {
  const generation = header('Dayflow-Data-Generation', value);
  if (generation < 1) throw new ProblemException('invalid', undefined, [{ field: 'Dayflow-Data-Generation', code: 'invalid' }]);
  return generation;
}

/** The parts of a schema-valid push body that the envelope rules read. */
export interface Envelope {
  batchId: string;
  changes: ReadonlyArray<{ opId?: string; groupId?: string; intent?: unknown; changes?: ReadonlyArray<{ opId: string }> }>;
}

/**
 * The rules JSON Schema cannot express (plan §4): `Idempotency-Key` equals `batchId`, and
 * `opId`s and `groupId`s are unique. Any failure is a 400 `invalid` for the whole batch. The
 * change count and the intent size are checked only after the idempotency lookup (F002 §A4):
 * {@link checkBatchSize} in the push service and {@link oversizedGroup} per group.
 */
export function checkEnvelope(body: Envelope, idempotencyKey: string | undefined): void {
  if (idempotencyKey === undefined || !TOKEN.test(idempotencyKey)) {
    throw new ProblemException('invalid', undefined, [{ field: 'Idempotency-Key', code: idempotencyKey === undefined ? 'required' : 'invalid' }]);
  }
  if (idempotencyKey !== body.batchId) {
    throw new ProblemException('invalid', undefined, [{ field: 'Idempotency-Key', code: 'mismatch' }]);
  }
  const ops = new Set<string>();
  const groups = new Set<string>();
  const duplicate = (field: string) => new ProblemException('invalid', undefined, [{ field, code: 'duplicate' }]);
  for (const [index, change] of body.changes.entries()) {
    if (change.groupId !== undefined) {
      if (groups.has(change.groupId)) throw duplicate(`changes[${index}].groupId`);
      groups.add(change.groupId);
      for (const [member, op] of (change.changes ?? []).entries()) {
        if (ops.has(op.opId)) throw duplicate(`changes[${index}].changes[${member}].opId`);
        ops.add(op.opId);
      }
    } else if (change.opId !== undefined) {
      if (ops.has(change.opId)) throw duplicate(`changes[${index}].opId`);
      ops.add(change.opId);
    }
  }
}

/** The per-group limits; tests may pass smaller ones. */
export interface GroupLimits {
  maxGroupChanges: number;
  maxIntentBytes: number;
}

export const GROUP_LIMITS: GroupLimits = { maxGroupChanges: MAX_GROUP_CHANGES, maxIntentBytes: MAX_INTENT_BYTES };

/** The parts of one group that the limits read. */
export interface GroupShape {
  intent?: unknown;
  changes?: ReadonlyArray<unknown>;
}

/**
 * The field errors of a group over the per-group limits, checked after the idempotency lookup
 * (plan 028 §A4): `{field: 'changes', code: 'too_large'}` for more members than
 * `maxGroupChanges`, `{field: 'intent', code: 'too_large'}` for an intent over `maxIntentBytes`
 * serialized. Undefined within the limits. Such a group is answered `rejected` `invalid` with these
 * errors, is stored with the batch, and the rest of the batch is processed.
 */
export function oversizedGroup(group: GroupShape, limits: GroupLimits = GROUP_LIMITS): ProblemFieldError[] | undefined {
  const errors: ProblemFieldError[] = [];
  if ((group.changes?.length ?? 0) > limits.maxGroupChanges) errors.push({ field: 'changes', code: 'too_large' });
  if (Buffer.byteLength(JSON.stringify(group.intent ?? null)) > limits.maxIntentBytes) errors.push({ field: 'intent', code: 'too_large' });
  return errors.length > 0 ? errors : undefined;
}

/** Changes counting group members, without groups that {@link oversizedGroup} rejects. */
export function countChanges(changes: Envelope['changes'], limits: GroupLimits = GROUP_LIMITS): number {
  let count = 0;
  for (const change of changes) {
    if (change.groupId === undefined) count++;
    else if (oversizedGroup(change, limits) === undefined) count += change.changes?.length ?? 0;
  }
  return count;
}

/** 413 `batch_too_large` with `maxChanges`; nothing was committed. */
export function batchTooLarge(maxChanges: number = MAX_CHANGES): ProblemException {
  return new ProblemException('batch_too_large', undefined, undefined, { extensions: { maxChanges } });
}

/** 413 `batch_too_complex` with `processedChanges` (at least 1); the batch was rolled back. */
export function batchTooComplex(processedChanges: number): ProblemException {
  return new ProblemException('batch_too_complex', undefined, undefined, { extensions: { processedChanges: Math.max(1, processedChanges) } });
}

/**
 * After the idempotency lookup: throws {@link batchTooLarge} when the changes that are not in an
 * oversized group exceed `maxChanges`.
 *
 * Single-change exemption (D-173): a batch with exactly one top-level change never throws. That
 * change is one ordinary operation, or one group; a group over `limits.maxGroupChanges` is already
 * answered per group (`rejected` `invalid`/`too_large`). Without it a group larger than
 * `maxChanges` could never sync. A batch of two or more top-level changes whose counted members
 * exceed `maxChanges` still throws.
 */
export function checkBatchSize(changes: Envelope['changes'], maxChanges: number = MAX_CHANGES, limits: GroupLimits = GROUP_LIMITS): void {
  if (changes.length === 1) return;
  if (countChanges(changes, limits) > maxChanges) throw batchTooLarge(maxChanges);
}

/**
 * The work budget of one batch (plan 028 §A3): each change costs {@link FIXED_OP_COST} per
 * operation or group member plus the rows it loaded and wrote (`Applied.cost`); the batch's
 * category catalog is charged once. Call `admit` before each change and `charge` after it.
 *
 * Floor exemption (D-173, decision 004 F1): `admit` throws {@link batchTooComplex} only once at
 * least {@link MIN_MAX_CHANGES} changes have been evaluated and the budget is exceeded, so
 * `processedChanges` is always at least 400. A device's non-group transaction has at most 400
 * entries and a group is admitted as the first change, so the resent prefix always holds a whole
 * transaction and recovery makes progress. While MAX_CHANGES equals the floor the budget never
 * refuses; a slow batch within the floor is bounded by the transaction timeout instead.
 */
export class WorkBudget {
  private used = 0;
  private processed = 0;

  constructor(readonly max: number) {}

  /** Throws 413 `batch_too_complex` once at least MIN_MAX_CHANGES changes ran and the budget is exceeded. */
  admit(): void {
    if (this.processed >= MIN_MAX_CHANGES && this.used > this.max) throw batchTooComplex(this.processed);
  }

  /** Records one evaluated operation or group: `members` changes and the rows it touched. */
  charge(members: number, rows: number): void {
    this.processed += members;
    this.used += members * FIXED_OP_COST + rows;
  }

  get spent(): number {
    return this.used;
  }

  get changes(): number {
    return this.processed;
  }
}

// V3-08 pull and snapshot parameters (plan §3). Checked before any database access; every
// failure is 400 `invalid` naming the parameter, with code `required` or `invalid`.

/** The default page target of a pull or snapshot (changes or keys). */
export const DEFAULT_PAGE = 500;
/** The largest page target a client may ask for. A pull page still never splits a revision. */
export const MAX_PAGE = 1000;

const REVISION_TEXT = /^(0|[1-9]\d{0,15})$/;
const LIMIT_TEXT = /^[1-9]\d{0,3}$/;

function invalidParam(field: string, code: 'required' | 'invalid' = 'invalid'): ProblemException {
  return new ProblemException('invalid', undefined, [{ field, code }]);
}

/** One query value: undefined when absent; a repeated or non-text value is 400 `invalid`. */
function single(name: string, raw: unknown): string | undefined {
  if (raw === undefined) return undefined;
  if (typeof raw !== 'string') throw invalidParam(name);
  return raw;
}

/**
 * A revision query parameter (`cursor`, `upTo`): a decimal integer `^(0|[1-9]\d*)$` of at most
 * 2^53 − 1. Missing is undefined, or 400 `required` when `required` is set.
 */
export function parseRevisionParam(name: string, raw: unknown, required: true): bigint;
export function parseRevisionParam(name: string, raw: unknown, required?: boolean): bigint | undefined;
export function parseRevisionParam(name: string, raw: unknown, required = false): bigint | undefined {
  const text = single(name, raw);
  if (text === undefined) {
    if (required) throw invalidParam(name, 'required');
    return undefined;
  }
  if (!REVISION_TEXT.test(text)) throw invalidParam(name);
  const value = BigInt(text);
  if (value > BigInt(Number.MAX_SAFE_INTEGER)) throw invalidParam(name);
  return value;
}

/** `limit`: 1 to {@link MAX_PAGE}, default {@link DEFAULT_PAGE}. */
export function parseLimit(raw: unknown): number {
  const text = single('limit', raw);
  if (text === undefined) return DEFAULT_PAGE;
  if (!LIMIT_TEXT.test(text) || Number(text) > MAX_PAGE) throw invalidParam('limit');
  return Number(text);
}

/** A snapshot key: the planner entity (table name) and the row ID. */
export interface SnapshotKey {
  entity: Entity;
  id: string;
}

/**
 * `after`: `<wire entity>:<id>`, split at the first `:`. The entity must be a synced wire name and
 * the ID a row ID (a canonical UUID, or a seed ID for `category`). A key that does not exist is
 * valid. Missing is undefined.
 */
export function parseAfter(raw: unknown): SnapshotKey | undefined {
  const text = single('after', raw);
  if (text === undefined) return undefined;
  const colon = text.indexOf(':');
  const entity = colon > 0 ? toEntity(text.slice(0, colon)) : undefined;
  const id = text.slice(colon + 1);
  if (entity === undefined || !validId(id, entity === 'categories')) throw invalidParam('after');
  return { entity, id };
}

/** `Dayflow-Data-Generation` when it may be absent: undefined, else as {@link parseDataGeneration}. */
export function parseOptionalDataGeneration(value: string | undefined): number | undefined {
  return value === undefined ? undefined : parseDataGeneration(value);
}

/** The validated query of `GET /v1/sync/changes`. */
export interface ChangesQuery {
  cursor: bigint;
  upTo?: bigint;
  limit: number;
}

/**
 * Plan §3 rows 3 and 4: `cursor` required, `upTo` and `limit` optional, none repeated, and `upTo`
 * not below `cursor`. Other query parameters are ignored.
 */
export function parseChangesQuery(query: Readonly<Record<string, unknown>>): ChangesQuery {
  const cursor = parseRevisionParam('cursor', query['cursor'], true);
  const upTo = parseRevisionParam('upTo', query['upTo']);
  const limit = parseLimit(query['limit']);
  if (upTo !== undefined && upTo < cursor) throw invalidParam('upTo');
  return upTo === undefined ? { cursor, limit } : { cursor, upTo, limit };
}

/** The validated request of `GET /v1/sync/snapshot`. */
export interface SnapshotQuery {
  after?: SnapshotKey;
  limit: number;
  dataGeneration?: number;
}

/**
 * Plan §3 (snapshot): the generation header is optional on the first page and required with
 * `after`; when present it must be well formed. `after` and `limit` as parsed above.
 */
export function parseSnapshotQuery(query: Readonly<Record<string, unknown>>, generation: string | undefined): SnapshotQuery {
  const dataGeneration = parseOptionalDataGeneration(generation);
  const after = parseAfter(query['after']);
  const limit = parseLimit(query['limit']);
  if (after !== undefined && dataGeneration === undefined) throw invalidParam('Dayflow-Data-Generation', 'required');
  return {
    limit,
    ...(after !== undefined && { after }),
    ...(dataGeneration !== undefined && { dataGeneration }),
  };
}
