import { PrismaPg } from '@prisma/adapter-pg';

import type { AppConfig } from '../config/config.js';
import { PrismaClient } from '../generated/prisma/client.js';

/**
 * Injection token for the shared {@link PrismaClient}. The generated client is not a class
 * declaration, so it is injected with `@Inject(PRISMA_CLIENT)` rather than by type.
 */
export const PRISMA_CLIENT = Symbol('PrismaClient');

/**
 * Builds the client through the PostgreSQL driver adapter (P-58). It connects lazily, so the
 * application starts without a database and readiness reports the outage.
 */
export function createPrismaClient(config: Pick<AppConfig, 'databaseUrl' | 'readinessTimeoutMs'>): PrismaClient {
  const adapter = new PrismaPg({
    connectionString: config.databaseUrl,
    connectionTimeoutMillis: config.readinessTimeoutMs,
  });
  return new PrismaClient({ adapter });
}
