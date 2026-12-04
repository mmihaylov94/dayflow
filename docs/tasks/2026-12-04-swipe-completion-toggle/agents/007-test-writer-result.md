All the planned tests are written and the old no-op tests are replaced. I ran no Gradle commands, so none of this has been compiled or run. I wrote against the HEAD ViewModel and the settled contract, and I did not read the changing working copy.

The fake is unchanged. `changeGate`, `changeFailures`, `deleteFailures` and `holdEmissions` were enough.

**`WeeklyPlannerCompletionTest.kt`** (commonTest)
- **Replaced:** `swipingACompletedTaskChangesNothing` is now `swipingACompletedTaskReopensIt`. It checks 1 reopen, 0 completes, task incomplete, no message and nothing pending.
- **Replaced:** `swipingWithAStaleIncompleteSnapshotOfACompletedTaskChangesNothing` is now `swipingAStaleIncompleteRowOfACompletedTaskReopensIt`.
- **Added:**
  - `swipingAStaleCompletedRowOfAReopenedTaskCompletesIt`.
  - `swipingTheSameTaskTwiceCompletesThenReopens`. A second Work Tasks task is created later. The order goes [a,b], then [b,a], then [a,b]. The header goes 0/2, 1/2, 0/2.
  - `swipeReopenFailureKeepsTheTaskCompletedAndRetryReopens`. It checks `completed == false`, the text "Couldn't reopen “Call bank”.", and 2 reopen calls after Retry.
  - `checkboxAndSwipeShareTheInFlightGuard`. Phase 1 is a gated checkbox then a swipe. Phase 2 is a swipe then checkbox calls. Each phase sends exactly one call.
  - `swipeWhileTheListLagsFollowsTheShownState`, as in the addendum (F5).
- **Renamed:** all remaining `completeBySwipe` calls are now `toggleCompletionBySwipe`. The other existing swipe tests are kept.
- **Helper:** I added `workTasksCounts()` and a `Category` import.

**`WeeklyPlannerDeletionTest.kt`** (commonTest)
- **Added:**
  - `deletionRetryDuringAPendingCompletionDeletesNothingAndIsOfferedAgainWhenItFinishes`. It also acts on the re-offered message and gets `deleteCalls` = 2 with the task gone.
  - `deferredDeletionRetryIsOfferedAgainAfterAFailedCompletion` (C4). The message is `DeletionFailed`, not `CompletionFailed`, and the task is unchanged.
  - `deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone`, using the F8 wording. The message is `TaskMissing` and `deleteCalls` stays at 2.
  - `deletionRetryIsNotDeferredByAnotherTasksPendingCompletion`. This one is not in the plan. It checks that a Retry for task A is not deferred by task B's completion. Drop it if you think it is out of scope.
- **Renamed:** the three `completeBySwipe` calls (now at lines 831, 888 and 960) are `toggleCompletionBySwipe`.
- **Kept:** `failedDeleteMessageDoesNotRetryWhileTheTaskIsAlreadyBeingDeleted` and `failedDeleteMessageDoesNotRetryOnceAnEditorIsOpen` are unchanged and still cover the two ignored cases.
- **Helper:** I added an `assertNotEquals` import.

**`WeeklyPlannerRepositoryIntegrationTest.kt`** (androidHostTest, F1 wording)
- **Added:** `swipingTheSameTaskRightTwiceCompletesThenReopensAndStaysOpenAfterRestart`, on Room.
  - Task A is created, then `clock.advanceBy(1.minutes)`, then task B.
  - After each swipe it waits for the Room emission and checks the order and header counts.
  - After the second swipe it closes the database, reopens it, and checks A is incomplete with a null `completedAt`.
  - The second swipe uses the completed row taken from the emitted state.
- **Helpers:** I added `workTaskIds()`, `workTasksCounts()` and the `assertFalse` and `minutes` imports.

**Contract ambiguities**
- **Re-offer with an editor open:** a re-offered `DeletionFailed` is not tested while an editor is open. The addendum treats that as the existing rule, and I did not add a test for it.
- **Failed completion and deferral:** in the failed-completion deferral test, I assume the `DeletionFailed` message replaces the `CompletionFailed` message and that no `CompletionFailed` is shown, per C4. If the implementer keeps `CompletionFailed` visible for any moment, that test fails.

**After the join:** I need the implemented ViewModel, and I will run `:composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`.
