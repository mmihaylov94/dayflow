F002: green run on the fix. The implementer's result is follow-ups/F002/agents/030-implementer-fix-result.md:
- a window-level `Window.Callback` wrapper in `androidMain/.../planner/WindowGestureGuard.android.kt`;
- `isTracking`, `cancelFromWindow()` and a refused-start flag in `PlannerGestures.kt`;
- one install call each in `WeekPickerDialog.kt`, `WeekChooserSheet.kt` and `DateCalendar.kt`.
Production is now fixed. Do not edit production code. Your ownership is unchanged (the test files).

1. **Add tests for a finger that is already resting when the swipe starts.** Finger 1 goes down first and holds, finger 0 then starts a swipe on the content past the threshold, and both fingers lift. Cover the week picker with finger 1 on the backdrop and on the drag handle, and the chooser with finger 1 on the strip. Assert:
   - the picker stays open;
   - the period and selection are unchanged;
   - no tint remains;
   - a tap on the handle does not dismiss or collapse;
   - the next one-finger swipe steps once.
   Write these as additions to `PickerWindowGuardAcceptanceTest`.
2. **Rebuild and reinstall.** Rebuild and reinstall both the app APK and the test APK with `install -r -t`. Clear nothing outside the test app.
3. **API 36 (`emulator-5554`):**
   - `PickerWindowGuardAcceptanceTest`, all of it;
   - `GestureGuardAcceptanceTest`;
   - every other acceptance class, one `am instrument` per class as before, restoring the README preconditions afterwards.
4. **API 26 (`emulator-5556`):** `PickerWindowGuardAcceptanceTest`, `GestureGuardAcceptanceTest`, `PlannerShortcutsAcceptanceTest` and `DateCalendarAcceptanceTest`.
5. **Raw output.** Save each raw output in the scratchpad and name the files.

Report:
- pass counts per class and device;
- the red-to-green mapping: each of the 21 matrix tests from your red run, now pass or fail;
- the new resting-finger tests and whether each would fail without the hook. A mutation check is optional: if you do one, change only `WindowGestureGuard.android.kt` to a no-op, and restore it byte for byte, confirmed by hash;
- any product defect, reported separately.
