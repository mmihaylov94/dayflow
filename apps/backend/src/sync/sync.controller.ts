import type { IncomingMessage, ServerResponse } from 'node:http';

import { Controller, Headers, Post, Req, Res } from '@nestjs/common';

import { requestBody } from '../auth/contract.js';
import { ProblemException } from '../common/problem.js';
import { requestIdOf } from '../common/request-id.js';
import { checkEnvelope, checkProtocol, parseDataGeneration } from './protocol.js';
import { PushService, type PushBody } from './push.service.js';

const pushBody = requestBody('syncPush');

@Controller('sync')
export class SyncController {
  constructor(private readonly pushes: PushService) {}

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
    checkProtocol(protocol);
    const mediaType = request.headers['content-type']?.split(';', 1)[0]?.trim().toLowerCase();
    if (mediaType !== 'application/json') {
      throw new ProblemException('unsupported_media_type', 'The request body must be application/json.');
    }
    const dataGeneration = parseDataGeneration(generation);
    const body = pushBody.transform(request.body) as unknown as PushBody;
    checkEnvelope(body, idempotencyKey);
    const bytes = await this.pushes.push({ authorization, dataGeneration, body, requestId: requestIdOf(request) });
    response.statusCode = 200;
    response.setHeader('Cache-Control', 'no-store');
    response.setHeader('Content-Type', 'application/json; charset=utf-8');
    response.setHeader('Content-Length', bytes.length);
    response.end(bytes);
  }
}
