Follow-up F001 on task docs/tasks/2026-12-07-task-flows (PR #23). You are W-impl-A, resumed. Read
follow-ups/F001/prompt.md (finding 1) and plan.md section FU1; the reproduction result is
follow-ups/F001/agents/030-test-writer-repro-result.md.

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows-a1, branch wip/task-flows-a1, reset to 928cbbd (the feature head
plus the failing regressions). You are the only Gradle runner there. Commit your work on wip/task-flows-a1 (never push)
and report the SHA. W-impl-B works in the main task worktree at the same time on date formatting and the recurrence
chips (no file overlap with you). W-impl-C will later take the ViewModel draft code from your commit.

Assignment, FU1: honour an explicitly picked reminder on a recurring "This and following" split.
- Rule, as one pure function next to `splitPlacement` in task/Recurrence.kt (or as an added field of SplitPlacement),
  used by both `WeeklyPlannerViewModel.reminderFitsStorageBase` and `TaskRepository.split`:
  - explicit = the draft's reminder differs from the stored row's reminder. It is kept exactly as entered, never moved
    by the k weeks. The series template is measured from `reminderBase` (moved deadline, or S when undated).
  - inherited = unchanged in this save. It keeps its offset from its base: dated → it moves k weeks with the deadline
    (as now); undated → it moves by the days from the occurrence date D to the new slot S.
  - The template-window check then applies to the resulting reminder in both places, with the same refusal.
- In `split`, `details.shiftedByWeeks(k)` must no longer move an explicit reminder, and must move an inherited undated
  one by D→S rather than by 7k days. Keep the week and deadline shift as is.
- Check the other paths that shift a draft by k weeks: create (TaskRepository line ~262), adding a repeat (~697) and
  restarting a stopped series (~854). If an explicitly chosen reminder is moved there in the same way, apply the same
  rule (on create every reminder is explicit) with a test each, and report it. If a path is not affected, say why.
- Update `FakeTaskOperations` in commonTest (around lines 414, 656–681, 695): it copies the old rule, and the
  ViewModel tests use it. Mirror the new pure function there instead of re-deriving it.
- Update the KDoc on splitPlacement, split and reminderFitsStorageBase to describe the rule.

Ownership: apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Recurrence.kt,
.../data/TaskRepository.kt, only `reminderFitsStorageBase` and its direct call in .../planner/WeeklyPlannerViewModel.kt,
the commonTest FakeTaskOperations, and tests for this rule (TaskSplitReminderTest, SeriesStartTest or a pure
splitPlacement test, WeeklyPlannerEditorMoreTest only if an expectation is wrong for the agreed rule; say so if you
change one).

Acceptance: every FU1 test in WeeklyPlannerEditorMoreTest and TaskSplitReminderTest passes without weakening them.
TaskSeriesReminderTest, TaskWeekdayScheduleTest (including aDatedFridayChangeToTueThuMovesTheRowWithItsDeadlineAndReminder),
TaskSplitMovedRowTest, RecurrenceReviewRegressionTest and SeriesStartTest stay green. Then run
`./gradlew.bat :composeApp:testAndroidHostTest` once in your worktree. The FU2 tests (WeeklyPlannerDraftTest) are
expected to keep failing until W-impl-C's fix, so report them as known failures, not yours.
Report: the rule as implemented, files changed, tests run with counts, the other-paths finding and the commit SHA.
