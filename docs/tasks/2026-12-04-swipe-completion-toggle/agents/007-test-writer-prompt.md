Assignment: D007, dayflow-test-writer, W-test-writer, new, phase implement (group G5, parallel with implementer D006)
Goal and done condition: Write the planned tests against the settled contract.
- The plan is D002 §7 in docs/tasks/2026-12-04-swipe-completion-toggle/agents/002-planner-result.md, as amended by addendum agents/005-planner-result.md (§7 replacements: F1, F5, F8).
- Done means all listed tests are written and the old no-op tests are replaced.
State: branch feat/2026-12-04-task-deletion-swipe, base 9680bec. The tree is WRITING: the implementer is changing the commonMain planner files.
Settled contract:
- `WeeklyPlannerViewModel.toggleCompletionBySwipe(task: Task)` replaces `completeBySwipe`. It decides from the shown list and calls the same path as the checkbox.
- A list deletion Retry (`onMessageAction` on `DeletionFailed`) is ignored in two cases: while an editor is open, or while that task is being deleted.
- While that task's completion is pending, the Retry is deferred and deletes nothing. When the completion finishes, `DeletionFailed` is offered again with a new message id and the same taskId and title. This happens even if the completion failed.
- If the completion finds the task missing, the deferral is dropped and TaskMissing is shown.
- No other ViewModel API changes.
Read: the plan sections above; `WeeklyPlannerCompletionTest.kt` and `WeeklyPlannerDeletionTest.kt` under `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/`; `testing/FakeTaskOperations.kt`; `testing/TestClock.kt`; `androidHostTest/kotlin/app/dayflow/planner/WeeklyPlannerRepositoryIntegrationTest.kt`. Use the pre-change `WeeklyPlannerViewModel.kt` at git HEAD (`git show HEAD:<path>`) for existing behavior. Do not treat the changing working copy as stable.
Ownership:
- You may edit those three test files only.
- `FakeTaskOperations.kt` is in scope only if it is truly required. If so, say so in your result.
- You may not edit commonMain, docs or the `docs/tasks` records.
Checks: PREPARE ONLY, NO GRADLE COMMANDS while the implementer holds the slot. Read-only git commands are fine.
Return: the tests added, replaced and renamed, each with the plan item it covers; any contract ambiguity; and whether the fake changed. You will be resumed after the join to inspect the integrated code and run the planner tests.
