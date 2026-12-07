## D014 report (W-impl-a): data steps 3.4 to 3.6

**Outcome:** Steps 3.4–3.6 are implemented, along with the three 3.3 gaps. My files pass compiler analysis, but `compileAndroidMain` still fails as a whole because of two errors in Implementer B's in-progress planner files. So the "main compiles" done condition is not yet met. The data host tests were NOT RUN.

**Changed files** (under `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\`):
- New: `TaskCompletionWriter.kt`
- Edited: `TaskRepository.kt`, `TaskChecklistDao.kt`, `TaskChecklistEntities.kt` (doc only), `ListRepository.kt`

**Commands and results** (run from `apps/mobile`, after checking that no other Gradle client was running):
- `./gradlew :composeApp:compileAndroidMain`, run 3 times. Each run was BUILD FAILED, with errors only in B's files:
  - `planner/DeadlineConflictDialog.kt:134` ("No parameter with name 'bounds'");
  - `planner/WeeklyPlannerViewModel.kt:851` (a `when` without the `ChecklistTickFailed` branch);
  - the first run also flagged `planner/PlannerText.kt:276,303`.
- None of the errors were in `data/`, `task/` or `lists/` model files. The errors stop the build before code generation, so a code-generation problem in my files would not show yet. The first clean build will confirm that.
- `:composeApp:testAndroidHostTest --tests 'app.dayflow.data.*'`: NOT RUN, because main doesn't compile and the test source set didn't compile at my last check (D010).

**What changed:**
- **3.4, completion:** `TaskCompletionWriter` runs inside the caller's transaction and reuses `markCompleted`/`markIncomplete`.
  - Completing ticks and flags the outstanding items (U-1). Reopening unticks only the flagged items.
  - `completeTask`, `reopenTask` and `setChecklistItemChecked` all go through it.
  - I1: a tick that checks the last item flags it and completes the task. I2: an untick clears all flags and reopens a completed task. I3: a Save never completes a task.
  - I5: a Save that adds items to a completed task reopens it in the same transaction.
- **3.5, series and generation:**
  - Template items are written right after the series row at all four creation points: create, adding a repeat, restart and split.
  - A split uses the draft's mode and items when they changed in this save; otherwise it copies the old piece's.
  - `changesSeries` now includes content changes, so a checklist-only "This and following" edit takes the split path.
  - Generation, including background generation, copies the template items unchecked, only for newly inserted occurrences.
  - The orphan sweep (`deleteOrphans`) runs at the end of both delete scopes, stop, split and restart. Adding a repeat to a task that never had one deletes nothing, so it has no sweep.
- **3.6, Lists:** checking a linked List item now completes or reopens its task through the writer, so the task's checklist follows. I confirmed the kinds, `fromId("shopping")`, the import-count precedence and that no trip DAO calls remain.

**Internal interface changes** (none to `TaskOperations` or `ListOperations`):
- New `internal class TaskCompletionWriter(database)` with `complete(taskId, now): Int`, `reopen(taskId, now): Int` and `writeTicks(before, after, now)`.
- New `TaskChecklistDao.deleteOrphans(): Int`.
- Private `TaskRepository` helpers changed: `newSeries(…, contentMode = draft's)`, `split(…, contentChanged, …)` and `changesSeries(…, contentChanged)`.

**Deviations from plan 003:**
- A tick that completes the checklist of a task that is already completed doesn't flag that item, because nothing was completed by it. This case shouldn't normally happen.
- I5 is checked by "the Save inserted at least one item"; the writer's reopen does nothing on an unfinished task.
- A plain item tick doesn't change the task's `updated_at`.
- The parity gap from D010 is still open: the fake validates notes in Checklist mode, and the repository doesn't.

**Next action:** once B's planner files compile, rerun `compileAndroidMain`. Then, when the test writer's source set compiles, run the data host tests once and send failures to the right owner.
