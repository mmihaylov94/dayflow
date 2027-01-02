import type { IncomingMessage, ServerResponse } from 'node:http';

import { Controller, Headers, Param, Post, Put, Req, Res } from '@nestjs/common';

import { requestBody } from '../auth/contract.js';
import { ProblemException } from '../common/problem.js';
import { requestIdOf } from '../common/request-id.js';
import { checkProtocol } from '../sync/protocol.js';
import { MigrationUploads, type OpenRequest } from './upload.service.js';

const openBody = requestBody('migrationOpenUpload');

function send(response: ServerResponse, status: number, body: Buffer | unknown): void {
  const bytes = Buffer.isBuffer(body) ? body : Buffer.from(JSON.stringify(body), 'utf8');
  response.statusCode = status;
  response.setHeader('Cache-Control', 'no-store');
  response.setHeader('Content-Type', 'application/json; charset=utf-8');
  response.setHeader('Content-Length', bytes.length);
  response.end(bytes);
}

function mediaType(request: IncomingMessage): string | undefined {
  return request.headers['content-type']?.split(';', 1)[0]?.trim().toLowerCase();
}

/**
 * V3-09 plan §2.1: the protocol header first (no database access), then the media type and the
 * request; `Dayflow-Data-Generation` is not read. Commit answers the stored bytes on a replay.
 */
@Controller('migration/uploads')
export class MigrationController {
  constructor(private readonly uploads: MigrationUploads) {}

  @Post()
  async open(
    @Req() request: IncomingMessage & { body?: unknown },
    @Res() response: ServerResponse,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    if (mediaType(request) !== 'application/json') {
      throw new ProblemException('unsupported_media_type', 'The request body must be application/json.');
    }
    const body = openBody.transform(request.body) as OpenRequest;
    const outcome = await this.uploads.open(authorization, version, body, requestIdOf(request));
    send(response, outcome.status, outcome.body);
  }

  @Put(':uploadId/chunks/:index')
  async chunk(
    @Req() request: IncomingMessage & { body?: unknown },
    @Res() response: ServerResponse,
    @Param('uploadId') uploadId: string,
    @Param('index') index: string,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    if (mediaType(request) !== 'application/octet-stream' || !Buffer.isBuffer(request.body)) {
      throw new ProblemException('unsupported_media_type', 'The request body must be application/octet-stream.');
    }
    if (!/^(0|[1-9][0-9]{0,8})$/.test(index)) throw new ProblemException('invalid', undefined, [{ field: 'index', code: 'invalid_format' }]);
    send(response, 200, await this.uploads.putChunk(authorization, version, uploadId, Number(index), request.body, requestIdOf(request)));
  }

  @Post(':uploadId/commit')
  async commit(
    @Req() request: IncomingMessage,
    @Res() response: ServerResponse,
    @Param('uploadId') uploadId: string,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    send(response, 200, await this.uploads.commit(authorization, version, uploadId, requestIdOf(request)));
  }

  @Post(':uploadId/abort')
  async abort(
    @Req() request: IncomingMessage,
    @Res() response: ServerResponse,
    @Param('uploadId') uploadId: string,
    @Headers('dayflow-sync-protocol') protocol: string | undefined,
    @Headers('authorization') authorization: string | undefined,
  ): Promise<void> {
    const version = checkProtocol(protocol);
    send(response, 200, await this.uploads.abort(authorization, version, uploadId, requestIdOf(request)));
  }
}
