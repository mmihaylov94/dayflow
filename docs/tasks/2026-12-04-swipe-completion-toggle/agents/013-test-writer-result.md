Both repairs are written in `WeeklyPlannerDeletionTest.kt`, against the R3 contract as I read it. I did not run Gradle, and `WeeklyPlannerCompletionTest.kt` is untouched.

**R1: re-offered Retry is used only once.** I wrote a separate test, `deferredDeletionRetryIsOfferedOnlyOnce`, and left `deletionRetryDuringAPendingCompletion…` alone. Extending that test would not work: `onMessageShown(again)` clears the message, so the existing `onMessageAction(again)` would be ignored, and the task is deleted at the end.
- Steps: the delete fails, then a gated completion runs and the Retry is deferred. The completion finishes and the Retry is re-offered. `vm.onMessageShown(again)` clears it, then `vm.setCompleted(vm.shown(), false)` and `runCurrent()`.
- Asserts: `reopenCalls == 1`, `completeCalls == 1`, `deleteCalls == 1`, the task is incomplete, and `message == null`.

**R2: task-gone test cleanup.** In `deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone` I changed the assertion message on `deleteCalls == 2` to "only the other writer's direct delete reached storage". I removed the always-true `pendingDeletion.isEmpty()`. The `TaskMissing` assertion is what proves the drop.

**R3: delete started during the completion.** The test is `deferredDeletionRetryIsNotOfferedAgainWhenTheTasksDeleteStartedMeanwhile`.
- Setup: the first delete fails, so `deleteCalls` is 1. A gated completion runs and `onMessageAction(first)` defers the Retry.
- Starting the delete: `deleteGate = gatedDelete()`, then `startEditingTask()` and `deleteFromEditor()` (request then confirm in the editor). It asserts `editor.isDeleting` and `deleteCalls == 2`.
- The list route is not possible: `requestDelete` and `confirmDelete` are refused while the task's completion is pending. The editor is the only way to delete then.
- Completion release: after the completion gate is released, `completeCalls == 1` and `message == null`. No `DeletionFailed` is re-offered, `deleteCalls` stays at 2, and the row is still listed.
- Delete release: after the delete gate is released, the editor is closed, the task is gone and `pendingDeletion` is empty. `message` is still null and `deleteCalls` is still 2.

**Contract question:** how does the implementer detect "the delete started during the completion"? In `deleteFromEditor`, a running delete is not in `pendingDeletion`. The task joins `pendingDeletion` only after storage confirms, and until then only `editor.isDeleting` shows it. My test starts the delete via the editor and keeps it in flight at the moment the completion finishes. So the implementer's check must cover that in-flight editor delete, for example by checking `editor.isDeleting` for that task. A check on `pendingDeletion` alone would re-offer the Retry and fail this test. If the contract only covers `pendingDeletion`, the test should instead release the delete gate before the completion gate. Tell me which, and I will adjust.
