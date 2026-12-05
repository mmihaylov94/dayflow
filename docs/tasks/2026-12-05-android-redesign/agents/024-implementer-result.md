I've removed the D023 keyboard wait (P2-8). `TaskEditorScreen.kt` is back to exactly the D022 change, and that build is on the emulator.

**Diff matches D022:** `git diff --numstat` against 3fb5061 shows 21 lines added and 9 removed in `TaskEditorScreen.kt`, the same counts as D022. I read the full diff and it contains only the D022 change:
- `FieldTarget` has its third value `error` and the updated KDoc, and the three `remember` calls create the extra requester.
- The second `target.error.bringIntoView()` call and its comment are inside the same `try`.
- The requesters are on the Title supporting `Text`, the Notes error `Text` and the Category error `Text`.
- The `LabeledField` KDoc has the added sentences about the error text.

**Removed:** `awaitKeyboardSettled`, the `KeyboardShowTimeout`, `KeyboardSettleTimeout` and `KEYBOARD_STABLE_FRAMES` constants, the `imeInsets` value, and the `ime`, `milliseconds` and `withTimeoutOrNull` imports. The single `withFrameNanos { }` and its original comment are back, and the `density` line is back in its original place.

**Commands run** (from `apps/mobile`, one at a time):
- `./gradlew :androidApp:assembleDebug -q` passed with no output.
- `./gradlew :androidApp:installDebug` passed: "Installed on 1 device" (`Pixel_8(AVD) - 16`). Finished at 2026-12-05T16:24:07+02:00.

**Not run:** the full `build` with lint, `testAndroidHostTest` and `checkSharedSources` (left to the verification wave), and the device re-check of this build (yours). Saving at 200% with the keyboard closed (6G) is now the known limit per Q4/P2-8. The docs updates still wait for the measured results.

Changed file: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
