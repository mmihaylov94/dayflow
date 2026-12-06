**Outcome:** I found no blocking findings in the reviewed scope. The code is ready to move to the device stage. Seven findings are optional: two minor, five nits. The emulator, visual and TalkBack checks still need to run.

Reviewed: the frozen snapshot `73511121…f5d05f` (`.dayflow/snapshot1.diff` and the files under `apps/mobile`). I did not edit anything or run any commands.

## Findings

1. **Minor (test gap): the shared-database test can't catch a regression to two database instances.** `composeApp/src/androidHostTest/kotlin/app/dayflow/data/ListPersistenceTest.kt:193-214` subscribes only after each write, so its first read sees the stored state either way.
   - **Failure:** if `createDayflowStorage` later builds a separate database for each repository, Room stops passing change notifications between them. The planner then wouldn't refresh after a list item is scheduled or checked, and the reminder runtime wouldn't react to a completion made from Lists (AC-62, AC-64). Every test would still pass.
   - **Fix:** start a `FlowRecorder` on `storage.tasks.observeWeek(week)` and on `storage.lists.observeList(id)` before the write, and wait for the live emission caused by the other repository.

2. **Minor (accessibility): a preparing trip row doesn't say it is already bought.** `composeApp/src/commonMain/kotlin/app/dayflow/lists/ui/TripScreen.kt:199` sets the spoken name from `preparingRowLabel(title, skipped, isExtra)`. The "Bought" or "Done" mark at lines 223-226 is visible but never spoken.
   - **Failure:** after "Change items", a TalkBack user can't tell which rows are bought. Skipping one also silently clears its mark.
   - **Fix:** when `item.isBought`, add ", bought" (Shopping list) or ", done" (Checklist) to `ListsText.preparingRowLabel`.

3. **Nit: Show on "Scheduled in…" can leave Lists while the task editor is open.** See `App.kt:139-143` and `WeeklyPlannerViewModel.kt:187-191`.
   - **Failure:** the long snackbar stays up after the user taps "Open task", because the editor shares the snackbar host. Tapping Show then switches to the week underneath the editor and resets Lists, so closing the editor lands on the week instead of the list.
   - **Fix:** in `App`, treat Show as a dismissal while `viewModel.uiState.editor != null`, or return early from `showTaskInWeek` when an editor is open.
   - The existing "Saved to {week}" Show behaves the same way, so this is not new behaviour.

4. **Nit: a failed precondition is offered as a retryable failure.** `ListsViewModel.kt:647-650` turns every exception, including `IllegalArgumentException`, into `WriteFailed` with Retry.
   - **Failure:** a Move with a stale target index (another delete commits first) fails `require(toIndex in 0 until count)`. Every Retry then fails the same way.
   - **Fix:** catch `IllegalArgumentException` separately and drop it without offering Retry; the list refreshes from storage anyway.

5. **Nit: misleading wording on Shopping list and Checklist delete.** `ListsText.kt:137-141` always adds "Scheduled tasks stay in your planner.", but these two kinds can't schedule tasks.
   - **Fix:** add the kind to `DeleteListConfirmation` and include the sentence only for a List. Keep the docs' wording in step.

6. **Nit: an unused parameter.** `CategoryChooserSheet` gained a `title` parameter, but `ListDetailScreen.kt:190` still shows the default "Choose a category".
   - **Fix:** pass a Lists-specific title or remove the parameter.

7. **Nit: the schedule sheet could get stuck as busy.** `confirmSchedule` (`ListsViewModel.kt:449`) sets the busy flag, then `schedule()` (line 737) returns early if the item already has a write in flight, without clearing that flag. The sheet then can't be dismissed until the user leaves Lists. `requestSchedule` already blocks items with a write in flight, so I found no realistic way to reach this.
   - **Fix:** on that early return, reset `isBusy` when the request came from the sheet.

## Verified OK

- **Deleting a linked task:** the item is unlinked inside the same `deleteTask` transaction, in both branches, before the row is deleted (`TaskRepository.kt:323-337`, `ListDao.detachTask`). The item keeps the task's completion as its checked state.
- **Edits keep the link:** splitting or restarting a series keeps the edited row's ID, so editing a linked task never leaves a dangling link. Only series deletions do, and reads treat those as unlinked and unchecked (W-4).
- **Duplicate scheduling:** the check and the insert run in one immediate transaction, backed by a unique index on `linked_task_id`. Tests cover repeated calls, calls after a restart and 8 concurrent calls, and the ViewModel guards against a double confirm.
- **Trips:** trip operations never write the reusable items, finishing deletes only the trip rows, skipping clears bought, and buying a skipped row is rejected. The trip lock covers add, edit, delete, move and import, and still holds after a restart.
- **Import:** only list items are written. Titles are trimmed and deduplicated, titles already on the list are skipped and counted, and items are appended in candidate order. The tests compare every raw task and series column and the reminder candidates before and after.
- **Schema:** `5.json` has `tasks` and `task_series` identical to `4.json` and adds only the four tables and four indexes. The upgrade is `AutoMigration(4, 5)` with no destructive fallback. Upgrades from v1, v2, v3 and v4 are tested, and a version-6 file fails with the specific 6→5 error and keeps its rows.
- **Architecture:** no `android.*`, `dalvik.*`, `java.*` or `javax.*` imports in shared code. Kinds and phases are stored by stable ID, screens reach storage only through `ListOperations`, and no build files changed.
- **ViewModel and App:**
  - Every write is guarded against duplicate taps.
  - `reset()` clears temporary state but keeps the loaded lists.
  - An "already scheduled" result opens the existing task only from the sheet that asked, and `App` also checks that Lists is still showing.
  - `openTaskInPlace` re-checks the editor and the screen after reading the task.
  - Back goes from import to detail to overview to the week. The editor replaces the Lists screen while open, so its Back handling wins.
- **Wording and accessibility:** Checklist text never says "shopping" or "bought". Menus and buttons are at least 48 dp, item rows 52 dp and trip rows 56 dp. Trip rows are whole-row targets with a role, state and action name, Move up and Move down are accessibility actions, and every swipe has a tap path.

## Not verified

- Emulator acceptance: AC-76 and AC-77, the in-place upgrade from a v4 install, a resume after reboot, reminder cancellation when a linked item is checked, and API 26.
- Anything visual: 200% text, 360 dp width, landscape with the keyboard open (the trip's pinned "Add extra" plus two buttons is the riskiest layout), dark theme, and spoken TalkBack. I didn't check any of these visually; that belongs to the UI review.
- Documentation (decisions, roadmap, specs, design guide, AGENTS.md and CLAUDE.md) is not in this snapshot, and that stage is still pending.
- `5.json` is untracked and must be in the commit.

## Gate status

The build passed on the unchanged snapshot (exit 0, 1,210 host tests with no failures, lint and both assembles). With that, the code-review gate is clear for this snapshot. Findings 1-7 are optional fixes; if any are applied, I'll re-check only the files that change. Emulator acceptance, the device and visual checks, and the docs stage remain open.
