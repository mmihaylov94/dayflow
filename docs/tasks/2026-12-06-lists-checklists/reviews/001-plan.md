# Plan critique 001: dispositions

Critic: dayflow-plan-critic (W-critic, dispatch D003), on plan 002. Exact findings: [agents/003-critic-result.md](../agents/003-critic-result.md). Dispositions by the coordinator, 2026-12-06. One critique pass; no disputed blocker, so no follow-up to the critic.

| # | Severity | Disposition | Correction / reason |
| --- | --- | --- | --- |
| 1 | Major | Accept | Test writer updates `TaskMigrationV3Test` (and any other hard-coded "current + 1" sentinel) to version 6 / `DATABASE_VERSION + 1`, and asserts the downgrade failure specifically where Room exposes it. |
| 2 | Major | Accept | "Schedule as task" is offered on every unlinked item of a List-kind list, checked or not; scheduling clears `checked_at` (already in §4). AC-65 stands. |
| 3 | Minor | Accept | `WeekChooserSheet` takes `week: WeekStart`, `isBusy: Boolean`, title and button text; planner call sites pass `chooser.week` / `chooser.isMoving`. |
| 4 | Minor | Accept | On `AlreadyScheduled`, `ListsViewModel` closes the schedule flow and calls `planner.openTaskInPlace(task.id)`; one ViewModel test. |
| 5 | Minor | Accept, resolved as "skip clears bought" | `setTripItemSkipped(true)` on a bought row clears `bought_at` in the same write (skip wins; a row is never both). `setTripItemBought(true)` on a skipped row still fails a precondition. One repository test each. Agent default [AD]. |
| 6 | Minor | Accept | AC-60 reads "except AC-62 and AC-64". |
| 7 | Minor | Accept | B owns the `App(...)` call change in `MainActivity.kt`; A owns the rest of `MainActivity`/`DayflowApplication` storage wiring (`DayflowApplication` exposes `lists`). To keep files single-owner, A does not edit `MainActivity.kt`; B reads `(application as DayflowApplication).listRepository`. J3 is the first point where the full build is green. |
| 8 | Optional | Accept (parity subset) | Test writer adds a small `ListOperationsParityTest` (androidHostTest) running the same scenarios against `FakeListOperations` and `ListRepository`: duplicate scheduling, trip lock, skip-clears-bought, import dedupe. |
| 9 | Optional | Accept | Drop the `editTask` sweep. Keep only the `deleteTask` detach UPDATE. Tolerant reads cover dangling links; test them with a link seeded directly in the database. |
| 10 | Optional | Accept | `ListsViewModel` exposes `reset()` (clears transient dialogs/sheets, keeps nothing open); `App` calls it whenever the planner destination leaves `Lists`. |

Critic gaps closed by the coordinator:
- Only `DayflowApplication` calls `createTaskRepository` (grep, 2026-12-06); reminder receivers use the application's repository, so a shared `DayflowDatabase` for tasks and lists keeps one Room instance.
- `docs/DECISIONS.md` ends at D-41 and P-29, so D-42+ and P-30/P-31 are free.
