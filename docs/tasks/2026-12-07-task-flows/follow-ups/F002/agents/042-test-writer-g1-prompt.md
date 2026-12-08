F002 follow-up on PR #23 (same task, same branch). Work in C:/Users/mmiha/Programming/dayflow-task-flows on
`feat/2026-12-07-task-flows` (HEAD 7a17448; code unchanged since 93600e8). Do not commit. Leave the a1 worktree and
the main worktree alone.

Read: follow-ups/F002/prompt.md, context.md and plan.md under docs/tasks/2026-12-07-task-flows/.

Assignment: write the **failing regressions** for finding G1 before any fix. You are the only check runner while you
work.

G1, in short: a "This and following" split's explicit reminder is measured against the draft's unmoved deadline by
`draftReminderFitsTemplate` (WeeklyPlannerViewModel.startSave; TaskRepository.requireTemplateInWindow). It should be
measured only against `splitPlacement(...).reminderBase`, the deadline after the k-week move.

Scenario (test clock Wed 9 Dec 2026): an existing Daily series occurrence on Fri 11 Dec 2026, due Fri 11 Dec (dated
Daily, due offset 0). The editor changes the repeat to Weekly → Choose days Tue+Thu, sets an explicit reminder, and
saves with "This and following". Expected placement: row on Tue 15 Dec (week of Mon 14 Dec), deadline Fri 18 Dec.

Cases (reminders at 09:00):
- no reminder (control): saves today and must keep saving;
- Fri 18 Dec: saves; row Tue 15 Dec, deadline Fri 18 Dec, reminder exactly Fri 18 Dec 09:00; persists after reload;
- Thu 24 Dec (+6): saves at the boundary, reminder Thu 24 Dec 09:00;
- Fri 11 Dec (−7) and Fri 25 Dec (+7): refused, with no partial change. The series rows (dates, deadlines,
  reminders, series links), the series entities and the stored reminder are identical to before the save.

Files you own:
1. `androidHostTest/.../planner/WeeklyPlannerRepositoryIntegrationTest.kt`: the editor through the real Room
   repository. Accepted cases save, and their values survive a reload (re-read from a new repository or ViewModel on
   the same database). Refused cases show the editor's reminder error, write nothing and leave the editor open.
2. `androidHostTest/.../data/TaskSplitReminderTest.kt`: the real repository directly. Accepted cases persist across a
   reopened repository. Refused cases throw the existing precondition (IllegalArgumentException), with all rows and
   series unchanged (compare a full snapshot).
3. `commonTest/.../planner/WeeklyPlannerEditorMoreTest.kt`: the editor with FakeTaskOperations. Refusals show
   `ReminderError.OUTSIDE_WINDOW` (the due-date message, since the split is dated) with More open and Reminder
   focused; accepted cases call editTask with the entered reminder.

Write meaningful assertions; never weaken an existing one. Reuse the existing fixtures and helpers in those files.

Run, from apps/mobile: `./gradlew.bat :composeApp:testAndroidHostTest --tests <each of the three classes>`. Report:
- each new test's name and whether it fails or passes on the current code, with the failure message for the failing
  ones. Expected: the Dec 18 and Dec 24 cases fail. The control and the refusals may pass, but the editor refusals'
  error kind (OUTSIDE_WINDOW versus OUTSIDE_OCCURRENCE_WINDOW) may differ;
- that the existing tests in those classes still pass;
- any product defect you find besides G1, reported separately.

Keep the report compact: file list, test names with pass/fail, failure messages, and anything surprising.
