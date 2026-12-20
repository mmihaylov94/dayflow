import { ProblemException } from '../common/problem.js';

// Protocol §15 and plan §2.1, §4. Header checks touch no database.

export const SYNC_PROTOCOL = { min: 1, max: 1 } as const;

/** Device and batch identifiers, and the idempotency key. */
export const TOKEN = /^[A-Za-z0-9._:-]{1,64}$/;
/** Changes per batch, counting group members. */
export const MAX_CHANGES = 10_000;
/** The serialized `intent` of one group, in UTF-8 bytes. */
export const MAX_INTENT_BYTES = 64 * 1024;

function header(name: string, value: string | undefined): number {
  if (value === undefined || !/^-?\d{1,9}$/.test(value.trim())) {
    throw new ProblemException('invalid', undefined, [{ field: name, code: value === undefined ? 'required' : 'invalid' }]);
  }
  return Number(value.trim());
}

/**
 * Missing or not a decimal integer → 400 `invalid`; below the minimum → 426; above the maximum,
 * whatever its length → 400 `unsupported_protocol`.
 */
export function checkProtocol(value: string | undefined): void {
  const text = value?.trim();
  if (text === undefined || !/^-?\d+$/.test(text)) {
    throw new ProblemException('invalid', undefined, [{ field: 'Dayflow-Sync-Protocol', code: value === undefined ? 'required' : 'invalid' }]);
  }
  const version = BigInt(text);
  if (version < BigInt(SYNC_PROTOCOL.min)) throw new ProblemException('client_upgrade_required');
  if (version > BigInt(SYNC_PROTOCOL.max)) throw new ProblemException('unsupported_protocol');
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
 * The rules JSON Schema cannot express (plan §4): `Idempotency-Key` equals
 * `batchId`, unique `opId`s and `groupId`s, at most 10,000 changes counting
 * group members, and each `intent` at most 64 KiB serialized. Any failure is a
 * 400 `invalid` for the whole batch.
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
  let count = 0;
  const duplicate = (field: string) => new ProblemException('invalid', undefined, [{ field, code: 'duplicate' }]);
  for (const [index, change] of body.changes.entries()) {
    if (change.groupId !== undefined) {
      if (groups.has(change.groupId)) throw duplicate(`changes[${index}].groupId`);
      groups.add(change.groupId);
      if (Buffer.byteLength(JSON.stringify(change.intent ?? null)) > MAX_INTENT_BYTES) {
        throw new ProblemException('invalid', undefined, [{ field: `changes[${index}].intent`, code: 'too_large' }]);
      }
      for (const [member, op] of (change.changes ?? []).entries()) {
        if (ops.has(op.opId)) throw duplicate(`changes[${index}].changes[${member}].opId`);
        ops.add(op.opId);
        count++;
      }
    } else if (change.opId !== undefined) {
      if (ops.has(change.opId)) throw duplicate(`changes[${index}].opId`);
      ops.add(change.opId);
      count++;
    }
    if (count > MAX_CHANGES) throw new ProblemException('invalid', undefined, [{ field: 'changes', code: 'too_many' }]);
  }
}
