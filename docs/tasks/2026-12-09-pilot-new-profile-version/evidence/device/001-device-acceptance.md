# Device and manual Android UI acceptance (run R001)

Snapshot: content fingerprint `30e5cc4687316a6c719800112ac9729c62ac94d71e745ff864e8bc4dd44af274`
(evidence/001-verification.json; `fingerprint --compare` reported it unchanged before the device run).
Device: Android emulator `Dayflow_API_32` (serial emulator-5554, sdk_gphone64_x86_64), default font scale, portrait,
light mode. Coordinator-run; procedure docs/ANDROID_UI_VERIFICATION.md.

## Builds used

- App: debug APK installed by the configured `android-install-debug` command in verify run 001 (ANDROID_SERIAL pinned to
  emulator-5554); `android-device-smoke` launched it and found its process (passed).
- Device tests: `composeApp-androidTest.apk` built by `android-build` (`assembleAndroidDeviceTest`) in the same verify run,
  installed with `adb -s emulator-5554 install -r -t`, run by class with `am instrument -w -r -e class ...`, then uninstalled.

## Cases

| Case | Purpose | Result | Evidence |
| --- | --- | --- | --- |
| profile-semantics-device-tests | changed-behavior | passed, `OK (7 tests)`, including the new `theVersionCaptionIsPlainTextBelowLogOut` (one caption node, displayed, no click action, no role, own text only, Log out does not contain it, starts below Log out) and the 360 dp / 200% font case (caption scrolled to and completely visible) | R001-ProfileSemanticsAcceptanceTest.txt, profile-version-caption.png, profile-360dp-200pct.png |
| navigation-semantics-device-tests | regression | passed, `OK (5 tests)` (Profile tab and page, disabled rows, Back) | R001-NavigationSemanticsAcceptanceTest.txt, navigation-profile-page.png |
| manual-profile-version-caption | changed-behavior | passed (below) | manual-profile-light.png, manual-profile-light.xml, manual-profile-after-caption-tap.png, manual-profile-dark.png |

## Manual walkthrough on the real app

1. Launched app.dayflow/.MainActivity and tapped the Profile tab.
2. Observed "Version 0.1.0" (the Gradle `versionName`) as a small, centered, grey caption directly below the disabled
   Log out row, above the bottom bar (manual-profile-light.png). The device-test harness shows its fixed value
   "Version 9.8.7-test" in the same place.
3. uiautomator hierarchy (manual-profile-light.xml): the caption is its own `android.widget.TextView` with
   text "Version 0.1.0", `clickable="false"`, `focusable="false"`, bounds [42,2064][1038,2106], separate from the
   "Log out" node [161,1949][1004,2012]. A hierarchy dump alone does not establish accessibility; the Compose semantics
   assertions in the device test cover role and click action.
4. Tapped the caption: nothing happened; Profile stayed open (manual-profile-after-caption-tap.png, identical to step 2).
5. Switched to dark mode (`cmd uimode night yes`): the caption stays legible in the dark theme's secondary text colour
   (manual-profile-dark.png). Restored `night no` afterwards (verified "Night mode: no").

## Limitations

- TalkBack is not installed on this emulator image (`pm list packages` has no TalkBack package), so the spoken output was
  not heard. "Read once" is established by the Compose semantics test (a single text node with no role and no click
  action, not merged into Log out) and the hierarchy dump, not by a TalkBack session.
- Large text was checked by the device test at 360 dp / 200% font scale (forced display), not by changing the system
  font scale for the real app.
- No user data was cleared; the test APK was uninstalled; device settings were restored.
