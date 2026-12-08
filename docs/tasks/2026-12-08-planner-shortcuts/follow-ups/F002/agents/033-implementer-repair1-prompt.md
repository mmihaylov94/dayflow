F002 repair round 1 of 2 (D033). This resumes your D030 fix.

Independent review D032 found no Blocker or Major issues. The dispositions are in `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F002/decisions/001-review-dispositions.md`, and the review is in `follow-ups/F002/agents/032-reviewer-result.md`. The D031 green run on your D030 code passed 35/35 `PickerWindowGuardAcceptanceTest` and all other classes on API 36 and 26. The test writer starts after you and owns the test files. Do not edit tests.

Ownership: `WindowGestureGuard.android.kt`, `WindowGestureGuard.kt`, `PlannerGestures.kt`, and `WeekPickerDialog.kt`, `WeekChooserSheet.kt`, `DateCalendar.kt` only if needed.

1. **Minor 2 and Minor 3: make the picker-window rule explicit and simpler.** In a picker window, any `ACTION_POINTER_DOWN` cancels the whole window gesture. The hook calls `guard.cancelFromWindow()`, sends a synthesised `ACTION_CANCEL` to the original callback, and swallows until the final `ACTION_UP`/`ACTION_CANCEL`. This happens whether or not a swipe is pending or active, and wherever either finger is (strip, handle, backdrop, content, outside the date box).
   - This also fixes Minor 3. A finger resting outside the date dialog box, then a second finger, now cancels the pending outside tap, so the dialog stays open in either release order.
   - Remove the post-delivery check, `noteRefusedStart`/`takeRefusedStart` and the refused-start field, unless the main window still needs them. Check this: F001 behaviour in the main window must stay unchanged, and the main window has no hook.
   - Keep `isTracking` only if something still reads it.
   - One-finger events must still pass through untouched: backdrop tap dismissal, handle drag and tap, and Back.
2. **Nit 7: KDoc.**
   - `PlannerGestures.kt` (around 289-291): the tooltip note now applies only to Compose test injection, because with real input a picker's second finger is never delivered to Compose. Replace "Other two-finger use is unaffected" with the rule as it actually is: picker windows cancel on any second finger, and the main window keeps F001 behaviour.
   - Fix the KDoc around line 124-125 ("does not start a swipe") if it is now inaccurate.
   - `WindowGestureGuard.android.kt` (around line 15): the date dialog window is full width and only as tall as its box, and it is touch-modal.
3. **Nit 8:** add a short comment that `swallowing` is not tracked per input device. An interleaved stylus or other-device `ACTION_DOWN` would end it early. The risk is low because Compose cancels on a device change.

Checks: `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources :androidApp:assembleDebug` from `apps/mobile`. Do not run device tests; the test writer is the sole device runner.

Return the files changed, a short description of the final event state machine, what you removed and why, the check results, and any risk.
