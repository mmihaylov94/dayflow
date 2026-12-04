# Plan D001: swipe right toggles completion, and list deletion Retry respects work in progress (PR #11)

**Draft status:** this plan is complete. I read only the files I needed, changed nothing and ran no commands. Nothing here needs the user to decide before implementation. Two low-stakes choices (C2, C4) are proposed defaults to record in P-15.

## 1. Goal and exclusions

**Goal.** On PR #11, a left-to-right swipe toggles a task's completion, decided by the task's latest observed state when the finger lifts. It goes through the checkbox's completion and retry path. The list's deletion Retry must respect a completion or deletion already running for the same task. If a completion is running, the Retry must be offered again once it finishes.

**Out of scope:**
- No change to right-to-left deletion, the dialog, the editor delete, the 40% threshold, the gesture detector or storage.
- No new dependencies.
- No screen-reader swipe actions.
- No edits to `docs/DESIGN.md`.
- No new user-visible strings. The reveal icons stay decorative.

## 2. Current behaviour

- **Swipe right is a deliberate no-op on completed tasks.** `WeeklyPlannerViewModel.completeBySwipe` (`WeeklyPlannerViewModel.kt:89-93`) looks the task up in the shown list and returns early when it is completed. The previous task's own prompt asked for this ("repeating it on a completed task leaves it completed", `docs/tasks/2026-12-04-task-deletion-swipe/prompts/001.md:13`). The user's new prompt supersedes it.
- **There is one write path for completion.** `changeCompletion` (`:390-407`) has the in-flight guard (`pendingCompletion` or `pendingDeletion`), the storage call, and the `CompletionFailed` message with Retry, which is re-run in `onMessageAction` (`:307`).
- **This is the bug.** `onMessageAction(DeletionFailed)` (`:310-311`) calls `deleteFromList` whenever no editor is open. `deleteFromList` (`:413-414`) only guards `pendingDeletion`. So tapping Retry while that task's completion is running starts a delete alongside it.
- **The reveal icon is hard-coded.** `SwipeActionRow.kt:105-119` always shows `PlannerIcons.Check` for a right swipe. The threshold is `SWIPE_THRESHOLD = 0.4f` (`:32`).
- **Wiring:**
  - `WeeklyPlannerScreen.kt:88, 114, 223, 246-250` passes `onCompleteBySwipe` and sets `enabled = !isTaskPending`.
  - `App.kt:95` binds it to `viewModel::completeBySwipe`.
  - Snackbar flow (`App.kt:36-51`): a message with a new id is shown. Tapping the action calls `onMessageAction`, which clears the message first.
- **Tests that encode the no-op:**
  - `WeeklyPlannerCompletionTest.swipingACompletedTaskChangesNothing` (`:203-219`)
  - `swipingWithAStaleIncompleteSnapshotOfACompletedTaskChangesNothing` (`:221-236`)
  - `completeBySwipe` is also called in `WeeklyPlannerDeletionTest.kt:700, 757, 829`.
- **Docs that encode the no-op:**
  - `docs/V1_SPEC.md:18` and AC-16 (`:77`)
  - `docs/DECISIONS.md` D-30 (`:38`) and P-15 C1, C3, C5 (`:50`)
  - `README.md:137`, `docs/ARCHITECTURE.md:3, 55`, `docs/IMPLEMENTATION_PLAN.md:3, 49, 51`

## 3. Requirements mapped to changes

**Confirmed by the prompt:**

| Requirement | Change |
|---|---|
| R1. Swipe right toggles, using the latest observed state at release | ViewModel `toggleCompletionBySwipe` |
| R2. Reuse the checkbox's completion and retry logic | Delegate to `changeCompletion`; no new write path |
| R3. Checkmark for "complete", a different reopen icon for "mark incomplete", during the drag | `SwipeActionRow` icon parameter, new `PlannerIcons` entry, screen picks the icon from `task.isCompleted` |
| R4. Right-to-left swipe still deletes | Unchanged |
| R5. Deletion Retry respects a completion or deletion already running | `onMessageAction(DeletionFailed)` routing |
| R6. A Retry deferred behind a running completion stays available afterwards | Deferral map; Retry offered again when the completion finishes |
| R7. Tests: replace the no-op test; cover both directions, a stale row, a failed reopen retried, Retry during a running completion | Section 6 |
| R8. Update the v1 spec and the decision log | Section 7 |
| R9. Emulator: swipe the same task right twice; restart | Section 8 |

**Implementation choices (to record as P-15 updates, not user decisions):**
- **C1.** Rename `completeBySwipe` to `toggleCompletionBySwipe` and `onCompleteBySwipe` to `onToggleCompletionBySwipe`. The old name would be misleading.
- **C2.** The reopen icon is Material `undo` (filled, 24 dp), in the primary colour like the checkmark. It is distinct by shape.
  - The path data must be copied verbatim from Android Studio's bundled `baseline_undo_24.xml`, keeping its `autoMirrored` flag and noting the version (P-12 rule).
  - If that file is not available locally, the implementer stops and reports rather than typing the path from memory.
- **C3.** The reveal icons stay decorative (`contentDescription = null`). The checkbox already speaks "Mark “title” complete" or "Reopen “title”", so it remains the accessible route.
- **C4.** If a deletion Retry is deferred and the completion then fails, the deletion Retry is the message offered. It is the user's later action, and deleting makes the completion moot. The row still shows the true stored state, so no false success appears. The cost is that the "Couldn't mark complete" snackbar is never shown. If the completion finds the task gone (`TaskNotFound`), the deferral is dropped and "no longer exists" is shown.
- **C5.** A deletion Retry while that task's delete is already running stays ignored. That delete reports its own outcome, and offers its own Retry if it fails.

## 4. ViewModel changes (`WeeklyPlannerViewModel.kt`)

**Swipe direction from the latest state**

```kotlin
/** Swipe left to right: completes or reopens by the task's latest shown state; storage decides. */
fun toggleCompletionBySwipe(task: Task) {
    val shown = shownTask(task.id) ?: return   // stale or missing row: decide from the shown list, not the row snapshot
    changeCompletion(shown.id, shown.title, completed = !shown.isCompleted)
}
```

**Shared in-flight guard.** Checkbox, swipe and `CompletionFailed` Retry all go through `changeCompletion`. Its guard (`id in pendingCompletion || id in pendingDeletion`) stays as it is. The row also stays disabled while the task is pending.

**Deletion Retry fix**
- Add `private var deferredDeletionRetries: Map<TaskId, String> = emptyMap()` (task id to title). It is internal ViewModel state, like `deletedAwaitingListUpdate`.
- Route `onMessageAction(DeletionFailed)` like this, after clearing the message as today:
  - editor open: do nothing (unchanged, C3)
  - `taskId in pendingDeletion`: do nothing (C5)
  - `taskId in pendingCompletion`: `deferredDeletionRetries += taskId to title`
  - otherwise: `deleteFromList(taskId, title)`

**How the deferred Retry stays available.**
- In `changeCompletion`'s `finally`, after removing the id from `pendingCompletion`, look up a deferred entry for that id.
- If there is one, remove it. Then, unless the outcome was `TaskNotFound`, set `message = PlannerMessage.DeletionFailed(nextMessageId(), id, title)`.
- The new message id makes `App.kt`'s `LaunchedEffect(message?.id)` show the Retry snackbar again.
- `changeCompletion` needs a local flag recording a `TaskNotFound` outcome.

`PlannerUiState.kt` does not change.

## 5. UI changes

**`SwipeActionRow.kt`**
- Add a parameter `swipeRightIcon: ImageVector` and use it in place of the hard-coded `PlannerIcons.Check`.
- Tint stays primary. It stays decorative and start-aligned on the `surfaceVariant` background.
- Update the KDoc. The threshold, gesture detector and cancel behaviour are unchanged; nothing justifies changing them.

**`WeeklyPlannerScreen.kt`**
- Pass `swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check`.
- Pass `onSwipeRight = { onToggleCompletionBySwipe(task) }`.
- Rename the parameter in `WeeklyPlannerScreen` and `LoadedBody`, and update the comments at `:65-66` and `:246`.
- The icon follows recomposition: if the task's state changes during a drag, the icon updates.

**`PlannerIcons.kt`**
- Add `Reopen`, with the source comment "`undo`, vN: the swipe-to-reopen reveal".
- Update the `Check` comment to "swipe-to-complete reveal".

**`App.kt`:** bind `onToggleCompletionBySwipe = viewModel::toggleCompletionBySwipe`.

**`PlannerText.kt`:** no change.

## 6. Files, ownership and tests

**Ownership (disjoint, so implementer and test writer can run in parallel):**

| Owner | Files |
|---|---|
| Implementer | `commonMain/.../planner/WeeklyPlannerViewModel.kt`, `SwipeActionRow.kt`, `WeeklyPlannerScreen.kt`, `PlannerIcons.kt`, `commonMain/.../App.kt` |
| Test writer | `commonTest/.../planner/WeeklyPlannerCompletionTest.kt`, `WeeklyPlannerDeletionTest.kt`, `androidHostTest/.../planner/WeeklyPlannerRepositoryIntegrationTest.kt`. `testing/FakeTaskOperations.kt` only if needed; `changeGate` and `changeFailures` already cover reopen. |
| Docs (after the join) | `docs/V1_SPEC.md`, `docs/DECISIONS.md`, `docs/ARCHITECTURE.md`, `docs/IMPLEMENTATION_PLAN.md`, `README.md` |

**Settled interface:**
- `fun toggleCompletionBySwipe(task: Task)` replaces `completeBySwipe`.
- Deferral behaviour as in section 4. When offered again, the message has the same `taskId` and `title` and a new id.

**Join condition:** both are done, then the planner tests compile and pass together.

**commonTest, `WeeklyPlannerCompletionTest`**
- Replace `swipingACompletedTaskChangesNothing` with `swipingACompletedTaskReopensIt`: 1 reopen, 0 completes, task incomplete, no message, nothing pending.
- Replace `swipingWithAStaleIncompleteSnapshotOfACompletedTaskChangesNothing` with `swipingAStaleIncompleteRowOfACompletedTaskReopensIt`.
- Add `swipingAStaleCompletedRowOfAReopenedTaskCompletesIt`.
- Add `swipingTheSameTaskTwiceCompletesThenReopens`. Seed a second incomplete task in the same category, created later. Assert the order changes (swiped task last, then first again) and the Work Tasks header goes 0/2, then 1/2, then 0/2.
- Add `swipeReopenFailureKeepsTheTaskCompletedAndRetryReopens`: `CompletionFailed.completed == false`, text "Couldn't reopen “…”.", Retry gives 2 reopen calls and an incomplete task.
- Add `checkboxAndSwipeShareTheInFlightGuard`: a gated checkbox change followed by a swipe, and the reverse, each send exactly one call.
- Rename every `completeBySwipe` call. Keep the existing swipe tests that still hold (not-shown task, repeated swipes, checkbox after swipe, swipe failure and Retry).

**commonTest, `WeeklyPlannerDeletionTest`**
- Add `deletionRetryDuringAPendingCompletionDeletesNothingAndIsOfferedAgainWhenItFinishes`:
  - the delete fails and a message appears
  - a gated completion is started
  - `onMessageAction` leaves `deleteCalls` at 1 and the message empty
  - releasing the gate applies the completion and shows a `DeletionFailed` with a new id for the same task
  - acting on it gives `deleteCalls` = 2 and the task gone
- Add `deferredDeletionRetryIsOfferedAgainAfterAFailedCompletion` (C4).
- Add `deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone`: `TaskMissing` is shown and no further delete call is made.
- Rename the calls at `:700, :757, :829`. Keep `failedDeleteMessageDoesNotRetryWhileTheTaskIsAlreadyBeingDeleted` and `...OnceAnEditorIsOpen`.

**androidHostTest, `WeeklyPlannerRepositoryIntegrationTest`**
- Add `swipingTheSameTaskRightTwiceCompletesThenReopensAndStaysOpenAfterRestart`, on Room with two tasks in one category.
- Wait for the Room emission between the two swipes.
- Assert the row order and the header counts after each swipe.
- Reopen the database and check the task is incomplete.

## 7. Documentation updates (docs role, after the code is joined)

**`V1_SPEC.md:18`:** swiping left to right toggles completion with no dialog, based on the task's latest shown state at release. The reveal is a checkmark for an incomplete task and a reopen icon for a completed one.

**AC-16, proposed wording (testable):**
> Releasing a row dragged right to left past 40% of its width opens the delete dialog, the row returns to rest and the task stays listed until deleting succeeds. Releasing a row dragged left to right past 40% toggles completion with no dialog, by the task's latest shown state: an incomplete task is completed and a completed task is reopened. Its checkbox, position within its category and the header count update once storage confirms. During that drag a checkmark (incomplete) or a reopen icon (completed) shows at the left. A failed swipe completion or reopen keeps the task unchanged and offers Retry. A shorter drag, even a fast flick, does nothing. Vertical scrolling, tapping a row and tapping the checkbox still work.

**`V1_SPEC.md:51` and AC-09, add:** "Retry does nothing while that task's delete is already running. While its completion is running, Retry deletes nothing then and is offered again when the completion finishes."

**`DECISIONS.md`:**
- D-30: replace "A left-to-right swipe completes an incomplete task with no dialog" with the toggle. Cite the user's 2026-12-04 direction, which supersedes the earlier "leaves it completed".
- P-15: update C1 (reopen icon), C3 (Retry routing and deferral, C4 tie-break), C5 (replaced by the toggle and the stale-row rule) and C2 (generic right action).

**Other docs:** `README.md:137`, `ARCHITECTURE.md:3, 55` (`toggleCompletionBySwipe`, deferred Retry), `IMPLEMENTATION_PLAN.md:3, 49, 51-52`. `CLAUDE.md:5` stays as it is ("swipe actions" is generic).

## 8. Verification, risks and rollback

**Checks, in order:**
1. `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`
2. `.\gradlew.bat build` (full build, lint, shared-source check, host tests)
3. CI `Android checks` on the updated PR head

**Emulator acceptance** (debug APK, throwaway tasks):
1. Create "Swipe A", then "Swipe B", in Work Tasks. Expect the header at 0/2 and A above B.
2. Drag A to the right past 40% and hold. The checkmark shows at the left. Release: the row returns to rest, the checkbox is checked, A moves below B, and the header reads 1/2.
3. Drag A to the right again and hold. The reopen icon shows and is visibly different. Release: unchecked, A back above B, header 0/2.
4. Force-stop the app and relaunch it (offline). A is unchecked, on top, and the header reads 0/2.
5. Sanity checks: a right-to-left swipe still opens the delete dialog (Cancel); a short drag or flick does nothing; vertical scrolling works.
6. Delete the test tasks and capture screenshots as evidence.

Retry during a running completion cannot be triggered on a device, so that case is covered by host tests only; report it that way.

**Risks:**
1. **Gap before the list updates.** `pendingCompletion` is cleared when storage returns, possibly before Room's emission. A swipe in that gap would use the old state and send the same direction again, which storage treats as a no-op. The checkbox has the same gap today, and human timing makes it unlikely. The fix would be holding the task pending until the list reflects the change, as deletion does (F2); that is out of scope unless the critic wants it.
2. **Accidental reopen.** A right swipe on a completed task now reopens it. That is intended, there is no undo, and swiping again or the checkbox restores it.
3. **C4 trade-off.** In that edge case the completion-failure snackbar is never shown.
4. **Icon provenance.** The `undo` path must be copied verbatim from the bundle (P-12).
5. **Join timing.** Tests fail to compile until the rename lands, which is why they join.
6. **Publishing.** PR #11 is open and not a draft. Return it to draft before pushing, then require checks on the new head.

**Rollback:** code and docs only. There is no schema, data or dependency change, so reverting the task's commits on the branch restores the previous behaviour safely.

## 9. Questions

None are material. The prompt settles every user-facing behaviour except two low-stakes cases: the reopen icon's shape (C2) and which message wins in the deferral edge case (C4). They follow the existing P-15 pattern of agent choices open for review. If the coordinator wants user input anyway, these are the options:
- **C2:** `undo` (recommended, clearly different from the checkmark) or `remove_done`.
- **C4:** offer the deletion Retry (recommended), or show the completion failure and drop the Retry, which breaks R6.

**Relevant files:**
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerIcons.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\WeeklyPlannerCompletionTest.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\WeeklyPlannerDeletionTest.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\WeeklyPlannerRepositoryIntegrationTest.kt
- c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md
- c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md
- c:\Users\mmiha\Programming\Dayflow\docs\ARCHITECTURE.md
- c:\Users\mmiha\Programming\Dayflow\docs\IMPLEMENTATION_PLAN.md
- c:\Users\mmiha\Programming\Dayflow\README.md
