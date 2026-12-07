F002 independent review on PR #23 (you reviewed F001; read-only). Worktree:
C:/Users/mmiha/Programming/dayflow-task-flows, branch `feat/2026-12-07-task-flows`.

Read: follow-ups/F002/prompt.md, context.md and plan.md under docs/tasks/2026-12-07-task-flows/, and the results
042 (test writer), 044 and 045 (implementer) in follow-ups/F002/agents/.

Scope: the diff 7a17448..9f194d0. That is the failing regressions (169d75a) plus the fix (9f194d0): `task/Reminder.kt` (new `splitsRecurringSeries`), `WeeklyPlannerViewModel.kt`, `TaskRepository.kt`,
`FakeTaskOperations.kt`, and KDoc in `task/Task.kt` and `data/TaskOperations.kt`. Use `git diff 7a17448 9f194d0` for the
whole change.

Check against the plan's "G1 rule" and acceptance table:
- A split's explicit reminder is measured only from `SplitPlacement.reminderBase` (the deadline moved k weeks, or S
  when undated), in the editor, the repository and the fake alike. The explicit date and time are kept.
- A refusal writes nothing. In particular, confirm that `split` checks the template before its first write in every
  split branch, and that a refusal inside the write transaction rolls back.
- No regression for create, add repeat, restart (R2 / P-34 item 27 unchanged), This occurrence, Once per week
  splits, inherited reminders and undated splits. Look for any path where `splitsRecurringSeries` is true but
  `split` is not the path taken (for example "nothing series-wide changed"), which would leave the reminder
  unchecked.
- The editor error kind: OUTSIDE_WINDOW when dated, OUTSIDE_OCCURRENCE_WINDOW when undated.
- The tests are meaningful: the Dec 18 / Dec 24 accepted cases with reload, and the Dec 11 / Dec 25 refusals with full
  snapshots.

Actual check results so far:
- Implementer: the targeted classes passed, 136 tests, 0 failures.
- Full host run: 1709 tests, 1 failure, `TaskReminderRepositoryTest.aReminderSurvivesReopeningTheDatabase`
  ("connection pool has been closed"); it passed 20/20 when its class was rerun.
- The test writer saw a `SQLITE_BUSY` on reopen in a new integration test and made it wait for the save. Judge
  whether the new integration tests could leave work running that disturbs another class's database, and say so if
  they could.
- The coordinator will run the configured checks on the final content.

Report prioritized findings (severity, file:line, evidence, suggested fix), or state that there are none. Keep it
compact.
