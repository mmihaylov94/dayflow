F002 repair round 1 of 2, tests (D034). This resumes your D031 work.

The implementer's D033 change is in (result: `follow-ups/F002/agents/033-implementer-repair1-result.md`). In a picker window, any `ACTION_POINTER_DOWN` now cancels the whole window gesture and swallows until all fingers lift, whether or not a swipe is pending, and wherever either finger is. The refused-start flag, `isTracking` and the after-delivery check are removed. This logic has not run on a device yet. The review dispositions are in `follow-ups/F002/decisions/001-review-dispositions.md`.

You own `PickerWindowGuardAcceptanceTest.kt` and `GestureSupport.kt`. Do not edit production code. If a test exposes a product defect, report it separately.

1. **Minor 1 and Nit 6.**
   - Do every recovery swipe ("next one-finger swipe steps exactly once") through `WindowTouch` (down, move 150 dp, up) rather than Compose injection.
   - In the before-claim cells, replace the vacuous "tint still shown after finger 1 landed" check with a mid-move check: no tint after finger 0 keeps moving following the second finger. Add the same mid-move check to the after-claim cells.
   - Add real-path controls through `WindowTouch`: a one-finger handle drag moves (or collapses) the sheet as before, and a one-finger handle tap behaves as before. Check what the handle tap actually does on 855b689's behaviour or current Material3; don't assume dismissal.
2. **Minor 2 pin.** Add one test that pins the picker rule. With finger 1 resting in the picker, for example on the strip or the backdrop, a finger 0 tap on a week row (or another tappable control) does nothing: the selection is unchanged and the picker stays open. Name it so the rule is clear.
3. **Minor 3.** Add date-dialog resting-finger tests. Finger 1 rests on the backdrop outside the date box, then finger 0 swipes in the month area. Cover both release orders. The dialog stays open with the same month and date, there is no tint, and the next real one-finger swipe steps once.
4. **Nit 5.** Rename the "top inset" test, or state in the matrix KDoc that it lands on the backdrop. The sheets never reach the status bar with the current content, and the window hook covers the sheet's own inset by construction.

Runs, as sole device runner:
- Rebuild and install the debug and test APKs. Clear no data.
- Run `PickerWindowGuardAcceptanceTest` and `GestureGuardAcceptanceTest` on API 36 (`emulator-5554`) and API 26 (`emulator-5556`).
- Run `PlannerShortcutsAcceptanceTest`, `DateCalendarAcceptanceTest` and `WeekPickerSemanticsAcceptanceTest` on API 36, and `PlannerShortcutsAcceptanceTest` and `DateCalendarAcceptanceTest` on API 26.
- Keep `navigation_mode` 2 on `emulator-5554`, and restore any precondition you change.
- Save the raw outputs to the scratchpad as `r1_54_<Class>.txt` and `r1_56_<Class>.txt`.
- Then repeat the mutation check (hook a no-op) on API 36 for `PickerWindowGuardAcceptanceTest` only, save it as `mutR1_54.txt`, and restore the file byte for byte.

Return the new and changed test names, the result per class and device, the mutation outcome, and any limit or product defect.
