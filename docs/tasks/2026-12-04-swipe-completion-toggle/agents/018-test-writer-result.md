I added `deferredDeletionRetryIsNotOfferedAgainOnceTheTasksDeleteIsPendingUntilTheListDropsIt` to `WeeklyPlannerDeletionTest.kt`. I did not run Gradle, so it has not been executed. It sits before `deferredDeletionRetryIsOfferedAgainAfterAFailedCompletion` and keeps the file's line endings.

**Steps**
1. The list delete fails: `deleteFailures` has one entry, so `deleteCalls == 1`, and `first` is a `DeletionFailed`.
2. I queue `tasks.changeFailures` and set a gated `changeGate`. `setCompleted(shown, true)` starts the completion, then `onMessageAction(first)` defers the Retry. The message is null.
3. I set `deleteGate = gatedDelete()`, then `startEditingTask()` and `deleteFromEditor()`. `deleteCalls == 2`, and the editor delete is waiting at the gate.
4. I set `tasks.holdEmissions = true` and complete `deleteGate`. The editor closes, the row is still listed, `pendingDeletion == setOf(task.id)`, and the message is null.
5. I complete the completion gate and call `runCurrent()`. The message is a `CompletionFailed` (task id, `completed == true`), not a `DeletionFailed`. `completeCalls == 1`, `deleteCalls == 2` and `pendingCompletion` is empty.
6. I set `holdEmissions = false` and call `runCurrent()`. The row is gone, `pendingDeletion` is empty, the message is unchanged and `deleteCalls == 2`.

**Why `holdEmissions` is needed:** without it, the fake publishes the delete to the list in the same `runCurrent()`. The list drops the row and clears `pendingDeletion` before the completion finishes. That would leave nothing for the `pendingDeletion` half of `isBeingDeleted` to catch. Holding emissions keeps the id pending, and the queued failure keeps `taskMissing` false. The fake throws the queued failure before it looks the task up, so the `TaskNotFound` path cannot hide this case.

**Would removing `id in uiState.pendingDeletion ||` from `isBeingDeleted` make it fail?** Yes, by reading the code.
- At the completion's `finally`, the editor is already closed (`uiState.editor == null`), so `editorDeleting` is false.
- `taskMissing` is false, because the completion threw rather than returning `TaskNotFound`.
- So `!taskMissing && !isBeingDeleted(id)` would be true, and a `DeletionFailed` with a new id would replace the `CompletionFailed`.
- The `assertIs<PlannerMessage.CompletionFailed>` in step 5 would then fail.

**Contract question:** none. Step 5 matches what the reviewer's N2 and the coordinator's K9 describe. Message `CompletionFailed` stays visible after the delete finishes in step 6. I assert that, and it follows from the current code, which clears nothing there.
