Assignment: D013, dayflow-test-writer, W-test-writer, resume, phase repair round 1 (test preparation)
Goal and done condition: Add/adjust tests for accepted code-review findings 2, 4, 5 and 7 (docs/tasks/2026-12-04-task-deletion-swipe/agents/010-reviewer-result.md; dispositions in decisions.md). Done when written; you will be resumed to compile and run after the implementer finishes.
State: WRITING; implementer is concurrently changing SwipeActionRow.kt, WeeklyPlannerViewModel.kt, PlannerUiState.kt (do not treat them as stable).
Decisions / behavior to test:
- F2: After a storage delete returns (TaskDeleted or TaskNotFound), the id stays in `pendingDeletion` (so `isTaskPending(id)` is true, and `startEditing`, `setCompleted`, `completeBySwipe`, `requestDelete` are no-ops for it) until a list emission no longer contains it; if the list already lacks it the id is removed immediately. Same for a confirmed editor delete. An in-flight delete stays pending. Failures unchanged. If FakeTaskOperations cannot hold back the post-delete emission, add a minimal opt-in control to the fake (default behavior unchanged for existing tests).
- F4: `requestDelete` is a no-op while that task's completion is pending.
- F5: make `deleteIsIgnoredWhileSaving` (or split tests) reach states where removing the `!isSaving` guard from `confirmEditorDelete` or `retryEditorDelete` would make a test fail, if reachable via the public API; if a state is unreachable, say so in your report rather than forcing it.
- F7: fix the comment at WeeklyPlannerDeletionTest.kt:23 to reference plan revision 003 (plans/003-final.md).
Ownership: apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDeletionTest.kt, commonTest/.../testing/FakeTaskOperations.kt, commonTest/.../planner/WeeklyPlannerCompletionTest.kt.
Dependencies: parallel peer = implementer. Join: both finished.
Checks: PREPARE ONLY / NO COMMANDS.
Delta since your last assignment: D009 build passed (282 tests); review findings above.
Return: tests added/changed, any fake change, unreachable states.
