import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { responseBody } from '../auth/contract.js';
import { LOGGER } from '../common/logger.js';
import type { operations } from '../generated/api.js';
import type { SnapshotQuery } from './protocol.js';
import { type ReadRequest, SyncReads } from './read-context.js';
import { type KeyEntry, keysAfter, keyToken, liveRows, SNAPSHOT_ORDER, tombstoneOf } from './rows.js';
import { entityRank, type SyncRow } from './wire.js';

export type SnapshotResponse = operations['syncSnapshot']['responses'][200]['content']['application/json'];

const validResponse = responseBody('syncSnapshot');

/**
 * `GET /v1/sync/snapshot` (V3-08 plan §2 "Snapshot query", rev 2 C2). One read snapshot per page.
 * Keys are (entity in ENTITY_ORDER, ID in byte order) after `after`; a page takes at most `limit`
 * keys, live rows and tombstones counted together, one entry per key. `hasMore` means a key exists
 * after the last returned one: the probe looks in the rest of the current entity, then in each
 * later entity. Snapshot plus a catch-up pull from `startRevision`, folded by the highest revision
 * per key, gives the current state: a key that changed after `startRevision` comes with the pull,
 * any other key's state when its page was read is its state at `startRevision`.
 */
@Injectable()
export class SnapshotService {
  constructor(
    private readonly reads: SyncReads,
    @Inject(LOGGER) private readonly logger: Logger,
  ) {}

  async snapshot(request: ReadRequest & SnapshotQuery): Promise<SnapshotResponse> {
    const begun = performance.now();
    const { after, limit } = request;
    const response = await this.reads.read(request, async ({ tx, accountId, account }) => {
      const keys: KeyEntry[] = [];
      const start = after === undefined ? 0 : entityRank(after.entity);
      let hasMore = false;
      for (const [rank, entity] of SNAPSHOT_ORDER.entries()) {
        if (rank < start) continue;
        keys.push(...await keysAfter(tx, accountId, entity, rank === start ? after?.id : undefined, limit - keys.length));
        const last = keys[keys.length - 1];
        if (keys.length < limit || !last) continue;
        // The page is full: is there any key after the last one, in this entity or a later one?
        hasMore = (await keysAfter(tx, accountId, entity, last.id, 1)).length > 0;
        for (const later of SNAPSHOT_ORDER.slice(rank + 1)) {
          if (hasMore) break;
          hasMore = (await keysAfter(tx, accountId, later, undefined, 1)).length > 0;
        }
        break;
      }
      const live = new Map<string, Map<string, SyncRow>>();
      for (const entity of SNAPSHOT_ORDER) {
        const ids = keys.filter(key => key.entity === entity && !key.deleted).map(key => key.id);
        if (ids.length) live.set(entity, await liveRows(tx, accountId, entity, ids));
      }
      const rows: SyncRow[] = [];
      const tombstones: SyncRow[] = [];
      for (const key of keys) {
        if (key.deleted) tombstones.push(tombstoneOf(key));
        else {
          // Read in the same snapshot as the key, so it exists.
          const row = live.get(key.entity)?.get(key.id);
          if (!row) throw new Error('A snapshot key has no row.');
          rows.push(row);
        }
      }
      const last = keys[keys.length - 1];
      return validResponse({
        accountId, dataGeneration: account.dataGeneration,
        ...(after === undefined && { startRevision: Number(account.lastRevision) }),
        rows: rows as SnapshotResponse['rows'], tombstones: tombstones as SnapshotResponse['tombstones'],
        ...(hasMore && last && { next: keyToken(last.entity, last.id) }),
        hasMore,
      });
    });
    // Counts only: never an identifier or a value.
    this.logger.info({
      requestId: request.requestId, rows: response.rows.length, tombstones: response.tombstones.length,
      hasMore: response.hasMore, durationMs: Math.round(performance.now() - begun),
    }, 'Sync snapshot');
    return response;
  }
}
