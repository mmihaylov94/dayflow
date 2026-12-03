# v1 implementation plan

Status: step 1 is implemented and was verified on 2026-12-02. Step 2 is implemented and was verified on the JVM host on 2026-12-03 (no device check yet). Step 3 is in progress: the weekly planner UI is implemented and verified on the JVM host on 2026-12-03, but task deletion UI and a device walkthrough remain. Step 4 has not started. Product decisions are in the [v1 specification](V1_SPEC.md), with proposed defaults collected in the [decision log](DECISIONS.md).

## 1. Establish the Android foundation

Create the Kotlin Multiplatform / Compose Multiplatform project, verify compatible dependency versions, and run a minimal Android screen. Document actual prerequisites and working build commands in README. Preserve a clear shared/platform boundary without setting up backend or web projects.

Done when: an Android build installs and launches, and the build can be repeated from documented instructions.

Result (2026-12-02):

- **Builds.** `apps/mobile` builds with Gradle 9.8.1, AGP 9.4.1, Kotlin 2.5.0 and Compose Multiplatform 1.13.0. A clean `build` passes, including lint and the release assemble.
- **Runs.** The debug APK installs and launches on a Pixel 8 emulator running Android 16 (API 36) and shows the shared placeholder screen.
- **Documented.** The setup and commands are in the README.
- **Android Studio.** Its log shows a successful project sync. Running the app from Studio has not been checked.
- **Shared/platform boundary.** With Android as the only target, the compiler does not reject Android imports in `commonMain`. A build check (`checkSharedSources`) now rejects `android.*` and `dalvik.*` references in shared source sets. It is a guardrail, not proof of portability.

## 2. Implement the local task model

Add the fixed category catalog, week calculations, task validation, local repository and persistent storage. Use stable IDs and an injectable clock. Provide the initial database schema and establish a non-destructive migration policy.

Done when: tasks can be created, read, edited, moved, completed, reopened and deleted through the repository, with persistence across reopening the store.

Result (2026-12-03):

- **Done.** The fixed category catalog (`app.dayflow.task.Category`) and shared task-input validation (`validateTaskInput`, limits per D-11/D-12).
- **Done.** Week calculations (`WeekStart`, Monday-normalized, with adjacent-week navigation and a current-week helper that takes an injected clock and timezone), the task model and outcome types, and the shared display order.
- **Done.** Room schema v1 (`tasks` table, exported to `composeApp/schemas/`), the DAO and the `TaskRepository` with observe, get, create, edit, move, complete, reopen and delete. The Android database factory uses the app-private `databases/dayflow.db`; `DayflowApplication` holds the repository. The non-destructive migration policy is in the [data model](DATA_MODEL.md).
- **Verified.** On Linux Mint 21.3 (VM, OpenJDK 21, no emulator): `./gradlew :composeApp:checkSharedSources`, `./gradlew :composeApp:testAndroidHostTest` (98 tests, 0 failures, including 38 Robolectric tests against a real file-backed SQLite database that is closed and reopened), `./gradlew :androidApp:assembleDebug` and `./gradlew build` (lint included) all passed.
- **Not verified.** No emulator or device run: the app's launch with the new `Application` class and persistence on real device SQLite are still to be checked. Windows was not re-verified.

## 3. Deliver the weekly workflow

Build the week selector, grouped task list, task editor and completion controls. Include empty states, validation messages, deletion confirmation and storage failure behavior.

Done when: the user can execute the full v1 workflow on Android without network access.

Status: **in progress** (2026-12-03).

- **Done.** The weekly screen opens on the current local week, with previous, next and "This week" controls, all six categories in catalog order (P-02, as proposed), tasks in the shared display order, and empty, loading and load-failure states with retry.
- **Done.** The full-screen task editor for creating and editing tasks: title, category (explicit, or preselected from a category's Add, D-24), multiline notes and week (moved one week per press). Shared validation errors appear beside their fields; repeated Save taps create one task; a failed save keeps the content and offers Retry; Cancel and Back ask before discarding unsaved changes (D-23).
- **Done.** Completing and reopening from the list, never shown before storage confirms; failures are reported with Retry. Saving into another week shows "Saved to …" with a Show action.
- **Done.** Screen state in a shared ViewModel (D-25) behind the `TaskOperations` seam (D-26), with host tests for the ViewModel, the pure helpers, and one Robolectric test against the real repository.
- **Verified.** On 2026-12-03 on Linux Mint 21.3 (VM, OpenJDK 21, no emulator or device): `./gradlew :composeApp:checkSharedSources`, `./gradlew :composeApp:testAndroidHostTest` (168 tests, 0 failures, including 40 Robolectric tests) and `./gradlew build` (lint included) passed. The planner was not verified on a device or emulator, and Windows was not re-verified.
- **Remaining.** Deletion confirmation UI (AC-09, and the delete part of AC-10). A device or emulator walkthrough. Automated UI and accessibility tests (none exist; rendering, labels, large text and dark theme need a manual check).

## 4. Verify and try it with real tasks

Check every acceptance criterion in V1_SPEC.md. Run a focused device/emulator walkthrough, then use the app for a real week and record friction before expanding scope.

## Verification plan

| Layer | Meaningful coverage |
| --- | --- |
| Shared behavior tests | Monday/week calculations at month/year boundaries; whitespace and length validation; allowed categories; completion/reopening |
| Storage integration tests | Persistence after reopening; update without duplication; moving weeks; deletion; category and completion preservation |
| UI/device checks | Weekly navigation; editor interaction; rapid Save; deletion cancel/confirm; offline use; app restart; large text; accessibility labels |
| Failure handling | Save failure retains entered content and never reports an unpersisted success |

Add migration tests when a schema change is introduced. Do not invent backend, sync or iOS checks for an Android-only release. Record the environment and results of checks actually performed; do not describe planned tests as passing.

## Worca experiment

After the basic build works, try one small, reviewable implementation task with explicit acceptance criteria. Record what was assigned, what changed, which checks ran and how much correction was needed. Worca availability must not block ordinary development. This plan does not authorize parallel agents or unattended external actions.

## Current development orchestration

New full development tasks use the [Claude workflow](CLAUDE_WORKFLOW.md). Its task record holds the actual prompt, clarified requirements, plan revisions, critique, decisions, checks and review. The mobile delivery steps above remain unchanged; development tooling is not a new product release.
