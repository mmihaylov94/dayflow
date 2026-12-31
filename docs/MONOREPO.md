# Dayflow monorepo

Status: the workspace, contracts package, boundary check and path-aware CI are delivered by V3-02; the backend foundation (`apps/backend`), the local stack (`infrastructure/local`) and their CI jobs and Kordrun wiring are delivered by V3-03; V3-04 adds email accounts and generated API types. V3-05 implements backend Google sign-in, linking, deletion and recovery. V3-06 adds the backend planner and shared domain fixtures. V3-07 to V3-09 add the server sync push, pull, snapshot, retention and migration uploads. V3-10 adds the Android build channels, and V3-11 to V3-14 the Android storage for sync, safe editing and dev sign-in. V3-15a to V3-16 add synchronization and account controls to the dev app. V3-17 onward is planned.

How the `mmihaylov94/dayflow` repository is organized as a monorepo from v3: layout, boundaries, tooling, the API contract, versions, CI, deployment and Kordrun. The product scope is in [V3_SPEC](V3_SPEC.md); the backend design is in [ARCHITECTURE](ARCHITECTURE.md#connected-architecture-v3-planned).

## 1. Status

The repository holds the Android app in `apps/mobile`, the documentation in `docs`, the pnpm workspace (`package.json`, `pnpm-workspace.yaml`, `pnpm-lock.yaml`, `.node-version`), the contracts package `packages/contracts`, the boundary check in `tools/boundaries`, the local stack checks in `tools/infra`, the backend in `apps/backend`, the local stack in `infrastructure/local`, the CI helper scripts in `.github/ci`, two workflows (`.github/workflows/android-ci.yml`, required check **Android checks**, and `.github/workflows/backend-ci.yml`, required check **Backend checks**) and the root `AGENTS.md`, `CLAUDE.md`, `README.md` and `kordrun.config.json`. Both checks are required by the Protect main ruleset (the owner completed and verified it on 2026-12-17). The backend serves authentication, synchronization and migration upload endpoints but no per-resource planner API, and `infrastructure/staging` arrives with V3-18.

| Item | Kind | Status |
| --- | --- | --- |
| One monorepo with the D-160 layout; no empty applications or speculative packages | [C] D-160 | Confirmed |
| Independent builds and versions, Gradle for mobile, pnpm workspaces, no Nx or Turborepo, no cross-application imports, only the backend on PostgreSQL, OpenAPI as the contract | [C] D-161 | Confirmed |
| Per-application AGENTS.md and Kordrun commands, path-aware CI, no Pending required checks, one Kordrun project | [C] D-162 | Confirmed |
| Layout details and tooling ([section 2](#2-layout), [section 4](#4-tooling)) | P-55 | Approved by the owner on 2026-12-17; delivered by V3-02 |
| API contract source and generation ([section 5](#5-api-contract)) | P-56 | Approved by the owner on 2026-12-17; contract and validator delivered by V3-02, backend contract tests by V3-03, generated types and request validation from V3-04 |
| CI design ([section 7](#7-continuous-integration)) | P-88 | Approved by the owner on 2026-12-17; delivered by V3-02, backend jobs added by V3-03; Backend checks is required (owner, 2026-12-17) |
| Kordrun strategy ([section 9](#9-kordrun)) | P-89 | Approved by the owner on 2026-12-17; V3-02 and V3-03 wiring delivered |

The tooling, contracts package and CI changes are delivered by [V3-02](V3_TASKS.md#v3-02--monorepo-tooling-contracts-package-and-path-aware-ci); the backend and local stack are delivered by [V3-03](V3_TASKS.md#v3-03--backend-foundation-and-local-stack) (backend modules P-57 to P-62 approved by the owner on 2026-12-17; see the [decision log](DECISIONS.md)). V3-02 made a few clarifications beyond the approved wording (the `tools/boundaries/`, `.github/ci/` and `.node-version` locations, wider path maps, the `.github/` guard and a stricter gate); they are recorded in the [decision log](DECISIONS.md) and described where they apply below.

## 2. Layout

```text
dayflow/
├── apps/
│   ├── mobile/              existing Kotlin Multiplatform Android app (Gradle)
│   └── backend/             NestJS + TypeScript modular monolith (V3-03)
├── packages/
│   └── contracts/           OpenAPI 3.1 contract (health, authentication, problem details, request ID header) and shared JSON examples (V3-02, V3-03); planner conformance fixtures (V3-06)
├── tools/
│   ├── boundaries/          boundary check between applications (V3-02)
│   └── infra/               static checks of the local stack (V3-03), of private staging (V3-18) and of the acceptance matrix (V3-19)
├── infrastructure/
│   ├── local/               optional Docker Compose stack: PostgreSQL 18 and Mailpit, used by CI (V3-03)
│   └── staging/             private staging: images, Compose files, scripts, CloudFormation (V3-18; not deployed)
├── docs/                    authoritative product-wide documentation
├── .github/
│   ├── workflows/           android-ci.yml, backend-ci.yml (V3-02), deploy-staging.yml (V3-18)
│   └── ci/                  change detection, gate and workflow-lint scripts with their tests (V3-02), staging rehearsals (V3-18)
├── package.json             private workspace root, no application logic (V3-02)
├── pnpm-workspace.yaml      apps/backend and packages/* (V3-02)
├── pnpm-lock.yaml           committed lockfile (V3-02)
├── .node-version            Node pin read by CI (V3-02)
├── kordrun.config.json      one Kordrun project
└── AGENTS.md, CLAUDE.md, README.md
```

`infrastructure/staging` is prepared and rehearsed in CI, and nothing of it is deployed.

| Path | Status in v3 |
| --- | --- |
| `apps/mobile` | Exists. Stays a Gradle project and is not a pnpm workspace member. Its guidance is in `apps/mobile/AGENTS.md` (with a `CLAUDE.md` pointer), moved there by V3-02. |
| `apps/backend` | Exists (V3-03): the NestJS 12 backend foundation, with its `AGENTS.md` (and a `CLAUDE.md` pointer). A pnpm workspace member. |
| `packages/contracts` | Exists (V3-02, extended by V3-03): the OpenAPI contract with the health and authentication endpoints, problem details and the request ID header, its examples and their validator ([section 5](#5-api-contract)). |
| `tools/boundaries` | Exists (V3-02). Workspace tooling for the boundary check; it is neither an application nor a package. |
| `.github/ci` | Exists (V3-02). CI helper scripts and their tests ([section 7](#7-continuous-integration)). V3-18 adds the staging rehearsals and the script of the deploy workflow. |
| `package.json`, `pnpm-workspace.yaml`, `pnpm-lock.yaml`, `.node-version` | Exist (V3-02). The private workspace root and the Node pin. |
| `tools/infra` | Exists (V3-03). The checkers for `infrastructure/local/compose.yaml` and, since V3-18, `infrastructure/staging`, and the check of `docs/V3_ACCEPTANCE.md` against V3_SPEC and the tests that it names (V3-19), with their tests; workspace tooling like `tools/boundaries`. |
| `infrastructure/local` | Exists (V3-03). An optional Compose stack (PostgreSQL 18 and Mailpit) and its README. CI's Local stack smoke runs it, and a machine with Docker can use it for isolated development; the primary local database is an external PostgreSQL 18 server ([ARCHITECTURE](ARCHITECTURE.md#local-development)). Never deployed. |
| `infrastructure/staging` | Exists (V3-18), for private staging (D-202); not deployed. Its [README](../infrastructure/staging/README.md) describes the design. A production directory waits for the Play Store release. |
| `apps/web` | Planned for v5. Not created in v3. |
| `apps/mcp` | Planned for v4. Not created in v3. |
| `packages/api-client` | Not in v3 (below). |

**Why there is no `packages/api-client` in v3.** D-160 allows it only if justified. A generated TypeScript client needs a TypeScript consumer: the backend implements the contract rather than calling it, and the Android app uses Kotlin DTOs ([section 5](#5-api-contract)). The first TypeScript consumer is the web application (v5), so generating a client now would be a speculative package. The task that creates the first TypeScript consumer decides whether to add it.

## 3. Ownership and dependency rules

| Area | Owns | May use | Must not |
| --- | --- | --- | --- |
| `apps/mobile` | The Android app, its Room database, its Gradle build | `packages/contracts` examples and conformance files as test resources read from disk | Depend on Node or pnpm to build (AC-MR1); import backend code |
| `apps/backend` | The backend, the PostgreSQL schema and its migrations | `packages/contracts` (the OpenAPI document for its contract tests; generated types and request validation from V3-04) | Import another application's internals |
| `packages/contracts` | The API contract, examples, conformance scenarios and invariant catalog fixtures | Its own tooling | Import any application |
| `infrastructure` | Local and staging definitions, later production | The backend's container image and configuration names | Hold application code or real secrets |
| `docs` | Product-wide specifications and decisions | — | Duplicate a specification that has a home elsewhere |

Rules:

- **No imports between application internals** (D-161). Applications share only through `packages/*`. A boundary check enforces this in CI (P-55, AC-MR3).
- **Only the backend accesses PostgreSQL** (D-161). Only `apps/backend` holds PostgreSQL drivers or credentials (AC-MR4); other applications reach data through the API. The boundary check enforces it (section 4). `infrastructure/local` defines the optional Compose database for CI and isolated work: its user `dayflow`, password `dayflow-local-only` and database `dayflow` are non-secret placeholders that are never deployed, so this is the interpretation of AC-MR4 and AC-BE4 for that stack. The primary local database is the owner's external PostgreSQL 18 server (D-169), reached only through the git-ignored `apps/backend/.env`; `apps/backend/.env.example` holds placeholders only.
- **Independent applications** (D-161). Each application has its own dependencies, tests, configuration, deployment and release version. Nothing at the root contains application logic.
- **Guidance per application** (D-162). Each application has its own `AGENTS.md` (with a `CLAUDE.md` pointer) for its commands and conventions; the root `AGENTS.md` keeps product-wide scope and rules.

## 4. Tooling

Proposal P-55, approved by the owner on 2026-12-17 without modifications and delivered by V3-02. The versions below were checked and pinned by V3-02. The workspace setup places `tools/boundaries/` (the boundary check), `.github/ci/` (CI helper scripts) and `.node-version` (the Node pin) at the root as V3-02 implementation clarifications reported to the owner.

- **Gradle for mobile, unchanged.** `apps/mobile` keeps its wrapper, version catalog and JDK toolchain ([README](../README.md#pinned-versions)). Android Studio still opens `apps/mobile`.
- **pnpm workspaces for TypeScript.** A private root `package.json` (`"type": "module"`, no version field, no application logic) and `pnpm-workspace.yaml` listing `apps/backend` and `packages/*`. **pnpm 11.29.1** is pinned through the `packageManager` field; locally any pnpm 10 or later switches to it automatically, and CI uses `pnpm/action-setup`, which reads the field (Node 25 and later ship without Corepack). pnpm 11 requires Node 22 or later and limits `.npmrc` to registry and authentication settings ([pnpm 11.0](https://pnpm.io/blog/releases/11.0)). The workspace file sets `savePrefix: ''` (exact versions), `engineStrict: true`, `strictDepBuilds: true` (no dependency build script runs unless approved one package and version at a time in `allowBuilds`) and `minimumReleaseAge: 1440` with `minimumReleaseAgeStrict: true`: installs fail on versions younger than one day, and exceptions name one exact version with a stated reason. The Redocly pin is 2.94.0 and needs none; V3-03 added no build script. `pnpm-lock.yaml` is committed and CI installs with `pnpm install --frozen-lockfile`.
- **Node 26 LTS** for the backend, CI and the production image. `.node-version` pins **26.15.0**, which CI reads through `actions/setup-node`, and the root `engines` field requires `>=26.0.0 <27`. Node 26 entered long-term support in October 2026, with end of life in April 2029 ([Node.js releases](https://nodejs.org/en/about/releases/)).
- **TypeScript 7.0.2 and `@types/node` 26.6.12** are root dev dependencies; `packages/contracts` also pins Redocly CLI and openapi-core 2.94.0, Ajv 8.20.0 and ajv-formats 3.0.1 ([section 5](#5-api-contract)).
- **Backend pins (V3-03).** `apps/backend` pins exact versions: NestJS 12.7.2 (`@nestjs/common`, `core`, `platform-express`), Prisma and `@prisma/adapter-pg` 7.10.1, pino 10.4.0, pino-http 11.0.0, zod 4.6.7, reflect-metadata 0.2.2, rxjs 7.8.2, and for tests Testcontainers 12.2.3, `@redocly/openapi-core` 2.94.0, Ajv 8.20.0 and ajv-formats 3.0.1. The test runner is `node:test`.
- **A second TypeScript major (V3-03, spike S10).** typescript-eslint 8.76.0 cannot load TypeScript 7, which ships no compiler API. `apps/backend` therefore aliases `typescript` to `@typescript/typescript6@6.0.2` (the TypeScript 6 API, for ESLint) while `tsc` stays 7.0.2 through `@typescript/native` (`npm:typescript@7.0.2`). Both entries are exact. `@typescript/typescript6@6.0.2` installs `typescript@6.0.3` as `@typescript/old`, and inside `apps/backend` the optional `typescript` peers of typescript-eslint, `prisma` and `@prisma/client` resolve to the TypeScript 6 alias, while `tsc` stays 7.0.2 (checked against `pnpm-lock.yaml`). Remove the alias when typescript-eslint supports TypeScript 7.
- **`yaml` and `tools/infra`.** `yaml` 2.9.1 is a root dev dependency. `tools/infra/check-local.ts` (with its tests) checks `infrastructure/local/compose.yaml` and runs through `pnpm run infra:validate` (Kordrun `infra-local-validate`).
- **No Nx or Turborepo.** v3 has one TypeScript application and one package. pnpm's workspace filtering and the CI path maps ([section 7](#7-continuous-integration)) already select what to build, and there is no build time that task caching would fix. D-161 allows them only for a concrete requirement; a later task that has one (for example several TypeScript applications with slow builds) proposes it.
- **No dependency caching in CI** (deferred by the owner in P-54).
- **Boundary check (AC-MR3).** `tools/boundaries/check.ts` is dependency-free and runs with `pnpm run boundaries:check` (Kordrun command `boundaries-check`, and the Backend CI job **Workspace checks**). It flags a reference from one application to another application's internals (relative paths, `apps/<other>` path segments, another application's package name, `package.json` dependencies including `workspace:`, `link:` and `file:`, `tsconfig` paths, `require`, `import` and re-exports, and Gradle source directories) and a reference from a package into any application. Since V3-03 it also enforces AC-MR4: in every unit except `apps/backend`, the strings `postgres(ql)://` (any case), `jdbc:postgresql:` and `org.postgresql`, and any of twelve listed PostgreSQL drivers and ORMs in a `package.json` dependency section, bundled-dependency list or `npm:` alias, are violations. It scans tracked and untracked files that are not ignored under `apps/*` and `packages/*`, and fails if it finds no application, package or file. Known limits: it scans only the listed source and configuration file extensions (V3-03 added `prisma` and `sql`), its tests do not cover `peerDependenciesMeta` or the other spelling of bundled dependencies, computed paths (template strings, concatenation) are not resolved, and its conservative matching can flag a harmless string. For the Gradle-only mobile app, the Android build also runs `.github/ci/mobile-boundary.sh`, which shares its test cases with the TypeScript checker (`.github/ci/tests/fixtures/boundary-cases`).
- **Version pins.** Exact versions are pinned per application (Gradle version catalog, `package.json` and the lockfile); a later task re-checks any version it adds.

## 5. API contract

Proposal P-56, approved by the owner on 2026-12-17 without modifications. V3-02 delivered the first contract (health endpoints and problem details), the examples and their validator; V3-03 delivered the backend contract tests (AC-MR5). V3-04 uses openapi-typescript 7.13.0 to emit types and the Redocly bundle for Ajv validation schemas. The generator declares a TypeScript 5 peer range. Generation uses the existing TypeScript 6 compiler API alias and is exercised at build time.
- **Delivered by V3-02.** `packages/contracts` (`@dayflow/contracts`, private, never published) holds `openapi/openapi.yaml` (OpenAPI 3.1 with `/health/live`, `/health/ready`, a `Health` schema and an RFC 9457 `Problem` schema with `code`, `requestId` and `errors[]`; `application/problem+json` for 503 and the default response; a relative server URL), five JSON files in `examples/` (V3-02 delivered four; V3-03 added `headers/request-id.json` and the required `X-Request-Id` response header), `redocly.yaml` (recommended rules, strict; license rules off with reasons; telemetry off), `.redocly.lint-ignore.yaml` (the `operation-4xx-response` rule ignored for the two health probes only), `scripts/validate-examples.ts`, tests, a `README.md` and an `AGENTS.md`. V3-03 revised the document under P-60 and P-61 (the `RequestId` schema and header, and a description saying the probes stay outside `/v1`). `pnpm --dir packages/contracts run check` (Kordrun command `contracts-lint`) runs the preflight, typecheck, Redocly lint, example validation and tests.
- **`externalValue` convention.** An example's payload lives in its own JSON file under `examples/` and the OpenAPI document references it with `externalValue`, so the Android tests can read the same file from disk. The validator checks each referenced file against the schema with Ajv 2020-12 in strict mode plus ajv-formats. The validator covers the Example Objects of media types, parameters and headers. An external file must exist, be referenced and validate against its schema; inline example values are not allowed. An unreferenced file, a missing file, a reference that escapes `examples/` and a package with zero examples all fail.
- **Source of truth.** One OpenAPI **3.1** document in `packages/contracts/openapi/`, written spec-first. It may be split into several files that the tooling bundles and lints. OpenAPI 3.2 is published, but code generators and type packages lag behind it ([Upgrading OpenAPI 3.1 to 3.2](https://learn.openapis.org/upgrading/v3.1-to-v3.2)), so v3 uses 3.1.
- **Backend.** Delivered by V3-03: contract tests that fail when a served route is missing from the document or a response (body or headers) does not match it, in both directions (AC-MR5). V3-04 generates TypeScript and validates authentication inputs and outputs from the document. V3-05 covers both `/v1/auth/` and `/v1/account/`, including the cancellation response alternative.
- **Android.** Kotlin DTO and example tests arrive with the tasks that add DTOs: the authentication bodies are tested against [the examples](../packages/contracts/examples) since V3-14. V3-06 delivers [shared planner fixtures](../packages/contracts/conformance) and a catalog of merge units, vocabulary and bounds. The backend generates constants from this catalog and runs its TypeScript implementation against the fixtures. Android host tests read the same JSON files without depending on Node (P-95, AC-BE10): `ordering.json` since V3-11, the others except `migration-upload.json` (V3-17) since V3-15.
- **Why not code-first.** Generating the document from NestJS decorators would make the backend the source, and a drift would be invisible to the Kotlin client. A Kotlin generator would add a Gradle plugin for a handful of endpoints.
- **Changes.** A contract change lands with its backend implementation and updated examples. Because `packages/contracts` is in both CI path maps, it runs Backend checks and the whole Android build, including every host test (AC-MR7). Android host tests read the authentication examples since V3-14, and the sync examples and conformance fixtures since V3-15.
- **Versioning and compatibility** of the API are specified once, in [API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility); the sync-specific rules are in [Sync protocol compatibility](SYNC_PROTOCOL.md#15-sync-protocol-compatibility).

## 6. Versioning and releases

- **Independent versions** (D-161, P-55). The mobile app keeps its Gradle `versionName` and `versionCode`; the backend has its own version in `apps/backend/package.json`. A release of the whole product gets one repository-wide tag by semantic versioning (D-211): `v3.0.0-rc.1` for the first approved staging candidate, `v3.0.0-rc.2` and so on for later revisions on staging, and `v3.0.0` only after the activation was accepted on the physical phone. It is an annotated tag on a merged commit, is never moved, and starts no workflow; staging itself identifies a version by the commit and the image digest. The forms for a release of one application alone stay `mobile/vX.Y.Z` and `backend/vX.Y.Z` (AC-MR9). V3-02 delivered the scheme; V3-03 set the backend version to 0.1.0 in `apps/backend/package.json`. Mobile keeps its Gradle `versionName` and `versionCode`, and no tag of any form has been created (the backend has no release).
- **Product versions are milestones.** v3, v4 and later name roadmap releases ([ROADMAP](ROADMAP.md)), not application version numbers.
- **`packages/contracts`** is private to the workspace and not published. The API's compatibility promise is the `/v1` rule set, not a package version.
- **Compatibility across releases.** A backend release must keep serving the mobile releases inside the support window defined in [API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility).
- **Mobile releases.** There is still no release signing, store upload or release workflow ([CI](CI.md)). The everyday installation is a debug build signed with the owner machine's debug keystore ([V3_SPEC section 8](V3_SPEC.md#8-development-safety-and-activation)).

## 7. Continuous integration

Proposal P-88, approved by the owner on 2026-12-17 without modifications and delivered by V3-02, with the clarifications marked below. The [CI guide](CI.md) describes the workflows in operation; this section holds the design.

GitHub leaves a required check **Pending** when its workflow is skipped by a path filter, which blocks merging ([Troubleshooting required status checks](https://docs.github.com/en/pull-requests/how-tos/merge-and-close-pull-requests/troubleshooting-required-status-checks)). Both CI workflows therefore always run and end in a gate job that always reports (the manual [deploy workflow](CI.md#the-deploy-workflow) is not a check and follows none of this):

1. **Triggers (both workflows).** `pull_request` to `main` (opened, synchronize, reopened; drafts included), `push` to `main` and `workflow_dispatch`. There is no workflow-level `paths` filter and no `merge_group`.
2. **Change detection.** A `changes` job computes the pull request's changed files as `git diff --name-only -z --no-renames <merge-base of base and head> <head>` and passes them to the classifier `.github/ci/changes.sh`, which holds the path maps and prints exactly `true` or `false` as the job output `selected`. Pushes and manual runs select every job. An empty diff selects every job. Detection fails closed: any git, event or output failure fails the `changes` job and therefore the gate.
3. **Conditional jobs.** Every lint and build job runs only when `selected` is `true`.
4. **Gate.** A gate job `needs` every other job and runs with `if: always()`; its name is the required check. `.github/ci/gate.sh` (pure bash) reads `toJSON(needs)`, prints it and applies the rules below.

**Gate rule (stricter than the approved wording).** The approved P-88 text lets the gate pass "when they succeeded or were skipped". As a V3-02 clarification, the gate fails when `changes` is not a success, when a selected job is not a success (failed, cancelled or skipped), when an unselected job is anything but skipped, and when a job result is missing, unparsable or unclassified. A skipped build can therefore pass only when the `changes` job said it was not needed.

| Workflow | Gate (required check) | Path map (any match selects every job) | Always selects every job |
| --- | --- | --- | --- |
| `android-ci.yml` (`Android CI`) | **Android checks** (name unchanged) | `apps/mobile/**`, `packages/contracts/**`, `.github/ci/**`, `.github/workflows/android-ci.yml`, `.gitattributes`, `.gitignore` | Pushes to `main`, manual runs, an empty diff, any change under `.github/` |
| `backend-ci.yml` (`Backend CI`) | **Backend checks** | `apps/backend/**`, `packages/**`, `infrastructure/**`, `tools/**`, `.github/ci/**`, `.github/workflows/backend-ci.yml`, `package.json`, `pnpm-workspace.yaml`, `pnpm-lock.yaml`, `.node-version`, `.npmrc`, `.pnpmfile.cjs`, `.pnpmfile.mjs`, `.gitignore` | Pushes to `main`, manual runs, an empty diff, any change under `.github/` |

Prefixes match whole path segments (`apps/mobile/` matches `apps/mobile/x`, never `apps/mobilex`); root files match exactly.

**V3-02 clarifications to the path maps, widened and never narrowed.** `.github/ci/**` is in both maps; `tools/**`, `.node-version`, `.npmrc`, `.pnpmfile.cjs` and `.pnpmfile.mjs` are in the Backend map; the root `.gitignore` is in both maps (like `.gitattributes`, it affects the Room schema check and which workspace files are tracked); and an inline guard in each workflow (`dayflow-ci-guard`, identical in both and tested) selects every job of both workflows for any change under `.github/`. The guard lives in the workflow file, not in `changes.sh`, so a pull request that edits the classifier can never narrow its own run.

| Job (id) | Name | Workflow | Runs |
| --- | --- | --- | --- |
| `changes` | Android changes | Android CI | Always; runs the quick CI script self-test, then the selection |
| `android-lint` | Android workflow lint | Android CI | When selected |
| `android` | Android build | Android CI | When selected |
| `gate` | **Android checks** | Android CI | Always; runs the quick CI script self-test, then `gate.sh` |
| `changes` | Backend changes | Backend CI | Always; runs the quick CI script self-test, then the selection |
| `backend-lint` | Backend workflow lint | Backend CI | When selected |
| `workspace` | Workspace checks | Backend CI | When selected |
| `contracts` | Contract checks | Backend CI | When selected |
| `backend-app` | Backend lint, build and tests | Backend CI | When selected (V3-03) |
| `backend-integration` | Backend integration tests | Backend CI | When selected (V3-03; Testcontainers, so Docker on the runner) |
| `local-stack` | Local stack smoke | Backend CI | When selected (V3-03; Compose, so Docker on the runner) |
| `staging-stack` | Staging stack rehearsal | Backend CI | When selected (V3-18; Docker on the runner) |
| `staging-recovery` | Staging recovery rehearsal | Backend CI | When selected (V3-18; Docker on the runner) |
| `gate` | **Backend checks** | Backend CI | Always; runs the quick CI script self-test, then `gate.sh` |

Naming note: the CI job `backend-lint` (**Backend workflow lint**, actionlint) is not the Kordrun command `backend-lint` (ESLint over `apps/backend`).

- **Shared contracts.** `packages/contracts` is in both maps, so a contract change runs the backend jobs and the whole Android build with every host test (AC-MR7). Android host tests read the authentication examples since V3-14. `.gitattributes` is in the Android map because the backup fixtures depend on its `-text` rule.
- **Backend jobs.** V3-02 delivered `workspace` (frozen-lockfile install and the boundary check) and `contracts` (`pnpm --dir packages/contracts run check`). V3-03 added `backend-app` (backend lint, typecheck, build, and the unit and contract tests, which need no database), `backend-integration` (`test:integration:container`: the shared integration suite plus the production-layout tests on a Testcontainers PostgreSQL 18.7, using the runner's Docker; locally the same suite runs with `test:integration:external` against the owner's `dayflow_test` database, with no Docker) and `local-stack` (`infra:validate --require-docker`, then `.github/ci/local-stack-smoke.sh`, which takes its database URL from `check-local.ts --compose-database-url` and runs Compose, migrations, both probes and Mailpit). V3-18 added `staging-stack` and `staging-recovery`, which run the scripts of `infrastructure/staging` with local substitutes for AWS, S3 and mail. All use `pnpm/action-setup` (reads `packageManager`) and `actions/setup-node` with `.node-version`, none caches dependencies and none uses secrets. The gate's `needs` and `--conditional` list include every job. The [CI guide](CI.md) describes each job and the smoke script's limits.
- **Android job.** Its build steps are unchanged (Java 21, the Gradle wrapper build, the Room schema check, reports); V3-02 adds a `mobile-boundary.sh` step. It uses no Node or pnpm (AC-MR1).
- **Lint jobs.** Each workflow has a conditional workflow-lint job. It downloads actionlint 1.7.12, verifies its SHA-256 and lints the workflow's own file (with shellcheck and pyflakes off, so results do not depend on runner-image tools), then runs `.github/ci/tests/run.sh`: simulated cases covering the selection maps, the guard, the gate matrix, structural checks of the workflows and the boundary cases. Backend workflow lint also lints `deploy-staging.yml` and tests its script. The gate job also runs the quick self-test (`run.sh --quick`) before `gate.sh`, so a broken gate script fails its own check.
- **Checkouts.** The `changes`, lint and gate jobs check out `github.sha` (the merge ref for pull requests) so the scripts match the workflow files that run. Build jobs (`android`, `workspace`, `contracts`, `backend-app`, `backend-integration`, `local-stack`, `staging-stack`, `staging-recovery`) check out the pull request head SHA, or `github.sha` for pushes and manual runs, so results correspond to the proposed commit.
- **Concurrency.** The group is `${{ github.workflow }}-pr-<number>` for pull requests, so a new commit cancels the same workflow's older run, and a unique `run_id` group for pushes and manual runs, which are never cancelled. The two workflows never cancel each other (AC-MR11). The previous group, `dayflow-ci-pr-<number>`, did not include the workflow name.
- **Ruleset.** V3-02 added Backend checks to `ci.required_checks` in `kordrun.config.json` and changed no GitHub setting. The owner has since completed and verified the Protect main ruleset (2026-12-17): **Android checks** and **Backend checks** are both required (an owner action, reported in the V3-03 request; the repository tasks change no GitHub setting). Open pull requests need no rebase: the workflow files and scripts come from the merge ref. **Backend checks** appears on an open pull request after its next run (a new commit, or close and reopen); a pull request with merge conflicts gets no run until they are resolved (AC-MR11).
- **Evidence for AC-MR10.** The fixture evidence is simulated (the local simulated cases). Live evidence that a documentation-only pull request gets an **Android checks** success without a build needs a pull request that changes nothing under `.github/`, because any such change selects every job. It is planned for the first documentation-only pull request that qualifies and is not recorded yet.
- **Kordrun readiness.** On a future documentation-only pull request the skipped build jobs (for example **Android build**) are separate check runs, so the Kordrun CI readiness bundle needs explicit `exclusions` entries for them.
- **Residual risks.** A pull request can deliberately edit a workflow file; review is the control. The guard makes any `.github/` change run everything but cannot stop a hostile edit.
- **No `merge_group`** trigger until a merge queue exists.
- **Rejected alternatives.** Workflow-level `paths` filters leave the required check Pending. Same-named, always-passing companion workflows give one check two sources.

## 8. Deployment

The backend's [staging and production requirements](ARCHITECTURE.md#staging-and-production-requirements) are specified in ARCHITECTURE. [V3-18](V3_TASKS.md#v3-18--private-staging-infrastructure) prepares private staging in `infrastructure/staging`, and the release stage deploys it by hand after the owner's go-ahead (D-202, D-203), following the [staging runbook](STAGING_RUNBOOK.md). Later releases start with the manual workflow [Deploy staging](CI.md#the-deploy-workflow) or the scripts on the host. Public production is deferred to the Play Store release. `infrastructure/local` is an optional development and CI stack and is never deployed. The mobile app has no deployment pipeline in v3 ([section 6](#6-versioning-and-releases)).

## 9. Kordrun

Proposal P-89, approved by the owner on 2026-12-17 without modifications; the V3-02 wiring is delivered, the rows for later tasks are planned.

- **One project** (D-162). One `kordrun.config.json` at the root and the central audit (`audit.storage` `central`). There is no per-application configuration.
- **The creating task adds the wiring.** The task that creates an application adds its commands, verification rules, `docs` entries, exclusive groups and `apps/<app>/AGENTS.md` with a `CLAUDE.md` pointer, in the same PR. The root `AGENTS.md` keeps product-wide scope.
- **Exclusive groups.** `gradle` exists today; V3-02 added `pnpm`, shared by `pnpm-install`, `contracts-lint` and `boundaries-check`. V3-03 first added a `docker` group for the container integration command; follow-up F001 removed it, because no Kordrun command starts containers locally (CI runs Testcontainers and Compose), and `backend-test` and `backend-test-integration` now share `pnpm` because both write `dist-test`. A later task that adds a command starting containers adds the group again.

| Task | Kordrun changes |
| --- | --- |
| V3-02 (delivered) | Exclusive group `pnpm` shared by `pnpm-install`, `contracts-lint` and `boundaries-check`. Commands `pnpm-install` (`pnpm install --frozen-lockfile`), `contracts-lint` (`pnpm run check` in `packages/contracts`), `boundaries-check` (`pnpm run boundaries:check`) and `ci-lint` (`node .github/ci/lint.mjs`: actionlint through `go run` at v1.7.12 plus the CI script tests; needs Go and, on Windows, Git Bash). Rules `contracts` = `contracts-lint` + `android-host-tests`, `workspace` and `ci-workflows`. `ci.required_checks` = Android checks and Backend checks. `docs` entries for V3_SPEC, V3_TASKS, MONOREPO, SYNC_PROTOCOL and AUTHENTICATION; ROADMAP entry reworded beyond milestone v1.1. Mobile guidance moved to `apps/mobile/AGENTS.md` (with a `CLAUDE.md` pointer); the root `AGENTS.md` keeps the product-wide rules. |
| V3-03 (delivered) | Commands `backend-lint` (ESLint), `backend-typecheck`, `backend-test`, `backend-test-integration` (`pnpm run test:integration:external` in `apps/backend`, group `pnpm`; it fails, never skips, away from the owner's network), `backend-build`, `infra-local-validate` (the Docker step is skipped locally). Rules `backend` and `infrastructure` (covers `infrastructure/` and `tools/infra/`); the `workspace` rule mentions `tools/infra`; manual acceptances `local-stack` (the evidence is the CI Local stack smoke job; running the Compose stack locally is optional) and, from F001, `dev-database-after-merge` (after a merge, from `main`, migrate the `dayflow` development database and probe the backend; procedure in `apps/backend/AGENTS.md`). `docs` entries and `apps/backend/AGENTS.md` with a `CLAUDE.md` pointer. |
| V3-10 (delivered) | `android-assemble-debug` builds `assembleEverydayDebug` and `assembleDevDebug`; `android-install-everyday-debug` and `android-install-dev-debug` replace `android-install-debug`; `android-manifest-check` runs `checkMergedManifests` alone. The rule `gradle-config` is unchanged, because `android-build` includes the check. |
| V3-18 | Command `infra-validate` (`pnpm run infra:staging:validate`; needs neither Docker nor AWS), which since V3-19 also checks the acceptance matrix (`tools/infra/check-acceptance.ts`). `ci-lint` also covers `deploy-staging.yml`. |

Each task's verification commands and device acceptance are listed in [V3_TASKS](V3_TASKS.md): 19 tasks, with V3-15 run as two parts (V3-15a and V3-15b).

## 10. Adding an application or package

1. **Justify it.** A roadmap release or confirmed decision needs it now; no empty applications or speculative packages (D-160). A package needs at least one real consumer.
2. **Create it in its own task** with real content, never as an empty folder.
3. **Build tooling.** A TypeScript application or package joins `pnpm-workspace.yaml`; anything else keeps its own build, as `apps/mobile` does with Gradle.
4. **Guidance.** Add `apps/<app>/AGENTS.md` (or the package's) with a `CLAUDE.md` pointer.
5. **Kordrun.** Add its commands, rules, `docs` entries and exclusive groups ([section 9](#9-kordrun)).
6. **CI.** Add its paths to an existing workflow's map in `.github/ci/changes.sh` (and its tests), or add a workflow that follows [section 7](#7-continuous-integration) with its own always-running gate. A new gate joins `ci.required_checks` in the PR, and the owner adds it to the ruleset after the merge.
7. **Boundaries.** Extend the boundary check (`tools/boundaries`) and, for a Gradle-only application, `.github/ci/mobile-boundary.sh`, to the new path, with test cases in `.github/ci/tests/fixtures/boundary-cases`. The checks scan only listed file extensions, so add the new application's source and configuration file types to the scanned extensions.
8. **Documentation.** Update the layout in [section 2](#2-layout), the README documentation table and any affected specification.
