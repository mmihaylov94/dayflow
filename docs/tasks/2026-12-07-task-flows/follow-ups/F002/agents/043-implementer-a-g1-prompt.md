F002 follow-up on PR #23 (same task and branch; you wrote FU1 and R3 in F001). Work in
C:/Users/mmiha/Programming/dayflow-task-flows on `feat/2026-12-07-task-flows`. Do not commit. Leave the a1 worktree
and the main worktree alone.

Read: follow-ups/F002/prompt.md, context.md and plan.md under docs/tasks/2026-12-07-task-flows/, and the test writer's
result follow-ups/F002/agents/042-test-writer-g1-result.md (its new failing tests are your acceptance).

Assignment: fix G1 as the plan's "G1 rule" states. In short:
- In a "This and following" split of a recurring series (draft with a repeat, reminder changed in this save), the
  draft-deadline check `draftReminderFitsTemplate` must not apply. The window is measured only by the existing
  placement check: `splitPlacement` → `splitReminder` → within ±6 days of `SplitPlacement.reminderBase`.
- Apply it in `WeeklyPlannerViewModel.startSave` / `reminderFitsStorageBase` and in `TaskRepository`
  (`requireTemplateInWindow` / `requireEditPreconditions`, and make sure `split` enforces the placement window before
  anything is written). Apply the same in `FakeTaskOperations` so the fake agrees. Reuse the existing functions
  rather than adding a second placement computation. Keep the explicit date and time as entered (`splitReminder`
  already does).
- Editor refusal on a dated split: `ReminderError.OUTSIDE_WINDOW`; undated: `OUTSIDE_OCCURRENCE_WINDOW`.
- Unchanged: create, add repeat, restart (`startReminder`, R2/P-34 item 27), This occurrence, inherited and undated
  rules. Update KDoc that describes the old order of checks.

Files you own: `commonMain/.../planner/WeeklyPlannerViewModel.kt`, `commonMain/.../data/TaskRepository.kt`,
`commonMain/.../task/Reminder.kt` (only if a small shared helper is clearer), `commonTest/.../testing/FakeTaskOperations.kt`.
Do not edit the test writer's test files. If a test looks wrong, say so in your report.

Run, as the only check runner, from apps/mobile:
- the three G1 test classes (WeeklyPlannerRepositoryIntegrationTest, TaskSplitReminderTest,
  WeeklyPlannerEditorMoreTest), plus TaskSeriesStartReminderTest, SeriesStartTest, WeeklyPlannerRecurrenceTest and
  WeeklyPlannerReminderTest;
- then the full `:composeApp:testAndroidHostTest`.

Report compactly: the files changed and why, the rule as implemented, and the test results with counts.
