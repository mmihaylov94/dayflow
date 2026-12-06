**Outcome.** The draft plan is complete and below. The prompt needs code changes. I wrote no files and ran no commands. Six owner questions are open (section 9). Until they are answered, every UX choice not set by the prompt or the design guide is marked **[AD]**: an agent default pending owner review. Answers to Q1 to Q4 change the schema, the interface or the acceptance criteria.

---

# Plan 001 (draft): Lists, persistent lists and reusable checklists

Task: `docs/tasks/2026-12-06-lists-checklists/`. Branch `feat/2026-12-06-lists-checklists`, based on `origin/main` 2885467.

## 1. Goal and exclusions

**Goal.** Add a Lists feature, reachable from the weekly planner, for two workflows:
- **Persistent lists**, such as "Dayflow features". Items stay across weeks and can be checked off directly. An item can be explicitly scheduled as one linked task.
- **Reusable checklists**, such as "Usual groceries" or packing. A trip has preparation, then shopping, then finish. Finishing restores the reusable list.

Also: explicitly import selected task titles into a list. Record this as an owner-approved change to the pre-trial scope (milestone v1.1) and update the roadmap, specs, data model, architecture and design guide.

**Confirmed requirements (prompt 001 and the binding brief):**
- The weekly planner stays home (D-01).
- Offline only. No networking or accounts.
- List items are independent of the Inbox and the planner. Only "Schedule as task" creates a task or changes planner counts.
- Scheduling the same item again opens the existing task.
- Completing or reopening the task shows on the item.
- Deleting either side has defined behaviour and never deletes the other side.
- "Start shopping trip": usual items start selected, quick skip, one-off extras. Shopping shows only the chosen items. Skip is not the same as bought.
- The trip survives app close, process death and reboot, and can be resumed.
- Finishing restores the list: usual items available again, no purchase checkmarks, no extras.
- Other checklists use neutral wording.
- Import copies titles of selected tasks. The original tasks keep their deadlines, recurrence, reminders and completion history. Retiring old tasks is a separate user choice.
- Iris/I2 design. Quick selection and one-handed checking.

**Explicit exclusions:**
- From the prompt: sharing, prices, budgeting, pantry inventory, automatic shopping schedules.
- Added by me to avoid invented features: trip history, item notes or quantities, list categories or colours, reordering lists themselves, moving items between lists, bulk delete of tasks after import, promoting an extra to a usual item, widgets, a Today screen, any new dependency.

## 2. Current behaviour (references)

- **No lists exist.** `PlannerDestination` is the enum `Week, Inbox, Review, History` (`apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerUiState.kt:100`).
- **Shortcut row.** It has three chips: Inbox N, Review N (hidden at 0) and History (`planner/PlannerRows.kt:149-182`). It is rendered as a `FlowRow`, so a fourth chip wraps (`planner/WeeklyPlannerScreen.kt:323`).
- **Shared screen frame.** The Back-and-title frame used by Inbox, Review and History is `ListScreen` (`planner/ListScreen.kt:38`). The week chooser has the hardcoded title "Move to week" and is bound to `WeekChooserState(taskIds…)` (`planner/WeekChooserSheet.kt:42-65`).
- **One ViewModel.** `App` builds one `WeeklyPlannerViewModel` (1407 lines) from `TaskOperations` and picks the screen by destination. The editor is drawn over the current destination (`App.kt:66, 110-231`). `openTaskFromReminder` changes the destination before opening the editor (`WeeklyPlannerViewModel.kt:262, 1257`).
- **Database.** Schema v4 with entities `TaskEntity` and `TaskSeriesEntity`, and `AutoMigration` 1→2, 2→3 and 3→4 (`data/DayflowDatabase.kt:31-40`). There are no SQL foreign keys; the repository enforces links (P-17, `data/TaskEntity.kt:19`).
- **Task deletion.** Deletion is physical. Completed rows are deleted only by `deleteTask` by ID (`data/TaskRepository.kt:312-333`). Series paths also delete *unfinished* rows (`data/TaskDao.kt:146-161`, `clearChainFrom`).
- **Storage wiring.** `createTaskRepository(context)` builds its own database (`androidMain/.../data/AndroidTaskStorage.kt:29`). `DayflowApplication` holds one `TaskRepository` (`androidApp/.../DayflowApplication.kt:33`). The device test harness calls `App(tasks = fake, …)` (`androidDeviceTest/.../AcceptanceSupport.kt:49`).
- **Docs.** The roadmap lists "Dedicated shopping lists" as a P2 backlog item ("try ordinary categorized tasks first") and "Projects/lists beyond categories" as v3 P1 (`docs/ROADMAP.md:10,23`). The AGENTS.md scope sentence lists v1.1 without Lists (`AGENTS.md:11`).

## 3. Data model and schema v5

Room 2.8.5. Version 5 uses a generated `AutoMigration(from = 4, to = 5)`. It only creates new tables and indexes; `tasks` and `task_series` are untouched. Destructive fallback stays off.

**Implementation choice: no SQL foreign keys**, the same as P-17. This avoids depending on `PRAGMA foreign_keys` and avoids FK actions firing during a later rebuild of `tasks`. The repository deletes child rows in one transaction, and reads tolerate a dangling link.

| Table | Columns | Rules |
| --- | --- | --- |
| `lists` | `id` TEXT PK (UUID), `name` TEXT NOT NULL, `kind` TEXT NOT NULL, `created_at`, `updated_at` INTEGER NOT NULL | `kind` holds stable IDs `list`, `shopping` or `checklist` (Q1), never ordinals. `name` follows the D-11/D-12 title rule [AD]. Lists are ordered by `created_at`, then `id` [AD]. |
| `list_items` | `id` TEXT PK, `list_id` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `checked_at` INTEGER NULL, `linked_task_id` TEXT NULL, `created_at`, `updated_at` | Index on (`list_id`, `position`). UNIQUE index on `linked_task_id` (many NULLs allowed), so one task links to at most one item. Positions run 0..n-1 per list and are rewritten in one transaction on move or delete. `checked_at` is used only by unlinked items in `list`-kind lists. While an item is linked, its check state is derived from `tasks.completed_at`. |
| `checklist_trips` | `id` TEXT PK, `list_id` TEXT NOT NULL UNIQUE, `phase` TEXT NOT NULL, `started_at`, `updated_at` | `phase` holds stable IDs `preparing` or `in_progress`. At most one active trip per checklist. Finishing deletes the row (no history). |
| `checklist_trip_items` | `id` TEXT PK, `trip_id` TEXT NOT NULL (indexed), `source_item_id` TEXT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `skipped` INTEGER NOT NULL (0/1), `bought_at` INTEGER NULL | Rows are a snapshot taken when the trip starts. `source_item_id` NULL means a one-off extra. Skipped and bought are separate columns. A skipped row cannot be bought (the repository rejects it). |

**Invariant that makes finishing correct by construction:** trip operations never write `list_items`. Finishing deletes the trip and its items in one transaction, so the reusable list is exactly as it was.

**Link reads.** Item queries `LEFT JOIN tasks ON tasks.id = list_items.linked_task_id` and read `tasks.week_start` and `tasks.completed_at`. A linked ID with no task row is shown as unlinked and unchecked. The next write to that item clears the stale link.

**Hook in task deletion (TaskRepository):**
- Inside the `deleteTask` transaction, before the row is deleted: `UPDATE list_items SET linked_task_id = NULL, checked_at = :task.completedAt, updated_at = :now WHERE linked_task_id = :id`. The item keeps the state it last showed.
- At the end of the `editTask` and `deleteTask` transactions, a sweep clears links to rows that series paths removed. Those rows are unfinished, so the item becomes unchecked.

## 4. Repository and operations contract

New shared domain package `app.dayflow.lists`:
- IDs: `ListId`, `ListItemId`, `TripId`, `TripItemId` (UUID value classes).
- Stable-ID enums: `ListKind`, `TripPhase`.
- Models: `ItemList`, `ListSummary(list, itemCount, tripPhase?)`, `ListItem(id, title, position, checkedAt, link: LinkedTask?)`, `LinkedTask(taskId, weekStart?, completedAt?)`, `ListDetail(list, items, trip: Trip?)`, `Trip(id, phase, items: List<TripItem>)`, `TripItem(id, sourceItemId?, title, skipped, boughtAt)`.
- Shared validation: `validateListText` (trim, nonblank, at most 200 code points; reuses the D-11 counting).

`app.dayflow.data.ListOperations` is the interface. `ListRepository(database, clock, newId)` implements it using `ListDao` plus `TaskDao` (for scheduling and linked completion). Contract rules:
- The API takes IDs and text, never snapshots.
- Every write is one immediate transaction with its read-back.
- Storage errors are thrown. Preconditions throw `IllegalArgumentException` before any write.
- A no-op returns `Unchanged` and writes nothing.
- It never reads a time zone.

```kotlin
interface ListOperations {
    fun observeLists(): Flow<List<ListSummary>>
    fun observeList(id: ListId): Flow<ListDetail?>
    fun observeImportCandidates(): Flow<List<Task>>          // per Q5
    suspend fun createList(name: String, kind: ListKind): ListResult       // Created | Rejected
    suspend fun renameList(id: ListId, name: String): ListResult           // Updated | Unchanged | Rejected | NotFound
    suspend fun deleteList(id: ListId): ListResult                         // Deleted | NotFound; items + trip removed, tasks untouched
    suspend fun addItem(listId: ListId, title: String): ItemResult         // appended at end
    suspend fun editItem(id: ListItemId, title: String): ItemResult
    suspend fun deleteItem(id: ListItemId): ItemResult                     // linked task untouched
    suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult
    suspend fun setItemChecked(id: ListItemId, checked: Boolean): ItemResult
    suspend fun scheduleItem(id: ListItemId, category: Category, week: WeekStart): ScheduleResult
    suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult // (added, skippedDuplicates, missing)
    suspend fun startTrip(listId: ListId): TripResult                      // Started | AlreadyActive(existing)
    suspend fun setTripItemSkipped(id: TripItemId, skipped: Boolean): TripResult
    suspend fun addTripExtra(tripId: TripId, title: String): TripResult
    suspend fun removeTripExtra(id: TripItemId): TripResult                // extras only
    suspend fun setTripPhase(tripId: TripId, phase: TripPhase): TripResult
    suspend fun setTripItemBought(id: TripItemId, bought: Boolean): TripResult
    suspend fun finishTrip(tripId: TripId): TripResult                     // deletes trip rows only
}
```

Key semantics:
- **`scheduleItem`** reads the item inside the transaction.
  - If it is linked to an existing task, it returns `AlreadyScheduled(task)` and writes nothing. This is the duplicate-scheduling guard.
  - Otherwise it validates with `validateTaskInput` and inserts one task: the item's title, the chosen category and week, no notes, deadline, repeat or reminder, and a new `TaskId`. It sets `linked_task_id` and clears `checked_at`.
  - Preconditions: the list kind is `list`, and the item exists (otherwise `ItemNotFound`).
- **`setItemChecked` on a linked item** completes or reopens the task using the existing `TaskDao.markCompleted` / `markIncomplete` statements. That keeps D-17 no-ops and the `reopened_at` rule (P-29). The reminder runtime picks up the change through its existing observation.
- **`setItemChecked`** applies only to unlinked items in `list`-kind lists. Checklist items have no check state outside a trip.
- **`startTrip`** snapshots every item of the checklist in list order with `skipped = 0` (Q2), phase `preparing`. A second call returns the active trip.
- **`addFromTasks`** appends titles as unlinked items in one transaction and never writes `tasks`. Duplicate handling depends on Q5.
- **Storage factory.** `createDayflowStorage(context, clock): DayflowStorage(tasks, lists)` shares one `DayflowDatabase`. `DayflowApplication` holds it. `TaskOperations` is **unchanged**, so `FakeTaskOperations` and the parity test are untouched.

## 5. ViewModel, UI states and navigation

**Planner (small additions):**
- `PlannerDestination.Lists`.
- `openLists()`, guarded like `navigate`.
- `openTaskInPlace(id)`: reads the task and opens the editor over the current destination without navigating. If the task is missing, it shows "This task no longer exists." (`OpenedTaskMissing`).
- `showTaskInWeek(week, category, taskId)`: the existing SavedToWeek Show path.
- Shortcut `PlannerShortcut.Lists`, labelled "Lists" with a Material outlined `checklist` icon in `PlannerIcons`. The icon is copied path data with a source comment, as in P-12. Placement is after History [AD].

**`ListsViewModel` (new, shared)** is built in `App` with `viewModel { ListsViewModel(lists, Clock.System, TimeZone::currentSystemDefault) }`. It observes for its lifetime. Its `ListsUiState` holds:
- `screen`: `Overview | Detail(listId) | Import(listId)`
- `lists`: Loading / Loaded / Failed
- `detail`: Loading / Loaded(ListDetail) / Missing / Failed
- dialogs: `newList` (name, kind), `rename`, `deleteListConfirm`, `itemEdit`, `deleteItemConfirm`, `finishTripConfirm`
- `schedule`: `ChooseCategory(itemId) | ChooseWeek(itemId, category, week, isBusy)`
- `quickAddText`, `isAdding`, `importSelection`
- `pending: Set<id>`, which disables a row while its write is in flight
- `message`: one-shot snackbar with an id

All writes are guarded against duplicate taps, never optimistic, and failures offer Retry, following the planner's patterns.

**Navigation and Back:**
- The Lists chip opens Overview.
- Back from Import goes to Detail, from Detail to Overview, and from Overview calls `planner.returnToWeek()`. The view state survives rotation but not process death (D-25).
- Trip resume comes from the database. A checklist with an active trip opens straight on the trip [AD]. The Overview row shows "Trip in progress" [AD].
- The editor opened from a list item closes back to the list.
- `App` shows both ViewModels' messages through the one `SnackbarHostState`.

**Screens.** All use the `ListScreen` frame: Damson bar with Back and title over the Iris panel.
- **Overview**, title "Lists". Rows show the name and "List · 5 items" / "Shopping list · 3 items · Trip in progress" [AD]. A row menu offers Rename and Delete. A round plus FAB, "New list", opens a dialog with the name and the kind choice. Empty state copy [AD].
- **Persistent list detail**, title = list name.
  - Checkbox rows (square, Damson when checked).
  - Checked unlinked items, and linked items whose task is complete, move to a collapsed "Done (N)" section [AD].
  - A linked item shows "Scheduled · 14–20 Dec" or "Scheduled · Inbox" [AD].
  - The row menu offers "Schedule as task" (unchecked unlinked items only [AD]) or "Open task", plus Edit, Move up, Move down and Delete.
  - A row tap edits the title [AD].
  - Swipe right to left deletes and left to right toggles, reusing `SwipeActionRow` and P-15 [AD].
  - A drag handle reorders, with Move up/down as menu and accessibility actions [AD].
  - "Add from tasks" text button at the top [AD]. A quick-add field pinned at the bottom keeps focus for the next item [AD].
- **Checklist detail (no trip).** Same editing as above, without checkboxes or scheduling. A pinned full-width primary button reads "Start shopping trip" (shopping kind) or a neutral "Start checklist" (checklist kind) [AD copy].
- **Trip, preparing.** Every snapshot row has a selected checkbox. A whole-row tap toggles "Skip for this trip". Extras show "Just this trip" and can be removed. There is an "Add extra" field. The pinned bottom row offers "Start shopping" (neutral: "Start") [AD].
- **Trip, in progress.** Only rows that are not skipped. A row of at least 56 dp; a whole-row tap toggles bought; bought rows sink to "Bought (N)" (neutral "Done (N)"). "Add extra" stays available. "Change items" returns to preparation and keeps the bought marks. Pinned "Finish trip" asks for confirmation only when chosen items are still unbought ("1 item not bought") [AD].
- **Checklist editing during a trip.** Unavailable while a trip is active (Q6).
- **Schedule as task** (Q3, option A): the D-27 category sheet, then the week chooser. The chooser is reused with its title and button as parameters: "Schedule in week" / "Schedule". The result snackbar reads "Scheduled in {range}" with Show [AD].
- **Import**, title "Add from tasks". Rows are grouped Inbox first, then weeks. Each row has a selection checkbox named "Select “{title}”" (Review pattern). Nothing is preselected. A pinned "Add N to list" button. Snackbar "Added N items" plus ", M already on the list" [AD].

**Delete dialogs.**
- The task dialog keeps the exact D-30 text.
- Item deletion: "Are you sure you want to delete?" plus, for a linked item, "The scheduled task stays in your planner." [AD]
- List deletion: "Delete “{name}”? Its items will be deleted. Scheduled tasks stay in your planner." [AD]

**Design mapping (pending targets, not current behaviour).**

| Area | DESIGN.md section |
| --- | --- |
| Shared frame | "Inbox, Review, History and week chooser" |
| Chips | Weekly planner shortcut row (S-05/P-26) |
| Rows, checkbox, struck-through legible text, 52/56 dp rows, inset rules | Weekly planner task row / "Color, type and dimensions" |
| FAB and pinned full-width actions | Add button / editor pinned bottom actions |
| Swipe | "Interaction and feedback" |
| 640 dp centring, 200% text, 360 dp, landscape, dark theme, keyboard open, meaningful names, a tap path for each swipe | "Adaptation and design acceptance" |

## 6. Acceptance criteria

These continue the numbering in V1_SPEC. "No task change" means the `tasks` row count, every ID and every field including `updated_at` are equal, and the planner counts, Inbox N, Review N, due overview and History are unchanged.

- **AC-57 (extends AC-34).** Every week shows a "Lists" chip. It opens Lists, and Back returns to the same week. The Inbox, Review and History chips and the Add path (AC-15) are unchanged. A cold launch still opens the weekly planner (D-01).
- **AC-58.** Create a list with a name and a kind. A blank or over-200-code-point name is rejected inline and the text is kept. Rename persists across restart. Delete asks for confirmation and removes the list, its items and any trip, with no task change.
- **AC-59.** Add appends an item. Edit, delete (confirmed) and reorder (drag, Move up/down) work. Order and titles persist across restart. Invalid titles are rejected with the text kept. Rapid Add taps create one item.
- **AC-60.** Every list, item, trip and import action changes no task. The one exception is AC-64.
- **AC-61.** Checking and unchecking an unlinked item persists across restart and date changes. Items stay on the list in every week.
- **AC-62.** "Schedule as task", then a category, then a week, creates exactly one task: the item's title, that category and week, no notes, deadline, repeat or reminder. The item shows its linked week. The planner count for that week and category rises by exactly one. Show opens that week and reveals the task.
- **AC-63 (duplicate scheduling).** A linked item offers "Open task", which opens the existing task's editor over the list. `scheduleItem` on a linked item, through rapid double confirms or a stale screen, returns the existing task and creates no row.
- **AC-64 (completion; AC-07, AC-43/44, AC-49).** Completing the linked task from the week, the due overview, the Inbox, the editor or a swipe shows the item checked, and reopening shows it unchecked. Checking the item completes the task: the count updates, a History entry appears and the reminder is cancelled. Unchecking reopens it and sets `reopenedAt`.
- **AC-65 (deletion; AC-09 unchanged).** Deleting a linked task leaves the item on its list, unlinked, with the task's last completion state, and "Schedule as task" is offered again. A linked task removed by a series operation leaves the item unlinked and unchecked. Deleting a linked item or its list leaves the task unchanged.
- **AC-66.** Starting a trip shows preparation with every item selected in list order (Q2). A tap marks "Skip for this trip". Extras can be added and removed and are marked as one-off. Starting shopping shows only the selected items and extras.
- **AC-67.** In shopping, a row tap toggles bought. Skipped and bought are stored separately: a skipped item never appears in shopping and cannot be bought. "Change items" keeps the bought marks.
- **AC-68 (persistence).** Phase, skips, extras and bought marks survive force-stop, process death and reboot. Reopening the checklist resumes the same trip ID. Starting while a trip is active resumes it and creates no second trip.
- **AC-69 (finish).** Finishing deletes the trip. The reusable items keep their IDs, titles, order and count, with no bought marks and no extras. The next trip preselects every usual item again.
- **AC-70 (wording).** Shopping-kind checklists say "Start shopping trip", "Bought" and "Finish trip". Checklist-kind lists use neutral copy, with no "shopping" or "bought" text anywhere.
- **AC-71 (import).** The picker lists the candidates of Q5 with nothing preselected. Confirming appends the selected titles as unlinked items in one transaction, with duplicate handling per Q5. Every original task keeps every field: deadline, series link, occurrence date, reminder, `completedAt`, `reopenedAt`, `updatedAt`. No task is deleted and the scheduled reminders are unchanged.
- **AC-72 (migration; AC-55 pattern).** v4→v5, plus v1, v2 and v3 through to v5, keep every task and series row, field and ID. The four new tables exist and are empty. `5.json` is committed. The migration is the generated `AutoMigration(4, 5)` with destructive fallback off. A newer-version file is not wiped.
- **AC-73 (AC-10, AC-52).** The merged manifest has no `INTERNET` permission. Every Lists flow works offline and survives a restart.
- **AC-74 (accessibility).** Targets are at least 48 dp; trip rows at least 56 dp. Spoken names include "Bread, selected for this trip", "Skip “Yogurt” for this trip" and "Mark “Bread” bought". Reorder has non-drag actions. Layout holds at 200% text, 360 dp width, landscape with the keyboard open on quick-add, and dark theme.
- **AC-75 (emulator example 1, verbatim).** "Create “Usual groceries” with bread, eggs, and yogurt. Start a trip, skip yogurt, add coffee just for today, and check off bread. Close and reopen Dayflow, resume the same trip, and finish it. Start a second trip: bread, eggs, and yogurt are available and unchecked, coffee is absent, and no grocery tasks appeared in the planner."
- **AC-76 (emulator example 2, verbatim).** "Create “Dayflow features,” add two ideas, and schedule one into next week. Confirm that exactly one planner task exists, the other idea stays list-only, and completing and reopening the linked task updates the roadmap item."

## 7. Code map and ownership

Implementer A and implementer B have disjoint files. The test writer owns the test files except the one line noted under B.

**Implementer A (data and wiring):**
- `commonMain/.../lists/ListModels.kt`, `lists/ListValidation.kt`, `lists/ListResults.kt`
- `data/ListOperations.kt`, `data/ListEntities.kt` (4 entities), `data/ListDao.kt`, `data/ListMapping.kt`, `data/ListRepository.kt`
- `data/DayflowDatabase.kt` (v5, entities, `AutoMigration(4,5)`, `listDao()`)
- `data/TaskRepository.kt` (deleteTask detach and the sweep)
- `composeApp/schemas/.../5.json` (generated)
- `androidMain/.../data/AndroidTaskStorage.kt` (`createDayflowStorage`)
- `androidApp/.../DayflowApplication.kt`, `MainActivity.kt` (passes `lists`)

**Implementer B (UI):**
- New: `commonMain/.../lists/ui/ListsViewModel.kt`, `ListsUiState.kt`, `ListsRows.kt` (pure row builders), `ListsText.kt`, `ListsOverviewScreen.kt`, `ListDetailScreen.kt`, `TripScreen.kt`, `ImportTasksScreen.kt`, `ListDialogs.kt`, `ReorderableList.kt`
- Edited: `App.kt`, `planner/PlannerUiState.kt`, `WeeklyPlannerViewModel.kt`, `PlannerRows.kt`, `PlannerText.kt`, `WeeklyPlannerScreen.kt`, `PlannerIcons.kt`, `WeekChooserSheet.kt` and `CategoryChooserSheet.kt` (title and button parameters only)
- `androidDeviceTest/.../AcceptanceSupport.kt`: the one line that passes the fake `lists`. B owns it so the build stays green at B's join.

**Test writer:**
- commonTest: `testing/FakeListOperations.kt`, `lists/ListValidationTest.kt`, `lists/ui/ListsRowsTest.kt`, `lists/ui/ListsViewModelTest.kt`, planner shortcut and `openTaskInPlace` tests
- androidHostTest: `data/ListRepositoryTest.kt`, `ListTripRepositoryTest.kt`, `ListLinkedTaskTest.kt` (duplicate scheduling, linked deletion both ways, series-path sweep, completion both ways, reopenedAt), `ListPersistenceTest.kt` (mid-trip, close and reopen the DB file), `ListMigrationV5Test.kt` (a v4 fixture built from `4.json`)

**Frozen interfaces:**
- the `ListOperations` signature and models in section 4
- `App(tasks, lists, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`
- the planner methods `openLists`, `openTaskInPlace(TaskId)`, `showTaskInWeek(WeekStart, Category, TaskId)`

**Join points:**
- **J1:** A commits the models and the interface. B and the test writer may start from the plan text before that.
- **J2:** A's repository and `5.json` land, so host DB tests can run.
- **J3:** the full build is green with A, B and the tests together. Then review, docs and the device route.

## 8. Implementation steps

1. **Finalize the plan.** Record the owner's answers to section 9 as D-42 onward. D-42 is the scope change (owner-approved, prompt 001).
2. **A, models and interface:** domain models, validation and the `ListOperations` interface (J1).
3. **A, schema and repository:** entities, DAO, `DayflowDatabase` v5, `AutoMigration(4,5)`. Build to export `5.json` and check that its diff adds only the four tables. Then `ListRepository`, the TaskRepository detach and sweep, the storage factory, and the Application/Activity wiring (J2).
4. **B, in parallel from J1:** planner destination, chip, `openTaskInPlace`, `showTaskInWeek`, the sheet parameters, `ListsViewModel` and the screens, the `App` wiring and the harness line.
5. **Test writer, in parallel:** fake and ViewModel tests from J1; repository, migration and persistence tests from J2.
6. **J3:** full build, then independent code review and fixes.
7. **Documentation (doc writer):**
   - DECISIONS: D-42 onward, P-30 (schema v5, hash), P-31 (Lists UI defaults).
   - ROADMAP: the v1.1 row gains Lists. The "Dedicated shopping lists" backlog row is resolved. Clarify what remains of the v3 "Projects/lists" entry.
   - PRODUCT_SPEC: v1.1 section and scope boundary with the exclusions.
   - V1_SPEC: new "Lists (AC-57 to AC-76)" subsection, "Not in v1.1", release boundary.
   - DATA_MODEL: tables, link rules, migration 4→5.
   - ARCHITECTURE: ListRepository, ListsViewModel, destinations, storage factory.
   - DESIGN: a Lists section, the shortcut row, status.
   - AGENTS.md scope sentence and CLAUDE.md summary, kept consistent. README only if commands or feature text change.
8. **Device route and audit evidence**, then the PR to `main`, ready once the three required checks pass on the final head. Leave it unmerged.

## 9. Questions for the owner (answers change scope, data or UX)

1. **List kinds.**
   - (A) Three kinds chosen at creation and fixed afterwards: List, Shopping list, Checklist.
   - (B) Two kinds, List and Checklist, with a "use shopping wording" switch on each checklist.
   - (C) Every list can do everything (check-off, scheduling, trips), with a wording switch.
   - **Recommended: A.**
2. **Usual items.**
   - (A) Every item on a checklist is usual and starts selected.
   - (B) Each item has a "usual" flag, so occasional items stay on the list but start unselected (adds a column and a control).
   - **Recommended: A.**
3. **"Schedule as task" flow.**
   - (A) Category sheet, then week chooser; the task is created directly with the item's title only (deadline or reminder can be added later in the editor).
   - (B) Category sheet, then the full task editor prefilled; Save creates and links the task (allows deadline, reminder, repeat or Inbox, and touches the editor's save path).
   - **Recommended: A.**
4. **Deletion protection.**
   - (A) Nothing cascades. The task delete dialog stays exactly as D-30. A deleted task leaves the item unlinked with its last shown state. The item and list dialogs say the task stays.
   - (B) As A, plus a line on the task dialog naming the list (changes confirmed D-30 copy).
   - (C) Deleting a linked task also checks the item off.
   - **Recommended: A.**
5. **Import candidates and duplicates.**
   - (A) Unfinished tasks only (Inbox and all weeks). Identical titles (after trimming) collapse to one item, and titles already on the list are skipped and counted.
   - (B) All tasks including completed, deduplicated the same way.
   - (C) Unfinished only, with no deduplication.
   - **Recommended: A.**
6. **Editing a checklist during an active trip.**
   - (A) Locked until Finish; use extras meanwhile.
   - (B) Editable; changes apply from the next trip (the snapshot already allows this).
   - (C) Editable, and changes also flow into the current trip.
   - **Recommended: A.** B can follow later with no schema change.

## 10. Verification

**Host tests.** Run the README's full mobile build, the same as CI's Android checks: host tests, lint, `checkSharedSources`. It must include the new suites and the existing migration suites (`TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test` now upgrade to v5). Required regression coverage:
- persistence: a trip mid-shopping across a database close and reopen
- duplicate scheduling: sequential calls and two concurrent calls create one task
- linked-item deletion both ways, including the series-path sweep
- the data-preserving v4→v5 migration with a fixture holding a series, completed rows, reminders and `reopened_at`

**Room schema.** Commit the generated `5.json` and record its identity hash. The CI schema-consistency check must pass. Review the diff: only new tables.

**Emulator (smallest meaningful route).**
- **API 36, required:**
  - In-place upgrade: install the current `main` build (v4), create a one-off task, a weekly series with a reminder, a completed task and an Inbox task. Install this branch over it. Every task is intact and Lists works.
  - AC-75: "close and reopen" is a Recents swipe plus a force-stop. Then repeat the resume after `adb reboot`.
  - AC-76.
  - Spot checks of the trip and list screens at 200% text, in dark theme and with the keyboard open on quick-add.
  - Evidence: screenshots, plus a debug `run-as` copy of the DB that shows the task count before and after.
- **API 26, recommended:** AC-75 only. Lists use no platform API.
- **Not covered:** spoken TalkBack (still deferred).

**CI.** The three required checks (`Android checks`, `Workflow tooling checks (Linux)`, `Workflow tooling checks (Windows)`) must pass on the final PR head.

## 11. Risks and rollback

- **Downgrade.** Once a device is on v5, an older APK cannot open its database (no destructive fallback). Reverting after the owner installs it means shipping a forward fix or reinstalling and losing data. Keep v5 on emulators until acceptance, and say so in the PR.
- **Two ViewModels, one snackbar host and the editor over Lists.** Watch message ordering and the Back guards: `navigate` is ignored while the editor or a dialog is open.
- **Drag reorder in `commonMain` without a library.** It may conflict with `SwipeActionRow` gestures. Move up/down actions are the guaranteed path. If drag is unstable, ship actions only and record it.
- **Dangling links from series paths.** These are covered by the sweep plus tolerant reads. A linked task that later gains a repeat links only its original row; this is a documented limitation.
- **Item queries join `tasks`.** They re-emit on any task change; mitigated with `distinctUntilChanged`.
- **Duplicated task-insert code.** `ListRepository` duplicates a small non-repeating insert. Validation stays shared (`validateTaskInput`). Covered by tests that compare the result with `createTask` output.
- **Scope growth in the trial milestone and many documents to update.** The doc writer must keep AGENTS.md and CLAUDE.md consistent and must not report defaults as approved.

---

**Open gaps for the coordinator:**
- I did not confirm whether `FakeListOperations` in commonTest is visible to `androidDeviceTest`. Check how `FakeTaskOperations` reaches `AcceptanceSupport.kt` before assigning that line.
- I did not read the trial-readiness plan files. The shape above follows the brief.
- Exact Gradle commands come from the README, which I did not open.
