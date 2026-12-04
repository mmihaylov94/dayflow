**D010 code review: the swipe completion toggle change (snapshot `a30aea3e…f17c8`)**

No blocking findings in the reviewed scope. I read the 8-file diff and the five product files around it. The content manifest at `evidence/001-content.json` has the frozen fingerprint. The snapshot does not include any of the prompt's required doc updates.

## Findings

**1. nit (optional): no test checks that a deferred Retry is used only once.**
- **Where:** `WeeklyPlannerViewModel.kt:424-426`, where the deferred entry is removed. The tests are `WeeklyPlannerDeletionTest.kt:693-733` and `:736-768`.
- **Scenario:** if a later edit dropped the line `deferredDeletionRetries = deferredDeletionRetries - id`, every later checkbox or swipe completion on that task would show "Couldn't delete “Buy milk”." again. All four deferral tests would still pass, because each one ends with the task deleted or gone. The code is correct today; only the test is missing.
- **Smallest fix:** in `deletionRetryDuringAPendingCompletion…`, after line 724:
  - call `vm.onMessageShown(again)`, then `vm.setCompleted(vm.shown(), false)` and `runCurrent()`
  - assert `tasks.reopenCalls == 1` and `vm.uiState.message == null`
  - Alternatively, put the same steps in a small separate test.

**2. nit (optional): two assertions in the task-gone test can never fail.**
- **Where:** `WeeklyPlannerDeletionTest.kt:791` and `:794`.
- **Line 791:** the message "the view model made no further delete call" claims more than the check proves. Offering the Retry again never deletes by itself; only tapping Retry does. So this check cannot catch a broken drop.
- **Line 794:** `pendingDeletion.isEmpty()` is always true here.
- **What does test the drop:** `assertIs<TaskMissing>` at line 789. It would fail if a re-offered `DeletionFailed` replaced the message.
- **Fix:** reword or remove line 791's message. A minor related case: `WeeklyPlannerCompletionTest` asserts `assertFalse(staleSnapshot.isCompleted)` on an immutable snapshot. That is fine as a stated premise.

**3. nit (no change needed): a re-offered Retry can be stale if another delete path wins.**
- **Where:** `WeeklyPlannerViewModel.kt:424-430`, with `:163-164`. `startEditing` only checks `pendingDeletion`, and the row tap stays enabled while a completion is pending.
- **Scenario:**
  1. The user taps Retry during the completion, so it is deferred.
  2. The user opens the editor and deletes the task.
  3. The completion reaches storage first and returns `TaskUpdated`, so "Couldn't delete “X”." appears even though the editor delete then succeeds.
- **Why it is harmless:** acting on that message does nothing or nothing visible:
  - if an editor is open, it is ignored
  - if the id is in `pendingDeletion` or `deletedAwaitingListUpdate`, it is ignored
  - otherwise it calls `deleteFromList`, gets `TaskNotFound`, and quietly releases the task
- **Reachability:** this needs sub-second timing against Room. Plan C4 deliberately drops the Retry only on `TaskNotFound`.
- **Optional hardening:** skip the re-offer when `id in uiState.pendingDeletion`.

**4. nit (optional, mostly existing code): the new KDoc names physical sides, but the icon alignment depends on layout direction.**
- **Where:** `SwipeActionRow.kt:39-40` (KDoc), `:113` and `:120` (`CenterEnd` and `CenterStart`).
- **Scenario:** in a right-to-left layout, the icon for a right drag would sit at the right edge, under the sliding content. The alignment comes from c0c4997, and the app does not declare `supportsRtl`. Only the sentence "at the right … at the left" is new in this diff.
- **Fix:** say start/end in the KDoc, or use `AbsoluteAlignment.CenterLeft` and `CenterRight`. This can wait for a later task.

**Noted, no action:** a re-offered Retry has the same text as a new failure. The plan rules out new strings, and the path is host-tested only.

## Checked and clean
- **Toggle reads the latest state:** `toggleCompletionBySwipe` reads `shownTask(id)` when the drag is released, and takes the title from the shown task. If the task is not shown or the week is still loading, no storage call is made.
- **One shared in-flight guard:** checkbox, swipe and the `CompletionFailed` Retry all go through `changeCompletion`, and the row's gesture is off while a write is pending. The Retry repeats its original direction, as plan A5 requires.
- **Deferral has no races and does not leak:**
  - All the state changes happen on the main dispatcher, so the `pendingCompletion` check in `onMessageAction` and the `finally` block cannot interleave.
  - Each id in `pendingCompletion` has exactly one coroutine running, and its `finally` uses up the entry.
  - The map is keyed by task id, so one task's entry cannot affect another task.
  - The entry is removed before the `taskMissing` check, so dropping it leaves nothing behind.
- **Routing:** the order is editor, then `pendingDeletion` (which covers `deletedAwaitingListUpdate`), then `pendingCompletion`, then delete. This matches the plan and C5.
- **Message ids:** a re-offer gets a new id from `nextMessageId()`. `App.kt`'s `LaunchedEffect(message?.id)` then shows it again, and the id check in `onMessageAction` blocks actions from stale snackbars. The C4 replacement happens synchronously, so the `CompletionFailed` message never appears.
- **Icon:** I compared it with the extracted `baseline_undo_24.xml` and `icons_metadata.txt` in `C:\Users\mmiha\AppData\Local\Temp\claude\s\188271643588\scratchpad\undo-extract`. The path data is identical once the string halves are joined, the version is 13, and `autoMirrored="true"` matches.
- **Accessibility:** no regressions. The reveal icons stay decorative, and the checkbox's "Mark … complete" and "Reopen …" labels are still the accessible route.
- **No unrelated changes:** nothing outside the planned files changed, and no `completeBySwipe` remains under `apps/`.
- **Platform boundary:** the new import is the multiplatform Compose `ImageVector`, with no `android.*` references.

**Would the tests fail on the old code? (from reading the source; nobody has run them against the old code)**
- **Fail on the old code:**
  - `swipingACompletedTaskReopensIt`
  - `swipingAStaleIncompleteRowOfACompletedTaskReopensIt`
  - `swipingTheSameTaskTwiceCompletesThenReopens`
  - `swipeReopenFailureKeepsTheTaskCompletedAndRetryReopens`
  - the three deferral tests
  - the Room host test
- **Pass on the old code but still guard behaviour:**
  - `swipingAStaleCompletedRowOfAReopenedTaskCompletesIt` would fail if the toggle used the row's snapshot.
  - `checkboxAndSwipeShareTheInFlightGuard` would fail if the guard were bypassed.
  - `swipeWhileTheListLagsFollowsTheShownState` keeps the accepted Risk 1 behaviour as it is.
  - `deletionRetryIsNotDeferredByAnotherTasksPendingCompletion` checks the deferral stays per task.

## Pending checks and evidence gaps
- **Pending:** the test writer's `gradlew build` and `assembleDebug` run.
- **Earlier evidence:** the planner host tests passed 204/0/0. The 008 result does not name the fingerprint, so I am relying on your statement that it ran on this content. Running `build` covers that gap.
- **Not in this snapshot:**
  - Doc updates (R8): V1_SPEC AC-16 and AC-09, DECISIONS D-30 and P-15, README, ARCHITECTURE, IMPLEMENTATION_PLAN. The prompt requires them before delivery.
  - Emulator acceptance (R9). That belongs to dayflow-ui-review; I have not checked anything visually.
  - `Android checks` on the updated PR #11 head.

## Provisional verdict
No blocking findings in the reviewed scope; findings 1–4 are optional. The gate stays open until the `build` and `assembleDebug` results arrive.
