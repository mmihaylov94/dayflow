// Container mode (CI): the shared suite against a throw-away PostgreSQL 18 container started by
// Testcontainers. Run with `pnpm run test:integration:container`; needs Docker.
import { startContainerTarget } from '../support/container-target.js';
import { defineDatabaseSuite } from './suite.js';

defineDatabaseSuite('Testcontainers PostgreSQL (dayflow_test)', () => startContainerTarget());
