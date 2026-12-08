Repair round 2, the last allowed round. The disposition is R1 in `docs/tasks/2026-12-07-task-flows/decisions/005-rereview-dispositions.md`, and the reviewer's evidence is in `agents/025-code-reviewer-rereview-result.md` ("New issues from the repairs", item 1).

Your worktree `dayflow-task-flows-a1` (branch `wip/task-flows-a1`) has been reset to the task branch head 85ff4ac. That head contains your 9065462 as 389abfa, plus B's and C's repairs. Your ownership is unchanged.

**R1.** When a save keeps the row's week (`week == storedWeek`) and that week differs from D's week (the row was moved earlier), `splitPlacement` must keep the row on D:
- S = D if D is a slot of the new schedule, else F (the first slot on or after D);
- k = 0;
- the row keeps the user's deadline as entered.

This applies whether or not the deadline changed. Generation then never recreates D in the past week, and the moved row never takes over another date in its current week. Keep every other branch as it is: same-week rows, week-changing saves and the Friday → Tue/Thu relocation.

Tests:
- Daily Wed 2 moved to the week of 7 Dec, deadline Wed 9 → Thu 10, "This and following" (clock Mon 7). The row stays on occurrence Wed 2 with deadline Thu 10, there is no second Wed 2 row, Thu 10 is its own generated row, and no slot after D is lost.
- The same case undated, with a rename only.
- Choose days with D a slot, dated.
- Update the `TaskSplitMovedRowTest` Choose days expectation (the row takes Tue 8) to the row staying on D, and report the change old → new.
- Update the pure `SeriesStartTest` cases as needed.

Run `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources` in your worktree. Commit on `wip/task-flows-a1` with a plain message and no attribution lines. Report the commit, the changed files, the changed expectations and the check results.
