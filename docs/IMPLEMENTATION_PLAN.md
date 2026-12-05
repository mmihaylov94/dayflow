# v1 implementation plan

Status: step 1 is implemented and was verified on 2026-12-02. Step 2 is implemented and was verified on the JVM host on 2026-12-03 (no device check yet). Step 3 is in progress: the weekly planner UI, including the 2026-12-03 refinements, is implemented and verified on the JVM host and Windows; its changed flows were exercised on an emulator. Task deletion (editor button and swipe-to-delete with one confirmation) and swipe-to-complete were implemented on 2026-12-04 and verified on the JVM host on 2026-12-04; they were exercised on an Android 16 emulator. The left-to-right swipe now toggles completion (completes or reopens); that change was also verified on the JVM host and exercised on the emulator on 2026-12-04. The D-31 Damson/Iris redesign was implemented on 2026-12-05 and checked on an emulator, including a committed test-only device harness for Retry and editor validation; spoken TalkBack remains outstanding. A full acceptance-criteria walkthrough and screen-reader checks remain. Milestone v1.1 (step 3b) is implemented, with the final host run and emulator acceptance recorded below. Step 4 has not started. Product decisions are in the [v1 specification](V1_SPEC.md), with proposed defaults collected in the [decision log](DECISIONS.md).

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

Status: **in progress** (updated 2026-12-04).

- **Done.** The weekly screen opens on the current local week, with previous and next arrows and "This week", all six category headers in catalog order with completed/total counts (D-28), tasks in the shared display order, and empty, loading and load-failure states with retry.
- **Done (refinements, 2026-12-03).** Category-first creation: the plus-only "Add task" button opens a category sheet, and each header has its own plus (D-27, superseding D-24). Collapsible headers with live defaults and session-only manual choices per week; a save into the viewed week, or Show after "Saved to…", expands the category and scrolls the task into view (D-28). A failed save focuses the first invalid field and brings it into view (D-29). The week range wraps only between its dates. Agent choices open to review: P-11 to P-14.
- **Done.** The full-screen task editor for creating and editing tasks, with fields in the order title, category dropdown, multiline notes and week (compact, with "Change" revealing arrows that move it one week per tap). Shared validation errors appear beside their fields; repeated Save taps create one task; a failed save keeps the content and offers Retry; Cancel and Back ask before discarding unsaved changes (D-23).
- **Done.** Completing and reopening from the list, never shown before storage confirms; failures are reported with Retry. Saving into another week shows "Saved to …" with a Show action.
- **Done.** Screen state in a shared ViewModel (D-25) behind the `TaskOperations` seam (D-26), with host tests for the ViewModel, the pure helpers, and one Robolectric test against the real repository.
- **Verified.** On 2026-12-03 on Linux Mint 21.3 (VM, OpenJDK 21, no emulator or device): `./gradlew :composeApp:checkSharedSources`, `./gradlew :composeApp:testAndroidHostTest` (168 tests, 0 failures, including 40 Robolectric tests) and `./gradlew build` (lint included) passed. The planner was not verified on a device or emulator, and Windows was not re-verified.
- **Verified (refinements).** On 2026-12-03 on Windows 11 (JDK 21 daemon toolchain): `checkSharedSources` and `build` passed, including 239 host tests with 0 failures and lint (2 known warnings). On a Pixel 8 emulator (Android 16) the changed flows were walked through in portrait and landscape, light and dark, at 100% and 200% text: the category sheet and its dismissal, the editor's field order, dropdown and week controls, collapsing and counts, the reveal after a save and after Show, focus on the first invalid field, defaults after a relaunch, and week navigation. Visible focus and scrolling were checked only there, because host state tests cannot show them.
- **Not verified (refinements).** TalkBack speech: header state and counts, error announcements and the week heading are checked only through code review and host-tested strings. Focusing the category field after a storage rejection is host-tested, and since 2026-12-05 it is also exercised on the emulator through the device harness's scripted rejection. An interrupted reveal or focus scroll and toggling a header during a pending reveal were not exercised on the emulator.
- **Done (deletion, 2026-12-04).** The editor's "Delete task" button and a right-to-left row swipe, both behind one confirmation dialog (D-30); a left-to-right swipe toggles completion, completing or reopening by the task's latest shown state (AC-16, D-30). `deleteTask` joined `TaskOperations` (D-26). A row leaves only when storage confirms, and a failed delete offers Retry. Agent choices open to review: P-15.
- **Verified (deletion).** On 2026-12-04 on Windows 11 with the JDK 21 daemon toolchain: `checkSharedSources`, `testAndroidHostTest` (292 tests, 0 failures, including a Robolectric test that deletes from the list and from the editor and checks both stay gone after reopening the database) and `build` (lint included, the two expected warnings) passed.
- **Verified on emulator (deletion, 2026-12-04, Android 16).** The trash button's placement, label and colour; the exact dialog with its Cancel and filled Delete buttons in light and dark theme; Cancel, Back and tapping outside keeping unsaved edits; deleting from the editor with a blank title; both swipe directions and their reveals; completing an already completed task (before the swipe became a toggle); short, fast and abandoned drags doing nothing; vertical scrolling, row taps and checkbox taps; the dialog surviving rotation; and deletions persisting after an offline restart. Drags that start at a screen edge go to the system Back gesture (P-15 known limit).
- **Not verified (deletion).** Failure and Retry paths were host-tested and, on 2026-12-05, exercised on the emulator by the device harness (see the D-31 bullet). TalkBack and large text have not been used on the new controls; swipes have no screen-reader action, and the editor's button and the checkbox are the accessible routes. The brief lock on a deleted row before the list updates (P-15 C6) was too short to observe on the device and is host-tested only.
- **Done (swipe toggle, 2026-12-04).** A left-to-right swipe completes or reopens by the task's latest shown state through the checkbox's guarded path, with a checkmark or `undo` reveal (AC-16, D-30). The list's deletion Retry respects a delete or completion already running for that task and is offered again after a pending completion (AC-09, P-15 C3). A row that a swipe's pending write briefly disabled now always returns to rest.
- **Verified (swipe toggle).** On 2026-12-04 on Windows 11 with the JDK 21 daemon toolchain: `build` (lint included, the two expected warnings) with `testAndroidHostTest` at 305 tests, 0 failures, including a Robolectric test that swipes one task right twice and checks order, counts and the reopened state after reopening the database. On an Android 16 emulator: two right swipes on the same task updated its checkbox, position and completed/total count each time; it stayed incomplete after an offline restart; both reveals showed; 24 consecutive toggle swipes all returned the row to rest. The deferred deletion Retry and a failed swipe reopen with its Retry are host-tested only.
- **Implemented (D-31).** The [Damson/Iris design](DESIGN.md) is in the planner, editor and category sheet: the centered week header, outlined category icons, visible field labels above the editor fields, the compact Back/title header and the pinned bottom Cancel/Save row (AC-17). The list reserves room for a visible snackbar as well as the floating button. When little height remains between the status bar and the keyboard or navigation bar (as on a phone in landscape with the keyboard open), the editor's top bar scrolls with the form and the pinned row tightens. Host tests passed (326 at last run). Device acceptance was checked on a Pixel 8 emulator (Android 16) on 2026-12-05 in light and dark themes, at 200% text, 360 dp width, short landscape, split screen and with 3-button navigation, including AC-17 with the keyboard open. A committed test-only harness (see the README) also verified Retry for load, save (create and edit), delete (editor and list) and completion, and the Notes and Category validation errors at 200% text in landscape with Gboard (for Category, Gboard closes when focus moves to the read-only field; see P-16), on the same emulator. Dayflow stays left-to-right under a per-app Arabic locale and system Force RTL (P-15 C8). A spoken TalkBack walkthrough is still outstanding (owner, manual). The harness's six Retry tests and two validation tests passed on that emulator; the validation tests ran at font scale 2.0, in landscape, with Gboard. CI compiles the device-test APK through `build` but does not run it.
- **Remaining.** A walkthrough of every acceptance criterion on a device or emulator. Automated UI coverage is limited to the test-only device acceptance harness (`composeApp/src/androidDeviceTest`: Retry and editor validation, with `FakeTaskOperations` injecting failures in a test host activity). It adds test-only Compose UI-test and AndroidX test dependencies, is run manually on an emulator and is not run by CI. Rendering, labels, dark theme and spoken TalkBack (owner, manual) still need a manual check. Open for the owner: after a storage failure in the editor, the failure banner and its Retry can sit above the visible part of the form (seen intermittently with the keyboard open), and nothing scrolls them into view. Known limits for review: in landscape at 200% text the pinned week header leaves about three list rows (P-13); on a phone in landscape with the keyboard open, the editor's top bar scrolls with the form and the focused field's label scrolls out of view; at default text size with a standard docked keyboard the complete error shows above the pinned actions, with the keyboard open and about 2 dp of the field's top under the status bar. At 200% text in landscape with the keyboard open, Save shows the complete error above the pinned row in Edit and New, with about 32 dp of the field visible (both checked on a Pixel 8 emulator). Still limited: at 200% text, when Save is tapped with the keyboard closed and the keyboard opens afterwards, the error can end up behind the pinned row. A taller keyboard was not checked (P-16).

## 3b. Milestone v1.1: Trial readiness (first part)

Adds the compact week header, deadlines with labels and ordering, the inline due overview and daily/weekly recurrence on schema v2 (D-32 to D-36, AC-18 to AC-31). Follow-ups not started: Inbox, unfinished-task review, completion history, one reminder per task; also the history-relink refinement R-14. The one-week trial follows the whole milestone.

Status: **implemented and verified** as follows (task audit `docs/tasks/2026-12-05-deadlines-recurrence/`). Agent choices are P-17 to P-22.

- **Implemented.** Schema v2 with `AutoMigration(1, 2)` and `2.json`; the pure recurrence, day-boundary and scope helpers; repository series operations with chains and `prepareOccurrences`; the ViewModel overview, date-change and scope state; the header, overview rows, due labels, editor rows, date picker and scope dialogs; the `App` date-change slot and the `MainActivity` hook.
- **Verified (host, 2026-12-05).** `checkSharedSources`, `build` and `assembleAndroidDeviceTest` on the final snapshot: 598 host tests across 39 suites, 0 failures, 0 skipped; lint 0 errors with the two expected warnings. Coverage includes pure tests for recurrence, day boundary, ordering, labels and scope; ViewModel tests with the fake; and Robolectric tests for the v1 migration fixture, cross-week deadlines, generation, series operations, series chains and week placement across New Year and daylight saving.
- **Verified (emulator, 2026-12-05).** Upgrade in place from a v1 install (including a database rebuilt from the 23 v1 rows on the final schema), cross-week deadline found, edited and completed from the overview, Saturday series completed on Sunday with one next Saturday, editing one occurrence, stopping a series, header and overview at 200% text, the editor with the keyboard open, offline restart, a time-zone change in the foreground, and `HeaderSemanticsAcceptanceTest` (3 of 3). Emulator checks found one defect (the overview scrolled out of view when it appeared at the top of the list), fixed and rechecked.
- **Not verified.** Spoken TalkBack. CI for the pull request head. The seven UI choices (P-21) are implementation defaults pending owner review.
- **Rollback note.** Once a device database is v2, an older APK cannot open it and destructive fallback is banned. Going back means a fix forward, or uninstalling and losing local data.

## 4. Verify and try it with real tasks

Check every acceptance criterion in V1_SPEC.md. Run a focused device/emulator walkthrough, then use the app for a real week and record friction before expanding scope.

## Verification plan

| Layer | Meaningful coverage |
| --- | --- |
| Shared behavior tests | Monday/week calculations at month/year boundaries; whitespace and length validation; allowed categories; completion/reopening |
| Storage integration tests | Persistence after reopening; update without duplication; moving weeks; deletion; category and completion preservation |
| UI/device checks | Weekly navigation; editor interaction; rapid Save; deletion cancel/confirm; offline use; app restart; large text; accessibility labels |
| Failure handling | Save failure retains entered content and never reports an unpersisted success |

Add migration tests when a schema change is introduced; v2 has a Robolectric test that upgrades a v1 file built from `1.json`. Do not invent backend, sync or iOS checks for an Android-only release. Record the environment and results of checks actually performed; do not describe planned tests as passing.

## Worca experiment

After the basic build works, try one small, reviewable implementation task with explicit acceptance criteria. Record what was assigned, what changed, which checks ran and how much correction was needed. Worca availability must not block ordinary development. This plan does not authorize parallel agents or unattended external actions.

## Current development orchestration

New full development tasks use the [Claude workflow](CLAUDE_WORKFLOW.md). Its task record holds the actual prompt, clarified requirements, plan revisions, critique, decisions, checks and review. The mobile delivery steps above remain unchanged; development tooling is not a new product release.
