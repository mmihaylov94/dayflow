# Plan revision 003: corrections addendum to D002

D002 together with this addendum is the complete binding plan. Each section below replaces the named D002 section or item in full. Every D002 section not listed here is unchanged. This addendum applies the findings accepted in decisions.md K5: F1, F2, F3, F4, F5, F7 and F8. F6 needed no change.

## Replaces §3, "Agent choices", first paragraph only (F2)

The bullets C1–C5 stay as written. Replace the heading line with:

> **Agent choices (adopted as K2).** The labels C1–C5 belong to this plan only. They are not the P-15 C1–C8 entries in `docs/DECISIONS.md`. Section 8 maps them onto P-15. The docs drafter must use P-15's own numbers in the decision log and must not reuse this plan's labels there.

## Replaces §5, the `PlannerIcons.kt` paragraph, source 2 only (F3)

Sources 1 and 3 are unchanged.

> 2. **Fallback, if the entry is missing or cannot be read: a local file I confirmed.** `C:\Users\mmiha\AppData\Local\Android\Sdk\platforms\android-37.1\data\res\drawable\ic_menu_undo_material.xml`.
>    - It is AOSP, Apache 2.0, 24 dp with a 24-unit viewport, a single path, and no `autoMirrored`.
>    - It is drawn in the Material Symbols style.
>    - Its path uses `Q` commands, which Compose's `addPathNodes` supports.
>
>    If the fallback is used, the implementer updates two places in `PlannerIcons.kt`:
>    - **The `Reopen` comment** names this file and its AOSP Apache 2.0 origin.
>    - **The object header** (`PlannerIcons.kt:10-17`) is reworded so it no longer claims every icon comes from the Android Studio Material Icons bundle. It must name the bundle as the source of all other icons and this SDK drawable as the source of `Reopen`.
>
>    The docs role then updates P-12 to match (§8). The implementer's result must say which source was used.

## Replaces §7, "commonTest, `WeeklyPlannerCompletionTest`": add one bullet after the `checkboxAndSwipeShareTheInFlightGuard` bullet (F5)

> - Add `swipeWhileTheListLagsFollowsTheShownState`. It pins the Risk 1 behaviour:
>   - Seed an incomplete task and set `tasks.holdEmissions = true`.
>   - Run `setCompleted(shown, true)` and `runCurrent()`. Storage has now completed the task, the shown list still shows it incomplete, and `pendingCompletion` is empty.
>   - Run `toggleCompletionBySwipe(shown)` and `runCurrent()`.
>   - Assert that the swipe sent exactly one storage call, in the shown-state direction: `completeCalls` goes from 1 to 2 and `reopenCalls` stays 0.
>   - Assert no message and nothing pending.
>   - Set `holdEmissions = false` and `runCurrent()`. The task is shown completed.

## Replaces §7, "commonTest, `WeeklyPlannerDeletionTest`", third bullet (F8)

> - Add `deferredDeletionRetryIsDroppedWhenTheCompletionFindsTheTaskGone`:
>   - The first delete fails, so `deleteCalls` is 1 and a `DeletionFailed` message appears.
>   - Start a gated completion and tap Retry, which is deferred.
>   - Remove the task with `tasks.deleteTask(task.id)`, as in `WeeklyPlannerDeletionTest.kt:779`. `deleteCalls` is now 2.
>   - Release the gate.
>   - Assert the message is `TaskMissing`, no `DeletionFailed` is offered again, and `deleteCalls == 2`. That means the ViewModel made no further delete call.

## Replaces §7, "androidHostTest, `WeeklyPlannerRepositoryIntegrationTest`" (F1)

> - Add `swipingTheSameTaskRightTwiceCompletesThenReopensAndStaysOpenAfterRestart`, on Room with two tasks in one category:
>   - Create A, call `clock.advanceBy(1.minutes)` (`TestClock.advanceBy(Duration)`), then create B. The creation times differ, so the order does not depend on the repository's random IDs (`TaskOrdering.kt`).
>   - Before any swipe, assert A is above B and the header reads 0/2.
>   - Swipe A to the right and wait for the Room emission. Assert A is below B and the header reads 1/2.
>   - Swipe A to the right again and wait for the emission. Assert A is above B and the header reads 0/2.
>   - Reopen the database and check A is incomplete.

## Replaces §8, acceptance rows A2 and A6 (F5, F7)

| ID | Criterion | Verified by |
|---|---|---|
| A2 (AC-16) | The direction comes from the shown list at release, not the row's snapshot. This includes the short window after storage confirms but before the list updates: the swipe follows what is shown, sends one storage call and shows no message. | Stale-row tests, `swipeWhileTheListLagsFollowsTheShownState` |
| A6 (AC-09) | Deletion Retry is ignored while an editor is open or the task's delete is running. During a running completion it deletes nothing; afterwards it is offered again unless the task is gone. A Retry offered again while an editor is open also does nothing; that is the existing "editor open" rule, not new behaviour. | Deletion tests |

## Replaces §8, the `DECISIONS.md` bullet under "Documentation updates" (F2, F3)

> - **`DECISIONS.md`:**
>   - **D-30:** replace "A left-to-right swipe completes an incomplete task with no dialog" with the toggle. Cite the user's 2026-12-04 direction, which supersedes "leaves it completed".
>   - **P-15, mapped from this plan's choices:**
>
>     | P-15 entry | Change | Source in this plan |
>     |---|---|---|
>     | C1 (reveal) | The left reveal is a checkmark (primary) for an incomplete task and the `undo` reopen icon (primary) for a completed one. The trash stays as it is. All reveal icons stay decorative. | Plan C2, C3 |
>     | C2 (custom row) | No change. | none |
>     | C3 (Retry) | Add: list Retry is ignored while an editor is open or the task's delete is running. While the task's completion runs, Retry is deferred and offered again when the completion finishes. A completion failure in that window yields to the deletion Retry. A task found gone drops it. | Plan C4, C5 |
>     | C4, C6, C7 | No change. C6's locks still apply to the toggle. | none |
>     | C5 (completed-task swipe) | Replace: a left-to-right swipe toggles completion through the checkbox's path, decided by the task's latest shown state at release, so a stale row follows the list. | R1, R2 |
>     | C8 (directions) | "right-to-left deletes, left-to-right toggles completion". The rest is unchanged. | R1, R4 |
>
>     Plan C1 (the rename) has no P-15 entry. It appears only in `ARCHITECTURE.md:55`.
>   - **P-12:** only if the fallback icon is used. Name the AOSP SDK drawable as the source of the reopen icon, next to the Android Studio bundle. This matches the `PlannerIcons.kt` header change in §5.

## Replaces §9, "Emulator acceptance" (F4)

> **Emulator acceptance** (debug APK, throwaway tasks, screenshots as evidence):
> 1. Choose a week and category for the test. A category showing 0/0 is preferred, for example Work Tasks in a future week. Otherwise record its starting count as c/t.
> 2. Create "Swipe A", then "Swipe B", in that category. The header reads c/(t+2), with A directly above B among the incomplete tasks.
> 3. Drag A to the right past 40% and hold: the checkmark shows at the left. Release and check:
>    - the row returns to rest and the checkbox is checked
>    - A moves into the category's completed group, below every incomplete task including B
>    - the header reads (c+1)/(t+2)
> 4. Drag A to the right again and hold: the visibly different reopen icon shows. Release and check: unchecked, A back directly above B, header c/(t+2).
> 5. Turn on airplane mode, force-stop and relaunch, then go back to the same week. A is unchecked and above B, and the header reads c/(t+2).
> 6. A right-to-left swipe still opens the delete dialog (Cancel). A short drag or flick does nothing. Vertical scrolling works.
> 7. Delete the test tasks and check the header returns to c/t.
>
> The deferred Retry and the failure paths cannot be triggered on a device, so they are host-tested only; report them that way.

## Replaces §9, "Risk 1 decision", final paragraph only (F5)

> Risk 1 stays out of scope. The new commonTest `swipeWhileTheListLagsFollowsTheShownState` pins the current behaviour, so any later change to it shows up as a test failure. The deletion-style fix (hold the task pending until an emission reflects the change, F2 of the previous task) could be a later task covering both checkbox and swipe, if the critic or user wants it.

---

**Ownership and interfaces are unchanged.**
- **Ownership:** the implementer owns `WeeklyPlannerViewModel.kt`, `SwipeActionRow.kt`, `WeeklyPlannerScreen.kt`, `PlannerIcons.kt` and `App.kt`. If the fallback icon is used, its `PlannerIcons.kt` header edit stays inside that file. The test writer owns the three test files. Docs are edited after the join.
- **Interfaces:** `toggleCompletionBySwipe(task: Task)`, the deferral behaviour, the re-offered `DeletionFailed` (same task and title, new id) and the `swipeRightIcon: ImageVector` parameter are all as in D002.
- **Additions:** the test writer has one new commonTest (F5). The two other test changes (F1 clock, F8 count) stay within the test writer's files. The fake needs no changes.

**Remaining risks** (unchanged from D002 apart from this note):
1. **Accidental reopen.** A right swipe on a completed task now reopens it, as the user intended.
2. **C4 trade-off.** In the deferral edge case the completion-failure snackbar is never shown.
3. **Icon source.** Whether the `undo` entry is in the jar is still unconfirmed. If the fallback is used, the icon is slightly different in style and the header and P-12 need updating.
4. **Join timing.** Tests fail to compile until the rename lands.
5. **Emission gap.** Risk 1 stays out of scope and is now pinned by a test.

**Relevant files:**
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-04-swipe-completion-toggle\agents\004-critic-result.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\TestClock.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\WeeklyPlannerRepositoryIntegrationTest.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\WeeklyPlannerCompletionTest.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\WeeklyPlannerDeletionTest.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerIcons.kt
- c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md
