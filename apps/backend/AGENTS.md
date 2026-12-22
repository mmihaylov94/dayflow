# apps/backend agent guidance

Read the root [AGENTS.md](../../AGENTS.md) for product-wide rules, [docs/ARCHITECTURE.md](../../docs/ARCHITECTURE.md) (backend sections, P-57 to P-63) for the design, and [packages/contracts](../../packages/contracts/README.md) for the API contract. Local development uses the owner's external PostgreSQL 18 server, without Docker (P-62 as revised in V3-03 F001): see [Databases](#databases) below, which is the only home of the development-database procedure. The optional Compose stack, used by CI, is in [infrastructure/local/README.md](../../infrastructure/local/README.md).

## What is here

The single NestJS 12 deployable (P-57), ESM only, built with TypeScript 7 `tsc` (no Nest CLI, no SWC):

- `src/auth` owns registration, Google verification, linking, account reads, device sessions, password recovery, deletion and limits. See [OAuth configuration and purge](../../docs/GOOGLE_SETUP.md). Keep Google proofs purpose-bound and use the same canonical email lock across providers. Preserve the shared verification budget and [Google attempt binding](../../docs/AUTHENTICATION.md#third-party-mailbox-proof). Never log handles or claims. Read [AUTHENTICATION](../../docs/AUTHENTICATION.md). Inject the scoped Prisma client for HTTP integration tests. Never use public for an external test.
- `src/mail` dispatches after commit. Never log SMTP errors, recipients, bodies or credentials. Override MailService and Clock in tests.
- `src/config`: environment variables validated with zod at startup; an invalid or missing value stops the process and names only the variable (`DATABASE_URL`, `HOST`, `PORT`, `LOG_LEVEL`, `READINESS_TIMEOUT_MS`, `SYNC_RETENTION_DAYS`, `SYNC_TRANSACTION_TIMEOUT_MS`, `SYNC_MAX_BATCH_WORK`; placeholders in `.env.example`). `SYNC_TRANSACTION_TIMEOUT_MS` (1000 to 60000, default 60000; the cap is the 60 s basis of the measured limits) is the push transaction's timeout and `SYNC_MAX_BATCH_WORK` (1 to 999999999, default 40,000) its work budget ([push limits](../../docs/SYNC_PROTOCOL.md#push-limits-and-recovery)); never raise the timeout to make a batch fit. `syncCheckAfterImages` is test-only and never read from the environment.
- `src/common`: the RFC 9457 problem filter and code catalogue, request IDs (`X-Request-Id`), JSON logging (pino, pino-http) with redaction.
- `src/database`: one Prisma 7 client through `@prisma/adapter-pg`, created by a factory provider and injected with `@Inject(PRISMA_CLIENT)`.
- `src/planner` owns the [planner domain](../../docs/DATA_MODEL.md#backend-planner-v3-06). Use the trusted account context and validate whole resulting groups. Keep historical links account-local and preserve untouched legacy values. No controller is exposed. `generate` also builds planner constants from the contracts catalog. `test` runs the JSON vectors and both integration modes exercise the same ordering on PostgreSQL. `Planner.apply` allocates its own revision under the account lock; inside sync use `applyIn` with the caller's transaction, lock and revision.
- `src/sync` owns `POST /v1/sync/push` (V3-07, [as implemented](../../docs/SYNC_PROTOCOL.md#push-as-implemented-v3-07)): `protocol.ts` (headers and envelope limits), `merge.ts` (three-way merge by unit from the catalog), `wire.ts` (wire names and value formats), `operations.ts` (per-operation and group evaluation), `idempotency.ts` (canonical hash and expiry) and `push.service.ts` (the batch transaction). Take `lockAccount` (`src/database/account-lock.ts`) as the last lock of any flow that writes planner rows or changes an account, run each operation or group in `withSavepoint` (`src/database/savepoint.ts`), and never log planner values: the sync keys are in `REDACTED_KEYS`. Pull, snapshot and retention belong to V3-08.
- `src/health`: `GET /health/live` and `GET /health/ready` (`SELECT 1` within `READINESS_TIMEOUT_MS`, else 503 `not_ready`).
- `src/configure-app.ts`: the one setup function (logger, request IDs, `/v1` prefix, problem filter, shutdown hooks, the 404 fallback) used by `main.ts` and by every test that starts the app.
- `prisma/`: `schema.prisma`, forward-only SQL migrations and `migrations/checksums.txt`; `prisma.config.ts` reads `DATABASE_URL` from the environment and loads no file.

## Commands

Run `pnpm install --frozen-lockfile` at the repository root first (Kordrun `pnpm-install`); scripts using the preflight stop with "run pnpm-install first" when dependencies are missing. Run these in `apps/backend` (or with `pnpm --dir apps/backend run <script>`):

| Script | What it does |
| --- | --- |
| `generate` | Generate contract types and schemas, then `prisma generate` into `src/generated/prisma` (git-ignored). Needs no database. |
| `lint` | ESLint (typescript-eslint `recommended` and `strict`) over source, tests and scripts. |
| `typecheck` | `generate`, then `tsc --noEmit` over source, tests, scripts and `prisma.config.ts`. |
| `build` | `generate`, then `tsc -p tsconfig.build.json` into `dist/`. |
| `test` | `build`, then compiles the tests into `dist-test/` and runs the unit and contract tests with `node --test`. No database or Docker. |
| `test:integration:external` | `node scripts/integration.ts external`: the integration suite against the `dayflow_test` database on the external server (`TEST_DATABASE_URL`). No Docker. Kordrun `backend-test-integration`. |
| `test:integration:container` | `node scripts/integration.ts container`: the same suite plus the production-layout tests (`container-public.test.ts`) and the cleanup-guard scenarios (`container-safety.test.ts`) against a Testcontainers PostgreSQL 18 (`test/support/postgres.ts`). **Needs Docker**; CI runs it in "Backend integration tests". |
| `bench:sync` | `node scripts/integration.ts external --suite bench`: the sync push benchmark (`test/benchmark/sync-push.bench.ts`), external mode only, against `dayflow_test` with the integration safeguards; see [Sync push benchmark](#sync-push-benchmark). Takes the shared integration lock; never run it beside another integration run. |
| `db:migrate` | `prisma migrate deploy` with `node --env-file-if-exists=.env`: `DATABASE_URL` comes from the environment, else from `.env`. |
| `db:status` | `prisma migrate status`, with `DATABASE_URL` as for `db:migrate`. |
| `db:check` | `prisma migrate diff --from-config-datasource --to-schema prisma/schema.prisma --exit-code`: exit 0 when the database matches `schema.prisma`, 2 on drift. No shadow database. |
| `purge` | After building, permanently delete accounts past grace. Use only as authorized maintenance. Never run for development migration acceptance. |
| `mail:probe` | Send a synthetic lock notice only to the loopback Mailpit listener on port 1025 after building. |
| `start` | `node --env-file-if-exists=.env dist/main.js` (run `build` first). |

## Conventions

- **ESM.** Relative imports end in `.js` (`./health.service.js`); `"type": "module"` and `module: nodenext`. Decorators use `experimentalDecorators` and `emitDecoratorMetadata`, so a class-typed constructor parameter is injected without `@Inject`; tokens (config, logger, Prisma client) need `@Inject(TOKEN)`, and a type-only import (`import type`) is enough for their parameter types.
- **Exact pins.** Every dependency has an exact version at least one day old (`minimumReleaseAge` in `pnpm-workspace.yaml`); a build script needs an `allowBuilds` decision there with a reason. `pg` and `@types/pg` (8.23.1) are devDependencies for the integration harness's dedicated lock and catalog connections; they are the versions `@prisma/adapter-pg` already resolves, so the dependency graph did not grow. Keep them equal to what the adapter resolves.
- **TypeScript side by side.** `@typescript/native` is TypeScript 7.0.2 and provides `tsc`; the name `typescript` is aliased to `@typescript/typescript6` (the TypeScript 6 API) because typescript-eslint 8 cannot load TypeScript 7, which ships no compiler API. The alias follows "Running Side-by-Side with TypeScript 6.0" in the TypeScript 7.0 announcement (https://devblogs.microsoft.com/typescript/announcing-typescript-7-0/#running-side-by-side-with-typescript-6.0). Do not add another tool that needs the compiler API without saying so; replace the alias when typescript-eslint supports TypeScript 7.
- **Routes.** Every API route is under `/v1`. Only the two probes are excluded (`UNPREFIXED_ROUTES`), because they are infrastructure endpoints. Every route must be documented in `packages/contracts/openapi/openapi.yaml`; the contract tests fail otherwise. Change the contract first.
- **Generated types (P-56).** `pnpm run generate` runs `scripts/generate-contract.ts` and Prisma. The former uses openapi-typescript and the bundled OpenAPI document for types and Ajv validation schemas in ignored `src/generated`. Change the contract first. Keep generated output out of Git.
- **Problems.** Throw `ProblemException(code, detail?, errors?)`; the status comes from `src/common/problem-codes.ts`. Codes are part of the contract: never reuse or repurpose one, add new ones to the catalogue and the contract's `Problem` description. `type` stays `about:blank` and `title` the status phrase. An unexpected error is answered as `internal` with a fixed detail and logged with its request ID.
- **Logging and redaction (AC-BE4).** Log through pino (the `LOGGER` token or `req.log`). Never log request or response bodies, the configuration or `DATABASE_URL`. The access log writes only the request headers in `LOGGED_REQUEST_HEADERS` (an allow-list: `host`, `user-agent`, `content-type`, `content-length`, `accept`, `x-request-id`), redacts the response `set-cookie` header, and strips query strings. The logger redacts the keys in `REDACTED_KEYS` at the top level and one level deep, and masks e-mail addresses and PostgreSQL URL credentials in every line. Add a key to `REDACTED_KEYS` rather than relying on masking. Redacting `code` (e-mail verification and OAuth codes) also hides `err.code` of logged errors, such as `ECONNREFUSED` or a Prisma `P1001`; this is deliberate, because a secret code must never be logged, so log the error `name` or a mapped reason instead when the code matters for diagnosis.
- **Forward-only migrations.** Never edit, rename or delete a committed migration; never run `prisma migrate dev` or `prisma migrate reset` against a shared database. To add a migration: change `schema.prisma`; create `prisma/migrations/<UTC yyyymmddhhmmss>_<name>/migration.sql`, for example from `prisma migrate diff --from-migrations prisma/migrations --to-schema prisma/schema.prisma --script` (needs a shadow database) or by hand; follow expand and contract; then append `<sha256>  <directory>` to `prisma/migrations/checksums.txt` (the unit test prints the line to add). Migration files keep LF line endings (`.gitattributes`). A clone checked out with CRLF before `apps/backend/.gitattributes` existed fails the checksum test; with no uncommitted migration, re-check out the migrations from the repository root: `rm -rf apps/backend/prisma/migrations && git checkout -- apps/backend/prisma/migrations`.
- **Boundaries.** This application holds the PostgreSQL drivers and credentials (D-161). Never write another application's path or package name in this directory; `pnpm run boundaries:check` at the root enforces it.
- **Tests.** `node:test` on compiled tests. Start the app with `test/support/app.ts` (`startApp`, which calls `configureApp`). Test-only controllers live in `test/support/test-only.module.ts`, never in `AppModule`. Route discovery (`test/support/routes.ts`, used by the route-table and contract tests) reads only each controller's own prototype methods and the global prefix rules; it ignores inherited handler methods and `RouterModule` path prefixes, so V3-04 must extend it before using either. Integration tests go into the shared suite (`test/integration/suite.ts`), so both modes run them; see [Integration tests](#integration-tests).

## Integration tests

Two explicit modes run one suite, `defineDatabaseSuite` in `test/integration/suite.ts`. The mode is chosen by the command, never detected:

- **External** (`pnpm run test:integration:external`, entry `external.test.ts`): the owner's PostgreSQL 18 server, database and role `dayflow_test`. This is the local command and the Kordrun `backend-test-integration` command.
- **Container** (`pnpm run test:integration:container`, entries `container.test.ts`, `container-public.test.ts` and `container-safety.test.ts`): a throw-away Testcontainers PostgreSQL 18 with the same database and role names. CI only; it needs Docker. `container-public.test.ts` deploys into `public` and keeps the database-level `pg_dump` comparison (a separate `CREATE DATABASE`, `pg_dump` inside the container); it refuses any target that is not a container. `container-safety.test.ts` holds the cleanup guards' negative scenarios with foreign objects.

`scripts/integration.ts` generates the client, compiles the tests and runs exactly that mode's entry files with `node --test --test-concurrency=1` and `DAYFLOW_INTEGRATION_MODE=<mode>`. Every entry point, and `dropTestSchema`, refuses to run when that variable does not match. **Test-only:** the runner's `--skip-build` flag (reuse `dist-test`) and the variable `DAYFLOW_INTEGRATION_CHECKOUT` (read the `.env` files of another checkout) exist for the runner's own unit test, which points them at a temporary directory; do not use them in normal runs.

**Configuration.** `TEST_DATABASE_URL` is read from, in order: the environment; this checkout's `apps/backend/.env`; the main worktree's `apps/backend/.env` (`<parent of git rev-parse --git-common-dir>/apps/backend/.env`). From the main worktree only `TEST_DATABASE_URL` is used, plus the host, port, database and user of `DATABASE_URL` for the separation checks (its password is discarded), so a Kordrun worktree created with `git worktree add` needs no setup and never gets a usable `DATABASE_URL`. `DATABASE_URL` is never a fallback. Nothing is ever skipped: a missing or unsafe configuration, or an unreachable server, fails the run with a non-zero exit, so `backend-test-integration` fails when the machine is away from the owner's network.

**Safety guards** (`test/support/database-target.ts`, unit-tested in `test/unit/database-target.test.ts` without a database):

- URL rules before connecting: `postgres:`/`postgresql:`, database exactly `dayflow_test`, user exactly `dayflow_test`, never `dayflow`; query parameters only `sslmode`, `sslrootcert`, `uselibpqcompat`, `connect_timeout`, `application_name` (`schema`, `options`, `host`, `dbname` and anything else are refused); a host and a password (when there is one) of at least 3 characters, because the redactor does not replace shorter values.
- Rejected when any `DATABASE_URL` seen is identical, names the same host, port and database, or uses the test database or role.
- SQL identity before anything is created: `current_database()`, `current_user` and `session_user` are `dayflow_test`, and `server_version_num` is 18.x.
- A cross-checkout session advisory lock (key `7311046538271117`, never Prisma's `72707369`) on a dedicated `pg.Client`. A busy lock is waited for up to 15 minutes (`DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS` changes it); the message names the lock, never the server. Before every schema drop and before and after every Prisma CLI step the harness checks in `pg_locks` that its own backend still holds the lock, and fails closed when it does not (the multirange test's unlink of its own fixture, `DROP TABLE`/`DROP TYPE IF EXISTS` without CASCADE in this run's schema, relies on the lock check at the start of that test); an `error` or `end` event on the held lock connection aborts the run (a lock-wait timeout is not reported as a lost lock). Residual window: if the lock is lost while a Prisma CLI child process runs, that one command still finishes against this run's schema in dayflow_test (which another run may meanwhile drop as a leftover) before the loss is noticed; the run then fails and drops nothing more. In external mode the Prisma CLI URL must carry exactly one query parameter whose decoded name, in any letter case, is `schema` (so `sch%65ma`, `Schema` or a repeated `schema`, even with the same value, is refused); it must be named exactly `schema` and name a run schema, and every other parameter must be on the `TEST_DATABASE_URL` allow-list. The check runs before the lock check and before the CLI starts. Container mode keeps deploying into `public` of its throw-away database.
- **One naming convention**, `RUN_SCHEMA_PATTERN` = `^dft_[a-z0-9]{12}_(m|f|x[0-9]{1,2})$`, for creating, validating, dropping and recovering schemas. Each run works in `dft_<12 characters>_m` (migrated, `prisma migrate deploy` with `?schema=`), `_f` (fresh, `prisma db push`, which neither runs `generate` nor touches `src/generated`) and `_x<n>` scratch schemas (drift mutations and the guard tests). Any other name, including other `dft_` names such as `dft_backup`, is never dropped.
- `dropTestSchema` is the only schema drop and the only cleanup; tests change only their own run schemas. It needs the mode, the verified identity, a run-schema name (never `public`, `information_schema` or `pg_*`) and the lock. In one transaction it checks the lock again and that `dayflow_test` owns the schema, builds `DROP SCHEMA … CASCADE` with `format('%I')`, and runs a **dependency check** before the DROP. Over `pg_depend` it collects everything that depends on the schema or on an object already collected (every dependency type), plus the internal or extension owner (`deptype` `i` or `e`) of every collected object, because CASCADE drops such an owner too (for example a multirange in the schema that belongs to a range type in another schema). Partition dependencies (`P`, `S`) are not followed upwards. Each object is resolved with `pg_identify_object`. An object is inside when `pg_identify_object` names the schema; objects it reports without a schema (defaults, triggers, policies, rules) and constraints belong to the schema of their table or type, found by OID. The TOAST table and its index of a table in the schema are found through `pg_class.reltoastrelid`, never by name. Anything else, such as a view, a column or a default in another schema, an owner in another schema, or an object without a schema (a cast, an extension), makes the drop fail closed: the transaction rolls back, nothing is dropped, and the error names the schema and lists the outside objects that depend on it (or on its objects) or own one of its objects (up to 20, with a count): "The run stops and drops nothing. Remove or move these objects by hand, then rerun." The check over-approximates what CASCADE would remove (it lists whole objects, and every dependency type), so it fails closed rather than open. Residual window: the transaction gives all-or-nothing rollback, not one catalog snapshot, so a dependency added by another session (a superuser, or `dayflow_test` itself) between the check and the DROP is not seen. A future migration with `CREATE EXTENSION` puts an extension (no schema, so outside) into the closure and makes every run-schema cleanup fail closed; that needs a decision when it happens.
- **Recovery.** Under the lock, before a run creates its schemas, it drops leftover run schemas of interrupted runs that `dayflow_test` owns, in repeated passes, so that a leftover blocked by another leftover is dropped once that one is gone; one that stays blocked fails the run with the diagnostic above. Other `dft_` schemas are left untouched and named in one stderr note. A run drops its own schemas in `after()` the same way. If recovery reports two leftover run schemas whose diagnostics list each other's objects (a link in both directions), first confirm that every listed object lives in those two run schemas (their TOAST tables aside; the diagnostic shows at most 20 objects, so if it ends with "and N more", first list all dependents read-only, for example with `SCHEMA_DEPENDENTS_SQL` from `test/support/database-target.ts` and each schema name as `$1`), then drop them together by hand as `dayflow_test`: `"C:\Program Files\PostgreSQL\18\bin\psql.exe" -h <host> -p 5432 -U dayflow_test -d dayflow_test -c "DROP SCHEMA <run_schema_1>, <run_schema_2> CASCADE"`. `public` must stay empty before and after every step; otherwise the run stops and drops nothing.
- Negative cleanup scenarios that need foreign objects (an arbitrary `dft_` schema, a schema owned by another role, an unrelated schema that depends on a run schema) run only in container mode (`container-safety.test.ts`), never against the owner's server. The shared suite proves the dependency check with two run schemas of the same run.
- Errors pass through a redactor first (no URL, host, IP, port, password or non-Dayflow user name), and Prisma CLI output is redacted before it reaches an assertion message. Child processes get only `DATABASE_URL` set to the run URL.

**Comparison.** `test/support/catalog.ts` reads each schema on one connection in one read-only transaction with `SET LOCAL search_path`, so PostgreSQL prints names inside the schema unqualified; nothing is string-rewritten. Compared: relations (kind, persistence, replica identity, row security, `reloptions`, `relacl`, partitioning with `relispartition`, the partition bound and key, and `pg_inherits` parents); columns (order, type, not-null, identity, generated, storage, compression, `attacl`, collation, default); constraints; indexes (method, columns, operator classes, options, expressions, predicate, `reloptions`); sequences; enums; functions (with `proacl`); triggers; views; policies; rules; extensions; the schema's own `nspacl` and comment; comments (`pg_description`) on relations, columns, constraints, indexes, functions and types; and a catch-all list of every object by name and kind. ACLs name roles, not schemas, so nothing is rewritten; the schema itself is identified through the catalog. `_prisma_migrations` is left out only through dependency on its OID (comments included) and is checked separately. Column order is compared, as `pg_dump` did. For V3-06 the fresh side of each comparison adds only the independent SQL expectations from `test/support/planner-schema.ts` after Prisma creates the tables. The migration alone must supply those properties on the migrated side. A plain `db push` is insufficient for planner ordering. Keep the negative collation and tombstone constraint probes. The drift self-test proves that a dropped default, an added column, a dropped primary key, a changed timestamp precision, a column comment and a table storage parameter (`fillfactor`) are each reported by object name, and that `migrate diff --exit-code` returns 2 for the first four; Prisma's drift check ignores comments and storage parameters. The container-only `public` comparison leaves out the schema row, because the ACL and comment of `public` come with every database. Populated V3-03, V3-04, V3-05 and V3-05 F001 upgrades supplement the fresh comparison. CI compares migration history against the merge base.

**Readiness.** The app reaches the database through a local TCP proxy (`startTcpProxy`); the test cuts it (503 `not_ready`, checked against the contract) and restores it (200 again). The server is never stopped. A URL with `sslmode=verify-full` would not pass the proxy's host-name check.

**TLS.** node-postgres, used by the app and the harness, encrypts only when the URL asks for it; a URL without `sslmode` connects unencrypted even when the server offers TLS (`psql` defaults to `sslmode=prefer` and does encrypt). Add `?sslmode=require&uselibpqcompat=true` to both URLs. This is tested: a full external integration run with these parameters passed (Prisma CLI, the Prisma adapter and the readiness proxy) and node-postgres negotiated TLS 1.3.

**`public` in `dayflow_test` is not empty.** The run stops and lists the objects. Inspect them, then, if they are test artifacts, drop them as `dayflow_test` in `dayflow_test` only, never in `dayflow`:

```bat
"C:\Program Files\PostgreSQL\18\bin\psql.exe" -h <host> -p 5432 -U dayflow_test -d dayflow_test -c "\dt+ public.*"
"C:\Program Files\PostgreSQL\18\bin\psql.exe" -h <host> -p 5432 -U dayflow_test -d dayflow_test -c "DROP TABLE IF EXISTS public.accounts, public._prisma_migrations CASCADE"
```

## Sync push benchmark

`pnpm run bench:sync` measures `POST /v1/sync/push` over HTTP on the local PostgreSQL 18 test database (V3-07 F002, D-173). It uses the external integration lifecycle (`test/support/external-run.ts`): the same identity checks and lock, one run schema in `dayflow_test`, dropped at the end, and `public` left empty. It never prints or stores a URL, host, port or credential, and it is never run against `dayflow` or any other database.

- The app is the real `AppModule`, started twice: connected directly (timed runs) and through the counting TCP proxy (statements = Query + Execute messages, round trips = Query + Sync; unavailable when TLS is negotiated).
- A template and a noise account are seeded with set-based SQL; every run clones the template into a fresh account and deletes it afterwards. The ladder is breadth-first, with 1 warm-up and `DAYFLOW_BENCH_RUNS` measured runs per size; a workload stops climbing after a failed warm-up or a run over 25 s. After any 503 or client abort (90 s) it checks that nothing was committed. Then 2, 3 and 4 concurrent pushes, W3 and W7, at N_max.
- Output: `bench-<run id>.json` and `.md` in `DAYFLOW_BENCH_OUT`, else `dist-test/bench` (which `pnpm run test` wipes). Neither is tracked.
- Settings: `DAYFLOW_BENCH_MAX_MINUTES` (90), `DAYFLOW_BENCH_RUNS` (5), `DAYFLOW_BENCH_SIZES` (`100,500,1000,2500,5000,10000`), `DAYFLOW_BENCH_MAX_SIZE` (no limit), `DAYFLOW_BENCH_WORKLOADS` (W1 to W11; the row-heavy W12, one title edit on each of `size` tasks with 1,000 checklist items, and W13, 10 chained edits on each of `size`/10 tasks with 10,000 items, run only when named, and never in the smoke), `DAYFLOW_BENCH_ITEMS` (checklist items per task of W12 and W13, 1 to 100000; defaults 1,000 and 10,000), `DAYFLOW_BENCH_CONCURRENCY` (1; 0 skips the concurrency run), `DAYFLOW_BENCH_VIA` (`direct`: timed runs direct plus one proxied run per workload and size for the counts; `proxy`; `both`), `DAYFLOW_BENCH_LATENCY` (200 `SELECT 1` per latency probe; 0 skips it), `DAYFLOW_BENCH_SUBXACT` (`0,64,500`, the subtransaction probe; `none` skips it), `DAYFLOW_BENCH_CONTROL` (`W2:50`, a control push before every workload that makes machine noise visible; `none` skips it), `DAYFLOW_BENCH_ANALYZE` (on; `0` keeps the planner statistics stale after an account is prepared, the stale-statistics case), `DAYFLOW_BENCH_STATEMENTS` (off; `1` times every statement shape in the proxy, SQL text only, and reports the top shapes by server time), `DAYFLOW_BENCH_EXPLAIN` (off; `1` also runs EXPLAIN (ANALYZE, BUFFERS) on the costliest data statements in rolled-back transactions, with literals redacted; implies `DAYFLOW_BENCH_STATEMENTS`).
- Run it on a quiet machine: timings under load are not comparable (the control push shows it). The limits were measured on the owner's laptop; measure again on the EC2 deployment (D-182). Timing never becomes a CI assertion; both integration modes run only the deterministic smoke (`test/integration/sync-bench-smoke.ts`).

**After-image check (test-only).** Push applies each kept savepoint's after-images to its batch state instead of re-reading the rows. `testConfig()` sets `syncCheckAfterImages`, so every test app re-reads each written entry and fails the push if it differs from the after-image (the error names entity, ID and field names, never values). Production never enables it and the benchmark turns it off.

## Databases

The external server holds exactly two databases, each owned by a role of the same name with no SUPERUSER, CREATEDB or CREATEROLE: `dayflow` (persistent development) and `dayflow_test` (integration tests only). `DATABASE_URL` names `dayflow`, `TEST_DATABASE_URL` names `dayflow_test`; both live only in the git-ignored `apps/backend/.env` of the main checkout (placeholders in `.env.example`). See [Mailpit](../../docs/MAILPIT.md) for the required authentication and SMTP settings. Run `pnpm run mail:probe` only with the capture tunnel active after building. Test mail stays isolated.

**V3-05 cutover requires downtime.** Before applying `20261219180000_google_deletion` or `20261219210000_google_mailbox`, stop incoming traffic, drain in-flight requests and stop all backend processes and other database writers. Disable automatic restarts of old builds. Keep them stopped throughout migration and validation. The migration copies password addresses into `accounts.email` once. A V3-04 writer can create accounts without a canonical email or issue sessions during deletion. The mailbox migration adds nullable attempt fields to `email_challenges`. An older writer can bypass mailbox proof or replace a code without clearing the binding. Never run mixed versions or roll back to the old executable after migration. If any step fails, keep traffic closed and resolve the failure with a forward fix.

**V3-06.** `20261220010000_planner` adds empty planner relations only. It follows both V3-05 migrations. The cutover requirements above still apply when catching up from an older database. Prisma drift checks alone cannot verify column collation and SQL checks. Keep the full integration comparison as a release gate.

**V3-07.** `20261220120000_sync_push` adds `account_sync` and `sync_processed_ops` and backfills one `account_sync` row per account; it changes no existing table. Apply it after `20261220010000_planner` (V3-06), which `db:migrate` does in order when catching up; the V3-05 cutover rule above still applies to a database older than V3-05. No other downtime is needed, because V3-06 has no planner writer that could move a revision during the backfill. After the merge, follow the procedure below: run `db:status` first and confirm it names the `dayflow` database on the external server and lists only the expected pending migrations; then `db:migrate`, a second `db:migrate`, `db:status` and `db:check`. Then confirm in a trusted SQL client, read-only, that `_prisma_migrations` lists `20261220120000_sync_push` as finished, that both tables exist, and that both of these counts are 0:

```sql
SELECT count(*) AS accounts_without_sync_row
FROM accounts a LEFT JOIN account_sync s ON s.account_id = a.id
WHERE s.account_id IS NULL;

SELECT count(*) AS accounts_behind_planner
FROM account_sync s
WHERE s.last_revision < GREATEST(0,
  (SELECT max(revision) FROM categories WHERE account_id = s.account_id),
  (SELECT max(revision) FROM goals WHERE account_id = s.account_id),
  (SELECT max(revision) FROM task_series WHERE account_id = s.account_id),
  (SELECT max(revision) FROM tasks WHERE account_id = s.account_id),
  (SELECT max(revision) FROM task_checklist_items WHERE account_id = s.account_id),
  (SELECT max(revision) FROM series_checklist_items WHERE account_id = s.account_id),
  (SELECT max(revision) FROM lists WHERE account_id = s.account_id),
  (SELECT max(revision) FROM list_items WHERE account_id = s.account_id),
  (SELECT max(revision) FROM tombstones WHERE account_id = s.account_id));
```

A nonzero first count after the migration means it did not run as committed; investigate before starting the backend. Accounts created after the migration may lack a row until they are first locked, which is expected; run the first check right after migrating.

**Persistent development deployment is deferred (D-182).** The owner deferred deploying to a persistent development database until the backend and PostgreSQL run together in Docker containers on EC2. Until then never reset the persistent `dayflow` database and never apply an unmerged migration to it; verification uses only the disposable `dayflow_test` database. The post-merge procedures in this section, including the V3-07 checks above, are for that deployment.

**Development database after a migration merges** (Kordrun manual acceptance `dev-database-after-merge`). Never apply a migration from a task branch: before the merge, the evidence is the `dayflow_test` integration runs. After the merge, from the main checkout in Command Prompt:

```bat
git switch main
git pull --ff-only
pnpm install --frozen-lockfile
pnpm --dir apps\backend run db:migrate
pnpm --dir apps\backend run db:migrate
pnpm --dir apps\backend run db:status
pnpm --dir apps\backend run db:check
```

After the V3-05 migration and before starting any backend, run this read-only check on the migrated database in a trusted SQL client. The result must be zero. Legacy V3-03 accounts without credentials may have a null email. If the count is nonzero, leave writers stopped and investigate ownership before repairing the data. Never automatically merge or delete conflicting accounts.

```sql
SELECT count(*) AS inconsistent_accounts
FROM accounts a
LEFT JOIN password_identities p ON p.account_id = a.id
LEFT JOIN google_identities g ON g.account_id = a.id
WHERE (p.account_id IS NOT NULL AND a.email IS DISTINCT FROM p.email)
   OR (g.account_id IS NOT NULL AND a.email IS NULL)
   OR (a.purge_at IS NOT NULL AND EXISTS (
       SELECT 1 FROM devices d JOIN sessions s USING (installation_id)
       WHERE d.account_id = a.id
   ));
```

Build and start only the migrated version. Reopen traffic after both probes pass.

```bat
pnpm --dir apps\backend run build
start "dayflow-backend" /b pnpm --dir apps\backend run start
curl -s -i http://127.0.0.1:3000/health/live
curl -s -i http://127.0.0.1:3000/health/ready
```

The second `db:migrate` must report "No pending migrations to apply"; `db:status` must report the schema up to date and `db:check` must exit 0; both probes must answer 200. These steps insert no data. When saving evidence, replace the host and port in Prisma's output with `<host>` and `<port>`. To stop the backend started with `start /b`, find the process that listens on the port and end its tree:

```bat
netstat -ano | findstr :3000
taskkill /PID <pid> /T /F
```
