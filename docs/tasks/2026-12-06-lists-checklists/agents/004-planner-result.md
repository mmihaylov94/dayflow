**Outcome.** Revision 003 is below. Read it together with plan 002. It covers all ten accepted dispositions and changes only §3, §4, §5, §6, §7 and §9. The only change to the §4 interface is the semantics of `setTripItemSkipped`, which disposition 5 asks for. Acceptance criteria stay numbered AC-57 to AC-77, and none are added or removed.

I found two small mismatches between the dispositions and plan 002; the amendment settles both (see the end).

---

# Plan 003: amendment to plan 002 (critique corrections)

Applies on top of `plans/002-final.md`. Sections not listed here are unchanged. Dispositions come from `reviews/001-plan.md`, numbered 1–10.

## §3 Data model and schema v5

**Replace the "Task-deletion hook (in `TaskRepository`)" bullets with:**
- **Task-deletion hook (in `TaskRepository`), disposition 9.** Inside the `deleteTask` transaction, before the row is deleted, run `UPDATE list_items SET linked_task_id = NULL, checked_at = :task.completedAt, updated_at = :now WHERE linked_task_id = :id`. The item keeps the state it last showed (answer 4).
  - There is no sweep in `editTask` or anywhere else. `editTask` is not changed.
  - A link left dangling by a series operation is handled only by the tolerant read in "Reading links": the item shows as unlinked and unchecked, and the next write to that item clears the stored link.

## §4 Repository and operations contract

**In "Semantics", replace the `scheduleItem` bullet's first sub-bullet with:**
- If the item is linked to an existing task, return `AlreadyScheduled(task)` and write nothing. This is the guard against duplicate scheduling. How the UI reacts is in §5 (disposition 4).

**Also in "Semantics", add after the `startTrip` bullet:**
- **Skip and bought (disposition 5, [AD]).** `setTripItemSkipped(id, true)` on a bought row sets `skipped = 1` and clears `bought_at` in the same write. Skip wins, so a row is never both skipped and bought. `setTripItemSkipped(id, false)` leaves `bought_at` NULL. `setTripItemBought(id, true)` on a skipped row still fails a precondition before any write. Extras follow the same rules.

## §5 ViewModel, UI states and navigation

**In "List detail", replace the row-menu bullet with:**
- The row menu offers "Schedule as task" on **every unlinked item, checked or not** (disposition 2), or "Open task" on a linked item. It then offers Edit, Move up, Move down and Delete. Scheduling a checked item clears its check (§4), so the item leaves "Done (N)" and shows its linked week.

**Replace the "Schedule as task" screen bullet with:**
- **Schedule as task (answer 3).**
  - The D-27 category sheet comes first, then the week chooser with the title "Schedule in week" and the button "Schedule".
  - On `Scheduled(task)`, the flow closes and the snackbar reads "Scheduled in {range}" with Show [AD].
  - On `AlreadyScheduled(task)` (disposition 4), `ListsViewModel` closes the flow and asks `App` to call `planner.openTaskInPlace(task.id)`, so the existing task's editor opens over the list. This happens only if Lists is still shown and the flow is the one that made the request; otherwise nothing opens.
  - `ItemNotFound` closes the flow and shows "This item no longer exists." [AD].

**In "Navigation and Back", add:**
- **`ListsViewModel.reset()` (disposition 10).**
  - It clears every transient state: new-list, rename, delete, item-edit and finish-trip dialogs, the schedule flow, the import selection and the quick-add text. It sets `screen` to Overview.
  - Observed data (`lists`, `detail` re-observed on the next open) and writes already in flight are kept. A result that arrives after `reset()` may only post a snackbar message.
  - `App` calls `reset()` whenever the planner's destination changes from `Lists` to anything else: Back to the week, a reminder tap, or Show on a message.

## §6 Acceptance criteria

**Replace AC-60 with:**
- **AC-60.** No list, item, trip or import action changes any task, except AC-62 (scheduling inserts exactly one task) and AC-64 (checking a linked item completes or reopens its task).

**Replace AC-63 with:**
- **AC-63 (duplicate scheduling).**
  - A linked item offers "Open task", which opens the existing task's editor over the list.
  - Calling `scheduleItem` on a linked item (rapid double confirms, a stale screen, concurrent calls) returns the existing task and creates no row.
  - When the UI receives that result, it closes the schedule flow and opens the existing task's editor over the list.

**Replace AC-65 with:**
- **AC-65 (deletion; AC-09 unchanged).**
  - Deleting a linked task (D-30 dialog, unchanged) leaves the item on its list, unlinked, with the task's last completion state, checked or unchecked. "Schedule as task" is offered on it in both cases.
  - A link whose task row no longer exists (dangling, for example after a series operation) shows as unlinked and unchecked and offers "Schedule as task". The next write to that item clears the stored link.
  - Deleting a linked item, or its list, leaves every field of the task unchanged.
  - Both of those dialogs say that the task stays.

**Replace AC-67 with:**
- **AC-67.**
  - While shopping, tapping a row toggles bought.
  - Skipped and bought are stored separately: a skipped item never appears while shopping and cannot be bought.
  - "Change items" returns to preparation and keeps the bought marks. Skipping a bought item there clears its bought mark [AD], so no row is ever both.

**Replace AC-73's last sentence with:**
- The upgrade is the generated `AutoMigration(4, 5)` with destructive fallback off. A file stamped with a newer version (6) fails to open with Room's missing-migration (downgrade) error and keeps every row.

## §7 Code map and ownership

**Implementer A, replace the last bullet with:**
- `androidMain/.../data/AndroidTaskStorage.kt` (`createDayflowStorage`) and `androidApp/.../DayflowApplication.kt`. `DayflowApplication` keeps `taskRepository` and adds `val listRepository: ListRepository`, both from one shared `DayflowDatabase`. **A does not edit `MainActivity.kt`.**

**Implementer B:**
- Replace "`WeekChooserSheet.kt` and `CategoryChooserSheet.kt` get title and button parameters only" with:
  - `WeekChooserSheet(week: WeekStart, isBusy: Boolean, title: String, confirmText: String, currentWeek, onPreviousWeek, onNextWeek, onSelectWeek, onConfirm, onDismiss)` (disposition 3). The Inbox and Review call sites pass `chooser.week`, `chooser.isMoving`, `PlannerText.MOVE_TO_WEEK` and the existing Move or Moving… text.
  - `CategoryChooserSheet` gets a title parameter only.
- Add `androidApp/.../MainActivity.kt`: only the `App(...)` call changes. It passes `lists = (application as DayflowApplication).listRepository` (disposition 7).
- Add `App.kt`: calls `listsViewModel.reset()` when the destination leaves `Lists`, and routes `AlreadyScheduled` to `planner.openTaskInPlace` (dispositions 4 and 10).
- Replace the `AcceptanceSupport.kt` bullet with: `androidDeviceTest/.../AcceptanceSupport.kt`, one line passing `FakeListOperations()` (the fake is owned by the test writer).

**Test writer, add:**
- `androidHostTest/.../data/TaskMigrationV3Test.kt` (disposition 1):
  - Change the newer-version sentinel at lines 411-412 from 5 to 6 and fix the comment.
  - Assert the specific failure: Room's `IllegalStateException` for a missing migration from 6 to 5, matched on type and the migration versions in the message, plus the unchanged row count.
  - Grep the other host suites (`TaskMigrationTest`, `TaskMigrationV4Test`, `TaskStoragePersistenceTest`, `TaskRepositoryTest`, `TaskSeriesChainTest`) for any other hard-coded "current + 1" version and fix it the same way.
- `androidHostTest/.../data/ListOperationsParityTest.kt` (disposition 8): the same scenarios run against `FakeListOperations` and `ListRepository`:
  - duplicate scheduling (second call returns `AlreadyScheduled`, one task);
  - trip lock (item add, edit, delete, move and import rejected while a trip is active);
  - skip clears bought;
  - import deduplication (collapse within a selection, skip against the list, counts).
- In `ListTripRepositoryTest.kt`: one test that skipping a bought row clears `bought_at`, and one that buying a skipped row fails the precondition with no write.
- In `ListLinkedTaskTest.kt`:
  - Replace "the series-operation sweep" with a tolerant-read test: insert a `list_items` row directly in the database with a `linked_task_id` that has no task. It reads as unlinked and unchecked and accepts `scheduleItem`, which overwrites the link.
  - Add a test that scheduling a checked unlinked item works and clears the check.
- In `lists/ui/ListsViewModelTest.kt`:
  - `AlreadyScheduled` closes the flow and emits the open-task request (disposition 4).
  - `reset()` clears every dialog and sheet and returns to Overview, while keeping observed data (disposition 10).

**Replace "Join points" with:**
- **J1.** A commits the models and the interface. B and the test writer may start from the plan before that.
- **J2.** A's repository, DAO and `5.json` land, so the database-backed host tests can run (`:composeApp:testAndroidHostTest`).
- **J3.** A, B and the test writer have all landed. **This is the first point where the full `.\gradlew.bat build` is expected to be green.** It needs `MainActivity` and `App` (B), `DayflowApplication` (A), and `AcceptanceSupport` with `FakeListOperations` (B and the test writer). Review, docs and the device route follow.

## §9 Verification

**In "Host checks", replace the sentence about existing migration suites with:**
- The existing migration suites (`TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`) now upgrade to v5. "Green" is not enough here: the newer-version test must stamp version 6 and fail with the downgrade (missing-migration) error, as AC-73 requires.

**Add to the required regression coverage:**
- skip clears bought;
- the tolerant read of a dangling link;
- the `ListOperationsParityTest` scenarios.

---

**Mismatches between the dispositions and plan 002, now settled:**
1. **Repository property name.** The review calls it `DayflowApplication` "exposes `lists`" in one place and `listRepository` in another. Revision 003 uses `listRepository`, which matches the existing `taskRepository`. Implementer A and B must both use that name.
2. **`DATABASE_VERSION` constant.** Disposition 1 mentions `DATABASE_VERSION + 1`, but no such constant exists: the version is a literal in `@Database(version = …)`. Adding one would mean editing A's `DayflowDatabase.kt`. Revision 003 uses the literal 6 so no new shared symbol is needed. If the coordinator wants the constant, A adds `internal const val DAYFLOW_DATABASE_VERSION = 5`, uses it in the annotation, and the test uses it plus 1.

Disposition 9 also drops the end-of-transaction sweep that plan 002 had in `deleteTask`, not only the one in `editTask`. AC-65 is reworded to say "shows as unlinked" because the stored link is no longer cleared at delete time.
