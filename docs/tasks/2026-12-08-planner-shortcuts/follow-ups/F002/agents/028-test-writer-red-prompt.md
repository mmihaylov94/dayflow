F002 on PR #25, red regression tests. Handoff: follow-ups/F002/plan.md (finding B1) and follow-ups/F002/evidence/001-reproduction.md.

On 855b689 I reproduced B1 with kernel-level multitouch. A second finger on the blank strip beside a sheet's drag handle, or on the dimmed backdrop, does not cancel a month or week swipe:
- **Week picker:** the month steps.
- **Compact week chooser:** the week steps.
- **Date calendar dialog:** the month steps.
- **Sheets:** the backdrop release dismisses the sheet in both release orders.

The F001 guard sees only a sheet's handle and content, or the date dialog's box.

Own only these files:
- `androidDeviceTest/.../acceptance/GestureGuardAcceptanceTest.kt`
- `GestureSupport.kt`
- optionally a new test file in the same package, such as `PickerWindowGuardAcceptanceTest.kt`

Production code is currently exactly 855b689. The implementer will not edit production code until you report. Do not edit production code.

**Write device tests that put the second finger on the actual strip and backdrop.**
- Use real window-level input, not Compose node injection. For example, use `InstrumentationRegistry.getInstrumentation().uiAutomation.injectInputEvent(motionEvent, true)` with multi-pointer `MotionEvent`s: `ACTION_DOWN`, `ACTION_POINTER_DOWN` (with the pointer index shifted), `ACTION_MOVE`, `ACTION_POINTER_UP` and `ACTION_UP`, with source `TOUCHSCREEN`, at screen coordinates.
- Compose node injection cannot reach a backdrop outside a dialog window, and a test should prove the real path.
- Take positions from the semantics tree or bounds in screen coordinates, for example the drag-handle node bounds plus the window offset. For the backdrop, use a point well outside the sheet or dialog. On the week picker, also add one case with finger 2 in the top inset or status-bar area.

**Cover:**
- **Week picker:** finger 2 on the strip and on the backdrop; contact before and after the claim; both release orders.
- **Compact week chooser** (WeekChooserSheet): the same matrix.
- **Date calendar dialog:** finger 2 on the backdrop; before and after the claim; both release orders. Use a range where the month can actually step, for example a week spanning two months or an unbounded date.

**Assert in each case:**
- the picker is still open;
- the displayed period and the selection are unchanged;
- the swipe tint is cleared;
- the next one-finger swipe steps exactly once.

**Controls (must pass before and after the fix):**
- a one-finger backdrop tap dismisses each picker;
- Android Back closes each picker;
- a one-finger handle drag or tap behaves as before; the existing tests may already cover this.

Keep a matrix comment, and name the tests so each failure reads clearly.

**Run (you are the only runner):**
- Build the device-test APK.
- Install the app and test APKs with `install -r -t`. Clear nothing outside the test app.
- On `emulator-5554` (Pixel_8, API 36, gesture navigation, booted), run the new tests and `GestureGuardAcceptanceTest`.
- On 855b689, record exactly which tests fail and with what message, and confirm the controls pass.
- If `emulator-5556` (API 26) is available, also run the new tests there and record the result.

Report:
- the new test names;
- pass and fail per test on 855b689;
- any test that unexpectedly passes on 855b689, with your explanation;
- any injection limitation.
