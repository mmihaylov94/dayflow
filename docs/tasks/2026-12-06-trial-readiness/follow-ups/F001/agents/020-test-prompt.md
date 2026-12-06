Assignment: D020, dayflow-test-writer, logical worker W-test, resume (runtime a3401bfab607c40d6), follow-up F001, phase additional tests (in parallel with the fix).

Context: your RED result is recorded (`follow-ups/F001/evidence/001-red.md`). The critique (D018) dispositions in `follow-ups/F001/decisions.md` (CF-1, CF-2) and `plan-002.md` add tests. Implementer A is changing production code right now (`data/*`, `task/Task.kt`, `ReminderReconciler.kt`, migration tests). The settled interface is a nullable `reopened_at` column on `tasks` (epoch ms) and `Task.reopenedAt: Instant? = null`. Only `reopenTask` sets it, to the reopen time; every other update keeps it, and new rows start null.

Goal and done condition: write these tests now, and run nothing until I tell you A has finished.
1. **CF-1 regression**, an addition to `ReminderFollowUpF001Test.kt`:
   - Task B's reminder was delivered and its notification shows, then B's reminder changes to tomorrow.
   - Task A has a missed reminder that is still in the scheduled record.
   - One check for a reason that delivers missed reminders (`TimeChanged` or `Boot`) must post A's missed reminder and leave A's notification showing, and must cancel B's stale notification.
2. **CF-2 repository tests**, a new file `androidHostTest/.../data/TaskReopenedAtRepositoryTest.kt` (use the existing data-test support):
   - Reopen sets `reopenedAt` to the clock time.
   - A new task, and generated occurrences, start null.
   - These keep an existing `reopenedAt`: complete; an edit of notes; a move (`moveTasks`); a "This and following" split of a reopened recurring occurrence; and adoption of a reopened stray row, if a cheap fixture exists. If it doesn't, say so.
   - The value survives a database reopen.
3. Keep every existing test unchanged. Method names are at most 60 characters.

Ownership (write): `ReminderFollowUpF001Test.kt` (additions only; don't change the 8 existing tests) and the new `TaskReopenedAtRepositoryTest.kt`.

Checks: none until my go-ahead. Then run only `--tests 'app.dayflow.reminder.ReminderFollowUpF001Test' --tests 'app.dayflow.data.TaskReopenedAtRepositoryTest'`, and report the command, exit code and results.

Return (≈150 words, after the run): the test names, the results, and any product defect found.
