<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
G1 and G2 are fixed, but `GestureGuardAcceptanceTest` is not fully green: 19 of 22 pass. The 3 failures are all week-picker tests, and each fails only because of a bug in the test, not the app. I checked the same picker scenarios by hand on the emulator and they behave as required.

**The test bug.** In `pickerWithSecondPointer` (lines 461 and 468 of `GestureGuardAcceptanceTest.kt`), the test looks for the month title with `exists(monthTitle(...))`, which searches content descriptions. The month title is plain text with no content description, so the check is always false. The other expectations in those 3 tests passed: tint cleared, selected week unchanged. The fix is to use `rule.onAllNodesWithText(...)` there, as `PlannerShortcutsAcceptanceTest` does. I did not edit the test.

**Manual check of the picker.** I installed the new debug app with `install -r`, so data was kept, and reused the reproduction's `mt.py` injector. Results, read from screen dumps:
- **K1 scenario** (`k1.txt`: month drag plus a second finger on a week row): still December 2026, selected week still Dec 7–13.
- **One-finger swipe afterwards:** moved to January 2027.
- **Second finger on the "Next week" button during a month drag** (my own scenario file): still January 2027, selected week unchanged.

I then closed the picker with Back; the app is back on Dec 7–13.

**Design**
- **G1:** a drag that starts in the edge zone is now absorbed rather than ignored. Once it crosses the slop horizontally (or in any direction on the header), it consumes the pointer until release, with no tint, step or toggle. A stationary tap still works, a drag a child already owns is left alone, and a vertical drag on surfaces other than the header still scrolls. No gesture-exclusion rects; system Back is untouched.
- **G2, window guard:** a new `ShortcutGestureGuard` in `PlannerGestures.kt`, provided through `LocalShortcutGestureGuard` and installed with `Modifier.shortcutGestureGuard(guard)`. It watches every pressed pointer in the Initial pass.
  - It only acts while a period or subtask swipe is in progress, from its first touch until release or until it gives up (vertical drag, child-owned drag, task-row swipe). Outside that, two-finger use is unaffected.
  - When another finger goes down during a swipe, it consumes every change before anything else sees it, until all fingers lift. So neither finger's release taps anything.
  - Each detector also cancels on its own if a second finger appears in its own events, as a fallback.
  - On cancel the tint or offset clears in the same event. A swipe can't start while another finger is already down.
- **Install points:** each window needs its own guard, because the provided value carries into dialogs and sheets.
  - App root: a full-size `Box` around `PlannerRoot`.
  - `WeekPickerDialog`: the sheet's content column.
  - `WeekChooserSheet`: the content column. This also covers the compact Inbox chooser, review Move and the Lists "Schedule as task" sheet, which all open through `MoveChooser` / `WeekChooserSheet` and have no separate window.
  - `DueDatePickerDialog`: the dialog's `modifier`, which wraps both the calendar and its buttons.
- **Deviations:**
  - A second finger before the drag crosses the slop also cancels, because the tests require it. As a result, two-finger taps that start on the Weekly panel are cancelled too.
  - Edge-zone drags don't arm the guard, since they are not shortcuts.
  - Single-finger thresholds, the axis rule, `blocksPeriodSwipe`, task-row swipes, cancel handling, the tint and the date dialog's disabled edge zone are unchanged.

**Unreachable areas:** the guard does not cover the bottom sheets' scrim and drag handle, or the date dialog's scrim. A second finger there is not seen; for example, a tap on a sheet's scrim may still dismiss the sheet while the first finger is swiping. The detectors' own fallback only sees fingers inside their surface. The tests can't inject into another window, so these areas were not tested.

**Checks** (from `apps/mobile`)
- `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources :composeApp:assembleAndroidDeviceTest`: succeeded. Host tests: 111 suites, 1823 tests, 0 failures. Shared-source check clean.
- `adb -s emulator-5554 install -r -t composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`: success.
- `am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`:

| Class | Result |
|---|---|
| `GestureGuardAcceptanceTest` | 19 pass, 3 fail (the test bug above) |
| `PlannerShortcutsAcceptanceTest` | 51 pass |
| `DateCalendarAcceptanceTest` | 31 pass |

- I also ran `:androidApp:assembleDebug` and installed it for the manual check.
- Three-button navigation was left as it was, no app data was cleared, and I removed the scratch files I put on the device.

**Not done:**
- I did not run the full device suite, so other device classes have not been re-run with the new root `Box`.
- The guard behaviour is checked only on the device, by injected touches and my manual check; no host tests cover it.
- Gesture-navigation Back can't be tested on this emulator setup.

Files changed (production only):
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt (re-indented under the new provider, and two long lines wrapped)
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt (re-indented)
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\DateCalendar.kt

`TaskDetailScreen.kt` and `WeeklyPlannerScreen.kt` did not need changes. The instrumentation outputs are in C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\guard.txt, C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\PlannerShortcutsAcceptanceTest.txt and C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\DateCalendarAcceptanceTest.txt. Nothing is committed.
