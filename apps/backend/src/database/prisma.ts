import { PrismaPg } from '@prisma/adapter-pg';

import type { AppConfig } from '../config/config.js';
import { PrismaClient } from '../generated/prisma/client.js';

/**
 * Injection token for the shared {@link PrismaClient}. The generated client is not a class
 * declaration, so it is injected with `@Inject(PRISMA_CLIENT)` rather than by type.
 */
export const PRISMA_CLIENT = Symbol('PrismaClient');

/** How long a new pool connection may take before the attempt fails. */
export const CONNECTION_TIMEOUT_MS = 2000;

/**
 * Builds the client through the PostgreSQL driver adapter (P-58). It connects lazily, so the
 * application starts without a database and readiness reports the outage.
 */
export function createPrismaClient(config: AppConfig): PrismaClient {
  const adapter = new PrismaPg({
    connectionString: config.databaseUrl,
    connectionTimeoutMillis: CONNECTION_TIMEOUT_MS,
  });
  return new PrismaClient({ adapter });
}
