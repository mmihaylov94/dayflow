R1-8 and R1-9 are fixed, each with a regression test, and the full command passes.

**R1-8 ("Moved N" count)**
- Before the move, `move()` records the week each requested task was last shown in (review, Inbox or the week list).
- "Moved N" now counts only the tasks whose week actually changed. A task the planner wasn't showing counts as changed, to be safe.
- If every task is gone, it still says "Those tasks no longer exist."
- If the tasks exist but none changed week, no message is shown.
- **What I chose:** the chooser always closes, and the requested tasks always leave the review's selection, whether or not anything moved.

**R1-9 (bell clock)**
- New state field `WeeklyPlannerUiState.reminderNow`, taken from the ViewModel's injected clock and time zone, plus `showsReminderBell(task)`.
- It refreshes on every week, due-overview and Inbox update, on navigation and on each date check.
- The week and Inbox screens use it now. I removed the `Clock.System` read that ran during composition (`currentLocalDateTime`).
- A reminder that passes while nothing on screen updates keeps its bell until the next refresh, same limit as before.

**Tests added**
- `WeeklyPlannerReviewTest`: `movedCountsOnlyTasksWhoseWeekChanged` (one changed, one already there, so "Moved 1 task") and `movingOnlyTasksAlreadyInTheWeekShowsNoMovedMessage`.
- `PlannerRowsShortcutsTest`: `theBellUsesTheViewModelsClockAndTimeZone`. It uses a fixed clock, checks UTC against Tokyo, and checks that a later update picks up the new time.

**Checks (from apps/mobile)**
- `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`:
  - First run: exit 1, a compile error in Implementer A's in-progress `ReminderReconciler.kt:99`.
  - After A's edit: exit 0, 29 suites, 446 tests, 0 failures.
- `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest`: exit 0, 60 suites, 928 tests, 0 failures.

Files changed, under `composeApp/src/`:
- `commonMain/.../planner/`: `WeeklyPlannerViewModel.kt`, `PlannerUiState.kt`, `WeeklyPlannerScreen.kt`, `InboxScreen.kt`, `ListScreen.kt`
- `commonTest/.../planner/`: `WeeklyPlannerReviewTest.kt`, `PlannerRowsShortcutsTest.kt` (additions only)
