Repair round 2, the last allowed round. The dispositions are R4 and R5 in `docs/tasks/2026-12-07-task-flows/decisions/005-rereview-dispositions.md`, and the reviewer's evidence is in `agents/025-code-reviewer-rereview-result.md` ("New issues from the repairs", items 3 and 4). Work in the main worktree at HEAD 85ff4ac or later. Your ownership is unchanged.

- **R4.** The checklist observer (`WeeklyPlannerViewModel.kt`, around line 1995) schedules a draft write on every checklist update, so a pending stop flush can be pushed back by another 400 ms. Schedule the write only on the first successful load for the open editor. Add or adjust a host test.
- **R5.** A subtask row with an error loses its red divider while it is focused, because the focus tint replaces it (`ChecklistEditorSection.kt`). The error colour must win.

Run `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources`; you are the only runner in this worktree. Commit with a plain message and no attribution lines, and do not push. Report the commit, the changed files, any changed expectations and the check results.
