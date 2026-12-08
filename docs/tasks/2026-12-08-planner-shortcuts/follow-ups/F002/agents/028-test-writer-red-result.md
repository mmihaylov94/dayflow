All 21 matrix tests fail on 855b689 on both devices, and all 8 controls pass. There are no unexpected passes.

Production code is untouched: `git status` shows no changes under `commonMain` or `androidMain`, and `HEAD` is 855b689.

## Files
- **New test file:** `PickerWindowGuardAcceptanceTest.kt` (29 tests, matrix comment in its KDoc).
- **`GestureSupport.kt`:** added `WindowTouch` and `screenBounds()`.
  - `WindowTouch` injects real multi-finger `MotionEvent`s at screen coordinates through `UiAutomation.injectInputEvent(event, true)`. It uses source `TOUCHSCREEN`, `ACTION_DOWN`, `ACTION_POINTER_DOWN`, `ACTION_MOVE`, `ACTION_POINTER_UP` and `ACTION_UP`, with the pointer index shifted, and 12 ms between move events.
  - `screenBounds()` converts a node's window bounds to screen pixels, using its own window's origin on screen.
- **`GestureGuardAcceptanceTest.kt`:** unchanged this round.

## Injection
- Finger 0 starts at 60% of the picker's swipe area width (75% for the calendar) and moves 30 dp left. That is the claim.
- Finger 0 then moves to 150 dp left, past the 64 dp threshold, and lifts.
- Finger 1 lands on the target. "Before claim" means it lands right after finger 0 goes down, with no move yet. "After claim" means it lands after the 30 dp move.
- The positions come from the semantics tree:
  - **Strip:** half-way between the screen's left edge and the "Drag handle" node, at the handle's centre height.
  - **Sheet backdrop:** the screen centre, half-way between the screen top and the handle top.
  - **Date dialog backdrop:** the screen centre, 24 dp below the status bar.
  - **Top-inset case (week picker only):** 2 dp below the status bar.
- The date calendar is hosted with `DueDatePickerDialog` and no bounds, so the month really steps (December 2026 to January 2027).

## Assertions in each matrix test
- The tint clears when finger 1 lands.
- The picker is still open.
- The period and selection are unchanged. For the picker that means the month title and the "selected week" line. For the chooser it is the chosen week. For the calendar it is the month title, the date line and the 9th selected.
- No tint remains after release.
- A one-finger swipe afterwards, injected with Compose, steps exactly once.

## Tests (the whole class is `PickerWindowGuardAcceptanceTest`)
**Matrix, 21 tests.**
- **Week picker (9):** `weekPicker_fingerOnStrip_{afterClaim,beforeClaim}_{finger0LiftsFirst,finger1LiftsFirst}` (4), the same four for `weekPicker_fingerOnBackdrop_…`, and `weekPicker_fingerOnTopInset_afterClaim_finger0LiftsFirst`.
- **Compact week chooser (8):** `weekChooser_fingerOnStrip_…` (4) and `weekChooser_fingerOnBackdrop_…` (4).
- **Date calendar (4):** `dateCalendar_fingerOnBackdrop_…` (4).

**Controls, 8 tests.**
- `control_weekPicker_oneFingerBackdropTapDismisses`, `control_weekChooser_oneFingerBackdropTapDismisses` and `control_dateCalendar_oneFingerBackdropTapDismisses`.
- `control_weekPicker_oneFingerStripTapKeepsItOpen` and `control_weekChooser_oneFingerStripTapKeepsItOpen`. These prove the strip point is on the sheet and not on the backdrop.
- `control_weekPicker_backCloses`, `control_weekChooser_backCloses` and `control_dateCalendar_backCloses`.
- One-finger handle drag is already covered by the existing `aOneFingerDragOn…DragHandleStillMovesTheSheet` tests. I did not add a handle tap control, because collapse versus dismiss is not defined.

## Results on 855b689
Commands, from `apps/mobile` unless noted:
```
./gradlew.bat :composeApp:assembleAndroidDeviceTest
adb -s <serial> install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk
MSYS_NO_PATHCONV=1 adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
```
I installed only the test APK and cleared nothing. `navigation_mode` on `emulator-5554` is 2 (gesture navigation).

| Device | `PickerWindowGuardAcceptanceTest` | `GestureGuardAcceptanceTest` |
|---|---|---|
| `emulator-5554` (API 36) | 29 run, 21 fail, 8 pass | 46 of 46 pass |
| `emulator-5556` (API 26) | 29 run, 21 fail, 8 pass | not run |

The fail and pass sets are the same on both devices: all 21 matrix tests fail and all 8 controls pass.

Failure messages (each test message is prefixed with the picker and target):
- **Strip, after claim (picker, chooser):** three failures: "the tint is still shown after finger 1 landed", "the month changed (not December 2026)" (chooser: "the chosen week changed (not December 7 to 13, 2026)"), and "a one-finger swipe afterwards does not step exactly once". The period stepped.
- **Strip, before claim (picker, chooser):** two failures, "the month/chosen week changed" and "a one-finger swipe afterwards does not step exactly once". The tint expectation passes there because no tint was shown yet.
- **Backdrop, after claim (picker, chooser):** "the tint is still shown after finger 1 landed" and "the week picker/chooser was dismissed".
- **Backdrop, before claim (picker, chooser):** "the week picker/chooser was dismissed". Both release orders dismiss, as in your reproduction.
- **Week picker top-inset:** "the tint is still shown after finger 1 landed" and "the week picker was dismissed".
- **Date calendar, backdrop, after claim:** tint still shown, "the month changed (not December 2026)", and the follow-up swipe does not step exactly once. The dialog stays open, as in D1 and D2.
- **Date calendar, backdrop, before claim:** the month changed and the follow-up swipe does not step exactly once. Those two failures are consequences of the month having moved from December to January.

## Unexpected passes
None.

## Limits and notes
- **Top inset.** A finger in the status-bar band itself is taken by System UI, and the picker sheet does not reach the status bar with its current content. My "top inset" case at 2 dp below the bar therefore lands on the backdrop. It fails on 855b689 for the same reason as the backdrop cases. I could not test the sheet's own top inset strip, which exists only when a sheet reaches the status bar.
- **Pre-claim backdrop cases.** For the sheet backdrop with contact before the claim, the dismissal ends the test early. I cannot say whether the month would also have stepped in those two cases, but the dismissal is itself the failure.
- **Release order on the backdrop.** The "finger 1 lifts first" and "finger 0 lifts first" cases dismiss the same way for the sheets.
- **Backdrop point.** The date dialog's point is chosen near the top of the screen, outside its centred box. `control_dateCalendar_oneFingerBackdropTapDismisses` confirms it is on the backdrop.
- **Back control.** The Back control uses `sendKeyDownUpSync`, which bypasses the system's gesture Back navigation. That remains only manually checked.
- **Hosting.** The date dialog is hosted directly in the test activity rather than reached through the editor. Its backdrop is still the real dialog window's.

Files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\PickerWindowGuardAcceptanceTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureSupport.kt`

Raw outputs (copied by the coordinator to `follow-ups/F002/evidence/red/`): `pw54b.txt` for API 36 (`pw54.txt` is the earlier run before a lookup fix) and `pw56.txt` for API 26.
