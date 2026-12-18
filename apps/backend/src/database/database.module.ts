import { Global, Inject, Module, type OnApplicationShutdown } from '@nestjs/common';

import { APP_CONFIG } from '../config/config.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import { createPrismaClient, PRISMA_CLIENT } from './prisma.js';

/** Owns the one Prisma client and closes its pool when the application shuts down. */
@Global()
@Module({
  providers: [{ provide: PRISMA_CLIENT, useFactory: createPrismaClient, inject: [APP_CONFIG] }],
  exports: [PRISMA_CLIENT],
})
export class DatabaseModule implements OnApplicationShutdown {
  constructor(@Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient) {}

  async onApplicationShutdown(): Promise<void> {
    await this.prisma.$disconnect();
  }
}
