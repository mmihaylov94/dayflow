All of F002 is green on the fix. `PickerWindowGuardAcceptanceTest` passes 35 of 35 on API 36 and API 26, and every other acceptance class passes. I found no product defect.

## New resting-finger tests
These are added to `PickerWindowGuardAcceptanceTest.kt`. They use `WindowTouch` (real window-level input), and I added a `HANDLE` target (the drag handle centre).

Sequence:
1. Finger 1 (id 1) goes down on the target and holds.
2. Finger 0 goes down on the swipe area and moves 30 dp, then 150 dp left.
3. Both fingers lift. Each case has both release orders.

Assertions:
- The picker is still open.
- The period and selection are unchanged.
- No tint was shown during the swipe, and none remains after release.
- The sheet bounds are unchanged, so it did not collapse or move.
- The next one-finger swipe steps exactly once.

Tests:
- `weekPicker_fingerRestingOnBackdrop_swipeStartsLater_finger0LiftsFirst` and `…_finger1LiftsFirst`
- `weekPicker_fingerRestingOnHandle_swipeStartsLater_finger0LiftsFirst` and `…_finger1LiftsFirst`
- `weekChooser_fingerRestingOnStrip_swipeStartsLater_finger0LiftsFirst` and `…_finger1LiftsFirst`

The handle tests cover "a tap on the handle does not dismiss or collapse". Finger 1's release on the handle is the tap, and the dismissed check and the bounds check cover it.

## Build and install
```
./gradlew.bat :androidApp:assembleDebug :composeApp:assembleAndroidDeviceTest
adb -s <serial> install -r -t androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb -s <serial> install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk
MSYS_NO_PATHCONV=1 adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
```
- I installed both APKs on both emulators and cleared nothing.
- `emulator-5554` stayed on gesture navigation (`navigation_mode` 2).
- I ran no host tests this round.

## Results
**API 36, `emulator-5554`**

| Class | Result |
|---|---|
| PickerWindowGuardAcceptanceTest | 35 of 35 |
| GestureGuardAcceptanceTest | 46 of 46 |
| CompactRowAcceptanceTest | 4 |
| DateCalendarAcceptanceTest | 31 |
| EditorFocusAcceptanceTest | 10 |
| EditorValidationAcceptanceTest | 2 |
| HarnessSmokeTest | 1 |
| HeaderSemanticsAcceptanceTest | 4 |
| NavigationSemanticsAcceptanceTest | 5 |
| PlannerShortcutsAcceptanceTest | 51 |
| ProfileSemanticsAcceptanceTest | 6 |
| RepeatPillsAcceptanceTest | 2 |
| RetryAcceptanceTest | 6 |
| SubtaskImeAcceptanceTest | 9 |
| TaskDetailSemanticsAcceptanceTest | 5 |
| WeekPickerSemanticsAcceptanceTest | 9 |
| WeekdayChipSemanticsAcceptanceTest | 4 |

All pass. `EditorValidationAcceptanceTest` ran with the README preconditions. I restored them afterwards and read them back: `font_scale` 1.0, `accelerometer_rotation` 1, `user_rotation` 0, input method Gboard, `navigation_mode` 2.

**API 26, `emulator-5556`**

| Class | Result |
|---|---|
| PickerWindowGuardAcceptanceTest | 35 of 35 |
| GestureGuardAcceptanceTest | 46 of 46 |
| PlannerShortcutsAcceptanceTest | 51 |
| DateCalendarAcceptanceTest | 31 |

All pass.

## Raw output
In `C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\`:
- `green54_<Class>.txt` for each class on API 36, for example `green54_PickerWindowGuardAcceptanceTest.txt`.
- `green56_PickerWindowGuardAcceptanceTest.txt`, `green56_GestureGuardAcceptanceTest.txt`, `green56_PlannerShortcutsAcceptanceTest.txt` and `green56_DateCalendarAcceptanceTest.txt` on API 26.
- `mutF2_54.txt` for the mutation run.
- The red-run outputs from before are `pw54b.txt` (API 36) and `pw56.txt` (API 26).

## Red to green
All 21 matrix tests that failed on 855b689 now pass on both devices, with the same names:
- `weekPicker_fingerOnStrip_*` (4)
- `weekPicker_fingerOnBackdrop_*` (4)
- `weekPicker_fingerOnTopInset_afterClaim_finger0LiftsFirst` (1)
- `weekChooser_fingerOnStrip_*` (4)
- `weekChooser_fingerOnBackdrop_*` (4)
- `dateCalendar_fingerOnBackdrop_*` (4)

The 8 controls passed before and pass after:
- one-finger backdrop tap dismisses (3)
- strip tap keeps the sheet open (2)
- Back closes (3)

## Mutation check
- **Mutation:** in `WindowGestureGuard.android.kt` only, I commented out the single line `window.callback = wrapper`, so the hook is a no-op. I rebuilt, installed on `emulator-5554` and ran `PickerWindowGuardAcceptanceTest`. 27 of 35 failed.
- **Which failed:** all 21 matrix tests and all 6 resting-finger tests. All 8 controls still passed.
- **Resting-finger failures:**
  - `weekChooser_fingerRestingOnStrip_*`: three failures each, with a tint shown for the late swipe and the chosen week changed.
  - `weekPicker_fingerRestingOnBackdrop_*`: two failures each, with a tint shown and the picker dismissed.
  - `weekPicker_fingerRestingOnHandle_*`: one failure each, "the week picker was dismissed".
- **Restore:** I copied the file back byte for byte. The MD5 was 489a3a2623979d0d583b1b82aeb3df8a before and after the mutation. I then rebuilt and reinstalled the restored test APK on `emulator-5554`. `git status` shows no other change.
- **Not repeated:** I did not mutate the Compose guard classes, and I did not run the mutation on API 26.

## Limits
- The injection limits from the red run still apply. The sheet's own top inset strip is still not reachable. The top-inset test lands on the backdrop and passes with the fix because the hook covers the whole window.
- Gesture-navigation Back and spoken TalkBack remain manual or outstanding.

Files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\PickerWindowGuardAcceptanceTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\kotlin\app\dayflow\acceptance\GestureSupport.kt`
