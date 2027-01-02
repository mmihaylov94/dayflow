import type { IncomingMessage, ServerResponse } from 'node:http';

import { Controller, Get, Headers, Post, Query, Req, Res } from '@nestjs/common';

import { requestBody } from '../auth/contract.js';
import { ProblemException } from '../common/problem.js';
import { requestIdOf } from '../common/request-id.js';
import { ChangesService } from './changes.service.js';
import { checkEnvelope, checkProtocol, parseChangesQuery, parseDataGeneration, parseSnapshotQuery } from './protocol.js';
import { PushService, type PushBody } from './push.service.js';
import { SnapshotService } from './snapshot.service.js';

const pushBody = requestBody('syncPush');

/** Sends a sync read's JSON body; a read is never cached. */
function sendJson(response: ServerResponse, body: unknown): void {
  const bytes = Buffer.from(JSON.stringify(body), 'utf8');
  response.statusCode = 200;
  response.setHeader('Cache-Control', 'no-store');
  response.setHeader('Content-Type', 'application/json; charset=utf-8');
  response.setHeader('Content-Length', bytes.length);
  response.end(bytes);
}

@Controller('sync')
export class SyncController {
  constructor(
    private readonly pushes: PushService,
    private readonly pulls: ChangesService,
    private readonly snapshots: SnapshotService,
  ) {}

  /**
   * Plan §2.1: the protocol header first (no database access), then the media
   * type, headers and envelope; operation content is judged per operation.
   * The response bytes are the stored ones, so a replay is byte-identical.
   */
  @Post('push')
  async push(
    @Req() request: IncomingMessage & { body?: unknown },
    @Res() response: ServerResponse,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('dayflow-data-generation') generation: string | undefined,
    @Headers('idempotency-key') idempotencyKey: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    const mediaType = request.headers['content-type']?.split(';', 1)[0]?.trim().toLowerCase();
    if (mediaType !== 'application/json') {
      throw new ProblemException('unsupported_media_type', 'The request body must be application/json.');
    }
    const dataGeneration = parseDataGeneration(generation);
    const body = pushBody.transform(request.body) as unknown as PushBody;
    checkEnvelope(body, idempotencyKey);
    const bytes = await this.pushes.push({ authorization, protocol: version, dataGeneration, body, requestId: requestIdOf(request) });
    response.statusCode = 200;
    response.setHeader('Cache-Control', 'no-store');
    response.setHeader('Content-Type', 'application/json; charset=utf-8');
    response.setHeader('Content-Length', bytes.length);
    response.end(bytes);
  }

  /**
   * V3-08 plan §3: the protocol header (no database access), the generation header, the query
   * parameters, then the read. Unknown query parameters and `Idempotency-Key` are ignored.
   */
  @Get('changes')
  async changes(
    @Req() request: IncomingMessage,
    @Res() response: ServerResponse,
    @Query() query: Record<string, unknown>,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('dayflow-data-generation') generation: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    const dataGeneration = parseDataGeneration(generation);
    const params = parseChangesQuery(query);
    sendJson(response, await this.pulls.changes({ authorization, protocol: version, dataGeneration, requestId: requestIdOf(request), ...params }));
  }

  /** As {@link changes}; the generation header is optional on the first page (choice 4, C7). */
  @Get('snapshot')
  async snapshot(
    @Req() request: IncomingMessage,
    @Res() response: ServerResponse,
    @Query() query: Record<string, unknown>,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('dayflow-data-generation') generation: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    const params = parseSnapshotQuery(query, generation);
    sendJson(response, await this.snapshots.snapshot({ authorization, protocol: version, requestId: requestIdOf(request), ...params, dataGeneration: params.dataGeneration }));
  }
}
