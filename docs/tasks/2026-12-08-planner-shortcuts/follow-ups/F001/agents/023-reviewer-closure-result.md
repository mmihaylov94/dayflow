**F001 closure review after repair round 1 (fingerprint 19b78765…)**

Minor 1 and Nit 2 stay open because of one undocumented gap: the strip beside the sheet's drag handle. Minor 2 is closed, with one weak spot worth fixing. The `onCancel` change adds no defect. I ran nothing myself. The results I relied on are the ones you and the test writer reported: host 1823/0, all 16 classes passing on API 36, and three classes on API 26. I checked the Material3 1.5 behaviour against the extracted sources in `C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\m3all\commonMain\androidx\compose\material3\`.

**Minor 1 (sheet guard placement): open, but much narrower**

What is now closed:
- **Handle pill.** Material3 puts the handle's click, semantics and tooltip on a wrapper the size of the slot (`BottomSheet.kt:364-401`, `SheetDefaults.kt:597-605`). Your guarded Box (`PlannerGestures.kt:369-371`) sits inside that wrapper, so a second finger on the pill is seen and its tap is consumed in the Initial pass.
- **Bottom inset.** `modalWindowInsets` is `safeDrawing.only(Bottom + Top)` (`SheetDefaults.kt:553-555`). Splitting it into top and bottom is exact: no side inset is lost, and the bottom padding still sits outside the scroll area.
- **Bookkeeping with two installations in one window:**
  - The handle and the content column are separate siblings, so each pointer is recorded once. There is no double counting.
  - `begin` checks both nodes, and `end` runs in `finally`.
  - `onCancel` runs once per cancellation (guarded by `!cancelled`, line 328) and only for current owners, so never after a gesture ends. Calling it again is harmless.
  - `cancelled` resets only when no node has a pressed pointer (lines 333 and 346).
  - When the content's event is handled before the handle sees the second finger, the detector still notices on its next event. It checks `interrupted()` (line 491) before acting on a release (line 493). Android never puts a second finger's down and the first finger's up in one event, so no step slips through.
- **Sheet drag and accessibility.** The sheet's drag is on the Surface (`BottomSheet.kt:329-334`), and the guard does nothing while no swipe is in progress. The new Box adds no semantics, so the merged handle node and its actions are unchanged. This matches the control tests, the 9/9 semantics run and your manual dismiss check.

What is still open: **the full-width strip beside the handle.**
- Material3 centres the handle in `Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center)` (`SheetDefaults.kt:596`).
- The guarded Box is only the handle: 32 dp wide and 48 dp tall including its 22 dp padding (`SheetDefaults.kt:571-589`, `788-789`).
- On a 412 dp-wide window, about 380 × 48 dp at the top of the sheet is outside both guards and outside the swipe's own check. A second finger there leaves the tint on and the month or week still steps. Nothing there is tappable, so nothing else happens.
- **Recommended fix:** document the gap in the KDoc "Not covered" list (`PlannerGestures.kt:278-279`), the sheet comments (`WeekPickerDialog.kt:107-109`, `WeekChooserSheet.kt:66-68`) and the docs listed under Nit 2.
- **Alternative:** make the guarded slot full width. That would also widen Material3's tap target, tooltip and focus bounds to the whole strip, so it needs the owner's approval.

**Minor 2 (new tests): closed**

These tests are meaningful:
- **Brief second touch, re-landing (checked at each stage) and off-surface use.**
- **Vertical edge drag.** It first asserts that the whole move stays inside the arrow.
- **Date calendar.** "The 16th is not selected" (line 817) really tests the dialog's guard. The swipe's own cleanup consumes in the Main pass (`PlannerGestures.kt:507-513`), after the day button has already handled its tap.
- **Handle tests: the "tint clears" and "no step" checks.** Neither the content guard nor the swipe's own check can see a finger on the handle, so these fail without the handle guard.

The weak spot is in the four drag-handle tests (`GestureGuardAcceptanceTest.kt:884-898`). They always drag the second finger 80 dp (`secondMovesDownDp = 80f`), which makes two of their checks unable to fail:
- **"Not dismissed" (lines 559 and 624).** The handle's own click cancels anyway once the finger leaves its 32 × 48 dp bounds.
- **"Sheet bounds unchanged" (lines 554 and 619).** Probably the same: the sheet's drag only follows the first pointer. The control tests (902-930) show one finger drags the sheet, not that a second finger would without the guard.

So the tap-to-dismiss path, which the KDoc at `PlannerGestures.kt:364-365` claims is cancelled, has no test that could catch a failure. Add stationary variants: `pickerWithSecondPointer({ dragHandle }, beforeClaim = false)` and the chooser equivalent. Without the guard, that tap would dismiss the expanded sheet (`BottomSheet.kt:366-368`). All handle tests also press only the pill's centre, so the strip gap is never exercised. The test writer also notes the new tests were not run against the code before the repair.

**Nit 2 (KDoc): open on the same omission**

- Lines 121-124, 266-285 and 362-366 match the code and the Material3 source, apart from the missing strip.
- Line 284 says changes are "consumed before anything else sees it". That slightly overclaims for the handle: Material3's tooltip wrapper is an ancestor and sees the Initial pass first (`internal\BasicTooltip.kt:213-252`). Holding a second finger on the handle past the long-press timeout still shows the "Drag handle" tooltip. This is cosmetic only.
- The applied docs list the same coverage and also omit the strip: `ARCHITECTURE.md:94`, `DECISIONS.md:82` and `:113` (limitation 35), and `V1_SPEC.md:332`. `DESIGN.md:173` says "not the scrims" but also leaves out the top inset strip that the others mention.

**Minor 3 (limitation wording, yours):** the shipped wording matches the code except for the same strip omission.

**`onCancel` change: no new defect.** It writes state from pointer handling, which is safe, and it iterates over a copy of the owners list. The swipe checks for interruption before handling any move (lines 470 and 491), so the tint cannot come back after a cancel.

One optional, harmless issue: `end(pointer)` removes the first owner with that pointer rather than its own entry (line 322). If two swipe surfaces were ever nested on one pointer, one gesture's cancel could be skipped and the other's stale cancel could run. Nothing is nested today (`WeeklyPlannerScreen.kt:220` and `:307` are siblings; the other uses are separate), and the callbacks are harmless to repeat. Returning an owner token from `begin` would prevent it.

**Gate:** G1 and G2 are fixed. I would close F001 after two small changes:
1. Document the strip beside the handle, or get the owner's decision to make the guarded slot full width.
2. Add the stationary handle-tap test to both sheets.

Files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureGuardAcceptanceTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\docs\ARCHITECTURE.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\DESIGN.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md`
