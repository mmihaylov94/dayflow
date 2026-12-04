All the §5 tests and the fake update are written. Nothing has been compiled or run (PREPARE ONLY), and they won't compile until the implementer's `commonMain` changes land.

**Files written (all inside my ownership)**
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/testing/FakeTaskOperations.kt`: added `deleteCalls`, `deletedIds`, `deleteGate` and `deleteFailures`. `deleteTask` follows the §4 order: count, record the id, await the gate, throw the next queued failure, then remove the task. It returns `TaskDeleted`, or `TaskNotFound` when the id isn't stored.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDeletionTest.kt`: new.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerCompletionTest.kt`: swipe and `isTaskPending` additions.
- `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerTextTest.kt`: deletion text additions.
- `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/planner/WeeklyPlannerRepositoryIntegrationTest.kt`: one new test.

**Test list mapped to plan §5**

Editor path in `WeeklyPlannerDeletionTest`:
- 1: `onlyAnExistingTaskCanBeDeletedFromTheEditor`
- 2: `dismissingTheEditorConfirmationKeepsEditsAndTask`
- 3: `confirmingDeletesTheOriginalTaskEvenWithABlankTitleAndMovedWeek`
- 4: `editorStaysOpenAndLockedWhileTheDeleteRuns`
- 5: `completedEditorDeleteClosesEditorAndRemovesTheTaskWithoutMovingTheWeek`
- 6: `repeatedConfirmsWhileTheDeleteRunsSendOneRequest`
- 7: `failedEditorDeleteKeepsEditorEditsAndTaskThenRetryDeletes`
- 8: `retryDoesNothingUnlessADeleteFailed`
- 9: `deleteIsIgnoredWhileSaving` and `saveIsIgnoredWhileDeleting`
- 10: `taskAlreadyGoneClosesEditorWithoutAnError`
- 11: `startingASaveClearsAFailedDeleteSoRetryCannotRunDuringIt`

Extra editor tests: `confirmingWithoutAskingFirstDoesNothing`, `retryWhileTheRetryRunsSendsOneRequest`, `invalidSaveAfterAFailedDeleteLeavesTheFailureAndNeverStarts`.

List path in `WeeklyPlannerDeletionTest`:
- 12: `requestingDeleteAsksFirstAndLeavesTheTaskListed`
- 13: `dismissingTheListConfirmationKeepsTheTask`
- 14: `confirmedDeleteKeepsTheTaskListedAndPendingUntilStorageConfirms`
- 15: `repeatedRequestsAndConfirmsWhilePendingSendOneRequest`, `confirmingTwiceSendsOneRequest`, `requestingAnotherTaskWhileTheDialogIsShownKeepsTheFirstDialog`
- 16: `failedListDeleteKeepsTheTaskAndRetryDeletesWithoutAskingAgain`
- 17: `listDeleteIsIgnoredWhileTheEditorIsOpen`
- 18: `taskWithAPendingDeleteCannotBeOpenedForEditing`
- 19: `deletingTheOnlyTaskShowsTheEmptyWeek`, plus `deletingACompletedTaskUpdatesTheHeaderCounts`
- 20: `listDeleteLeavesTheWeekAndExpansionChoicesUnchanged`, `editorDeleteLeavesTheWeekAndExpansionChoicesUnchanged`
- 21: `failedDeleteMessageDoesNotRetryOnceAnEditorIsOpen` and `failedDeleteMessageDoesNotRetryWhileTheTaskIsAlreadyBeingDeleted`
- 22: `pendingDeleteBlocksCompletionFromEveryEntryPoint` and `completionRetryIsIgnoredWhileTheTasksDeleteIsPending`

`WeeklyPlannerCompletionTest`:
- Swipe on an incomplete task: `swipingAnIncompleteTaskCompletesIt`
- Swipe on a completed task: `swipingACompletedTaskChangesNothing`
- Repeated swipes while pending: `repeatedSwipesWhilePendingSendOneRequest`
- Checkbox reopens after a swipe: `checkboxReopensATaskCompletedBySwipe`
- Swipe failure with Retry: `swipeCompletionFailureShowsRetryableMessageAndKeepsState`
- `isTaskPending` while a completion is pending: `taskIsPendingWhileItsCompletionIsPending`
- Extra: `swipingATaskThatIsNotShownMakesNoCall` and `swipingWithAStaleIncompleteSnapshotOfACompletedTaskChangesNothing`, which check that `completeBySwipe` looks the task up by id.

`PlannerTextTest`:
- `deletionTextIsExact` checks `DELETE_CONFIRM_MESSAGE`, `DELETE_TASK_LABEL`, `CANCEL`, `DELETE` and `DELETE_FAILED`.
- `deletionFailureMessageNamesTheShortenedTitleAndOffersRetry` checks the `messageText` string, the 40-character title truncation and `messageAction == "Retry"`.

Integration test: `listAndEditorDeletesRemoveTasksForGoodAndLeaveTheRestUntouched` creates three tasks, deletes one from the list and one from the editor, closes and reopens the database, and asserts only the third task remains.

**Contract points I had to interpret**
- **Retry synchronous state:** the plan doesn't say whether `retryEditorDelete` sets `isDeleting` synchronously, so I assert only the outcome after `runCurrent()`.
- **Confirm without a prior request:** `confirmEditorDelete` and `confirmDelete` with no dialog open are assumed to be no-ops. The §2 rule for `confirmEditorDelete` ("requires `isConfirmingDelete`") supports this for the editor. For the list, `confirmDelete` has no id to delete without a dialog.
- **Request while pending:** `requestDelete` while the task is pending or a dialog is already showing must leave `deleteConfirmation` unchanged, per the "no-op" rule.
- **Editor-lock scope:** test 4 uses `showWeekControls`, `selectCategory`, `updateNotes`, `moveEditorToNextWeek` and `confirmDiscard`. These come from the D002 "While `isDeleting`" list, which names `showWeekControls`. The other field updates I took from the "field updates do nothing" line.
- **Stale message retry:** in test 21b I pass the old message M1 to `onMessageAction` while the second delete is pending, and expect it to be ignored whether or not M1 is still `uiState.message`.
- **Gated-save invalid case (test 11):** I added a test that an invalid save leaves `deleteFailed` untouched, as §2 states.

**Not tested, as specified**
- `SwipeActionRow` (the 40% threshold, return to rest, reveal icons), `DeleteConfirmationDialog` styling, the trash button's appearance and colours, and the system Back edge gesture limit. These are emulator-only.
- Failure paths on a device are host-tested only, as the plan notes.

**Compile risks for the join**
- The tests need `PlannerMessage.DeletionFailed`, `DeleteConfirmation`, `uiState.pendingDeletion`, `uiState.deleteConfirmation`, `uiState.isTaskPending`, `TaskEditorState.canDelete` and the other `TaskEditorState` flags.
- They also need the `PlannerText` constants `DELETE_CONFIRM_MESSAGE`, `DELETE_TASK_LABEL`, `DELETE` and `DELETE_FAILED`.
- `FakeTaskOperations.deleteTask` is an `override` of the new `TaskOperations.deleteTask`. The fake won't compile until that interface member exists, and it also needs `DeleteTaskResult` and `TaskDeleted`, which already exist in `TaskResults.kt`.
