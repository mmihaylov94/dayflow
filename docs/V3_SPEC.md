# Dayflow v3 · Connected foundation

Status: planned (V3-01). Not implemented.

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

**Tags.** **[C]** marks a confirmed owner requirement (a D-number). **[P-n]** marks a proposed default that is pending owner review. **[C, P-n]** marks a confirmed requirement realized by a proposed mechanism: the requirement is fixed, the mechanism is not.

## 1. Scope and status

v3 is the connected foundation of the [roadmap](ROADMAP.md) (D-158). It delivers:

- a mandatory Dayflow account, with email and password or Sign in with Google, needed once online and then kept offline (D-159, D-164);
- a NestJS and TypeScript backend with PostgreSQL, REST and OpenAPI, run locally with Docker Compose (D-163);
- offline-first synchronization of planner data across the devices of one account, with visible conflict handling and no silent data loss (D-165);
- migration of existing local data (Room schema 14, backup format 3) into an account (D-164);
- a monorepo with independent applications, path-aware CI and one Kordrun project (D-160 to D-162).

Status: specified by task V3-01 (this document set). Nothing is implemented. The current Android app is the v2 app described in [V2_SPEC](V2_SPEC.md); it has no network access and no account. Until the activation gate (V3-19) the everyday installation keeps that behavior (D-166, [section 8](#8-development-safety-and-activation)).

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
| D-163 | The backend is a NestJS and TypeScript modular monolith with PostgreSQL, REST and OpenAPI, and Docker Compose for local development. No premature microservices or unnecessary infrastructure. |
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
- **[P-67] One account per email.** Google sign-in with the email of an existing account joins that account only when Google can vouch for the email; otherwise the user signs in with the password first and then links Google ([Account linking](AUTHENTICATION.md#6-account-linking-and-duplicate-prevention)).
- **[P-73] Invite-only start.** While registration is restricted, an email that is not on the server's allow-list sees "Dayflow registration is invite-only for now." ([Registration during private use](AUTHENTICATION.md#12-registration-during-private-use)).
- **[C, P-70] Offline after sign-in.** Once signed in, the planner opens, reads and saves without a connection and across restarts, including during a backend outage. If the session is revoked or expires, planning continues, sync pauses and a banner asks the user to sign in again; signing in to the same account resumes with the pending changes intact ([Offline access and revocation](AUTHENTICATION.md#9-offline-access-and-revocation)).
- **[P-70] One account per installation.** Signing in to a different account requires signing out first ([Sign-out, switching and isolation](AUTHENTICATION.md#10-sign-out-switching-and-isolation)).
- **[P-71] Logging out.** Log out tries to sync first. If changes are still pending or conflicts are unresolved, the user sees the counts with Sync now, Export backup, "Log out and delete local data" and Cancel. Logging out removes all of the account's data from the device and returns to the welcome screen; files the user exported are untouched.
- **[P-72] Deleting the account.** Profile offers Delete account after re-authentication. Every device is signed out at once and the data becomes inaccessible; it is deleted permanently after 30 days, and signing in during that time offers Cancel deletion. The deleting device offers an export, then removes local data; other devices show that the account was deleted, offer an export and remove local data ([Account deletion and recovery](AUTHENTICATION.md#11-account-deletion-and-recovery)).
- **[P-92] Screens.** Every v3 screen is designed in the [interactive prototype](task-flow-prototype.html) first (D-59): welcome, sign in and register (Google button and email), code entry, password reset, migration ownership and choice ([section 6](#6-existing-data-migration)), the Profile account card (sync status, Sync now, Sign out, Sign out other devices, Delete account), Sync conflicts, the logout warning and the banners. Profile's Log out becomes enabled in the dev build and in the everyday build at the gate; Profile settings stays disabled.

## 5. Offline planning and synchronization

User-visible behavior. The protocol is in [SYNC_PROTOCOL](SYNC_PROTOCOL.md).

- **[C] Offline first.** Every planner read and write uses the local Room database. No screen waits for the network, and a broken connection or backend never blocks or fails a save (D-165).
- **[C, P-74] What syncs.** Tasks (including repeating series and their occurrences), subtasks, series subtasks, lists and list items, categories and goals sync across the account's devices. Show completed, collapsed categories, the editor draft, reminder scheduling and delivery records, permission prompts and the restore journal stay on the device. The authoritative classification is [Data classification](SYNC_PROTOCOL.md#2-data-classification).
- **[C, P-84] When it syncs.** Automatically in the background when a connection is available, shortly after local changes, when the app starts or returns to the foreground, and on **Sync now**. The Profile account card shows the last sync time, the number of pending changes, offline, sign-in-required, update-required and error states, and the number of unresolved conflicts ([Scheduling and status](SYNC_PROTOCOL.md#13-scheduling-and-status)).
- **[C, P-76] Conflicts are visible.** No resolution compares device clocks. A change that could not be applied is never dropped silently: it appears in Profile → Sync conflicts with both values and an action (for example Keep mine or Keep other, Restore with my changes or Discard, Apply again, Delete this copy). Automatic adjustments, such as a task moved to a replacement category or a goal link cleared, show a notice ([What the user sees](SYNC_PROTOCOL.md#what-the-user-sees), [Conflict matrix](SYNC_PROTOCOL.md#conflict-matrix)).
- **[P-79] Editors save only what you changed.** An editor opened before another device's change writes only the fields the user changed. If the same field changed on both sides, the editor asks before saving. Subtasks added elsewhere survive a save. A draft whose task was deleted on another device is kept and offers "Save as a new task" or Discard ([Preferences and drafts](SYNC_PROTOCOL.md#preferences-and-drafts)). This revises how D-20 saves are written.
- **[P-77] Repeating tasks.** An occurrence generated on two devices appears once, and a deleted occurrence does not come back ([Recurring generation](SYNC_PROTOCOL.md#recurring-generation)).
- **[P-80] Series edits.** A "This and following" edit, stop, delete or similar series operation applies completely or not at all. If another device changed the same series first, the user sees the other device's series and an Apply again entry ([Series operations](SYNC_PROTOCOL.md#series-operations)).
- **[P-78] Ordering.** Reorders of categories, list items and subtasks made on two devices converge; the same item moved on both devices is a conflict ([Ordering](SYNC_PROTOCOL.md#ordering)).
- **[P-81] Categories.** A task in a category deleted on another device moves to that delete's replacement category (or shows "Unknown category", D-103) with a notice; two new categories with the same name become "Name (2)" ([Categories](SYNC_PROTOCOL.md#categories)).
- **[P-82] Reminders.** Each device fires a task's reminder at the same wall-clock time in its own time zone, so it can fire on every device; completing the task on one device cancels its notification on the others after they sync ([Reminders and time zones](SYNC_PROTOCOL.md#reminders-and-time-zones)).
- **[C, P-59] Older app versions.** An app version the server no longer supports keeps working offline and shows "Update Dayflow to sync"; it cannot damage server data ([API versioning and compatibility](ARCHITECTURE.md#api-versioning-and-compatibility)).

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
- **[P-85] Restore while signed in replaces the account.** It needs a connection. The confirmation says that all Dayflow data in the account is replaced on every device and that this device's unsynced changes are replaced, and it offers Export first. A restore interrupted by a crash resumes. Other devices then refresh from the account ("Updating from your account…"). Their unsynced new items are kept, their unsynced edits to items that still exist merge as usual, and only their changes to items the restore removed appear as conflict entries ("Removed by a restore on another device"), so nothing is lost silently (M22, [Account replace journal](SYNC_PROTOCOL.md#account-replace-journal)).
- **[P-85] Restore without an account** (an installation with no account binding, such as the everyday build before the gate) stays the v2 local replace.

## 8. Development safety and activation

- **[C] The everyday installation is protected.** The current app stays usable throughout development, and mandatory authentication is not activated in it before the backend and the migration are ready (D-166).
- **[C, P-87] Two build channels.** Product flavors exist only in `androidApp` (`composeApp` is a Kotlin Multiplatform library; AGP 9 variant support for it is a **verify** item for V3-10):
  - `everyday`: application ID `app.dayflow` (unchanged, P-09), accounts flag off, no `INTERNET` permission until the gate;
  - `dev`: application ID suffix `.dev` (`app.dayflow.dev`), accounts on, `INTERNET` added by the dev manifest, backend URL set per build. It installs beside the everyday app and never touches its data.
- **[P-87] Manifest guard.** Dependencies that add manifest components (WorkManager, Credential Manager) are declared per flavor in `androidApp`, with their workers and launchers in the `dev` source set where possible; shared code stays behind interfaces. The build checks the everyday merged manifest: no `INTERNET` and no new runnable component (removed with `tools:node="remove"` if needed).
- **[P-87] Data-layer changes before the gate.** Schema 15, schema 16 and editor baselines may reach the everyday build before the gate only with unchanged visible behavior (except the owner-approved P-78 and P-79 changes), migration tests, an in-place device upgrade and an export before installing.
- **[P-90] Device backup and transfer.** Android Auto Backup and device transfer are on by default today. Explicit extraction rules exclude the database, the automatic pre-migration backup, the upload snapshot, the credential files and the sync preferences: in the dev flavor from V3-14 (when credentials first exist) and in everyday at V3-19. A bound database restored by the operating system (missing or different installation ID) is detected: sync is disabled and the user gets the migration choice ([Credential storage on Android](AUTHENTICATION.md#8-credential-storage-on-android)).
- **[P-66] Signing key.** The everyday installation is a debug build signed with the owner machine's debug keystore. That keystore is needed for both app updates and Google sign-in, so it must be backed up and its SHA-1 registered ([OAuth clients and signing](AUTHENTICATION.md#oauth-clients-and-signing)).
- **[C, P-87] Activation gate.** Only [V3-19](V3_TASKS.md#v3-19--end-to-end-verification-and-activation-gate) enables mandatory authentication in everyday, and only after production is in place, a backup copy of the owner's real data has been migrated, the rollback has been rehearsed, the two-device end-to-end runs pass and the owner has signed off every remaining proposal. It then turns on accounts, `INTERNET` and the backup exclusions in everyday and registers the everyday SHA-1.

The flavor and manifest mechanics for Android are summarized in [Android sync and accounts](ARCHITECTURE.md#android-sync-and-accounts).

## 9. Acceptance criteria

Each criterion has a stable ID, used by [V3_TASKS](V3_TASKS.md), and a tag (see the top of this document). A criterion tagged only with a P-number applies once that proposal is approved; if the owner changes the proposal, the criterion changes with it.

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
- **AC-MR11 [P-88]** Workflows never cancel each other (the concurrency group includes the workflow name). Backend checks enters the ruleset only after V3-02 merges.

### AC-BE Backend platform

- **AC-BE1 [C]** One NestJS and TypeScript deployable serves REST under `/v1`.
- **AC-BE2 [P-62]** The local stack (PostgreSQL at the production major, Mailpit) starts with the documented commands.
- **AC-BE3 [P-58]** Migrations are forward-only; a fresh database and a migrated database have the same schema.
- **AC-BE4 [P-61]** Startup fails fast on bad configuration; no secret appears in the repository, logs or CI output.
- **AC-BE5 [P-60]** Errors are `application/problem+json` with stable codes and field errors.
- **AC-BE6 [P-61]** Live and ready health endpoints; JSON logs with request IDs and redaction.
- **AC-BE7 [P-62]** CI runs integration tests on a real PostgreSQL.
- **AC-BE8 [P-76]** Every server writer takes the account revision lock; a concurrency test shows that no pull misses a committed revision.
- **AC-BE9 [P-78]** `sort_key COLLATE "C"` orders identically to the Kotlin comparator (conformance fixture).

### AC-AU Accounts and authentication

- **AC-AU1 [C]** A fresh installation reaches the planner only after an online sign-in or registration; there is no guest mode.
- **AC-AU2 [C, P-66]** One Google flow registers new users and signs in returning ones.
- **AC-AU3 [C]** After sign-in, the planner works offline (airplane mode, backend down) across restarts.
- **AC-AU4 [C]** One account works on two devices at once.
- **AC-AU5 [P-65]** A password registration stays pending until its email code is verified; a pending account gets no session, no data and no local binding.
- **AC-AU6 [P-65, P-68]** A password reset by code revokes the other sessions.
- **AC-AU7 [P-67]** Linking follows the authoritative-and-verified rule; an account is created from Google only when `email_verified` is true; there is never more than one account per normalized email.
- **AC-AU8 [P-67]** The pre-registration takeover test passes, and discarding a pending account never affects a bound device.
- **AC-AU9 [P-68]** Sessions are opaque, renewed by use, capped at 1 year and revocable per device; a revoked token gets 401 `session_revoked`; hashing at rest is satisfied or the exit path was taken.
- **AC-AU10 [P-69]** The Android token is Keystore-encrypted, stored in `noBackupFilesDir` and never logged.
- **AC-AU11 [P-70]** After revocation, local planning continues, sync pauses, and signing in again to the same account resumes with pending changes intact.
- **AC-AU12 [P-71]** Logout warns with the pending and conflict counts and offers Sync now and Export. Afterwards no account data remains on the device: database, drafts, preferences, alarms, notifications, the automatic backup and the upload snapshot are gone. Exported files are untouched.
- **AC-AU13 [P-70]** Signing in to a different account requires signing out first.
- **AC-AU14 [P-72]** Deletion requires re-authentication, revokes every session at once and purges after 30 days; the deleting device offers export first.
- **AC-AU15 [P-73]** While registration is restricted, an email not on the allow-list cannot register by either path.
- **AC-AU16 [P-65]** Code caps hold: at most 5 codes per hour, 10 per day and 5 wrong attempts per code; 15 failures in 24 hours lock the flow for 24 hours and send an email notice; per-IP limits apply.
- **AC-AU17 [P-66]** Google sign-in works on `app.dayflow.dev`, and on `app.dayflow` at the gate (one Android OAuth client per application ID; the web client is the audience).
- **AC-AU18 [P-64]** The V3-04 spike records pass or fail for each of its six criteria before accounts code merges; any failure switches to the exit path.

### AC-SY Synchronization

- **AC-SY1 [C]** All planner reads and writes use Room; a broken sync never blocks or fails one.
- **AC-SY2 [C, P-75]** A change and its outbox entries commit together; a write rejected by the data epoch leaves none.
- **AC-SY3 [C]** A replayed push changes nothing and returns the original results (within 180 days).
- **AC-SY4 [C]** An interrupted push or pull resumes; a crash loses no pending or acknowledged change.
- **AC-SY5 [C, P-83]** Deletes propagate; a device past retention resets without losing pending changes.
- **AC-SY6 [C, P-84]** WorkManager background sync, Sync now, and a status with the last sync, the pending count and errors.
- **AC-SY7 [C, P-59]** An unsupported old client works offline, shows an update prompt and cannot corrupt server data.
- **AC-SY8 [C]** No resolution compares device clocks; every unapplied conflicting change is shown with both values.
- **AC-SY9 [P-77]** Two devices generating the same occurrence produce one row and one set of subtasks.
- **AC-SY10 [P-77]** A deleted occurrence never reappears as an untouched occurrence. A device holding user changes to it sees M4, or past retention a documented re-creation (M32). Restoring an older backup regenerates occurrences after the restored `generated_through`.
- **AC-SY11 [P-81]** A fresh device's default categories never overwrite or resurrect account categories. Into an empty account, the first fresh device's bootstrap pushes its default categories, so the account starts with them.
- **AC-SY12 [P-79]** A stale editor or restored draft writes only the changed fields; a change on both sides asks first; subtasks added remotely survive; a remotely deleted target keeps the draft.
- **AC-SY13 [P-78]** Concurrent moves of different rows converge with nothing lost or duplicated; the same row moved on both devices raises M3; one move writes one row.
- **AC-SY14 [P-80]** A series operation syncs all-or-nothing; a losing device shows the server's series and Apply again.
- **AC-SY15 [P-81]** A task or series in a category deleted elsewhere, including rows the deleting device never saw, moves to the end of the replacement chain (or Unknown category when the chain ends at nothing), with a notice.
- **AC-SY16 [P-76]** A link to a goal deleted elsewhere is cleared with a notice; progress is derived.
- **AC-SY17 [P-76]** The same list item scheduled twice leaves one link and one unlinked task; nothing is deleted automatically.
- **AC-SY18 [P-76]** Completion state stays consistent; "Complete all" is atomic.
- **AC-SY19 [P-82]** Reminders fire on each device at the wall-clock time in that device's zone; completion elsewhere cancels the notification after sync.
- **AC-SY20 [P-74]** Device-local stores never sync.
- **AC-SY21 [C, P-83]** Pull apply is checked against the data epoch; whole-data replaces advance the epoch and reset the ViewModels.
- **AC-SY22 [P-75]** Capture fails closed: while capture is on, a write to a synced table without a context row aborts; the gate test covers every write helper.
- **AC-SY23 [P-75]** Synced tables are never written with REPLACE or UPSERT (test); capture uses only SQLite 3.18 features.
- **AC-SY24 [P-75]** The trigger set equals the synced-table list, and the captured columns match [Captured columns](SYNC_PROTOCOL.md#captured-columns), on fresh and migrated databases.
- **AC-SY25 [P-83]** After an account replace, any push or pull with an older `dataGeneration` gets 409 `resetRequired`; the device resets and replays before pushing.
- **AC-SY26 [P-83]** Staged apply: a partial page set is never visible. A group is applied whole unless one of its members changed again after the run's `upTo`; that member arrives at its newer state in the run that starts immediately afterwards (the final page reports `lastRevision` above `upTo`). Local writes made during staging survive the replay.
- **AC-SY27 [P-76]** A pending delete against a remote update follows M26; a remote tombstone against pending edits follows M27 and is restorable from the snapshot.
- **AC-SY28 [P-77, P-81]** Natural-key collisions detach a touched row without loss (M28); category name collisions follow M29.
- **AC-SY29 [P-77]** `generated_through` merges by `max` and never decreases.

M-numbers refer to the [conflict matrix](SYNC_PROTOCOL.md#conflict-matrix).

### AC-MG Migration and backup

- **AC-MG1 [C, P-78]** Schema 14 → 15 keeps every row and ID; category and item order is identical; `position` is removed. Migration tests plus an in-place device upgrade.
- **AC-MG2 [C, P-86]** First-account creation uploads from a consistent snapshot; IDs and relationships are unchanged; counts match; the commit revision seeds the row state.
- **AC-MG3 [C, P-86]** An account with data requires an explicit choice; neither choice loses data without a backup.
- **AC-MG4 [C, P-86]** An interrupted upload resumes without duplicates; the commit is idempotent.
- **AC-MG5 [C, P-86]** The user confirms the receiving account (email and counts) before upload.
- **AC-MG6 [C, P-86]** An automatic format 3 backup is written; the upload starts only after it is exported outside the app, or after the user skips past the rollback warning.
- **AC-MG7 [C]** Formats 1 to 3 restore; the fixtures are unchanged.
- **AC-MG8 [P-85]** Journaled account replace: the confirmation warns and offers export; a crash in any phase resumes; no pre-restore outbox entry reaches the restored account; the commit is idempotent by restore ID.
- **AC-MG9 [P-85]** Export while signed in is unchanged and holds no credentials or sync metadata.
- **AC-MG10 [C, P-75]** Schema 15 → 16 keeps every row, creates the sync tables and triggers, and leaves capture dormant until an upload or bootstrap starts binding (`migrating`). In-place device upgrade.
- **AC-MG11 [P-86]** A device with no synced row other than unmodified default categories bootstraps with no ownership prompt or merge choice.
- **AC-MG12 [C, P-86]** The rollback route (uninstall, install v2, restore the exported file) is documented and rehearsed once.
- **AC-MG13 [P-86]** Edits made during the upload are pushed after the commit; cancelling before the commit unbinds without touching local data.

### AC-DS Development safety

- **AC-DS1 [C, P-87]** The everyday `app.dayflow` installation behaves as v2 (no sign-in, no network) until V3-19.
- **AC-DS2 [C, P-87]** Mandatory authentication is enabled in everyday only by the activation gate (V3-19 in the proposed task plan), after the production, migration and rollback evidence exists.
- **AC-DS3 [P-87]** The dev variant installs side by side and never touches the everyday data.
- **AC-DS4 [P-90]** Backup and transfer exclusions apply to dev from V3-14 and to everyday at V3-19; an OS-restored database is detected.
- **AC-DS5 [P-87]** The build's merged-manifest check passes: the everyday merged manifest has no `INTERNET` and no new runnable component.
- **AC-DS6 [P-87]** Schema 15, schema 16 and editor baselines reach everyday only with unchanged visible behavior (except the owner-approved P-78 and P-79), migration tests and an in-place upgrade.

### AC-OP Production and end-to-end

- **AC-OP1 [P-63]** TLS, managed PostgreSQL with point-in-time recovery, and a restore drill recorded before activation.
- **AC-OP2 [P-61]** Secrets live only in the host's secret store, with separate Google clients per environment.
- **AC-OP3 [P-63]** Authentication endpoints are rate-limited.
- **AC-OP4 [P-63]** An uptime check with an owner alert.
- **AC-OP5 [P-72]** An off-app deletion route, if the distribution policy requires it (**verify**).
- **AC-OP6 [P-63]** Two-device end-to-end runs on a production-like environment: a conflict-matrix sample including M22 and M25 to M28, the deletion scenarios (an occurrence deleted longer ago than the retention horizon; an older backup restored and then regenerated), migration, logout, revocation and the journaled replace. Retention is server configuration (180 days by default and in production), so the past-retention scenario runs on a production-like deployment with a shortened retention or with aged fixtures, never by waiting on production.

## 10. Decisions for owner review

Every proposal P-55 to P-92 is pending owner review; the [decision log](DECISIONS.md) holds each one-line summary and links to its section. Twelve headline decisions need an explicit answer. The remaining proposals are recommended for acceptance as one batch.

| # | Decision | Proposals | Recommended answer |
| --- | --- | --- | --- |
| 1 | Authentication library and sessions: Better Auth contained behind the V3-04 spike, with an exit to a custom module; opaque per-device sessions | [P-64](AUTHENTICATION.md#3-architecture-and-library-containment), [P-68](AUTHENTICATION.md#7-sessions) | Approve |
| 2 | Sign-up and sign-in rules: email and password plus Google, verification before binding, code caps, authoritative-only linking, registration allow-list | [P-65](AUTHENTICATION.md#4-email-and-password), [P-66](AUTHENTICATION.md#5-google-sign-in), [P-67](AUTHENTICATION.md#6-account-linking-and-duplicate-prevention), [P-73](AUTHENTICATION.md#12-registration-during-private-use) | Approve |
| 3 | Accounts on a device: one account per installation, logout wipes after a warning, deletion with a 30-day grace period | [P-70](AUTHENTICATION.md#9-offline-access-and-revocation), [P-71](AUTHENTICATION.md#10-sign-out-switching-and-isolation), [P-72](AUTHENTICATION.md#11-account-deletion-and-recovery) | Approve |
| 4 | ORM: Prisma 7, gated by a spike | [P-58](ARCHITECTURE.md#data-access-and-migrations) | Approve |
| 5 | API contract: OpenAPI 3.1 spec-first, `/v1` additive, no `api-client` until the web application | [P-56](MONOREPO.md#5-api-contract), [P-59](ARCHITECTURE.md#api-versioning-and-compatibility) | Approve |
| 6 | Conflict model and ordering: trigger capture, field-level merge with a conflict list, sort keys | [P-75](SYNC_PROTOCOL.md#5-local-change-capture), [P-76](SYNC_PROTOCOL.md#10-conflict-detection-and-resolution), [P-78](SYNC_PROTOCOL.md#ordering) | Approve |
| 7 | Recurrence sync: deterministic IDs, `max`-merged `generated_through`, tombstone reasons, 180-day retention | [P-77](SYNC_PROTOCOL.md#recurring-generation), [P-83](SYNC_PROTOCOL.md#12-bootstrap-and-full-resynchronization) | Approve |
| 8 | Editor baselines (revises how D-20 writes) | [P-79](SYNC_PROTOCOL.md#preferences-and-drafts) | Approve |
| 9 | Signed-in restore as a journaled account replace; backup format stays 3 | [P-85](SYNC_PROTOCOL.md#account-replace-journal) | Approve |
| 10 | Migration flow: export before upload, an explicit choice, merge by ID | [P-86](SYNC_PROTOCOL.md#14-existing-data-migration-protocol) | Approve |
| 11 | Development safety and CI: flavors, the V3-19 gate, path-aware CI on both workflows, Auto Backup rules | [P-87](#8-development-safety-and-activation), [P-88](MONOREPO.md#7-continuous-integration), [P-90](#8-development-safety-and-activation) | Approve |
| 12 | Hosting choices: provider, domain, email provider, PostgreSQL major | [P-63](ARCHITECTURE.md#production-requirements) | PostgreSQL 18; the provider, domain and email provider are the owner's choice |

**Accept as a batch:** [P-55](MONOREPO.md#4-tooling), [P-57](ARCHITECTURE.md#backend-modules), [P-60](ARCHITECTURE.md#validation-and-errors), [P-61](ARCHITECTURE.md#configuration-and-secrets), [P-62](ARCHITECTURE.md#backend-testing), [P-69](AUTHENTICATION.md#8-credential-storage-on-android), [P-74](SYNC_PROTOCOL.md#2-data-classification), [P-80](SYNC_PROTOCOL.md#series-operations), [P-81](SYNC_PROTOCOL.md#categories), [P-82](SYNC_PROTOCOL.md#reminders-and-time-zones), [P-84](SYNC_PROTOCOL.md#13-scheduling-and-status), [P-89](MONOREPO.md#9-kordrun), [P-91](ARCHITECTURE.md#android-sync-and-accounts), [P-92](#4-accounts-and-authentication).

Each implementation task in [V3_TASKS](V3_TASKS.md) lists the proposals it needs and starts only after they are approved.

## 11. Risks and mitigations

| # | Risk | Likelihood / impact | Mitigation | Owner task |
| --- | --- | --- | --- | --- |
| 1 | Better Auth cannot meet the session criteria, or a new advisory lands | Medium / high | Spike with pass/fail criteria, minimal plugins, a pinned patched version, an exit path behind the same contract ([AUTHENTICATION](AUTHENTICATION.md#3-architecture-and-library-containment)) | V3-04 |
| 2 | Prisma 7 and NestJS 12 ESM are incompatible | Medium / medium | Spike first; Drizzle or Kysely as the fallback | V3-03 |
| 3 | A write path escapes capture or is mislabeled, so devices diverge silently | Medium / high | Fail-closed triggers, the gate test, the REPLACE ban, the trigger-set test, the conformance suite | V3-12 |
| 4 | Occurrences duplicate or resurrect across devices | Medium / high | UUIDv5 IDs, `max`-merged `generated_through`, tombstone reasons, the create evaluation order, the batch rule, end-to-end scenarios | V3-07, V3-12, V3-15a |
| 5 | Migration loses or duplicates existing data | Low / high | Consistent snapshot, export before upload, idempotent commit, a real-data rehearsal, the rollback route | V3-09, V3-17, V3-19 |
| 6 | An account replace partly fails or leaks pre-restore changes | Low / high | Journal phases, the sync mutex, idempotent commit, the `dataGeneration` reset | V3-09, V3-17 |
| 7 | The everyday installation is disturbed before the gate (schema 15 or 16 bugs, manifest leaks) | Medium / high | Flavors, the merged-manifest check, migration tests, in-place upgrades, an export before installing | V3-10 to V3-13 |
| 8 | Losing the owner machine's debug keystore blocks everyday updates and Google sign-in | Medium / high | Back up the keystore, register its SHA-1, export data, consider release signing before the gate | V3-10, V3-19 |
| 9 | Account takeover or credential leak (linking, codes, Auto Backup, logs) | Low / high | Authoritative-only linking, verification before binding, code caps, Keystore and `noBackupFilesDir`, extraction rules, log redaction | V3-04, V3-05, V3-14 |
| 10 | Too many conflict prompts confuse the user | Medium / medium | Field-level merge, editor baselines, silent handling of derived rows, conflict UI designed in the prototype | V3-13, V3-16 |
| 11 | Path-aware CI leaves a required check Pending or skips a needed build | Medium / medium | Always-running gate jobs, contracts in the Android paths, `main` and manual runs always build, ruleset updated after merge | V3-02 |
| 12 | Server data loss in production | Low / high | Managed point-in-time recovery, a restore drill before activation, migrations as a release step | V3-18 |
