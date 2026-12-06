Assignment: D022, dayflow-code-reviewer, logical worker W-review, resume (runtime aee708f220e4e7e0c), follow-up F001, phase independent review.

Context: the owner review of PR #19 raised two reminder findings. You saw the C-5 rule as R1-4, which was "accept (document)"; the owner has now rejected that behaviour. Read these in `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/`:
- `prompt.md` (the owner's acceptance criteria);
- `plan.md` and `plan-002.md`;
- `decisions.md` (S-F1-1..3 and CF-1..CF-6);
- `evidence/001-red.md` (RED on the unfixed code);
- results `agents/019-impl-a-result.md`, `020-test-result.md` and `021-test-result.md` (GREEN: 64 tests in the reminder classes and `TaskReopenedAtRepositoryTest`).

The content is frozen at fingerprint `b020ce4e…` (`evidence/002-snapshot-manifest.json`). The coordinator is running `checkSharedSources build assembleAndroidDeviceTest --rerun-tasks` on it in parallel, and will send you the result.

Changed files (use `git diff` against `d50d6bb` and read the new files):
- Production: `task/Task.kt`; `data/TaskEntity.kt`, `TaskMapping.kt`, `TaskDao.kt`, `TaskRepository.kt`, `DayflowDatabase.kt`; `schemas/.../4.json`; androidMain `reminder/ReminderReconciler.kt`.
- Tests:
  - new `ReminderFollowUpF001Test.kt`, `TaskReopenedAtRepositoryTest.kt` and `TaskMigrationV4Test.kt`;
  - changed `ReminderRescheduleReceiverTest.kt` (S-F1-3, an intended behaviour change), `TaskMigrationTest.kt`, `TaskMigrationV3Test.kt` (CF-3) and `TaskRepositoryTest.kt`.

Check:
1. **F1-1:** each owner requirement holds. After a notes edit or a move, a delayed reminder is delivered exactly once. Deleted and completed tasks, tasks reopened after the reminder time, and obsolete callbacks after a reminder was removed or changed are still suppressed. This applies on both the alarm route and the Boot/TimeChanged route.
2. **F1-2:** after a change, the old notification is gone; the new alarm stays and delivers once; other tasks' notifications stay. Also the CF-1 ordering.
3. **Migration:** v3 to v4 is non-destructive and the identity hash is consistent. Only `markIncomplete` sets `reopened_at`, and every other write keeps it.
4. **Tests:**
   - Do the regressions actually exercise the bugs? (Compare them with the RED evidence.)
   - Was any assertion weakened beyond S-F1-3?
   - Did the S-F1-3 rewrite drop any coverage?
5. Any regression the delta introduces elsewhere.

Scope: the delta only. Ownership: READ ONLY. Checks: none. Budget: about 30 tool calls.

Return: a verdict for F1-1 and F1-2 (fixed / not fixed / partially fixed) with file:line evidence; new findings, each with a severity; and a final gate line, "approve" or "changes requested".
