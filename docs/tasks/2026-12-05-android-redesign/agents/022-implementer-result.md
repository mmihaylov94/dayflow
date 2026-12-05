Plan 003 steps 1–4 are in place with amendments P2-2 to P2-6, and the build compiles and is installed on the emulator. The new scroll has not been tried on the device yet; that check is yours.

**What changed** (only `TaskEditorScreen.kt`, 21 lines added, 9 removed):
1. **Second scroll target:** `FieldTarget` now has a third value, `error: BringIntoViewRequester`. It is wrapped over several lines because one line would pass 120 characters. The three `remember` calls each create the extra requester.
2. **Where it is attached:**
   - Title: on its supporting `Text`, which shows either the error or the counter.
   - Notes: only on the error `Text`, not the counter branch (P2-6).
   - Category: on its error `Text`.
3. **The scroll itself:** inside the same `try`, the editor still calls `target.view.bringIntoView()` first, then `target.error.bringIntoView()`. A short comment says what the second call does. If the first scroll is cancelled, the second is skipped and the existing cancellation handling still runs.
4. **Comments:** the `FieldTarget` and `LabeledField` KDoc describe the result: the full error is shown and the top of the field may scroll out of view. They do not claim an edge-alignment rule.

Unchanged as required: the pinned row, short mode, the threshold, the `LabeledField` label exclusion (R1-D1), focus handling and imports.

**Commands run** (from `apps/mobile`, one at a time; no other Gradle build was running):
- `./gradlew :composeApp:compileKotlinAndroid -q` failed straight away: that task doesn't exist in `:composeApp`. Nothing was compiled.
- `./gradlew :androidApp:assembleDebug -q` (the fallback you allowed) passed with no output.
- `./gradlew :androidApp:installDebug` passed: "Installed on 1 device" (`Pixel_8(AVD) - 16`, the only device connected). Finished at 2026-12-05T16:10:39+02:00.

**Not done:**
- Full `build` (with lint) and `testAndroidHostTest`: NOT RUN, left to the verification wave.
- On-device acceptance (criteria 1–6, 6F/6G at 200% and at default size): NOT RUN, left to you. I didn't touch the emulator or its settings.
- The Category and Notes error paths are checked in code only (P2-6).
- The docs updates (P-16, `IMPLEMENTATION_PLAN.md`, evidence, task `decisions.md`) are not started; they wait for the measured device results (P2-2).
- If the keyboard-closed check fails, the pre-approved fallback in P2-4 (wait for the keyboard animation to finish before the error scroll) is mine to add.

Changed file: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
