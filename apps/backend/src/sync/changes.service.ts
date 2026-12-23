import { Inject, Injectable } from '@nestjs/common';
import type { Logger } from 'pino';

import { responseBody } from '../auth/contract.js';
import { LOGGER } from '../common/logger.js';
import type { operations } from '../generated/api.js';
import type { ChangesQuery } from './protocol.js';
import { type ReadRequest, SyncReads } from './read-context.js';
import { anyChangeAfter, changesBetween, pageEndRevision } from './rows.js';

export type ChangesResponse = operations['syncChanges']['responses'][200]['content']['application/json'];

// Checked against the contract here, as push does (choice 13); a mismatch is 500.
const validResponse = responseBody('syncChanges');

/**
 * `GET /v1/sync/changes` (V3-08 plan §2 "Pull query"). One read snapshot per page:
 * 1. `upTo` = the request's, or the account's `last_revision` on the first page;
 * 2. 409 when the cursor is below `pruned_through` or above `last_revision`, or `upTo` is above it;
 * 3. the page ends at the revision of its `limit`-th change, extended to that revision's end, or at
 *    `upTo` when nothing follows: a revision is never split and has no upper size;
 * 4. every row and tombstone in (cursor, end] at its latest revision; `lastRevision` on the final page.
 */
@Injectable()
export class ChangesService {
  constructor(
    private readonly reads: SyncReads,
    @Inject(LOGGER) private readonly logger: Logger,
  ) {}

  async changes(request: ReadRequest & ChangesQuery): Promise<ChangesResponse> {
    const begun = performance.now();
    const { cursor, limit } = request;
    const response = await this.reads.read(request, async ({ tx, accountId, account, reset }) => {
      const { lastRevision, prunedThrough } = account;
      if (cursor < prunedThrough || cursor > lastRevision) throw reset();
      if (request.upTo !== undefined && request.upTo > lastRevision) throw reset();
      const upTo = request.upTo ?? lastRevision;
      let end = upTo;
      let hasMore = false;
      if (cursor < upTo) {
        const cut = await pageEndRevision(tx, accountId, cursor, upTo, limit);
        if (cut !== undefined && cut < upTo && await anyChangeAfter(tx, accountId, cut, upTo)) {
          end = cut;
          hasMore = true;
        }
      }
      const changes = cursor < end ? await changesBetween(tx, accountId, cursor, end) : [];
      return validResponse({
        accountId, dataGeneration: account.dataGeneration, upTo: Number(upTo),
        changes: changes as ChangesResponse['changes'], nextCursor: Number(end), hasMore,
        ...(!hasMore && { lastRevision: Number(lastRevision) }),
      });
    });
    // Counts only: never an identifier or a value.
    this.logger.info({
      requestId: request.requestId, changes: response.changes.length, hasMore: response.hasMore,
      durationMs: Math.round(performance.now() - begun),
    }, 'Sync pull');
    return response;
  }
}
