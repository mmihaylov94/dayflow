# Plan D002 (final): swipe right toggles completion, and list deletion Retry respects work in progress (PR #11)

I read files only, changed nothing and ran no commands. Ownership is unchanged and the plan adds no dependencies.

**Inputs:**
- Binding prompt: `docs/tasks/2026-12-04-swipe-completion-toggle/prompts/001.md`
- No clarification questions were asked (clarifications.md).
- Agent choices C1–C5 are adopted (decisions.md K2). They are agent choices, not user approval, and are recorded as P-15 proposed defaults.

## 1. Goal and exclusions

**Goal.** On PR #11, a left-to-right swipe toggles a weekly task's completion, using the task's latest observed state at release: an incomplete task is completed and a completed task is reopened. It goes through the checkbox's completion and retry path. During the drag the left side shows a checkmark for "complete" and a different reopen icon for "mark incomplete". A right-to-left swipe still deletes. The list's deletion Retry must respect a completion or deletion already running for the same task. If a completion is running, the Retry must be offered again once it finishes.

**Out of scope:**
- No change to deletion, the dialog, the editor delete, the 40% threshold, the gesture detector or storage.
- No new dependencies.
- No screen-reader swipe actions.
- No new user-visible strings.
- No edits to `docs/DESIGN.md`.
- No "hold the task pending until the list updates" change for completion (Risk 1, decided out of scope in section 9).

## 2. Current behaviour

- **Swipe right is a deliberate no-op on completed tasks.** `WeeklyPlannerViewModel.completeBySwipe` (`WeeklyPlannerViewModel.kt:89-93`) returns early for them. That followed the previous task's own instruction (`docs/tasks/2026-12-04-task-deletion-swipe/prompts/001.md:13`), which the new prompt supersedes.
- **There is one completion write path.** `changeCompletion` (`:390-407`) holds the in-flight guard (`pendingCompletion` or `pendingDeletion`), the storage call, and the `CompletionFailed` Retry message. `onMessageAction` re-runs it (`:307`).
- **This is the bug.** `onMessageAction(DeletionFailed)` (`:310-311`) calls `deleteFromList` whenever no editor is open. `deleteFromList` (`:413-414`) only guards `pendingDeletion`, so a Retry during that task's running completion starts a delete alongside it.
- **The reveal icon is hard-coded.** `SwipeActionRow.kt:105-119` always shows `PlannerIcons.Check`. The threshold is `SWIPE_THRESHOLD = 0.4f` (`:32`).
- **Wiring:**
  - `WeeklyPlannerScreen.kt:88, 114, 223, 246-250` passes `onCompleteBySwipe`.
  - `App.kt:95` binds it.
  - Snackbar flow (`App.kt:36-51`): each new message id is shown once, and tapping the action calls `onMessageAction`, which clears the message first.
- **Tests that encode the no-op:**
  - `WeeklyPlannerCompletionTest.swipingACompletedTaskChangesNothing` (`:203-219`)
  - `swipingWithAStaleIncompleteSnapshotOfACompletedTaskChangesNothing` (`:221-236`)
  - `completeBySwipe` is also called in `WeeklyPlannerDeletionTest.kt:700, 757, 829`.
- **Docs that encode the no-op:**
  - `docs/V1_SPEC.md:18` and AC-16 (`:77`)
  - `docs/DECISIONS.md` D-30 (`:38`) and P-15 C1, C3, C5 (`:50`)
  - `README.md:137`, `docs/ARCHITECTURE.md:3, 55`, `docs/IMPLEMENTATION_PLAN.md:3, 49, 51-52`

## 3. Requirements and decisions

**Confirmed by the prompt:**
- **R1.** Swipe right toggles completion, decided by the latest observed state at release.
- **R2.** It reuses the checkbox's completion and retry logic.
- **R3.** A checkmark shows for "complete" and a different reopen icon for "mark incomplete" during the drag.
- **R4.** Right-to-left swipe still deletes.
- **R5.** Deletion Retry respects a completion or deletion already running.
- **R6.** A Retry deferred behind a running completion stays available afterwards.
- **R7.** Tests replace the no-op test and cover both directions, a stale row, a failed reopen retried, and Retry during a running completion.
- **R8.** Update the v1 spec and the decision log.
- **R9.** Emulator check: swipe the same task right twice, then restart.

**Agent choices (adopted as K2, to record in P-15):**
- **C1.** Rename `completeBySwipe` to `toggleCompletionBySwipe` and `onCompleteBySwipe` to `onToggleCompletionBySwipe`.
- **C2.** The reopen icon is Material `undo`, 24 dp, tinted primary like the checkmark, and distinct by shape. Its source is in section 5.
- **C3.** The reveal icons stay decorative (`contentDescription = null`). The checkbox already speaks "Mark “title” complete" or "Reopen “title”" and remains the accessible route.
- **C4.** If a deletion Retry is deferred and the completion then fails, the deletion Retry is the message offered. It is the user's later action, and deleting makes the completion moot; the row still shows the true stored state. If the completion finds the task gone, the deferral is dropped and "no longer exists" is shown.
- **C5.** A deletion Retry while that task's delete is already running stays ignored. That delete reports its own outcome and offers its own Retry if it fails.

**Open product decisions:** none.

## 4. ViewModel changes (`WeeklyPlannerViewModel.kt`)

**Swipe direction from the latest state**

```kotlin
/** Swipe left to right: completes or reopens by the task's latest shown state; storage decides the result. */
fun toggleCompletionBySwipe(task: Task) {
    val shown = shownTask(task.id) ?: return   // decide from the shown list, not the row's snapshot
    changeCompletion(shown.id, shown.title, completed = !shown.isCompleted)
}
```

- "Latest observed state" means the latest list emission the ViewModel has applied.
- The in-flight guard is shared. Checkbox, swipe and `CompletionFailed` Retry all go through `changeCompletion`, and its guard is unchanged. The row also stays disabled while the task is pending (`enabled = !isTaskPending`).

**Deletion Retry fix**
- Add `private var deferredDeletionRetries: Map<TaskId, String> = emptyMap()` (task id to title).
- Route `onMessageAction(DeletionFailed)` like this, after clearing the message as today:
  - editor open: do nothing (unchanged)
  - `taskId in pendingDeletion`: do nothing (C5)
  - `taskId in pendingCompletion`: `deferredDeletionRetries += taskId to title`
  - otherwise: `deleteFromList(taskId, title)`

**How the deferred Retry stays available.**
- In `changeCompletion`'s `finally`, after removing the id from `pendingCompletion`, look up and remove any deferred entry for that id.
- Unless the outcome was `TaskNotFound` (tracked with a local flag), set `message = PlannerMessage.DeletionFailed(nextMessageId(), id, title)`.
- Setting it after the `catch` means it replaces a `CompletionFailed` (C4).
- The new id makes `App.kt` show the Retry snackbar again.

`PlannerUiState.kt` does not change.

## 5. UI changes

**`SwipeActionRow.kt`**
- Add a parameter `swipeRightIcon: ImageVector` and use it in place of the hard-coded `PlannerIcons.Check`.
- Tint stays primary. It stays decorative and start-aligned on `surfaceVariant`.
- Update the KDoc. The threshold, gesture detector and cancel behaviour are unchanged; nothing justifies changing them.

**`WeeklyPlannerScreen.kt`**
- Pass `swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check`.
- Pass `onSwipeRight = { onToggleCompletionBySwipe(task) }`.
- Rename the parameter in `WeeklyPlannerScreen` and `LoadedBody`, and update the comments at `:65-66` and `:246`.
- The icon follows recomposition, so it changes if the task's state changes during a drag.

**`App.kt`:** bind `onToggleCompletionBySwipe = viewModel::toggleCompletionBySwipe`.

**`PlannerText.kt`:** no change.

**`PlannerIcons.kt`:** add `Reopen` and update the `Check` comment to "swipe-to-complete reveal". The path data must be copied verbatim with a source comment (P-12). Sources, in order:

1. **Primary: the source the file already cites.** The entry `images/material/icons/materialicons/undo/baseline_undo_24.xml`, with its version from `icons_metadata.txt`, inside `C:\Program Files\Android\Android Studio\plugins\android\lib\android.jar`.
   - The jar exists; I confirmed it. The previous implementer copied `check` and `delete` from it (`docs/tasks/2026-12-04-task-deletion-swipe/agents/006-implementer-result.md:10`).
   - I could not confirm the `undo` entry itself, because Glob and Read cannot look inside a jar. The implementer confirms it by listing or extracting the jar into the scratchpad.
   - Copy the asset's `autoMirrored` flag as it is.
2. **Fallback, if the entry is missing or cannot be read: a local file I confirmed.** `C:\Users\mmiha\AppData\Local\Android\Sdk\platforms\android-37.1\data\res\drawable\ic_menu_undo_material.xml`.
   - It is AOSP, Apache 2.0, 24 dp with a 24-unit viewport, a single path, and no `autoMirrored`.
   - It is drawn in the Material Symbols style, slightly rounder than the filled Material Icons.
   - Its path uses `Q` commands, which Compose's `addPathNodes` supports.
   - If the fallback is used, the source comment names this file, and the P-12 docs text gains this second source.
3. **If neither can be read,** the implementer stops and reports. No path data may be typed from memory.

## 6. Files, ownership and parallel work

| Owner | Files |
|---|---|
| Implementer | `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`, `SwipeActionRow.kt`, `WeeklyPlannerScreen.kt`, `PlannerIcons.kt`, `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/App.kt` |
| Test writer | `commonTest/.../planner/WeeklyPlannerCompletionTest.kt`, `WeeklyPlannerDeletionTest.kt`, `androidHostTest/.../planner/WeeklyPlannerRepositoryIntegrationTest.kt`. `testing/FakeTaskOperations.kt` only if needed; `changeGate` and `changeFailures` already cover reopen. |
| Docs (after the join, read-only draft, then an applied patch) | `docs/V1_SPEC.md`, `docs/DECISIONS.md`, `docs/ARCHITECTURE.md`, `docs/IMPLEMENTATION_PLAN.md`, `README.md` |

**Settled interface:**
- `fun toggleCompletionBySwipe(task: Task)` replaces `completeBySwipe`.
- Deferral behaviour as in section 4. When offered again, the `DeletionFailed` keeps the same `taskId` and `title` with a new id.
- C4 and the `TaskNotFound` drop as in section 3.

**Join condition:** both are finished, and the planner host tests compile and pass together. The rename means the tests do not compile until the code lands.

## 7. Tests

**commonTest, `WeeklyPlannerCompletionTest`**
- **Replace** `swipingACompletedTaskChangesNothing` with `swipingACompletedTaskReopensIt`: 1 reopen, 0 completes, task incomplete, no message, nothing pending.
- **Replace** `swipingWithAStaleIncompleteSnapshotOfACompletedTaskChangesNothing` with `swipingAStaleIncompleteRowOfACompletedTaskReopensIt`.
- Add `swipingAStaleCompletedRowOfAReopenedTaskCompletesIt`.
- Add `swipingTheSameTaskTwiceCompletesThenReopens`. Seed a second incomplete Work Tasks task created later. Assert the swiped task moves after it and then back before it, and the header goes 0/2, then 1/2, then 0/2.
- Add `swipeReopenFailureKeepsTheTaskCompletedAndRetryReopens`: `CompletionFailed.completed == false`, the text reads "Couldn't reopen “…”.", Retry gives 2 reopen calls and an incomplete task.
- Add `checkboxAndSwipeShareTheInFlightGuard`: a gated checkbox change followed by a swipe, and the reverse, each send exactly one call.
- Rename all `completeBySwipe` calls. Keep the existing swipe tests that still hold: not-shown task, repeated swipes while pending, checkbox after swipe, swipe failure and Retry.

**commonTest, `WeeklyPlannerDeletionTest`**
- Add `deletionRetryDuringAPendingCompletionDeletesNothingAndIsOfferedAgainWhenItFinishes`:
  - the delete fails and a message appears
  - a gated completion is started
  - `onMessageAction` leaves `deleteCalls` at 1 and the message empty
  - releasing the gate applies the completion and shows a `DeletionFailed` with a new id for the same task and title
  - acting on it gives `deleteCalls` = 2 and the task gone
- Add `deferredDeletionRetryIsOfferedAgainAfterAFailedCompletion` (C4).
- Add `deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone`: `TaskMissing` is shown and no further delete call is made.
- Rename the calls at `:700, :757, :829`. Keep `failedDeleteMessageDoesNotRetryWhileTheTaskIsAlreadyBeingDeleted` and `failedDeleteMessageDoesNotRetryOnceAnEditorIsOpen`.

**androidHostTest, `WeeklyPlannerRepositoryIntegrationTest`**
- Add `swipingTheSameTaskRightTwiceCompletesThenReopensAndStaysOpenAfterRestart`, on Room with two tasks in one category.
- Wait for the Room emission between the two swipes.
- Assert row order and header counts after each swipe.
- Reopen the database and check the task is incomplete.

## 8. Acceptance criteria (testable) and documentation

**Acceptance criteria, mapped to V1_SPEC:**

| ID | Criterion | Verified by |
|---|---|---|
| A1 (AC-16, AC-07) | A left-to-right release past 40% on an incomplete task completes it, and on a completed task reopens it, with no dialog. The checkbox, the position within the category (D-15) and the header count (AC-14) update once storage confirms. | Common and host tests, emulator steps 2–3 |
| A2 (AC-16) | The direction comes from the shown list at release, not the row's snapshot. | Stale-row tests |
| A3 (AC-16) | During the drag, a checkmark shows for an incomplete task and the `undo` icon for a completed one. The trash icon on right-to-left is unchanged. | Emulator steps 2, 3, 5 |
| A4 (AC-16, AC-11 spirit) | Checkbox, swipe and Retry share one in-flight guard, so each change sends exactly one storage call. | Guard test, existing repeated-swipe test |
| A5 (AC-16) | A failed swipe completion or reopen keeps the task unchanged and offers Retry, which repeats the same direction. | Failure and Retry tests |
| A6 (AC-09) | Deletion Retry is ignored while an editor is open or the task's delete is running. During a running completion it deletes nothing; afterwards it is offered again unless the task is gone. | Deletion tests |
| A7 (AC-03, AC-10) | After swiping right twice, the task is incomplete after an offline restart. | Host test, emulator step 4 |

**Documentation updates:**
- **`V1_SPEC.md:18`:** swiping left to right toggles completion with no dialog, based on the task's latest shown state at release. The reveal is a checkmark for an incomplete task and a reopen icon for a completed one.
- **AC-16, proposed wording:**
  > Releasing a row dragged right to left past 40% of its width opens the delete dialog, the row returns to rest and the task stays listed until deleting succeeds. Releasing a row dragged left to right past 40% toggles completion with no dialog, by the task's latest shown state: an incomplete task is completed and a completed task is reopened. Its checkbox, position within its category and the header count update once storage confirms. During that drag a checkmark (incomplete) or a reopen icon (completed) shows at the left. A failed swipe completion or reopen keeps the task unchanged and offers Retry. A shorter drag, even a fast flick, does nothing. Vertical scrolling, tapping a row and tapping the checkbox still work.
- **`V1_SPEC.md:51` and AC-09, add:** "Retry does nothing while that task's delete is already running. While its completion is running, Retry deletes nothing then and is offered again when the completion finishes."
- **`DECISIONS.md`:**
  - D-30: replace "A left-to-right swipe completes an incomplete task with no dialog" with the toggle, citing the user's 2026-12-04 direction, which supersedes "leaves it completed".
  - P-15: update C1 (reopen icon), C2 (generic right action), C3 (Retry routing, deferral, C4 tie-break) and C5 (replaced by the toggle and the stale-row rule).
  - P-12: name the second icon source only if the fallback is used.
- **Other docs:**
  - `README.md:137`
  - `ARCHITECTURE.md:3, 55` (`toggleCompletionBySwipe`, deferred Retry)
  - `IMPLEMENTATION_PLAN.md:3, 49, 51-52`: mark deferred Retry as host-tested only.
  - `CLAUDE.md:5` stays as it is.

## 9. Verification, Risk 1 decision, risks and rollback

**Checks, in order:**
1. `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'`
2. `.\gradlew.bat build`
3. `Android checks` on the updated PR #11 head. Return the PR to draft before pushing and mark it ready only after checks pass on the new head. Leave it open.

**Emulator acceptance** (debug APK, throwaway tasks, screenshots as evidence):
1. Create "Swipe A", then "Swipe B", in Work Tasks. Expect 0/2 with A above B.
2. Drag A to the right past 40% and hold: the checkmark shows at the left. Release: the row returns to rest, it is checked, A is below B, and the header reads 1/2.
3. Drag A to the right again and hold: the visibly different reopen icon shows. Release: unchecked, A above B, 0/2.
4. Turn on airplane mode, force-stop and relaunch. A is unchecked, on top, and the header reads 0/2.
5. A right-to-left swipe still opens the delete dialog (Cancel). A short drag or flick does nothing. Vertical scrolling works.
6. Delete the test tasks.

The deferred Retry and the failure paths cannot be triggered on a device, so they are host-tested only; report them that way.

**Risk 1 decision: out of scope.** Storage confirms a completion before Room's list emission arrives, so there is a short window where `pendingCompletion` is cleared but the list still shows the old state. A swipe in that window would send the same direction again. I am leaving this alone because:
- The prompt says to reuse the checkbox's completion logic, and the checkbox has exactly the same window today. Fixing only the swipe would split the two paths; fixing both widens scope beyond the prompt.
- The outcome is harmless. Storage treats it as a no-op (D-17), no false success is shown, and the next emission shows the true state.
- In the window, the shown list really is the latest observed state, so the behaviour matches the prompt's wording.
- Human timing between two swipes is far longer than the emission delay, and the host test waits for the emission like a user would.

The deletion-style fix (hold the task pending until an emission reflects the change, F2) could be a later task covering both checkbox and swipe if the critic or user wants it.

**Remaining risks:**
1. **Accidental reopen.** A right swipe on a completed task now reopens it. That is intended, there is no undo, and swiping again or the checkbox restores it.
2. **C4 trade-off.** In the deferral edge case the "Couldn't mark complete" snackbar is never shown.
3. **Icon source.** If the jar entry is missing, the fallback is slightly different in style (Material Symbols). If neither source can be read, the implementer stops.
4. **Join timing.** Tests fail to compile until the rename lands.
5. **Emission gap.** Risk 1 as decided above.

**Rollback:** code and docs only. There is no schema, data or dependency change, so reverting the task's commits restores the previous behaviour.

## 10. Questions

None are material. C1–C5 are adopted agent choices.

---

## What changed since D001
- **C2 source checked:**
  - Android Studio's `android.jar` exists, but Glob and Read cannot confirm the `undo` entry inside it, so the implementer verifies it.
  - I named a fallback I could read: the SDK platform drawable `ic_menu_undo_material.xml`. It is in a different style and needs a P-12 note if used.
  - The stop-and-report instruction is kept for when neither source can be read.
- **Risk 1** is now an explicit out-of-scope decision with reasons.
- **Acceptance criteria** are now a testable table (A1–A7) mapped to V1_SPEC.
- **C1–C5** are marked as adopted agent choices (K2). The questions section is reduced to "none".
- **The docs list** now includes marking deferred Retry as host-tested only in `IMPLEMENTATION_PLAN.md`, and a P-12 note if the fallback is used.
- **Verification** now spells out the PR steps (back to draft, checks on the new head, leave open) and airplane mode in emulator step 4.
- Scope, ownership and the test list are unchanged.

**Relevant paths:**
- C:\Program Files\Android\Android Studio\plugins\android\lib\android.jar
- C:\Users\mmiha\AppData\Local\Android\Sdk\platforms\android-37.1\data\res\drawable\ic_menu_undo_material.xml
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
