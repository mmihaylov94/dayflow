import { createHash } from 'node:crypto';

import type { Prisma } from '../generated/prisma/client.js';

// Protocol §8 and plan §2.10. A record holds the exact response bytes, so a
// replay is byte-identical. A failed transaction stores nothing.

type Tx = Prisma.TransactionClient;
const DAY = 86_400_000;

/** Keys sorted recursively, no whitespace. Arrays keep their order. */
export function canonicalJson(value: unknown): string {
  if (Array.isArray(value)) return '[' + value.map(item => canonicalJson(item)).join(',') + ']';
  if (value !== null && typeof value === 'object') {
    const entries = Object.entries(value as Record<string, unknown>)
      .filter(([, item]) => item !== undefined)
      .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
    return '{' + entries.map(([key, item]) => JSON.stringify(key) + ':' + canonicalJson(item)).join(',') + '}';
  }
  return JSON.stringify(value) ?? 'null';
}

/** SHA-256 of the canonical JSON of the parsed body (32 bytes). */
export function requestHash(body: unknown): Buffer {
  return createHash('sha256').update(canonicalJson(body)).digest();
}

/** Older than the retention period; exactly at the boundary still replays. */
export function expired(createdAt: Date, now: Date, retentionDays: number): boolean {
  return now.getTime() - createdAt.getTime() > retentionDays * DAY;
}

export interface ProcessedBatch {
  requestHash: Buffer;
  response: Buffer;
  createdAt: Date;
  /** The account's data generation when the batch was processed (F002 §C fix 2). */
  dataGeneration: number;
}

export interface BatchKey {
  accountId: string;
  deviceId: string;
  batchId: string;
}

/** Read under the account lock, so a concurrent duplicate waits and then replays. */
export async function findProcessed(tx: Tx, key: BatchKey): Promise<ProcessedBatch | undefined> {
  const [row] = await tx.$queryRaw<{ request_hash: Uint8Array; response: Uint8Array; created_at: Date; data_generation: number }[]>`
    SELECT request_hash, response, created_at, data_generation FROM sync_processed_ops
    WHERE account_id = ${key.accountId}::uuid AND device_id = ${key.deviceId} AND batch_id = ${key.batchId}`;
  if (!row) return undefined;
  return {
    requestHash: Buffer.from(row.request_hash), response: Buffer.from(row.response), createdAt: row.created_at,
    dataGeneration: Number(row.data_generation),
  };
}

export interface ProcessedRecord extends BatchKey {
  requestHash: Buffer;
  revision: bigint | null;
  dataGeneration: number;
  response: Buffer;
  createdAt: Date;
}

/** Stores the exact response bytes in the batch's own transaction. */
export async function storeProcessed(tx: Tx, record: ProcessedRecord): Promise<void> {
  await tx.$executeRaw`
    INSERT INTO sync_processed_ops (account_id, device_id, batch_id, request_hash, revision, data_generation, response, created_at)
    VALUES (${record.accountId}::uuid, ${record.deviceId}, ${record.batchId}, ${record.requestHash}, ${record.revision},
      ${record.dataGeneration}, ${record.response}, ${record.createdAt})`;
}
