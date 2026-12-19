# Optional Compose stack

PostgreSQL 18 and Mailpit in containers, defined in [compose.yaml](compose.yaml) (Compose project `dayflow-local`). The stack is never deployed; production infrastructure is planned in `infrastructure/production` ([V3-18](../../docs/V3_TASKS.md#v3-18--production-infrastructure)).

**This stack is optional.** The primary local workflow uses an external PostgreSQL 18 server with the `dayflow` development database and the `dayflow_test` integration test database, and needs no Docker. It is documented in [apps/backend/AGENTS.md](../../apps/backend/AGENTS.md) and the [README](../../README.md). Use this stack only:

- in CI: the **Local stack smoke** job in Backend CI runs it on every selected run (see [Checks](#checks)); and
- for isolated development on a machine that has Docker, when you do not want to touch the external databases.

For the external database workflow use [Mailpit on the Lenovo](../../docs/MAILPIT.md). Run only one catcher or tunnel on a given pair of local ports.

## Prerequisites

- Docker with Compose v2 (`docker compose version`).
- Node and pnpm as in the [README](../../README.md), and the workspace installed from the repository root: `pnpm install --frozen-lockfile`.
- `curl` for the probes (included in Windows 10 and later).

## Start, migrate and run (Command Prompt)

Run every command from the repository root in one Command Prompt window. The stack's database is not configured in any `.env` file: the `for` line sets `DATABASE_URL` for this window only, from `compose.yaml`, without printing it.

```bat
docker compose -f infrastructure\local\compose.yaml up -d --wait
for /f "delims=" %u in ('node tools\infra\check-local.ts --compose-database-url') do @set "DATABASE_URL=%u"
for /f %s in ('node -p "require('node:crypto').randomBytes(32).toString('hex')"') do @set "AUTH_SECRET=%s"
set "REGISTRATION_EMAILS=invitee@example.invalid"
set "SMTP_HOST=127.0.0.1"
set "SMTP_PORT=1025"
set "SMTP_SECURITY=plain"
set "SMTP_FROM=dayflow@example.invalid"
pnpm --dir apps\backend run db:migrate
pnpm --dir apps\backend run build
pnpm --dir apps\backend run start
```

- `up -d --wait` returns once both services report healthy.
- `db:migrate` applies the migrations in `apps/backend/prisma/migrations` (`prisma migrate deploy`).
- A variable set in the window wins over `apps/backend/.env`. So while `DATABASE_URL` is set, `db:migrate` and `start` use this stack and never the external development database, even if your `.env` names it.
- `start` runs the built backend on `127.0.0.1:3000` in the foreground; stop it with Ctrl+C.
- In a batch file, double the percent signs in both loop variables.

In a second Command Prompt window:

```bat
curl -i http://127.0.0.1:3000/health/live
curl -i http://127.0.0.1:3000/health/ready
```

Both answer `200`. While PostgreSQL is stopped (`docker compose -f infrastructure\local\compose.yaml stop postgres`), `/health/ready` answers `503` with an `application/problem+json` body (`"code": "not_ready"`); `/health/live` stays `200`.

Mailpit's web interface is at <http://127.0.0.1:8025>. CI submits a registration and verifies the code retrieved from this catcher's API.

## Stop

```bat
docker compose -f infrastructure\local\compose.yaml down
docker compose -f infrastructure\local\compose.yaml down -v
```

- `down` keeps the `dayflow-postgres` volume, so data and applied migrations survive a restart.
- `down -v` deletes the volume. The next start creates an empty database, and `db:migrate` must run again.

Close this Command Prompt window before returning to external development. Clearing only `DATABASE_URL` leaves the temporary authentication secret, invitations and SMTP overrides active.

## Ports

Every port is bound to `127.0.0.1` only.

| Service | Address | Use |
| --- | --- | --- |
| Backend (not in Compose) | `127.0.0.1:3000` | HTTP API and health probes |
| PostgreSQL | `127.0.0.1:55432` | Database (container port 5432); a non-default host port, so a local PostgreSQL on 5432 does not conflict |
| Mailpit SMTP | `127.0.0.1:1025` | Mail capture |
| Mailpit UI and API | `127.0.0.1:8025` | Captured mail in the browser |

## Credentials

- The user `dayflow`, password `dayflow-local-only` and database `dayflow` in `compose.yaml` are non-secret placeholders for this stack only.
- They are used only on a developer machine and in CI, and are never deployed (AC-BE4).
- They are unrelated to the external server's databases and roles. `apps/backend/.env.example` holds placeholders for the external server only.
- Production credentials come from the platform's secret store (V3-18).
- Never commit `apps/backend/.env`; it is git-ignored.

## Migrations are forward-only

- Add a new migration for every schema change. Never edit, rename or delete one that has been committed: `apps/backend/prisma/migrations/checksums.txt` and its test fail when a recorded migration changes.
- Do not run `prisma migrate dev` or `prisma migrate reset` against a database you want to keep.
- To start this stack over, use `down -v` and migrate again.

## Images

| Service | Image |
| --- | --- |
| `postgres` | `postgres:18.7@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1` (official image, PostgreSQL 18) |
| `mailpit` | `axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721` |

- Each digest is the multi-platform image index digest.
- The PostgreSQL pin must equal `POSTGRES_IMAGE` in `apps/backend/test/support/postgres.ts`, which the CI container-mode integration tests use.
- The PostgreSQL 18 image keeps its data in `/var/lib/postgresql/18/docker`, so the volume is mounted at `/var/lib/postgresql`, not at the older `/var/lib/postgresql/data`.

## Checks

- **`pnpm run infra:validate`** (Kordrun `infra-local-validate`) needs no Docker.
  - It runs the tests of `tools/infra/check-local.ts`, then that tool's static checks of `compose.yaml`: exactly these two services, digest-pinned images, the PostgreSQL 18 tag and volume target, localhost-only ports, healthchecks, the PostgreSQL user, password and database set, no `env_file`, `build`, `privileged` or host networking, and the image agreement above.
  - Then it runs `docker compose -f infrastructure/local/compose.yaml config --quiet`. Without Docker it prints `SKIPPED: docker compose config (Docker not installed; CI runs it)` and passes.
- **`node tools/infra/check-local.ts --compose-database-url`** runs the same static checks and prints only the stack's `postgresql://` URL. The smoke script and the commands above use it.
- **The CI job Local stack smoke** in Backend CI runs `pnpm run infra:validate --require-docker`, then `.github/ci/local-stack-smoke.sh`. The script:
  - runs the commands above with the URL exported, creating no `.env` (it refuses to run if `apps/backend/.env` exists);
  - expects both probes to answer `200` and Mailpit to capture a working registration code;
  - stops PostgreSQL and expects the `503` problem;
  - checks that the backend log does not contain the stack's database password (a canary; the redaction unit tests are the evidence);
  - ends with `down -v`, and on failure first prints the last 100 lines of the backend log.
