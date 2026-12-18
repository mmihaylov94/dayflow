// The CI target: a throw-away PostgreSQL 18 container (Testcontainers) with the same database and
// role names as the external server, so the identity, lock and drop guards run unchanged.
import { randomBytes } from 'node:crypto';

import { PostgreSqlContainer, type StartedPostgreSqlContainer } from '@testcontainers/postgresql';

import { createRedactor, type DatabaseTarget, requireMode, TEST_DATABASE, TEST_ROLE, validateTestUrl } from './database-target.js';
import { POSTGRES_IMAGE } from './postgres.js';

export interface ContainerTarget extends DatabaseTarget {
  readonly mode: 'container';
  readonly container: StartedPostgreSqlContainer;
}

/** Starts the container. Refuses to run unless DAYFLOW_INTEGRATION_MODE is "container". */
export async function startContainerTarget(env: NodeJS.ProcessEnv = process.env): Promise<ContainerTarget> {
  requireMode('container', env);
  const container = await new PostgreSqlContainer(POSTGRES_IMAGE)
    .withDatabase(TEST_DATABASE)
    .withUsername(TEST_ROLE)
    .withPassword(randomBytes(18).toString('hex'))
    .start();
  const url = container.getConnectionUri();
  validateTestUrl(url);
  return { mode: 'container', url, container, redact: createRedactor([url]), close: async () => void (await container.stop()) };
}

/** Hard check for the container-only production-layout tests (C13). */
export function requireContainerTarget(target: DatabaseTarget): asserts target is ContainerTarget {
  if (target.mode !== 'container' || !('container' in target)) {
    throw new Error('This test deploys into public and runs only against a throw-away container.');
  }
}
