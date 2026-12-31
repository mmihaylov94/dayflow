# Pull request CI

> **Current staging (31 December 2026).** [Shared EC2 setup](../infrastructure/shared-staging/README.md) supersedes the dedicated AWS deployment and separate activation gate. GitHub Packages, Compose, local `.env` and shared PostgreSQL are the deployment path. Everyday now connects over HTTPS. Earlier rollout steps below are historical wherever they differ.

Two workflows check every pull request whose **target is `main`**: [Android CI](../.github/workflows/android-ci.yml) (required check **Android checks**) and [Backend CI](../.github/workflows/backend-ci.yml) (check **Backend checks**). Both checks are required by the Protect main ruleset (the owner completed and verified that on 2026-12-17). Both are path-aware (delivered by V3-02, proposal P-88, approved by the owner on 2026-12-17): they always run, a `changes` job selects the other jobs, and an always-running gate job reports the required check. Build jobs check out the exact `pull_request.head.sha`, so results correspond to the proposed branch commit. The design and the rejected alternatives are in [MONOREPO section 7](MONOREPO.md#7-continuous-integration). A third workflow, *Deploy staging*, is started only by hand and is not a check ([The deploy workflow](#the-deploy-workflow)).

## When it runs

Both CI workflows run when a PR targeting `main` is opened, receives a new source commit
(`synchronize`), or is reopened, on every push to `main` and on manual (`workflow_dispatch`) runs.
Draft PRs and documentation-only commits run normally; there are no workflow-level path filters or
draft skips, and no `merge_group` trigger. Title/description edits and draft/readiness changes do not
start runs or cancel checks already running. Closing or merging is not a trigger.

Concurrency groups include the workflow name: `<workflow>-pr-<number>` for pull requests, so a new
qualifying run cancels an older run of the **same workflow** for the same PR, and a unique
`run_id` group for pushes and manual runs, which are never cancelled. Android CI and Backend CI never
cancel each other.

Retargeting an existing PR to `main` is an edit and does not trigger a run by itself. If current-head
checks are missing, close and reopen the PR (or push the next source commit) to run the workflows.
Missing required checks block merging.

## Change detection and path maps

The `changes` job computes the PR's changed files as
`git diff --name-only -z --no-renames <merge-base of base and head> <head>` and hands them to
`.github/ci/changes.sh`, which holds the path maps and prints `true` or `false`:

| Workflow | Selects its jobs when any of these change |
| --- | --- |
| Android CI | `apps/mobile/**`, `packages/contracts/**`, `.github/ci/**`, `.github/workflows/android-ci.yml`, `.gitattributes`, `.gitignore` |
| Backend CI | `apps/backend/**`, `packages/**`, `infrastructure/**`, `tools/**`, `.github/ci/**`, `.github/workflows/backend-ci.yml`, `package.json`, `pnpm-workspace.yaml`, `pnpm-lock.yaml`, `.node-version`, `.npmrc`, `.pnpmfile.cjs`, `.pnpmfile.mjs`, `.gitignore` |

Pushes to `main`, manual runs and an empty diff select every job. An inline guard in both workflows
also selects every job of both workflows for any change under `.github/`, so a pull request that
edits the classifier or a workflow always runs the full set. Detection fails closed: any git, event
or output failure fails the `changes` job, and the gate then fails. The root `.gitignore` is in both
maps as a widening-only clarification (like `.gitattributes`): it affects the Room schema check and
which workspace files are tracked. A documentation-only PR outside
these maps therefore gets a gate success without a build.

## Jobs and checks

| Workflow | Job name | Runs |
| --- | --- | --- |
| Android CI | Android changes | Always (runs the quick self-test, then the selection) |
| Android CI | Android workflow lint | When selected |
| Android CI | Android build | When selected |
| Android CI | **Android checks** (gate) | Always |
| Backend CI | Backend changes | Always (runs the quick self-test, then the selection) |
| Backend CI | Backend workflow lint | When selected |
| Backend CI | Workspace checks | When selected |
| Backend CI | Contract checks | When selected |
| Backend CI | Backend lint, build and tests | When selected (V3-03) |
| Backend CI | Backend integration tests | When selected (V3-03; uses Docker) |
| Backend CI | Local stack smoke | When selected (V3-03; uses Docker) |
| Backend CI | Staging stack rehearsal | When selected (V3-18; uses Docker) |
| Backend CI | Staging recovery rehearsal | When selected (V3-18; uses Docker) |
| Backend CI | **Backend checks** (gate) | Always |

**Gate.** The gate runs with `if: always()` and `.github/ci/gate.sh` evaluates `toJSON(needs)`
(and prints it). Before it runs `gate.sh`, it runs the quick self-test (`bash .github/ci/tests/run.sh --quick`),
so a broken gate script fails its own check. It fails when `changes` is not a success, when a selected job is not a success
(failed, cancelled or skipped), when an unselected job is anything but skipped, and when a result is
missing, unparsable or unclassified. This is stricter than the approved wording "passes when
skipped"; it is recorded as a V3-02 clarification in the [decision log](DECISIONS.md).

**Android build.** One Ubuntu 24.04 job uses Java 21, the repository Gradle wrapper and explicitly
installed SDK Platform 37.1 / Build Tools 36.0.0. It first runs `.github/ci/mobile-boundary.sh`
(`apps/mobile` must not reference another application), then runs from `apps/mobile`:

~~~bash
./gradlew --no-daemon --stacktrace --continue --max-workers=2 '-Dorg.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8' build
~~~

CI allows a 4 GiB Gradle heap and two workers to reduce memory pressure during APK packaging.
Local builds retain the 2 GiB project default.

This runs shared `commonTest` and Robolectric/Room host tests, the shared-source Android-import
check, Android lint of the `everyday` and `dev` debug variants, the merged-manifest check of all four
variants (`checkMergedManifests`, AC-DS5), debug/release assembly of both channels and compilation of
the device-test APK (`assembleAndroidDeviceTest`). CI does not run the device tests, which need an emulator and are run
manually (see the README). Gradle continues independent work after a failure
to expose more diagnostics, but a failed required task still fails the job. The job also fails if
Room regenerates changed or new schema files that were not committed with the source change. It uses
no Node or pnpm.

**Backend jobs.** Workspace checks installs with `pnpm install --frozen-lockfile` and runs
`pnpm run boundaries:check`; Contract checks installs the same way and runs
`pnpm --dir packages/contracts run check` (preflight, typecheck, Redocly lint, example validation,
tests). Both set up pnpm with `pnpm/action-setup` (version from `packageManager`) and Node with
`actions/setup-node` (version from `.node-version`) and do not cache dependencies (deferred in P-54).
The shared integration suite covers populated upgrades from V3-03, V3-04 and the original V3-05 Google schema. Google authentication uses local signing fixtures and captured mail to check third-party mailbox proof without live OAuth settings.

The Backend changes job compares committed migration files with the merge base on pull requests and pushes. The checksum list can grow. Existing migration files cannot change even if checksums are rewritten. Backend tests verify the resulting checksums. The shared integration suite includes populated upgrades through V3-05 F001, the planner ordering and isolation tests, concurrent planner writes and authentication flows with isolated mail capture. The fresh Prisma comparison adds independent PostgreSQL collation and check definitions to the reference schema. Both the shared catalog comparison and the container-only dump comparison retain those properties. Local stack smoke registers a disposable identity and verifies its code through the Mailpit API without printing it.

Backend jobs check out the PR head SHA, or `github.sha` for pushes and manual runs. V3-03 added the first three jobs
below, set up the same way (pnpm, Node, frozen install, no caching), and V3-18 the last two:

- **Backend lint, build and tests** (`backend-app`, 20 minutes) runs, from the root, `pnpm --dir apps/backend run lint`,
  `typecheck`, `build` and `test` (ESLint, `tsc --noEmit`, the build, and the `node:test` unit and contract tests; no
  database or Docker).
- **Backend integration tests** (`backend-integration`, 20 minutes) runs `pnpm --dir apps/backend run test:integration:container`.
  The tests start PostgreSQL 18.7 (pinned by digest) through Testcontainers on the runner's Docker and run the shared
  integration suite (migrations, the fresh-versus-migrated schema, drift, row locks and readiness) plus the
  production-layout tests in `public` with a database-level `pg_dump` comparison. CI never uses the owner's external
  server.
- **Local stack smoke** (`local-stack`, 25 minutes) runs `pnpm run infra:validate --require-docker` (the static checks and
  `docker compose config`), then `.github/ci/local-stack-smoke.sh`. The script takes its database URL from
  `node tools/infra/check-local.ts --compose-database-url`, exports it without printing it and creates no `.env` file
  (it refuses to run if `apps/backend/.env` exists). It then follows the Compose commands in
  [infrastructure/local/README.md](../infrastructure/local/README.md): Compose up, migrate, build, start, both probes,
  Mailpit, PostgreSQL stopped and a `503` `not_ready` problem, a grep of the backend log for the database password, and
  `down -v`.
- **Staging stack rehearsal** (`staging-stack`, 35 minutes) builds both images of
  [infrastructure/staging](../infrastructure/staging/README.md) and runs its real scripts on the runner: the first
  installation, a release, a rollback, a maintenance that fails and is repaired, migrations that do not finish and their way out, the purge, a restart, both kinds of proxy
  with a test certificate, and mail over STARTTLS. AWS commands, the instance metadata service and the mail server are local substitutes.
- **Staging recovery rehearsal** (`staging-recovery`, 35 minutes) uses a local S3 service: backups, WAL archiving, a
  point-in-time restore into an isolated copy, its promotion with two test clients, a restart of Docker while the stack
  is closed, a failing backup, the restore and promotion of the newest state, and a failed maintenance that a restore
  ends.

Both staging jobs start scripts in `.github/ci` (`staging-stack.sh`, `staging-recovery.sh`), which refuse to run outside
CI. They need no AWS account and no secret, and they prove nothing about the live server
([What is proven, and where](../infrastructure/staging/README.md#what-is-proven-and-where)).

The Docker jobs use the Docker and Compose v2 installed on the `ubuntu-24.04` runner. No job of the two CI workflows uses
secrets; database credentials are the Compose stack's non-secret placeholders or random values made during the job. The gate's `needs` and `--conditional` list include every job.
The CI job **Backend workflow lint** (`backend-lint`, actionlint) is not the Kordrun command `backend-lint` (ESLint).

**Lint jobs.** Android workflow lint and Backend workflow lint download actionlint 1.7.12, verify
its SHA-256, lint the workflow's own file (shellcheck and pyflakes off, so results do not depend on
runner-image tools) and run `bash .github/ci/tests/run.sh`, which simulates cases covering the path
maps, the guard, the gate matrix, structural checks of the workflows and the boundary cases. Backend
workflow lint also lints `deploy-staging.yml`, and the full run exercises its script
(`.github/ci/staging-release.sh`) with fake `gh`, `aws` and `docker` commands.

**Checkouts.** The `changes`, lint and gate jobs check out `github.sha` (the merge ref for PRs) so
the scripts match the workflow files that run; the build jobs check out the PR head SHA. CI does not
test GitHub's synthetic merge commit for builds or wait for a merge.

HTML/XML test and lint reports are uploaded even after failure when available and retained for
seven days, as `android-reports-pr-<number>-<attempt>` for PRs and
`android-reports-<event>-<run_id>-<attempt>` otherwise. Find them in the workflow run's artifacts.
These checks do not replace device/emulator interaction, accessibility or persistence acceptance.
The two CI workflows have no release signing, deployment or release upload.

Actions are pinned to verified commit SHAs. The token has read-only repository access, checkout
credentials are not retained, and the two CI workflows reference no repository secrets. They use
`pull_request`, not a trusted `pull_request_target` execution context. Gradle uses GitHub's basic
cache provider; same-repository PRs save PR-scoped caches; forks, pushes to main and manual runs only restore. This does not
enable Gradle's configuration cache or publish Build Scans. Update the SDK package pins alongside
`libs.versions.toml`/AGP changes, and review action release notes when updating their pins.

## The deploy workflow

[Deploy staging](../.github/workflows/deploy-staging.yml) releases one merged revision of the backend to private staging
(V3-18). It has **never run against AWS**: the settings it needs do not exist yet. The
[staging runbook](STAGING_RUNBOOK.md) creates them.

- Only `workflow_dispatch` on `main` starts it, with the full commit ID and the typed confirmation `deploy-staging`.
- **Verify the revision and the protection** (no AWS access) stops unless the revision is on `main`, *Android checks* and
  *Backend checks* succeeded on it, the GitHub environment `staging` has a required reviewer and allows only `main`, and
  the five repository secrets `STAGING_REGION`, `STAGING_DEPLOY_ROLE_ARN`, `STAGING_BACKEND_REPOSITORY`,
  `STAGING_INSTANCE_ID` and `STAGING_DEPLOY_DOCUMENT` exist. They are identifiers, kept secret because the log is public.
- **Release to staging** waits for the reviewer. It then takes short-lived AWS credentials (OIDC), builds and pushes the
  image or uses the existing one of that revision, and starts one fixed command on the host.
- It is not a required check, no gate knows it, and one release runs at a time.

## Required merge checks

The [Protect main ruleset](https://github.com/mmihaylov94/dayflow/rules/28598367) requires both **Android checks** and **Backend checks** from GitHub Actions on the current commit; the owner completed and verified this on 2026-12-17 and reported it in the V3-03 request (this repository's tasks change no GitHub setting). `ci.required_checks` in `kordrun.config.json` lists both. Keep the branch up to date with `main`. GitHub manages the ruleset separately from the workflow YAML.

Open PRs need no rebase: the workflow files and scripts come from the merge ref.
**Backend checks** appears on an open PR after its next run (a new commit, or close and reopen). A PR
with merge conflicts gets no run until they are resolved.

## Residual risks

- A PR can deliberately edit workflow YAML or the CI scripts. The `.github/` guard makes such a PR run
  every job, but review is the control.
- PRs with merge conflicts get no run.
- Live evidence that a documentation-only PR gets a gate success without a build needs a PR that
  touches no `.github/` path, because any such change selects every job. It is not recorded yet and is
  planned for the first documentation-only PR; until then the evidence is the simulated local cases.
- `.github/ci/local-stack-smoke.sh` runs only in CI: it refuses to run unless `CI=true` (its cleanup is
  `down -v`, which deletes the database volume) and refuses to run if `apps/backend/.env` exists, because `db:migrate` and
  `start` would read it; it creates no `.env` itself and takes its database URL from the environment. It uses
  `setsid`, so it works on Linux only. On a failure it prints the last 100 lines of the backend log (the masked
  JSON output of the redacting logger), then the Compose logs. Its
  grep of the backend log for the database password is a canary; the redaction unit tests are the evidence.
- The Docker-dependent jobs (Backend integration tests in container mode, Local stack smoke and the two staging rehearsals) run only in CI,
  because the V3-03 development machine has no Docker; locally the external mode covers the shared integration
  suite but not the production-layout (`public`) tests, `docker compose config`, the smoke or the rehearsals.
- A mobile-only PR does not run Workspace checks, so a PostgreSQL string added to `apps/mobile` is caught by the
  database boundary rule only on the next push to `main`.
- Kordrun's CI readiness evaluates every check run on the head commit. On a documentation-only PR the
  skipped build jobs (for example **Android build**) are separate check runs, so the readiness
  bundle needs explicit `exclusions` entries for them.

## Local verification

Use `.\gradlew.bat --no-daemon --stacktrace --continue build` from `apps/mobile` in PowerShell
(or `./gradlew` on Linux). Review `git status --short --untracked-files=all -- composeApp/schemas`
from that directory after building. An empty result means committed schemas still match.

From the repository root:

- `pnpm install --frozen-lockfile` (Kordrun `pnpm-install`), then `pnpm run boundaries:check`
  (`boundaries-check`) and `pnpm --dir packages/contracts run check` (`contracts-lint`).
- Backend (Kordrun `backend-lint`, `backend-typecheck`, `backend-test`, `backend-build`): `pnpm --dir apps/backend run lint`,
  `typecheck`, `test` and `build`. `backend-test-integration` (`pnpm --dir apps/backend run test:integration:external`)
  needs no Docker: it runs the integration suite against the owner's external PostgreSQL 18 `dayflow_test` database
  (`TEST_DATABASE_URL`, see the [README](../README.md#local-development-database-external-postgresql-18)) and fails,
  never skips, when the server is unreachable or the configuration is missing. `infra-local-validate`
  (`pnpm run infra:validate`) needs Docker only for its last step: without Docker it prints
  `SKIPPED: docker compose config` and passes, while `--require-docker` (used in CI) fails. The Compose stack
  commands are in [infrastructure/local/README.md](../infrastructure/local/README.md).
- `pnpm run infra:staging:validate` (Kordrun `infra-validate`) checks `infrastructure/staging`: its structure and
  inventories, and the order and failure paths of its scripts with fake Docker and AWS commands. It also checks
  [V3_ACCEPTANCE](V3_ACCEPTANCE.md) against V3_SPEC and the tests that it names; `node tools/infra/check-acceptance.ts --final`
  also refuses rows that still wait for a run, and no CI job runs it. The command needs Bash (Git Bash on Windows), but
  no Docker, AWS account or secret. A pull request with only documents or mobile files does not select Backend checks, so
  a renamed Android test is then found only by running the command locally.
- **Local versus CI.** Locally the integration suite runs in external mode (`dft_` schemas inside `dayflow_test`, no
  Docker, a PostgreSQL advisory lock between runs) and mail capture is absent; in CI it runs in container mode on a
  throw-away Testcontainers database, with the Compose smoke and Mailpit. The development database is migrated only
  from `main` after a merge (Kordrun `dev-database-after-merge`), never by CI.
- `node .github/ci/lint.mjs` (Kordrun `ci-lint`) runs actionlint on the three workflows through
  `go run github.com/rhysd/actionlint/cmd/actionlint@v1.7.12` and then the CI script tests. It needs
  Go and, on Windows, Git Bash.
- `bash .github/ci/tests/run.sh` runs the CI script tests alone; add `--quick` for the short
  self-test that the `changes` and gate jobs run.

The original [PR CI task audit](https://github.com/mmihaylov94/dayflow/blob/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-03-android-pr-ci/verification.md) records what was verified for the first workflow; the V3-02 task audit records the path-aware changes.

References: [pull request triggers and head SHA](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request),
[required status checks](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches#require-status-checks-before-merging),
[Gradle action configuration](https://github.com/gradle/actions/blob/v6.4.1/docs/setup-gradle.md).
