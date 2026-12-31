# Dayflow

**Next release (planned)** — [v3](docs/ROADMAP.md) adds a backend, required accounts with Google sign-in, and synchronization while preserving offline planning after sign-in. It is specified in the [v3 specification](docs/V3_SPEC.md) and split into [nineteen tasks](docs/V3_TASKS.md) (V3-15 in two parts). V3-01 (the specification), V3-02 (tooling) and V3-03 (backend foundation) are delivered: the pnpm workspace, the [contracts package](packages/contracts/README.md) (the OpenAPI contract with the health endpoints, problem details and the request ID header), a boundary check, path-aware CI, the [backend](apps/backend/AGENTS.md) foundation (NestJS, Prisma and PostgreSQL 18, health probes and a minimal `accounts` table) and the [local stack](infrastructure/local/README.md). V3-04 adds [backend email accounts](docs/AUTHENTICATION.md), verified registrations, password recovery and revocable device sessions. V3-05 implements backend Google sign-in, linking, deletion and recovery. New registrations with third-party addresses outside Google authority require [fresh mailbox verification](docs/AUTHENTICATION.md#third-party-mailbox-proof). Drain older backend writers before upgrading and follow the [cutover checks](apps/backend/AGENTS.md). See [Google Cloud setup, Windows signing commands and purge operations](docs/GOOGLE_SETUP.md). V3-06 adds the [backend planner model](docs/DATA_MODEL.md#backend-planner-v3-06), with eight account-scoped tables, tombstones and validation of atomic changes. V3-10 adds the Android [build channels](#build-channels): the everyday app and a separate Dayflow Dev. V3-07 to V3-09 add the server sync push, pull, snapshot, retention and migration uploads. V3-11 to V3-14 add the Android storage for sync (schemas 15 and 16, with change capture off), editors that save only what changed, and accounts and sign-in in the dev app. V3-15a, V3-15b and V3-16 add synchronization, binding of a fresh installation, conflict resolution and account controls to the dev app; they were run on two emulators ([what was checked](docs/V3_SPEC.md#ac-sy-synchronization)). V3-17 moves existing data into an account and restores a backup while signed in, in the dev app. The [staging files](infrastructure/staging/README.md), the [owner runbook](docs/STAGING_RUNBOOK.md) and the [activation plan](docs/V3_ACTIVATION.md) are prepared, but nothing is deployed. The everyday app stays an offline planner without an account; its only visible v3 change is a marker on today's date in the week picker. The current Android app implements the [v2 requirements](docs/V2_SPEC.md) across [five tasks](docs/V2_TASKS.md).

Dayflow is a personal weekly task planner. The first release is a small, offline Android app: choose a week, organize tasks by category, and mark them complete.

**Status:** foundation stage. A minimal Android app in [apps/mobile](apps/mobile) builds and installs ([implementation plan](docs/IMPLEMENTATION_PLAN.md) step 1) and opens on the weekly planner (step 3, in progress). The shared category catalog, task-input validation, week calculations and an offline task repository with Room/SQLite storage exist, with host tests. The weekly planner UI is implemented (week navigation, collapsible category groups, category-first task creation, a task editor, completion, deletion and swipe actions). Milestone v1.1 is implemented: compact header, deadlines, due overview, recurrence, Inbox, review and rescheduling, completion history, one local reminder per task, and an adaptive and themed launcher icon with a native splash (schema v4). The v1.1 host tests pass, and the new flows were checked on Android 8.0 and 16 emulators on 2026-12-06 (time-zone and DST changes and notification denial are host-tested only). Lists (standalone Lists and reusable Checklist templates, scheduling an item as a task and importing task titles; schema v5, D-42 to D-48) followed as an owner-approved pre-trial addition (verification: task audit [2026-12-06-lists-checklists](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-lists-checklists)). A second owner-approved pre-trial change (D-49 to D-58, schema v6) replaced the shortcut row with a bottom bar and a Profile menu, and added a relative week label, per-task checklists attached from Checklist templates (trips were removed), week-bounded deadlines and compact rows. It is implemented; verification: see the task audit [2026-12-06-navigation-task-checklists](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-navigation-task-checklists). Its layout defaults (P-33) are pending owner review. A third owner-requested change, the task flows (D-59 to D-69, schema v8, designed in the [interactive prototype](docs/task-flow-prototype.html)), is implemented: the bar is Inbox, Weekly and Profile with a Profile page, the date range opens a week picker on every week with locale ranges, a row tap opens task details, the editor has a collapsed More section and inline subtasks (templates on create only), typing is saved as a recoverable draft, and repeats can be Daily, Once per week or Choose days with no deadline. Recorded so far (task audit [2026-12-07-task-flows](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-07-task-flows)): host tests, the device acceptance classes on emulator-5554 (Android 16) and an en-US walk on an Android 16 emulator. The final device pass (task audit `evidence/005-final-device-pass.md`) also covered Android 8.0 (API 26) in en-GB, a device upgrade from an installed v6 build, the 360 dp, 200% text header recheck, the template sheet, a reminder tap and Inbox creation. Not yet run: API 32, en-GB on Android 16, the Saturday relocation on a device, landscape with the keyboard open in that run. Follow-up F001 (task dates in the device locale, recurrence pills, explicit reminders on a changed schedule, drafts while the checklist loads) was checked on a Pixel_8 emulator (API 36) in en-US, en-GB and bg-BG, light, dark and 360 dp at 200% text; API 26 and 32 were not run for it. A fourth change, the planner, picker and subtask shortcuts (D-70 to D-73, schema v9, from the approved prototype), is implemented: week, month and subtask swipes, a Dayflow date calendar in place of the Material3 date picker, and removable editor subtasks with Undo kept in the draft, with a gesture guard for edge-zone and second-finger drags (D-74) (verification is recorded in the task audit [2026-12-08-planner-shortcuts](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-08-planner-shortcuts); [TalkBack walkthrough passed on 2026-12-11](docs/ANDROID_UI_VERIFICATION.md#talkback-walkthrough)). Its layout defaults (P-34) are pending owner review. The planner's refined flows were exercised on an Android 16 emulator on 2026-12-03, and the deletion and swipe flows on 2026-12-04, but a full acceptance-criteria walkthrough is still pending. The everyday Android app has no backend connection; only the dev app's accounts and synchronization use the backend (V3-14 to V3-17). The backend supports email and Google accounts and the server side of synchronization. The migration of existing data (V3-17) is implemented in the dev app only. The specifications describe intended behavior, not shipped functionality. The approved Damson/Iris redesign and bottom editor actions in [the design guide](docs/DESIGN.md) are implemented and were checked on an emulator. Retry and editor validation at 200% text in landscape with Gboard (for Category, Gboard closes when focus moves to the read-only field; see P-16) were also checked on the emulator with the [device acceptance harness](#device-acceptance-harness), and the production app was checked by hand to stay left-to-right under an Arabic locale and Force RTL. [TalkBack walkthrough passed on 2026-12-11](docs/ANDROID_UI_VERIFICATION.md#talkback-walkthrough). V2 section 1 (D-76 to D-90, schema v10, [V2_SPEC](docs/V2_SPEC.md)) is implemented on the feature branch: Planned day with an optional time replaces the due date, Backlog replaces Inbox, tasks have High, Medium or Low priority, ordering is planned day, priority, time, and repeats can end on a date or after N occurrences. The copy and edge rules in P-37 and P-38 are agent defaults pending owner review. Verification: see the task audit 2026-12-12-2026-12-12-v2-scheduling. V2 section 2 (D-91 to D-98, schema v11, [V2_SPEC](docs/V2_SPEC.md)) is implemented on the feature branch: long-press Clone and Delete on task rows (Weekly, Backlog and the overview) and Clone, Convert to task and Delete on a saved task's subtasks, drag-handle subtask reordering with Move up and Move down, a "Complete open subtasks too?" choice on every manual completion path, and a collapsible Planned today overview. The reopen-on-add rule of D-53 is withdrawn (D-91). The Q1 and Q2 interpretations and the other agent defaults in P-39 are pending owner review. Verification: see the task audit 2026-12-12-v2-task-actions. Recorded: the full host suite (2158 tests), the shared-source check, the debug assembly and the full build with lint pass; the three new device acceptance classes and eight regression classes (175 tests) pass on an Android 16 emulator (API 36); an emulator walkthrough covered the menus, Clone, Convert to task with draft restore, reordering, the completion dialog from Weekly, swipe and a linked List item, the collapsed overview, light and dark themes, and 360 dp at 200% text. Not run: spoken TalkBack, an in-place upgrade from an installed v10 build (host migration tests only), API 26 and 32. The intermittent `EditorFocusAcceptanceTest` failure on `performScrollTo` (also on main) was later fixed in its test helper (task audit 2026-12-13-v2-goals-integration). V2 section 3 (D-99 to D-108, schema v12) is implemented on the feature branch: user-managed categories (Profile → Categories, with reassignment on delete), Search with filters, a stored Show completed toggle, and category collapse stored per category across weeks. Its agent defaults are in P-42, pending owner review. Verification: see the task audit 2026-12-13-v2-categories-search. V2 section 4 (goals, D-109 to D-114, schema v13, [V2_SPEC](docs/V2_SPEC.md)) is implemented and integrated with section 3: Profile → Goals with numeric targets (a unit and a manually updated current value) or a target number of completed linked tasks, a progress bar capped at 100% beside the actual totals, linking and unlinking tasks one row at a time through a link sheet that reuses section 3's search (moving a task from another goal asks first), and a Goal choice in the task editor. A "This and following" edit carries a deleted occurrence's goal to the row regenerated on the same date (D-114). Its agent defaults (P-43) were accepted by the owner on 2026-12-14; follow-up F001 added discard protection to the goal form (P-43 item 19), link-sheet failures shown inside the sheet with Dismiss and Retry, and an Edit goal bar inside the navigation insets (`GoalsAcceptanceTest` passed 9 of 9 on emulator-5556, and the Edit goal bar check passed in gesture and 3-button navigation, portrait and landscape, also at 360 dp with 200% text). Verification: see the task audit 2026-12-13-v2-goals-integration. On an Android 16 emulator (API 36) on 2026-12-13, the merged v12 build with populated data upgraded in place to v13 with all its data kept and no task linked to a goal; an emulator walkthrough covered Goals, the link sheet search, linking and moving, the editor Goal row, unlink and delete, rotation, both themes and 360 dp at 200% text (its two defects were fixed and rechecked); and all 25 device acceptance classes pass, including `GoalsAcceptanceTest`; on the final follow-up F001 build the full device suite passed again: 25 of 25 classes, 320 tests, on emulator-5556 on 2026-12-14. Not run: spoken TalkBack (only automated semantics checks and accessibility-tree inspection); Bulgarian (Cyrillic) search is host-tested only, not typed on the device. V2 section 5 (manual backup and restore, D-130 to D-149, no schema change, format version 2) is implemented and integrated: host tests pass (counts and commits in the task audit 2026-12-14-v2-backup-integration); an emulator walkthrough on a dedicated API 36 emulator passed (real pickers, restore into populated and clean installs, "Don't keep activities", rotation, both themes, both navigation modes, 360 dp at 200% text, denied notifications, exact alarms, post-commit recovery) and its one layout defect was fixed and rechecked; the 25 existing device classes passed 320 of 320 after reruns on an idle host (one pre-existing DateCalendar test is intermittent, see P-54) and `BackupRestoreAcceptanceTest` passed 4 of 4. Not performed: spoken TalkBack, cloud document providers, Bulgarian typing on a device and a provider I/O failure (the last two are host-tested). The owner accepted the P-50 to P-54 defaults and limits on 2026-12-14 (F001). The post-v2 smoke-test fixes (D-150 to D-157, schema v14, backup format 3) are implemented on the feature branch with host tests; their device acceptance and on-device checks are not recorded yet (see the task audit 2026-12-15-post-v2-smoke-fixes).

## First release

- Browse weeks, opening on the current week.
- Create, edit and delete tasks with a title, category and optional notes.
- Organize tasks in categories you manage (six defaults: Work Tasks, Personal Development, Fitness, Events, Shopping and Random); search every week and the Backlog; hide or show completed tasks.
- Complete and reopen tasks within their assigned week.
- Keep data locally across app restarts, without an account or connection.

Day-specific tasks can use title prefixes such as `[Mon]`. v1 has no separate day, label or scheduling feature.

## Documentation

| Document | Purpose |
| --- | --- |
| [Product specification](docs/PRODUCT_SPEC.md) | Product goal, boundaries and confirmed requirements |
| [v1 specification](docs/V1_SPEC.md) | Screen behavior, validation and acceptance criteria |
| [Android design and UX](docs/DESIGN.md) | Design reference, approved flows, implementation baseline and design acceptance; task-flow status and outstanding checks in the task audit |
| [Interactive prototype](docs/task-flow-prototype.html) | The design source for Android flows, copy and states; open it in a browser (D-59) |
| [Roadmap](docs/ROADMAP.md) | Priorities and version allocation |
| [v3 specification](docs/V3_SPEC.md) | v3 scope, acceptance criteria, owner decisions and risks (V3-01 specified it, V3-02 delivered the tooling, V3-03 the backend foundation, V3-04 backend email accounts, V3-05 Google and deletion, and V3-06 the planner model) |
| [v3 tasks](docs/V3_TASKS.md) | Ordered v3 implementation tasks with copy-ready Kordrun prompts |
| [v3 acceptance matrix](docs/V3_ACCEPTANCE.md) | Evidence for every acceptance criterion, and what the release stage still has to show |
| [Staging runbook](docs/STAGING_RUNBOOK.md) | Owner steps for private staging: preparation, deployment, checks, activation, phone upgrade and rollback |
| [Everyday activation](docs/V3_ACTIVATION.md) | The planned change that connects the everyday app, and its recovery; not applied |
| [Smoke test](docs/V3_SMOKE_TEST.md) | Owner checklist for the phone after activation |
| [Monorepo](docs/MONOREPO.md) | Repository layout, boundaries, tooling, API contract, CI and Kordrun strategy (workspace, contracts and CI delivered by V3-02; backend and local stack by V3-03, accounts by V3-04 and V3-05, planner model by V3-06) |
| [Contracts package](packages/contracts/README.md) | The OpenAPI 3.1 contract, examples and [planner conformance fixtures](packages/contracts/conformance) |
| [Authentication](docs/AUTHENTICATION.md) | Sign-in, linking, sessions and deletion: backend and dev app behavior |
| [Synchronization protocol](docs/SYNC_PROTOCOL.md) | Offline-first sync, conflicts and existing-data migration (implemented on the server and in the dev app) |
| [Architecture](docs/ARCHITECTURE.md) | Mobile foundation and later connected architecture |
| [Data model](docs/DATA_MODEL.md) | Implemented local schema v16 and storage rules |
| [Implementation plan](docs/IMPLEMENTATION_PLAN.md) | Small delivery steps and verification |
| [Decision log](docs/DECISIONS.md) | Confirmed choices and proposed defaults |
| [Agent guidance](AGENTS.md) | Product-wide scope and development conventions |
| [Android agent guidance](apps/mobile/AGENTS.md) | Android architecture rules and verification for `apps/mobile` |
| [Backend agent guidance](apps/backend/AGENTS.md) | Backend structure, commands, conventions, migrations and logging rules for `apps/backend` |
| [Optional Compose stack](infrastructure/local/README.md) | Docker Compose with PostgreSQL 18 and Mailpit for CI and optional isolated development; the primary local database workflow is in this README |
| [Pull request CI](docs/CI.md) | Path-aware Android and Backend checks and the required merge checks |

## Technology direction

Kotlin Multiplatform and Compose Multiplatform, initially targeting Android. From v3 the repository is a monorepo ([MONOREPO](docs/MONOREPO.md)): V3-02 added the pnpm workspace and `packages/contracts`, the shared OpenAPI contract (health, authentication, problem details and request IDs). V3-03 added the TypeScript/NestJS backend with PostgreSQL 18 and Prisma in `apps/backend` and an optional Compose stack in `infrastructure/local` (local development uses an external PostgreSQL 18 server); later releases add MCP integration (v4) and a React web client (v5). `apps/mobile` is the only client application.

iOS support is a future delivery target, not a current compatibility claim.

## Development

Use the user-level [Kordrun workflows](https://github.com/mmihaylov94/kordrun/blob/main/docs/USER_WORKFLOWS.md) for new tasks. Dayflow supplies its [project configuration](kordrun.config.json) and [Android verification procedure](docs/ANDROID_UI_VERIFICATION.md).

Pull requests targeting `main` run two path-aware workflows on the proposed commit, including drafts: **Android checks** (the Android build; required) and **Backend checks** (workspace, contract and backend checks, integration tests and a local stack smoke test). Both are required checks in the Protect main ruleset (completed by the owner on 2026-12-17). A change that touches only the other side's paths skips the build jobs and the gate still passes; changes under `.github/` run everything. See the [CI guide](docs/CI.md) for coverage and report artifacts. Agent guidance is split: [AGENTS.md](AGENTS.md) (product-wide), [apps/mobile/AGENTS.md](apps/mobile/AGENTS.md), [apps/backend/AGENTS.md](apps/backend/AGENTS.md) and [packages/contracts/AGENTS.md](packages/contracts/AGENTS.md).

## Workspace setup (Node and pnpm)

Needed only for `packages/*`, the boundary check and the backend. The Android build needs neither Node nor pnpm.

- **Node 26 LTS**, pinned in `.node-version` (26.15.0); `package.json` requires `>=26.0.0 <27`.
- **pnpm 11.29.1**, pinned by `packageManager` in `package.json`. Any pnpm 10 or newer switches to it automatically, or install pnpm 11 directly. Node 25 and later ship without Corepack.

Run these from the repository root:

```sh
pnpm install --frozen-lockfile                 # install exactly what pnpm-lock.yaml records
pnpm run boundaries:check                      # no application imports another application's internals; packages import no application
pnpm --dir packages/contracts run check        # contract preflight, typecheck, lint, example validation and tests
node .github/ci/lint.mjs                       # workflow lint and CI script tests; needs Go, and Git Bash on Windows
```

### Backend (`apps/backend`)

After the install above, run the backend checks. None needs Docker locally; the integration tests run against the external PostgreSQL 18 server described in [Local development database](#local-development-database-external-postgresql-18) below. These are Windows Command Prompt commands from the repository root:

```bat
pnpm --dir apps\backend run lint
pnpm --dir apps\backend run typecheck
pnpm --dir apps\backend run test
pnpm --dir apps\backend run build
pnpm --dir apps\backend run test:integration:external
pnpm run infra:validate
```

`test` runs unit and contract tests, including the shared planner invariants and ordering cases, without a database. `test:integration:external` needs the configuration below. `infra:validate` checks the optional Compose stack statically and, without Docker, prints `SKIPPED: docker compose config` and passes.

### Local development database (external PostgreSQL 18)

The primary local workflow uses an owner-hosted PostgreSQL server and no container runtime (P-62 as revised on 2026-12-18, [D-169](docs/DECISIONS.md)). CI uses Testcontainers and Docker Compose instead and needs none of this.

**Server.** PostgreSQL **18** (the integration tests refuse any other major) with exactly two databases and two roles. The role `dayflow` owns the database `dayflow` (persistent development data) and the role `dayflow_test` owns the database `dayflow_test` (integration tests only, disposable). Neither role has SUPERUSER, CREATEDB or CREATEROLE, and the repository never asks for administrative credentials.

**Minimum permissions.** Each role owns its database, which is all the backend and the tests need: the app and `prisma migrate deploy` use `dayflow`, and the tests create and drop their own `dft_` schemas in `dayflow_test`. A server administrator should also revoke CONNECT from PUBLIC on both databases, so that each role reaches only its own database (`dayflow_test` cannot open `dayflow`, and the reverse):

```sql
REVOKE CONNECT ON DATABASE dayflow FROM PUBLIC;
REVOKE CONNECT ON DATABASE dayflow_test FROM PUBLIC;
```

**Environment variables** (validated at startup; placeholders in `apps/backend/.env.example`, the real values only in the git-ignored `apps/backend/.env`):

| Variable | Use |
| --- | --- |
| `DATABASE_URL` | Required. The `dayflow` development database: `db:migrate`, `db:status`, `db:check` and `start`. |
| `TEST_DATABASE_URL` | Required for the integration tests. The `dayflow_test` database. Query parameters allowed: `sslmode`, `sslrootcert`, `uselibpqcompat`, `connect_timeout`, `application_name`. |
| `AUTH_SECRET`, `REGISTRATION_EMAILS` | Required for startup. Generate 32 random bytes as hex and list invited addresses separated by commas. |
| `SMTP_HOST`, `SMTP_FROM` | Required SMTP hostname and sender address. Use the [Lenovo Mailpit setup](docs/MAILPIT.md). |
| `SMTP_PORT`, `SMTP_SECURITY` | Defaults are 1025 and required STARTTLS. Use `plain` for the loopback tunnel or `tls` for implicit TLS. |
| `SMTP_USER`, `SMTP_PASSWORD` | Optional pair, only with TLS. |
| `HOST`, `PORT` | Optional. Default `127.0.0.1` and `3000`. |
| `LOG_LEVEL` | Optional. Default `info`. |
| `READINESS_TIMEOUT_MS` | Optional. Default `2000` (1 to 60000). |

**Set up** (Command Prompt, repository root):

```bat
if not exist apps\backend\.env copy apps\backend\.env.example apps\backend\.env
```

Edit `apps\backend\.env`: replace `<host>` and `<password>` in both URLs. For an existing file, append the [auth and mail settings](docs/MAILPIT.md) before starting the backend. A copy left unedited fails fast. Never commit this file. A Kordrun task worktree needs no `.env` of its own: when `TEST_DATABASE_URL` is set neither in the environment nor in the worktree's `.env`, the tests read it from the main checkout's `apps\backend\.env`. Only the test URL is taken from there; `DATABASE_URL` is never inherited, so a worktree cannot start or migrate against the development database by accident.

**First migration and start.** Apply migrations to the development database only from `main`, after a change that adds them has merged; never from a task branch (before the merge the evidence is the `dayflow_test` runs). The exact procedure, with the checks and how to stop the backend, is in [apps/backend/AGENTS.md](apps/backend/AGENTS.md#databases). Once migrated, `/health/live` and `/health/ready` on `127.0.0.1:3000` answer 200 while the database is reachable (`/health/ready` answers 503 `not_ready` otherwise).

**Integration tests.**

```bat
pnpm --dir apps\backend run test:integration:external
```

It runs the same suite that CI runs, against `dayflow_test` only (migrations, idempotency, fresh versus migrated schema, drift detection, accounts, planner isolation and concurrency, PostgreSQL ordering, row locks, readiness and the contract checks). Safety guarantees, all checked before anything destructive happens and all failing closed:

- The mode is explicit (this command), `TEST_DATABASE_URL` is required, and `DATABASE_URL` is never a fallback.
- The URL names the database `dayflow_test` and the role `dayflow_test`, and SQL confirms the connected database and role and PostgreSQL 18 before anything is created. A target equal to, or on the same host, port and database as, the development one is refused.
- Each run works only in its own generated run schemas (`dft_<12 characters>_m`, `_f` or `_x<n>`) inside `dayflow_test`, and tests change only those schemas. The only schema drop, and the only cleanup, drops such a schema owned by `dayflow_test`, after checking that nothing outside it depends on it or owns one of its objects; other `dft_` schemas, such as `dft_backup`, are never dropped. The development database is never touched, and no third database is created.
- A PostgreSQL advisory lock stops two runs, also from different worktrees, from interfering; a second run waits for it.
- Readiness failure is simulated with a local TCP proxy; the server is never stopped.
- Errors and Prisma output are redacted: no URL, host, port, password or foreign user name is printed.

**Troubleshooting.**

- *Connectivity.* The PostgreSQL 18 client tools are at `"C:\Program Files\PostgreSQL\18\bin\psql.exe"`. Check a URL's host, port and role without printing the password, for example `"C:\Program Files\PostgreSQL\18\bin\psql.exe" -h <host> -p 5432 -U dayflow_test -d dayflow_test -c "select current_database(), current_user"`.
- *SSL.* node-postgres, used by the app and the tests, connects without TLS unless the URL asks for it, even when the server offers TLS. Add `?sslmode=require&uselibpqcompat=true` to both URLs (`psql` defaults to `sslmode=prefer` and does encrypt). This is tested: a full external integration run passed 9 of 9 with that suffix, and node-postgres negotiated TLS 1.3. Without it the connection works but the session is not encrypted.
- *A run waiting.* A run that pauses before it starts is waiting for the advisory lock, held by another integration run. It waits up to 15 minutes (`DAYFLOW_INTEGRATION_LOCK_TIMEOUT_MS` changes the limit). Wait for the other run, or end it.
- *Away from the network.* The integration tests fail, they never skip, when the server is unreachable or the configuration is missing or unsafe, so `backend-test-integration` fails off the owner's network.
- *A non-empty `public` schema in `dayflow_test`.* The run stops and lists the objects; the inspection and clean-up commands are in [apps/backend/AGENTS.md](apps/backend/AGENTS.md#integration-tests).

**Local versus CI.**

| | Local | CI (Backend checks) |
| --- | --- | --- |
| Database | The external server's `dayflow` and `dayflow_test` | A throw-away Testcontainers PostgreSQL 18 (`test:integration:container`) and the Compose stack |
| Docker | Not needed | Used |
| Fresh-versus-migrated comparison | `dft_` schemas in `dayflow_test` | The same suite, plus a database-level `pg_dump` comparison in `public` |
| Mail capture | [Server Mailpit over a private tunnel](docs/MAILPIT.md) | Mailpit in the Compose smoke |
| Missing database | The run fails | Not applicable |

### Optional Compose stack

`infrastructure/local` holds a Docker Compose stack with PostgreSQL 18 and Mailpit. It is optional: CI runs it in **Local stack smoke**, and a machine that has Docker (Docker Compose v2) can use it for isolated development. It is not the local workflow above, and the V3-03 development machine has no Docker, so its commands ran only in CI. The CI smoke exercises verification through Mailpit. The external test suite captures messages in memory. The commands, ports and checks are in [infrastructure/local/README.md](infrastructure/local/README.md).

## Mobile app setup

Verified on 2026-12-02 on Windows 11, with Android Studio Rabbit 2 (2026.2.2) and a Pixel 8 emulator running Android 16 (API 36, x86_64). The command-line build, install and launch have been verified. Android Studio's log shows it synced the project successfully, but running the app from Studio has not been checked.

### Prerequisites

- **Android SDK** with `ANDROID_HOME` set, or an `sdk.dir` entry in `apps/mobile/local.properties`. Android Studio creates that file when it opens the project.
- **Android SDK Platform 37.1** for compiling. If the SDK licenses are accepted, the first build installs it automatically. Build Tools 36.0.0 is also required; it is the AGP 9.4 default.
- **A device or emulator** running Android 8.0 (API 26) or newer.
- **Any JDK 17–27** to start the Gradle wrapper. This is usually `JAVA_HOME`; Android Studio's bundled JBR works.

You don't need to install JDK 21 separately. The build itself always runs on JDK 21, as pinned in `gradle/gradle-daemon-jvm.properties`. Gradle uses an installed JDK 21 or downloads one through the foojay resolver.

### Build, install and launch

Run these from `apps/mobile` in Command Prompt. In Git Bash, use `./gradlew`.

```bat
.\gradlew.bat :androidApp:assembleEverydayDebug :androidApp:assembleDevDebug
.\gradlew.bat build
.\gradlew.bat :androidApp:checkMergedManifests
.\gradlew.bat :composeApp:checkSharedSources
```

`build` runs lint on both debug variants, assembles every variant, checks the merged manifests and the shared code, runs the host tests and compiles the device-test APK. The last two commands run one check on its own. Install and launch commands for each app are in [Commands for Windows Command Prompt](#commands-for-windows-command-prompt).

`./gradlew :composeApp:testAndroidHostTest` runs the shared `commonTest` tests and the Robolectric database tests on the JVM host; results are written to `composeApp/build/test-results/testAndroidHostTest/`. See [Running the database tests](#running-the-database-tests). `build`, which runs this command, was last verified on 2026-12-06 on Windows 11 with the JDK 21 daemon toolchain (958 host tests across 63 suites, 0 failures, 0 skipped, [2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md](https://github.com/mmihaylov94/dayflow/blob/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md); lint 0 errors with 3 warnings: OldTargetApi, and VectorPath and VectorRaster on the supplied splash mark; verified on the trial-readiness snapshot, together with `assembleAndroidDeviceTest`).

### Build channels

`androidApp` builds two apps from the same code (D-194, [V3_SPEC](docs/V3_SPEC.md#8-development-safety-and-activation)). They install side by side, and Android keeps their databases, preferences, alarms and notifications apart.

| | everyday | dev |
| --- | --- | --- |
| Application ID | `app.dayflow` | `app.dayflow.dev` |
| Name and icon | Dayflow, existing icon | Dayflow Dev, existing icon with a DEV badge |
| Version name | `0.1.0` | `0.1.0-dev`, also shown for its backups in the restore preview |
| Accounts flag (`ACCOUNTS_ENABLED`) | off until V3-19 (D-166) | on |
| `INTERNET` permission | no | yes |
| Backend URL (`BACKEND_BASE_URL`) | empty | `dayflow.dev.backendUrl` |
| Variants | `everydayDebug`, `everydayRelease` | `devDebug`, `devRelease` |
| Debug APK (under `apps/mobile`) | `androidApp/build/outputs/apk/everyday/debug/androidApp-everyday-debug.apk` | `androidApp/build/outputs/apk/dev/debug/androidApp-dev-debug.apk` |

Release APKs are unsigned, because no release signing is configured. Both debug APKs use the machine's debug key, so an everyday debug build updates an existing `app.dayflow` debug installation from the same machine in place. Dev starts empty and never reads the everyday data.

**Backend URL.** Only the dev app uses the backend, for accounts and synchronization (V3-14 to V3-16); planning works offline in both apps. The default is `http://10.0.2.2:3000`, the development machine's port 3000 as an Android emulator reaches it. Set another absolute `https` URL, without credentials, with `-Pdayflow.dev.backendUrl=...` or a `dayflow.dev.backendUrl=...` line in `%USERPROFILE%\.gradle\gradle.properties` (not in the repository). An invalid URL fails dev builds only. Plain `http` is accepted only for `10.0.2.2`; any other host needs `https`.

**Accounts in dev.** Profile in Dayflow Dev has a "Dayflow account" card for registering, signing in, synchronizing and signing out. Log out in Dayflow Dev removes the account's data from the device. For Google sign-in, set the [Web client ID](docs/GOOGLE_SETUP.md) with `dayflow.dev.googleServerClientId`, in the same two ways as the URL. Without it, the app says that Google sign-in isn't set up. To check the screens on an emulator with captured mail and test Google identities, use the [live backend for the emulator](apps/backend/AGENTS.md#live-backend-for-the-emulator-sign-in-check).

**Manifest check.** `checkMergedManifests` reads the final merged manifest of every variant, including what dependencies add. Everyday fails on `INTERNET`, on a changed application ID and on any permission, runnable component or startup initializer that differs from the approved baseline in `androidApp/build.gradle.kts`. For each component, the baseline also holds the exported state, permission and intent filters. Dev must have its own ID, name, version suffix and `INTERNET`, must keep the approved components and Android permissions, and must not declare names in the everyday namespace. Everyday also fails on network or backup attributes, and on an HTTP engine or Google sign-in library among its resolved dependencies. Dev must have exactly the approved network security config and backup rules. The check runs in `build` and before an APK is packaged, so a violating APK is not produced.

### Commands for Windows Command Prompt

Start in the repository folder. `adb` is in the Android SDK's `platform-tools` folder. List the devices, then set the serial of the one to use; Gradle reads `ANDROID_SERIAL` too.

```bat
cd apps\mobile
adb devices
set "ANDROID_SERIAL=YOUR_SERIAL"
```

**Everyday (Dayflow).** Before updating it, open Dayflow and [export a backup](#backing-up-and-restoring-your-data). The install replaces the app and keeps its data. If it fails with a signature error, stop: do not uninstall the app, because that deletes its data.

```bat
.\gradlew.bat :androidApp:assembleEverydayDebug
adb -s %ANDROID_SERIAL% install -r androidApp\build\outputs\apk\everyday\debug\androidApp-everyday-debug.apk
adb -s %ANDROID_SERIAL% shell am start -n app.dayflow/app.dayflow.MainActivity
```

**Dev (Dayflow Dev).** The launch component keeps the `app.dayflow` class name.

```bat
.\gradlew.bat :androidApp:assembleDevDebug
adb -s %ANDROID_SERIAL% install -r androidApp\build\outputs\apk\dev\debug\androidApp-dev-debug.apk
adb -s %ANDROID_SERIAL% shell am start -n app.dayflow.dev/app.dayflow.MainActivity
```

**Both side by side.** This builds and installs both; the second command lists the two packages.

```bat
.\gradlew.bat :androidApp:installEverydayDebug :androidApp:installDevDebug
adb -s %ANDROID_SERIAL% shell pm list packages app.dayflow
```

**Remove only dev.** Name `app.dayflow.dev` in full. Never uninstall `app.dayflow`: that deletes your planner data.

```bat
adb -s %ANDROID_SERIAL% uninstall app.dayflow.dev
```

**Another dev backend URL.** Build with the property, then install dev as above.

```bat
.\gradlew.bat :androidApp:assembleDevDebug -Pdayflow.dev.backendUrl=https://dev.example.com
```

APKs left in `androidApp\build\outputs\apk\debug` are from before the build channels; do not install them.

### Android Studio

Open `apps/mobile`, not the repository root, and run the `androidApp` configuration. The default build variant is `everydayDebug`, so Run installs or updates the everyday app; to run Dayflow Dev, choose `devDebug` under Build > Select Build Variant first. Android Studio Panda and later read the daemon JVM criteria file. The Gradle JDK setting (Settings > Build, Execution, Deployment > Build Tools > Gradle) should show the daemon toolchain, so the IDE and the terminal use the same JDK 21.

### JDK alignment

- **Launcher JVM.** `JAVA_HOME` starts the wrapper. On the verification machine this is Android Studio's JBR 25.0.4.1, which Gradle 9.8 supports.
- **Daemon JVM.** The build runs on JDK 21 from the criteria file, which takes precedence over `JAVA_HOME`. On the verification machine this was Temurin 21.0.7.
- **Checking it.** `.\gradlew.bat --version` reports `Daemon JVM: Compatible with Java 21`. `.\gradlew.bat -q javaToolchains` marks the JDK in use as `Current JVM`.
- **Why 21.** It is the LTS that Android Studio's own project template pins. AGP 9.4 also has a JDK 25 build warning that was fixed only in AGP 9.5.
- **Changing it.** Run `.\gradlew.bat updateDaemonJvm --jvm-version=<N>`.
- **Bytecode.** Kotlin and Java output targets JVM 11 regardless of the build JDK.

### Pinned versions

Versions are pinned in `gradle/libs.versions.toml`, plus the wrapper, which carries a distribution checksum.

| Component | Version | Compatibility constraint |
| --- | --- | --- |
| Gradle | 9.8.1 | Highest Gradle that Kotlin 2.5.0 fully supports; AGP 9.4 requires at least 9.6.0 |
| Android Gradle Plugin | 9.4.1 | Highest AGP that Kotlin 2.5.0 fully supports; Android Studio 2026.2.2 supports up to 9.5; Compose 1.13 requires at least 9.1.0 |
| Kotlin (+ Compose compiler plugin) | 2.5.0 | Latest stable |
| Compose Multiplatform (runtime, foundation, ui, material3) | 1.13.0 | Requires compileSdk 37.1 and minSdk 24 or higher |
| androidx.activity:activity-compose | 1.13.0 | Requires compileSdk 36 or higher |
| androidx.core:core-splashscreen | 1.2.0 | Native splash from API 26 to 36 (androidApp only); latest stable 1.x |
| foojay-resolver-convention | 1.0.0 | Provisions the daemon JDK when it is missing |
| Room (runtime, compiler, Gradle plugin) | 2.8.5 | Latest stable 2.x; needs compileSdk 34+ and AGP 8.4+. Room 3 was deferred (decision D-18) |
| KSP | 2.3.14 | Runs the Room compiler (`kspAndroid`). KSP2 is decoupled from the Kotlin version and needs Kotlin Gradle plugin 2.2.10+ |
| androidx.sqlite:sqlite-framework | 2.7.1 | Provides `AndroidSQLiteDriver` (platform SQLite, no native libraries); released with Room 2.8.5 |
| kotlinx-coroutines (core, test) | 1.11.0 | Required by Ktor 3.6.3, the HTTP client of the v3 accounts work (D-199); Room 2.8.5 needs 1.8.1+ |
| kotlinx-datetime | 0.8.0 | Pinned exactly; works with the standard library's `kotlin.time.Instant`/`Clock` (Kotlin 2.1.20+) |
| kotlinx-serialization-json (+ Kotlin serialization plugin) | 1.13.0 (plugin 2.5.0) | Backup codec (v2 section 5) in shared code. Pinned exactly; latest stable, built with Kotlin 2.4.10 and used with the Kotlin 2.5.0 compiler plugin, which shares the Kotlin version. No minification is configured, so no keep rules are needed |
| Robolectric (test only) | 4.18.1 | Runs the real Room/SQLite tests on the JVM host; supports SDK 24–37 |
| androidx.test:core (test only) | 1.7.0 | Provides `ApplicationProvider` for the Robolectric tests |
| androidx.test:runner (device test only) | 1.7.0 | `AndroidJUnitRunner` for the device acceptance harness |
| androidx.test.ext:junit (device test only) | 1.3.0 | JUnit4 rules and runner for the device acceptance harness |
| org.jetbrains.compose.ui:ui-test-junit4 (device test only) | 1.13.0 | Compose UI test rule for the harness; resolves to the androidx Compose UI test artifact at the app's Compose UI version |
| org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose | 2.9.6 | JetBrains lifecycle line Compose Multiplatform 1.13.0 uses; shared ViewModel. On Android it resolves to Google `androidx.lifecycle:lifecycle-viewmodel-compose` 2.10.0, the lifecycle version the app already used |
| compileSdk / targetSdk / minSdk | 37.1 / 36 / 26 | targetSdk matches the tested Android 16 device; minSdk 26 provides `java.time`, so date libraries need no desugaring |

Gradle 9.9.x and AGP 9.5.x were newer than these versions but outside Kotlin 2.5.0's fully supported range.

### Project layout

- `composeApp`: a Kotlin Multiplatform library (`com.android.kotlin.multiplatform.library`) that contains the shared Compose UI in `src/commonMain`. Test-only device acceptance tests are in `src/androidDeviceTest`.
- `androidApp`: the Android application module. It holds `MainActivity` (splash, reminder permissions, open-task intents), `DayflowApplication`, the [build channels](#build-channels), the launcher icon and splash resources, and uses AGP 9's built-in Kotlin. Dev-only files are in `src/dev`.
- The reminder runtime (alarms, notifications, receivers) is in `composeApp/src/androidMain/.../reminder`.
- `composeApp/schemas`: the exported Room schema JSON, committed. The build regenerates it, so a schema change shows up in `git status`.

AGP 9 doesn't allow the Kotlin Multiplatform plugin and the Android application plugin in the same module. That is why the app is split into these two modules.

### Using the planner

The app opens on the current week. Swipe the header or the task panel sideways to change weeks, or tap the date range to open the week picker (a Monday-first month calendar with ISO week numbers; each row is one week). Tasks are grouped under your category headers, each showing completed/total; tap a header to collapse or expand it. Categories start expanded, and a collapsed category stays collapsed in every week and after a restart. The magnifier ("Search tasks") opens Search: type to match titles, notes and subtasks in every week and the Backlog, or use Filters (category, priority, status, scheduling, planned day). The eye ("Show completed tasks") hides or shows completed tasks on Weekly and the Backlog and is remembered. To add a task, tap the plus button ("Add task") and choose a category, or tap a header's own plus button. Tap a task to open its details (notes, or subtasks you can tick), then "Edit task" to change its title, category and notes or subtasks and, under More, its week, due date, repeat and reminder; tap its checkbox to complete or reopen it. Completing a task that still has open subtasks asks "Complete open subtasks too?" ("Complete all", "Keep subtasks open" or Cancel). Press and hold a task row for Clone and Delete (Clone opens an unsaved copy), and press and hold a subtask on the details page for Clone, Convert to task and Delete. What you type in the editor is saved as a draft that comes back if the app is killed. Cancel or Back asks before discarding unsaved changes. To delete a task, tap the trash button ("Delete task") at the top right of its editor, or swipe its row from right to left; both ask "Are you sure you want to delete?" and deleting cannot be undone. Swipe a row from left to right to complete it (asking about open subtasks), or to reopen it if it is already completed. The Planned today heading collapses and expands the overview, whose rows swipe and hold like the others. A swipe counts only when dragged past 40% of the row width. With gesture navigation, a drag that starts at the very edge of the screen may go Back instead.

The bottom bar switches between **Backlog** (tasks without a week, named Inbox before v2 section 1, D-81; "Add to Backlog", "Schedule" and a collapsed Completed section) and **Weekly**. **Profile** is a page (a "Dayflow user" card) with **Lists**, **Completion history** (completed tasks, newest first; tap to open), **Review unfinished tasks** (unfinished tasks from earlier weeks; select some and "Move N to…" a chosen week) and **Goals** (numeric or completed-task goals with progress and linked tasks; **Link task** searches your tasks as Search does). **Categories** lets you add, edit (name, icon and one of eight colours), reorder (drag the handle or use Move up and Move down) and delete categories; deleting one that is in use asks where to move its tasks. Profile settings is disabled, and so is Log out in everyday. In the editor, **Reminder** sets one notification per task (date, then time). On Android 13 and later Dayflow asks for notification permission once. Without exact-alarm access (the default on Android 14 and later) a notice says reminders may arrive up to an hour late, with **Allow exact timing**. In the editor, choose Notes or Subtasks; a new task can start its subtasks from a Checklist template made under Lists (the items are copied), and ticking the last subtask on the details page completes the task. A repeating task needs a week and can have no deadline: Daily, or Weekly as Once per week or on chosen days (Choose days). A Daily or Choose-days repeat created in the current week starts on the first chosen day from today on. A task with a week can only have a deadline inside that week. The app needs no network.

### Backing up and restoring your data

Dayflow keeps everything on the device, so uninstalling it or losing the phone loses your tasks unless you have a backup. The backup format is final (version 3 since the category colors; [BACKUP_FORMAT](docs/BACKUP_FORMAT.md)); files from the provisional first build and version 2 files are still restorable (their categories restore with the default Plum color).

1. Open **Profile → Backup and restore** and tap **Export backup**. Choose where to save `dayflow-backup-YYYY-MM-DD.json` (a folder you control, a USB drive or a private cloud folder). The file is not encrypted: anyone who can open it can read your tasks, notes, lists and reminders. Make a new backup after important changes.
2. To restore, open **Profile → Backup and restore**, tap **Restore from backup** and choose the file. Dayflow checks it first; a damaged, incomplete or unsupported file is refused and nothing changes. In the dev app, once the device belongs to an account, a restore replaces the data of the whole account on every device, after a confirmation (V3-17).
3. Check the counts in the preview, tap **Replace data…** and confirm **Replace data**. Everything currently in Dayflow on this device is replaced, including any unsaved task draft. There is no merge.
4. When "Data restored" shows, tap **Done**. Notification and alarm permissions are not in the backup: if the result asks you to allow notifications, do so, or open settings, so reminders appear.
5. If a restore fails, "Your data hasn't changed." Copy the file again from where you kept it, or use an older backup.
6. If Dayflow closed right after a restore, or "Data restored. Reminders will update the next time Dayflow opens." shows, open Dayflow again: it finishes updating the reminders, and "Backup restored" shows once. Your data was already restored.

### Local database

Tasks are stored in a Room database. On a device it is `/data/data/app.dayflow/databases/dayflow.db`: app-private and removed on uninstall. `DayflowApplication` still creates the repository lazily, but the planner's first week observation at launch opens the database. The schema is version 16; upgrading is non-destructive, and an older APK cannot open a v16 database. The reminder scheduling record is in app-private SharedPreferences. Database files (`*.db`, `*.db-journal`, `*.db-shm`, `*.db-wal`) are ignored by Git.

### Running the database tests

```powershell
.\gradlew.bat :composeApp:testAndroidHostTest                           # common tests and Robolectric Room/SQLite tests
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*'  # data-layer tests only
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'  # planner tests only
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.backup.*'   # backup package tests only (see "Backup tests" below)
```

- **What runs.** `testAndroidHostTest` runs the shared `commonTest` tests and the Robolectric tests in `androidHostTest`, which use a real file-backed SQLite database. The `app.dayflow.data.*` filter selects the Robolectric storage classes plus the pure `TaskMappingTest`. The `app.dayflow.planner.*` filter selects the shared planner tests (ViewModel and pure helpers, run without Robolectric) plus one Robolectric test of the ViewModel against the real repository.
- **JDK.** The Robolectric tests need a Java 21 test JVM, which the pinned daemon toolchain already provides. Lowering that pin would break them.
- **First run.** Robolectric downloads its Android 16 runtime jar (about 220 MB) from Maven Central into `~/.m2/repository` (`%USERPROFILE%\.m2` on Windows), so the first run needs network access.
- **SDK.** `composeApp/src/androidHostTest/resources/robolectric.properties` pins SDK 36.
- **Backup tests (V2 section 5).** `app.dayflow.backup.*` holds the codec, validation, both frozen fixtures (`BackupV2FixtureTest`, `LegacyV1FixtureCompatibilityTest`), the table inventory, `RestoreCommitOrderTest` and the view-model tests; `app.dayflow.data.*` holds `DataEpochWriteCheckTest` and `WriteHelperGateTest` (a source scan that every planner write goes through `PlannerWriter`, which checks the data epoch and opens the change-capture context). Editor baselines and conflicts (V3-13) are covered by `EditorMergeTest`, `EditorMergeRepositoryTest`, `WeeklyPlannerEditorConflictTest` and, on a device, `EditorConflictAcceptanceTest`. Change capture (V3-12) is covered by `SyncCaptureTest`, `WriteGroupsTest`, `GeneratedIdsTest`, `SyncStatementsTest`, `CaptureOffParityTest` and `TaskMigrationV16Test`, by `CaptureOnSuite`, which repeats the repository tests with capture on, and on a device by `SyncCaptureDeviceTest`; the reminder-side restore tests (`RestoreRecoveryTest`, `ReplaceDataReminderTest`, `RestoreWhileCheckRunningTest`, `RunReminderChecksSurvivesRestoreTest`) are under `app.dayflow.reminder.*`, and `PlannerRestoreRaceTest` and `OtherViewModelsEpochResetTest` cover the planner and the Lists, Goals and Categories view models. The device class `BackupRestoreAcceptanceTest` (a slowed restore, the picker round trips and "Don't keep activities") is in the device suite and passed 4 of 4 on API 36 (restore held in flight across activity recreation, Back ignored, the result, the draft once, Back as Done, targets of at least 48 dp, focus on titles); the 25 existing classes passed 320 of 320 after reruns on an idle host (one pre-existing DateCalendar test is intermittent, see P-54).
- **Results.** They are written to `composeApp/build/test-results/testAndroidHostTest/`.
- **Limits.** Robolectric's SQLite is not the device's SQLite. Device verification of storage is still pending.

### Device acceptance harness

`composeApp/src/androidDeviceTest` holds test-only instrumented tests that run the real Dayflow UI in a test host activity (`AcceptanceHostActivity`) with `FakeTaskOperations` failure controls. Nothing from it is in the app's APKs (checked on the debug APK). `build` compiles the test APK (`assembleAndroidDeviceTest`) but does not run it, and CI does not run it either. Run it manually on an emulator. The test APK also contains the shared `commonTest` tests, so always filter by class rather than using `connectedAndroidDeviceTest`.

```powershell
.\gradlew.bat :composeApp:assembleAndroidDeviceTest
adb -s <serial> install -r -t composeApp\build\outputs\apk\androidTest\composeApp-androidTest.apk
adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
adb -s <serial> uninstall app.dayflow.composeapp.test
```

- **Classes.** `RetryAcceptanceTest` (load, save on create and edit, delete from the editor and the list, completion; run at font scale 1.0 in portrait), `EditorValidationAcceptanceTest` (Notes with 10,001 characters and a scripted Category rejection), `HeaderSemanticsAcceptanceTest` (the compact header's semantics and the week picker), `DateCalendarAcceptanceTest` (replaces `MondayFirstDatePickerAcceptanceTest`: the Dayflow date calendar is Monday-first, bounded to the task's week, and has "Use date" and "Next"), `NavigationSemanticsAcceptanceTest` (the Profile tab and page, with Profile settings and Log out disabled (Categories is enabled since v2 section 3), and Review enabled when empty), `CompactRowAcceptanceTest` (the trailing weekday on a long title at 200% text) `HarnessSmokeTest` and, for the task flows, `PlannerShortcutsAcceptanceTest` (week, month and subtask swipes, the Weekly tab, subtask removal and Undo), `SubtaskImeAcceptanceTest`, `WeekdayChipSemanticsAcceptanceTest`, `TaskDetailSemanticsAcceptanceTest`, `EditorFocusAcceptanceTest`, `ProfileSemanticsAcceptanceTest`, `RepeatPillsAcceptanceTest` and `WeekPickerSemanticsAcceptanceTest`, and for V2 section 2 `TaskActionsAcceptanceTest` (task menus on Weekly, Backlog and Planned today, custom actions, Back dismissal, gesture arbitration and the overview header), `SubtaskReorderAcceptanceTest` (handle drag, auto-scroll with the keyboard closed and open, Move up and Move down, focus kept, second-finger cancel) and `CompletionDialogAcceptanceTest` (the three outcomes from checkbox and swipe, the Backlog dialog, and the details subtask row's semantics, menu and Undo bar), and for V2 section 3 `CategoryManagementAcceptanceTest` (Profile → Categories, validation, rename, handle drag and Move up/down actions, delete with a replacement), `SearchFilterAcceptanceTest` (Search from Weekly and the Backlog, filters, badge, Clear all, results round trip with the scroll position kept, empty state), `VisibilityAcceptanceTest` (the Show completed switch on both headers and the stored category collapse) and `OverviewCategoryAcceptanceTest` (each Planned today and Past planned day row's category line, live after a rename and a delete with a replacement, "Unknown category", no category line on ordinary Weekly rows, and the Delete dialog's impact notice), and for V2 section 4 `GoalsAcceptanceTest` (create a goal, link through search with the search field focused, see progress, unlink and delete keeping the task, and move a task from another goal after the confirmation, where Cancel keeps it, and, at 360 dp with 200% text, the goal type as two radio rows; since follow-up F001 also a changed form asking "Discard changes?" before closing, the form locked while saving and a failed save keeping its values with focus on Save, link failures and a missing task shown inside the sheet with Dismiss and Retry, a link failure and its Retry keeping the search, the active filter and the scroll position, and the Edit goal bar inside the safe area, also at 360 dp with 200% text; 9 tests, which passed 9 of 9 on emulator-5556 in follow-up F001). On 2026-12-13 on emulator-5554 (API 36), the 23 classes run then passed (305 tests), `EditorValidationAcceptanceTest` with its preconditions. Later on 2026-12-13 on emulator-5556 (API 36), all 25 classes passed (main's 24 plus `GoalsAcceptanceTest`), including `GoalsAcceptanceTest` (3 tests) and `EditorValidationAcceptanceTest` with its preconditions (font scale 2.0, landscape, Gboard) (task audit 2026-12-13-v2-goals-integration). On 2026-12-14 on emulator-5556 (API 36), on the final follow-up F001 build, all 25 classes passed again (320 tests), with `GoalsAcceptanceTest` at 9 tests; `GestureGuardAcceptanceTest`'s edge-zone tests now start on the Search button and the Show completed toggle, which sit in the edge zones of the v2 section 3 header. Verified on 2026-12-12 on emulator-5554 (API 36): the three V2 section 2 classes (39 tests) and the regression classes `GestureGuardAcceptanceTest`, `PlannerShortcutsAcceptanceTest`, `TaskDetailSemanticsAcceptanceTest`, `CompactRowAcceptanceTest`, `SubtaskImeAcceptanceTest`, `RetryAcceptanceTest`, `HeaderSemanticsAcceptanceTest` and `EditorFocusAcceptanceTest` pass (175 tests in all); `EditorFocusAcceptanceTest` then failed intermittently on `performScrollTo`, also on main. The cause: a new editor shows the keyboard late, and the keyboard shrank the form between `expandMore()`'s scroll and its click, so the click missed More. `expandMore()` now waits for the keyboard to settle, checks More's state after each click and re-clicks only a missed click (at most 3 clicks), failing if More never opens; it passed 10 of 10 on 3 consecutive runs (task audit 2026-12-13-v2-goals-integration).
- **Preconditions for `EditorValidationAcceptanceTest`.** Font scale 2.0, landscape and Gboard as the default keyboard (`adb shell settings put system font_scale 2.0`, `settings put system accelerometer_rotation 0`, `settings put system user_rotation 1`, `ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME`). The test asserts this setup first and fails if it does not hold. Restore the settings afterwards. The home screen can hold the display in portrait, so bring another app such as Settings to the front, set the rotation and read it back before starting the class.
- **Account and synchronization classes (V3 run 2).** `ConflictsAcceptanceTest`, `SyncProfileAcceptanceTest`, `AccountScreensAcceptanceTest`, `CredentialStoreDeviceTest` and `SyncCaptureDeviceTest`. In run 2 all 35 classes (464 tests) were run with the final app code on API 36 and API 26 emulators. API 36: 463 passed, 1 skipped. API 26: 460 passed, 3 failed (below), 1 skipped, after one class with a one-off failure was repeated. The skipped test needs landscape at 200% text and passed on both when run separately. Run 3 added `AccountRestoreAcceptanceTest`; its 467 tests passed on API 26, and all but one on API 36. That one, `AccountScreensAcceptanceTest.theCodeSurvivesRecreationAndSignsInOnlyWhenItIsSubmitted`, failed there in about a third of the runs until the page's keyboard was corrected ([records 6 and 7](docs/V3_ACCEPTANCE.md#records-of-this-task)). Before a run, set the rotation while an app is in front, and read it back: Android 16 restores the earlier rotation when it was set on the home screen.
- **Failures on Android 8 in run 2.** Two `EditorFocusAcceptanceTest` cases failed on API 26 every time; the follow-up to PR #50 fixed the keyboard fault behind them. `RepeatPillsAcceptanceTest.theAfterCountFieldIsNamedHasTheSuffixAndNoFirstOccurrenceHelp` failed there in 4 of 5 runs here and in 1 of 3 on main.
- **Screenshots.** Saved on the device in `/sdcard/Download/dayflow-acceptance/`; pull them with `adb pull`.
- **Verified.** On 2026-12-05 on a Pixel 8 emulator (Android 16), the six Retry tests and the two validation tests passed; `HeaderSemanticsAcceptanceTest` also passed (3 of 3) on the same emulator on 2026-12-05. `MondayFirstDatePickerAcceptanceTest` (4 tests, since replaced by `DateCalendarAcceptanceTest`) passed on API 26, 32 and 36 on 2026-12-06; CI does not run it. On 2026-12-07, after the navigation and checklist changes, `NavigationSemanticsAcceptanceTest` (6), `HeaderSemanticsAcceptanceTest` (3), `CompactRowAcceptanceTest` (4) and `MondayFirstDatePickerAcceptanceTest` (5) passed on API 26 and API 36 emulators; the other classes were not re-run. In the Category case Gboard was open when Save was tapped, but it closes when focus moves to the read-only Category field. The task-flow classes and their results are recorded in the task audit [2026-12-07-task-flows](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-07-task-flows); CI does not run them.

### Shared-code check

`checkSharedSources` scans every non-Android source set in `composeApp`, such as `commonMain` and `commonTest`. It fails the build if code there references Android SDK packages (`android.*` or `dalvik.*`), whether through an import or a fully qualified name. Every Kotlin compilation in `composeApp` depends on it, so assemble, install and Android Studio builds fail too, not only `check`.

The check is needed because, with Android as the only target, the compiler itself accepts these references in shared code. It is a guardrail with known limits:

- **What it doesn't catch.** It does not detect other platform-only APIs, such as `java.*` or Android-only `androidx` libraries. Text in string literals can also trigger it.
- **What it doesn't prove.** Passing it doesn't mean the code would compile for iOS.

Put Android code in `composeApp/src/androidMain` or in `androidApp`.

### Expected build output

- **Deprecation warning.** `Configuration.setVisible(boolean) ... deprecated` comes from AGP 9.4.1's internals, not from project scripts. It only becomes a problem with Gradle 11.
- **Strip message.** `Unable to strip ... libandroidx.graphics.path.so` appears because the NDK isn't installed. The library is packaged unstripped, which is harmless.
- **Lint warnings.** `OldTargetApi` reflects the intentional targetSdk 36. `VectorPath` and `VectorRaster` come from the supplied splash mark, which must not be edited. `MissingApplicationIcon` no longer appears.
