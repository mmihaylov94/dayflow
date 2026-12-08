F001 green run. The implementer's fix is now in the working tree; read `follow-ups/F001/agents/018-implementer-fix-result.md`. Production code is frozen for this run; do not edit it.

1. **Fix your test bug.**
   - In `GestureGuardAcceptanceTest.pickerWithSecondPointer`, the month-title checks use `exists(...)`, which searches content descriptions, but the month title is plain text. This affects both "the month is unchanged" and "a one-finger swipe afterwards shows the next month".
   - Switch them to `textExists`, and check the rest of the file for the same mistake.
   - In your report, state that the red run's "month is unchanged" failure for R2.K1 was therefore not real evidence, while its selected-week failure was.
   - If you can, rerun only those picker tests on 74f6fea to confirm the corrected check, with `git stash` forbidden. A temporary copy is not needed: rely on the implementer's manual K1 check and your red selected-week assertion instead. Simply say so.
2. **API 36, `emulator-5554`.** Run `GestureGuardAcceptanceTest`, then the whole acceptance suite: every class in `androidDeviceTest/.../acceptance`, one class per `am instrument` as before. `EditorValidationAcceptanceTest` needs the README preconditions (font scale 2.0, landscape); restore the settings afterwards.
3. **API 26, `emulator-5556`.** It is booting now; wait for `sys.boot_completed`. Run `GestureGuardAcceptanceTest`, `PlannerShortcutsAcceptanceTest` and `DateCalendarAcceptanceTest`. Install the app only if the test APK needs it; do not clear any non-test data.

Keep three-button navigation on 5554. You are the only check runner.

**Report:** the exact commands, and per-class pass/fail counts on each device. Name any failure with its message and say whether it is a product defect.
