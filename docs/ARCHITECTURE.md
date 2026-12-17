# Architecture

[TalkBack walkthrough passed on 2026-12-11](ANDROID_UI_VERIFICATION.md#talkback-walkthrough). Earlier test reports describe coverage at the time of each run.

Status: the Android build foundation, the shared task model, the local task repository with Room/SQLite storage and the first weekly planner UI (week navigation, collapsible category groups with counts, category-first creation, task editor, completion) are implemented, as are task deletion (editor button, swipe-to-delete) and swipe-to-toggle completion (updated 2026-12-04). The planner flows changed by the 2026-12-03 refinements were exercised on an Android 16 emulator; the deletion and swipe flows, including the later left-to-right completion toggle, were exercised on an Android 16 emulator on 2026-12-04; a full acceptance-criteria walkthrough is still pending. Milestone v1.1 (compact header, deadlines, due overview, daily/weekly recurrence, schema v2, date-change hook) is implemented; the final host run passed (598 tests) and emulator acceptance on 2026-12-05 is recorded in the task audit, with spoken TalkBack not checked. The prompt 002 changes (recurrence repair, collapsible Due today overview, Monday-first date picker) are implemented, with 636 host tests passing and emulator evidence recorded in the task audit (`evidence/011-p002-emulator.md`); CI is recorded on the pull request. Milestone v1.1 is now complete in code: Inbox, review, history, one local reminder per task (schema v3, `AutoMigration(2, 3)`; schema v4 and `AutoMigration(3, 4)` since follow-up F001), the launcher icon and the native splash. The final host run passed (958 tests across 63 suites, lint without errors; [2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md](https://github.com/mmihaylov94/dayflow/blob/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md)) and the device route on Android 8.0 and 16 emulators is in [2026-12-06-trial-readiness/evidence](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-trial-readiness/evidence); time-zone, DST and notification-denial behaviour is host-tested only. Lists (standalone lists and checklists; schema v5, `AutoMigration(4, 5)`) are implemented as an owner-approved pre-trial addition (D-42 to D-48); in v6 the Shopping kind became Checklist templates and trips were removed (D-51). Their verification is recorded in the task audit [2026-12-06-lists-checklists](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-lists-checklists). Navigation (bottom bar and Profile menu), per-task checklists, week-bounded deadlines and compact rows (schema v6, `AutoMigration(5, 6)`, D-49 to D-58) are implemented; device verification: see the task audit [2026-12-06-navigation-task-checklists](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-navigation-task-checklists). The verified toolchain versions are listed in the README.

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
| `observeWeek(weekStart)` | `Flow<List<Task>>` in display order (`TaskDisplayOrder`: category order, unfinished before completed, then `TaskPlanOrder`, D-76, D-82); emits after every committed change to that week |
| `observeUnfinishedDueThrough(date)` | `Flow<List<Task>>` of unfinished tasks with `dueDate` on or before `date`, any assigned week, ordered by `TaskPlanOrder` (planned day, priority, time, occurrence date, ID; `TaskDueOrder` remains as an alias, D-82). The Backlog order `TaskInboxOrder` is unfinished before completed, then `TaskPlanOrder` |
| `prepareOccurrences(today, through)` | Idempotent generation of series occurrences (P-18); writes nothing when no series needs it; throws on storage failure |
| `observeInbox()`, `observeUnfinishedBefore(week)`, `observeCompleted()` | `Flow<List<Task>>`: tasks with no week; unfinished tasks of earlier weeks (never Inbox, never generates); completed tasks newest first |
| `moveTasks(ids, week?, deadlines)` | Sealed `MoveTasksResult`: `TasksMoved(moved, missing)`, or `DeadlineConflicts(conflicts, missing)`, which writes nothing; one transaction; `week_start`, `updated_at` and, for a resolved deadline, `due_date` and `reminder_at` change; null week only for non-series rows |
| `reminderCandidates()`, `observeReminderCandidates()`, `hasActiveReminderTemplate(today)` | Repository only (not in `TaskOperations`): what the Android reminder check plans from |
| `getTask(id)` | `Task` or null |
| `createTask(draft, today, id)` | `TaskCreated`, `TaskInputRejected` |
| `editTask(id, draft, scope, today)` (title, category, notes, week, due date and repeat together) | `TaskUpdated`, `TaskUnchanged`, `TaskInputRejected`, `TaskNotFound`. `scope` (`THIS_OCCURRENCE` by default, or `THIS_AND_FOLLOWING`) applies only to a recurring task |
| `completeTask(id, choice = null)`, `reopenTask` | `TaskUpdated`, `TaskUnchanged`, `TaskNotFound`, and for `completeTask` `TaskNeedsSubtaskChoice(task, open, total)` when `choice` is null and open items exist (nothing is written). `OpenSubtaskChoice` is `COMPLETE_ALL` or `KEEP_OPEN` (D-91, D-96). There is no `moveTask` |
| `observeTaskChecklist(id)`, `observeChecklistTemplates()` | `Flow`s of a task's checklist (null when the task is gone) and of every Checklist template |
| `setChecklistItemChecked(id, checked)` | `ChecklistItemUpdated`, `ChecklistItemUnchanged`, `ChecklistItemNotFound` |
| `cloneChecklistItem(id, newId)`, `deleteChecklistItem(id)`, `restoreChecklistItem(deleted)` | `ChecklistItemUpdated`, `ChecklistItemUnchanged`, `ChecklistItemNotFound`; delete returns `ChecklistItemDeleted(task, DeletedSubtask)`. Each is one write transaction, renumbers positions and never completes or reopens the task |
| `convertSubtaskToTask(source, draft, today, id)` | `SubtaskConverted(task, sourceRemoved)`, `ConversionAlreadySaved(task)`, `TaskInputRejected`; creates the task and deletes the source item in one write transaction (D-94) |
| `deleteTask(id, scope)` | `TaskDeleted`, `TaskNotFound`; `scope` as for edit |

`TaskUnchanged` means nothing was written. Missing tasks are never recreated. Storage exceptions propagate unchanged and are never reported as a success outcome. `createTask` also takes the draft's repeat and writes the task, its checklist items and, with a repeat, its series and series items, in one transaction. Each change runs with its read-back in one immediate write transaction; series operations use several statements in that transaction. The repository never reads a time zone ("today" is always passed in), and preconditions throw `IllegalArgumentException` before any write. Schema and storage rules are in the [data model](DATA_MODEL.md).

The write boundary also runs the pure `validateTaskDraft` (`task/DeadlineRule.kt`: checklist titles and the week-bounded deadline rule, with grandfathering). `TaskCompletionWriter` (`data/`, internal) is the one complete and reopen writer, used by `TaskRepository` and by `ListRepository.setItemChecked` for linked items, so a checklist task's items follow every completion path. The pure planners `planCompletion`, `planTick` and `planReopen` (`task/TaskChecklist.kt`) are shared with the test fakes. Since D-91 `TaskCompletionWriter.complete(taskId, now, choice)` takes a required `OpenSubtaskChoice`: `completeTask` and `ListRepository.setItemChecked` return the "needs a choice" result before any write when open items exist and no choice was given, and pass the chosen one otherwise; the last-tick path passes `COMPLETE_ALL`, which then changes nothing. `planCompletion(items, now, choice)`, `openSubtaskCount` and `moveSubtask` are pure helpers in `task/TaskChecklist.kt`.

**Conversion (D-94).** `createTask` and `convertSubtaskToTask` share two private helpers. `prepareNewTask` runs the draft preconditions, the template window, series planning and validation before any transaction. `insertNewTask` inserts the series, the task, its items and a Daily or Choose-days first week inside the caller's write transaction and opens none itself, so `writeTransaction` is never nested. `convertSubtaskToTask` opens one transaction that returns `ConversionAlreadySaved` when the pre-generated task ID already exists, otherwise inserts the task, deletes the source item only if it still belongs to the parent (`ConversionSource.parentTaskId`), renumbers the parent's positions and writes no completion. Any throw rolls everything back.

### Lists

The shared package `app.dayflow.lists` holds the models (`ItemList`, `ListSummary`, `ListItem`, `LinkedTask`, `ListDetail`, `ChecklistTemplate`, the ID value classes and `ListKind` (`list` or `checklist`; a stored `shopping` reads as `checklist`)), the result types, `validateListText` (D-11 counting) and `ImportCandidateOrder`. `app.dayflow.data.ListOperations` is the UI's seam, as `TaskOperations` is; `ListRepository` implements it over `ListDao` (and `TaskDao` for scheduling, linked completion and import reads; tasks are read through the shared `TaskDao.toTasksWithEnds` and `findTaskWithEnd` in `data/TaskReads.kt`, so their series ends match `TaskRepository`, and import candidates are re-read in one read transaction) and is the only entry point to the list tables `lists` and `list_items`. The trip tables stay in the schema with their v5 rows and are not read or written. Lists add no `TaskOperations` method. Rules match `TaskRepository`: IDs and text in, never snapshots; each write and its read-back in one immediate transaction; preconditions throw `IllegalArgumentException` before any text rejection, not-found result or write; a no-op returns `Unchanged`; storage errors propagate; no time zone is read. `observeList` re-reads the list and its items in one read transaction whenever a list table or `tasks` changes. Only `scheduleItem` (inserts one task) and `setItemChecked` on a linked item (through `TaskCompletionWriter`, the planner's complete and reopen path) write `tasks`, and `TaskRepository.deleteTask` unlinks linked items through `ListDao.detachTask` in its own transaction. Rules are in the [data model](DATA_MODEL.md#lists-schema-v5).

| Operation | Outcomes |
| --- | --- |
| `observeLists()`, `observeList(id)`, `observeImportCandidates()` | `Flow` of summaries; of a `ListDetail?` (null when gone); of every task in `ImportCandidateOrder` |
| `createList`, `renameList`, `deleteList` | `ListCreated`, `ListUpdated`, `ListUnchanged`, `ListDeleted`, `ListTextRejected`, `ListNotFound` |
| `addItem`, `editItem`, `deleteItem`, `moveItem`, `setItemChecked(id, checked, choice = null)` | `ItemAdded`, `ItemUpdated`, `ItemUnchanged`, `ItemDeleted`, `ListTextRejected`, `ItemNotFound`, `ListNotFound`, and for `setItemChecked` `ItemNeedsSubtaskChoice(item, taskId, open, total)` |
| `scheduleItem(id, category, week)` | `ItemScheduled`, `AlreadyScheduled` (writes nothing), `ItemNotFound` |
| `addFromTasks(listId, taskIds)` | `ItemsImported(added, skippedAlreadyOnList, skippedRepeatedInSelection, missing)`, `ListNotFound` |

`app.dayflow.lists.ui.ListsViewModel` is shared code built by `App` with `viewModel { … }`, like the planner's. Its `ListsUiState` holds the screen (Overview, Detail or Import), the overview and detail load states, the dialog states (new list, rename, delete list, item edit, delete item), the schedule flow, the quick-add text entry, the import candidates and selection, a `pending` set, one message and one open-task request. It survives rotation, not process death (D-25). Every write is guarded against duplicate taps and nothing is shown optimistically. A dialog's storage failure shows in the dialog; any other storage failure posts a message with Retry; a precondition failure (for example a move against a stale position) posts nothing and the screen shows the stored state again. `reset()` clears every transient state and returns to the Overview. Pure row builders (`listDetailRows`, `importRows`) carry the logic that host tests cover.

The planner side adds `PlannerDestination.Lists`, `openLists()`, `openTaskInPlace(id)` (opens a task's editor over the current destination without navigating) and `showTaskInWeek(week, category, taskId)`. `WeekChooserSheet` and `CategoryChooserSheet` take a title (and the chooser a button text) so Lists reuses them. `App` shows both ViewModels' messages through one `SnackbarHostState`, calls `listsViewModel.reset()` whenever the destination leaves Lists, and on an `AlreadyScheduled` request calls `openTaskInPlace` only while Lists is still shown.

### Goals (V2 section 4, D-109 to D-114, schema v13; full-screen editor D-155)

The shared package `app.dayflow.goals` holds `Goal`, `GoalId`, `GoalKind`, `GoalAmount` (whole hundredths), `GoalProgress` (capped fill, actual totals), `GoalSummary`, `GoalDetail`, the pure `validateGoalDraft` and the write and link results. `GoalRepository` (`data/`) is the only entry point to goal rows and links, behind `GoalOperations`; it shares the database with `TaskRepository`, which saves the editor's goal choice with the task (`TaskDraft.goalId`, written to that row only and only while the goal exists). Linking from Goals reuses V2 section 3's search (D-113): `App` builds a second `TaskSearchViewModel` (keyed `goal-link-search`, on the same search, category and preference operations) that never feeds the Search screen, and `GoalLinkSheet` draws it through `GoalLinkSearchActions`; a row tap calls `GoalsViewModel.requestLink`, which links at once, does nothing for a task already on this goal, or asks the Move confirmation for a task on another goal. A "This and following" split or a restart in `TaskRepository` reads the goal links of the unfinished rows it deletes and gives them to the rows it regenerates on the same dates (`goalCarry`, D-114). `app.dayflow.goals.ui.GoalsViewModel` is built by `App` like the Lists one (creating the Goals view models lazily is deferred to a performance review after V2 Task 5, owner decision 2026-12-14; not implemented) and reset when the destination leaves `PlannerDestination.Goals`; the planner only records the destination (`openGoals()`), observes goal choices for the editor's Goal row when given a `GoalOperations`, and keeps `EditorFields.goalId` in the editor draft (`editor_draft.goal_id`). Since D-155, New goal and Edit goal are a full-screen destination of the Goals screens (not a dialog) built on the shared editor chrome in `planner/EditorChrome.kt` (`CompactTopBar` with an optional trailing action, `EditorActions`, `TopBarDeleteAction`), the same chrome the task editor uses for its top-bar Delete task. While a form is open, `GoalsDestination` shows the private `GoalEditorScreen` (test tag `goals-editor`, titled "Create goal" or "Edit goal", with `TopBarDeleteAction("Delete goal")` only on Edit goal) instead of the list or details; the discard question, the delete confirmation and the link sheet stay modal on top. `EditorActions` has an additive `saveModifier` so focus can move to Save after a failed save. `GoalsViewModel.requestDelete()` asks about the form's saved goal id and shows the saved name (the open details' stored name, else the name the form opened with); it is ignored for Create goal, while saving, while the discard question shows, while a delete runs or while the confirmation shows. On success (first try or snackbar Retry) it clears the delete state, the confirmation and the form, closes the details of that goal, posts "Goal deleted." and moves focus to New goal; on failure only the confirmation closes, the form keeps its edits and the snackbar offers Retry. While the confirmation shows or a delete runs, closing and saving the form are ignored, so a discard question never stacks on a delete. System Back (`GoalsViewModel.back()`) closes, in order: the link sheet, the delete confirmation, the discard question, the form, the details. The details list's scroll state is held in `GoalsDestination` per open goal, so it survives the editor.

### Android construction

`composeApp/src/androidMain` builds the database in the app-private `databases/` directory (`dayflow.db`) with `AndroidSQLiteDriver`, the platform SQLite. That driver adds no native libraries to the APK, and Robolectric supports it, so host tests run the production database builder unchanged. A future iOS target chooses its own driver. `createDayflowStorage(context)` builds one `DayflowDatabase` and returns a `DayflowStorage(tasks, lists, drafts, backup)`, so `TaskRepository`, `ListRepository`, `RoomEditorDraftStore` and `RoomBackupStore` share one database. `DayflowApplication` in `androidApp` holds one lazily created storage per process and exposes `taskRepository`, `listRepository` and `editorDraftStore`; the planner's first week observation at launch opens the database. `MainActivity` passes both repositories to the shared `App`. No DI framework is used. The database declares `AutoMigration(1, 2)`, `AutoMigration(2, 3)`, `AutoMigration(3, 4)`, `AutoMigration(4, 5)`, `AutoMigration(5, 6, spec = Migration5To6Spec::class)` (the spec relabels the `shopping` list kind) and `AutoMigration(6, 7, spec = Migration6To7Spec::class)` (the spec sets `due_offset_days = 0` on existing series) and `AutoMigration(7, 8)` (adds `editor_draft.checklist_pending`) and `AutoMigration(8, 9)`, `AutoMigration(9, 10)` and `AutoMigration(10, 11)` (adds `editor_draft.convert_item_id` and `convert_task_id`) and `AutoMigration(11, 12, spec = Migration11To12Spec::class)` (categories, preferences, search keys and seeding), `AutoMigration(12, 13)` (goals) and `AutoMigration(13, 14)` (adds `categories.color`), so the builder registers no migration and still has no destructive fallback.

There is no network data source, server, account, sync queue or MCP service in v1 and v2 (v3 plans them, see [Connected architecture](#connected-architecture-v3-planned)). Database operations must be atomic, and schema upgrades must preserve data rather than silently recreate the database.

### Screen state

- **ViewModel.** `app.dayflow.planner.WeeklyPlannerViewModel` is shared code built on JetBrains `lifecycle-viewmodel-compose` (D-25). `App()` obtains it with `viewModel { … }`, so the selected week, an open editor and an in-flight save survive configuration changes such as rotation. Its `androidx.lifecycle.*` imports come from that multiplatform artifact, not from an Android-only library. Process death is not covered for screen state: a fresh process opens on the current week. The one exception is an open editor, restored from the stored draft (see Editor draft below).
- **Snapshot state.** The ViewModel exposes one immutable `WeeklyPlannerUiState` as Compose snapshot state, written synchronously on the main dispatcher, so text fields round-trip without lag or cursor jumps. The only internal Flow is the week observation: each request carries a new generation, the previous subscription is cancelled, and emissions from superseded requests are dropped.
- **`TaskOperations`.** The UI depends on `app.dayflow.data.TaskOperations` (observe week, due, Inbox, unfinished-before and completed; get; move; prepare occurrences; create, edit, complete, reopen, delete; observe a task checklist and the Checklist templates; tick a checklist item), a test seam that `TaskRepository` implements (D-26). `TaskRepository` stays the only entry point to stored tasks; there is no new storage layer. Shared tests use an in-memory fake.
- **Rows.** `plannerRows` (`PlannerRows.kt`) turns a loaded week, the stored collapsed-category set and the Show completed preference into a list of `PlannerRow`: an optional `EmptyWeek` line, a `Header` for each catalog category, plus a trailing "Unknown category" group only when non-empty (completed and total counts from the latest emission, expanded unless collapsed; the Unknown group is always expanded and not a toggle) and a `TaskItem` for each task of an expanded category (completed tasks only while Show completed is on). Until the catalog's first emission the week stays Loading, and the Backlog, Review and History show their loading body, so no row reads "Unknown category" on a cold start. The screen renders the rows in order, so `rowIndexOf(taskId)` is the task's list index. Host tests use the same function.
- **Expansion and one-shot requests.** `expansionChoices` holds manual header choices per week (`Map<WeekStart, Map<Category, Boolean>>`) for the ViewModel's lifetime (P-11); a category without a choice follows the default of D-28. A save or Show removes the destination's choice and sets `pendingReveal`. `pendingReveal` and the editor's `focusRequest` are one-shot requests, each with a unique id. The screen handles them in a `LaunchedEffect` and acknowledges by id (`acknowledgeReveal`, `acknowledgeFocusRequest`); a stale id is ignored. A reveal waits until an emission contains the task, and is also dropped when another week is selected, a newer reveal replaces it or a header is toggled.
- **Category chooser.** `isCategoryChooserOpen` is part of the UI state, so the sheet survives rotation. `CategoryChooserSheet` is a Material 3 `ModalBottomSheet` in shared code; choosing calls `startNewTask(category)`, which requires a `Category`, and `EditorFields.category` is non-null (D-27). The editor's `isWeekControlsOpen` flag is UI state and does not count as an unsaved change. Icons come from `PlannerIcons` (P-12).
- **Editor.** The task editor is a full-screen state of the same screen (`uiState.editor != null`); there is no navigation library. Saving is guarded synchronously, so repeated taps create one task. While a save is in flight, inputs are read-only and Cancel and Back do nothing, so the editor never closes with a pending write (a planner choice, separate from the discard prompt of D-23). Completion is never shown optimistically.
- **Deletion and swipes.** The editor adds `isConfirmingDelete`, `isDeleting` and `deleteFailed`, and `canDelete` is true only for an existing task. `isDeleting` is treated like `isSaving`: inputs are read-only and Cancel, Back and Save do nothing. Confirming deletes the editor's original task ID without saving; success, or a task that is already gone, closes the editor with the selected week untouched, and a failure keeps the editor and offers Retry. The list adds `deleteConfirmation` (the dialog) and `pendingDeletion`, which holds a list delete from confirmation until storage answers and, after any successful delete (list or editor), until the week emission no longer contains it (a failure releases it at once); `isTaskPending(id)` is true while a completion or delete is in flight and turns off that row's checkbox and swipes. A deleted row leaves through the normal week emission, never optimistically, and a failure sets `PlannerMessage.DeletionFailed` with Retry. `SwipeActionRow` uses `detectHorizontalDragGestures` with an `Animatable` offset: only the release position counts (40% of the width), a cancelled drag only returns to rest, it calls `requestDelete` (right to left) or `toggleCompletionBySwipe` (left to right) and always returns to rest. The return runs in the row's own coroutine scope, so the row being disabled and re-enabled while a swipe's write is pending cannot strand it off rest. Its `swipeRightIcon` argument is a checkmark for an incomplete task and `PlannerIcons.Reopen` for a completed one. `toggleCompletionBySwipe` decides from the task's latest shown state, not the row's snapshot, and goes through `changeCompletion`, the checkbox's guarded path with its `CompletionFailed` Retry. The list's `DeletionFailed` Retry is ignored while an editor is open or that task's delete is pending. While that task's completion is pending it is recorded in `deferredDeletionRetries` and offered again as a new message when the completion ends, unless storage reported the task gone or the task is being deleted (`isBeingDeleted`: in `pendingDeletion`, or an editor delete of it in flight). `DeleteConfirmationDialog` is shared by both screens.
- **Due overview and rows.** `WeeklyPlannerUiState` adds `today`, `dueOverview` (`Hidden`, `Loaded(dueToday, overdue)` or `Failed`, with its own request counter and `retryDueOverview`) and the session-only `isDueTodayExpanded` and `isOverdueExpanded`. `plannerRows()` puts the pure `dueOverviewRows` first, only when the selected week is the current week: `DueTodayHeader`, up to `DUE_TODAY_PREVIEW = 3` `DueItem`s (all of them when expanded), `DueTodayToggle(count, isExpanded)` (only with more than three due today; "Show all N" or "Show fewer"), `OverdueHeader`, `DueFailed`. `PlannerRow.showsDueLabel()` is true for `TaskItem` and Overdue `DueItem`s and false for Due today `DueItem`s. `observeDue` resets `isDueTodayExpanded` when three or fewer tasks are due today. After "Show fewer" the list brings the "Due today" heading, the three preview rows and the toggle into view together, scrolling the toggle to the top if they do not fit, and does nothing if the toggle is already fully visible. Overview keys are prefixed `due-` or `overdue-`, so a task shown twice never collides, and `rowIndexOf` still matches only `TaskItem`. Overview tasks count as shown for completion and delete locks. A `KeepAtTopEffect` in the screen keeps a list that is at its top at the top when the first row changes, so a new overview stays visible (R-10, R-13). Since V2 section 2 (D-97) `WeeklyPlannerUiState.isDueTodayCollapsed` (session-only, not reset by a date change, never stored) makes `dueOverviewRows` emit only `DueTodayHeader(count, isCollapsed)`; `toggleDueTodayCollapsed()` flips it. Overview rows are drawn like category rows (`SwipeActionRow`, the task menu, the completion dialog) and share pending state by task ID.
- **Editor additions.** `EditorFields` gains `dueDate` and `repeat`; `TaskEditorState` gains `datePicker` (`Due` or `RepeatStart`), `scopePrompt` and `deleteScope`. The pure `EditorScope.kt` decides when a save needs a scope (`saveScopeChoice`: none, both, or "This and following" only; it also asks "This and following" when a task whose own series ended is saved with a repeat and `Occurrence.chainActiveAfter` is true), which Repeat an opened task shows (`initialRepeat`) and which date the rule text uses (`repeatRuleDate`). "Saved to…" shows only when the saved week differs from the browsed week and the task is new or its week changed (F-8).
- **Date changes and generation.** The ViewModel owns a midnight timer built on the pure `durationUntilNextLocalMidnight` (`task/DayBoundary.kt`). `onDateMayHaveChanged` recomputes today and the current week, restarts the due observation and the timer, resets the expansion flags and generates occurrences. `prepare()` calls `prepareOccurrences(today, generationThrough(...))` in its own coroutine at start-up, on each week selection, on each date check and after a successful recurring save. Failures are swallowed and the next trigger retries, and the week and due observations never wait for it. The pure rules are in `task/Recurrence.kt` (`CATCH_UP_DAYS = 7`, `MAX_HORIZON_DAYS = 366`); series chains are described in the [data model](DATA_MODEL.md#task-series).
- **Platform date-change hook.** `App(tasks, backHandler, dateChangeEffect)` takes a `PlatformDateChangeEffect` slot (default no-op), like `PlatformBackHandler`. `MainActivity` calls it on lifecycle resume and from a not-exported receiver for the time-zone, time and date changes. No new dependency.
- **Date calendar (D-71).** `DueDatePickerDialog` (`DateCalendar.kt`) keeps Material3's `DatePickerDialog` only as a dialog container; its content is the Dayflow `DateCalendar`. The pure helpers `browsableMonths`, `canStepMonth`, `stepMonth`, `calendarMonthCells` (always Monday-first) and `isSelectableDay` decide the bounds and the grid, and arrows and swipes share `canStepMonth`. Headings come from `rememberWeekdayNames().short`, the month title from `WeekRangeFormat.monthTitle`, day names from `TaskDateFormat.fullDate` and day digits from `TaskDateFormat.dayOfMonth` (a default method; the Android ICU implementation uses the locale's digits). The selected date and month are `rememberSaveable` ISO strings and are never part of the draft. `CalendarLocale.kt`, its Android `actual` and `datePickerMillis` are removed. The device test is `DateCalendarAcceptanceTest`.
- **Destinations.** `PlannerDestination` (Week, Inbox, Review, History, Lists) is part of `WeeklyPlannerUiState`, so it survives rotation; a fresh process opens on Week. The editor is drawn over the current destination. The ViewModel adds Inbox and review observations, a history observation that runs only while History is shown, review selection, a week chooser (`WeekChooserState`, one guarded `moveTasks` call per confirm; "Moved N" counts only rows whose week differed in the last snapshot), reminder editing (`DatePickerPurpose.Reminder`, `ReminderError`, `ReminderNotice`) and `openTaskFromReminder(id)`. `reminderNow` comes from the ViewModel's injected clock and drives the bell. The pure helpers `inboxRows`, `reviewRows`, `historyRows` and `formatReminder` carry the logic that host tests cover. `saveScopeChoice` counts a reminder change as affecting both scopes.
- **Navigation (D-49, D-60 to D-61).** `PlannerTab` (Week, Inbox, Profile) and `PlannerDestination` (Week, Inbox, Profile, Review, History, Lists) are in `WeeklyPlannerUiState` with `listTab` (the tab Back from Profile returns to) and `weekPicker` (`WeekPickerPurpose.Browse`); the tab is not kept across process death (D-25). `selectTab` never changes `selectedWeek`, except that the active Weekly tab on another week returns to the current week (D-70). `navigateBack` closes the picker first, then returns Review, History and Lists to Profile, Profile to the last tab and Inbox to Weekly; it is ignored while an editor is open. `PlannerBottomBar`, `ProfileScreen` and `WeekPickerDialog` (a bottom sheet; the editor reuses it with "Use week" and Move to Inbox) are shared Compose. The Profile menu and `ProfileMenuButton` are removed. A row tap opens `TaskDetailScreen` (D-64), drawn over the destination like the editor. `onMessageAction(Show)` is ignored while an editor is open (D-58).
- **Checklist editor and conflicts (D-52 to D-55).** `EditorFields` carries `contentMode`, `subtasks` (`ChecklistDraftItem` rows with one trailing empty row, emitted from one keyed loop so appending a row keeps the typing field's state) and the chosen `weekdays`. Ticks are made on `TaskDetailScreen` through `setChecklistItemChecked`, and `TemplatePickerSheet` copies template items into rows on create only (D-65). `ContentRemovalPrompt` drives the U-2 dialog. `ChecklistEditorSection` and `ContentModeChoice` render the Notes slot. `MoveChooser` and `MoveConflictDialog` run the single and bulk conflict flows over `moveTasks`; `sameWeekdayIn` and `boundedPickerStart` are pure helpers. `compactDueLabel` and `compactDetail` build the compact rows; weekday names come from the `WeekdayNames` expect/actual.
- **Platform slots.** `App(tasks, lists, drafts, backHandler, dateChangeEffect, stopEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`; `stopEffect` is a `PlatformStopEffect` slot (see Editor draft). `reminderAccess` supplies a `ReminderAccessController` (notification access Allowed, Denied or NotRequested; whether exact timing is allowed; actions to request notifications and open the two settings pages). `rememberIs24HourFormat()` is an `expect` composable (`TimeFormat.kt`) that only the time picker uses.
- **Week ranges (D-62).** `WeekRangeFormat` (`planner/WeekRangeFormat.kt`: `format`, `formatForDisplay`, `describe`, `monthTitle`) is an interface. `LocalWeekRangeFormat` (`WeekRangeText.kt`) has no default, so a screen composed without it fails loudly, and `rememberWeekRangeFormat()` is an `expect` composable with an Android `actual` (`WeekRangeFormat.android.kt`) on `android.icu.text.DateIntervalFormat` ("yMMMd" for display, "yMMMMd" spoken, "yMMMM" for the month title). It is rebuilt when the locale changes, runs in GMT so no date shifts, and locks each ICU call. `App` provides it once and the snackbar text uses the same instance; non-composable text functions take it as a required parameter. Pure text helpers in `WeekRangeText.kt` join the dash for same-month ranges (Q3), speak it as "to", and allow a line break only after it (the display form adds a zero-width break, U+200B, after a same-month dash; the plain and spoken forms are unchanged). The English formatter is a test double in `commonTest/.../testing/`. `isoWeekNumber` (`task/WeekStart.kt`) serves the picker.
- **Task dates (D-69).** `TaskDateFormat` (`planner/TaskDateFormat.kt`) is an interface for every task date: due labels, the Overdue date, the editor's Due date, the reminder, History headings and the spoken forms. `LocalTaskDateFormat` has no default; `App` provides it beside `LocalWeekRangeFormat` from `TaskDateFormat.android.kt`, which takes the configuration's locale and uses ICU best patterns in GMT, with the 12 or 24-hour reminder time following the system setting. Shared code reads no locale or time zone. `PlannerText`, the due-label helpers, the details, editor, History and Review screens and the reminder notification take the formatter as a parameter. `WeekdayNames` and the fixed 24-hour History completion time are unchanged. Tests use `EnglishTaskDateFormat` (en-GB-shaped) and `TaggingTaskDateFormat` in `commonTest/.../testing/`.
- **Repeat pills (D-65).** `planner/RepeatPills.kt` draws the Repeat, Weekly schedule and weekday controls as equal-width pills from theme colours. The weekday row measures its labels at the current font scale and wraps into rows of 4, 3, 2 or 1 only when one would not fit. Weekday pills are toggleable; option pills are selectable in a selectable group. `ChoicePillRow` measures each option's longest word and, when it would not fit an equal-width pill, stacks the options into fewer equal columns (`choiceColumns`), down to one per row; a label may wrap between words but a word is never broken.
- **Editor draft (D-66).** `EditorDraftStore` (`data/EditorDraftStore.kt`) and its model `EditorDraft` are in `commonMain`; `RoomEditorDraftStore` runs every `save` and `clear` under one mutex as one transaction (see the [data model](DATA_MODEL.md#editor-draft-schema-v7)). The ViewModel owns one `draftJob`: each change cancels it and starts a new `DRAFT_DEBOUNCE` (400 ms) write; Save, discard and clear first cancel and join it; `flushDraft()` writes at once while an editor is open and changed. `MainActivity` supplies `stopEffect`, which calls `flushDraft()` when the activity stops. `init` starts `restoreDraft()`, whose read completes `draftReady` (only the current read does; see restore safety below); `openTaskFromReminder` awaits it, so a reminder tap that arrives at launch is handled after the restore. `newTaskId` is generated when a new-task editor opens and passed to `createTask`, so a retry or restored draft never creates a second task. `currentDraft()` is never null for an open editor: while an existing task's checklist is loading or failed (`TaskEditorState.isChecklistUnknown`) it writes the other fields with `EditorDraft.checklistPending` (the `checklist_pending` column, schema v8) and no items (the draft's `init` rejects a pending draft with items or without a target task). `subtasksFromDraft` marks a restored draft that held its own rows, which are kept over the stored checklist. While unknown, the subtask rows and `selectContentMode` are disabled, Save is held and Retry reloads; the first successful load schedules a complete draft. Recurrence reminders use the pure `splitReminder` and `startReminder` (`task/Recurrence.kt`), called by `TaskRepository`, the ViewModel's `reminderFitsStorageBase` and `FakeTaskOperations`, so the editor check and storage agree (D-67).
- **Gestures and subtask removal (D-70 to D-74).** `planner/PlannerGestures.kt` holds the pure rules (`classifyDrag`, `periodSwipeStep`, `subtaskSwipeToggles`, `startsInEdgeZone`) and the modifiers `periodSwipe` (with an optional `onTurn` drag-direction callback from `swipeTurn`), `blocksPeriodSwipe` and `subtaskSwipe`; `SwipeArrowButton` tints an enabled arrow during a claimed drag and exposes the test-only `SwipeHighlighted` semantics key. They use the platform touch slop and `WindowInsets.systemGestures`, and need no `android.*`. `SwipeActionRow` is unchanged. `swipeToWeek` and the `selectTab` return-to-current rule are in the ViewModel. The editor's removals are `TaskEditorState.removedSubtasks` (`RemovedSubtask`, `task/TaskChecklist.kt`); `EditorDraft.removedItems` and `EditorDraftRemovedItemEntity` persist them (schema v9). The draft's `init` rejects removals on a pending draft. `PlannerTestTags` is public so every test source set can use it. The gesture guard (D-74, follow-up F001): a drag that starts in the edge zone consumes its pointer once past slop, so the tap under it is cancelled. `ShortcutGestureGuard` is one object per window, created by `rememberShortcutGestureGuard`, provided as `LocalShortcutGestureGuard` and installed with `Modifier.shortcutGestureGuard` in the Initial pass. Installation points: a full-size `Box` around the app content in `App`; the drag handle (`GuardedDragHandle`) and the content column of `WeekPickerDialog` and `WeekChooserSheet` (not the sheet's `modifier`, which Material3 places before its anchored-drag offset); and the `DatePickerDialog` modifier in `DueDatePickerDialog`. `periodSwipe` and `subtaskSwipe` register through `begin(pointer, onCancel)`; when another pointer goes down during a gesture the guard runs `onCancel` (clearing the tint or offset) and consumes every change until all pointers lift. Without a guard (a window with none installed) a detector cancels only on a second pointer in its own events. Compose nodes cannot see the scrims, a sheet's top inset strip or the strip beside its drag handle, so each picker window also calls `InstallWindowGestureGuard(guard)` (follow-up F002; `expect` in `commonMain`, and the Android `actual` wraps the callback of the dialog window found through `DialogWindowProvider`, restoring it on dispose, or passing through if another wrapper sits on top). Its event rule: `ACTION_POINTER_DOWN` anywhere in the window, with or without a pending or active swipe, calls `ShortcutGestureGuard.cancelFromWindow` (the cue clears), delivers one synthesised `ACTION_CANCEL` so Compose cancels every gesture in the window, and swallows all touch events until the final `ACTION_UP` or `ACTION_CANCEL`; a new `ACTION_DOWN` resets it. One-finger input is delivered untouched. The Compose guards remain because Compose test injection reaches them and not the window callback, and as a fallback where the window is not found. The main window has no window hook.
- **Categories, search and visibility (D-99 to D-108).** Data: `CategoryOperations` (catalog flow and writes, `CategoryRepository`), `PlannerPreferences` (Show completed and collapsed IDs, `RoomPlannerPreferences`) and `TaskSearchOperations` (`observeSearch(query)`, SQL in `TaskRepository`). `WeeklyPlannerViewModel` reads the catalog and both preferences; collapse and Show completed are applied optimistically over the stored flows and reverted on a failed write. `PlannerDestination` adds Search (from Week or Inbox, Back to that tab) and Categories (from Profile). `TaskSearchViewModel` owns the text (250 ms debounce), the filters (`SearchFilters`), the effective status, whether the filter sheet is open, and the results (the last loaded ones stay listed and pushed while a newer query is Loading); `App` pushes the loaded results into the planner (`showSearchResults`), so row actions, details, the completion dialog and the pending-delete lock work on any week, and resets Search (and its hoisted results list state, so the scroll position survives details and editors drawn over Search) when its destination is left. `CategoriesViewModel` owns the management dialogs, one write per reorder (a failed move drops the order the screen showed for the drop) and the delete flow. It depends only on `CategoryOperations`, not on search. The open dialog watches `observeCategoryUsage(id)` (a `Flow<CategoryUsage?>` over `tasks`, `task_series`, `editor_draft` and `categories`, no row cap; null once the category is gone). `deleteCategory(id, confirmed, replacement)` carries the usage the dialog showed; inside its one write transaction it checks NotFound, LastCategory, then recounts and returns `ImpactChanged(usage)` with no writes when any count differs, then ReplacementRequired and ReplacementInvalid, then reassigns, deletes and renumbers. The dialog shows the new usage and "The items using this category changed. Check and confirm again." A completion that hides its row while Show completed is off posts a polite "{title} completed" (`hiddenCompletion`). Screens: `SearchScreen.kt`, `SearchFilterSheet.kt`, `CategoriesScreen.kt`, `CategoryDialogs.kt`.
- **Task and subtask actions (D-92 to D-98).** `planner/TaskActionMenu.kt` holds `RowActionMenu`, the entry lists `taskMenuEntries` and `subtaskMenuEntries`, and `Modifier.longPressMenuTarget` (`combinedClickable` with the "Open" and "Show … actions" labels, custom accessibility actions and a `remember`ed `RowMenuState`). `PlannerGestures.kt` adds `LongPressLatch` and `Modifier.longPressArbiter`, which runs in the Initial pass, blocks the menu on movement past slop (without consuming, so swipes and scrolling proceed) or a second pointer through `ShortcutGestureGuard`, and consumes the rest of the gesture once the menu fires; `SwipeActionRow`, `subtaskSwipe` and `periodSwipe` signatures are unchanged. `ShortcutGestureGuard` pointer ownership is token-based: `begin` returns a token and `end` removes that exact owner (repair round m2). `planner/OpenSubtasksDialog.kt` is drawn by `WeeklyPlannerScreen`, `InboxScreen` (which also draws `DeleteConfirmationDialog`) and, for linked List items, by `App` from `ListsUiState.subtaskChoice` (`ListsDestination` passes the detail screen a fixed callback set). The ViewModel holds `subtaskChoice` (`SubtaskChoicePrompt`), guards completion, delete and clone requests while it shows, and clears it when its task is no longer shown or the destination does not draw it; `chooseOpenSubtasks` goes through the `pendingCompletion` guard. `cloneTask` reads the checklist once and builds the editor values with the pure `cloneFields` (`planner/TaskClone.kt`); `convertSubtask(id)` opens a new-task editor with `TaskEditorState.conversion`, which `EditorDraft.conversion` persists (schema v11). Editor reordering is `moveSubtask(id, toIndex)` plus `Modifier.reorderHandle` on the rows in `ChecklistEditorSection.kt`, which auto-scroll the form scroll state `formScroll` hoisted in `TaskEditorScreen.kt`.
- **Back.** System Back reaches shared code through the `PlatformBackHandler` composable slot of `App()`; `MainActivity` supplies `androidx.activity.compose.BackHandler`.
- **Android wiring.** `MainActivity` takes both repositories and the editor draft store from `DayflowApplication`, calls `App` and flushes the draft when the activity stops; it also installs the native splash, sets light status-bar icons for the plum header, and passes the reminder access controller and open-task request to `App`. The manifest sets `adjustResize`; `Theme.Dayflow.Starting` is the launch theme and `Theme.Dayflow` (with a dark variant) follows it.

### Reminder runtime (Android)

Pure rules live in shared code (`task/Reminder.kt`): wall-clock resolution with the DST rules, the series template and its window, `ReconcileReason` and `planReminders`, which returns the alarms to schedule, the missed reminders to deliver, the tasks to cancel and the passed reminders still `pending` (their alarm is left alone). Everything that touches the platform is in `composeApp/src/androidMain/.../reminder` and `androidApp`, so Robolectric can test it.

| Piece | Role |
| --- | --- |
| `ReminderReconciler` | One mutex. `reconcile(reason)` generates occurrences through today + 14 days for series with a reminder template only, plans, cancels and sets alarms, replaces the scheduled record (a passed reminder that may still fire stays in it, alarm untouched, until delivered, cancelled or more than 24 hours late), delivers missed reminders for Boot, TimeZoneChanged and TimeChanged only (a passed reminder posts only for an unfinished task not reopened after the reminder time, `Task.reopenedAt`; edits and moves do not suppress it), cancels notifications of finished or deleted tasks and of tasks whose reminder value changed (other tasks' notifications are left alone; this runs after missed reminders are posted, against a fresh read of the delivered record), and sets or cancels the daily wake. `deliverFromAlarm(id, value)` checks, posts, marks delivered and reconciles under the same mutex. For backup (v2 section 5): `deliveredSnapshot()` reads the delivered record under the mutex, `replaceData(restoreId, restoredDelivered, commit)` journals, runs a restore's commit and then, non-cancellably, the delivered-mark merge and a check under the same mutex (the pending-restore marker is also recovered at the start of `reconcile` and `deliverFromAlarm`), and `expectsReminders()` says whether the data wants notifications. |
| `ScheduledReminderStore` | SharedPreferences maps of scheduled and delivered values, written with `commit()`. |
| `ReminderAlarms` | One immutable `PendingIntent` per task (`dayflow-reminder://task/{id}`) and one for the daily wake (`dayflow-reminder://daily`); `setExactAndAllowWhileIdle` when allowed, otherwise `setAndAllowWhileIdle` (also the fallback on `SecurityException`). |
| `ReminderAlarmReceiver` | Not exported. Alarm and daily-wake actions run in `goAsync`. |
| `ReminderRescheduleReceiver` | Exported only for system broadcasts: boot, package replaced, time zone, time, exact-alarm permission change. It only starts a check. |
| `ReminderNotifications` | "Reminders" channel (high importance), post and cancel by task tag, and the list of showing notifications. |
| `ReminderHost` | Interface implemented by `DayflowApplication`; gives the receivers the process-wide reconciler. |
| `DayflowApplication` | Observes the reminder candidates in a background scope, debounced 300 ms, retrying after an error: the first emission runs AppStart, later ones DataChanged. Also builds the notification's explicit intent. |
| `MainActivity` | Owns the splash install, the permission launcher, the settings intents, reading notification and exact-alarm state into the access controller (refreshed on every resume, with a Resume check) and the open-task request. It parses the intent only for a fresh launch not from Recents and in `onNewIntent` (`openTaskIdFrom`), and keeps the request in saved state until `App` reports it handled. `App` and the ViewModel own what the request does (week or Inbox, discard prompt, "no longer exists") and when to ask for notifications (once, when a reminder time is confirmed). |

### Backup storage and reminders (v2 section 5)

The manual backup ([format](BACKUP_FORMAT.md), final version 3, reading versions 1 to 3) keeps the format, codec, validation and use cases in shared
code and only file access, hashing and reminders in Android code.

- **Shared (`commonMain/.../backup`).** `BackupFormat` (id, version range, 20 MiB cap, `BackupSection` registry),
  `BackupSnapshot` (one `@Serializable` record class per table, column for column; the one Kotlin default, `CategoryRecord.color`, is never used to fill a missing key because the codec's shape check still requires it in a version 3 file), `BackupCodec`
  (kotlinx-serialization-json with a strict configuration plus an exact key and JSON type check against the serial
  descriptors, the payload SHA-256 and the counts check), `validateBackup` (rejects exactly what the read mappers throw on),
  `BackupProblem`, the frozen older versions (`backup/v1` and `backup/v2`: each holds its own payload, snapshot,
  record classes and counts class, never shared, so a later format change cannot alter how an old file is decoded;
  `BackupCodec` picks the classes by `formatVersion`, checks the digest and counts on the file's own sections, then
  `upgradeV1` or `upgradeV2` converts to the current snapshot with Plum on every category), and `BackupController`, which implements `BackupActions` (`export`, `load`, `restore`,
  `restore`) on the seams `BackupStore`, `BackupFileIo`, `BackupDigest` and `BackupPlatform`.
  `BackupFileHandle`, `BackupFilePicker` and `BackupFileResult` are the picker seams the app supplies.
- **Storage (`commonMain/.../data`).** `BackupDao` and `RoomBackupStore` (in `DayflowStorage.backup`). The snapshot
  is one deferred read transaction; the restore is one immediate write transaction (delete every table, insert,
  check every table's count), so any exception inside it rolls back and process death leaves the previous data;
  cancelling the caller does not interrupt a running transaction, which then commits as a whole.
  Room's invalidation tracker refreshes every observer once after the commit, and the shared database instance stays
  open. A `RestoreFaultInjector` test seam sits inside the transaction. The restore adds no schema change (the schema is version 14, from the category color).
- **Data epoch.** `data/DataEpoch.kt`: `DataEpochCounter` (one per `DayflowStorage`, exposed as `dataEpoch`, shared by
  every repository and `RoomBackupStore`), the `DataEpoch(value)` coroutine context element and
  `DataSupersededException` (a `CancellationException`). The first statement inside every write helper's immediate
  transaction (`TaskRepository`, `ListRepository`, `CategoryRepository`, `GoalRepository`, `RoomPlannerPreferences`,
  `RoomEditorDraftStore.save` and `clear`) is `epoch.requireCurrent()`: a write tagged with an older epoch throws and
  writes nothing, and an untagged write always runs. `RoomBackupStore.replaceAll` advances the epoch right after its
  commit while still holding the writer connection. `WriteHelperGateTest` scans the sources so a write cannot bypass
  the check. ViewModels tag only leaf launches (`launchWrite`), never collectors.
- **RestoreCoordinator.** In `backup/`, UI and navigation only: `RestoreState` (`Idle`, `Restoring(id)`,
  `Finished(id, outcome)`), `begin()` (only from Idle), `finish`, `acknowledge` (true once, only for a restored
  outcome) and `awaitNotRestoring()`. The outcome (`Restored(summary, notificationsUnavailable,
  exactTimingUnavailable, reminderSync)` or `Failed`) lives in the coordinator until acknowledged, so it survives
  recreation.
- **Restore order and recovery.** `BackupController.load` reads (bounded), decodes and validates on
  `Dispatchers.Default`, outside the reminder lock. `restore` runs non-cancellably once confirmed: `begin`, then
  `ReminderBackupPlatform.replaceData`, then `finish` in a `finally`: `Restored` once the commit happened (with
  `ReminderSync.Pending` if anything after it threw), `Failed` only when nothing was committed.
  `ReminderBackupPlatform` runs the reminder work and `deliveredMarks` off the main thread. `ReminderReconciler.replaceData` holds the reconciler mutex: it
  finishes any earlier pending restore, writes the `RestoreJournal` (SharedPreferences, `commit()`), runs the commit
  (the marker `backup.pending_restore` is written inside the transaction), then merges the delivered marks (per task:
  the value equal to the restored reminder, else the device's, else the backup's), runs an untagged `DataChanged`
  check, clears marker and journal, and returns `ReminderSync`. The same recovery runs at the start of `reconcile` and
  `deliverFromAlarm` when a marker exists (process death after the commit), so marks are merged before any missed
  reminder is planned; a failure keeps the marker and surfaces as `ReminderSync.Pending` (`RecoveryPendingException`
  inside the reconciler). The `RestoreJournal` keeps one entry per restore id (`marks.<id>`; the old single-entry
  layout is still read), so a rolled-back later restore clears only its own entry, and a finished recovery clears every
  entry. While recovery is unfinished, `deliverFromAlarm` never posts a value recorded in the pending restore's journal
  entry (only when the marker itself cannot be read does every entry count, so a due value recorded only in another
  restore's leftover entry is then not posted), posts an unjournaled due value once, and, if the journal is unreadable, holds the value in memory and posts it once after
  recovery succeeds (lost if the process dies first and no boot check follows). A recovery that finishes a restore from an earlier process raises the `PostRestoreNotice`
  (SharedPreferences, `commit()`). The "notifications unavailable" flag is decided after the commit from
  `expectsReminders()` and the notification access the caller passes; an access read that throws counts as off.
- **Android (`androidMain/.../backup`).** `AndroidBackupFileIo` opens SAF documents through the `ContentResolver` on
  `Dispatchers.IO` (`wt` to truncate, `w` fallback; reads at most the cap plus one byte); the controller reads the
  file back after writing and reports a failure unless it holds exactly the written bytes. `Sha256BackupDigest` uses
  `java.security.MessageDigest`, keeping `java.*` out of shared code. `ReminderBackupPlatform` binds the process-wide
  `ReminderReconciler`.
- **Screen state (`commonMain/.../backup/ui`).** `BackupViewModel` is built by `App` with `viewModel { … }` only when
  the host supplies both `BackupActions` and a `BackupFilePicker` (otherwise Profile shows no row). `BackupUiState`
  holds one `BackupPhase` (Idle, Exporting, ExportSaved, ExportFailed, Validating, Invalid, Preview with
  `isConfirming`, Restoring, Restored, RestoreFailed), a one-shot `BackupPickerRequest` (id, kind, suggested name)
  and the picker kind it is awaiting. `App` hands a request to the picker once and reports it launched; the host's
  `BackupFileResult` comes back through `App` and is handled once by id. A result of the other kind, with nothing
  awaited, or for a phase already left, is ignored. The phase for a running or finished restore comes from `RestoreCoordinator.state`, so a recreated screen shows Restoring or the result. `BackupText` holds
  the copy and `BackupScreen` draws every phase, the confirmation dialog and the footer; the screen's
  notification notice reads the live `ReminderAccessController`.
- **Planner and the epoch.** `WeeklyPlannerViewModel` launches every write through `launchWrite`, tagged with its
  `viewEpoch`, and collects `dataEpoch`. On a new epoch (`adoptEpoch`) it cancels and joins the pending draft write and
  clear, resets its transient state (including closing the category chooser and reloading the goal choices), forgets the
  last written draft, adopts the epoch and prepares occurrences again. A start-up or post-Done draft read records the
  epoch it started under and checks it (and the storage epoch) after each suspension: if the epoch moved it does
  nothing, and its drop write is tagged with the read's epoch, so the epoch check rejects it. A read that resumes while a
  restore is running or showing its result, a rollback included, is deferred to Done or Cancel. A planner created during a restore waits for it
  before loading the stored draft and skips the load when a result is showing. Done (`onRestoreFinished`) acknowledges
  the result, shows Weekly on the current week, reloads the draft once and then opens a queued reminder tap. Only the
  current draft read completes `draftReady`, which queued taps wait for: Done's reload supersedes a start-up read still
  running, and a failure acknowledged while a draft read runs leaves `draftReady` to that read (F002). Navigation
  is ignored while a restore is active. `ListsViewModel`, `GoalsViewModel` and `CategoriesViewModel` tag their writes
  the same way and reset their transient state on a new epoch. The planner shows the one-time
  `PlannerMessage.BackupRestored` from `PostRestoreNotice` and consumes it. `PlannerDestination.Backup` belongs to the
  Profile tab and Back returns to Profile; while a restore is not Idle, `App` forces the Backup destination. Leaving it
  resets the backup ViewModel, which drops a pending check or export result but never a running restore.
- **Android host.** `DayflowApplication` builds the process-wide `backupController`, `restoreCoordinator` (over
  `storage.dataEpoch`) and `postRestoreNotice`, and gives the reconciler the `SharedPreferencesRestoreJournal` and the
  notice, so a restore outlives the screen and keeps its outcome. `RestoreJournal` and
  `SharedPreferencesPostRestoreNotice` are device-local and never exported. `MainActivity` keeps a queued reminder tap
  in saved state. It registers `CreateDocument(MIME_TYPE)` and `OpenDocument` launchers, numbers
  each answer (the counter is in saved state), turns `ActivityNotFoundException` into a cancelled answer and passes
  the controller, the picker and the latest answer to `App`.
- **Dependency.** `org.jetbrains.kotlinx:kotlinx-serialization-json` 1.13.0 in `commonMain` and the Kotlin
  serialization compiler plugin (`org.jetbrains.kotlin.plugin.serialization`, version of Kotlin), declared
  `apply false` in the root build. No minification is configured, so no keep rules are needed.

Dependencies: `androidx.core:core-splashscreen` 1.2.0 in `androidApp` only (`installSplashScreen()` before `super.onCreate`, `Theme.Dayflow.Starting`, `postSplashScreenTheme` `Theme.Dayflow`). Permissions: `POST_NOTIFICATIONS`, `SCHEDULE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`; no `INTERNET`. Doze and phone-maker battery restrictions are untested.

## Source layout

AGP 9 does not allow the Kotlin Multiplatform plugin and the Android application plugin in the same module. The Android entry point therefore lives in its own module.

```text
apps/mobile/
  composeApp/          # KMP library (com.android.kotlin.multiplatform.library)
    schemas/           # Exported Room schema JSON, committed
    src/
      commonMain/      # Shared UI, models, validation, week math, repository, Room entity/DAO/database
                       #   app/dayflow/planner: weekly screen, row model, category sheet, week picker, Profile page, task details, task editor, swipe row, delete dialog,
                       #   ViewModel, icons, labels and texts
                       #   app/dayflow/task: categories, weeks, task model, validation, ordering, recurrence and day-boundary rules
                       #   app/dayflow/theme: DayflowTheme (Material colour scheme plus header roles via LocalDayflowColors, named text styles)
                       #   app/dayflow/lists: list and item models, the Checklist template model, results and validation; lists/ui: ListsViewModel, screens, row builders and texts
                       #   app/dayflow/goals: goal model, amounts, progress and validation; goals/ui: GoalsViewModel, screens, the link sheet (on section 3's search) and texts
                       #   app/dayflow/backup: backup format, snapshot records, codec, validation, the v1 upgrade, problems, BackupController, RestoreCoordinator, PostRestoreNotice and platform seams (data/DataEpoch.kt holds the write epoch); backup/ui: BackupViewModel, BackupScreen and texts
      commonTest/      # Shared behavior tests (compiled as Android host tests)
      androidMain/     # Android database factory (driver, app-private file), createDayflowStorage, createTaskRepository, the reminder runtime, backup file I/O, SHA-256, ReminderBackupPlatform, the restore journal and the post-restore notice store, TimeFormat.android, WeekdayNames.android, WeekRangeFormat.android and TaskDateFormat.android
      androidHostTest/ # Robolectric tests against real Room/SQLite, the reminder receivers and reconciler, and the worked-example integration test; robolectric.properties pins SDK 36
      androidDeviceTest/ # Test-only instrumented acceptance tests (test host activity, FakeTaskOperations); compiled by build, run manually
  androidApp/          # Android application: DayflowApplication, MainActivity, manifest, app resources
    src/main/
docs/
```

Add iOS source sets and an iOS host when they can be built and tested. Keep Android SDK imports out of shared code now. With Android as the only target, the compiler does not reject `android.*` references in `commonMain`. The `checkSharedSources` build task fills that gap: it fails `composeApp` compilation when a non-Android source set references `android.*` or `dalvik.*`. It does not catch other platform-only APIs, such as `java.*` or Android-only `androidx` libraries, so review still applies. A shared architecture alone is not proof of iOS compatibility.

## Connected architecture (v3, planned)

Status: planned (V3-01). Not implemented. Nothing in this section exists in the code yet; the current app is described above. Product scope and acceptance criteria are in [V3_SPEC](V3_SPEC.md); the repository layout, tooling, contract source and CI are in [MONOREPO](MONOREPO.md); accounts are in [AUTHENTICATION](AUTHENTICATION.md); synchronization is in [SYNC_PROTOCOL](SYNC_PROTOCOL.md). The proposals named here (P-57 to P-63, P-91) are pending owner review in the [decision log](DECISIONS.md).

The backend is one modular NestJS and TypeScript monolith, not microservices, with PostgreSQL, REST and OpenAPI, and Docker Compose for local development (D-163). PostgreSQL holds the server-side data; the mobile app keeps its Room database as the source the UI reads and writes, so planning works offline (D-165). REST in v3, and MCP tools when v4 adds them, must use the same application rules and authorization. React remains the web direction for v5.

The v3 backend supports Google sign-in for new and returning Dayflow users (D-159). After the first sign-in, opening the planner and saving local changes never contacts Google or the Dayflow backend.

Account ownership, the initial data migration, change tracking, retries, deletion propagation, idempotency and conflict resolution are specified in [SYNC_PROTOCOL](SYNC_PROTOCOL.md). Local UUIDs and timestamps are not a sync protocol by themselves; that document defines one.

`apps/backend` and `packages/contracts` are created by the v3 tasks that need them (V3-02, V3-03). `apps/mcp` (v4) and `apps/web` (v5) are added only when their releases begin, and `packages/api-client` only when a TypeScript consumer exists ([MONOREPO](MONOREPO.md#2-layout)). No speculative APIs: in v3 the sync API is the only planner API. Kotlin models are not duplicated in TypeScript: the OpenAPI document is the contract, and the Kotlin DTOs are checked against its shared examples ([MONOREPO](MONOREPO.md#5-api-contract)).

```mermaid
flowchart LR
    subgraph Android["Android app (apps/mobile)"]
        UI["Compose UI and ViewModels"] --> Repo["Repositories"]
        Repo --> Room[("Room / SQLite<br/>planner tables, outbox, sync state")]
        Engine["Sync engine (commonMain)"] --> Room
        Worker["WorkManager worker"] --> Engine
        Engine --> Http["Ktor client"]
        Auth["Credential Manager and Keystore token"] --> Http
    end
    subgraph Backend["Backend (apps/backend, NestJS)"]
        Api["REST /v1 controllers"] --> Modules["auth, accounts, planner, sync, migration"]
        Modules --> Db[("PostgreSQL")]
        Modules --> Mail["mail port"]
    end
    Http -- "HTTPS, bearer token" --> Api
    Auth -. "Google ID token" .-> Google["Google identity"]
    Mail --> Provider["Email provider"]
    Web["Web app (v5)"] -.-> Api
    Mcp["MCP server (v4)"] -.-> Api
```

### Android sync and accounts

- **Client stack (P-91).** Ktor 3.6 client in shared code with its engine in `androidMain`; kotlinx-serialization with `ignoreUnknownKeys` for API DTOs only (backup decoding stays strict); WorkManager 2.12; Credential Manager 1.6 with `googleid` 1.2.x (exact version **verify**); an Android Keystore key for the session token. No DI framework: construction stays in `DayflowApplication`, as today. The protocol, merge, replay and capture rules live in `commonMain`, so `checkSharedSources` still applies; only the HTTP engine, the Keystore, the Google credential flow and the WorkManager worker are Android code.
- **Pieces.** The sync engine (push, staged pull, bootstrap, replay, status) runs over the same `DayflowDatabase` as the repositories and writes through epoch-checked helpers ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#data-epoch)); the account binding lives in the device-local `sync_state` ([DATA_MODEL](DATA_MODEL.md#schema-16-sync-metadata)); the token and installation ID are stored as in [AUTHENTICATION](AUTHENTICATION.md#8-credential-storage-on-android); the scheduler is an interface whose WorkManager implementation is in `androidApp`.
- **Flavors and manifest (P-87, summary).** Product flavors exist only in `androidApp`, because `composeApp` is a Kotlin Multiplatform library (AGP 9 variant support **verify**): `everyday` keeps `app.dayflow` with accounts off and no `INTERNET` until the gate; `dev` (`app.dayflow.dev`) has accounts on, adds `INTERNET` in its manifest and sets the backend URL per build. Dependencies that add manifest components (WorkManager, Credential Manager) are declared per flavor, with their workers and launchers in the `dev` source set where possible, and shared code stays behind interfaces. The build checks that the everyday merged manifest has no `INTERNET` and no new runnable component. The requirements are in [V3_SPEC](V3_SPEC.md#8-development-safety-and-activation); the Gradle and CI commands in [MONOREPO](MONOREPO.md#9-kordrun).
- **Device backup (P-90).** Explicit `dataExtractionRules` (API 31+) and `fullBackupContent` (API 30 and lower) exclude `dayflow.db`, the automatic pre-migration backup, the upload snapshot, the replace snapshot file, the credential files and the sync SharedPreferences from cloud backup and device transfer: in `dev` from V3-14, in `everyday` at V3-19. Currently the manifest declares none, so Android's default Auto Backup applies ([BACKUP_FORMAT](BACKUP_FORMAT.md#known-limitations)). Detection of an OS-restored database is in [SYNC_PROTOCOL](SYNC_PROTOCOL.md#14-existing-data-migration-protocol).
- **Signed-in restore (P-93).** A restore while signed in runs as a persistent journal (`sync_replace_journal`) owned by the sync engine, not by the v2 `RestoreCoordinator` alone. The journal holds the sync mutex from the confirmation transaction to the end, so no push or pull runs meanwhile, but it never blocks planner writes: during the network phases (`uploading`, `committing`) the planner, editor, generation and reminders work as usual and their writes are captured above the outbox cutoff. Only the local phase uses the v2 restore path: `RestoreCoordinator` enters `Restoring` (blocking the UI for that phase only), the editor flushes its draft, in-flight epoch-tagged writes drain, and one transaction replaces the data, replays the post-cutoff entries, writes the restore marker and journal as `replaceAll` does and removes the replace journal; the epoch then advances. A write refused by the epoch after that is reported with a notice. Every phase resumes after process death from the journal and the replace snapshot file ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#account-replace-journal)).
- **Row images and batches (P-94).** The capture triggers also write row images, and the push builder reads only outbox entries and images, never the live tables, one batch at a time; a delete's base revision is fixed on its entry when it is captured, and a batch is cut before a delete whose row's create lies earlier in the batch in another coalescing unit ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#row-images), [batches](SYNC_PROTOCOL.md#coalescing-and-batches)).

### Backend modules

P-57. One deployable; NestJS modules with explicit imports, no module reaching into another's tables.

| Module | Responsibility |
| --- | --- |
| `config` | Loads and validates the environment at startup ([Configuration and secrets](#configuration-and-secrets)) |
| `common` | Problem details, request IDs, logging, the protocol and data-generation header checks |
| `database` | The Prisma client, transactions and the account revision lock helper |
| `health` | `/health/live` and `/health/ready` |
| `auth` | Sign-in, registration, email codes, Google ID tokens, sessions, behind Dayflow-owned `/v1/auth/*` routes ([AUTHENTICATION](AUTHENTICATION.md#3-architecture-and-library-containment)) |
| `accounts` | Profile, devices, sign-out of other devices, account deletion and its grace period |
| `mail` | A provider port for verification and notice emails (Mailpit locally) |
| `planner` | The eight synced tables, their validation, natural keys, referential rules (category replacement chains, deleted goals, link uniqueness, the last-category guard) and the invariant catalog ([Validation and errors](#validation-and-errors)) |
| `sync` | Push, pull, snapshot, revisions, tombstones, idempotency, groups, merge by unit, post-merge validation and retention ([SYNC_PROTOCOL](SYNC_PROTOCOL.md)) |
| `migration` | Upload sessions (`initial`, `merge`, `replace`), their commit and abort, and the account replace |

The sync API is the only planner API in v3; there is no per-resource CRUD API until a consumer needs one (v4, v5). The server never generates recurring occurrences; devices do ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#recurring-generation)). Every query is scoped by the session's account.

### Data access and migrations

P-58.

- **ORM.** Prisma 7 with `@prisma/adapter-pg`, gated by a spike that is the first step of V3-03: NestJS 12 ESM, Prisma 7, the adapter, migrations and Testcontainers must work together (a reported ESM `__internal` error is a **verify** item). If the spike fails, Drizzle or Kysely is used instead.
- **Migrations.** Forward-only SQL migrations, committed with the code and applied as a separate release step before the new version serves traffic. Schema changes follow expand and contract, so the running version keeps working during a deploy. A fresh database and a migrated one must have the same schema (AC-BE3).
- **Revision allocation and the change feed** use raw SQL inside interactive transactions (`SELECT … FOR UPDATE` on `account_sync`), because they depend on exact locking ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#4-revisions-and-cursors)).
- **Tables.** Authentication tables (library-defined; names **verify** in V3-04) and `devices`; `account_sync` (`last_revision`, `data_generation`, `pruned_through`); the eight planner tables, each keyed by (`account_id`, `id`) with `revision`, `updated_at` and `origin_device_id`, the natural keys of [SYNC_PROTOCOL](SYNC_PROTOCOL.md#3-identifiers-and-ownership) and `sort_key COLLATE "C"`; `tombstones`; `sync_processed_ops`; `migration_uploads` and `migration_upload_rows`.
- **Ownership.** Only `apps/backend` holds PostgreSQL drivers and credentials (D-161).

### API versioning and compatibility

P-59. This is the single home for API versioning; [SYNC_PROTOCOL](SYNC_PROTOCOL.md#15-sync-protocol-compatibility) adds only the sync header, `dataGeneration` and unknown-field rules, and [MONOREPO](MONOREPO.md#5-api-contract) covers the contract source.

- **URI version.** Every route is under `/v1`. Within `/v1` only additive changes are allowed: new endpoints, new optional request fields, new response fields. A breaking change needs `/v2`, served alongside `/v1` for the support window.
- **Sync protocol.** Sync and migration requests carry `Dayflow-Sync-Protocol: <int>`. The server advertises the range it supports in every sync response (the header name is fixed in the contract by V3-07). Below the minimum it answers 426 `client_upgrade_required`; the app keeps working offline and shows "Update Dayflow to sync" (AC-SY7). A new enum value, a new synced entity or a new required column needs a protocol bump.
- **Partial writes.** Clients send only the merge units they changed, so an older client never overwrites or nulls a column it does not know. A new column joins an existing merge unit, or a unit changes its columns, only with a protocol bump.
- **Support window.** The server supports the two latest mobile releases, and a superseded release for at least 90 days (proposed).
- **Order of deployment.** The server is deployed before the clients that need it, and it keeps accepting every protocol in its range.

### Validation and errors

P-60.

- Errors use RFC 9457 `application/problem+json`: `type`, `title`, `status`, `detail`, a stable machine `code`, `requestId` and, for validation, `errors[]` with `field` and `code`.
- Request and response validation comes from the same OpenAPI document as the types ([MONOREPO](MONOREPO.md#5-api-contract)); there is no second schema in class-validator DTOs. Cross-row rules (referential checks, natural keys, the last-category guard) live in the services.
- Codes are part of the contract and never reused for another meaning. Examples: `client_upgrade_required` (426), `session_revoked`, `account_deleted` (401), `resetRequired` (409), `registration_closed`, `invalid`, and the per-operation `invariant_conflict` and abort answers `aborted` and `already_committed` of [SYNC_PROTOCOL](SYNC_PROTOCOL.md).
- **Invariant catalog (P-95).** The domain rules a merged sync result must satisfy are specified once, in [SYNC_PROTOCOL](SYNC_PROTOCOL.md#invariant-catalog), with a citation of the app code each rule comes from. `packages/contracts` mirrors the catalog as conformance fixtures (valid and invalid row sets, both sync orders of the planned-day example); the server implements it in TypeScript in the `planner` module and the app keeps its Kotlin domain validation, and both pass the same fixtures (AC-BE10). The `sync` module runs it after each merged operation or group inside that operation's savepoint and answers a violation with `invariant_conflict`; migration uploads and the account replace use the backup validation rules instead.

```json
{"type":"https://dayflow.app/problems/validation","title":"Invalid request","status":400,
 "code":"invalid","detail":"One or more fields are invalid.","requestId":"…",
 "errors":[{"field":"changes[2].fields.title.to","code":"too_long"}]}
```

### Configuration and secrets

P-61.

- Configuration comes from environment variables, validated at startup; a missing or invalid value stops the process (fail fast).
- `.env.example` is committed with placeholders; real values never are. Production values live in the hosting provider's secret store.
- Each environment has its own Google OAuth clients and its own secrets ([AUTHENTICATION](AUTHENTICATION.md#oauth-clients-and-signing)).
- No secret appears in the repository, in logs or in CI output (AC-BE4).
- Sync retention (how long tombstones and processed-operation records are kept) is configuration: 180 days by default and in production ([SYNC_PROTOCOL](SYNC_PROTOCOL.md#9-deletion-and-tombstones)). The past-retention scenario is tested on a production-like deployment with a shortened retention or aged fixtures, never by changing the production value.

### Logging, observability and health

P-61.

- Structured JSON logs (pino) with a request ID on every line, returned to the client as `requestId` in errors.
- Redaction: no tokens, passwords, codes or task content; email addresses are masked.
- `/health/live` (the process runs) and `/health/ready` (the database is reachable) (AC-BE6).
- An error-tracking and metrics provider is an owner choice, deferred to V3-18.

### Backend testing

P-62.

- Unit tests (runner chosen in V3-03; Jest loads the ESM-only NestJS 12 packages only on Node 24.9 or later, **verify**).
- Integration tests on a real PostgreSQL at the production major through Testcontainers; no SQLite or in-memory substitute (AC-BE7).
- Contract tests against the OpenAPI document.
- Shared **sync conformance scenarios** (JSON) in `packages/contracts/conformance`, run by both the backend tests and the Android host tests, cover the merge rules and merge units, the create evaluation order, the invariant catalog (AC-BE10), the `COLLATE "C"` ordering fixture and the conflict matrix.
- Concurrency tests show that no pull misses a committed revision (AC-BE8).
- Two-device end-to-end scenarios run before activation in V3-19.

### Local development

P-62.

- `infrastructure/local/compose.yaml` starts PostgreSQL at the production major and Mailpit for email (AC-BE2).
- The backend runs on the host through pnpm for a fast inner loop; it is not required to run in Compose.
- The Android emulator reaches it at `10.0.2.2`; the `dev` flavor's backend URL is set per build.
- Commands are added to the Kordrun configuration by the task that creates them ([MONOREPO](MONOREPO.md#9-kordrun)).

### Production requirements

P-63. Provider-neutral requirements, fulfilled by V3-18:

- one container image for the backend;
- TLS only;
- managed PostgreSQL with point-in-time recovery, and a restore drill recorded before activation;
- migrations applied as a release step;
- rate limits, at least on the authentication endpoints;
- an uptime check that alerts the owner;
- a single region.

Owner choices: the hosting provider, the domain, the email provider and the PostgreSQL major (recommended: 18, the mature and widely managed line; 19 was released in November 2026). Kubernetes and multi-region setups are out of scope.
