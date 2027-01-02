// V3-09 plan §2.4 and §2.5: the migration upload state machine. Every flow (open, chunk, commit,
// abort) takes lockAccount through `authenticateForSync` as its only lock and reads the session row
// afterwards, so all transitions of one account are serialized in arrival order. Logs carry counts
// and outcomes only: never row values, row IDs, upload IDs, restore IDs or account IDs.
import { createHash, randomUUID } from 'node:crypto';

import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { responseBody } from '../auth/contract.js';
import { Sessions } from '../auth/sessions.js';
import { Clock } from '../common/clock.js';
import { LOGGER } from '../common/logger.js';
import { ProblemException, type SyncBusyReason } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { ACCOUNT_TRANSACTION, limitLockWait, lockAccount } from '../database/account-lock.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import { isLockTimeout } from '../database/savepoint.js';
import type { operations } from '../generated/api.js';
import type { Prisma, PrismaClient } from '../generated/prisma/client.js';
import { Planner } from '../planner/planner.module.js';
import { requireAccountProtocol } from '../sync/protocol.js';
import { isTransactionTimeout } from '../sync/push.service.js';
import { parseDocument } from './document.js';
import { commitInitial, commitMerge, commitReplace, type ModeDependencies, type ModeOutcome } from './modes.js';
import { PlannerStatistics } from './statistics.js';

type Tx = Prisma.TransactionClient;
export type MigrationMode = 'initial' | 'merge' | 'replace';
type State = 'open' | 'committed' | 'aborted' | 'superseded' | 'expired';

export type OpenRequest = operations['migrationOpenUpload']['requestBody']['content']['application/json'];
type UploadView = operations['migrationOpenUpload']['responses'][200]['content']['application/json'];
type CommitResult = operations['migrationCommitUpload']['responses'][200]['content']['application/json'];
type AbortResult = operations['migrationAbortUpload']['responses'][200]['content']['application/json'];
type ChunkReceipt = operations['migrationPutChunk']['responses'][200]['content']['application/json'];

/** Staging expiry: 7 days from open (SYNC_PROTOCOL §14). */
export const UPLOAD_TTL_MS = 7 * 86_400_000;
/** Open sessions without a restore ID per account; the oldest is superseded beyond it (C7). */
export const MAX_OPEN_UPLOADS = 5;
/** Rows or IDs per statement of the initial and replace writes, and per revision read (C8). */
export const MIGRATION_WRITE_CHUNK = 1000;
/** Commits that wrote at least this many rows refresh the planner statistics (C13). */
export const ANALYZE_THRESHOLD = 1000;

const MAX_WAIT_MS = 5_000;
const SHORT = { maxWait: MAX_WAIT_MS, ...ACCOUNT_TRANSACTION } as const;
const FOLLOW_UP = { maxWait: MAX_WAIT_MS, timeout: 15_000 } as const;
const UUID = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;

const validUpload = responseBody('migrationOpenUpload');
const validCommit = responseBody('migrationCommitUpload');
const validAbort = responseBody('migrationAbortUpload');
const validReceipt = responseBody('migrationPutChunk');

interface SessionRow {
  id: string;
  mode: MigrationMode;
  restore_id: string | null;
  state: State;
  total_bytes: bigint;
  chunk_count: number;
  sha256: Buffer;
  expires_at: Date;
  result: Buffer | null;
}

function busy(reason: SyncBusyReason): ProblemException {
  return new ProblemException('sync_busy', undefined, undefined, { extensions: { reason }, headers: { 'Retry-After': '5' } });
}

const aborted = () => new ProblemException('aborted');

/** Prisma 7 returns BYTEA as Uint8Array; the service works with Buffers. */
function bytesOf(row: SessionRow): SessionRow {
  return { ...row, sha256: Buffer.from(row.sha256), result: row.result ? Buffer.from(row.result) : null };
}
const notFound = () => new ProblemException('not_found');

export interface OpenOutcome { status: 200 | 201; body: UploadView }

@Injectable()
export class MigrationUploads {
  /** Test seams (V3-09 C11 rollback); never set in production. */
  testHooks: { afterWrite?: () => Promise<void> | void } = {};

  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    @Inject(LOGGER) private readonly logger: Logger,
    private readonly planner: Planner,
    private readonly sessions: Sessions,
    private readonly clock: Clock,
    private readonly statistics: PlannerStatistics,
  ) {}

  private async authenticate(tx: Tx, authorization: string | undefined, protocol: number) {
    await limitLockWait(tx);
    const auth = await this.sessions.authenticateForSync(tx, authorization);
    if (auth.account.purgeAt) throw new ProblemException('account_deleted');
    requireAccountProtocol(protocol, auth.account);
    return auth;
  }

  private async session(tx: Tx, accountId: string, uploadId: string): Promise<SessionRow> {
    if (!UUID.test(uploadId)) throw notFound();
    const [row] = await tx.$queryRaw<SessionRow[]>`
      SELECT id::text AS id, mode, restore_id, state, total_bytes, chunk_count, sha256, expires_at, result
      FROM migration_uploads WHERE id = ${uploadId}::uuid AND account_id = ${accountId}::uuid`;
    // Another account's session is indistinguishable from an unknown one.
    if (!row) throw notFound();
    return bytesOf(row);
  }

  /** The committed session of the same restore ID, for the ended-session exception of §2.5. */
  private async committedFor(tx: Tx, accountId: string, restoreId: string | null): Promise<SessionRow | undefined> {
    if (restoreId === null) return undefined;
    const [row] = await tx.$queryRaw<SessionRow[]>`
      SELECT id::text AS id, mode, restore_id, state, total_bytes, chunk_count, sha256, expires_at, result
      FROM migration_uploads WHERE account_id = ${accountId}::uuid AND restore_id = ${restoreId} AND state = 'committed'`;
    return row && bytesOf(row);
  }

  private view(row: SessionRow): UploadView {
    const body: UploadView = {
      uploadId: row.id, mode: row.mode, state: row.state === 'committed' ? 'committed' : 'open',
      totalBytes: Number(row.total_bytes), chunkCount: row.chunk_count, maxChunkBytes: this.config.migrationMaxChunkBytes,
      expiresAt: row.expires_at.toISOString(),
    };
    if (row.restore_id !== null) body.restoreId = row.restore_id;
    if (row.result) body.result = JSON.parse(row.result.toString('utf8')) as CommitResult;
    return validUpload(body);
  }

  private async run<T>(op: string, requestId: string, body: () => Promise<T>): Promise<T> {
    try {
      return await body();
    } catch (error) {
      if (isLockTimeout(error) || isTransactionTimeout(error)) {
        this.logger.warn({ requestId, op, reason: 'busy' }, 'Migration upload waited too long for the account');
        throw busy('busy');
      }
      throw error;
    }
  }

  async open(authorization: string | undefined, protocol: number, request: OpenRequest, requestId: string): Promise<OpenOutcome> {
    const errors = [];
    if (request.mode === 'replace' && request.restoreId === undefined) errors.push({ field: 'restoreId', code: 'required' });
    if (request.mode !== 'replace' && request.restoreId !== undefined) errors.push({ field: 'restoreId', code: 'unexpected' });
    if (request.totalBytes > this.config.migrationMaxUploadBytes) errors.push({ field: 'totalBytes', code: 'too_large' });
    if (request.chunkCount > request.totalBytes) errors.push({ field: 'chunkCount', code: 'too_large' });
    if (request.chunkCount * this.config.migrationMaxChunkBytes < request.totalBytes) errors.push({ field: 'chunkCount', code: 'too_small' });
    if (errors.length) throw new ProblemException('invalid', undefined, errors);
    const outcome = await this.run('open', requestId, () => this.prisma.$transaction(async tx => {
      const { accountId, installationId } = await this.authenticate(tx, authorization, protocol);
      const now = this.clock.now();
      const restoreId = request.restoreId ?? null;
      const committed = await this.committedFor(tx, accountId, restoreId);
      // A committed restore ID answers its stored session and supersedes nothing (A6).
      if (committed) return { status: 200 as const, body: this.view(committed), superseded: 0 };
      const ended = restoreId !== null
        ? await tx.$queryRaw<{ id: string }[]>`
            UPDATE migration_uploads SET state = CASE WHEN expires_at <= ${now} THEN 'expired' ELSE 'superseded' END, ended_at = ${now}
            WHERE account_id = ${accountId}::uuid AND restore_id = ${restoreId} AND state = 'open' RETURNING id::text AS id`
        : await tx.$queryRaw<{ id: string }[]>`
            UPDATE migration_uploads SET state = 'superseded', ended_at = ${now}
            WHERE id IN (
              SELECT id FROM migration_uploads
              WHERE account_id = ${accountId}::uuid AND restore_id IS NULL AND state = 'open' AND expires_at > ${now}
              ORDER BY created_at DESC, id OFFSET ${MAX_OPEN_UPLOADS - 1}
            ) RETURNING id::text AS id`;
      if (ended.length) await tx.$executeRaw`DELETE FROM migration_upload_chunks WHERE upload_id = ANY(${ended.map(e => e.id)}::uuid[])`;
      const id = randomUUID();
      const expiresAt = new Date(now.getTime() + UPLOAD_TTL_MS);
      await tx.$executeRaw`
        INSERT INTO migration_uploads (id, account_id, installation_id, mode, restore_id, state, total_bytes, chunk_count, sha256, created_at, expires_at)
        VALUES (${id}::uuid, ${accountId}::uuid, ${installationId}, ${request.mode}, ${restoreId}, 'open', ${BigInt(request.totalBytes)},
          ${request.chunkCount}, ${Buffer.from(request.sha256, 'hex')}, ${now}, ${expiresAt})`;
      const row: SessionRow = {
        id, mode: request.mode, restore_id: restoreId, state: 'open', total_bytes: BigInt(request.totalBytes), chunk_count: request.chunkCount,
        sha256: Buffer.from(request.sha256, 'hex'), expires_at: expiresAt, result: null,
      };
      return { status: 201 as const, body: this.view(row), superseded: ended.length };
    }, SHORT));
    this.logger.info({ requestId, op: 'open', mode: request.mode, outcome: outcome.status === 201 ? 'opened' : 'committed', superseded: outcome.superseded }, 'Migration upload');
    return { status: outcome.status, body: outcome.body };
  }

  async putChunk(authorization: string | undefined, protocol: number, uploadId: string, index: number, bytes: Buffer, requestId: string): Promise<ChunkReceipt> {
    const receipt = await this.run('chunk', requestId, () => this.prisma.$transaction(async tx => {
      const { accountId } = await this.authenticate(tx, authorization, protocol);
      const row = await this.session(tx, accountId, uploadId);
      if (row.state !== 'open' || row.expires_at <= this.clock.now()) throw aborted();
      if (!Number.isSafeInteger(index) || index < 0 || index >= row.chunk_count) {
        throw new ProblemException('invalid', undefined, [{ field: 'index', code: 'out_of_range' }]);
      }
      if (bytes.length === 0) throw new ProblemException('invalid', undefined, [{ field: 'size', code: 'empty' }]);
      if (bytes.length > this.config.migrationMaxChunkBytes) throw new ProblemException('payload_too_large');
      const [{ others = 0n } = {}] = await tx.$queryRaw<{ others: bigint }[]>`
        SELECT COALESCE(sum(octet_length(bytes)), 0)::bigint AS others FROM migration_upload_chunks
        WHERE upload_id = ${row.id}::uuid AND index <> ${index}`;
      if (BigInt(others) + BigInt(bytes.length) > row.total_bytes) {
        throw new ProblemException('invalid', undefined, [{ field: 'totalBytes', code: 'exceeded' }]);
      }
      // PUT semantics: the same index is replaced, so a re-sent chunk is safe.
      await tx.$executeRaw`INSERT INTO migration_upload_chunks (upload_id, index, bytes) VALUES (${row.id}::uuid, ${index}, ${bytes})
        ON CONFLICT (upload_id, index) DO UPDATE SET bytes = EXCLUDED.bytes`;
      const [{ count = 0 } = {}] = await tx.$queryRaw<{ count: number }[]>`
        SELECT count(*)::int AS count FROM migration_upload_chunks WHERE upload_id = ${row.id}::uuid`;
      return validReceipt({ uploadId: row.id, index, receivedChunks: count });
    }, SHORT));
    this.logger.info({ requestId, op: 'chunk', chunkBytes: bytes.length, receivedChunks: receipt.receivedChunks }, 'Migration upload');
    return receipt;
  }

  async abort(authorization: string | undefined, protocol: number, uploadId: string, requestId: string): Promise<AbortResult> {
    const result = await this.run('abort', requestId, () => this.prisma.$transaction(async tx => {
      const { accountId } = await this.authenticate(tx, authorization, protocol);
      const row = await this.session(tx, accountId, uploadId);
      const stored = (session: SessionRow): AbortResult =>
        validAbort({ uploadId: row.id, status: 'already_committed', result: JSON.parse(session.result?.toString('utf8') ?? 'null') as CommitResult });
      if (row.state === 'committed') return stored(row);
      if (row.state === 'open') {
        await tx.$executeRaw`UPDATE migration_uploads SET state = 'aborted', ended_at = ${this.clock.now()} WHERE id = ${row.id}::uuid`;
        await tx.$executeRaw`DELETE FROM migration_upload_chunks WHERE upload_id = ${row.id}::uuid`;
        return validAbort({ uploadId: row.id, status: 'aborted' });
      }
      const committed = await this.committedFor(tx, accountId, row.restore_id);
      return committed ? stored(committed) : validAbort({ uploadId: row.id, status: 'aborted' });
    }, SHORT));
    this.logger.info({ requestId, op: 'abort', outcome: result.status }, 'Migration upload');
    return result;
  }

  /** Returns the exact response bytes: new ones, stored in the same transaction, or a replay. */
  async commit(authorization: string | undefined, protocol: number, uploadId: string, requestId: string): Promise<Buffer> {
    const begun = performance.now();
    const progress: { started: boolean; accountId?: string } = { started: false };
    try {
      const outcome = await this.prisma.$transaction(async tx => {
        progress.started = true;
        const { accountId, installationId, account } = await this.authenticate(tx, authorization, protocol);
        progress.accountId = accountId;
        const row = await this.session(tx, accountId, uploadId);
        const now = this.clock.now();
        if (row.state === 'committed' && row.result) return { bytes: row.result, replay: true as const, mode: row.mode };
        if (row.state !== 'open') {
          const committed = await this.committedFor(tx, accountId, row.restore_id);
          if (committed?.result) return { bytes: committed.result, replay: true as const, mode: committed.mode };
          throw aborted();
        }
        if (row.expires_at <= now) throw aborted();
        const document = await this.assemble(tx, row);
        const sections = parseDocument(document);
        const deps: ModeDependencies = {
          tx, planner: this.planner, lastRevision: account.lastRevision, dataGeneration: account.dataGeneration,
          context: { accountId, deviceId: installationId, revision: account.lastRevision + 1n, now },
          chunkSize: this.config.migrationWriteChunk ?? MIGRATION_WRITE_CHUNK,
          checkAfterImages: this.config.syncCheckAfterImages === true,
          onDbFailure: failure => this.logger.error({ requestId, sqlState: failure.sqlState }, 'Migration row rejected by the database'),
          afterWrite: this.testHooks.afterWrite,
        };
        const mode: ModeOutcome = row.mode === 'initial'
          ? await commitInitial(deps, sections)
          : row.mode === 'merge' ? await commitMerge(deps, sections) : await commitReplace(deps, sections);
        const result: CommitResult = {
          uploadId: row.id, mode: row.mode, accountId, dataGeneration: mode.dataGeneration, revision: Number(mode.revision),
          ...(mode.rowRevisions && { rowRevisions: mode.rowRevisions }),
          conflicts: mode.conflicts as unknown as CommitResult['conflicts'],
        };
        // Serialize once; the stored bytes are the bytes sent and replayed.
        const bytes = Buffer.from(JSON.stringify(validCommit(result)), 'utf8');
        await tx.$executeRaw`UPDATE migration_uploads SET state = 'committed', result = ${bytes}, ended_at = ${now},
          commit_revision = ${mode.revision}, data_generation = ${mode.dataGeneration} WHERE id = ${row.id}::uuid`;
        await tx.$executeRaw`DELETE FROM migration_upload_chunks WHERE upload_id = ${row.id}::uuid`;
        const statuses: Record<string, number> = {};
        for (const entry of mode.conflicts) statuses[entry.result.status] = (statuses[entry.result.status] ?? 0) + 1;
        return { bytes, replay: false as const, mode: row.mode, rowsWritten: mode.rowsWritten, revision: Number(mode.revision), statuses };
      }, { maxWait: MAX_WAIT_MS, timeout: this.config.migrationCommitTimeoutMs });
      // After the commit, outside the lock: best effort, never for a replay (A14, C13).
      if (!outcome.replay && outcome.rowsWritten >= (this.config.migrationAnalyzeThreshold ?? ANALYZE_THRESHOLD)) await this.statistics.refresh(requestId);
      this.logger.info({
        requestId, op: 'commit', mode: outcome.mode, replay: outcome.replay,
        ...(!outcome.replay && { rowsWritten: outcome.rowsWritten, revision: outcome.revision, conflicts: outcome.statuses }),
        durationMs: Math.round(performance.now() - begun),
      }, 'Migration upload');
      return outcome.bytes;
    } catch (error) {
      const { started, accountId } = progress;
      if (isLockTimeout(error) || (isTransactionTimeout(error) && (!started || accountId === undefined))) {
        this.logger.warn({ requestId, op: 'commit', reason: 'busy' }, 'Migration commit waited too long for the account');
        throw busy('busy');
      }
      if (isTransactionTimeout(error) && accountId !== undefined) {
        const found = await this.followUp(accountId, uploadId);
        if (found === 'failed') throw busy('busy');
        if (found === undefined) {
          this.logger.warn({ requestId, op: 'commit', reason: 'timeout' }, 'Migration commit timed out; nothing was committed');
          throw busy('timeout');
        }
        this.logger.info({ requestId, op: 'commit', replay: true, timedOut: true }, 'Migration upload');
        return found;
      }
      throw error;
    }
  }

  /** After a P2028 timeout: waits for the account lock, then reads whether the session committed. */
  async followUp(accountId: string, uploadId: string): Promise<Buffer | undefined | 'failed'> {
    try {
      return await this.prisma.$transaction(async tx => {
        await limitLockWait(tx);
        if (!await lockAccount(tx, accountId)) return undefined;
        const [row] = await tx.$queryRaw<{ result: Buffer | null }[]>`
          SELECT result FROM migration_uploads WHERE id = ${uploadId}::uuid AND account_id = ${accountId}::uuid AND state = 'committed'`;
        return row?.result ? Buffer.from(row.result) : undefined;
      }, FOLLOW_UP);
    } catch {
      return 'failed';
    }
  }

  /** Joins the chunks and checks completeness, size and digest (plan §2.2); the session stays open. */
  private async assemble(tx: Tx, row: SessionRow): Promise<Buffer> {
    const chunks = await tx.$queryRaw<{ index: number; bytes: Buffer }[]>`
      SELECT index, bytes FROM migration_upload_chunks WHERE upload_id = ${row.id}::uuid ORDER BY index`;
    if (chunks.length !== row.chunk_count || chunks.some((chunk, position) => chunk.index !== position)) {
      throw new ProblemException('invalid', undefined, [{ field: 'chunks', code: 'incomplete' }]);
    }
    const document = Buffer.concat(chunks.map(chunk => Buffer.from(chunk.bytes)));
    if (BigInt(document.length) !== BigInt(row.total_bytes)) {
      throw new ProblemException('invalid', undefined, [{ field: 'totalBytes', code: 'mismatch' }]);
    }
    if (!createHash('sha256').update(document).digest().equals(row.sha256)) {
      throw new ProblemException('invalid', undefined, [{ field: 'sha256', code: 'mismatch' }]);
    }
    return document;
  }
}
