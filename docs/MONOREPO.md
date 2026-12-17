# Dayflow monorepo

Status: planned (V3-01). Not implemented.

How the `mmihaylov94/dayflow` repository is organized as a monorepo from v3: layout, boundaries, tooling, the API contract, versions, CI, deployment and Kordrun. The product scope is in [V3_SPEC](V3_SPEC.md); the backend design is in [ARCHITECTURE](ARCHITECTURE.md#connected-architecture-v3-planned).

## 1. Status

Today the repository holds the Android app in `apps/mobile`, the documentation in `docs`, one workflow (`.github/workflows/android-ci.yml`, required check **Android checks**) and the root `AGENTS.md`, `CLAUDE.md`, `README.md` and `kordrun.config.json`. There is no Node tooling, backend or infrastructure.

| Item | Kind | Status |
| --- | --- | --- |
| One monorepo with the D-160 layout; no empty applications or speculative packages | [C] D-160 | Confirmed |
| Independent builds and versions, Gradle for mobile, pnpm workspaces, no Nx or Turborepo, no cross-application imports, only the backend on PostgreSQL, OpenAPI as the contract | [C] D-161 | Confirmed |
| Per-application AGENTS.md and Kordrun commands, path-aware CI, no Pending required checks, one Kordrun project | [C] D-162 | Confirmed |
| Layout details and tooling ([section 2](#2-layout), [section 4](#4-tooling)) | P-55 | Pending owner review |
| API contract source and generation ([section 5](#5-api-contract)) | P-56 | Pending owner review |
| CI design ([section 7](#7-continuous-integration)) | P-88 | Pending owner review |
| Kordrun strategy ([section 9](#9-kordrun)) | P-89 | Pending owner review |

The tooling, contracts package and CI changes are delivered by [V3-02](V3_TASKS.md#v3-02--monorepo-tooling-contracts-package-and-path-aware-ci); the backend and local stack by [V3-03](V3_TASKS.md#v3-03--backend-foundation-and-local-stack).

## 2. Layout

```text
dayflow/
├── apps/
│   ├── mobile/              existing Kotlin Multiplatform Android app (Gradle)
│   └── backend/             NestJS + TypeScript modular monolith (V3-03)
├── packages/
│   └── contracts/           OpenAPI 3.1 document, shared JSON examples, sync conformance scenarios (V3-02)
├── infrastructure/
│   ├── local/               Docker Compose: PostgreSQL and Mailpit (V3-03)
│   └── production/          production definitions for the chosen host (V3-18)
├── docs/                    authoritative product-wide documentation
├── .github/workflows/       android-ci.yml (exists), backend-ci.yml (V3-02)
├── package.json             private workspace root, no application logic (V3-02)
├── pnpm-workspace.yaml      apps/backend and packages/* (V3-02)
├── kordrun.config.json      one Kordrun project
└── AGENTS.md, CLAUDE.md, README.md
```

| Path | Status in v3 |
| --- | --- |
| `apps/mobile` | Exists. Stays a Gradle project and is not a pnpm workspace member. Its guidance moves to `apps/mobile/AGENTS.md` in V3-02. |
| `apps/backend` | Created by V3-03. |
| `packages/contracts` | Created by V3-02. |
| `infrastructure/local` | Created by V3-03. |
| `infrastructure/production` | Created by V3-18. |
| `apps/web` | Planned for v5. Not created in v3. |
| `apps/mcp` | Planned for v4. Not created in v3. |
| `packages/api-client` | Not in v3 (below). |

**Why there is no `packages/api-client` in v3.** D-160 allows it only if justified. A generated TypeScript client needs a TypeScript consumer: the backend implements the contract rather than calling it, and the Android app uses Kotlin DTOs ([section 5](#5-api-contract)). The first TypeScript consumer is the web application (v5), so generating a client now would be a speculative package. The task that creates the first TypeScript consumer decides whether to add it.

## 3. Ownership and dependency rules

| Area | Owns | May use | Must not |
| --- | --- | --- | --- |
| `apps/mobile` | The Android app, its Room database, its Gradle build | `packages/contracts` examples and conformance files as test resources read from disk | Depend on Node or pnpm to build (AC-MR1); import backend code |
| `apps/backend` | The backend, the PostgreSQL schema and its migrations | `packages/contracts` (generated types and validation) | Import another application's internals |
| `packages/contracts` | The API contract, examples, conformance scenarios and invariant catalog fixtures | Its own tooling | Import any application |
| `infrastructure` | Local and production definitions | The backend's container image and configuration names | Hold application code or real secrets |
| `docs` | Product-wide specifications and decisions | — | Duplicate a specification that has a home elsewhere |

Rules:

- **No imports between application internals** (D-161). Applications share only through `packages/*`. A boundary check enforces this in CI (P-55, AC-MR3).
- **Only the backend accesses PostgreSQL** (D-161). Only `apps/backend` holds PostgreSQL drivers or credentials (AC-MR4); other applications reach data through the API.
- **Independent applications** (D-161). Each application has its own dependencies, tests, configuration, deployment and release version. Nothing at the root contains application logic.
- **Guidance per application** (D-162). Each application has its own `AGENTS.md` (with a `CLAUDE.md` pointer) for its commands and conventions; the root `AGENTS.md` keeps product-wide scope and rules.

## 4. Tooling

Proposal P-55, pending owner review. Versions come from the technology research recorded in the V3-01 task audit (2026-12-17) and are re-checked and pinned when V3-02 starts.

- **Gradle for mobile, unchanged.** `apps/mobile` keeps its wrapper, version catalog and JDK toolchain ([README](../README.md#pinned-versions)). Android Studio still opens `apps/mobile`.
- **pnpm workspaces for TypeScript.** A private root `package.json` with no application logic, and `pnpm-workspace.yaml` listing `apps/backend` and `packages/*`. pnpm 11 is pinned through the `packageManager` field (Corepack). pnpm 11 requires Node 22 or later and limits `.npmrc` to registry and authentication settings ([pnpm 11.0](https://pnpm.io/uk/blog/releases/11.0)).
- **Node 26 LTS** for the backend, CI and the production image. Node 26 entered long-term support in October 2026, with end of life in April 2029 ([Node.js releases](https://nodejs.org/en/about/releases/)).
- **No Nx or Turborepo.** v3 has one TypeScript application and one package. pnpm's workspace filtering and the CI path maps ([section 7](#7-continuous-integration)) already select what to build, and there is no build time that task caching would fix. D-161 allows them only for a concrete requirement; a later task that has one (for example several TypeScript applications with slow builds) proposes it.
- **Boundary check.** A lint rule in the workspace forbids imports across applications; V3-02 chooses the tool and adds the `boundaries-check` command.
- **Version pins.** Exact versions are pinned per application (Gradle version catalog, `package.json` and the lockfile); every version marked **verify** in the research is confirmed when the implementing task starts.

## 5. API contract

Proposal P-56, pending owner review.

- **Source of truth.** One OpenAPI **3.1** document in `packages/contracts/openapi/`, written spec-first. It may be split into several files that the V3-02 tooling bundles and lints. OpenAPI 3.2 is published, but code generators and type packages lag behind it ([Upgrading OpenAPI 3.1 to 3.2](https://learn.openapis.org/upgrading/v3.1-to-v3.2)), so v3 uses 3.1.
- **Backend.** TypeScript types are generated from the document, and request and response validation uses the same document. Contract tests fail when the backend diverges from it (AC-MR5).
- **Android.** Kotlin DTOs are written by hand with kotlinx-serialization and checked against shared JSON examples in `packages/contracts/examples`; CI validates every example against the schema. Sync conformance scenarios in `packages/contracts/conformance` run in both the backend tests and the Android host tests. The same folder holds the invariant catalog's conformance fixtures (P-95, pending owner review): every domain invariant a merged result must satisfy, checked by the TypeScript implementation in the backend and the Kotlin one on the device (AC-BE10).
- **Why not code-first.** Generating the document from NestJS decorators would make the backend the source, and a drift would be invisible to the Kotlin client. A Kotlin generator would add a Gradle plugin for a handful of endpoints.
- **Changes.** A contract change lands with its backend implementation and updated examples. Because `packages/contracts` is in both CI path maps, it runs Backend checks and the Android fixture tests (AC-MR7).
- **Versioning and compatibility** of the API are specified once, in [API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility); the sync-specific rules are in [Sync protocol compatibility](SYNC_PROTOCOL.md#15-sync-protocol-compatibility).

## 6. Versioning and releases

- **Independent versions** (D-161, P-55). The mobile app keeps its Gradle `versionName` and `versionCode`; the backend has its own version in `apps/backend/package.json`. Releases are tagged per application: `mobile/vX.Y.Z` and `backend/vX.Y.Z` (AC-MR9).
- **Product versions are milestones.** v3, v4 and later name roadmap releases ([ROADMAP](ROADMAP.md)), not application version numbers.
- **`packages/contracts`** is private to the workspace and not published. The API's compatibility promise is the `/v1` rule set, not a package version.
- **Compatibility across releases.** A backend release must keep serving the mobile releases inside the support window defined in [API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility).
- **Mobile releases.** There is still no release signing, store upload or release workflow ([CI](CI.md)). The everyday installation is a debug build signed with the owner machine's debug keystore ([V3_SPEC section 8](V3_SPEC.md#8-development-safety-and-activation)).

## 7. Continuous integration

Proposal P-88, pending owner review. **Everything in this section is planned for V3-02.** Today **Android checks** runs on every pull request to `main` without path filters, as described in the [CI guide](CI.md).

GitHub leaves a required check **Pending** when its workflow is skipped by a path filter, which blocks merging ([Troubleshooting required status checks](https://docs.github.com/en/pull-requests/how-tos/merge-and-close-pull-requests/troubleshooting-required-status-checks)). Both workflows therefore always run and end in a gate job that always reports:

1. The workflow triggers on every pull request to `main`, with no workflow-level `paths` filter.
2. A `changes` job compares the changed files with the workflow's path map.
3. The build and test jobs run only when the `changes` job selects them.
4. A gate job `needs` every other job and runs with `if: always()`. It fails if any needed job failed or was cancelled, and passes when they succeeded or were skipped. The gate's name is the required check.

| Workflow | Gate (required check) | Builds when these change | Always builds |
| --- | --- | --- | --- |
| `android-ci.yml` | **Android checks** (name unchanged) | `apps/mobile/**`, `packages/contracts/**`, `.github/workflows/android-ci.yml`, `.gitattributes` | Pushes to `main` and manual (`workflow_dispatch`) runs |
| `backend-ci.yml` (new) | **Backend checks** | `apps/backend/**`, `packages/**`, `infrastructure/**`, the root pnpm files (`package.json`, `pnpm-workspace.yaml`, `pnpm-lock.yaml`), `.github/workflows/backend-ci.yml` | Pushes to `main` and manual (`workflow_dispatch`) runs, which run all its jobs |

- **Shared contracts.** `packages/contracts` is in both maps, so a contract change runs the backend jobs and the Android build with its fixture tests (AC-MR7). `.gitattributes` is in the Android map because the backup fixtures depend on its `-text` rule.
- **Backend jobs.** V3-02 starts with the contracts and workspace jobs (lint, example validation, boundary check). V3-03 adds lint, typecheck, unit, integration (real PostgreSQL) and contract jobs as the backend appears.
- **Concurrency.** Each workflow's concurrency group includes `${{ github.workflow }}` and the pull request number, so a new commit cancels the same workflow's older run but the two workflows never cancel each other (AC-MR11). The current group, `dayflow-ci-pr-<number>`, does not include the workflow name.
- **Ruleset timing.** V3-02 adds Backend checks to `ci.required_checks` in `kordrun.config.json`. The owner adds it to the Protect main ruleset only after V3-02 has merged, and open Android branches rebase onto `main` so they report it (AC-MR11).
- **No `merge_group`** trigger until a merge queue exists.
- **Rejected alternatives.** Workflow-level `paths` filters leave the required check Pending. Same-named, always-passing companion workflows give one check two sources.

## 8. Deployment

The backend's production requirements (one container image, TLS, managed PostgreSQL with point-in-time recovery, migrations as a release step, secrets, health checks, monitoring) are specified in [Production requirements](ARCHITECTURE.md#production-requirements) and delivered by [V3-18](V3_TASKS.md#v3-18--production-infrastructure) into `infrastructure/production`. `infrastructure/local` is for development only and is never deployed. The mobile app has no deployment pipeline in v3 ([section 6](#6-versioning-and-releases)).

## 9. Kordrun

Proposal P-89, pending owner review.

- **One project** (D-162). One `kordrun.config.json` at the root and the central audit (`audit.storage` `central`). There is no per-application configuration.
- **The creating task adds the wiring.** The task that creates an application adds its commands, verification rules, `docs` entries, exclusive groups and `apps/<app>/AGENTS.md` with a `CLAUDE.md` pointer, in the same PR. The root `AGENTS.md` keeps product-wide scope.
- **Exclusive groups.** `gradle` exists today; `docker` is added for commands that start containers.

| Task | Kordrun changes |
| --- | --- |
| V3-02 | Commands `pnpm-install`, `contracts-lint`, `boundaries-check`, `ci-lint` (actionlint). Rule `contracts` = `contracts-lint` + `android-host-tests`. Backend checks in `ci.required_checks`. `docs` entries for V3_SPEC, V3_TASKS, MONOREPO, SYNC_PROTOCOL and AUTHENTICATION; ROADMAP entry reworded beyond milestone v1.1. Mobile guidance moved to `apps/mobile/AGENTS.md`. |
| V3-03 | Commands `backend-lint`, `backend-typecheck`, `backend-test`, `backend-test-integration` (group `docker`), `backend-build`, `infra-local-validate`. Rules `backend` and `infrastructure`. `apps/backend/AGENTS.md`. |
| V3-10 | The Gradle command names updated for the `everyday` and `dev` flavors. |
| V3-18 | Command `infra-validate`. |

Each task's verification commands and device acceptance are listed in [V3_TASKS](V3_TASKS.md): 19 tasks, with V3-15 run as two parts (V3-15a and V3-15b).

## 10. Adding an application or package

1. **Justify it.** A roadmap release or confirmed decision needs it now; no empty applications or speculative packages (D-160). A package needs at least one real consumer.
2. **Create it in its own task** with real content, never as an empty folder.
3. **Build tooling.** A TypeScript application or package joins `pnpm-workspace.yaml`; anything else keeps its own build, as `apps/mobile` does with Gradle.
4. **Guidance.** Add `apps/<app>/AGENTS.md` (or the package's) with a `CLAUDE.md` pointer.
5. **Kordrun.** Add its commands, rules, `docs` entries and exclusive groups ([section 9](#9-kordrun)).
6. **CI.** Add its paths to an existing workflow's map, or add a workflow that follows [section 7](#7-continuous-integration) with its own always-running gate. A new gate joins `ci.required_checks` in the PR and the ruleset after the merge.
7. **Boundaries.** Extend the boundary check to the new path.
8. **Documentation.** Update the layout in [section 2](#2-layout), the README documentation table and any affected specification.
