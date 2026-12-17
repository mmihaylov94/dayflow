# Local stack

PostgreSQL 18 and Mailpit for backend development, defined in [compose.yaml](compose.yaml) (Compose project `dayflow-local`). This stack is for development only and is never deployed; production infrastructure is planned in `infrastructure/production` ([V3-18](../../docs/V3_TASKS.md#v3-18--production-infrastructure)).

## Prerequisites

- Docker with Compose v2 (`docker compose version`).
- Node and pnpm as in the [README](../../README.md), and the workspace installed from the repository root: `pnpm install --frozen-lockfile`.
- `curl` for the probes.

## Start, migrate and run

Run every command from the repository root.

```sh
docker compose -f infrastructure/local/compose.yaml up -d --wait
cp apps/backend/.env.example apps/backend/.env
pnpm --dir apps/backend run db:migrate
pnpm --dir apps/backend run build
pnpm --dir apps/backend run start
```

`up -d --wait` returns once both services report healthy. `db:migrate` applies the migrations in `apps/backend/prisma/migrations` (`prisma migrate deploy`), reading `DATABASE_URL` from `apps/backend/.env`; a variable already set in the environment wins over the file. `start` runs the built backend on `127.0.0.1:3000` and stays in the foreground.

In a second terminal:

```sh
curl -i http://127.0.0.1:3000/health/live
curl -i http://127.0.0.1:3000/health/ready
```

Both answer `200`. While PostgreSQL is stopped, `/health/ready` answers `503` with an `application/problem+json` body (`"code": "not_ready"`); `/health/live` stays `200`.

Mailpit's web interface is at <http://127.0.0.1:8025>. Nothing sends mail yet; the backend has no mail module in V3-03.

## Stop

```sh
docker compose -f infrastructure/local/compose.yaml down      # stop; keep the database volume
docker compose -f infrastructure/local/compose.yaml down -v   # stop and delete the database volume
```

`down` keeps the `dayflow-postgres` volume, so data and applied migrations survive a restart. `down -v` deletes it; the next start creates an empty database, and `db:migrate` must run again.

## Ports

Every port is bound to `127.0.0.1` only.

| Service | Address | Use |
| --- | --- | --- |
| Backend (not in Compose) | `127.0.0.1:3000` | HTTP API and health probes |
| PostgreSQL | `127.0.0.1:55432` | Database (container port 5432); a non-default host port, so a local PostgreSQL on 5432 does not conflict |
| Mailpit SMTP | `127.0.0.1:1025` | Mail capture |
| Mailpit UI and API | `127.0.0.1:8025` | Captured mail in the browser |

## Credentials

The user `dayflow`, password `dayflow-local-only` and database `dayflow` are non-secret placeholders. They appear in `compose.yaml` and `apps/backend/.env.example`, are used only on a developer machine and in CI, and are never deployed (AC-BE4). Production credentials come from the platform's secret store (V3-18). Never commit `apps/backend/.env`; it is git-ignored.

## Migrations are forward-only

Add a new migration for every schema change and never edit, rename or delete one that has been committed; `apps/backend/prisma/migrations/checksums.txt` and its test fail when a recorded migration changes. Do not run `prisma migrate dev` or `prisma migrate reset` against a database you want to keep. To start over locally, use `down -v` and migrate again.

## Images

| Service | Image |
| --- | --- |
| `postgres` | `postgres:18.7@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1` (official image, PostgreSQL 18) |
| `mailpit` | `axllent/mailpit:v1.35.1@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721` |

Each digest is the multi-platform image index digest. The PostgreSQL pin must equal `POSTGRES_IMAGE` in `apps/backend/test/support/postgres.ts`, which the integration tests use. The PostgreSQL 18 image keeps its data in `/var/lib/postgresql/18/docker`, so the volume is mounted at `/var/lib/postgresql`, not at the older `/var/lib/postgresql/data`.

## Checks

- `pnpm run infra:validate` (Kordrun `infra-local-validate`) runs the tests of `tools/infra/check-local.ts`, then its static checks of `compose.yaml`: exactly these two services, digest-pinned images, the PostgreSQL 18 tag and volume target, localhost-only ports, healthchecks, no `env_file`, `build`, `privileged` or host networking, agreement with `apps/backend/.env.example` (user, password, database, port), and the image agreement above. Then it runs `docker compose -f infrastructure/local/compose.yaml config --quiet`; without Docker it prints `SKIPPED: docker compose config (Docker not installed; CI runs it)` and passes.
- The CI job **Local stack smoke** in Backend CI runs `pnpm run infra:validate --require-docker` and then `.github/ci/local-stack-smoke.sh`, which runs the commands above, expects both probes to answer `200` and Mailpit to be ready, stops PostgreSQL and expects the `503` problem, and checks that the backend log does not contain the database password (a canary; the redaction unit tests are the evidence). It ends with `down -v` and removes the `apps/backend/.env` it created; on failure it first prints the last 100 lines of the backend log.
