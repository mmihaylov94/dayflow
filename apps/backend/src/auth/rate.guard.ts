import type { IncomingMessage } from 'node:http';

import { type CanActivate, type ExecutionContext, Inject, Injectable } from '@nestjs/common';
import ipaddr from 'ipaddr.js';

import { Clock } from '../common/clock.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { AccountController, AuthController } from './auth.controller.js';
import { clientAddress } from './client-address.js';
import { keyedDigest, MINUTE, takeAttempt } from './storage.js';

/** IPv4, including mapped addresses, or an IPv6 /64 irrespective of text representation. */
export function networkKey(address: string): string {
  return ipaddr.process(address).toByteArray().slice(0, 8).join('.');
}

@Injectable()
export class AuthRateGuard implements CanActivate {
  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    private readonly clock: Clock,
  ) {}

  async canActivate(context: ExecutionContext): Promise<boolean> {
    if (context.getClass() !== AuthController && context.getClass() !== AccountController) return true;
    const { socket, headers } = context.switchToHttp().getRequest<IncomingMessage>();
    // A forwarding header counts only from a configured proxy (TRUSTED_PROXY_ADDRESSES).
    const address = clientAddress(socket.remoteAddress, headers['x-forwarded-for'], this.config.trustedProxyAddresses);
    // The operation key is independent of URL spelling.
    const network = address ? networkKey(address) : 'unknown';
    const key = keyedDigest(this.config.authSecret, 'ip', context.getHandler().name, network);
    await this.prisma.$transaction(async (tx) => {
      await tx.$queryRaw`SELECT 1 FROM pg_advisory_xact_lock(30403, hashtext(${key}))`;
      const now = this.clock.now();
      await takeAttempt(tx, key, now, 120, MINUTE);
      // A concurrent request may just be refreshing another expired bucket.
      await tx.$executeRaw`DELETE FROM auth_limits WHERE key IN
        (SELECT key FROM auth_limits WHERE expires_at <= ${now} LIMIT 32 FOR UPDATE SKIP LOCKED)`;
    });
    return true;
  }
}
