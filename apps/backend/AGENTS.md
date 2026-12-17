# apps/backend agent guidance

Read the root [AGENTS.md](../../AGENTS.md) for product-wide rules, [docs/ARCHITECTURE.md](../../docs/ARCHITECTURE.md) (backend sections, P-57 to P-63) for the design, and [packages/contracts](../../packages/contracts/README.md) for the API contract. The local database stack and its commands are in [infrastructure/local/README.md](../../infrastructure/local/README.md).

## What is here

The single NestJS 12 deployable (P-57), ESM only, built with TypeScript 7 `tsc` (no Nest CLI, no SWC):

- `src/config`: environment variables validated with zod at startup; an invalid or missing value stops the process and names only the variable (`DATABASE_URL`, `HOST`, `PORT`, `LOG_LEVEL`, `READINESS_TIMEOUT_MS`; placeholders in `.env.example`).
- `src/common`: the RFC 9457 problem filter and code catalogue, request IDs (`X-Request-Id`), JSON logging (pino, pino-http) with redaction.
- `src/database`: one Prisma 7 client through `@prisma/adapter-pg`, created by a factory provider and injected with `@Inject(PRISMA_CLIENT)`.
- `src/health`: `GET /health/live` and `GET /health/ready` (`SELECT 1` within `READINESS_TIMEOUT_MS`, else 503 `not_ready`).
- `src/configure-app.ts`: the one setup function (logger, request IDs, `/v1` prefix, problem filter, shutdown hooks, the 404 fallback) used by `main.ts` and by every test that starts the app.
- `prisma/`: `schema.prisma`, forward-only SQL migrations and `migrations/checksums.txt`; `prisma.config.ts` reads `DATABASE_URL` from the environment and loads no file.

## Commands

Run `pnpm install --frozen-lockfile` at the repository root first (Kordrun `pnpm-install`); every script stops with "run pnpm-install first" when dependencies are missing. Run these in `apps/backend` (or with `pnpm --dir apps/backend run <script>`):

| Script | What it does |
| --- | --- |
| `generate` | `prisma generate` into `src/generated/prisma` (git-ignored). Needs no database. |
| `lint` | ESLint (typescript-eslint `recommended` and `strict`) over source, tests and scripts. |
| `typecheck` | `generate`, then `tsc --noEmit` over source, tests, scripts and `prisma.config.ts`. |
| `build` | `generate`, then `tsc -p tsconfig.build.json` into `dist/`. |
| `test` | `build`, then compiles the tests into `dist-test/` and runs the unit and contract tests with `node --test`. No database or Docker. |
| `test:integration` | Testcontainers PostgreSQL 18 (`test/support/postgres.ts`): migrations, fresh-versus-migrated schema, drift, row locks, readiness. **Needs Docker**; CI runs it in "Backend integration tests". |
| `db:migrate` | `prisma migrate deploy` with `node --env-file-if-exists=.env`: `DATABASE_URL` comes from the environment, else from `.env`. |
| `start` | `node --env-file-if-exists=.env dist/main.js` (run `build` first). |

## Conventions

- **ESM.** Relative imports end in `.js` (`./health.service.js`); `"type": "module"` and `module: nodenext`. Decorators use `experimentalDecorators` and `emitDecoratorMetadata`, so a class-typed constructor parameter is injected without `@Inject`; tokens (config, logger, Prisma client) need `@Inject(TOKEN)`, and a type-only import (`import type`) is enough for their parameter types.
- **Exact pins.** Every dependency has an exact version at least one day old (`minimumReleaseAge` in `pnpm-workspace.yaml`); a build script needs an `allowBuilds` decision there with a reason.
- **TypeScript side by side.** `@typescript/native` is TypeScript 7.0.2 and provides `tsc`; the name `typescript` is aliased to `@typescript/typescript6` (the TypeScript 6 API) because typescript-eslint 8 cannot load TypeScript 7, which ships no compiler API. The alias follows "Running Side-by-Side with TypeScript 6.0" in the TypeScript 7.0 announcement (https://devblogs.microsoft.com/typescript/announcing-typescript-7-0/#running-side-by-side-with-typescript-6.0). Do not add another tool that needs the compiler API without saying so; replace the alias when typescript-eslint supports TypeScript 7.
- **Routes.** Every API route is under `/v1`. Only the two probes are excluded (`UNPREFIXED_ROUTES`), because they are infrastructure endpoints. Every route must be documented in `packages/contracts/openapi/openapi.yaml`; the contract tests fail otherwise. Change the contract first.
- **Generated types (P-56).** Deferred to V3-04: generators such as openapi-typescript need the TypeScript 6 compiler API and another `@redocly/openapi-core` major. Until then the contract tests are the guard against divergence, and request validation from the document starts with the first operation that takes input.
- **Problems.** Throw `ProblemException(code, detail?, errors?)`; the status comes from `src/common/problem-codes.ts`. Codes are part of the contract: never reuse or repurpose one, add new ones to the catalogue and the contract's `Problem` description. `type` stays `about:blank` and `title` the status phrase. An unexpected error is answered as `internal` with a fixed detail and logged with its request ID.
- **Logging and redaction (AC-BE4).** Log through pino (the `LOGGER` token or `req.log`). Never log request or response bodies, the configuration or `DATABASE_URL`. The access log writes only the request headers in `LOGGED_REQUEST_HEADERS` (an allow-list: `host`, `user-agent`, `content-type`, `content-length`, `accept`, `x-request-id`), redacts the response `set-cookie` header, and strips query strings. The logger redacts the keys in `REDACTED_KEYS` at the top level and one level deep, and masks e-mail addresses and PostgreSQL URL credentials in every line. Add a key to `REDACTED_KEYS` rather than relying on masking. Redacting `code` (e-mail verification and OAuth codes) also hides `err.code` of logged errors, such as `ECONNREFUSED` or a Prisma `P1001`; this is deliberate, because a secret code must never be logged, so log the error `name` or a mapped reason instead when the code matters for diagnosis.
- **Forward-only migrations.** Never edit, rename or delete a committed migration; never run `prisma migrate dev` or `prisma migrate reset` against a shared database. To add a migration: change `schema.prisma`; create `prisma/migrations/<UTC yyyymmddhhmmss>_<name>/migration.sql`, for example from `prisma migrate diff --from-migrations prisma/migrations --to-schema prisma/schema.prisma --script` (needs a shadow database) or by hand; follow expand and contract; then append `<sha256>  <directory>` to `prisma/migrations/checksums.txt` (the unit test prints the line to add). Migration files keep LF line endings (`.gitattributes`). A clone checked out with CRLF before `apps/backend/.gitattributes` existed fails the checksum test; with no uncommitted migration, re-check out the migrations from the repository root: `rm -rf apps/backend/prisma/migrations && git checkout -- apps/backend/prisma/migrations`.
- **Boundaries.** This application holds the PostgreSQL drivers and credentials (D-161). Never write another application's path or package name in this directory; `pnpm run boundaries:check` at the root enforces it.
- **Tests.** `node:test` on compiled tests. Start the app with `test/support/app.ts` (`startApp`, which calls `configureApp`). Test-only controllers live in `test/support/test-only.module.ts`, never in `AppModule`. Route discovery (`test/support/routes.ts`, used by the route-table and contract tests) reads only each controller's own prototype methods and the global prefix rules; it ignores inherited handler methods and `RouterModule` path prefixes, so V3-04 must extend it before using either. Integration tests need Docker and run commands such as `pg_dump` inside the container, never on the host.
