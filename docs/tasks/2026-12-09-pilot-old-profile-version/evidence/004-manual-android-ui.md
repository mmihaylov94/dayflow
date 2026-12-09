# Manual Android UI acceptance (android-ui) — Profile version caption

Content: fingerprint 049bdf7b047046408fbd30183fdcc2e0a3ce6bfff73645b9e972743fdc94174e
(evidence/003-content.json), after repair round 1. Runner: coordinator. Procedure:
docs/ANDROID_UI_VERIFICATION.md. Date 2026-12-09.

Device: emulator-5554 (AVD Dayflow_API_32, Android API 32), 1080x2400 at 420 dpi. App data was not
cleared; no unrelated app was touched.

## Steps and observations

1. Installed the current debug APK with `ANDROID_SERIAL=emulator-5554 ./gradlew.bat :androidApp:installDebug`
   (exit 0). `adb -s emulator-5554 shell dumpsys package app.dayflow` reports `versionCode=1` and
   `versionName=0.1.0`. This matches `androidApp/build.gradle.kts` (AC 3).
2. Launched `app.dayflow/.MainActivity` and tapped the Profile tab.
   - Light theme, default text: [ui/profile-light.png](ui/profile-light.png). "Version 0.1.0" sits
     directly below the Log out row. It is horizontally centered: the node spans [42..1038] of a
     1080 px width and the text renders around x=540. It is small, in the secondary grey, and the
     page and bottom bar are otherwise unchanged (AC 1, 2, 7).
3. Dark theme (`cmd uimode night yes`): [ui/profile-dark.png](ui/profile-dark.png). The caption is
   legible in the light secondary tone (AC 9). Restored afterwards with `night no`.
4. 200% text (`settings put system font_scale 2.0`), portrait, scrolled to the bottom:
   [ui/profile-font200.png](ui/profile-font200.png). Log out and the caption sit together at the
   bottom, and the caption is whole and inside the width (AC 8).
5. Landscape at 200% text (`accelerometer_rotation 0`, `user_rotation 1`), scrolled to the bottom:
   [ui/profile-land-bottom.png](ui/profile-land-bottom.png). The caption is reachable, whole,
   centered under Log out and above the bottom bar (AC-106, AC 8).
6. `uiautomator dump` excerpts for steps 2, 4 and 5: [ui/uiautomator-excerpts.txt](ui/uiautomator-excerpts.txt).
   In each one the caption is its own TextView node with `clickable="false"`, `focusable="false"`
   and an empty content-desc, separate from the Log out text node and below it. This dump is
   supporting evidence only.
7. Device semantics test on the same emulator, using the test APK built by the final `build` run:
   `am instrument -w -r -e class app.dayflow.acceptance.ProfileSemanticsAcceptanceTest
   app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner` printed **OK (7 tests)**,
   including `theVersionCaptionIsPlainTextBelowLogOutAndNotPartOfIt` and
   `everyRowIsReachableAndWholeAt360DpAndTwoHundredPercentFontScale`. Output:
   [ui/instrument-ProfileSemanticsAcceptanceTest.txt](ui/instrument-ProfileSemanticsAcceptanceTest.txt).
   The 360 dp / 200% capture is [ui/device-profile-360dp-200pct.png](ui/device-profile-360dp-200pct.png)
   (test value "0.0.0-test"). Afterwards the test APK was uninstalled (`app.dayflow.composeapp.test`).

## Settings restored

| Setting | Before | After |
|---|---|---|
| accelerometer_rotation / user_rotation | 1 / 0 | 1 / 0 |
| font_scale | null (default) | row deleted; reads 1.0 (default) |
| night mode | no | no |
| wm size / density | 1080x2400 / 420 (physical, never changed) | unchanged |

## Not run / limitations

- **Spoken TalkBack: NOT RUN.** TalkBack is not installed on this API 32 image (`pm list packages`
  shows no TalkBack). "Read once" rests on three pieces of evidence: the device test asserts a
  single node with no click action, Role, content description or heading and no merge into Log
  out; the dump shows one separate, non-focusable text node; and the code is a plain `Text`.
- No physical device. API 32 only for this task; other API levels were not re-run.
- The centering and color judgments are visual, made from the screenshots above.

Result: android-ui manual acceptance **satisfied** for the scope above, with spoken TalkBack not run.
