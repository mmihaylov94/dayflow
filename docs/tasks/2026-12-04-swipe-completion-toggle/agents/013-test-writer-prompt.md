Assignment: D013, dayflow-test-writer, W-test-writer, resume, phase repair round 1 (group G7, parallel with implementer D012)
Delta: the review is in docs/tasks/2026-12-04-swipe-completion-toggle/agents/010-reviewer-result.md. decisions.md K7 accepts three changes for you:
- R1: extend `deletionRetryDuringAPendingCompletion…`. After the re-offered message, call `vm.onMessageShown(again)`, then reopen or complete the task again before deleting it, and assert one storage call and no message. A separate small test is also fine, but keep the existing assertions.
- R2: in `deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone`, fix the misleading assertion message at ~791 (the count only shows that no delete happened without a tap) and remove the always-true `pendingDeletion.isEmpty()` at ~794.
- R3 (new contract): a deferred Retry is NOT re-offered when that task's delete started during the completion. Add a test: the delete fails, a gated completion runs, Retry is deferred, then a delete starts through the editor. Use `startEditing` then `requestDelete` then `confirmDelete` (check the real API), with the delete gated or pending. Release the completion gate and assert no `DeletionFailed` message is re-offered. Then let the delete finish.
The implementer is making the product change in parallel. Write against this contract; do not run Gradle until I resume you.
Ownership: `WeeklyPlannerDeletionTest.kt` (and `WeeklyPlannerCompletionTest.kt` if needed).
Checks: PREPARE ONLY, no Gradle.
Return: the tests changed or added, and any contract question.
