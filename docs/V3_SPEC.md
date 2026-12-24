# Dayflow v3 · Connected foundation

Status: V3-01 (specifications), V3-02 (monorepo tooling, the contracts package and path-aware CI) and V3-03 (backend foundation and local stack) are delivered. V3-04 implements backend email accounts. V3-05 implements backend Google sign-in, linking, deletion and recovery. V3-06 implements the [backend planner model](DATA_MODEL.md#backend-planner-v3-06) and shared conformance fixtures. Later tasks remain planned. The Docker-dependent evidence of V3-03 (AC-BE2 through the local stack smoke, and the container-mode integration tests on PostgreSQL 18 for AC-BE3 and AC-BE7) comes from the pull request's Backend checks run, because the development machine has no Docker; locally the same integration suite runs against the owner's external PostgreSQL 18 test database (P-62 as revised on 2026-12-18, D-169).

v3 adds a Dayflow account, a NestJS and PostgreSQL backend and offline-first synchronization to the existing Android planner, and turns the repository into a monorepo. This document holds the product requirements, scope, acceptance criteria, owner decisions and risks. Mechanisms live in one place each and are linked, not repeated:

| Topic | Authoritative document |
| --- | --- |
| Repository layout, tooling, API contract source, CI and Kordrun | [MONOREPO](MONOREPO.md) |
| Accounts, sign-in, sessions, sign-out and deletion | [AUTHENTICATION](AUTHENTICATION.md) |
| Synchronization protocol, conflicts and existing-data migration protocol | [SYNC_PROTOCOL](SYNC_PROTOCOL.md) |
| Backend modules, API versioning, errors, configuration, testing and production | [ARCHITECTURE](ARCHITECTURE.md#connected-architecture-v3-planned) |
| Room schemas 15 and 16 | [DATA_MODEL](DATA_MODEL.md#planned-v3-changes-schemas-15-and-16) |
| Backup format with accounts | [BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned) |
| Implementation order and task prompts | [V3_TASKS](V3_TASKS.md) |
| Decision records | [DECISIONS](DECISIONS.md) |

**Tags.** **[C]** marks a confirmed owner requirement (a D-number). **[P-n]** marks a proposed default that is pending owner review, except P-55, P-56, P-88 and P-89, which the owner approved on 2026-12-17 (V3-02), and P-57, P-58, P-60, P-61 and P-62 (and the PostgreSQL major of P-63), which the owner approved on 2026-12-17 (V3-03), plus P-64, P-65, P-68 and P-73 on 2026-12-18 (V3-04) and P-66, P-67 and P-72 on 2026-12-19 (V3-05). The owner approved P-74, P-77, P-78, P-81, P-95 and P-96 on 2026-12-20 (V3-06). Approved proposals keep their tags for traceability. **[C, P-n]** pairs a confirmed requirement with its mechanism. See the [decision log](DECISIONS.md) for approval status.

## 1. Scope and status

v3 is the connected foundation of the [roadmap](ROADMAP.md) (D-158). It delivers:

- a mandatory Dayflow account, with email and password or Sign in with Google, needed once online and then kept offline (D-159, D-164);
- a NestJS and TypeScript backend with PostgreSQL, REST and OpenAPI, run locally against PostgreSQL (D-163; since 2026-12-18 the primary local workflow uses an external PostgreSQL 18 server, with Docker Compose for CI and optional isolated development, D-169);
- offline-first synchronization of planner data across the devices of one account, with visible conflict handling and no silent data loss (D-165);
- migration of existing local data (Room schema 14, backup format 3) into an account (D-164);
- a monorepo with independent applications, path-aware CI and one Kordrun project (D-160 to D-162).

Status: specified by task V3-01 (this document set). Implemented so far: the monorepo tooling (V3-02) and the backend foundation and local stack (V3-03); V3-04 adds email authentication, session and device endpoints. V3-05 adds server-side Google sign-in, linking, deletion and recovery. V3-06 adds the internal planner module. Sync endpoints remain planned. There is no per-resource CRUD API in v3. The current Android app is the v2 app described in [V2_SPEC](V2_SPEC.md); it has no network access and no account. Until the activation gate (V3-19) the everyday installation keeps that behavior (D-166, [section 8](#8-development-safety-and-activation)).

Version numbers in v3 continue the existing sequences: Room schema 15 (ordering) and 16 (sync metadata), backup format 3 unchanged, decisions from D-160 and proposals from P-55 (D-167).

## 2. Confirmed requirements

These are owner decisions. They are recorded in the [decision log](DECISIONS.md); this table states them so the acceptance criteria can cite them.

| ID | Confirmed requirement |
| --- | --- |
| D-158 | The connected foundation is v3, MCP is v4, web is v5 and delegated work is v6. Projects remain an unscheduled option. |
| D-159 | Starting in v3, first use requires an online Dayflow account registration or sign-in. Sign in with Google is offered for both. No guest mode. Once signed in, users can plan offline and changes sync automatically when connected. |
| D-160 | Dayflow stays one monorepo in the existing `mmihaylov94/dayflow` repository with the layout `apps/mobile`, `apps/backend` (NestJS and TypeScript), `apps/web` (future React), `apps/mcp` (future), `packages/contracts`, `packages/api-client` (only if justified), `infrastructure` and `docs`. No empty applications or speculative packages are created. |
| D-161 | Applications have independent builds, dependencies, tests, configuration, deployments and release versions. Gradle builds the mobile app; pnpm workspaces hold the TypeScript applications and packages; no Nx or Turborepo without a concrete requirement. No imports between application internals. Only the backend accesses PostgreSQL. OpenAPI is the API contract, with one defined source of truth. |
| D-162 | Each application has its own AGENTS.md guidance and Kordrun verification commands. CI is path-aware and handles shared-contract dependencies. Required checks are never left Pending. One Kordrun project with a centralized audit. |
| D-163 | The backend is a NestJS and TypeScript modular monolith with PostgreSQL, REST and OpenAPI, and Docker Compose for local development. D-163 stands; since 2026-12-18 ([D-169](DECISIONS.md), which revises only the local-development part of P-62) the primary local workflow uses an external PostgreSQL 18 server, and Docker Compose stays available for CI and optional isolated development. No premature microservices or unnecessary infrastructure. |
| D-164 | Existing local data is preserved during the migration to Dayflow accounts, and one account can be used on multiple devices. The other v3 account requirements are D-159. |
| D-165 | Room remains the source the Android UI reads and writes. Normal planner operations never depend on the network. Synchronization must not rely only on device timestamps or silent last-write-wins, must not lose data silently, and the specification defines which data syncs and which stays on the device. |
| D-166 | The current app stays usable throughout development. Mandatory authentication is not activated in the everyday installation before the backend and the migration are ready. |
| D-167 | Historical schema versions, backup formats and decision numbers are never renumbered. |
| D-168 | v1 and v2 are complete, and the personal trial and stabilization are complete. Projects remain an optional, unscheduled feature. Budgeting, fitness and nutrition are potential modules from v7 onwards. Extends D-158; proposals still pending review stay pending. |

## 3. Exclusions

Not in v3. Later releases are listed only as context ([roadmap](ROADMAP.md)).

| Excluded | Where it belongs |
| --- | --- |
| MCP access | v4 |
| Web application; no `apps/web` is created | v5 |
| Delegated AI work and agent execution | v6 |
| Budgeting, fitness and nutrition modules | Potential modules from v7 onwards (D-168) |
| Projects | Optional and unscheduled (D-168) |
| Sharing and collaboration | Unscheduled |
| iOS | Later delivery target |
| Calendar integration | After v3 |
| `packages/api-client` | No TypeScript consumer until the web application ([MONOREPO](MONOREPO.md#2-layout)) |
| Server-side recurrence generation | Devices keep generating occurrences |
| A public per-resource planner CRUD API | The sync API is the only planner API in v3 |
| Push or realtime transport (FCM, WebSockets) | Sync runs on WorkManager schedules and user actions |
| Several accounts on one installation | One account per installation (P-70) |
| End-to-end encryption | Not planned |
| Account data export beyond the existing local backup | Not planned |
| Reminder de-duplication across devices | Each device fires its own reminders (P-82) |
| An administration UI | Registration is configured on the server (P-73) |

## 4. Accounts and authentication

User-visible behavior. The mechanisms (library, sessions, storage, endpoints, threats) are in [AUTHENTICATION](AUTHENTICATION.md).

- **[C] First use is online.** A fresh installation shows a welcome screen with Sign in with Google and an email option. There is no guest mode and no way into the planner before an account is signed in (D-159).
- **[C, P-66] One Google flow.** The same Sign in with Google button registers a new user and signs in a returning one ([Google sign-in](AUTHENTICATION.md#5-google-sign-in)).
- **[P-65] Email and password.** Registration asks for an email and a password of 12 to 128 characters. Dayflow emails a 6-digit code; the account can be used only after the code is entered. A forgotten password is reset with an emailed code, and a reset signs out the other devices ([Email and password](AUTHENTICATION.md#4-email-and-password)).
- **[P-67, D-171] One account per email.** An invited new Google user must have a verified email. Require a fresh mailbox code unless the address is Gmail or Google-hosted Workspace. Google sign-in with the email of an existing account joins that account only when Google can vouch for the email; otherwise the user signs in with the password first and then links Google ([Account linking](AUTHENTICATION.md#6-account-linking-and-duplicate-prevention)).
- **[P-73] Invite-only start.** While registration is restricted, an email that is not on the server's allow-list sees "Dayflow registration is invite-only for now." ([Registration during private use](AUTHENTICATION.md#12-registration-during-private-use)).
- **[C, P-70] Offline after sign-in.** Once signed in, the planner opens, reads and saves without a connection and across restarts, including during a backend outage. If the session is revoked or expires, planning continues, sync pauses and a banner asks the user to sign in again; signing in to the same account resumes with the pending changes intact ([Offline access and revocation](AUTHENTICATION.md#9-offline-access-and-revocation)).
- **[P-70] One account per installation.** Signing in to a different account requires signing out first ([Sign-out, switching and isolation](AUTHENTICATION.md#10-sign-out-switching-and-isolation)).
- **[P-71] Logging out.** Log out tries to sync first. If changes are still pending or conflicts are unresolved, the user sees the counts with Sync now, Export backup, "Log out and delete local data" and Cancel. Logging out removes all of the account's data from the device and returns to the welcome screen; files the user exported are untouched.
- **[P-72] Deleting the account.** Profile offers Delete account after re-authentication. The server revokes all sessions immediately and permanently purges the account after 30 days. Signing in during grace offers Cancel deletion. The deleting device offers an export and removes local data. Other devices that receive `account_deleted` offer export and wipe. Devices offline through purge may miss the signal. [P-96](AUTHENTICATION.md#offline-devices-after-purge) requires them to isolate offline changes on ambiguous revocation until sign-in proves the same account ID or the user explicitly logs out and wipes the data.
- **[P-92] Screens.** Every v3 screen is designed in the [interactive prototype](task-flow-prototype.html) first (D-59): welcome, sign in and register (Google button and email), code entry, password reset, migration ownership and choice ([section 6](#6-existing-data-migration)), the Profile account card (sync status, Sync now, Sign out, Sign out other devices, Delete account), Sync conflicts, the logout warning and the banners. Profile's Log out becomes enabled in the dev build and in the everyday build at the gate; Profile settings stays disabled.

## 5. Offline planning and synchronization

User-visible behavior. The protocol is in [SYNC_PROTOCOL](SYNC_PROTOCOL.md).

- **[C] Offline first.** Every planner read and write uses the local Room database. No screen waits for the network, and a broken connection or backend never blocks or fails a save (D-165).
- **[C, P-74] What syncs.** Tasks (including repeating series and their occurrences), subtasks, series subtasks, lists and list items, categories and goals sync across the account's devices. Show completed, collapsed categories, the editor draft, reminder scheduling and delivery records, permission prompts and the restore journal stay on the device. The authoritative classification is [Data classification](SYNC_PROTOCOL.md#2-data-classification).
- **[C, P-84] When it syncs.** Automatically in the background when a connection is available, shortly after local changes, when the app starts or returns to the foreground, and on **Sync now**. The Profile account card shows the last sync time, the number of pending changes, offline, sign-in-required, update-required and error states, and the number of unresolved conflicts ([Scheduling and status](SYNC_PROTOCOL.md#13-scheduling-and-status)).
- **[C, P-76] Conflicts are visible.** No resolution compares device clocks. A change that could not be applied is never dropped silently: it appears in Profile → Sync conflicts with both values and an action (for example Keep mine or Keep other, Restore with my changes or Discard, Apply again, Delete this copy). Automatic adjustments, such as a task moved to a replacement category or a goal link cleared, show a notice ([What the user sees](SYNC_PROTOCOL.md#what-the-user-sees), [Conflict matrix](SYNC_PROTOCOL.md#conflict-matrix)).
- **[P-95] Fields that belong together stay together.** Fields that form one value merge as one unit, for example a task's planned day and time or a repeating series' rule ([Merge units](SYNC_PROTOCOL.md#merge-units)). Another device's change is never combined with half of yours, while unrelated fields, such as a title changed on one device and a priority on the other, still merge without asking. A change that would still leave an item invalid is refused as a whole and appears in Sync conflicts with Keep mine (applies your whole change to the current item, or opens the editor prefilled when it no longer fits) or Keep other. Example: a task is planned for Monday at 10:00; one device clears the day and time while another moves it to 14:00. Whichever device syncs second sees one conflict entry, and the task never ends up with a time but no day. Values stored before v3 that a change does not touch never block it.
- **[P-94] Offline changes sync as they were made.** Each change keeps the values it was made with, so a long offline queue syncs correctly even when its items were later changed again or deleted, and an interrupted sync resends exactly the same changes without applying any of them twice ([Coalescing and batches](SYNC_PROTOCOL.md#coalescing-and-batches)).
- **[P-79, P-95] Editors save only what you changed.** An editor opened before another device's change writes only the fields the user changed; fields that form one value, such as the planned day and time, count as one. If the same field changed on both sides, the editor asks before saving. Subtasks added elsewhere survive a save. A draft whose task was deleted on another device is kept and offers "Save as a new task" or Discard ([Preferences and drafts](SYNC_PROTOCOL.md#preferences-and-drafts)). This revises how D-20 saves are written.
- **[P-77] Repeating tasks.** An occurrence generated on two devices appears once, and a deleted occurrence does not come back ([Recurring generation](SYNC_PROTOCOL.md#recurring-generation)).
- **[P-80] Series edits.** A "This and following" edit, stop, delete or similar series operation applies completely or not at all. If another device changed the same series first, the user sees the other device's series and an Apply again entry ([Series operations](SYNC_PROTOCOL.md#series-operations)).
- **[P-78] Ordering.** Reorders of categories, list items and subtasks made on two devices converge; the same item moved on both devices is a conflict ([Ordering](SYNC_PROTOCOL.md#ordering)).
- **[P-81] Categories.** A task in a category deleted on another device moves to that delete's replacement category, or to a fallback category when there is none, with a notice, so no task or series is left pointing at a missing category and manual export keeps working; two new categories with the same name become "Name (2)" ([Categories](SYNC_PROTOCOL.md#categories)). The device that deleted the category shows no notice for each task it moved itself to the replacement it chose, at most one summary; a move to any other category, caused by a change on another device, still gets its own notice (D-180).
- **[P-82] Reminders.** Each device fires a task's reminder at the same wall-clock time in its own time zone, so it can fire on every device; completing the task on one device cancels its notification on the others after they sync ([Reminders and time zones](SYNC_PROTOCOL.md#reminders-and-time-zones)).
- **[C, P-59] Older app versions.** An app version the server no longer supports keeps working offline and shows "Update Dayflow to sync"; it cannot damage server data ([API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility)). An app version newer than the server supports also keeps working offline with all its changes, stops retrying automatically, checks again after an app update, at start-up or return to the foreground, on Sync now and every 6 hours, and resumes syncing as soon as the server accepts it (D-172).

## 6. Existing data migration

User-visible flow for a device that already holds v2 data. The protocol is in [Existing data migration protocol](SYNC_PROTOCOL.md#14-existing-data-migration-protocol); schemas 15 and 16 are in [DATA_MODEL](DATA_MODEL.md#planned-v3-changes-schemas-15-and-16).

- **[C] Nothing is lost on upgrade.** Upgrading to the v3 app keeps every task, series, subtask, list, category, goal and ID (D-164). Schema changes are non-destructive, under the existing [migration policy](DATA_MODEL.md#migration-policy).
- **[C, P-86] The user confirms the receiving account.** Before any upload Dayflow asks "Upload this device's data to <email>?" and shows the counts.
- **[C, P-86] A backup comes first.** Dayflow writes an automatic format 3 backup inside the app and asks the user to export it. The upload starts only after the export, or after the user skips past the warning "You won't be able to roll back to the previous version".
- **[C, P-86] An account that already has data needs a choice.** **Use account data on this device** replaces the local data with the account's (the local copy stays in the automatic and exported backups). **Add this device's data** merges it into the account: the same item is matched by ID, never by name; differences become conflicts and a duplicate category name becomes "Name (n)".
- **[P-86] A fresh installation is not asked.** A device whose only data is the unmodified default categories signs in and downloads the account with no ownership prompt or choice. If the account is still empty, the device keeps its default categories and uploads them, so the account starts with them ([P-81](SYNC_PROTOCOL.md#categories)).
- **[C, P-86] Interruptions are safe.** An interrupted upload resumes without duplicates. Edits made during the upload are kept and synced after it completes. Cancelling before completion leaves the device unbound and its data untouched.
- **[C, P-86] Rollback.** A v2 build cannot open a schema 15 or later database. Rolling back means uninstalling, installing v2 and restoring the exported backup.

## 7. Backup and restore with an account

The file format is in [BACKUP_FORMAT](BACKUP_FORMAT.md#accounts-and-synchronization-v3-planned).

- **[P-85] The format stays 3.** Backup formats 1 to 3 still restore, and existing fixtures do not change. Format numbers already used are never renumbered (D-167).
- **[P-85] Export is unchanged.** Export while signed in writes the same local snapshot as v2, with no credentials and no sync metadata.
- **[P-85] Restore while signed in replaces the account.** It needs a connection. The confirmation says that all Dayflow data in the account is replaced on every device and that this device's changes not yet synced at that moment are replaced, and it offers Export first. Other devices then refresh from the account ("Updating from your account…"). Their unsynced new items are kept, their unsynced edits to items that still exist merge as usual, and only their changes to items the restore removed appear as conflict entries ("Removed by a restore on another device"), so nothing is lost silently (M22, [Account replace journal](SYNC_PROTOCOL.md#account-replace-journal)).
- **[P-93] Planning continues during the restore.** After the confirmation the planner, the editor, repeating tasks and reminders keep working, online or offline, while the backup uploads. Changes made after the confirmation are kept and applied on top of the restored data; only the changes that were unsynced when the user confirmed are discarded, as the confirmation said. Repeating occurrences are generated again from the restored series. An edit to an item the backup does not contain, or a subtask added to it, becomes one conflict entry for that item ("Removed by a restore", with Restore with my changes or Discard), never a silent loss; deleting such an item needs nothing more, because the restore removed it too. A Show completed, collapsed-category or editor-draft change made after the confirmation wins over the backup's, with a notice ([Account replace journal](SYNC_PROTOCOL.md#account-replace-journal)).
- **[P-93] A private copy of the backup.** Before the restore can be confirmed, Dayflow copies the chosen file into its own private storage and checks the copy, so the restore never needs the original file again: it finishes even if the app is closed and the file is deleted in the meantime. This needs free storage of about twice the file's size plus 5 MB; otherwise confirmation stays unavailable with "Not enough free storage to restore safely; free N MB". If that copy is damaged before the account is replaced, the restore is cancelled and nothing changes ("The restore could not be finished because its saved copy was damaged. Your data was not changed. Choose the backup again."). If it is damaged afterwards, the account's data is still restored, and this device keeps its own draft, collapsed categories, Show completed, legacy trips and reminder delivery record, with a notice naming them ([Restore payload](SYNC_PROTOCOL.md#restore-payload)). The copy is private: it is never exported or offered as a backup, and it is deleted when the restore ends or at logout.
- **[P-93] Progress and temporary restrictions.** Profile shows the restore status and progress, and the planner shows a banner: changes made now are kept and applied after the restore. While the restore runs, a second restore and Sync now are unavailable and nothing else syncs. Only the final local step briefly shows the restoring screen, as a v2 restore does.
- **[P-93] Cancel, failure and interruption.** Cancel keeps every change, including the unsynced ones from before the confirmation. If the connection was lost just after the restore was sent, Cancel asks the server: either the restore is cancelled, or it had already happened and finishes. Offline, that answer waits for a connection while planning continues. A restore the server refuses changes nothing, keeps every change and shows a notice. A restore interrupted by a crash, a lost connection or an expired sign-in resumes where it stopped. No restore state locks the planner. Logging out during a restore is described in [Sign-out, switching and isolation](AUTHENTICATION.md#10-sign-out-switching-and-isolation).
- **[P-85] Restore without an account** (an installation with no account binding, such as the everyday build before the gate) stays the v2 local replace.

## 8. Development safety and activation

- **[C] The everyday installation is protected.** The current app stays usable throughout development, and mandatory authentication is not activated in it before the backend and the migration are ready (D-166).
- **[C, P-87] Two build channels.** Product flavors exist only in `androidApp` (`composeApp` is a Kotlin Multiplatform library; AGP 9 variant support for it is a **verify** item for V3-10):
  - `everyday`: application ID `app.dayflow` (unchanged, P-09), accounts flag off, no `INTERNET` permission until the gate;
  - `dev`: application ID suffix `.dev` (`app.dayflow.dev`), accounts on, `INTERNET` added by the dev manifest, backend URL set per build. It installs beside the everyday app and never touches its data.
- **[P-87] Manifest guard.** Dependencies that add manifest components (WorkManager, Credential Manager) are declared per flavor in `androidApp`, with their workers and launchers in the `dev` source set where possible; shared code stays behind interfaces. The build checks the everyday merged manifest: no `INTERNET` and no new runnable component (removed with `tools:node="remove"` if needed).
- **[P-87] Data-layer changes before the gate.** Schema 15, schema 16 and editor baselines may reach the everyday build before the gate only with unchanged visible behavior (P-78 preserves visible ordering, and any P-79 change still needs owner approval), migration tests, an in-place device upgrade and an export before installing.
- **[P-90] Device backup and transfer.** Android Auto Backup and device transfer are on by default today. Explicit extraction rules exclude the database, the automatic pre-migration backup, the upload snapshot, the restore payload directory (already outside both by its `noBackupFilesDir` location), the credential files and the sync preferences: in the dev flavor from V3-14 (when credentials first exist) and in everyday at V3-19. A bound database restored by the operating system (missing or different installation ID) is detected: sync is disabled and the user gets the migration choice ([Credential storage on Android](AUTHENTICATION.md#8-credential-storage-on-android)).
- **[P-66] Signing key.** The everyday installation is a debug build signed with the owner machine's debug keystore. That keystore is needed for both app updates and Google sign-in, so it must be backed up and its SHA-1 registered ([OAuth clients and signing](AUTHENTICATION.md#oauth-clients-and-signing)).
- **[C, P-87] Activation gate.** Only [V3-19](V3_TASKS.md#v3-19--end-to-end-verification-and-activation-gate) enables mandatory authentication in everyday, and only after production is in place, a backup copy of the owner's real data has been migrated, the rollback has been rehearsed, the two-device end-to-end runs pass and the owner has signed off every remaining proposal. It then turns on accounts, `INTERNET` and the backup exclusions in everyday and registers the everyday SHA-1.

The flavor and manifest mechanics for Android are summarized in [Android sync and accounts](ARCHITECTURE.md#android-sync-and-accounts).

## 9. Acceptance criteria

Each criterion has a stable ID, used by [V3_TASKS](V3_TASKS.md), and a tag (see the top of this document). A criterion tagged only with a P-number applies once that proposal is approved (P-55, P-56, P-57, P-58, P-60, P-61, P-62, P-88 and P-89 are approved, and P-63 only for the PostgreSQL major); if the owner changes the proposal, the criterion changes with it.

### AC-MR Monorepo and CI

- **AC-MR1 [C]** Mobile builds and tests with Gradle alone; no Node or pnpm step.
- **AC-MR2 [C]** TypeScript applications and packages are pnpm workspace members; no Nx or Turborepo.
- **AC-MR3 [C, P-55]** No cross-application internal imports; a boundary check runs in CI.
- **AC-MR4 [C]** Only `apps/backend` holds PostgreSQL drivers or credentials.
- **AC-MR5 [C, P-56]** The OpenAPI document in `packages/contracts` is the single source; backend contract tests fail on divergence.
- **AC-MR6 [C]** Every required check reports on every pull request to `main`; none stays Pending.
- **AC-MR7 [C, P-56]** A contracts change runs Backend checks and the Android fixture tests.
- **AC-MR8 [C, P-89]** One Kordrun configuration with a central audit; each application's AGENTS.md and commands are added by the task that creates it; the `contracts` rule includes `android-host-tests`.
- **AC-MR9 [P-55]** Mobile and backend have independent versions and tags.
- **AC-MR10 [C, P-88]** Android checks is path-aware. A pull request outside its paths gets a gate success without a build. Mobile, contracts, workflow or `.gitattributes` changes build. Pushes to `main` and manual runs always build.
- **AC-MR11 [P-88]** Workflows never cancel each other (the concurrency group includes the workflow name). Backend checks is a required check in the Protect main ruleset, alongside Android checks (an owner action the owner completed and verified on 2026-12-17).

V3-02 delivered AC-MR1 to AC-MR3, AC-MR6 and AC-MR8, with these limits: AC-MR5 was a skeleton (the OpenAPI document and its validation); AC-MR7 runs the whole Android build including its host tests on a contracts change, but no Android test reads the contract examples yet (fixture tests come with later tasks); AC-MR9 is the documented tag and version scheme (the backend is at version 0.1.0 since V3-03, and no tag has been created); AC-MR10 is shown by simulated local cases, with live documentation-only evidence planned for the first qualifying pull request; AC-MR11 delivers the workflow-name concurrency groups.

**Historical V3-03 baseline.** V3-04 adds generated validation, authentication routes, external Mailpit and merge-base migration checks.

V3-03 delivers AC-MR4: the boundary check fails on PostgreSQL URLs, JDBC strings and listed drivers and ORMs outside `apps/backend`, and `infrastructure/local` defines the local database with non-secret placeholder credentials that are never deployed (an interpretation recorded in [P-62](DECISIONS.md)). It also delivers the backend contract tests of AC-MR5 (every route is documented and every response, with its headers, matches the document); generated backend types and request validation from the document are deferred to V3-04 (openapi-typescript needs the TypeScript 6 compiler API).

V3-03 delivers AC-BE1 to AC-BE7, with these limits. AC-BE1: the two health probes are outside `/v1` as infrastructure endpoints, which is an interpretation (see [P-61](DECISIONS.md)); every other route is under `/v1`, and there is none yet. AC-BE2 (the local stack, Compose and Mailpit; unchanged by F001) is evidenced only by the pull request's Backend checks run (the Local stack smoke), because the development machine has no Docker. AC-BE7 and the database part of AC-BE3: CI runs the integration suite through Testcontainers on PostgreSQL 18.7 (container mode, with the production-layout `public` tests), and locally the same suite runs against the owner's external `dayflow_test` database (external mode, no Docker, in `dft_` schemas, failing and never skipping when the server is unreachable); the external mode was run locally, and the container mode comes from the Backend checks run. The owner revised the local part of P-62 on 2026-12-18 (V3-03 F001, [D-169](DECISIONS.md)): no container runtime locally, CI keeps Testcontainers and Compose, and Mailpit stays in the optional Compose stack and in CI until the authentication task. The acceptance-criterion wording is unchanged. The spike's Testcontainers run passed in GitHub Actions run 50153972749. AC-BE3: with one migration the fresh-versus-migrated comparison is a harness that becomes meaningful at the second migration, and the merge-base check against edited migrations is deferred to V3-04 (a checksum file and its test guard committed migrations meanwhile). AC-BE4: configuration fails fast naming only the variables, and the repository holds only non-secret local placeholders. The log check in CI is a canary; the redaction unit tests are the evidence. AC-BE5: the problem catalogue and the field-error mechanism are proven (field errors through a test-only module); no operation takes input yet, so request validation from the OpenAPI document starts in V3-04. AC-BE6: live and ready probes, JSON logs with request IDs and redaction.

### AC-BE Backend platform

- **AC-BE1 [C]** One NestJS and TypeScript deployable serves REST under `/v1`.
- **AC-BE2 [P-62]** The local stack (PostgreSQL at the production major, Mailpit) starts with the documented commands.
- **AC-BE3 [P-58]** Migrations are forward-only; a fresh database and a migrated database have the same schema.
- **AC-BE4 [P-61]** Startup fails fast on bad configuration; no secret appears in the repository, logs or CI output.
- **AC-BE5 [P-60]** Errors are `application/problem+json` with stable codes and field errors.
- **AC-BE6 [P-61]** Live and ready health endpoints; JSON logs with request IDs and redaction.
- **AC-BE7 [P-62]** CI runs integration tests on a real PostgreSQL. (Delivery note: CI runs them through Testcontainers; locally the same suite runs against the external `dayflow_test` database, see the delivery notes above.)
- **AC-BE8 [P-76]** Every server writer takes the account revision lock; a concurrency test shows that no pull misses a committed revision.
- **AC-BE9 [P-78]** `sort_key COLLATE "C"` orders identically to the Kotlin comparator (conformance fixture).
- **AC-BE10 [P-95]** The invariant catalog's conformance fixtures in `packages/contracts` pass in the backend tests (TypeScript) and in the Android host tests (Kotlin).

### AC-AU Accounts and authentication

- **AC-AU1 [C]** A fresh installation reaches the planner only after an online sign-in or registration; there is no guest mode.
- **AC-AU2 [C, P-66]** One Google flow registers new users and signs in returning ones. A mailbox challenge grants no access. Returning linked users skip this challenge.
- **AC-AU3 [C]** After sign-in, the planner works offline (airplane mode, backend down) across restarts.
- **AC-AU4 [C]** One account works on two devices at once.
- **AC-AU5 [P-65]** A password registration stays pending until its email code is verified; a pending account gets no session, no data and no local binding.
- **AC-AU6 [P-65, P-68]** A password reset by code revokes the other sessions.
- **AC-AU7 [P-67]** Require `email_verified` and an invitation for new Google accounts. For a third-party address outside Google authority, require a single-use code bound to the verified subject, email, attempt and installation. Recheck invitation and ownership before activation. Share P-65 limits across registration methods. Keep one account per normalized email and require password-first linking unless both addresses are verified and Google is authoritative.
- **AC-AU8 [P-67]** The pre-registration takeover test passes, and discarding a pending account never affects a bound device.
- **AC-AU9 [P-68]** Sessions are opaque, renewed by use, capped at 1 year and revocable per device; ordinary revocation returns 401 `session_revoked` and an active deletion marker returns 401 `account_deleted`. Hashing at rest is satisfied or the exit path was taken.
- **AC-AU10 [P-69]** The Android token is Keystore-encrypted, stored in `noBackupFilesDir` and never logged.
- **AC-AU11 [P-70]** After revocation, local planning continues, sync pauses, and signing in again to the same account resumes with pending changes intact.
- **AC-AU12 [P-71, P-93]** Logout warns with the pending and conflict counts and offers Sync now and Export. Afterwards no account data remains on the device: database, drafts, preferences, alarms, notifications, the automatic backup, the upload snapshot and the restore payload directory (`noBackupFilesDir/restore/`) are gone. Exported files are untouched. During a signed-in restore, logout follows [Sign-out, switching and isolation](AUTHENTICATION.md#10-sign-out-switching-and-isolation).
- **AC-AU13 [P-70]** Signing in to a different account requires signing out first.
- **AC-AU14 [P-72, P-96]** Deletion requires re-authentication, revokes every session at once and purges after 30 days; the deleting device offers export first. Other devices can detect deletion only while their revocation marker survives. After [ambiguous revocation](AUTHENTICATION.md#offline-devices-after-purge), stop sync, preserve isolated changes and offer export or explicit logout with wipe. Only the same immutable account ID can resume sync.
- **AC-AU15 [P-73]** While registration is restricted, an email not on the allow-list cannot register by either path.
- **AC-AU16 [P-65]** Code caps hold: at most 5 codes per hour, 10 per day and 5 wrong attempts per code; 15 failures in 24 hours lock the flow for 24 hours and send an email notice; per-IP limits apply.
- **AC-AU17 [P-66]** Google sign-in works on `app.dayflow.dev`, and on `app.dayflow` at the gate (one Android OAuth client per application ID; the web client is the audience).
- **AC-AU18 [P-64]** The V3-04 spike records pass or fail for each of its six criteria before accounts code merges; any failure switches to the exit path.

### AC-SY Synchronization

- **AC-SY1 [C]** All planner reads and writes use Room; a broken sync never blocks or fails one.
- **AC-SY2 [C, P-75, P-94]** A change, its outbox entries and its row images commit together; a write rejected by the data epoch leaves none.
- **AC-SY3 [C]** A replayed push changes nothing and returns the original results (within 180 days).
- **AC-SY4 [C]** An interrupted push or pull resumes; a crash loses no pending or acknowledged change.
- **AC-SY5 [C, P-83]** Deletes propagate; a device past retention resets without losing pending changes.
- **AC-SY6 [C, P-84]** WorkManager background sync, Sync now, and a status with the last sync, the pending count and errors.
- **AC-SY7 [C, P-59]** An unsupported old client works offline, shows an update prompt and cannot corrupt server data.
- **AC-SY8 [C]** No resolution compares device clocks; every unapplied conflicting change is shown with both values.
- **AC-SY9 [P-77]** Two devices generating the same occurrence produce one row and one set of subtasks.
- **AC-SY10 [P-77]** A deleted occurrence never reappears as an untouched occurrence. A device holding user changes to it sees M4, or past retention a documented re-creation (M32). Restoring an older backup regenerates occurrences after the restored `generated_through`.
- **AC-SY11 [P-81]** A fresh device's default categories never overwrite or resurrect account categories. Into an empty account, the first fresh device's bootstrap pushes its default categories, so the account starts with them.
- **AC-SY12 [P-79, P-95]** A stale editor or restored draft writes only the changed merge units (a unit with any changed column is written whole); a unit changed on both sides asks first; subtasks added remotely survive; a remotely deleted target keeps the draft.
- **AC-SY13 [P-78]** Concurrent moves of different rows converge with nothing lost or duplicated; the same row moved on both devices raises M3; one move writes one row.
- **AC-SY14 [P-80]** A series operation syncs all-or-nothing; a losing device shows the server's series and Apply again.
- **AC-SY15 [P-81]** A task or series in a category deleted elsewhere, including rows the deleting device never saw, moves to the end of the replacement chain, or to the fallback category when the chain ends at nothing, with a notice. Neither the server nor the device stores a dangling category reference, so a manual export keeps working.
- **AC-SY16 [P-76]** A link to a goal deleted elsewhere is cleared with a notice; progress is derived.
- **AC-SY17 [P-76]** The same list item scheduled twice leaves one link and one unlinked task; nothing is deleted automatically.
- **AC-SY18 [P-76]** Completion state stays consistent; "Complete all" is atomic.
- **AC-SY19 [P-82]** Reminders fire on each device at the wall-clock time in that device's zone; completion elsewhere cancels the notification after sync.
- **AC-SY20 [P-74]** Device-local stores never sync.
- **AC-SY21 [C, P-83]** Pull apply is checked against the data epoch; whole-data replaces advance the epoch and reset the ViewModels.
- **AC-SY22 [P-75]** Capture fails closed: while capture is on, a write to a synced table without a context row aborts; the gate test covers every write helper.
- **AC-SY23 [P-75]** Synced tables are never written with REPLACE or UPSERT (test); capture uses only SQLite 3.18 features.
- **AC-SY24 [P-75, P-94, P-95]** The trigger set equals the synced-table list, and the captured columns, the merge units and the create and delete row images match [Captured columns](SYNC_PROTOCOL.md#captured-columns), on fresh and migrated databases.
- **AC-SY25 [P-83, P-94]** After an account replace, any push or pull with an older `dataGeneration` gets 409 `resetRequired`; the device resets and replays before pushing. In any reset replay, a pending create whose parent (task, series or list) is absent from staging is not inserted; it joins one Deleted entry for that parent, and occurrence tasks whose series staging lacks join one Deleted entry for the series that restores them as one-off tasks. A pending delete of a row the reset removed is dropped for a random ID and pushed for a deterministic ID, both silently. A replayed reference to a category that no longer exists moves to the end of its replacement chain, or to the fallback category when the chain ends at nothing, with a notice. A create released from a frozen batch, or re-sent by the replay, carries `base` (its create image with the updates folded into it when it was last frozen), so an edit folded into it after the reset is applied, not absorbed by a `noop`.
- **AC-SY26 [P-83]** Staged apply: a partial page set is never visible. A group is applied whole unless one of its members changed again after the run's `upTo`; that member arrives at its newer state in the run that starts immediately afterwards (the final page reports `lastRevision` above `upTo`). Local writes made during staging survive the replay.
- **AC-SY27 [P-76]** A pending delete against a remote update follows M26; a remote tombstone against pending edits follows M27 and is restorable from the snapshot.
- **AC-SY28 [P-77, P-81]** Natural-key collisions detach a touched row without loss (M28); category name collisions follow M29.
- **AC-SY29 [P-77]** `generated_through` merges by `max` and never decreases.
- **AC-SY30 [P-94]** A create stores its full captured-column row image, and a delete its old image, in the writing transaction; no outgoing operation reads the live tables. Batch-boundary fixtures send the values as captured for create → update → delete and create → delete across batches with the row deleted before the first batch is built, and for create → updates whose live row already holds values from later batches; a missing live row never blocks a batch.
- **AC-SY31 [P-94]** Coalescing never crosses an explicit group's boundary or a frozen batch, and a batch is cut before a transaction that deletes a row whose create lies earlier in the same batch in another coalescing unit; at most one unacknowledged batch exists; a retry is byte-identical, a lost acknowledgment returns the stored results, and writes captured later never change a frozen batch. A pending delete keeps the base it had when captured (the row's `known_revision` then, or the revision of its own create's `applied` result) through a pull, a reset and an account replace, except for the P-93 rebase; it advances only when this device's own update or group of that row, sent before the delete, is applied with a `previousRevision` not newer than the base.
- **AC-SY32 [P-94]** Deterministic IDs across batches: a deleted occurrence never reappears, on this device or another. When a copied checklist item's create and its delete fall in one coalescing unit, they are pushed as one delete whose `base` comes from the create image; an occurrence's delete is always a delete group in another unit, so when its create is earlier in the same batch, the batch is cut and the delete follows the create's result. A `noop` or merged create result for a row with a pending delete is not written back and does not give the delete a revision. `already_generated` for a create whose row has later pending user entries yields a Deleted conflict entry (M4).
- **AC-SY33 [P-95]** Columns of one merge unit are captured, sent and compared as one value per the unit table in [Merge units](SYNC_PROTOCOL.md#merge-units), so no merge applies part of a unit; unrelated units of the same row still merge independently (M1).
- **AC-SY34 [P-95]** After merging an operation or group, the server validates the result against the invariant catalog and rejects the whole operation or group with `invariant_conflict`, applying nothing partial. The planned-day example (Monday at 10:00; device A clears the day and time; device B sets 14:00) converges in both sync orders to a valid task with one conflict entry on the device that syncs second; the entry keeps the whole intent (Keep mine re-applies it through the domain functions or opens the editor prefilled; Keep other). Stored legacy values that an operation does not touch never block it.

M-numbers refer to the [conflict matrix](SYNC_PROTOCOL.md#conflict-matrix).

### AC-MG Migration and backup

- **AC-MG1 [C, P-78]** Schema 14 → 15 keeps every row and ID; category and item order is identical; `position` is removed. Migration tests plus an in-place device upgrade.
- **AC-MG2 [C, P-86]** First-account creation uploads from a consistent snapshot; IDs and relationships are unchanged; counts match; the commit revision seeds the row state.
- **AC-MG3 [C, P-86]** An account with data requires an explicit choice; neither choice loses data without a backup.
- **AC-MG4 [C, P-86]** An interrupted upload resumes without duplicates; the commit is idempotent.
- **AC-MG5 [C, P-86]** The user confirms the receiving account (email and counts) before upload.
- **AC-MG6 [C, P-86]** An automatic format 3 backup is written; the upload starts only after it is exported outside the app, or after the user skips past the rollback warning.
- **AC-MG7 [C]** Formats 1 to 3 restore; the fixtures are unchanged.
- **AC-MG8 [P-85, P-93]** Journaled account replace: the confirmation warns and offers export; a crash in any phase resumes from the journal and the private restore payload, never from the original file; no outbox entry captured before the confirmation (at or below the cutoff) reaches the restored account; the commit is idempotent by restore ID.
- **AC-MG9 [P-85]** Export while signed in is unchanged and holds no credentials or sync metadata.
- **AC-MG10 [C, P-75]** Schema 15 → 16 keeps every row, creates the sync tables and triggers, and leaves capture dormant until an upload or bootstrap starts binding (`migrating`). In-place device upgrade.
- **AC-MG11 [P-86]** A device with no synced row other than unmodified default categories bootstraps with no ownership prompt or merge choice.
- **AC-MG12 [C, P-86]** The rollback route (uninstall, install v2, restore the exported file) is documented and rehearsed once.
- **AC-MG13 [P-86]** Edits made during the upload are pushed after the commit; cancelling before the commit unbinds without touching local data.
- **AC-MG14 [P-93]** Changes captured after the restore confirmation (above the cutoff) are replayed onto the restored data, and only entries at or below the cutoff are discarded, when the local phase commits. Untouched generated entries and `generated_through` advances after the cutoff are dropped and generated again from the restored series. Updates of rows the restore removed become Deleted conflict entries (M22), never silent losses. A child created after the cutoff under a parent the restore removes (a subtask added to a task the backup lacks) joins one Deleted entry for that parent, and occurrence tasks under a series the backup lacks join one Deleted entry for the series that restores them as one-off tasks; neither is inserted as an orphan or lost silently. A delete captured after the cutoff, of a row the restore also removed, is dropped silently, as in M6, except a deterministic ID's delete, which is pushed silently. A reference to a category the backup lacks moves to the end of its replacement chain, or to the fallback category when the chain ends at nothing (as it does for a category the restore removed), with a notice, so a manual export keeps working after the restore.
- **AC-MG15 [P-93]** During the network phases the planner, editor, generation and reminders stay usable. Every phase resumes after process death or network loss from the journal and the restore payload (kept with no age limit), with a new upload session under the same restore ID when the old one expired. An ambiguous commit is resolved by an idempotent re-send or by abort (`aborted` or `already_committed`). With `cancel_requested` set in `committing` (a cancel chosen offline), a restart or reconnection sends the abort, never the commit. Cancel before the server replace, or a refused commit, keeps every outbox entry. No journal state blocks the planner.
- **AC-MG16 [P-93]** The local phase flushes the editor draft and drains in-flight epoch-tagged writes before its single transaction, which replaces the synced tables, replays the post-cutoff entries, drops the pre-cutoff entries, applies every other device-local section from the restore payload (legacy trips always), keeps every device-local section changed after the confirmation (with a notice), removes every collapsed-category row whose category does not exist (with no notice) and removes the journal; no collapsed row of a missing category remains, and a manual export afterwards succeeds. The backup's delivery marks are recorded in the D-148 restore journal before the transaction and, after it commits, merged non-cancellably with a reminder reconcile; a failure leaves the restore marker for the next check. Any write the epoch refuses is reported to the user.
- **AC-MG17 [P-93]** The app is killed after the server replace (`server-replaced`), and the original backup file is deleted and its URI permission revoked before the restart. On restart the restore completes from the private restore payload without reading the original file. Afterwards the device holds the backup's synced data from the server plus every device-local section from the backup: the editor draft with its items and removed items, the collapsed categories, Show completed, the legacy trips and the merged delivery marks. Device-local sections the user changed after the confirmation keep the user's version under the fingerprint rule (with a notice), and the replayed entries are pushed. No collapsed row of a missing category remains; a manual export afterwards succeeds.
- **AC-MG18 [P-93, P-90]** The restore payload (`noBackupFilesDir/restore/<restoreId>/`: `payload`, `upload`, `manifest`) is created atomically before confirmation: the exact backup bytes are copied and the copy is validated, the files are written to a `.tmp` directory, flushed and renamed, and both digests are verified on read-back before confirmation is enabled. Without enough free storage (the payload size, plus the upload estimate, plus 5 MiB) confirmation stays disabled and nothing changes. A damaged or missing payload behaves as specified in each phase: in `uploading` a damaged `upload` is derived again from `payload`, and `payload` is checked (size and digest) at every upload start and resume and immediately before the move to `committing`, where a damaged one cancels locally with every outbox entry kept; in `committing` it sends the abort, never the commit; after `server-replaced` the local phase runs in degraded mode (synced data from the server, device-local sections kept as on the device, no delivered marks merged, one notice), with no local rollback and no blocked planner. Only the synced sections reach the server. The payload is excluded from Auto Backup and device transfer. It is deleted after the local phase, on a definitive cancel and by logout, and the start-up sweep removes every `restore/` entry, `.tmp` included, that no journal names.

**Server coverage (V3-09).** The server parts of these criteria are implemented and tested ([as implemented](SYNC_PROTOCOL.md#migration-upload-and-replace-as-implemented-v3-09)); the device parts remain for V3-17 (V3-15 for the reset replay of AC-SY25).

| Criterion | The server now provides | Remains for Android |
| --- | --- | --- |
| AC-MG2 | An `initial` commit writes every uploaded row with its ID and relationships in one transaction at one revision and returns `rowRevisions` | The consistent snapshot transaction, the upload, and seeding the row state and cursor from the result |
| AC-MG3 | `account_not_empty` for an `initial` commit into an account with data (nothing written); `merge` by ID only through the create evaluation order, with conflict entries | The explicit choice, "Use account data", storing the entries and the bootstrap |
| AC-MG4 | Durable chunks that can be re-sent per index, completeness and digest checks, and a commit idempotent by upload ID (stored response bytes) | Resuming from the snapshot file and re-sending the commit |
| AC-MG8 | The `replace` commit under the account lock, idempotent by restore ID, with supersession of uncommitted sessions | The confirmation and export, the journal, the restore payload and the outbox cutoff |
| AC-MG15 (server) | The abort (`aborted` or `already_committed`), a new session under the same restore ID after expiry, and a refused commit that writes nothing | The usable planner during the network phases, resume in every phase and the offline cancel |
| AC-MG18 (server) | Only the eight synced sections are accepted; a device-local section is refused in every mode | Creating, verifying and cleaning up the restore payload and its damaged-payload handling |
| AC-SY25 | `dataGeneration` incremented exactly once per replace; older-generation processed operations deleted, a new revision committed (also by a replace that writes no row) and `pruned_through` raised to it in the same transaction; 409 `resetRequired` for any push, pull or snapshot with the old generation, and for an old batch or a pull sent with the new generation from a pre-replace cursor; a snapshot at the new generation that lists the `replaced` tombstones, followed by an accepted catch-up pull | The reset with replay and the replay rules |

### AC-DS Development safety

- **AC-DS1 [C, P-87]** The everyday `app.dayflow` installation behaves as v2 (no sign-in, no network) until V3-19.
- **AC-DS2 [C, P-87]** Mandatory authentication is enabled in everyday only by the activation gate (V3-19 in the proposed task plan), after the production, migration and rollback evidence exists.
- **AC-DS3 [P-87]** The dev variant installs side by side and never touches the everyday data.
- **AC-DS4 [P-90]** Backup and transfer exclusions, the restore payload directory included, apply to dev from V3-14 and to everyday at V3-19; an OS-restored database is detected.
- **AC-DS5 [P-87]** The build's merged-manifest check passes: the everyday merged manifest has no `INTERNET` and no new runnable component.
- **AC-DS6 [P-87]** Schema 15, schema 16 and editor baselines reach everyday only with unchanged visible behavior (any P-79 change still needs owner approval), migration tests and an in-place upgrade.

### AC-OP Production and end-to-end

- **AC-OP1 [P-63]** TLS, managed PostgreSQL with point-in-time recovery, and a restore drill recorded before activation.
- **AC-OP2 [P-61]** Secrets live only in the host's secret store, with separate Google clients per environment.
- **AC-OP3 [P-63]** Authentication endpoints are rate-limited.
- **AC-OP4 [P-63]** An uptime check with an owner alert.
- **AC-OP5 [P-72]** An off-app deletion route, if the distribution policy requires it (**verify**).
- **AC-OP6 [P-63, P-93, P-94, P-95]** Two-device end-to-end runs on a production-like environment: a conflict-matrix sample including M22 and M25 to M28, the deletion scenarios (an occurrence deleted longer ago than the retention horizon; an older backup restored and then regenerated), migration, logout, revocation and the journaled replace, plus the external-review scenarios: a signed-in restore with writes on the restoring device during the upload, a process kill in each phase and an ambiguous commit; an offline queue across several batch boundaries with a create that is later deleted and a lost acknowledgment; and the planned-day example in both sync orders. Retention is server configuration (180 days by default and in production), so the past-retention scenario runs on a production-like deployment with a shortened retention or with aged fixtures, never by waiting on production.

## 10. Decisions for owner review

The owner approved P-55, P-56, P-88 and P-89 on 2026-12-17 without modifications (V3-02), and P-57, P-60, P-61 and P-62 without modifications and P-58 subject to its spike (which passed) on 2026-12-17 (V3-03), and only the PostgreSQL major (18) of P-63. The owner approved P-64, P-65, P-68 and P-73 on 2026-12-18. The owner approved P-66, P-67 and P-72 on 2026-12-19 (V3-05). The owner approved P-74, P-77, P-78, P-81, P-95 and P-96 on 2026-12-20 (V3-06). The owner approved P-85, P-86 and P-93 (with its F002 amendment) on 2026-12-23 (V3-09, D-184 to D-186). The other proposals (P-59, P-69 to P-71, P-75, P-76, P-79, P-80, P-82 to P-84, P-87, P-90 to P-92 and P-94) and the rest of P-63 are pending owner review. P-93 to P-95 were added by follow-up F001 to correct the external review findings on account replace, batching and field merge. The [decision log](DECISIONS.md) holds each one-line summary and links to its section. The table tracks headline decisions. The remaining proposals are recommended for acceptance as one batch.

| # | Decision | Proposals | Recommended answer |
| --- | --- | --- | --- |
| 1 | Authentication library and sessions: Better Auth contained behind the V3-04 spike, with an exit to a custom module; opaque per-device sessions | [P-64](AUTHENTICATION.md#3-architecture-and-library-containment), [P-68](AUTHENTICATION.md#7-sessions) | Approved. [Fallback selected](AUTHENTICATION.md#spike-criteria) |
| 2 | Sign-up and sign-in rules: email and password plus Google, verification before binding, code caps, authoritative-only linking, registration allow-list | [P-65](AUTHENTICATION.md#4-email-and-password), [P-66](AUTHENTICATION.md#5-google-sign-in), [P-67](AUTHENTICATION.md#6-account-linking-and-duplicate-prevention), [P-73](AUTHENTICATION.md#12-registration-during-private-use) | Approved |
| 3 | Accounts on a device: one account per installation, logout wipes after a warning, deletion with a 30-day grace period | [P-70](AUTHENTICATION.md#9-offline-access-and-revocation), [P-71](AUTHENTICATION.md#10-sign-out-switching-and-isolation), [P-72](AUTHENTICATION.md#11-account-deletion-and-recovery) | P-72 and [P-96](AUTHENTICATION.md#offline-devices-after-purge) approved. P-70 and P-71 pending |
| 4 | ORM: Prisma 7, gated by a spike | [P-58](ARCHITECTURE.md#data-access-and-migrations) (approved 2026-12-17; spike passed) | Approve (P-58 done) |
| 5 | API contract: OpenAPI 3.1 spec-first, `/v1` additive, no `api-client` until the web application | [P-56](MONOREPO.md#5-api-contract) (approved 2026-12-17), [P-59](ARCHITECTURE.md#api-versioning-and-compatibility) | Approve (P-56 done) |
| 6 | Conflict model and ordering: trigger capture with immutable row images, group-safe coalescing and one unacknowledged batch at a time; field-level merge by merge unit, post-merge validation against an invariant catalog (`invariant_conflict`) and a conflict list; sort keys | [P-75](SYNC_PROTOCOL.md#5-local-change-capture), [P-76](SYNC_PROTOCOL.md#10-conflict-detection-and-resolution), [P-78](SYNC_PROTOCOL.md#ordering), [P-94](SYNC_PROTOCOL.md#coalescing-and-batches), [P-95](SYNC_PROTOCOL.md#field-merge) | P-78 and P-95 approved. P-75, P-76 and P-94 pending |
| 7 | Recurrence sync: deterministic IDs, `max`-merged `generated_through`, tombstone reasons, 180-day retention | [P-77](SYNC_PROTOCOL.md#recurring-generation), [P-83](SYNC_PROTOCOL.md#12-bootstrap-and-full-resynchronization) | P-77 approved. P-83 approved (D-183) |
| 8 | Editor baselines (revises how D-20 writes) | [P-79](SYNC_PROTOCOL.md#preferences-and-drafts) | Approve |
| 9 | Signed-in restore as a journaled account replace with an outbox cutoff: changes made after the confirmation are replayed, the planner stays usable, an ambiguous commit is resolved by re-send or abort, and a private restore payload (amended in F002) lets the restore finish after process death without the original file; backup format stays 3 | [P-85](SYNC_PROTOCOL.md#account-replace-journal), [P-93](SYNC_PROTOCOL.md#account-replace-journal) | Approved 2026-12-23 (D-184, D-186) |
| 10 | Migration flow: export before upload, an explicit choice, merge by ID | [P-86](SYNC_PROTOCOL.md#14-existing-data-migration-protocol) | Approved 2026-12-23 (D-185) |
| 11 | Development safety and CI: flavors, the V3-19 gate, path-aware CI on both workflows, Auto Backup rules | [P-87](#8-development-safety-and-activation), [P-88](MONOREPO.md#7-continuous-integration) (approved 2026-12-17), [P-90](#8-development-safety-and-activation) | Approve (P-88 done) |
| 12 | Hosting choices: provider, domain, email provider, PostgreSQL major | [P-63](ARCHITECTURE.md#production-requirements) (PostgreSQL 18 approved 2026-12-17) | PostgreSQL 18 (approved); the provider, domain and email provider are the owner's choice and remain pending |

**Accept as a batch** (P-55 and P-89 were approved on 2026-12-17 in V3-02, P-57, P-60, P-61 and P-62 in V3-03, and P-74 and P-81 in V3-06): [P-55](MONOREPO.md#4-tooling), [P-57](ARCHITECTURE.md#backend-modules), [P-60](ARCHITECTURE.md#validation-and-errors), [P-61](ARCHITECTURE.md#configuration-and-secrets), [P-62](ARCHITECTURE.md#backend-testing), [P-69](AUTHENTICATION.md#8-credential-storage-on-android), [P-74](SYNC_PROTOCOL.md#2-data-classification), [P-80](SYNC_PROTOCOL.md#series-operations), [P-81](SYNC_PROTOCOL.md#categories), [P-82](SYNC_PROTOCOL.md#reminders-and-time-zones), [P-84](SYNC_PROTOCOL.md#13-scheduling-and-status), [P-89](MONOREPO.md#9-kordrun), [P-91](ARCHITECTURE.md#android-sync-and-accounts), [P-92](#4-accounts-and-authentication).

Each implementation task in [V3_TASKS](V3_TASKS.md) lists the proposals it needs and starts only after they are approved.

## 11. Risks and mitigations

| # | Risk | Likelihood / impact | Mitigation | Owner task |
| --- | --- | --- | --- | --- |
| 1 | Better Auth cannot meet the session criteria, or a new advisory lands | Medium / high | Spike with pass/fail criteria, minimal plugins, a pinned patched version, an exit path behind the same contract ([AUTHENTICATION](AUTHENTICATION.md#3-architecture-and-library-containment)) | V3-04 |
| 2 | Prisma 7 and NestJS 12 ESM are incompatible | Medium / medium | Spike first; Drizzle or Kysely as the fallback. **Outcome (V3-03): the spike passed** (S1 to S11, including Testcontainers in CI run 50153972749), so no fallback is needed; ESLint needed a side-by-side TypeScript 6 package ([P-55](DECISIONS.md)) | V3-03 |
| 3 | A write path escapes capture or is mislabeled, so devices diverge silently | Medium / high | Fail-closed triggers, the gate test, the REPLACE ban, the trigger-set test, the conformance suite | V3-12 |
| 4 | Occurrences duplicate or resurrect across devices | Medium / high | UUIDv5 IDs, `max`-merged `generated_through`, tombstone reasons, the create evaluation order, the batch rule, end-to-end scenarios | V3-07, V3-12, V3-15a |
| 5 | Migration loses or duplicates existing data | Low / high | Consistent snapshot, export before upload, idempotent commit, a real-data rehearsal, the rollback route | V3-09, V3-17, V3-19 |
| 6 | An account replace partly fails, leaks pre-restore changes, loses changes made while it runs, or cannot finish after process death because the original file is gone | Low / high | Journal phases, the sync mutex, idempotent commit, the outbox cutoff with replay of later changes, the abort endpoint for an ambiguous commit, device-local section fingerprints, the verified private restore payload with a defined degraded mode, a process-death test per phase with the original file deleted, the `dataGeneration` reset | V3-09, V3-17, V3-19 |
| 7 | The everyday installation is disturbed before the gate (schema 15 or 16 bugs, manifest leaks) | Medium / high | Flavors, the merged-manifest check, migration tests, in-place upgrades, an export before installing | V3-10 to V3-13 |
| 8 | Losing the owner machine's debug keystore blocks everyday updates and Google sign-in | Medium / high | Back up the keystore, register its SHA-1, export data, consider release signing before the gate | V3-10, V3-19 |
| 9 | Account takeover or credential leak (linking, codes, Auto Backup, logs) | Low / high | Authoritative-only linking, verification before binding, code caps, Keystore and `noBackupFilesDir`, extraction rules, log redaction | V3-04, V3-05, V3-14 |
| 10 | Too many conflict prompts confuse the user | Medium / medium | Field-level merge with merge units only where fields form one value, editor baselines, silent handling of derived rows, conflict UI designed in the prototype | V3-13, V3-16 |
| 11 | Path-aware CI leaves a required check Pending or skips a needed build | Medium / medium | Always-running gate jobs, contracts in the Android paths, `main` and manual runs always build, both gates required in the ruleset (done by the owner on 2026-12-17) | V3-02 |
| 12 | Server data loss in production | Low / high | Managed point-in-time recovery, a restore drill before activation, migrations as a release step | V3-18 |
| 13 | A pushed operation carries values from a later change or a deleted row, or a retry differs from the original | Medium / high | Immutable row images captured at write time, no live reads, coalescing within one group or the ordinary entries only, one unacknowledged batch at a time, batch-boundary and lost-acknowledgment fixtures | V3-12, V3-15a |
| 14 | Merging two individually valid changes produces an invalid item (a planned time without a planned day) | Medium / high | Merge units from an audit of the domain code, post-merge validation against one invariant catalog shared by server and device, conformance fixtures, the planned-day example in both orders | V3-06, V3-07, V3-15a |
