/kordrun:follow-up docs/tasks/2026-12-07-task-flows

Continue PR #23 on its existing branch, feat/2026-12-07-task-flows. Fix the remaining dated-reminder bug found while reviewing F001.

First, preserve the 21 existing audit files in a separate commit on the PR branch. They are the F001 publication and readiness evidence for head 93600e8: evidence/ci/003 and 004, records/000094.json and 000095.json, agents/execution.md, and status.md under the task directory. Keep their recorded SHA intact. Leave the main worktree alone.

Reproduce the bug with the test clock set to December 9, 2026. Edit an existing daily occurrence scheduled and due Friday, December 11. Change the schedule to weekly on Tuesday and Thursday, explicitly set a reminder for Friday, December 18 at 09:00, and save with “This and following.” The occurrence moves to Tuesday, December 15, and its deadline moves to Friday, December 18. The editor currently rejects the reminder because it checks against December 11. Saving the same edit without a reminder succeeds.

Fix both the editor and the repository so the six-day reminder window is measured from the deadline the occurrence will actually have after the split. Keep the explicitly selected reminder date and time. Start with WeeklyPlannerViewModel.kt and TaskRepository.kt. Reuse the existing split-placement logic and preserve the rules for undated occurrences and inherited reminders.

Add regression coverage through the editor and the real repository. With the resulting deadline of December 18, verify that December 18 at 09:00 saves and persists after reload, December 24 is accepted at the six-day boundary, and December 11 and December 25 are both rejected with no partial changes to the series. Verify the successful edit on an Android emulator and record the saved occurrence, deadline, and reminder in the follow-up audit.

Publish the fix to PR #23. Verify Android checks and both Linux and Windows workflow checks on the final pushed commit. Report the commit, test results, device evidence, and any remaining local audit files. Leave the PR open for review.
