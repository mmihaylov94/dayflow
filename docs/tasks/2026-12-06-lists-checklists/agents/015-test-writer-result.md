D015 is done: the tests are written against your signatures, and I did not run Gradle. Nothing is compiled yet, so a compile slip is possible. All edits are under `apps/mobile/composeApp/src/`, none to product code, and I did not need to change `FakeListOperations.kt`.

**`androidHostTest/.../data/ListPersistenceTest.kt` (finding 1).** I rewrote `theAppStorageSharesOneAppPrivateDatabaseBetweenTasksAndLists`.
- A `FlowRecorder` on `storage.tasks.observeWeek(week)` and another on `storage.lists.observeList(id)` are both live before any write.
- It calls `storage.lists.scheduleItem` and waits for the live emission that contains the new task.
- It then completes the task through `storage.tasks` and waits for the live emission with the item checked.
- A regression to two database instances would never invalidate either subscription, so the 5-second wait would time out and the test would fail.

**`commonTest/.../lists/ui/ListsRowsTest.kt`**
- I updated the existing `preparingRowLabel` and `deleteListMessage` calls to the new signatures.
- `aBoughtPreparingRowSpeaksItsMarkInTheKindsWording` covers ", bought", ", done", the extra-row example and the unbought case (finding 2).
- `aSkippedPreparingRowNeverSpeaksTheBoughtMark` covers finding 2's rule that a skipped row never shows the mark.
- `theDeleteQuestionPromisesScheduledTasksOnlyForPlainLists` checks the exact text for each kind, with and without a trip (finding 5).

**`commonTest/.../lists/ui/ListsViewModelTest.kt`**
- The existing `DeleteListConfirmation` call site now passes `kind = ListKind.CHECKLIST`.
- `theDeleteQuestionCarriesTheListsKind` checks the kind on `deleteListConfirm` for a List and a Shopping list (finding 5).
- Three tests cover finding 4:
  - `aFailedPreconditionIsDroppedWithoutAMessageAndFreesTheRow` uses `moveItem`, then checks the next move works.
  - `aFailedPreconditionOfAnyRowWriteIsDroppedWithoutAMessage` uses `setItemChecked` and `deleteItem`.
  - `anyOtherFailureOfAMoveStillOffersRetry` covers a non-precondition failure.
- `confirmingWhileTheItemHasAnotherWriteInFlightLeavesTheSheetUsable` checks that `isBusy` returns to false, nothing is scheduled, and the same sheet can schedule once the other write ends (finding 7).
