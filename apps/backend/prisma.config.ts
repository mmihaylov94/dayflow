// Prisma CLI configuration. It loads no file: `pnpm run db:migrate` starts the CLI with
// `node --env-file-if-exists=.env`, so DATABASE_URL comes from the environment or apps/backend/.env.
// `prisma generate` needs no database, so an unset DATABASE_URL is allowed here.
import { defineConfig } from 'prisma/config';

export default defineConfig({
  schema: 'prisma/schema.prisma',
  migrations: {
    path: 'prisma/migrations',
  },
  datasource: {
    url: process.env['DATABASE_URL'],
  },
});
