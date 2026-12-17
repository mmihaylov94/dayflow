# Dayflow v3 · Kordrun task prompts

Status: planned (V3-01). Not implemented.

Run one block at a time with the user-level Kordrun plugin. The workflow starts from `origin/main`. Land the [specification](V3_SPEC.md) and this plan there first (V3-01), then review and merge each task's PR before starting any task that depends on it. Use `/kordrun:follow-up` for corrections to an existing task. Each prompt authorizes only its own V3 slice beyond the v2 baseline.

**Approval before start.** Every task lists the proposals it needs under "Requires owner approval of". A task starts only after the owner has approved those proposals in the [decision log](DECISIONS.md); each prompt's first step checks this and stops to ask the owner if one is still pending. The headline decisions and the batch are in [V3_SPEC section 10](V3_SPEC.md#10-decisions-for-owner-review).

**Task count.** There are 19 tasks, V3-01 to V3-19; V3-15 runs as two parts, V3-15a and V3-15b, each with its own prompt and PR.

**Lanes and parallelism.** After V3-01, five lanes run partly in parallel:

- **Backend:** V3-02 → V3-03 → (V3-04 → V3-05) in parallel with V3-06 → V3-07 (after V3-04 and V3-06) → V3-08 → V3-09.
- **Android local:** V3-10 in parallel with V3-11 → V3-12 → V3-13.
- **Android account:** V3-14 after V3-05, V3-10 and V3-12.
- **Join:** V3-15a (after V3-08, V3-13 and V3-14) → V3-15b → V3-16 → V3-17 (also after V3-09).
- **Infrastructure:** V3-18 starts after V3-03 and finishes after V3-09.
- **Gate:** V3-19 after everything else.

```mermaid
flowchart LR
  T01[V3-01] --> T02[V3-02] --> T03[V3-03]
  T03 --> T04[V3-04] --> T05[V3-05]
  T03 --> T06[V3-06]
  T04 --> T07[V3-07]
  T06 --> T07 --> T08[V3-08] --> T09[V3-09]
  T01 --> T10[V3-10]
  T01 --> T11[V3-11] --> T12[V3-12] --> T13[V3-13]
  T05 --> T14[V3-14]
  T10 --> T14
  T12 --> T14
  T08 --> T15a[V3-15a]
  T13 --> T15a
  T14 --> T15a --> T15b[V3-15b] --> T16[V3-16] --> T17[V3-17]
  T09 --> T17
  T03 --> T18[V3-18]
  T09 --> T18
  T17 --> T19[V3-19]
  T18 --> T19
```

**Ownership rules.**

- Room schema 15 belongs only to V3-11 and schema 16 only to V3-12. Any later schema need is 17 or higher, in its own task.
- Backend Prisma migrations merge in task order; a task whose migration was written in parallel rebases and regenerates after the earlier one merges.
- Parallel tasks use separate checkouts. Gradle and Docker commands may run in parallel only across checkouts, never inside one (Kordrun exclusive groups `gradle` and `docker`).
- Every Android UI change is designed in the [interactive prototype](task-flow-prototype.html) first (D-59) and exercised with the [Android UI verification procedure](ANDROID_UI_VERIFICATION.md).
- Until [V3-19](#v3-19--end-to-end-verification-and-activation-gate) the everyday `app.dayflow` installation behaves as v2 ([V3_SPEC section 8](V3_SPEC.md#8-development-safety-and-activation)).

Acceptance IDs are defined in [V3_SPEC section 9](V3_SPEC.md#9-acceptance-criteria). Commands and rules named under Verification are Kordrun commands from [kordrun.config.json](../kordrun.config.json) or ones the task adds ([MONOREPO](MONOREPO.md#9-kordrun)).

## V3-01 · Architecture and specifications

**The current planning task** (task audit `2026-12-17-v3-connected-foundation-plan`). It writes this document set and changes no code. The block is kept for traceability; do not run it again.

- **Scope.** V3_SPEC, V3_TASKS, MONOREPO, SYNC_PROTOCOL and AUTHENTICATION; updates to README, AGENTS, ROADMAP, PRODUCT_SPEC, IMPLEMENTATION_PLAN, CI, ARCHITECTURE, DATA_MODEL, BACKUP_FORMAT and DECISIONS.
- **Depends on.** Nothing.
- **Parallel with.** Nothing.
- **Requires owner approval of.** Nothing before it starts. It records D-160 to D-168 and proposes P-55 to P-92.
- **Acceptance.** None of the v3 criteria; the documents are reviewed in the PR.
- **Verification.** Rule `prose` (diff, link and factual review). Required check: Android checks.

```text
/kordrun:task Plan Dayflow v3 (connected foundation, accounts, synchronization and monorepo architecture). Documentation only: no application code, dependencies, infrastructure, workflow or configuration changes. Create docs/V3_SPEC.md, docs/V3_TASKS.md, docs/MONOREPO.md, docs/SYNC_PROTOCOL.md and docs/AUTHENTICATION.md and update the affected authoritative documents. Record confirmed owner decisions (D-160 to D-168) separately from proposals (P-55 to P-92). Verify links, numbering and factual accuracy against the code. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-02 · Monorepo tooling, contracts package and path-aware CI

- **Scope.** A private root `package.json` and `pnpm-workspace.yaml` (Node 26 LTS, pnpm 11 pinned through `packageManager`); `packages/contracts` with an OpenAPI 3.1 skeleton (health and problem schemas), linting and validation of the shared examples; a boundary check against imports between application internals; a path-aware `android-ci.yml` whose gate keeps the name **Android checks**, and a `backend-ci.yml` whose gate is **Backend checks** (contracts and workspace jobs for now); both workflows run all their jobs on pushes to `main` and on manual (`workflow_dispatch`) runs; the mobile guidance moved to `apps/mobile/AGENTS.md`; the Kordrun commands and rules below.
- **Depends on.** [V3-01](#v3-01--architecture-and-specifications).
- **Parallel with.** V3-10, V3-11.
- **Requires owner approval of.** P-55, P-56, P-88, P-89.
- **Acceptance.** [AC-MR](V3_SPEC.md#ac-mr-monorepo-and-ci): AC-MR1, AC-MR2, AC-MR3, AC-MR5 (skeleton), AC-MR6, AC-MR7, AC-MR8, AC-MR9, AC-MR10, AC-MR11.
- **Verification.** Adds the commands `pnpm-install`, `contracts-lint`, `boundaries-check` and `ci-lint` (actionlint) and the rule `contracts` (`contracts-lint` plus `android-host-tests`); runs `android-build`. Adds Backend checks to `ci.required_checks`; after the merge the owner adds Backend checks to the Protect main ruleset and open Android branches rebase. Evidence that Android checks reports a gate success without a build for a documentation-only change and builds for a mobile change. Required check: Android checks (and Backend checks on its own PR).

```text
/kordrun:task Implement Dayflow V3-02 (Monorepo tooling, contracts package and path-aware CI) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-55, P-56, P-88 or P-89 is still pending owner review, stop and ask the owner before changing anything. Read docs/MONOREPO.md sections #2-layout, #3-ownership-and-dependency-rules, #4-tooling, #5-api-contract, #6-versioning-and-releases, #7-continuous-integration and #9-kordrun, docs/CI.md and docs/V3_SPEC.md#ac-mr-monorepo-and-ci. Scope: a private root package.json and pnpm-workspace.yaml with Node 26 LTS and pnpm 11 pinned through packageManager; packages/contracts with an OpenAPI 3.1 skeleton (health and problem schemas), linting and validation of the shared examples; a boundary check that forbids imports between application internals; android-ci.yml and backend-ci.yml that always trigger, run a changes job and conditional jobs, and end in always-running gate jobs named Android checks and Backend checks, with the path maps and concurrency rule from MONOREPO, and both run all their jobs on pushes to main and on workflow_dispatch; apps/mobile/AGENTS.md (with a CLAUDE.md pointer) holding the mobile guidance, root AGENTS.md keeping product-wide rules; Kordrun commands pnpm-install, contracts-lint, boundaries-check and ci-lint, the contracts rule (contracts-lint plus android-host-tests), docs entries (V3_SPEC, V3_TASKS, MONOREPO, SYNC_PROTOCOL and AUTHENTICATION when working on v3 or a connected task, and the ROADMAP entry reworded to cover v3 as well as milestone v1.1) and Backend checks in ci.required_checks. Exclusions: no apps/backend, no Android source or Gradle changes, no merge_group, no packages/api-client, nothing from later V3 tasks or later releases. Acceptance: AC-MR1, AC-MR2, AC-MR3, AC-MR5 (skeleton), AC-MR6, AC-MR7, AC-MR8, AC-MR9, AC-MR10, AC-MR11. Verify with the new commands, android-build and actionlint on both workflows, and record evidence that Android checks passes without a build for a documentation-only change and builds for a mobile change. Update README, AGENTS.md, docs/CI.md and docs/MONOREPO.md. Report evidence and gaps, and remind the owner to add Backend checks to the ruleset after the merge. Open one PR to main and do not merge.
```

## V3-03 · Backend foundation and local stack

- **Scope.** `apps/backend`: a NestJS 12 ESM application with configuration validation, structured logging with request IDs and redaction, problem-details errors and health endpoints. A first-step spike proves NestJS 12 ESM with Prisma 7, `@prisma/adapter-pg`, migrations and Testcontainers; then the first migration with a minimal `accounts` table. `infrastructure/local` with Docker Compose (PostgreSQL at the production major and Mailpit). `apps/backend/AGENTS.md`.
- **Depends on.** [V3-02](#v3-02--monorepo-tooling-contracts-package-and-path-aware-ci).
- **Parallel with.** V3-10, V3-11, V3-12.
- **Requires owner approval of.** P-57, P-58, P-60, P-61, P-62, and the PostgreSQL major in P-63.
- **Acceptance.** [AC-MR](V3_SPEC.md#ac-mr-monorepo-and-ci): AC-MR4. [AC-BE](V3_SPEC.md#ac-be-backend-platform): AC-BE1, AC-BE2, AC-BE3, AC-BE4, AC-BE5, AC-BE6, AC-BE7.
- **Verification.** Adds `backend-lint`, `backend-typecheck`, `backend-test`, `backend-test-integration` (exclusive group `docker`), `backend-build` and `infra-local-validate`, and the rules `backend` and `infrastructure`. Spike evidence recorded in the task audit. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-03 (Backend foundation and local stack) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-57, P-58, P-60, P-61 or P-62, or the PostgreSQL major in P-63, is still pending owner review, stop and ask the owner before changing anything. Read docs/ARCHITECTURE.md sections #backend-modules, #data-access-and-migrations, #validation-and-errors, #configuration-and-secrets, #logging-observability-and-health, #backend-testing, #local-development and #production-requirements, docs/MONOREPO.md#3-ownership-and-dependency-rules and #9-kordrun, and docs/V3_SPEC.md#ac-be-backend-platform. Scope: apps/backend as a NestJS 12 ESM application with validated configuration, JSON logs with request IDs and redaction, RFC 9457 problem details and live and ready health endpoints, described in packages/contracts; a spike that proves NestJS 12 ESM with Prisma 7, @prisma/adapter-pg, migrations and Testcontainers, recorded with pass or fail before any further code (on failure, stop and present the Drizzle or Kysely fallback to the owner); then a forward-only first migration with a minimal accounts table; infrastructure/local with Docker Compose for PostgreSQL at the approved major and Mailpit; apps/backend/AGENTS.md; Kordrun commands backend-lint, backend-typecheck, backend-test, backend-test-integration (exclusive group docker), backend-build and infra-local-validate and the rules backend and infrastructure; Backend checks jobs for them. Exclusions: no authentication, planner or sync endpoints, no production infrastructure, no Android changes, nothing from later V3 tasks or later releases. Acceptance: AC-MR4, AC-BE1, AC-BE2, AC-BE3, AC-BE4, AC-BE5, AC-BE6, AC-BE7. Verify with the new commands, the local stack started from the documented commands and the PR's Android checks and Backend checks. Update README, docs/ARCHITECTURE.md and docs/MONOREPO.md where they change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-04 · Backend accounts core

- **Scope.** A first-step authentication spike with six pass/fail criteria, then: email and password registration that stays pending until the email code is verified, code caps, sessions, devices, revocation, the registration allow-list, a mail port (Mailpit locally) and rate limits, all under Dayflow-owned `/v1/auth/*` endpoints described in `packages/contracts`.
- **Depends on.** [V3-03](#v3-03--backend-foundation-and-local-stack).
- **Parallel with.** V3-06, V3-10, V3-11, V3-12, V3-13.
- **Requires owner approval of.** P-64, P-65, P-68, P-73.
- **Acceptance.** [AC-AU](V3_SPEC.md#ac-au-accounts-and-authentication): AC-AU5, AC-AU6, AC-AU8 (pending-account part), AC-AU9, AC-AU15, AC-AU16, AC-AU18. [AC-OP](V3_SPEC.md#ac-op-production-and-end-to-end): AC-OP3.
- **Verification.** Rules `backend` and `contracts`. Spike evidence; brute-force, code-cap and revocation tests. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-04 (Backend accounts core) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-64, P-65, P-68 or P-73 is still pending owner review, stop and ask the owner before changing anything. Read docs/AUTHENTICATION.md sections #2-requirements-and-defaults, #3-architecture-and-library-containment, #4-email-and-password (including #verification-before-binding and #code-limits), #7-sessions, #12-registration-during-private-use, #13-endpoints and #14-threats-and-mitigations, docs/ARCHITECTURE.md#validation-and-errors and #configuration-and-secrets, and docs/V3_SPEC.md#ac-au-accounts-and-authentication. Scope: run the Better Auth spike first and record pass or fail for each of its six criteria in the task audit; if any criterion fails, use the exit path (a custom module behind the same contract) and say so; then email and password registration that stays pending until a 6-digit code is verified, sign-in, password reset that revokes other sessions, the code caps and lock, opaque per-device sessions with sliding and absolute expiry, devices, sign-out of this device and of other devices, the registration allow-list with registration_closed, a mail port with Mailpit locally, and rate limits; every operation in the OpenAPI document in packages/contracts. Exclusions: no Google sign-in, linking or account deletion (V3-05), no planner or sync tables, no Android changes, no forbidden Better Auth plugins, nothing from later V3 tasks or later releases. Acceptance: AC-AU5, AC-AU6, AC-AU8 (pending-account part), AC-AU9, AC-AU15, AC-AU16, AC-AU18, AC-OP3. Verify with the backend and contracts rules, including brute-force, code-cap and revocation tests, and the PR's Android checks and Backend checks. Update docs/AUTHENTICATION.md with the spike result and any changed detail. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-05 · Backend Google sign-in, linking and deletion

- **Scope.** Google ID-token sign-in with a single-use server nonce, account linking under the authoritative-and-verified rule, discarding a pending account that a Google identity proves, and account deletion with re-authentication, immediate revocation and a 30-day grace period.
- **Depends on.** [V3-04](#v3-04--backend-accounts-core).
- **Parallel with.** V3-06, V3-10, V3-11, V3-12, V3-13.
- **Requires owner approval of.** P-66, P-67, P-72.
- **Acceptance.** [AC-AU](V3_SPEC.md#ac-au-accounts-and-authentication): AC-AU2 (server), AC-AU7, AC-AU8, AC-AU14 (server), AC-AU17 (server).
- **Verification.** Rules `backend` and `contracts`; takeover and linking tests. The owner creates the Google Cloud OAuth clients (web, `app.dayflow.dev`, `app.dayflow`); client secrets stay out of the repository. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-05 (Backend Google sign-in, linking and deletion) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-66, P-67 or P-72 is still pending owner review, stop and ask the owner before changing anything. Read docs/AUTHENTICATION.md sections #5-google-sign-in (including #oauth-clients-and-signing), #6-account-linking-and-duplicate-prevention, #7-sessions, #11-account-deletion-and-recovery, #13-endpoints and #14-threats-and-mitigations, and docs/V3_SPEC.md#ac-au-accounts-and-authentication. Scope: the Google nonce endpoint and ID-token sign-in that verifies signature, audience (the web client ID), issuer, expiry and nonce and keys the identity by (google, sub); one flow for registration and returning users; automatic linking only when Google is authoritative for the email, email_verified is true and the existing account is verified, otherwise sign in with the password and then link; discarding a pending password account that a Google identity proves; account deletion with re-authentication, revocation of every session at once, a 30-day grace period with Cancel deletion and a purge job; the operations in packages/contracts. Ask the owner to create the OAuth clients; never commit client secrets. Exclusions: no Android changes, no planner or sync tables, nothing from later V3 tasks or later releases. Acceptance: AC-AU2 (server), AC-AU7, AC-AU8, AC-AU14 (server), AC-AU17 (server). Verify with the backend and contracts rules, including the pre-registration takeover test, and the PR's Android checks and Backend checks. Update docs/AUTHENTICATION.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-06 · Backend planner domain model

- **Scope.** The eight synced planner tables with primary key (`account_id`, `id`), the natural keys, tombstones with a reason, `sort_key COLLATE "C"`, validation shared with the contracts, referential rules and the last-category guard. No public CRUD endpoints.
- **Depends on.** [V3-03](#v3-03--backend-foundation-and-local-stack).
- **Parallel with.** V3-04, V3-05.
- **Requires owner approval of.** P-74, P-77, P-78, P-81.
- **Acceptance.** [AC-BE](V3_SPEC.md#ac-be-backend-platform): AC-BE9. [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY15, AC-SY16, AC-SY17 (server rules).
- **Verification.** Rules `backend` and `contracts`; the collation conformance fixture. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-06 (Backend planner domain model) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-74, P-77, P-78 or P-81 is still pending owner review, stop and ask the owner before changing anything. Read docs/SYNC_PROTOCOL.md sections #2-data-classification, #3-identifiers-and-ownership, #9-deletion-and-tombstones, #recurring-generation, #ordering, #categories, #goals and #list-links, docs/DATA_MODEL.md (current schema and #planned-v3-changes-schemas-15-and-16), docs/ARCHITECTURE.md#backend-modules and #data-access-and-migrations, and docs/V3_SPEC.md#ac-sy-synchronization. Scope: Prisma migrations for the eight synced tables with primary key (account_id, id), the natural keys, tombstones with reason and replaced_by, sort_key with COLLATE "C" and a conformance fixture that matches the Kotlin comparator, validation shared with packages/contracts, referential rules and the last-category guard, in the planner module. Exclusions: no push, pull or migration endpoints, no public per-resource CRUD API, no Android changes, nothing from later V3 tasks or later releases. Acceptance: AC-BE9, AC-SY15, AC-SY16, AC-SY17 (server rules). Verify with the backend and contracts rules and the PR's Android checks and Backend checks; merge migrations after V3-04's and regenerate if needed. Update docs/ARCHITECTURE.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-07 · Server sync push

- **Scope.** The push endpoint: per-account commit revisions under the account lock, field-level three-way merge with the `max` rule for `generated_through`, the create evaluation order, groups applied all-or-nothing, idempotency for 180 days, adjustments, `natural_key_conflict`, protocol gating and `dataGeneration`; the shared conformance scenarios in `packages/contracts/conformance`.
- **Depends on.** [V3-04](#v3-04--backend-accounts-core), [V3-06](#v3-06--backend-planner-domain-model).
- **Parallel with.** V3-12, V3-13.
- **Requires owner approval of.** P-59, P-76, P-77, P-80, P-81.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY3, AC-SY7, AC-SY8, AC-SY9, AC-SY10, AC-SY14, AC-SY18, AC-SY25, AC-SY28, AC-SY29 (server). [AC-BE](V3_SPEC.md#ac-be-backend-platform): AC-BE8.
- **Verification.** Rules `backend` and `contracts`; the conformance suite; concurrency tests for the revision lock. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-07 (Server sync push) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-59, P-76, P-77, P-80 or P-81 is still pending owner review, stop and ask the owner before changing anything. Read docs/SYNC_PROTOCOL.md sections #4-revisions-and-cursors, #5-local-change-capture (#coalescing-and-batches), #6-push, #8-idempotency-and-retries, #9-deletion-and-tombstones, #10-conflict-detection-and-resolution (#field-merge, #conflict-matrix), #11-dayflow-specific-rules and #15-sync-protocol-compatibility, docs/ARCHITECTURE.md#api-versioning-and-compatibility, and docs/V3_SPEC.md#ac-sy-synchronization. Scope: POST /v1/sync/push with the account revision lock taken by every writer, one commit revision per batch, field-level merge by value with max for generated_through, the create evaluation order, all-or-nothing groups, idempotency by batch and op for 180 days, adjusted results, natural_key_conflict, the Dayflow-Sync-Protocol header with client_upgrade_required, dataGeneration with 409 resetRequired; JSON conformance scenarios in packages/contracts/conformance. Exclusions: no pull, snapshot, retention or migration upload (V3-08, V3-09), no Android changes, nothing from later V3 tasks or later releases. Acceptance: AC-SY3, AC-SY7, AC-SY8, AC-SY9, AC-SY10, AC-SY14, AC-SY18, AC-SY25, AC-SY28, AC-SY29 (server), AC-BE8. Verify with the backend and contracts rules, the conformance suite and concurrency tests, and the PR's Android checks and Backend checks. Update docs/SYNC_PROTOCOL.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-08 · Server sync pull, snapshot and retention

- **Scope.** Pull pages ending on revision boundaries with `upTo`, the snapshot (`startRevision`, tombstones within the horizon) and the retention job.
- **Depends on.** [V3-07](#v3-07--server-sync-push).
- **Parallel with.** V3-13, V3-14.
- **Requires owner approval of.** P-83.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY4, AC-SY5, AC-SY26 (server). [AC-BE](V3_SPEC.md#ac-be-backend-platform): AC-BE8.
- **Verification.** Rules `backend` and `contracts`; the conformance suite. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-08 (Server sync pull, snapshot and retention) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-83 is still pending owner review, stop and ask the owner before changing anything. Read docs/SYNC_PROTOCOL.md sections #4-revisions-and-cursors, #7-pull (#staged-apply), #8-idempotency-and-retries, #9-deletion-and-tombstones, #12-bootstrap-and-full-resynchronization and #17-failure-modes, and docs/V3_SPEC.md#ac-sy-synchronization. Scope: GET /v1/sync/changes with pages that end on revision boundaries and an upTo fixed by the first page; GET /v1/sync/snapshot keyset-paged by (entity, id) with startRevision, dataGeneration and tombstones within the horizon; resetRequired for cursors older than 180 days; the retention job for tombstones and processed operations, taking the account lock; conformance scenarios for pulls under concurrent pushes. Exclusions: no migration upload or account replace (V3-09), no Android changes, nothing from later V3 tasks or later releases. Acceptance: AC-SY4, AC-SY5, AC-SY26 (server), AC-BE8. Verify with the backend and contracts rules and the conformance suite, and the PR's Android checks and Backend checks. Update docs/SYNC_PROTOCOL.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-09 · Server migration upload and account replace

- **Scope.** Resumable upload sessions in the modes `initial`, `merge` and `replace`; an idempotent commit that returns revisions; merge conflicts; the account replace (absent rows tombstoned as `replaced`, `generated_through` reset to the backup's value, `dataGeneration` incremented). Two rules from [Existing data migration protocol](SYNC_PROTOCOL.md#14-existing-data-migration-protocol): merge-upload rows go through the create evaluation order (a tombstoned ID returns as a Deleted conflict entry holding the uploaded row, and untouched generated rows on or before `generated_through` are dropped); the replace commit clears `deleted` tombstones for IDs the backup restores.
- **Depends on.** [V3-08](#v3-08--server-sync-pull-snapshot-and-retention).
- **Parallel with.** V3-14, V3-15a, V3-15b.
- **Requires owner approval of.** P-85, P-86.
- **Acceptance.** [AC-MG](V3_SPEC.md#ac-mg-migration-and-backup): AC-MG2, AC-MG3, AC-MG4, AC-MG8 (server). [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY25.
- **Verification.** Rules `backend` and `contracts`; integration tests for interrupted, duplicate and replayed commits. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-09 (Server migration upload and account replace) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-85 or P-86 is still pending owner review, stop and ask the owner before changing anything. Read docs/SYNC_PROTOCOL.md sections #14-existing-data-migration-protocol (#upload-snapshot, #account-replace-journal), #backup-and-restore and #17-failure-modes, docs/BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned and docs/V3_SPEC.md#ac-mg-migration-and-backup. Scope: POST /v1/migration/uploads with modes initial, merge and replace and an optional restore ID, chunk uploads, staging that expires after 7 days, and an idempotent commit under the account lock that validates hard references and returns the commit revision, row revisions, conflicts and dataGeneration; merge by ID only, never by name, with name collisions renamed and (series, date) collisions detached; every merge-upload row goes through the create evaluation order, so an ID with a deleted tombstone is not created and comes back as a Deleted conflict entry holding the uploaded row, and untouched generated rows on or before the stored generated_through are dropped (docs/SYNC_PROTOCOL.md#14-existing-data-migration-protocol); the account replace that tombstones absent rows as replaced, resets each series' generated_through to the uploaded value and increments dataGeneration and clears deleted tombstones for the IDs the backup restores, idempotent by restore ID. Exclusions: no Android changes, nothing from later V3 tasks or later releases. Acceptance: AC-MG2, AC-MG3, AC-MG4, AC-MG8 (server), AC-SY25. Verify with the backend and contracts rules, including interrupted, duplicate and replayed commit tests, and the PR's Android checks and Backend checks. Update docs/SYNC_PROTOCOL.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-10 · Android build channels

- **Scope.** Product flavors `everyday` and `dev` in `androidApp` only, an accounts flag, `INTERNET` only in the dev manifest, a backend URL per build, dependencies that add manifest components declared per flavor, and a merged-manifest check in `build`. The Kordrun Gradle commands and README build commands are updated for the flavor task names.
- **Depends on.** [V3-01](#v3-01--architecture-and-specifications).
- **Parallel with.** V3-02 to V3-09, V3-11.
- **Requires owner approval of.** P-87.
- **Acceptance.** [AC-MR](V3_SPEC.md#ac-mr-monorepo-and-ci): AC-MR1. [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS1, AC-DS3, AC-DS5.
- **Verification.** Rule `gradle-config` (`android-build`). Both variants installed side by side on an emulator, the everyday data untouched. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-10 (Android build channels) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-87 is still pending owner review, stop and ask the owner before changing anything. Read docs/V3_SPEC.md#8-development-safety-and-activation and #ac-ds-development-safety, docs/ARCHITECTURE.md#android-sync-and-accounts, docs/MONOREPO.md#9-kordrun and the README build section. Scope: product flavors in androidApp only (first verify AGP 9 variant support for the composeApp Kotlin Multiplatform library and report it): everyday keeps applicationId app.dayflow with the accounts flag off and no INTERNET permission; dev uses the .dev suffix, the accounts flag on, INTERNET in the dev manifest and a backend URL per build; per-flavor declaration of dependencies that add manifest components; a merged-manifest check wired into build that fails if the everyday merged manifest has INTERNET or a new runnable component; updated Gradle command names in kordrun.config.json and the README. Exclusions: no networking, authentication or sync code, no schema change, no visible behavior change in everyday, nothing from later V3 tasks or later releases. Acceptance: AC-MR1, AC-DS1, AC-DS3, AC-DS5. Verify with the gradle-config rule, install both variants side by side on an emulator and confirm the everyday data is untouched, and the PR's Android checks. Update README, AGENTS.md (or apps/mobile/AGENTS.md if V3-02 has merged) and docs/ARCHITECTURE.md. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-11 · Android ordering by sort keys

- **Scope.** Room schema 15: `sort_key` on `categories`, `list_items`, `task_checklist_items` and `series_checklist_items`, backfilled from the current order; `position` removed with a table rebuild; repositories and UI move to the keys (one row written per move); backup export writes ranks as `position` and restore derives keys. Safe for the everyday build.
- **Depends on.** [V3-01](#v3-01--architecture-and-specifications).
- **Parallel with.** V3-02 to V3-10.
- **Requires owner approval of.** P-78, P-87.
- **Acceptance.** [AC-MG](V3_SPEC.md#ac-mg-migration-and-backup): AC-MG1, AC-MG7. [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY13 (local). [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS6.
- **Verification.** Rules `storage` and `shared-ui`; 14 → 15 migration tests; an in-place device upgrade with populated data; the reorder device acceptance classes (`CategoryManagementAcceptanceTest`, `SubtaskReorderAcceptanceTest`) and the backup fixtures. Manual acceptance `android-ui`. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-11 (Android ordering by sort keys) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-78 or P-87 is still pending owner review, stop and ask the owner before changing anything. Read docs/DATA_MODEL.md#schema-15-ordering, docs/SYNC_PROTOCOL.md#ordering, docs/BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned, docs/V3_SPEC.md#8-development-safety-and-activation and #ac-mg-migration-and-backup. Scope: Room schema 15 adding sort_key to categories, list_items, task_checklist_items and series_checklist_items, backfilled from the current order, and removing position with a table rebuild using only SQLite 3.18 features; reads order by (sort_key, id); repositories and the reorder UI write one row per move; backup export writes ranks as position and restore derives keys, with format 3 and all fixtures unchanged. Visible behavior stays as v2. Exclusions: no sync tables or triggers (V3-12), no networking, nothing from later V3 tasks or later releases. Acceptance: AC-MG1, AC-MG7, AC-SY13 (local), AC-DS6. Verify with the storage and shared-ui rules, 14 to 15 migration tests, an in-place upgrade on an emulator with populated data after an export, the reorder device acceptance classes per docs/ANDROID_UI_VERIFICATION.md, and the PR's Android checks. Update docs/DATA_MODEL.md, README and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-12 · Android sync metadata and change capture

- **Scope.** Room schema 16: the sync tables, staging, the replace journal and the editor baseline table; capture triggers using only SQLite 3.18 features; the fail-closed transaction context; UUIDv5 IDs for generated occurrences and their items; `generated_through` captured with the `max` rule; tests banning REPLACE and UPSERT on synced tables and comparing the trigger set with the synced-table list. Capture stays dormant until a binding starts (`migrating`).
- **Depends on.** [V3-11](#v3-11--android-ordering-by-sort-keys).
- **Parallel with.** V3-03 to V3-09.
- **Requires owner approval of.** P-75, P-77, P-87.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY2, AC-SY9, AC-SY10 (local), AC-SY20, AC-SY22, AC-SY23, AC-SY24, AC-SY29. [AC-MG](V3_SPEC.md#ac-mg-migration-and-backup): AC-MG7, AC-MG10. [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS6.
- **Verification.** Rule `storage`; 15 → 16 migration tests; an in-place device upgrade; the extended `WriteHelperGateTest` and `BackupInventoryTest`. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-12 (Android sync metadata and change capture) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-75, P-77 or P-87 is still pending owner review, stop and ask the owner before changing anything. Read docs/DATA_MODEL.md#schema-16-sync-metadata, docs/SYNC_PROTOCOL.md sections #2-data-classification, #5-local-change-capture (#origins-and-transaction-context, #captured-columns, #coalescing-and-batches), #recurring-generation and #data-epoch, and docs/V3_SPEC.md#ac-sy-synchronization and #ac-mg-migration-and-backup. Scope: Room schema 16 with the device-local sync tables, staging tables, replace journal and editor baseline table; capture triggers from one definition list, created by the migration and the database-creation callback, using only SQLite 3.18 features; the sync_tx_context row written after requireCurrent() and failing closed while capture is on; origins user, generated, remote, seed, replace and schema; UUIDv5 IDs for newly generated occurrences and items, generation that skips locally tombstoned IDs, generated_through captured with max; tests that ban REPLACE and UPSERT on synced tables and compare the trigger set and captured columns with the synced-table list on fresh and migrated databases; the new tables excluded in BackupInventoryTest. Capture stays dormant (capture_enabled 0) until a binding starts (migrating), and visible behavior stays as v2. Exclusions: no networking, no editor changes (V3-13), nothing from later V3 tasks or later releases. Acceptance: AC-SY2, AC-SY9, AC-SY10 (local), AC-SY20, AC-SY22, AC-SY23, AC-SY24, AC-SY29, AC-MG7, AC-MG10, AC-DS6. Verify with the storage rule, 15 to 16 migration tests, an in-place upgrade on an emulator after an export, and the PR's Android checks. Update docs/DATA_MODEL.md, docs/SYNC_PROTOCOL.md where details change, and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-13 · Android editor baselines

- **Scope.** Baselines for the task, goal, category, list and list-item editors; saves that write only changed fields; the checklist diff against the baseline item set; a local conflict prompt; a kept draft when its task was deleted elsewhere. Designed in the prototype first.
- **Depends on.** [V3-12](#v3-12--android-sync-metadata-and-change-capture).
- **Parallel with.** V3-04 to V3-09, V3-14.
- **Requires owner approval of.** P-79 (revises how D-20 writes), P-87.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY12. [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS6.
- **Verification.** Rules `storage` and `shared-ui`; the editor device acceptance classes; manual acceptance `android-ui`. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-13 (Android editor baselines) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-79 or P-87 is still pending owner review, stop and ask the owner before changing anything. Read docs/SYNC_PROTOCOL.md sections #preferences-and-drafts, #what-the-user-sees and #data-epoch, docs/DATA_MODEL.md#schema-16-sync-metadata, docs/DESIGN.md and docs/V3_SPEC.md#5-offline-planning-and-synchronization and #ac-sy-synchronization. Scope: design the editor conflict prompt and the kept-draft choice in docs/task-flow-prototype.html first; the task, goal, category, list and list-item editors keep the baseline they opened with (the task baseline in editor_draft_baseline, outside the backup); saves write only fields changed from the baseline in one atomic write; the checklist save deletes only baseline items the user removed; a field changed both locally and in storage since the baseline asks before writing; a draft whose task no longer exists offers Save as a new task or Discard; a restored draft without a baseline uses the stored row. Exclusions: no networking, nothing from later V3 tasks or later releases. Acceptance: AC-SY12, AC-DS6. Verify with the storage and shared-ui rules, the editor device acceptance classes and docs/ANDROID_UI_VERIFICATION.md on an emulator, and the PR's Android checks. Update docs/DESIGN.md and affected docs. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-14 · Android accounts and sign-in

- **Scope.** Dev flavor only: the Ktor client, the authentication screens, Credential Manager for Google, the Keystore-encrypted token, the installation ID, and the backup and transfer exclusions for dev. Sign-in yields a verified session; the binding stays `none`, and the dev planner stays ungated until V3-15b's bootstrap binds the account. Designed in the prototype first.
- **Depends on.** [V3-05](#v3-05--backend-google-sign-in-linking-and-deletion), [V3-10](#v3-10--android-build-channels), [V3-12](#v3-12--android-sync-metadata-and-change-capture).
- **Parallel with.** V3-08, V3-09, V3-13.
- **Requires owner approval of.** P-69, P-70, P-90 (dev part), P-91, P-92.
- **Acceptance.** [AC-AU](V3_SPEC.md#ac-au-accounts-and-authentication): AC-AU2, AC-AU10, AC-AU13, AC-AU17. [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS4 (dev).
- **Verification.** Rules `shared-kotlin`, `storage` and `shared-ui`; host tests with Ktor's MockEngine; manual acceptance `android-ui` on the dev flavor against the local stack; AC-DS5 still passes. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-14 (Android accounts and sign-in) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-69, P-70, P-90, P-91 or P-92 is still pending owner review, stop and ask the owner before changing anything. Read docs/AUTHENTICATION.md sections #4-email-and-password, #5-google-sign-in (#oauth-clients-and-signing), #8-credential-storage-on-android, #9-offline-access-and-revocation, #10-sign-out-switching-and-isolation, #13-endpoints and #15-flows, docs/ARCHITECTURE.md#android-sync-and-accounts, docs/V3_SPEC.md#4-accounts-and-authentication, #8-development-safety-and-activation and #ac-au-accounts-and-authentication. Scope: design the welcome, sign-in, registration, code entry, reset and account card screens in docs/task-flow-prototype.html first; a Ktor client in shared code with the engine in androidMain and API DTOs that ignore unknown keys; Credential Manager Google sign-in with the server nonce; the session token encrypted with a non-exportable Keystore key and stored with a random installation ID in noBackupFilesDir; sign-in that yields a verified session while the binding stays none (no upload or bootstrap here), with the dev planner left ungated until V3-15b's bootstrap binds the account; one account per installation; dev-flavor backup and transfer exclusions and OS-restore detection inputs; everything reachable only in the dev flavor. Exclusions: no sync engine, bootstrap or binding (V3-15a, V3-15b), no change to the everyday build's behavior or merged manifest, nothing from later V3 tasks or later releases. Acceptance: AC-AU2, AC-AU10, AC-AU13, AC-AU17, AC-DS4 (dev). Verify with the shared-kotlin, storage and shared-ui rules, host tests with MockEngine, docs/ANDROID_UI_VERIFICATION.md on the dev flavor against the local stack, the merged-manifest check, and the PR's Android checks. Update docs/AUTHENTICATION.md, docs/DESIGN.md and README. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-15 · Android sync engine

The sync engine runs as two parts under this heading, each with its own prompt and PR, merged in order: V3-15a, then V3-15b. Together they count as one of the 19 tasks.

### V3-15a · Android push, pull and conflicts

- **Scope.** Batch building at transaction boundaries with coalescing, including the deterministic-ID delete (UUIDv5 occurrences, their copied checklist items and the six seed categories never cancel a create followed by a delete); push with frozen resends; staged pull applied in one epoch-checked transaction, and conflict storage; the client conflict rules (M25 to M33); the WorkManager worker in the dev source set with the process-wide sync mutex, backoff and `Retry-After`; reminder rescheduling after an apply. Runs only on a bound installation; binding itself is V3-15b.
- **Depends on.** [V3-08](#v3-08--server-sync-pull-snapshot-and-retention), [V3-13](#v3-13--android-editor-baselines), [V3-14](#v3-14--android-accounts-and-sign-in).
- **Parallel with.** V3-09.
- **Requires owner approval of.** P-76, P-82, P-84.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY1, AC-SY3, AC-SY4, AC-SY8, AC-SY9, AC-SY10, AC-SY13, AC-SY14, AC-SY15, AC-SY16, AC-SY17, AC-SY18, AC-SY19, AC-SY26, AC-SY27, AC-SY28, AC-SY29.
- **Verification.** Rules `shared-kotlin` and `storage`; the conformance suite in host tests; two dev emulators against the local stack, bound through a test fixture until V3-15b exists. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-15a (Android push, pull and conflicts) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-76, P-82 or P-84 is still pending owner review, stop and ask the owner before changing anything. Goal: a bound dev installation pushes its captured changes and pulls other devices' changes without silent loss. Read docs/SYNC_PROTOCOL.md sections #5-local-change-capture (#coalescing-and-batches), #6-push, #7-pull (#staged-apply), #8-idempotency-and-retries, #9-deletion-and-tombstones, #10-conflict-detection-and-resolution (#field-merge, #conflict-matrix, #what-the-user-sees), #11-dayflow-specific-rules (#reminders-and-time-zones), #13-scheduling-and-status and #17-failure-modes, docs/ARCHITECTURE.md#android-sync-and-accounts and docs/V3_SPEC.md#ac-sy-synchronization. Scope: batch building at local transaction boundaries with coalescing in Kotlin, where deterministic IDs (UUIDv5 occurrences, their copied checklist items and the six seed categories) never cancel a create followed by a delete but push one delete with its base; push with frozen, byte-identical resends until acknowledged; staged pull to upTo, continuing at once when the final page reports lastRevision above upTo, applied in one epoch-checked transaction with origin remote; conflict storage in sync_conflicts; the client rules for M25 to M33, including not_found handling; reminder rescheduling through the existing reconciler after an apply; a WorkManager worker in the dev source set with one process-wide sync mutex, exponential backoff and Retry-After; protocol and merge logic in commonMain. Exclusions: no bootstrap, full resynchronization, outbox replay, dataGeneration reset or binding (V3-15b), no status card, conflicts screen or logout UI (V3-16), no migration upload (V3-17), no change to the everyday build's behavior, nothing from later V3 tasks or later releases. Acceptance: AC-SY1, AC-SY3, AC-SY4, AC-SY8, AC-SY9, AC-SY10, AC-SY13, AC-SY14, AC-SY15, AC-SY16, AC-SY17, AC-SY18, AC-SY19, AC-SY26, AC-SY27, AC-SY28, AC-SY29. Verify with the shared-kotlin and storage rules, the conformance scenarios from packages/contracts in host tests, two dev emulators against the local stack (bound through a test fixture), and the PR's Android checks. Update docs/SYNC_PROTOCOL.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

### V3-15b · Android bootstrap, resynchronization and binding

- **Scope.** Bootstrap and full resynchronization through staging, with outbox replay; the `dataGeneration` reset; the fresh-device binding: a transaction that sets `migrating` and turns capture on, then `bound` only when the bootstrap commits (no direct `none` → `bound` step); into an empty account, the fresh device keeps its seed categories and pushes them. From here the dev planner follows the [planner gate](AUTHENTICATION.md#9-offline-access-and-revocation).
- **Depends on.** [V3-15a](#v3-15a--android-push-pull-and-conflicts).
- **Parallel with.** V3-09.
- **Requires owner approval of.** P-70, P-81, P-83, P-86.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY5, AC-SY11, AC-SY21, AC-SY25. [AC-AU](V3_SPEC.md#ac-au-accounts-and-authentication): AC-AU1, AC-AU3 (dev).
- **Verification.** Rules `shared-kotlin`, `storage` and `shared-ui`; the conformance suite in host tests; a fresh dev install signing in to an empty account and to an account with data, offline across restarts with the backend stopped, on two dev emulators against the local stack; manual acceptance `android-ui` for the gated planner. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-15b (Android bootstrap, resynchronization and binding) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-70, P-81, P-83 or P-86 is still pending owner review, stop and ask the owner before changing anything. Goal: a fresh dev installation binds to its account through a bootstrap, and any device recovers from an expired cursor or an account replace without losing pending changes. Read docs/SYNC_PROTOCOL.md sections #4-revisions-and-cursors, #categories, #data-epoch, #12-bootstrap-and-full-resynchronization (#outbox-replay), #13-scheduling-and-status, #14-existing-data-migration-protocol, #15-sync-protocol-compatibility, #16-sequence-diagrams and #17-failure-modes, docs/AUTHENTICATION.md#9-offline-access-and-revocation, and docs/V3_SPEC.md#ac-sy-synchronization and #ac-au-accounts-and-authentication. Scope: bootstrap and full resynchronization through the snapshot, the catch-up pull and staging, then one epoch-advancing replace transaction with outbox replay; the dataGeneration reset on 409 resetRequired before any push; the fresh-device path: the fresh-install predicate, a transaction that sets binding_state migrating and turns capture on, then bound only when the bootstrap commits, with no direct none to bound step; into an empty account, keeping the local seed categories and pushing their creates so the account starts with them; gating the dev planner by the planner gate in docs/AUTHENTICATION.md#9-offline-access-and-revocation, after which it works offline. Exclusions: no upload snapshot, ownership prompt, merge choice or signed-in restore (V3-17), no status card, conflicts screen or logout UI (V3-16), no change to the everyday build's behavior, nothing from later V3 tasks or later releases. Acceptance: AC-SY5, AC-SY11, AC-SY21, AC-SY25, AC-AU1, AC-AU3 (dev). Verify with the shared-kotlin, storage and shared-ui rules, the conformance scenarios in host tests, a fresh dev install against an empty account and an account with data on two emulators against the local stack, offline use across restarts with the backend stopped, docs/ANDROID_UI_VERIFICATION.md for the gated planner, and the PR's Android checks. Update docs/SYNC_PROTOCOL.md and docs/AUTHENTICATION.md where details change. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-16 · Android sync status, conflicts and sign-out

- **Scope.** The Profile account card with status and Sync now, the Sync conflicts screen, logout with pending changes, revocation and upgrade handling, and the account deletion UI. Designed in the prototype first.
- **Depends on.** [V3-15b](#v3-15b--android-bootstrap-resynchronization-and-binding).
- **Parallel with.** V3-09, V3-18.
- **Requires owner approval of.** P-71, P-72, P-84, P-92.
- **Acceptance.** [AC-SY](V3_SPEC.md#ac-sy-synchronization): AC-SY6, AC-SY7 (UI), AC-SY8 (UI). [AC-AU](V3_SPEC.md#ac-au-accounts-and-authentication): AC-AU11, AC-AU12, AC-AU14.
- **Verification.** Rule `shared-ui`; manual acceptance `android-ui` on the dev flavor. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-16 (Android sync status, conflicts and sign-out) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-71, P-72, P-84 or P-92 is still pending owner review, stop and ask the owner before changing anything. Read docs/V3_SPEC.md#4-accounts-and-authentication and #5-offline-planning-and-synchronization, docs/SYNC_PROTOCOL.md#what-the-user-sees and #13-scheduling-and-status, docs/AUTHENTICATION.md#9-offline-access-and-revocation, #10-sign-out-switching-and-isolation, #11-account-deletion-and-recovery and #15-flows, and docs/V3_SPEC.md#ac-sy-synchronization and #ac-au-accounts-and-authentication. Scope: design the screens in docs/task-flow-prototype.html first; the Profile account card with status, last sync, pending and conflict counts, Sync now, Sign out, Sign out other devices and Delete account; Profile -> Sync conflicts with both values and each entry's actions; notices; the logout flow that syncs first, warns with counts and offers Sync now, Export backup, Log out and delete local data and Cancel, then wipes everything the account left on the device; revocation and update-required banners; deletion with re-authentication and export first; Log out enabled in the dev flavor only. Exclusions: no migration flow (V3-17), no change to the everyday build's behavior, nothing from later V3 tasks or later releases. Acceptance: AC-SY6, AC-SY7 (UI), AC-SY8 (UI), AC-AU11, AC-AU12, AC-AU14. Verify with the shared-ui rule and docs/ANDROID_UI_VERIFICATION.md on the dev flavor against the local stack, and the PR's Android checks. Update docs/DESIGN.md and README. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-17 · Android existing-data migration and signed-in backup

- **Scope.** The upload snapshot, export before upload, the fresh-install predicate, the choice and merge for an account with data, cancel and resume, the journaled signed-in restore, and OS-restore detection. Designed in the prototype first.
- **Depends on.** [V3-09](#v3-09--server-migration-upload-and-account-replace), [V3-16](#v3-16--android-sync-status-conflicts-and-sign-out).
- **Parallel with.** V3-18.
- **Requires owner approval of.** P-85, P-86, P-90.
- **Acceptance.** [AC-MG](V3_SPEC.md#ac-mg-migration-and-backup): AC-MG2, AC-MG3, AC-MG4, AC-MG5, AC-MG6, AC-MG8, AC-MG9, AC-MG11, AC-MG12, AC-MG13. [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS4 (detection).
- **Verification.** Rules `storage` and `shared-ui`; real schema 14 database copies; interrupted-upload and replace-crash device tests; a v2 rollback restore; `BackupRestoreAcceptanceTest`; manual acceptance `android-ui`. Required check: Android checks.

```text
/kordrun:task Implement Dayflow V3-17 (Android existing-data migration and signed-in backup) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if P-85, P-86 or P-90 is still pending owner review, stop and ask the owner before changing anything. Read docs/V3_SPEC.md#6-existing-data-migration and #7-backup-and-restore-with-an-account, docs/SYNC_PROTOCOL.md#14-existing-data-migration-protocol (#upload-snapshot, #account-replace-journal), #backup-and-restore and #17-failure-modes, docs/BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned, docs/AUTHENTICATION.md#8-credential-storage-on-android and docs/V3_SPEC.md#ac-mg-migration-and-backup. Scope: design the ownership confirmation, export-before-upload warning, account-with-data choice and signed-in restore confirmation in docs/task-flow-prototype.html first; the snapshot transaction that writes the automatic format 3 backup and the upload snapshot from one read and sets binding_state migrating; upload only after an export or the rollback warning; resume, cancel before commit and commit handling; the fresh-install predicate; Use account data and Add this device's data; the journaled signed-in restore holding the sync mutex; detection of a bound database restored by the OS. Exclusions: no change to the everyday build's behavior, no backup format change, nothing from later V3 tasks or later releases. Acceptance: AC-MG2, AC-MG3, AC-MG4, AC-MG5, AC-MG6, AC-MG8, AC-MG9, AC-MG11, AC-MG12, AC-MG13, AC-DS4 (detection). Verify with the storage and shared-ui rules, real schema 14 database copies, interrupted-upload and replace-crash tests on an emulator, a rehearsed rollback to a v2 build with the exported file, BackupRestoreAcceptanceTest, docs/ANDROID_UI_VERIFICATION.md on the dev flavor, and the PR's Android checks. Update README (backup section), docs/BACKUP_FORMAT.md and docs/DESIGN.md. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-18 · Production infrastructure

- **Scope.** `infrastructure/production` for the owner-chosen provider: the container image, migrations as a release step, secrets in the host's store, TLS, managed PostgreSQL with point-in-time recovery and a restore drill, the email provider, an uptime check with an owner alert, the deploy workflow and the off-app deletion route if required.
- **Depends on.** [V3-03](#v3-03--backend-foundation-and-local-stack); finishes after [V3-09](#v3-09--server-migration-upload-and-account-replace).
- **Parallel with.** V3-04 to V3-17 (including V3-15a and V3-15b).
- **Requires owner approval of.** The owner choices in P-63 (hosting provider, domain, email provider).
- **Acceptance.** [AC-OP](V3_SPEC.md#ac-op-production-and-end-to-end): AC-OP1, AC-OP2, AC-OP3, AC-OP4, AC-OP5.
- **Verification.** Adds the `infra-validate` command; deploy rehearsal and restore drill evidence. Required checks: Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-18 (Production infrastructure) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice. First step: read docs/DECISIONS.md; if the hosting provider, domain or email provider in P-63 has not been chosen by the owner, stop and ask the owner before changing anything. Read docs/ARCHITECTURE.md#production-requirements, #configuration-and-secrets and #logging-observability-and-health, docs/MONOREPO.md#6-versioning-and-releases, #7-continuous-integration and #8-deployment, docs/AUTHENTICATION.md#11-account-deletion-and-recovery and #14-threats-and-mitigations, and docs/V3_SPEC.md#ac-op-production-and-end-to-end. Scope: infrastructure/production for the chosen provider; one container image of apps/backend; migrations as a separate release step; secrets only in the host's secret store and separate Google clients per environment; TLS only; managed PostgreSQL with point-in-time recovery and a recorded restore drill; the email provider behind the mail port; rate limits on authentication endpoints; an uptime check with an owner alert; a deploy workflow; the off-app deletion route if the distribution policy requires it (verify first); the infra-validate Kordrun command. Exclusions: no Android changes, no activation in the everyday build (V3-19), no multi-region or Kubernetes, nothing from later V3 tasks or later releases. Acceptance: AC-OP1, AC-OP2, AC-OP3, AC-OP4, AC-OP5. Verify with infra-validate, a deploy rehearsal and the restore drill recorded in the task audit, and the PR's Android checks and Backend checks. Update docs/ARCHITECTURE.md, docs/MONOREPO.md and README. Report evidence and gaps. Open one PR to main and do not merge.
```

## V3-19 · End-to-end verification and activation gate

- **Scope.** Two-device end-to-end runs against production, with the past-retention scenario on a production-like deployment that uses a shortened retention or aged fixtures (retention is server configuration, 180 days by default and in production); migration of a backup copy of the owner's real data; a rehearsed rollback; then accounts, `INTERNET` and the backup exclusions enabled in the everyday flavor, and the everyday SHA-1 registered.
- **Depends on.** All of V3-02 to V3-18, including both parts of V3-15.
- **Parallel with.** Nothing.
- **Requires owner approval of.** Owner sign-off on every remaining proposal.
- **Acceptance.** [AC-DS](V3_SPEC.md#ac-ds-development-safety): AC-DS2, AC-DS4. [AC-OP](V3_SPEC.md#ac-op-production-and-end-to-end): AC-OP6. [AC-AU](V3_SPEC.md#ac-au-accounts-and-authentication): AC-AU3 (everyday), AC-AU4, AC-AU17. [AC-MG](V3_SPEC.md#ac-mg-migration-and-backup): AC-MG12.
- **Verification.** The full device suite, the documented end-to-end procedure on two devices, rule `gradle-config`; required checks Android checks and Backend checks.

```text
/kordrun:task Implement Dayflow V3-19 (End-to-end verification and activation gate) from docs/V3_TASKS.md only. This explicitly extends the scope in AGENTS.md for this slice and is the only task that may enable accounts in the everyday build. First step: read docs/DECISIONS.md; if any proposal from P-55 to P-92 is still pending owner review, stop and ask the owner before changing anything. Read docs/V3_SPEC.md#8-development-safety-and-activation, #ac-ds-development-safety, #ac-op-production-and-end-to-end and #11-risks-and-mitigations, docs/SYNC_PROTOCOL.md#16-sequence-diagrams and #17-failure-modes, and docs/AUTHENTICATION.md#oauth-clients-and-signing. Scope: write and run the two-device end-to-end procedure against production (a conflict-matrix sample including M22 and M25 to M28, an older backup restored and regenerated, migration, logout, revocation and the journaled replace); run the past-retention scenario (an occurrence deleted longer ago than the retention horizon) on a production-like deployment with a shortened retention or with aged fixtures, because retention is server configuration (180 days by default and in production) and the run must not wait on production; migrate a backup copy of the owner's real data; rehearse the rollback to v2 with an exported file; with the owner's go-ahead, enable accounts, INTERNET and the backup and transfer exclusions in the everyday flavor and register its SHA-1. Exclusions: no new features, nothing from later releases. Acceptance: AC-DS2, AC-DS4, AC-OP6, AC-AU3 (everyday), AC-AU4, AC-AU17, AC-MG12. Verify with the gradle-config rule, the full device suite and the end-to-end procedure per docs/ANDROID_UI_VERIFICATION.md, and the PR's Android checks and Backend checks. Update README, AGENTS.md, docs/ROADMAP.md, docs/PRODUCT_SPEC.md and docs/V3_SPEC.md status to delivered only for what was verified. Report evidence and gaps. Open one PR to main and do not merge.
```
