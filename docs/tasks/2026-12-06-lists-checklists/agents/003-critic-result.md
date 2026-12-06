**Outcome:** No blocking findings. Plan 002 meets the owner's request and all six binding answers almost everywhere. Its main code claims match the source: no SQL foreign keys, `completeTask` is just `markCompleted` plus a read-back, every row-deleting path runs inside `deleteTask` or `editTask`, and writes use a single writer connection in immediate transactions. Two major findings should be fixed in the plan before the tests and the List-detail UI are written. Neither blocks Implementer A from starting on the data layer.

## Findings

**1. Major: the "newer database is not wiped" test silently stops testing anything.** Affects §9 Verification, AC-73 and the test-writer list in §7.
- **Evidence:** `TaskMigrationV3Test.kt:411-412` sets the newer version as a hardcoded number, with the comment `// current schema version (4) + 1`, then runs `it.execSQL("PRAGMA user_version = 5")` and only checks `assertFails { … }` and the row count.
- **Consequence:** at schema v5, version 5 is the current version, not a newer one. Room opens the file as current and fails on the identity hash instead (inferred from Room's behaviour; I didn't run it). `assertFails` and the row-count check still pass, so the test stays green while no longer covering the downgrade path AC-73 relies on. §9 only says the existing suites "must stay green", which this test will do without testing anything.
- **Smallest fix:** add this test to the test writer's list. Change the sentinel to 6, or to the database version + 1 if that constant is reachable, and update the comment. Ideally also assert that the failure is the downgrade failure, not just any failure.

**2. Major: "Schedule as task" is not offered again after a completed linked task is deleted, which contradicts answer 4.** Affects §5 List detail (plan line 182), §3 task-deletion hook and AC-65.
- **Evidence:** answer 4 says a deleted task "leaves the item on its list, unlinked, with its last checked state, and 'Schedule as task' is offered again". The plan's hook sets `checked_at = :task.completedAt`, but the row menu offers "Schedule as task" only on "unchecked, unlinked items only [AD]". `scheduleItem` already clears `checked_at`, so scheduling a checked item works at the repository level.
- **Consequence:** if a linked task was completed and then deleted, the item comes back checked and has no Schedule action. That breaks AC-65 as written, and the test writer will face contradictory expectations.
- **Smallest fix:** offer "Schedule as task" on every unlinked item in a List kind. Scheduling already clears the check. Drop the "unchecked" part of the [AD].

**3. Minor: the week chooser cannot be reused with only title and button parameters.** Affects §7 Implementer B (`WeekChooserSheet.kt`) and the §5 schedule state.
- **Evidence:** `WeekChooserSheet(chooser: WeekChooserState, …)` (`WeekChooserSheet.kt:42-43`) takes `WeekChooserState(val taskIds: Set<TaskId>, val week: WeekStart, val isMoving: Boolean)` (`PlannerUiState.kt:131`). The Lists flow keeps its own `ChooseWeek(itemId, category, week, isBusy)`.
- **Consequence:** B either fakes a `WeekChooserState(emptySet(), …)` or changes the sheet's signature anyway, which goes beyond what §7 settles.
- **Smallest fix:** the sheet should take `week: WeekStart` and `isBusy: Boolean` plus the title and button text. The planner call sites pass `chooser.week` and `chooser.isMoving`.

**4. Minor: a stale "Schedule" doesn't say what the UI does.** Affects §4 `scheduleItem`, §5 and AC-63.
- **Evidence:** the prompt says "Scheduling the same item again should open the existing task." The plan defines the repository result `AlreadyScheduled(task)`, but not how `ListsViewModel` reacts to it.
- **Consequence:** after a double confirm or from a stale screen, the sheet might just close or show an error instead of opening the task.
- **Smallest fix:** on `AlreadyScheduled`, close the sheet and call `planner.openTaskInPlace(task.id)`. Add one `ListsViewModelTest` case for it.

**5. Minor: skipping an item that is already bought is undefined.** Affects §4 trip semantics and AC-67.
- **Evidence:** "Change items" returns to preparation and keeps the bought marks. The repository only rejects buying a skipped row; skipping a bought row is not covered.
- **Consequence:** a row can end up both skipped and bought, which mixes the two states the owner asked to keep distinct.
- **Smallest fix:** say that `setTripItemSkipped(true)` on a bought row either throws a precondition error or clears `bought_at`. Add one repository test.

**6. Minor: AC-60 wrongly exempts only AC-64.**
- **Evidence:** "Every list, item, trip and import action causes no task change, except AC-64." But scheduling (AC-62) inserts a task.
- **Smallest fix:** change it to "except AC-62 and AC-64".

**7. Minor: build ownership is split across one signature change.** Affects §7 ownership and the join points.
- **Evidence:** `MainActivity.kt` (owned by A) must call `App(tasks, lists, …)`, whose signature changes in `App.kt` (owned by B; today's signature is at `App.kt:57-64`). `AcceptanceSupport.kt` (B) uses `FakeListOperations` (owned by the test writer).
- **Consequence:** neither A nor B can get a green `build` alone. The plan's "B owns it so the build is green at B's join" doesn't hold.
- **Smallest fix:** give the `App(...)` call change in `MainActivity` to B, and state that J3 is the first point where the full build is green.

**8. Optional: the fake reimplements repository rules with nothing checking it against the real repository.** Affects §7 test writer (`FakeListOperations`).
- **Evidence:** the fake follows "the contract, including the trip lock and import deduplication". The plan cites an existing parity test for `FakeTaskOperations` but plans none for lists.
- **Consequence:** the fake can drift from `ListRepository`, and the ViewModel tests would then check the fake's behaviour rather than the real rules.
- **Smallest fix:** either keep the fake minimal (scripted results), or run a few shared contract scenarios against both the fake and `ListRepository`.

**9. Optional: the `editTask` sweep adds shared-code risk for little gain.** Affects §3 and the TaskRepository edits.
- **Evidence:** tolerant reads already show a dangling link as unlinked and unchecked, which is exactly what the sweep writes. Linked tasks are created without a repeat. Every removal path (`deleteUnfinished*` and `clearChainFrom`, `TaskRepository.kt:312-333, 389-390, 423-424, 465, 497-511`) keeps `keepRowId`, so a linked row is probably only ever removed by `deleteTask` on itself.
- **Consequence:** the sweep adds code to the complex `editTask` path for a case the reads already handle. Its test likely needs a link seeded straight into the database, because no public API creates that state.
- **Smallest fix:** keep only the `deleteTask` UPDATE. Drop the sweep, or limit it to `deleteTask`. Test the tolerant read with a seeded dangling link.

**10. Optional: Lists dialogs can survive leaving Lists.** Affects §5 navigation.
- **Evidence:** `navigate` checks only the planner's editor and delete confirmation (`WeeklyPlannerViewModel.kt:1102-1105`), and opening a task from a reminder (`:262`) navigates away regardless.
- **Consequence:** a schedule sheet or confirm dialog left open in `ListsViewModel` reappears the next time the user opens Lists.
- **Smallest fix:** clear the transient Lists dialog state in `openLists()`, or whenever the destination leaves Lists.

## Gaps I could not check within the 12-call budget
- I did not read AGENTS.md, docs/DESIGN.md, docs/DECISIONS.md or docs/ROADMAP.md. So I haven't confirmed that D-42 is the next free decision number, that P-30 and P-31 are free, what P-15 says about swipe, or the shortcut-row rules for a fourth chip.
- I didn't read the Android reminder runtime. I only confirmed that `observeReminderCandidates` filters on `completed_at IS NULL` (`TaskDao.kt:79-80`), which supports the plan's claim that the reminder is cancelled through the existing observation.
- I didn't check whether any receiver or worker builds its own database through `createTaskRepository(context)`. If one does, there would be two Room instances and change notifications between them would be lost.
- I didn't check whether the `ListScreen` frame supports a FAB and pinned bottom actions, or the `deleteTask` transaction code beyond the lines that delete rows.
- I didn't check that `AutoMigration(4,5)` needs no spec beyond adding tables, or how `5.json` is generated.

## Blockers
None block starting implementation. Fix findings 1 and 2 in the plan before the migration tests and the List-detail UI are written. The rest can be settled during implementation.

Files referenced:
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-06-lists-checklists\agents\002-planner-result.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskMigrationV3Test.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerUiState.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt
