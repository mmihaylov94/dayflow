// V3-09 plan §2.4 (revision 2): the three commit modes. Each runs inside the commit transaction,
// with lockAccount held and `context.revision = last_revision + 1`. None of them logs planner content.
import { ProblemException } from '../common/problem.js';
import { bumpDataGeneration, commitRevision } from '../database/account-lock.js';
import type { DbFailure } from '../database/savepoint.js';
import type { Prisma } from '../generated/prisma/client.js';
import { loadAccount } from '../planner/load.js';
import type { Entity, State, Tombstone } from '../planner/model.js';
import type { Planner, WriteContext } from '../planner/planner.module.js';
import { createAsUpdate, unitColumns } from '../sync/merge.js';
import { Batch, type SyncOpResult, type WireOperation } from '../sync/operations.js';
import { ENTITY_ORDER, toWireRow, WIRE_ENTITIES, type WireEntity } from '../sync/wire.js';
import { emptyState, evaluateWhole, plannerRow, unlinkDangling, type UploadRow, type UploadSections } from './document.js';

type Tx = Prisma.TransactionClient;

export interface UploadedRow { entity: WireEntity; id: string; values: UploadRow['values'] }
export interface MigrationConflict { result: SyncOpResult; uploaded: UploadedRow[] }
export interface RowRevision { entity: WireEntity; id: string; revision: number }

export interface ModeOutcome {
  /**
   * The account's last revision after the commit. For initial and merge it is unchanged when
   * nothing was written (C10); a replace always commits `context.revision` (D-174 boundary).
   */
  revision: bigint;
  dataGeneration: number;
  rowRevisions?: RowRevision[];
  conflicts: MigrationConflict[];
  /** Rows written, for the ANALYZE threshold (C13). */
  rowsWritten: number;
}

export interface ModeDependencies {
  tx: Tx;
  planner: Planner;
  context: WriteContext;
  lastRevision: bigint;
  dataGeneration: number;
  chunkSize: number;
  checkAfterImages: boolean;
  onDbFailure: (failure: DbFailure) => void;
  /** Test seam (V3-09 C11): runs after the mode's writes, before the session is marked committed. */
  afterWrite?: () => Promise<void> | void;
}

const uploaded = (row: UploadRow): UploadedRow => ({ entity: row.entity, id: row.id, values: row.values });
const opId = (row: { entity: WireEntity; id: string }) => `${row.entity}:${row.id}`;

/** Live revisions of `ids` per entity, read in slices of `chunk`. */
async function liveRevisions(tx: Tx, accountId: string, sections: UploadSections, chunk: number): Promise<RowRevision[]> {
  const result: RowRevision[] = [];
  for (const wire of ENTITY_ORDER) {
    const ids = sections[wire].map(row => row.id);
    for (let start = 0; start < ids.length; start += chunk) {
      const part = ids.slice(start, start + chunk);
      const rows = await tx.$queryRawUnsafe<{ id: string; revision: bigint }[]>(
        `SELECT id::text AS id, revision FROM "${WIRE_ENTITIES[wire]}" WHERE account_id = $1::uuid AND id::text = ANY($2::text[])`,
        accountId, part,
      );
      const found = new Map(rows.map(row => [row.id, Number(row.revision)]));
      for (const id of part) {
        const revision = found.get(id);
        if (revision !== undefined) result.push({ entity: wire, id, revision });
      }
    }
  }
  return result;
}

/** The linked task IDs of `items` that are live in the account now (inside the commit transaction). */
async function liveTasks(tx: Tx, accountId: string, items: readonly UploadRow[]): Promise<Set<string>> {
  const linked = [...new Set(items.flatMap(row => typeof row.values['linked_task_id'] === 'string' ? [row.values['linked_task_id']] : []))];
  if (!linked.length) return new Set();
  const rows = await tx.$queryRaw<{ id: string }[]>`
    SELECT id FROM tasks WHERE account_id = ${accountId}::uuid AND id = ANY(${linked}::text[])`;
  return new Set(rows.map(row => row.id));
}

/** Whether the account holds any planner row or tombstone (plan §2.4 initial step 1). */
async function accountHoldsData(tx: Tx, accountId: string): Promise<boolean> {
  const tables = ['categories', 'goals', 'lists', 'task_series', 'series_checklist_items', 'tasks', 'task_checklist_items', 'list_items', 'tombstones'];
  const [row] = await tx.$queryRawUnsafe<{ found: boolean }[]>(
    `SELECT ${tables.map(table => `EXISTS (SELECT 1 FROM "${table}" WHERE account_id = $1::uuid)`).join(' OR ')} AS found`, accountId,
  );
  return row?.found === true;
}

export async function commitInitial(deps: ModeDependencies, sections: UploadSections): Promise<ModeOutcome> {
  const { tx, planner, context } = deps;
  const after = evaluateWhole(sections);
  if (await accountHoldsData(tx, context.accountId)) throw new ProblemException('account_not_empty');
  const written = await planner.writeState(tx, context, emptyState(), after, { chunkSize: deps.chunkSize });
  await deps.afterWrite?.();
  if (written.length) await commitRevision(tx, context.accountId, context.revision, context.now);
  const revision = written.length ? context.revision : deps.lastRevision;
  const rowRevisions = ENTITY_ORDER.flatMap(wire => sections[wire].map(row => ({ entity: wire, id: row.id, revision: Number(revision) })));
  return { revision, dataGeneration: deps.dataGeneration, rowRevisions, conflicts: [], rowsWritten: written.filter(w => w.kind === 'row').length };
}

export async function commitReplace(deps: ModeDependencies, sections: UploadSections): Promise<ModeOutcome> {
  const { tx, planner, context } = deps;
  const evaluated = evaluateWhole(sections);
  const before = await loadAccount(tx, context.accountId);
  const key = (entity: Entity, id: string) => entity + '/' + id;
  const restored = new Set(ENTITY_ORDER.flatMap(wire => sections[wire].map(row => key(WIRE_ENTITIES[wire], row.id))));
  // Tombstones of restored IDs are cleared; every live row absent from the document gets `replaced`.
  const tombstones: Tombstone[] = before.tombstones.filter(t => !restored.has(key(t.entity, t.id)));
  for (const wire of ENTITY_ORDER) {
    const entity = WIRE_ENTITIES[wire];
    for (const row of before[entity]) {
      if (!restored.has(key(entity, row.id))) tombstones.push({ entity, id: row.id, reason: 'replaced', replaced_by: null });
    }
  }
  const after: State = { ...evaluated, tombstones };
  const written = await planner.writeState(tx, context, before, after, { chunkSize: deps.chunkSize });
  await deps.afterWrite?.();
  // D-174 revision boundary (follow-up F001): every committed replace advances last_revision exactly
  // once, also when it wrote no planner row or tombstone. An identical replace writes nothing; its
  // revision then has no rows, which pull, snapshot and retention already allow (gaps arise when the
  // retention job removes items).
  await commitRevision(tx, context.accountId, context.revision, context.now);
  // D-174: exactly once per committed replace, then older-generation push records go.
  const dataGeneration = await bumpDataGeneration(tx, context.accountId, context.now);
  await tx.$executeRaw`DELETE FROM sync_processed_ops WHERE account_id = ${context.accountId}::uuid AND data_generation < ${dataGeneration}`;
  // D-183: a record is removed only when pruned_through covers its revision. pruned_through moves up
  // to the new last_revision R = old last_revision + 1, above every pre-replace cursor and every
  // removed record's revision: an old batch re-sent with the new generation and its original cursor,
  // whether or not it committed anything, meets `cursor < pruned_through` (409) before the
  // idempotency lookup and is never evaluated; a pull from a pre-replace cursor is 409 too. The
  // snapshot does not read pruned_through and starts at R, so it lists the `replaced` tombstones and
  // its catch-up pull from R is accepted.
  await tx.$executeRaw`UPDATE account_sync SET pruned_through = GREATEST(pruned_through, last_revision)
    WHERE account_id = ${context.accountId}::uuid`;
  return {
    revision: context.revision, dataGeneration, conflicts: [],
    rowsWritten: written.filter(w => w.kind === 'row').length,
  };
}

const CHILDREN: Partial<Record<WireEntity, readonly [WireEntity, string]>> = {
  task: ['task_checklist_item', 'task_id'],
  task_series: ['series_checklist_item', 'series_id'],
  list: ['list_item', 'list_id'],
};

/** The server value of a differing unit, as push reports a conflict (`operations.ts` merge). */
function serverValue(entity: Entity, unit: string, from: unknown): unknown {
  const columns = unitColumns(entity, unit) ?? [unit];
  if (columns.length === 1 && columns[0] === unit && typeof from === 'object' && from !== null) {
    return (from as Record<string, unknown>)[unit] ?? null;
  }
  return from;
}

export async function commitMerge(deps: ModeDependencies, sections: UploadSections): Promise<ModeOutcome> {
  const { tx, planner, context } = deps;
  const batch = new Batch({
    tx, planner, context, onDbFailure: deps.onDbFailure, maxBatchWork: Number.MAX_SAFE_INTEGER, checkAfterImages: deps.checkAfterImages,
    // SYNC_PROTOCOL §10: migration validates with the backup rules (legacy values tolerated).
    tolerant: true,
  });
  const toOp = (row: UploadRow, values = row.values): WireOperation => ({
    opId: opId(row), entity: row.entity, kind: 'create', id: row.id, values, origin: row.origin, untouched: row.untouched,
  });
  const results = new Map<string, SyncOpResult>();
  // The values each row was sent with (a list item's after unlinkDangling), for the C3 comparison.
  const sent = new Map<string, UploadRow['values']>();
  for (const wire of ENTITY_ORDER) {
    const rows = sections[wire];
    if (!rows.length) continue;
    // Decision 005: after the task step (and its detach re-run), a link to a task that is not live in
    // the account, whether never uploaded, refused by this merge or absent on the server, is stored as null.
    const live = wire === 'list_item' ? await liveTasks(tx, context.accountId, rows) : undefined;
    const ops = rows.map(row => {
      const values = live ? unlinkDangling(row, live) : row.values;
      sent.set(opId(row), values);
      return toOp(row, values);
    });
    const answers = await batch.run(ops) as SyncOpResult[];
    answers.forEach(answer => results.set(answer.opId, answer));
    if (wire !== 'task') continue;
    // C1: detach (series, date) collisions before the checklist items and list items are evaluated.
    const colliding = rows.filter(row => {
      const answer = results.get(opId(row));
      return answer?.status === 'rejected' && answer.code === 'natural_key_conflict';
    });
    if (!colliding.length) continue;
    const detached = await batch.run(colliding.map(row => toOp(row, { ...row.values, series_id: null, occurrence_date: null }))) as SyncOpResult[];
    detached.forEach((answer, index) => {
      const row = colliding[index];
      if (!row) return;
      const first = results.get(opId(row));
      if (answer.status !== 'applied' && answer.status !== 'adjusted') {
        results.set(answer.opId, answer);
        return;
      }
      const values = plannerRow({ ...row, values: { ...row.values, series_id: null, occurrence_date: null } });
      results.set(answer.opId, {
        ...answer, status: 'adjusted', code: 'natural_key_conflict', ...(first?.existingId && { existingId: first.existingId }),
        row: answer.row ?? toWireRow({ entity: 'tasks', id: row.id, revision: context.revision, values }),
      });
    });
  }
  await deps.afterWrite?.();

  // C3: a same-ID row is never written; differing units become a field conflict with the server row.
  for (const wire of ENTITY_ORDER) {
    const entity = WIRE_ENTITIES[wire];
    for (const row of sections[wire]) {
      const answer = results.get(opId(row));
      if (answer?.status !== 'noop' || !answer.row || 'deleted' in answer.row) continue;
      if (row.origin === 'generated' && row.untouched) continue;
      // Decision 005: a dangling link that was stored as null is compared as null (no false conflict).
      const differences = Object.entries(createAsUpdate(entity, answer.row.values, sent.get(opId(row)) ?? row.values));
      const [first] = differences;
      if (!first) continue;
      const conflicts = differences.map(([unit, { from }]) => ({ field: unit, server: serverValue(entity, unit, from) }));
      results.set(answer.opId, {
        ...answer, status: 'conflict', code: 'field_conflict', field: first[0], server: conflicts[0]?.server ?? null, conflicts,
      });
    }
  }

  // C2: one entry per change; a Deleted parent carries its uploaded children, whose own results fold in.
  const folded = new Set<string>();
  const entries = new Map<string, MigrationConflict>();
  for (const wire of ENTITY_ORDER) {
    for (const row of sections[wire]) {
      const answer = results.get(opId(row));
      if (!answer || answer.status === 'applied' || answer.status === 'noop' || folded.has(answer.opId)) continue;
      const entry: MigrationConflict = { result: answer, uploaded: [uploaded(row)] };
      const child = CHILDREN[wire];
      if (child && answer.status === 'rejected' && answer.code === 'deleted') {
        const [childWire, column] = child;
        for (const item of sections[childWire]) {
          if (item.values[column] !== row.id) continue;
          entry.uploaded.push(uploaded(item));
          const own = results.get(opId(item));
          if (!own || (own.status === 'rejected' && own.code === 'deleted')) folded.add(opId(item));
        }
      }
      entries.set(answer.opId, entry);
    }
  }
  for (const id of folded) entries.delete(id);

  if (batch.wrote) await commitRevision(tx, context.accountId, context.revision, context.now);
  const rowsWritten = [...results.values()].filter(answer => answer.status === 'applied' || answer.status === 'adjusted').length;
  return {
    revision: batch.wrote ? context.revision : deps.lastRevision, dataGeneration: deps.dataGeneration,
    rowRevisions: await liveRevisions(tx, context.accountId, sections, deps.chunkSize), conflicts: [...entries.values()], rowsWritten,
  };
}
