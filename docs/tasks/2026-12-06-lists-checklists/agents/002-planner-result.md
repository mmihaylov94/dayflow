**Outcome.** Final plan revision 002 is below and stands on its own. It includes all six owner answers. Q5 differs from my draft: import now offers every task, finished or not, with deduplication. That changes the import query, the Import screen, AC-71 and its tests. No owner questions remain. Every remaining agent default is marked [AD] for owner review. I wrote no files and ran no commands.

---

# Plan 002 (final): Lists, persistent lists and reusable checklists

Task: `docs/tasks/2026-12-06-lists-checklists/`. Branch `feat/2026-12-06-lists-checklists`, based on `origin/main` 2885467 (PR #19 merged). The owner's answers are in `clarifications.md` (2026-12-06).

## 1. Goal and exclusions

**Goal.** Add a Lists feature, reachable from the weekly planner, for two workflows:
- **Persistent lists**, such as "Dayflow features". Items stay across weeks and can be checked off directly. An item can be explicitly scheduled as one linked task.
- **Reusable checklists**, such as "Usual groceries" or packing. A trip runs through preparation, then shopping, then finish. Finishing restores the reusable list.

Users can also explicitly import the titles of selected tasks into a list. The task records this as an owner-approved change to the pre-trial scope (milestone v1.1) and updates the roadmap, specs, data model, architecture and design guide.

**Confirmed requirements (prompt 001 and owner answers):**
- The weekly planner stays home (D-01). Everything is offline, with no networking and no accounts.
- **Kinds (answer 1).** There are three kinds, chosen when a list is created and fixed afterwards: **List**, **Shopping list** and **Checklist**.
  - Only a List supports direct check-off and "Schedule as task".
  - Shopping lists and Checklists support trips.
  - A Shopping list uses shopping wording ("Start shopping trip"). A Checklist uses neutral wording.
- **Independence.** List items are independent of the Inbox and the planner. Only "Schedule as task" creates a task or changes planner counts.
- **Scheduling (answer 3).** "Schedule as task" opens the category sheet, then the week chooser, and creates the task directly with only the item's title. Scheduling the same item again opens the existing task. Completing or reopening that task shows on the item.
- **Deletion (answer 4).** Nothing cascades.
  - The task delete dialog stays exactly as in D-30.
  - Deleting a linked task leaves the item on its list, unlinked, showing the state it last showed.
  - The item and list delete dialogs say that the task stays.
- **Trips (answer 2).** Every checklist item is a usual item and starts selected. During preparation the user can quickly skip items and add one-off extras. During shopping only the chosen items show and are checked off. Skip and bought are different states.
  - The trip survives closing the app, process death and a reboot, and can be resumed.
  - Finishing restores the list: usual items are available again, there are no purchase checkmarks and there are no extras.
- **Trip lock (answer 6).** While a trip is active, the checklist's reusable items cannot be edited. Only trip extras can be added.
- **Import (answer 5).** Users explicitly select tasks and copy their titles. The candidates are **all tasks, unfinished and completed, from the Inbox and every week**.
  - Identical trimmed titles collapse to one item.
  - Titles already on the list are skipped and counted.
  - Original tasks keep everything: deadlines, recurrence, reminders, completion history.
  - Retiring old tasks is a separate user choice.
- **Design.** Iris/I2, with priority on quick selection and one-handed checking.

**Exclusions:**
- **From the prompt:** sharing, prices, budgeting, pantry inventory and automatic shopping schedules.
- **Also not built, to avoid invented features:** trip history, item notes or quantities, list colours or categories, reordering whole lists, moving items between lists, changing a list's kind, bulk delete of tasks after import, promoting an extra to a usual item, editing the reusable list during a trip, widgets, a Today screen and any new dependency.

## 2. Current behaviour (references)

All paths are under `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/` unless stated otherwise.

- **Destinations.** No lists exist. `PlannerDestination` is the enum `Week, Inbox, Review, History` (`planner/PlannerUiState.kt:100`).
- **Shortcut row.** It has three chips: Inbox N, Review N (hidden at 0) and History (`planner/PlannerRows.kt:149-182`). It is rendered as a `FlowRow`, so a fourth chip wraps (`planner/WeeklyPlannerScreen.kt:323`).
- **Screen frame.** Inbox, Review and History share the Back-and-title frame `ListScreen` (`planner/ListScreen.kt:38`).
- **Week chooser.** It hardcodes the title "Move to week" and is bound to `WeekChooserState(taskIds…)` (`planner/WeekChooserSheet.kt:42-65`).
- **App and ViewModel.** `App` builds a single `WeeklyPlannerViewModel` (1407 lines) from `TaskOperations` and picks the screen by destination. The editor is drawn over the current destination (`App.kt:66, 110-231`). `openTaskFromReminder` navigates before opening the editor (`planner/WeeklyPlannerViewModel.kt:262, 1257`).
- **Database.** It is at schema v4 with the entities `TaskEntity` and `TaskSeriesEntity` and AutoMigration 1→2→3→4 (`data/DayflowDatabase.kt:31-40`). There are no SQL foreign keys; the repository enforces links (P-17, `data/TaskEntity.kt:19`). The DAO's shared task read (`TASK_WITH_SERIES`) joins `task_series` (`data/TaskDao.kt:15-32`).
- **Deletion.** Deletion is physical, and only `deleteTask` removes completed rows (by ID, `data/TaskRepository.kt:312-333`). Series operations also delete unfinished rows (`data/TaskDao.kt:146-161`, `clearChainFrom`).
- **Storage setup.** `createTaskRepository(context)` builds its own database (`androidMain/.../data/AndroidTaskStorage.kt:29`). `DayflowApplication` holds a single `TaskRepository` (`androidApp/.../DayflowApplication.kt:33`).
- **Device test harness.** It calls `App(tasks = fake, …)` (`androidDeviceTest/.../AcceptanceSupport.kt:49`). `FakeTaskOperations` lives in commonTest (`app.dayflow.testing`), and `composeApp/build.gradle.kts:29` adds that tree to androidDeviceTest.
- **Docs.** The roadmap has "Dedicated shopping lists" as a P2 backlog item and "Projects/lists beyond categories" as a v3 P1 item (`docs/ROADMAP.md:10,23`). The scope sentence in AGENTS.md lists v1.1 without Lists (`AGENTS.md:11`).

## 3. Data model and schema v5

The database stays on Room 2.8.5. Version 5 uses a generated `AutoMigration(from = 4, to = 5)` that only creates the four new tables and their indexes; `tasks` and `task_series` are untouched. Destructive fallback stays off.

**Implementation choice: no SQL foreign keys.** This follows P-17. It avoids depending on `PRAGMA foreign_keys` and avoids foreign-key actions firing during a later rebuild of `tasks`. Instead, the repository deletes child rows inside one transaction, and reads tolerate a dangling link.

| Table | Columns | Rules |
| --- | --- | --- |
| `lists` | `id` TEXT PK (UUID), `name` TEXT NOT NULL, `kind` TEXT NOT NULL, `created_at`, `updated_at` INTEGER NOT NULL | `kind` holds the stable IDs `list`, `shopping` or `checklist`, never ordinals. It is set once at creation and never updated. `name` follows the D-11/D-12 title rule [AD]. Lists are ordered by `created_at`, then `id` [AD]. |
| `list_items` | `id` TEXT PK, `list_id` TEXT NOT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `checked_at` INTEGER NULL, `linked_task_id` TEXT NULL, `created_at`, `updated_at` | Index on (`list_id`, `position`). UNIQUE index on `linked_task_id` (any number of NULLs allowed). Positions run 0..n-1 within a list and are rewritten in one transaction on move or delete. `checked_at` is only used by unlinked items in `list`-kind lists. While an item is linked, its check state comes from `tasks.completed_at`. `linked_task_id` is only ever set in `list`-kind lists. |
| `checklist_trips` | `id` TEXT PK, `list_id` TEXT NOT NULL UNIQUE, `phase` TEXT NOT NULL, `started_at`, `updated_at` | `phase` holds the stable IDs `preparing` or `in_progress`. A list has at most one active trip. Finishing deletes the row; there is no trip history. |
| `checklist_trip_items` | `id` TEXT PK, `trip_id` TEXT NOT NULL (indexed), `source_item_id` TEXT NULL, `title` TEXT NOT NULL, `position` INTEGER NOT NULL, `skipped` INTEGER NOT NULL (0/1), `bought_at` INTEGER NULL | These rows are a snapshot taken when the trip starts. A NULL `source_item_id` marks a one-off extra. Skipped and bought are separate columns, and the repository rejects buying a skipped row. |

**Invariant: finishing is correct by construction.** Trip operations never write `list_items`. Finishing deletes the trip and its items in one transaction, so the reusable list is exactly what it was before the trip.

**Reading links.** Item reads use `LEFT JOIN tasks ON tasks.id = list_items.linked_task_id` and read `tasks.week_start` and `tasks.completed_at`. If the linked ID has no task row, the item shows as unlinked and unchecked. The next write to that item clears the stale link.

**Task-deletion hook (in `TaskRepository`):**
- Inside the `deleteTask` transaction, before the row is deleted, it runs: `UPDATE list_items SET linked_task_id = NULL, checked_at = :task.completedAt, updated_at = :now WHERE linked_task_id = :id`. The item keeps the state it last showed (answer 4).
- At the end of the `editTask` and `deleteTask` transactions, a sweep clears links to task rows that series operations removed. Those rows are always unfinished, so the item ends up unchecked.

## 4. Repository and operations contract

**Domain package.** The new shared package `app.dayflow.lists` contains:
- IDs: `ListId`, `ListItemId`, `TripId`, `TripItemId` (UUID value classes).
- Stable-ID enums: `ListKind` (`LIST`, `SHOPPING`, `CHECKLIST` ↔ `list`, `shopping`, `checklist`) and `TripPhase` (`PREPARING`, `IN_PROGRESS` ↔ `preparing`, `in_progress`).
- Models: `ItemList`, `ListSummary(list, itemCount, tripPhase?)`, `ListItem(id, title, position, checkedAt, link: LinkedTask?)`, `LinkedTask(taskId, weekStart?, completedAt?)`, `ListDetail(list, items, trip: Trip?)`, `Trip(id, phase, items: List<TripItem>)`, `TripItem(id, sourceItemId?, title, skipped, boughtAt)`.
- Shared validation `validateListText`: trims, rejects blank text and allows at most 200 code points, reusing the D-11 counting.

**Interface and repository.** `app.dayflow.data.ListOperations` is the interface. `ListRepository(database, clock, newId)` implements it using `ListDao` and `TaskDao` (for scheduling, linked completion and import candidates). Contract rules:
- It takes IDs and text, never snapshots.
- Every write runs in one immediate transaction together with its read-back.
- Storage errors are thrown.
- Preconditions throw `IllegalArgumentException` before any write.
- A no-op returns `Unchanged` and writes nothing.
- It never reads a time zone.

```kotlin
interface ListOperations {
    fun observeLists(): Flow<List<ListSummary>>
    fun observeList(id: ListId): Flow<ListDetail?>
    /** Every task, unfinished and completed, Inbox and all weeks. Reads only. */
    fun observeImportCandidates(): Flow<List<Task>>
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

**Semantics:**
- **`scheduleItem`** reads the item inside its transaction.
  - If the item is linked to an existing task, it returns `AlreadyScheduled(task)` and writes nothing. This is the guard against duplicate scheduling.
  - Otherwise it validates with `validateTaskInput` and inserts one task with the item's title, the chosen category and week, a new `TaskId`, and no notes, deadline, repeat or reminder. It sets `linked_task_id` and clears `checked_at`.
  - Preconditions: the list kind is `list`. A missing item returns `ItemNotFound`.
- **`setItemChecked` on a linked item** completes or reopens the task using the existing `TaskDao.markCompleted` / `markIncomplete` statements. This keeps the D-17 no-op rules and the `reopened_at` rule (P-29), and the reminder runtime reacts through its existing observation. On an unlinked item it applies only in `list`-kind lists; for other kinds it is a precondition failure.
- **Trip lock (answer 6).** `addItem`, `editItem`, `deleteItem` and `moveItem` on a list that has an active trip fail a precondition before writing. Renaming the list stays allowed [AD]. `deleteList` stays allowed and also discards the trip; the dialog says so [AD].
- **`startTrip`.**
  - Precondition: the kind is `shopping` or `checklist`.
  - It snapshots every item in list order with `skipped = 0` (answer 2) and sets the phase to `preparing`.
  - If a trip is already active, it returns that trip.
- **`observeImportCandidates`** is a new `TaskDao` query: `TASK_WITH_SERIES` with no filter, mapped with `toTask()`. It returns every task (answer 5).
- **`addFromTasks`** reads the selected tasks inside one transaction and writes only `list_items`, never `tasks`:
  - It trims each title (outer whitespace only, D-12).
  - It keeps the first occurrence of each identical trimmed title. Comparison is exact and case-sensitive [AD].
  - It skips titles that already match an item on the list and counts them in `skippedDuplicates`.
  - It appends the rest as unlinked items, in the order of the candidate list.
  - Missing IDs are reported in `missing`.
  - Precondition: the list has no active trip.
- **Storage setup.** `createDayflowStorage(context, clock)` returns a `DayflowStorage(tasks, lists)` that shares one `DayflowDatabase`. `DayflowApplication` holds it. **`TaskOperations` is unchanged**, so `FakeTaskOperations` and the parity test are untouched.

## 5. ViewModel, UI states and navigation

**Additions to the planner ViewModel:**
- `PlannerDestination.Lists`.
- `openLists()`, guarded like `navigate`.
- `openTaskInPlace(id)` reads the task and opens the editor over the current destination without navigating. A missing task shows "This task no longer exists." (`OpenedTaskMissing`).
- `showTaskInWeek(week, category, taskId)` reuses the existing SavedToWeek Show path.
- A new shortcut, `PlannerShortcut.Lists`: label "Lists", using a Material outlined `checklist` icon in `PlannerIcons`. The path data is copied with a source comment, as in P-12. It sits after History [AD].

**`ListsViewModel` (new, shared).** `App` builds it with `viewModel { ListsViewModel(lists, Clock.System, TimeZone::currentSystemDefault) }`, and it observes for its whole lifetime. `ListsUiState` holds:
- `screen`: `Overview | Detail(listId) | Import(listId)`.
- `lists`: Loading, Loaded or Failed. `detail`: Loading, Loaded(ListDetail), Missing or Failed.
- Dialog states: `newList` (name, kind), `rename`, `deleteListConfirm`, `itemEdit`, `deleteItemConfirm`, `finishTripConfirm`.
- `schedule`: `ChooseCategory(itemId)` or `ChooseWeek(itemId, category, week, isBusy)`.
- `quickAddText`, `isAdding`, `importCandidates` (Loading, Loaded or Failed) and `importSelection`.
- `pending: Set<id>`, which disables a row while its write is in flight.
- A one-shot `message` with an id.

Every write is guarded against duplicate taps and nothing is shown optimistically. A failure offers Retry, following the planner's existing patterns.

**Navigation and Back:**
- The Lists chip opens the Overview.
- Back goes from Import to Detail, from Detail to Overview, and from the Overview to `planner.returnToWeek()`.
- The screen survives rotation but not process death (D-25). The trip itself is restored from the database.
- A Shopping list or Checklist with an active trip opens straight on the trip [AD]. The Overview row for it shows "Trip in progress" [AD].
- The task editor, opened from an item, closes back to the list.
- `App` shows both ViewModels' messages through the one `SnackbarHostState`.

**Screens.** Every screen uses the `ListScreen` frame: the Damson bar with Back and the title, over the Iris panel.

- **Overview** (title "Lists"):
  - Rows show the name and "List · 5 items" or "Shopping list · 3 items · Trip in progress" [AD].
  - A row menu offers Rename and Delete.
  - The round plus FAB "New list" opens a dialog with a name field and a choice of List, Shopping list or Checklist, each with one line of help text [AD].
  - Empty state: "No lists yet. Create one for ideas, groceries or packing." [AD]
- **List detail** (`list` kind, title = the list name):
  - Rows have square checkboxes, Damson when checked.
  - Checked unlinked items, and linked items whose task is completed, move to a collapsed "Done (N)" section [AD].
  - A linked item shows "Scheduled · 14–20 Dec" or "Scheduled · Inbox" [AD].
  - The row menu offers "Schedule as task" (unchecked, unlinked items only [AD]) or "Open task", then Edit, Move up, Move down and Delete.
  - Tapping a row edits its title [AD].
  - Swipe right-to-left deletes and left-to-right toggles, reusing `SwipeActionRow` and P-15 [AD].
  - A drag handle reorders items, with Move up and Move down as menu and accessibility actions [AD].
  - An "Add from tasks" text button sits at the top [AD]. A quick-add field pinned at the bottom keeps focus for the next item [AD].
- **Shopping list or Checklist detail, no active trip.** Same editing as a List, without checkboxes or scheduling, and with "Add from tasks". A pinned full-width primary button reads "Start shopping trip" (Shopping list) or "Start checklist" (Checklist) [AD copy for the Checklist].
- **Trip, preparing:**
  - Every snapshot row shows a selected checkbox, and tapping anywhere on the row toggles "Skip for this trip".
  - Extras show "Just this trip" and can be removed.
  - An "Add extra" field.
  - The pinned bottom action reads "Start shopping" (Checklist: "Start") [AD].
  - Reusable items cannot be edited (answer 6).
- **Trip, in progress:**
  - Only rows that are not skipped show. Rows are at least 56 dp, and tapping anywhere on the row toggles bought.
  - Bought rows sink to "Bought (N)" (Checklist: "Done (N)").
  - "Add extra" stays available.
  - "Change items" returns to preparation and keeps the bought marks.
  - "Finish trip" (Checklist: "Finish") is pinned at the bottom. It asks for confirmation only when chosen items are still unbought, for example "1 item not bought" [AD].
- **Schedule as task (answer 3).** The D-27 category sheet comes first, then the week chooser. The chooser gets title and button parameters: "Schedule in week" and "Schedule". The resulting snackbar reads "Scheduled in {range}" with Show [AD].
- **Import (answer 5, title "Add from tasks"):**
  - Groups: "Inbox" first, then weeks from newest to oldest, each headed by its range [AD].
  - Inside a group, unfinished tasks come first, then completed ones; ties go by `createdAt`, then ID [AD].
  - A completed task's row shows its title in normal weight, with "Completed" in secondary text under it, and no strikethrough [AD].
  - A row whose trimmed title is already on the list shows "Already on the list" [AD].
  - Every row has a selection checkbox named "Select “{title}”", never a completion control (Review pattern). Nothing is preselected.
  - The pinned button reads "Add N to list".
  - The snackbar reads "Added N items", plus ", M already on the list" when some were skipped [AD].

**Delete dialogs:**
- The task dialog keeps the exact D-30 text.
- Item: "Are you sure you want to delete?" For a linked item it adds "The scheduled task stays in your planner." [AD wording]
- List: "Delete “{name}”? Its items will be deleted. Scheduled tasks stay in your planner." During a trip it adds "The trip in progress will be discarded." [AD wording]

**Design mapping.** These are visual targets for the new screens, not current behaviour.

| Area | DESIGN.md source |
| --- | --- |
| Shared frame | "Inbox, Review, History and week chooser" |
| Lists chip | Shortcut row (S-05/P-26) |
| Rows, checkbox, legible struck-through text, 52/56 dp rows, inset rules | Task row; "Color, type and dimensions" |
| FAB and pinned full-width actions | Add button; editor's pinned bottom actions; Review's pinned Move |
| Swipe | "Interaction and feedback" |
| 640 dp centring, 200% text, 360 dp, landscape, dark theme, keyboard open, meaningful names, tap path for each swipe | "Adaptation and design acceptance" |

## 6. Acceptance criteria

Numbering continues from V1_SPEC. In these criteria, "no task change" means:
- the `tasks` row count, every ID and every field (including `updated_at`) are unchanged;
- the planner counts, Inbox N, Review N, the due overview and History are unchanged.

| ID | Criterion |
| --- | --- |
| AC-57 (extends AC-34) | Every week shows a "Lists" chip. It opens Lists, and Back returns to the same week. The Inbox, Review and History chips and the Add path (AC-15) are unchanged. A cold launch still opens the weekly planner. |
| AC-58 | Creating a list takes a name and one of List, Shopping list or Checklist. The kind cannot be changed afterwards. A blank name or one over 200 code points is rejected inline and the text is kept. A rename persists across a restart. Delete asks for confirmation and removes the list, its items and any trip, with no task change. |
| AC-59 | Add appends an item. Edit, delete (confirmed) and reorder (drag or Move up/down) work. Order and titles persist across a restart. Invalid titles are rejected with the text kept. Rapid Add taps create one item. |
| AC-60 | Every list, item, trip and import action causes no task change, except AC-64. |
| AC-61 | In a List, checking and unchecking an unlinked item persists across a restart and a date change. Items stay on the list in every week. Shopping lists and Checklists have no check-off outside a trip. |
| AC-62 | In a List, "Schedule as task", then a category, then a week, creates exactly one task: the item's title, that category and week, and no notes, deadline, repeat or reminder. The item shows its linked week. The count for that week and category goes up by exactly one. Show opens that week and reveals the task. |
| AC-63 (duplicate scheduling) | A linked item offers "Open task", which opens the existing task's editor over the list. Calling `scheduleItem` on a linked item (rapid double confirms, a stale screen, concurrent calls) returns the existing task and creates no row. |
| AC-64 (completion; AC-07, AC-43/44, AC-49) | Completing the linked task from the week, the due overview, the Inbox, the editor or a swipe shows the item checked; reopening shows it unchecked. Checking the item completes the task: the count updates, a History entry appears and its reminder is cancelled. Unchecking reopens the task and sets `reopenedAt`. |
| AC-65 (deletion; AC-09 unchanged) | Deleting a linked task (D-30 dialog, unchanged) leaves the item on its list, unlinked, with the task's last completion state, and "Schedule as task" is offered again. A linked task removed by a series operation leaves the item unlinked and unchecked. Deleting a linked item, or its list, leaves the task with every field unchanged. Both dialogs say the task stays. |
| AC-66 | Starting a trip on a Shopping list or Checklist opens preparation with every item selected, in list order. A tap marks "Skip for this trip". Extras can be added and removed and are marked as one-off. Starting shopping shows only the selected items and the extras. |
| AC-67 | While shopping, a row tap toggles bought. Skipped and bought are stored separately: a skipped item never appears while shopping and cannot be bought. "Change items" keeps the bought marks. |
| AC-68 (persistence) | Phase, skips, extras and bought marks survive a force-stop, process death and a reboot. Reopening the list resumes the same trip ID. Starting while a trip is active resumes it and never creates a second one. |
| AC-69 (finish) | Finishing deletes the trip. The reusable items keep their IDs, titles, order and count, with no bought marks and no extras. The next trip preselects every item again. |
| AC-70 (trip lock) | While a trip is active, the reusable items cannot be added, edited, deleted, reordered or imported. The repository rejects each of those before writing, and the UI offers only extras. After finishing, editing works again. |
| AC-71 (import) | The picker lists every task, unfinished and completed, from the Inbox and every week, grouped Inbox first and then weeks newest first. Completed tasks are marked "Completed" and nothing is preselected. Confirming in one transaction appends the selected titles as unlinked items, in candidate order. Identical trimmed titles collapse to one item. Titles already on the list are skipped, and the snackbar counts them ("Added 2 items, 1 already on the list"). Every original task keeps every field: deadline, series link, occurrence date, reminder, `completedAt`, `reopenedAt`, `updatedAt`. No task is deleted and the scheduled reminders are unchanged. |
| AC-72 (wording) | A Shopping list says "Start shopping trip", "Bought" and "Finish trip". A Checklist uses neutral wording, with no "shopping" or "bought" text anywhere. |
| AC-73 (migration; AC-55 pattern) | Upgrading v4 to v5, and v1, v2 and v3 through to v5, keeps every task and series row, field and ID, and creates the four new tables empty. `5.json` is committed. The upgrade is the generated `AutoMigration(4, 5)`, destructive fallback is off and a file from a newer version is not wiped. |
| AC-74 (AC-10, AC-52) | The merged manifest has no `INTERNET` permission. Every Lists flow works offline and survives a restart. |
| AC-75 (accessibility) | Targets are at least 48 dp, and trip rows at least 56 dp. Example spoken names: "Bread, selected for this trip", "Skip “Yogurt” for this trip", "Mark “Bread” bought", "Select “Bread”, completed". Reordering has non-drag actions. Layout holds at 200% text, at 360 dp width, in landscape with the keyboard open on quick-add, and in dark theme. |
| AC-76 (emulator example 1, verbatim) | "Create “Usual groceries” with bread, eggs, and yogurt. Start a trip, skip yogurt, add coffee just for today, and check off bread. Close and reopen Dayflow, resume the same trip, and finish it. Start a second trip: bread, eggs, and yogurt are available and unchecked, coffee is absent, and no grocery tasks appeared in the planner." (Created as a Shopping list.) |
| AC-77 (emulator example 2, verbatim) | "Create “Dayflow features,” add two ideas, and schedule one into next week. Confirm that exactly one planner task exists, the other idea stays list-only, and completing and reopening the linked task updates the roadmap item." (Created as a List.) |

## 7. Code map and ownership

There are at most two implementers plus one test writer, and their files do not overlap.

**Implementer A (data and wiring):**
- `commonMain/.../lists/ListModels.kt`, `lists/ListValidation.kt`, `lists/ListResults.kt`.
- `data/ListOperations.kt`, `data/ListEntities.kt` (the four entities), `data/ListDao.kt`, `data/ListMapping.kt`, `data/ListRepository.kt`.
- `data/DayflowDatabase.kt`: version 5, the entities, `AutoMigration(4,5)` and `listDao()`.
- `data/TaskDao.kt`: the query for all tasks.
- `data/TaskRepository.kt`: the deleteTask detach and the sweep.
- `composeApp/schemas/app.dayflow.data.DayflowDatabase/5.json` (generated).
- `androidMain/.../data/AndroidTaskStorage.kt`: `createDayflowStorage`.
- `androidApp/.../DayflowApplication.kt` and `MainActivity.kt`: pass `lists`.

**Implementer B (UI):**
- New files: `commonMain/.../lists/ui/ListsViewModel.kt`, `ListsUiState.kt`, `ListsRows.kt` (pure builders for list, trip and import rows), `ListsText.kt`, `ListsOverviewScreen.kt`, `ListDetailScreen.kt`, `TripScreen.kt`, `ImportTasksScreen.kt`, `ListDialogs.kt`, `ReorderableList.kt`.
- Edited: `App.kt`, `planner/PlannerUiState.kt`, `WeeklyPlannerViewModel.kt`, `PlannerRows.kt`, `PlannerText.kt`, `WeeklyPlannerScreen.kt` and `PlannerIcons.kt`; `WeekChooserSheet.kt` and `CategoryChooserSheet.kt` get title and button parameters only.
- `androidDeviceTest/.../AcceptanceSupport.kt`: one line that passes `FakeListOperations()`. This is visible through the commonTest tree (`build.gradle.kts:29`). B owns it so the build is green at B's join.

**Test writer:**
- commonTest:
  - `testing/FakeListOperations.kt`, following the contract, including the trip lock and import deduplication.
  - `lists/ListValidationTest.kt`.
  - `lists/ui/ListsRowsTest.kt`: import grouping, the completed marker and "Already on the list".
  - `lists/ui/ListsViewModelTest.kt`.
  - Planner tests for the shortcut and `openTaskInPlace`.
- androidHostTest:
  - `data/ListRepositoryTest.kt`.
  - `ListTripRepositoryTest.kt`, including the trip lock.
  - `ListLinkedTaskTest.kt`: duplicate scheduling (sequential and concurrent), linked deletion both ways, the series-operation sweep, completion both ways and `reopenedAt`.
  - `ListImportTest.kt`: completed and unfinished candidates, collapsing within a selection, skipping against existing items, and originals byte-for-byte unchanged, including series and reminders.
  - `ListPersistenceTest.kt`: a trip mid-shopping across closing and reopening the database file.
  - `ListMigrationV5Test.kt`: a v4 fixture built from `4.json`, with a series, completed rows, reminders and `reopened_at`.

**Settled interfaces:**
- The `ListOperations` signature and models in section 4.
- `App(tasks, lists, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`.
- The planner methods `openLists()`, `openTaskInPlace(TaskId)` and `showTaskInWeek(WeekStart, Category, TaskId)`.

**Join points:**
- **J1.** A commits the models and the interface. B and the test writer may start from this plan before that.
- **J2.** A's repository, DAO and `5.json` land, so the database-backed host tests can run.
- **J3.** The full build is green with A, B and the tests together. Then review, docs and the device route follow.

## 8. Implementation steps

1. **A:** the domain models, validation and the `ListOperations` interface (J1).
2. **A:** the entities, DAO (including the all-tasks query), `DayflowDatabase` v5 and `AutoMigration(4,5)`. Build to export `5.json`, and check that its diff adds only the four tables. Then `ListRepository` with the trip lock and import deduplication, the TaskRepository detach and sweep, the storage factory and the Application/Activity wiring (J2).
3. **B (in parallel from J1):**
   - Planner: destination, chip, `openTaskInPlace`, `showTaskInWeek` and the sheet parameters.
   - `ListsViewModel` and the screens: Overview, List detail, checklist detail, trip preparing and in progress, Import.
   - The `App` wiring and the harness line.
4. **Test writer (in parallel):** the fake and ViewModel/row tests from J1; the repository, import, migration and persistence tests from J2.
5. **J3:** full build, an independent code review, then fixes.
6. **Documentation:**
   - **DECISIONS:**
     - New decisions D-42 to D-48: the scope change (D-42) and answers 1–6 (D-43 to D-48: kinds, usual items, scheduling flow, deletion, import, trip lock).
     - New defaults: P-30 (schema v5 and its identity hash) and P-31 (Lists UI defaults, the [AD] items).
   - **ROADMAP:**
     - The v1.1 row gains Lists.
     - The "Dedicated shopping lists" backlog row is resolved.
     - What remains of the v3 "Projects/lists" item is clarified.
   - **PRODUCT_SPEC:** the v1.1 section and the scope boundary with the exclusions.
   - **V1_SPEC:** a new "Lists (AC-57 to AC-77)" subsection, "Not in v1.1" and the release boundary.
   - **DATA_MODEL:** the tables, link rules and migration 4→5.
   - **ARCHITECTURE:** ListRepository, ListsViewModel, destinations and the storage factory.
   - **DESIGN:** a Lists section, the shortcut row and the implementation status.
   - **AGENTS.md and CLAUDE.md:** keep the scope sentence and summary consistent.
   - **README:** only if feature text or commands change.
7. **Device route:** record the evidence and the [AD] list in the audit. Then open a PR to `main`, ready once the three required checks pass on the final head, and leave it unmerged.

## 9. Verification

**Host checks** (from `apps/mobile`):
- `.\gradlew.bat build`: lint, release assemble, the shared-code check, host tests and the device-test APK compile.
- Narrow runs while iterating: `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*'`.
- The existing migration suites (`TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`) now upgrade to v5 and must stay green.
- Required regression coverage:
  - trip persistence;
  - duplicate scheduling;
  - linked-item deletion both ways;
  - import preserving the originals;
  - the data-preserving v4→v5 migration.

**Room schema:**
- Commit the generated `5.json` and record its identity hash in P-30 and DATA_MODEL.
- CI's schema-consistency check must pass.
- Review the diff: it must add only the new tables.

**Emulator.** Install with `.\gradlew.bat :androidApp:installDebug`.
- **API 36, required:**
  1. **In-place upgrade.** Install a build of current `main` (v4) and create a one-off task, a weekly series with a reminder, a completed task and an Inbox task. Install this branch over it. Every task must be intact, and Lists must work.
  2. **AC-76.** "Close and reopen" means a swipe away from Recents plus a force-stop. Then repeat the resume after `adb reboot`.
  3. **AC-77.**
  4. **Import.** Import from a completed and an unfinished task with the same title. Expect one item, and the next import reports it as already on the list.
  5. **Spot checks.** Lists, trip and import screens at 200% text, in dark theme, and with the keyboard open on quick-add.
  6. **Evidence.** Screenshots, plus a debug `run-as` copy of the database showing the task count before and after.
- **API 26, recommended:** AC-76 only. Lists use no platform API.
- **Not covered:** spoken TalkBack, which is still deferred.

**CI.** `Android checks`, `Workflow tooling checks (Linux)` and `Workflow tooling checks (Windows)` must pass on the final PR head.

## 10. Risks and rollback

- **No downgrade after v5.** Once a device is on v5, an older APK cannot open its database (no destructive fallback). Reverting after the owner installs it means either a forward fix or a reinstall that loses data. Keep v5 on emulators until acceptance, and state this in the PR.
- **Two ViewModels, one snackbar host, the editor drawn over Lists.** Message ordering and the Back guards need care: `navigate` is ignored while the editor or a dialog is open.
- **Drag reordering in `commonMain` without a library.** It may conflict with `SwipeActionRow`. Move up/down actions are the guaranteed path. If drag is unstable, ship the actions only and record that.
- **Import candidates include every task.** The list grows over time, and recurring occurrences repeat titles. Deduplication covers the result, and the size is fine at trial scale. The rows are a lazy list; a filter or search is out of scope.
- **Dangling links from series operations.** The sweep plus tolerant reads cover them. If a linked task later gains a repeat, only its original row stays linked; this is a documented limit.
- **Item reads join `tasks`.** They re-emit on any task change; `distinctUntilChanged` mitigates this.
- **`ListRepository` duplicates a small insert for a plain task.** Validation is shared through `validateTaskInput`, and a test compares the result with `createTask` output.
- **Larger trial-milestone scope and many documents.** The doc step must keep AGENTS.md and CLAUDE.md consistent and must not report [AD] defaults as approved.

---

**Remaining gaps (none block implementation):**
- **Import title matching.** Deduplication and "Already on the list" compare titles exactly and case-sensitively after trimming [AD]. "Bread" and "bread" would become two items. Flag this for the owner's review of the defaults; it is not a blocker.
- **Week labels for old weeks.** Import groups weeks newest first; how far-past weeks are labelled is left to `WeekLabels` reuse.
- **Trip-lock edges.** Renaming a list during a trip is allowed, and deleting it discards the trip [AD]. Answer 6 only covered the items, so both are listed among the defaults.
