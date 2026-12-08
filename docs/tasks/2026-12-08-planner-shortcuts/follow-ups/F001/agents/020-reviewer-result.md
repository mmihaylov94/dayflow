<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
**F001 independent review: two gesture findings on PR #25 (74f6fea), fix at fingerprint 4f59aad9…**

I found no blockers and no major defects. G1 is fixed; G2 is fixed everywhere the guard is installed. Three minor issues should be dealt with before delivery: an unguarded strip in the two sheets that is easy to close, some untested sequences, and limitation wording that understates the effect.

## Verdicts
- **G1, edge-zone drag: closed.**
  - An edge-zone drag no longer returns early; `absorbEdgeDrag` (`PlannerGestures.kt:143-146, 224-227, 471-482`) waits for the slop.
  - Once the drag crosses the slop horizontally, or in any direction on the header, it consumes every change until release. That cancels the arrow's or subtask row's tap, with no cue, step or toggle.
  - A stationary tap never crosses the slop, so its release is not consumed and the tap still fires.
  - Drags a child already owns (task-row swipe, `blocksPeriodSwipe`) are left alone.
  - No gesture-exclusion rects or system-gesture code were added.
  - R1.1, R1.2 and R1.6 are pinned by tests.
- **G2, second pointer: closed inside guarded areas.**
  - Bookkeeping is sound:
    - The guard sees every event at the window root in the Initial pass, before anything else (`:305-310`).
    - A detector registers its finger on the down (`:147, :228, :402-405`) and always unregisters it in a `finally` (`:180-182, :254-256`), so a cancelled or disposed detector never leaves the guard armed.
    - When the guard cancels, it consumes the change in the same event in which the detectors check it (`:395-396`).
    - The cue or offset is cleared by the `finally` in that same event (`:168-170, :243-245`).
    - The guard stays cancelled, and keeps consuming, until no finger is down. It consumes the last up before resetting.
  - **It doesn't get stuck:**
    - A system cancel reaches the guard as a synthetic up, so it resets.
    - A guard whose window closes removes itself and resets (`:320-323`).
    - Recomposition doesn't restart it, because the guard is remembered and only its key restarts it.
  - Single-finger behaviour is unchanged: thresholds, the axis rule, giving up on a child's consumed move, the vertical header consume, the cancel path, the tint, `blocksPeriodSwipe`, and the edge zone being off for the date dialog.
  - Two-finger use that starts off a shortcut surface is unchanged. A finger that lands on a surface while another is already down doesn't start a swipe (`:403-404`, `:293-297`).
  - Semantics and accessibility are untouched.
  - **Install points:** I confirmed the claim. Inbox (`InboxScreen.kt:173`) and Review (`ReviewScreen.kt:141`) go through `MoveChooser` to `WeekChooserSheet` (`DeadlineConflictDialog.kt:118`). Lists uses `WeekChooserSheet` directly (`ListDetailScreen.kt:181`). The editor's picker is `WeekPickerDialog` (`TaskEditorScreen.kt:517`), which has its own guard. Every window with a surface has a guard.
  - The `exists` → `textExists` correction is right: the month title is plain text with no content description. The other `exists` uses (header range, selected-week line, chooser week text) all target nodes that do have content descriptions.

## Minor findings
1. **The sheet guards leave the drag handle and the bottom inset strip unguarded, though both could be covered** (`WeekPickerDialog.kt:114-118`, `WeekChooserSheet.kt:76-80`).
   - The guard is on the content column. Material3 puts `ModalBottomSheet`'s `modifier` on the sheet's Surface, which also contains the drag handle, the window-inset padding and the sheet's own drag detector.
   - **Failure:** the first finger swipes the month area or the chooser's week row while a second finger lands on the drag handle. Neither the guard nor the detector's own check sees that finger, so the step still happens on release, and the second finger can drag the sheet.
   - **Fix:** install with `ModalBottomSheet(modifier = Modifier.shortcutGestureGuard(gestureGuard), …)`. Placed first in the Surface's chain, it would see events before the sheet's drag detector. Only the scrim would remain unguarded, which can't be reached.
2. **Test gaps.** The tests pin the reproduced sequences, and the "one-finger gesture afterwards" checks prove recovery. Several plan items have no test:
   - **Second pointer on the date calendar:** no test. Its guard is installed differently from the others (on the dialog's `modifier`, `DateCalendar.kt:135`).
   - **Second finger lifts first:** finger 2 taps briefly, then finger 1 moves past the threshold and lifts. Every test lifts finger 1 first, yet a brief accidental second touch is the most likely real case.
   - **Re-landing while a finger is held:** a new swipe started while finger 2 is still down should do nothing until both lift.
   - **Vertical edge drag on a header arrow:** G1 says "both directions on the header", but only inward horizontal drags are tested. The code covers the vertical case (`anyDirection = true`).
   - **Two-finger use starting off a surface:** for example, a finger on the bottom bar plus a tap on a task row should still open details.
3. **The stated limitations understate the effect** (`evidence/002-before-after.md:45-46`; implementer report agents/018).
   - **"Outside the guard's window root" is imprecise.** The drag handle and inset strip are in the same window (finding 1). The consequence is also understated: a second finger there doesn't just risk dismissing the sheet; the swipe itself is not cancelled. On a sheet scrim, if finger 1 lifts first, the step happens, then finger 2's tap dismisses the sheet. On the date dialog scrim, finger 2's tap dismisses the dialog.
   - **"Two-finger taps that start on the Weekly panel" is too narrow.** Because the cancel applies before the claim, any multi-finger gesture becomes inert, two-finger scrolls included, whenever the first finger rests on any shortcut surface. That covers:
     - the header and its arrows and range button;
     - the panel, task rows included;
     - details subtask rows;
     - the picker month area;
     - the chooser week row;
     - the whole date calendar, day buttons included.
   - **One practical case to call out:** quick alternating-finger taps on the week arrows lose both taps whenever the touches overlap.
   - **"Matches the prototype" is wrong for the before-claim case.** The prototype's second `pointerdown` only ends tracking. Before slop, `suppressClick` is still false, so the second finger's click fires (`task-flow-prototype.html:879-888, 893-899, 943-945`).
   - The behaviour itself follows the user's request and the plan ("before or after the claim… neither finger's release triggers a tap"). Correct the wording, and carry the wider scope into the AC-TF62/63 docs.

## Nits
- **Edge drags don't register with the guard** (`PlannerGestures.kt:143-146`). This deviates from the plan, but the deviation is recorded. Effect: during an inert edge drag, a second finger's tap (for example on the range button) still fires. It can't change a period, and a second finger still can't start a swipe there.
- **KDoc overclaims.** `PlannerGestures.kt:116-117` says "anywhere in the window", and `:263-265` says "content root". Both are inaccurate for the sheets until finding 1 is fixed.

## Checks
- **Not re-run by me:** the results reported to me are host 1823/0, `checkSharedSources` clean, API 36 all 16 classes (171 tests, 0 failures), and on API 26 GestureGuard 22, PlannerShortcuts 51, DateCalendar 31.
- **Still needed before delivery:** the configured full build on this snapshot.
- **Still outstanding:** spoken TalkBack and a physical-device check.
- **Gesture-navigation Back** has only been checked manually (`002-before-after.md:29-30`).

Files referenced:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DateCalendar.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureGuardAcceptanceTest.kt
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-08-planner-shortcuts\follow-ups\F001\evidence\002-before-after.md
