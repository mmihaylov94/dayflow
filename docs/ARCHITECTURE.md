# Architecture

Status: the Android build foundation, the shared task model, the local task repository with Room/SQLite storage and the first weekly planner UI (week navigation, collapsible category groups with counts, category-first creation, task editor, completion) are implemented, as are task deletion (editor button, swipe-to-delete) and swipe-to-toggle completion (updated 2026-12-04). The planner flows changed by the 2026-12-03 refinements were exercised on an Android 16 emulator; the deletion and swipe flows, including the later left-to-right completion toggle, were exercised on an Android 16 emulator on 2026-12-04; a full acceptance-criteria walkthrough and screen-reader checks are still pending. Milestone v1.1 (compact header, deadlines, due overview, daily/weekly recurrence, schema v2, date-change hook) is implemented; the final host run passed (598 tests) and emulator acceptance on 2026-12-05 is recorded in the task audit, with spoken TalkBack not checked. The prompt 002 changes (recurrence repair, collapsible Due today overview, Monday-first date picker) are implemented, with 636 host tests passing and emulator evidence recorded in the task audit (`evidence/011-p002-emulator.md`); CI is recorded on the pull request. Milestone v1.1 is now complete in code: Inbox, review, history, one local reminder per task (schema v3, `AutoMigration(2, 3)`; schema v4 and `AutoMigration(3, 4)` since follow-up F001), the launcher icon and the native splash. The final host run passed (958 tests across 63 suites, lint without errors; `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md`) and the device route on Android 8.0 and 16 emulators is in `docs/tasks/2026-12-06-trial-readiness/evidence/`; time-zone, DST and notification-denial behaviour is host-tested only. Lists (standalone lists, shopping lists and checklists with reusable trips; schema v5, `AutoMigration(4, 5)`) are implemented as an owner-approved pre-trial addition (D-42 to D-48); their verification is recorded in the task audit `docs/tasks/2026-12-06-lists-checklists/`. The verified toolchain versions are listed in the README.

## v1

Android is the only initial delivery target. Use Kotlin Multiplatform for shared mobile logic and Compose Multiplatform for UI. Keep Android-specific behavior outside shared code.

```text
Weekly screen / Task editor (Compose)
                 |
        Screen state and actions
                 |
    Shared validation and task operations
                 |
          Task repository
                 |
       Local Room / SQLite store
```

The repository isolates persistence from the UI. Screen code observes task state and submits actions; it does not query database tables directly. Keep separate storage entities and application models where their responsibilities differ. Add use-case classes only when they clarify logic; do not create empty abstraction layers.

The local store is Room Multiplatform 2.8.5 on SQLite (D-18). Repository operations are `suspend` functions, and weeks are observed through Kotlin coroutines `Flow`; the planner's screen state is described under [Screen state](#screen-state). kotlinx-datetime provides calendar calculations, and the current week comes from an injected `kotlin.time.Clock` and a `TimeZone` provider.

### Task repository

`app.dayflow.data.TaskRepository` is the only entry point to stored tasks. It takes IDs and drafts (`TaskDraft`), never `Task` snapshots, so a stale snapshot cannot overwrite newer fields. Input is validated with the shared `validateTaskInput` before any storage access.

| Operation | Outcomes |
| --- | --- |
| `observeWeek(weekStart)` | `Flow<List<Task>>` in display order (`TaskDisplayOrder`, D-34); emits after every committed change to that week |
| `observeUnfinishedDueThrough(date)` | `Flow<List<Task>>` of unfinished tasks with `dueDate` on or before `date`, any assigned week, ordered by due date, `createdAt`, ID |
| `prepareOccurrences(today, through)` | Idempotent generation of series occurrences (P-18); writes nothing when no series needs it; throws on storage failure |
| `observeInbox()`, `observeUnfinishedBefore(week)`, `observeCompleted()` | `Flow<List<Task>>`: tasks with no week; unfinished tasks of earlier weeks (never Inbox, never generates); completed tasks newest first |
| `moveTasks(ids, week?)` | `MoveTasksResult(moved, missing)`; one transaction, only `week_start` and `updated_at` change, null week only for non-series rows |
| `reminderCandidates()`, `observeReminderCandidates()`, `hasActiveReminderTemplate(today)` | Repository only (not in `TaskOperations`): what the Android reminder check plans from |
| `getTask(id)` | `Task` or null |
| `createTask(draft)` | `TaskCreated`, `TaskInputRejected` |
| `editTask(id, draft, scope)` (title, category, notes, week, due date and repeat together) | `TaskUpdated`, `TaskUnchanged`, `TaskInputRejected`, `TaskNotFound`. `scope` (`THIS_OCCURRENCE` by default, or `THIS_AND_FOLLOWING`) applies only to a recurring task |
| `moveTask`, `completeTask`, `reopenTask` | `TaskUpdated`, `TaskUnchanged`, `TaskNotFound` |
| `deleteTask(id, scope)` | `TaskDeleted`, `TaskNotFound`; `scope` as for edit |

`TaskUnchanged` means nothing was written. Missing tasks are never recreated. Storage exceptions propagate unchanged and are never reported as a success outcome. `createTask` also takes the draft's repeat and writes the task and, with a repeat, its series only. Each change runs with its read-back in one immediate write transaction; series operations use several statements in that transaction. The repository never reads a time zone ("today" is always passed in), and preconditions throw `IllegalArgumentException` before any write. Schema and storage rules are in the [data model](DATA_MODEL.md).

### Lists

The shared package `app.dayflow.lists` holds the models (`ItemList`, `ListSummary`, `ListItem`, `LinkedTask`, `ListDetail`, `Trip`, `TripItem`, the ID value classes, `ListKind` and `TripPhase` with stable ids), the result types, `validateListText` (D-11 counting) and `ImportCandidateOrder`. `app.dayflow.data.ListOperations` is the UI's seam, as `TaskOperations` is; `ListRepository` implements it over `ListDao` (and `TaskDao` for scheduling, linked completion and import reads) and is the only entry point to the four list tables. `TaskOperations` is unchanged. Rules match `TaskRepository`: IDs and text in, never snapshots; each write and its read-back in one immediate transaction; preconditions throw `IllegalArgumentException` before any text rejection, not-found result or write; a no-op returns `Unchanged`; storage errors propagate; no time zone is read. `observeList` re-reads the list, its items and its trip in one read transaction whenever any of the four list tables or `tasks` changes. Only `scheduleItem` (inserts one task) and `setItemChecked` on a linked item (the planner's complete and reopen statements) write `tasks`, and `TaskRepository.deleteTask` unlinks linked items through `ListDao.detachTask` in its own transaction. Rules are in the [data model](DATA_MODEL.md#lists-schema-v5).

| Operation | Outcomes |
| --- | --- |
| `observeLists()`, `observeList(id)`, `observeImportCandidates()` | `Flow` of summaries; of a `ListDetail?` (null when gone); of every task in `ImportCandidateOrder` |
| `createList`, `renameList`, `deleteList` | `ListCreated`, `ListUpdated`, `ListUnchanged`, `ListDeleted`, `ListTextRejected`, `ListNotFound` |
| `addItem`, `editItem`, `deleteItem`, `moveItem`, `setItemChecked` | `ItemAdded`, `ItemUpdated`, `ItemUnchanged`, `ItemDeleted`, `ListTextRejected`, `ItemNotFound`, `ListNotFound` |
| `scheduleItem(id, category, week)` | `ItemScheduled`, `AlreadyScheduled` (writes nothing), `ItemNotFound` |
| `addFromTasks(listId, taskIds)` | `ItemsImported(added, skippedDuplicates, missing)`, `ListNotFound` |
| `startTrip`, `setTripItemSkipped`, `addTripExtra`, `removeTripExtra`, `setTripPhase`, `setTripItemBought`, `finishTrip` | `TripStarted`, `TripAlreadyActive`, `TripUpdated`, `TripUnchanged`, `TripFinished`, `ListTextRejected`, `TripNotFound`, `TripItemNotFound`, `ListNotFound` |

`app.dayflow.lists.ui.ListsViewModel` is shared code built by `App` with `viewModel { … }`, like the planner's. Its `ListsUiState` holds the screen (Overview, Detail or Import), the overview and detail load states, the dialog states (new list, rename, delete list, item edit, delete item, finish trip), the schedule flow, the quick-add and extra text entries, the import candidates and selection, a `pending` set, one message and one open-task request. It survives rotation, not process death (D-25); a trip is restored from the database. Every write is guarded against duplicate taps and nothing is shown optimistically. A dialog's storage failure shows in the dialog; any other storage failure posts a message with Retry; a precondition failure (for example a move against a stale position) posts nothing and the screen shows the stored state again. `reset()` clears every transient state and returns to the Overview. Pure row builders (`listDetailRows`, `tripRows`, `importRows`) carry the logic that host tests cover.

The planner side adds `PlannerDestination.Lists`, `PlannerShortcut.Lists` (after History), `openLists()`, `openTaskInPlace(id)` (opens a task's editor over the current destination without navigating) and `showTaskInWeek(week, category, taskId)`. `WeekChooserSheet` and `CategoryChooserSheet` take a title (and the chooser a button text) so Lists reuses them. `App` shows both ViewModels' messages through one `SnackbarHostState`, calls `listsViewModel.reset()` whenever the destination leaves Lists, and on an `AlreadyScheduled` request calls `openTaskInPlace` only while Lists is still shown.

### Android construction

`composeApp/src/androidMain` builds the database in the app-private `databases/` directory (`dayflow.db`) with `AndroidSQLiteDriver`, the platform SQLite. That driver adds no native libraries to the APK, and Robolectric supports it, so host tests run the production database builder unchanged. A future iOS target chooses its own driver. `createDayflowStorage(context)` builds one `DayflowDatabase` and returns a `DayflowStorage(tasks, lists)`, so `TaskRepository` and `ListRepository` share it. `DayflowApplication` in `androidApp` holds one lazily created storage per process and exposes `taskRepository` and `listRepository`; the planner's first week observation at launch opens the database. `MainActivity` passes both repositories to the shared `App`. No DI framework is used. The database declares `AutoMigration(1, 2)`, `AutoMigration(2, 3)`, `AutoMigration(3, 4)` and `AutoMigration(4, 5)`, so the builder registers no migration and still has no destructive fallback.

There is no network data source, server, account, sync queue or MCP service in v1. Database operations must be atomic, and schema upgrades must preserve data rather than silently recreate the database.

### Screen state

- **ViewModel.** `app.dayflow.planner.WeeklyPlannerViewModel` is shared code built on JetBrains `lifecycle-viewmodel-compose` (D-25). `App()` obtains it with `viewModel { … }`, so the selected week, an open editor and an in-flight save survive configuration changes such as rotation. Its `androidx.lifecycle.*` imports come from that multiplatform artifact, not from an Android-only library. Process death is not covered: a fresh process opens on the current week.
- **Snapshot state.** The ViewModel exposes one immutable `WeeklyPlannerUiState` as Compose snapshot state, written synchronously on the main dispatcher, so text fields round-trip without lag or cursor jumps. The only internal Flow is the week observation: each request carries a new generation, the previous subscription is cancelled, and emissions from superseded requests are dropped.
- **`TaskOperations`.** The UI depends on `app.dayflow.data.TaskOperations` (observe week, due, Inbox, unfinished-before and completed; get; move; prepare occurrences; create, edit, complete, reopen, delete), a test seam that `TaskRepository` implements (D-26). `TaskRepository` stays the only entry point to stored tasks; there is no new storage layer. Shared tests use an in-memory fake.
- **Rows.** `plannerRows` (`PlannerRows.kt`) turns a loaded week and that week's recorded expansion choices into a list of `PlannerRow`: an optional `EmptyWeek` line, a `Header` for each of the six categories (completed and total counts from the latest emission, expanded or not) and a `TaskItem` for each task of an expanded category. The screen renders the rows in order, so `rowIndexOf(taskId)` is the task's list index. Host tests use the same function.
- **Expansion and one-shot requests.** `expansionChoices` holds manual header choices per week (`Map<WeekStart, Map<Category, Boolean>>`) for the ViewModel's lifetime (P-11); a category without a choice follows the default of D-28. A save or Show removes the destination's choice and sets `pendingReveal`. `pendingReveal` and the editor's `focusRequest` are one-shot requests, each with a unique id. The screen handles them in a `LaunchedEffect` and acknowledges by id (`acknowledgeReveal`, `acknowledgeFocusRequest`); a stale id is ignored. A reveal waits until an emission contains the task, and is also dropped when another week is selected, a newer reveal replaces it or a header is toggled.
- **Category chooser.** `isCategoryChooserOpen` is part of the UI state, so the sheet survives rotation. `CategoryChooserSheet` is a Material 3 `ModalBottomSheet` in shared code; choosing calls `startNewTask(category)`, which requires a `Category`, and `EditorFields.category` is non-null (D-27). The editor's `isWeekControlsOpen` flag is UI state and does not count as an unsaved change. Icons come from `PlannerIcons` (P-12).
- **Editor.** The task editor is a full-screen state of the same screen (`uiState.editor != null`); there is no navigation library. Saving is guarded synchronously, so repeated taps create one task. While a save is in flight, inputs are read-only and Cancel and Back do nothing, so the editor never closes with a pending write (a planner choice, separate from the discard prompt of D-23). Completion is never shown optimistically.
- **Deletion and swipes.** The editor adds `isConfirmingDelete`, `isDeleting` and `deleteFailed`, and `canDelete` is true only for an existing task. `isDeleting` is treated like `isSaving`: inputs are read-only and Cancel, Back and Save do nothing. Confirming deletes the editor's original task ID without saving; success, or a task that is already gone, closes the editor with the selected week untouched, and a failure keeps the editor and offers Retry. The list adds `deleteConfirmation` (the dialog) and `pendingDeletion`, which holds a list delete from confirmation until storage answers and, after any successful delete (list or editor), until the week emission no longer contains it (a failure releases it at once); `isTaskPending(id)` is true while a completion or delete is in flight and turns off that row's checkbox and swipes. A deleted row leaves through the normal week emission, never optimistically, and a failure sets `PlannerMessage.DeletionFailed` with Retry. `SwipeActionRow` uses `detectHorizontalDragGestures` with an `Animatable` offset: only the release position counts (40% of the width), a cancelled drag only returns to rest, it calls `requestDelete` (right to left) or `toggleCompletionBySwipe` (left to right) and always returns to rest. The return runs in the row's own coroutine scope, so the row being disabled and re-enabled while a swipe's write is pending cannot strand it off rest. Its `swipeRightIcon` argument is a checkmark for an incomplete task and `PlannerIcons.Reopen` for a completed one. `toggleCompletionBySwipe` decides from the task's latest shown state, not the row's snapshot, and goes through `changeCompletion`, the checkbox's guarded path with its `CompletionFailed` Retry. The list's `DeletionFailed` Retry is ignored while an editor is open or that task's delete is pending. While that task's completion is pending it is recorded in `deferredDeletionRetries` and offered again as a new message when the completion ends, unless storage reported the task gone or the task is being deleted (`isBeingDeleted`: in `pendingDeletion`, or an editor delete of it in flight). `DeleteConfirmationDialog` is shared by both screens.
- **Due overview and rows.** `WeeklyPlannerUiState` adds `today`, `dueOverview` (`Hidden`, `Loaded(dueToday, overdue)` or `Failed`, with its own request counter and `retryDueOverview`) and the session-only `isDueTodayExpanded` and `isOverdueExpanded`. `plannerRows()` puts the pure `dueOverviewRows` first, only when the selected week is the current week: `DueTodayHeader`, up to `DUE_TODAY_PREVIEW = 3` `DueItem`s (all of them when expanded), `DueTodayToggle(count, isExpanded)` (only with more than three due today; "Show all N" or "Show fewer"), `OverdueHeader`, `DueFailed`. `PlannerRow.showsDueLabel()` is true for `TaskItem` and Overdue `DueItem`s and false for Due today `DueItem`s. `observeDue` resets `isDueTodayExpanded` when three or fewer tasks are due today. After "Show fewer" the list brings the "Due today" heading, the three preview rows and the toggle into view together, scrolling the toggle to the top if they do not fit, and does nothing if the toggle is already fully visible. Overview keys are prefixed `due-` or `overdue-`, so a task shown twice never collides, and `rowIndexOf` still matches only `TaskItem`. Overview tasks count as shown for completion and delete locks. A `KeepAtTopEffect` in the screen keeps a list that is at its top at the top when the first row changes, so a new overview stays visible (R-10, R-13).
- **Editor additions.** `EditorFields` gains `dueDate` and `repeat`; `TaskEditorState` gains `datePicker` (`Due` or `RepeatStart`), `scopePrompt` and `deleteScope`. The pure `EditorScope.kt` decides when a save needs a scope (`saveScopeChoice`: none, both, or "This and following" only; it also asks "This and following" when a task whose own series ended is saved with a repeat and `Occurrence.chainActiveAfter` is true), which Repeat an opened task shows (`initialRepeat`) and which date the rule text uses (`repeatRuleDate`). "Saved to…" shows only when the saved week differs from the browsed week and the task is new or its week changed (F-8).
- **Date changes and generation.** The ViewModel owns a midnight timer built on the pure `durationUntilNextLocalMidnight` (`task/DayBoundary.kt`). `onDateMayHaveChanged` recomputes today and the current week, restarts the due observation and the timer, resets the expansion flags and generates occurrences. `prepare()` calls `prepareOccurrences(today, generationThrough(...))` in its own coroutine at start-up, on each week selection, on each date check and after a successful recurring save. Failures are swallowed and the next trigger retries, and the week and due observations never wait for it. The pure rules are in `task/Recurrence.kt` (`CATCH_UP_DAYS = 7`, `MAX_HORIZON_DAYS = 366`); series chains are described in the [data model](DATA_MODEL.md#task-series).
- **Platform date-change hook.** `App(tasks, backHandler, dateChangeEffect)` takes a `PlatformDateChangeEffect` slot (default no-op), like `PlatformBackHandler`. `MainActivity` calls it on lifecycle resume and from a not-exported receiver for the time-zone, time and date changes. No new dependency.
- **Picker calendar locale.** `rememberMondayFirstCalendarLocale()` is an `expect` composable in `commonMain` (`CalendarLocale.kt`) whose Android `actual` takes the configuration's primary locale and applies the pure `mondayFirstLocale(base)`, which adds the Unicode keywords `fw=mon` and `rg=gbzzzz` (replacing any existing values) on every API level and returns `base` unchanged if the locale cannot be rebuilt. API 36 honours `fw`; API 26–32 `WeekFields` ignore `fw` and read week data by region but honour `rg`. `rg` is set on every level so API 33–35, where `fw` was not measured, do not depend on it. `rg` changes only the week data. The host JDK also applies `rg` to date patterns and Android does not, so the format proof is the device test, not the host test. The shared `DueDatePickerDialog` (used for the deadline and the first repeat date) builds its `DatePickerState` with that locale, saved through a saver keyed on the locale. Material takes the first grid column from `WeekFields.of(locale)`; names, headline and date-entry pattern follow the device locale. No custom calendar. Measured on API 26, 32 and 36 and covered by the device test `MondayFirstDatePickerAcceptanceTest`; API 27–31 and 33–35 are expected to behave the same and were not run.
- **Destinations.** `PlannerDestination` (Week, Inbox, Review, History, Lists) is part of `WeeklyPlannerUiState`, so it survives rotation; a fresh process opens on Week. The editor is drawn over the current destination. The ViewModel adds Inbox and review observations, a history observation that runs only while History is shown, review selection, a week chooser (`WeekChooserState`, one guarded `moveTasks` call per confirm; "Moved N" counts only rows whose week differed in the last snapshot), reminder editing (`DatePickerPurpose.Reminder`, `ReminderError`, `ReminderNotice`) and `openTaskFromReminder(id)`. `reminderNow` comes from the ViewModel's injected clock and drives the bell. The pure helpers `plannerShortcuts`, `inboxRows`, `reviewRows`, `historyRows` and `formatReminder` carry the logic that host tests cover. `saveScopeChoice` counts a reminder change as affecting both scopes.
- **Platform slots.** `App(tasks, lists, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`. `reminderAccess` supplies a `ReminderAccessController` (notification access Allowed, Denied or NotRequested; whether exact timing is allowed; actions to request notifications and open the two settings pages). `rememberIs24HourFormat()` is an `expect` composable (`TimeFormat.kt`) that only the time picker uses.
- **Back.** System Back reaches shared code through the `PlatformBackHandler` composable slot of `App()`; `MainActivity` supplies `androidx.activity.compose.BackHandler`.
- **Android wiring.** `MainActivity` takes both repositories from `DayflowApplication` and calls `App(tasks, lists, backHandler, dateChangeEffect)`; it also installs the native splash, sets light status-bar icons for the plum header, and passes the reminder access controller and open-task request to `App`. The manifest sets `adjustResize`; `Theme.Dayflow.Starting` is the launch theme and `Theme.Dayflow` (with a dark variant) follows it.

### Reminder runtime (Android)

Pure rules live in shared code (`task/Reminder.kt`): wall-clock resolution with the DST rules, the series template and its window, `ReconcileReason` and `planReminders`, which returns the alarms to schedule, the missed reminders to deliver, the tasks to cancel and the passed reminders still `pending` (their alarm is left alone). Everything that touches the platform is in `composeApp/src/androidMain/.../reminder` and `androidApp`, so Robolectric can test it.

| Piece | Role |
| --- | --- |
| `ReminderReconciler` | One mutex. `reconcile(reason)` generates occurrences through today + 14 days for series with a reminder template only, plans, cancels and sets alarms, replaces the scheduled record (a passed reminder that may still fire stays in it, alarm untouched, until delivered, cancelled or more than 24 hours late), delivers missed reminders for Boot, TimeZoneChanged and TimeChanged only (a passed reminder posts only for an unfinished task not reopened after the reminder time, `Task.reopenedAt`; edits and moves do not suppress it), cancels notifications of finished or deleted tasks and of tasks whose reminder value changed (other tasks' notifications are left alone; this runs after missed reminders are posted, against a fresh read of the delivered record), and sets or cancels the daily wake. `deliverFromAlarm(id, value)` checks, posts, marks delivered and reconciles under the same mutex. |
| `ScheduledReminderStore` | SharedPreferences maps of scheduled and delivered values, written with `commit()`. |
| `ReminderAlarms` | One immutable `PendingIntent` per task (`dayflow-reminder://task/{id}`) and one for the daily wake (`dayflow-reminder://daily`); `setExactAndAllowWhileIdle` when allowed, otherwise `setAndAllowWhileIdle` (also the fallback on `SecurityException`). |
| `ReminderAlarmReceiver` | Not exported. Alarm and daily-wake actions run in `goAsync`. |
| `ReminderRescheduleReceiver` | Exported only for system broadcasts: boot, package replaced, time zone, time, exact-alarm permission change. It only starts a check. |
| `ReminderNotifications` | "Reminders" channel (high importance), post and cancel by task tag, and the list of showing notifications. |
| `ReminderHost` | Interface implemented by `DayflowApplication`; gives the receivers the process-wide reconciler. |
| `DayflowApplication` | Observes the reminder candidates in a background scope, debounced 300 ms, retrying after an error: the first emission runs AppStart, later ones DataChanged. Also builds the notification's explicit intent. |
| `MainActivity` | Owns the splash install, the permission launcher, the settings intents, reading notification and exact-alarm state into the access controller (refreshed on every resume, with a Resume check) and the open-task request. It parses the intent only for a fresh launch not from Recents and in `onNewIntent` (`openTaskIdFrom`), and keeps the request in saved state until `App` reports it handled. `App` and the ViewModel own what the request does (week or Inbox, discard prompt, "no longer exists") and when to ask for notifications (once, when a reminder time is confirmed). |

Dependencies: `androidx.core:core-splashscreen` 1.2.0 in `androidApp` only (`installSplashScreen()` before `super.onCreate`, `Theme.Dayflow.Starting`, `postSplashScreenTheme` `Theme.Dayflow`). Permissions: `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`; no `INTERNET`. Doze and phone-maker battery restrictions are untested.

## Source layout

AGP 9 does not allow the Kotlin Multiplatform plugin and the Android application plugin in the same module. The Android entry point therefore lives in its own module.

```text
apps/mobile/
  composeApp/          # KMP library (com.android.kotlin.multiplatform.library)
    schemas/           # Exported Room schema JSON, committed
    src/
      commonMain/      # Shared UI, models, validation, week math, repository, Room entity/DAO/database
                       #   app/dayflow/planner: weekly screen, row model, category sheet, task editor, swipe row, delete dialog,
                       #   ViewModel, icons, labels and texts
                       #   app/dayflow/task: categories, weeks, task model, validation, ordering, recurrence and day-boundary rules
                       #   app/dayflow/theme: DayflowTheme (Material colour scheme plus header roles via LocalDayflowColors, named text styles)
                       #   app/dayflow/lists: list, item and trip models, results and validation; lists/ui: ListsViewModel, screens, row builders and texts
      commonTest/      # Shared behavior tests (compiled as Android host tests)
      androidMain/     # Android database factory (driver, app-private file), createDayflowStorage, createTaskRepository, the reminder runtime and TimeFormat.android
      androidHostTest/ # Robolectric tests against real Room/SQLite, the reminder receivers and reconciler, and the worked-example integration test; robolectric.properties pins SDK 36
      androidDeviceTest/ # Test-only instrumented acceptance tests (test host activity, FakeTaskOperations); compiled by build, run manually
  androidApp/          # Android application: DayflowApplication, MainActivity, manifest, app resources
    src/main/
docs/
```

Add iOS source sets and an iOS host when they can be built and tested. Keep Android SDK imports out of shared code now. With Android as the only target, the compiler does not reject `android.*` references in `commonMain`. The `checkSharedSources` build task fills that gap: it fails `composeApp` compilation when a non-Android source set references `android.*` or `dalvik.*`. It does not catch other platform-only APIs, such as `java.*` or Android-only `androidx` libraries, so review still applies. A shared architecture alone is not proof of iOS compatibility.

## Later connected architecture

```text
Android local store <--> Sync / REST API <--> NestJS services <--> PostgreSQL
React web client ----------> REST API -----------^
AI clients ----------------> MCP tools ----------^
```

Use a modular NestJS backend rather than microservices. REST and MCP operations must use the same application rules and authorization. PostgreSQL holds server-side data; mobile retains local storage for offline operation.

Before v4 implementation, specify account ownership, initial data migration, change tracking, retries, deletion propagation, idempotency and conflict resolution. Local UUIDs and timestamps help prepare for this work but do not constitute a sync protocol.

Add `apps/backend`, `apps/web`, `apps/mcp` and shared TypeScript API contracts when their releases begin. React remains the web direction. Do not implement speculative APIs or duplicate Kotlin models in TypeScript during v1.

## Worca

Worca is an optional development orchestration experiment. Begin with a bounded task and inspect its changes and validation results. Its supported integration mechanism has not been verified here. Dayflow must build and run independently of Worca, and no Worca SDK or runtime belongs in the v1 app.

## Claude development workflow

The current development workflow uses repository-local agents and skills under `.claude/`, small Node helpers under `tools/workflow/`, and audited task records under `docs/tasks/`. These are development tools only; they introduce no mobile runtime dependency. See [CLAUDE_WORKFLOW.md](CLAUDE_WORKFLOW.md) for role boundaries, fresh sessions and verification gates.
