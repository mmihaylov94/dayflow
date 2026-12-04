The F2, F4, F5 and F7 tests are written, plus one small opt-in addition to the fake. Nothing was compiled or run, and the new F2 tests assume the implementer's behavior, so they can't pass until that lands.

**Fake change** (`apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt`)
- **New property:** `var holdEmissions = false`.
- **While it is true:** writes still change `tasks` and what each call returns, but running `observeWeek` collections keep seeing the earlier list.
- **Setting it back to false:** emits the current list.
- **Mechanism:** a private `published` flow feeds `observeWeek`, and a private `write()` updates it. With the default, behavior is identical for existing tests.

**Tests added to `WeeklyPlannerDeletionTest.kt`**
- **F7:** the class comment now reads "plan revision 003, plans/003-final.md section 5".
- **F2, list delete:** `listDeleteStaysPendingAfterStorageConfirmsUntilTheListDropsTheTask`
  - With emissions held, the task is gone from storage but still listed, and `isTaskPending` is true.
  - `startEditing`, `setCompleted`, `completeBySwipe` and `requestDelete` do nothing for it.
  - After release, the task is gone and the pending state is empty.
- **F2, `TaskNotFound` on a listed task:** `listDeleteOfATaskStorageAlreadyLostStaysPendingWhileTheListStillShowsIt` calls `tasks.deleteTask` directly to make storage lose the task first.
  - It stays pending, with no message, until release.
- **F2, task the list never had:** `listDeleteOfATaskTheListAlreadyLacksIsNotPendingAfterwards` checks that nothing is left pending.
- **F2, editor delete:** `editorDeleteLeavesTheTaskPendingUntilTheListDropsIt` and `editorDeleteOfATaskTheListAlreadyLacksLeavesNothingPending`.
- **F2, in-flight delete:** `deleteStillInFlightStaysPendingWhenTheWeekChangesAndBack` stays pending across a week change and back, and clears once the gate opens.
- **F2, failures:** `failedDeleteIsNoLongerPendingEvenWhileEmissionsAreHeld`.
- **F4:** `deleteRequestIsIgnoredWhileTheTasksCompletionIsPending` checks that no dialog opens and there are no delete calls. After the completion finishes, `requestDelete` works again.
- **F5:** `confirmingTheEditorDeleteDialogIsIgnoredWhileASaveIsRunning` reaches `isConfirmingDelete && isSaving` by requesting delete and then saving.
  - Removing the `!isSaving` guard from `confirmEditorDelete` would make it fail, because `confirmEditorDelete` would then start a delete.
- **F5:** `confirmingTheDialogReopenedAfterAFailureCannotStartASecondDeleteWhileTheRetryRuns` covers the `!isDeleting` guard in `confirmEditorDelete`.
  - After a failed delete, the user reopens the dialog and presses Retry. `isConfirmingDelete` is still true while `isDeleting` is true, and a confirm must not send a second delete.

I left `WeeklyPlannerCompletionTest.kt` unchanged.

**Unreachable state (F5, `retryEditorDelete`)**
- Removing the `!isSaving` check from `retryEditorDelete` can't be detected through the public API.
- `deleteFailed` only becomes true after a delete failure, and a delete can only run when no save is in flight (`isDeleting` blocks `save`).
- `save()` clears `deleteFailed` the moment it starts. So `deleteFailed && isSaving` never occurs.
- The existing test `startingASaveClearsAFailedDeleteSoRetryCannotRunDuringIt` covers the real protection, which is that clearing.
- I did not force this state.

**Join risks for the compile run**
- The F2 tests assume that `TaskNotFound` on a still-listed task keeps the id pending, and that a confirmed editor delete adds its id to `pendingDeletion`. Both are in the decision text.
- The existing `confirmedDeleteKeepsTheTaskListedAndPendingUntilStorageConfirms` still expects the pending set to be empty after the final `runCurrent()`. That holds under F2, because the normal fake emits right after the delete.
