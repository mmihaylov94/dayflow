// External mode (local development): the shared suite against the dayflow_test database on the
// owner's PostgreSQL 18 server, from TEST_DATABASE_URL. Run with `pnpm run test:integration:external`.
import { resolveExternalTarget } from '../support/database-target.js';
import { BACKEND_ROOT } from '../support/app.js';
import { defineDatabaseSuite } from './suite.js';

defineDatabaseSuite('external PostgreSQL (dayflow_test)', async () => resolveExternalTarget(BACKEND_ROOT));
