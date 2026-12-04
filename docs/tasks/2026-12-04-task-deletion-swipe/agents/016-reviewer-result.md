The repairs hold up: no blocking findings in the repair delta. **Gate: approve, conditional on D015 and the post-repair emulator run.** One leftover nit on finding 6, and three optional wording fixes in the docs patch.

I reviewed `.dayflow/task-deletion-swipe-diff-2.patch` and the current versions of the five changed files. I could not recompute the b7341966 fingerprint myself.

## Accepted findings

1. **F1, a cancelled drag fired its action: fixed.** `SwipeActionRow.kt:71-96` now uses `detectHorizontalDragGestures`.
   - Release decides by position (40%, speed ignored), fires the action, then animates back to rest.
   - `onDragCancel` only animates back.
   - If the row becomes disabled mid-drag, the gesture restarts and the existing `LaunchedEffect(enabled)` returns the row to rest.
   - The swipe callbacks use `rememberUpdatedState`, so a long-lived gesture never calls stale actions.
   - Drag movement is consumed and applied immediately, so release always reads the final position.
   - Taps, the checkbox and vertical scrolling work as before at the code level: the default touch slop is kept, and a parent scroll still wins when vertical movement passes slop first.

2. **F2, a deleted row was briefly re-enabled: fixed.** `WeeklyPlannerViewModel.kt:57-61, 370-387, 413-464`
   - Only deletes that storage has already confirmed are released by a list update. A delete still waiting for storage stays pending even across a week change; `deleteStillInFlightStaysPendingWhenTheWeekChangesAndBack` would fail if that broke.
   - A failure releases the ID at once.
   - A task the list no longer shows is released immediately, so nothing gets stuck.
   - I found no way to leave an ID pending forever. Storage only reports "deleted" or "not found" when the row is gone, so Room always sends a later update without it.
   - The new tests would fail under the old code, because they use the fake's new `holdEmissions` switch.

3. **F3, list Retry does nothing while an editor is open: rejected, and I accept that.** It is plan-accepted, and the docs record it in P-15 C3.

4. **F4, a delete request ignored a pending completion: fixed.** `requestDelete` now checks `isTaskPending` (line 100), and `deleteRequestIsIgnoredWhileTheTasksCompletionIsPending` covers it.

5. **F5, a test didn't exercise the guards it appeared to: fixed.**
   - `confirmingTheEditorDeleteDialogIsIgnoredWhileASaveIsRunning` reaches "dialog open while a save runs" for real, by saving with the dialog open.
   - `confirmingTheDialogReopenedAfterAFailureCannotStartASecondDeleteWhileTheRetryRuns` covers the deleting guard in `confirmEditorDelete`.
   - I agree that "retry while saving" can't happen, because a save that starts clears the failure flag.

6. **F6, the row's offset mirrored in right-to-left layouts: partly fixed (nit, not blocking).**
   - The sliding content now uses `absoluteOffset`.
   - The reveal icons still use layout-relative `Alignment.CenterEnd`/`CenterStart` (`SwipeActionRow.kt:110, 117`).
   - In a right-to-left layout, the trash icon would sit on the left, under the content sliding left. So the KDoc's "Directions are physical in every layout direction" (`:40`) is not fully true.
   - The app is left-to-right only (the manifest has no `supportsRtl`), so nothing visible breaks today.
   - **Fix:** use `AbsoluteAlignment.CenterRight` and `AbsoluteAlignment.CenterLeft`, or soften the KDoc to "physical; the app only uses left-to-right layout".

7. **F7, the test comment named the wrong plan: fixed.** `WeeklyPlannerDeletionTest.kt:23` now names plan revision 003. The line runs to about 150 columns where the file otherwise wraps at 120; that's cosmetic, since no formatter is configured.

## New findings in the repair delta
None beyond the F6 remainder above.

## Docs patch (011 plus the coordinator's M1–M7 changes)
I checked every statement against the final code and against `prompts/001.md`. V1_SPEC 1c records the exact message and that it supersedes naming the task, as the user required. All `old_text` anchors exist and are unique.

Three optional corrections:
- **D1, DECISIONS D-30 (timing):** the code fires the action at release, so the dialog opens while the row is still sliding back. The emulator showed the row at rest behind the dialog.
  - Replace "In the list, a swipe past the threshold makes the row slide back to rest first and then opens the dialog, and the task stays listed until storage confirms."
  - With "In the list, releasing a swipe past the threshold returns the row to rest and opens the dialog, and the task stays listed until storage confirms." This matches the user's own wording in clarifications Q1.
- **D2, V1_SPEC 1c (colour):** the user asked for the Delete button in the app's primary theme colour, and V1_SPEC is the spec of record.
  - Replace "with a Cancel button and a filled Delete button."
  - With "with a Cancel button and a filled Delete button in the app's primary colour."
- **D3, ARCHITECTURE 4c after M4 (lifetime):** a list delete is pending from confirmation, not only after storage confirms, and a failure releases it at once.
  - Replace "`pendingDeletion`, which keeps a confirmed delete (from the list or the editor) until the week emission no longer contains it;"
  - With "`pendingDeletion`, which holds a list delete from confirmation until storage answers and, after any successful delete (list or editor), until the week emission no longer contains it (a failure releases it at once);"

Everything else is accurate against the final code: P-15 C1–C8 with M2 and M3, D-16, D-26, DATA_MODEL, README 6a/6b, CLAUDE.md, the IMPLEMENTATION_PLAN entries, and AC-09/AC-16. Two conditions on applying it:
- Apply the M5 emulator wording only after the post-repair emulator pass. The "Not verified" remainder should still list anything not run, such as rotation with the dialog open, which evidence 003 deferred.
- The 292 count in README:86 and IMPLEMENTATION_PLAN 5c (M1/M6) must be D015's observed value. Keep "the two expected warnings" only if D015 reports them.

## Check results
- **D014 (292 host tests, 0 failures):** accepted for the repaired code, on the coordinator's statement that the content matches this snapshot.
- **D009 build and lint:** that was on the old snapshot. `SwipeActionRow` now uses different APIs, so lint has to re-run. **D015 is pending.**
- **Emulator evidence 003:**
  - Still valid for the editor button, the dialog, colours, the Cancel/Back/outside cases and persistence after an offline restart. The delta doesn't touch the editor screen, the dialog, `App` or the repository. The changed editor-close path is host-tested, including by the integration test.
  - Not valid for any swipe behaviour, because the gesture code was replaced. The post-repair run needs to repeat the basic checks as well as the edge cases:
    - Swipe directions and reveals.
    - A release past 40% opens the dialog with the row at rest.
    - A right swipe completes; a repeat on a completed task changes nothing.
    - Short and abandoned drags and a fast flick do nothing.
    - Vertical scrolling, row taps and checkbox taps still work.
    - Screen-edge Back.
    - The checkbox doesn't flicker after a delete.
  - **Pending.**

## Gate verdict
Approve, conditional on D015 passing and the post-repair emulator run covering the checks above. The F6 remainder and D1–D3 are optional and don't block. A clean source review doesn't certify those two pending checks.
