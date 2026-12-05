**Outcome:** All four repairs are done and both final runs passed (R 6/6, V 2/2). Nothing failed, and no product code was touched. The Retry-visibility finding is intermittent; details below.

**Changed paths** (all under `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/`):
- `EditorValidationAcceptanceTest.kt`
- `RetryAcceptanceTest.kt`
- `AcceptanceSupport.kt`
- `AcceptanceHostActivity.kt` (KDoc only)

**Fingerprint for both runs:** `41f4020e72f6fb6f05c4fbb5877deaddddc756e6110bb65fe2e90b4a0dbde908`. It is at the top of each saved output and stored in `.dayflow/p003-evidence/run-fingerprint.txt`. It matched again after the runs.

**New V2 bounds (px, window height 1080):**
- **P3-11:** Cancel and Save are at 877–1017 and the bottom limit is 1017 (window height minus the larger of the IME and navigation-bar insets). With Gboard open it is 394. The limit is now enforced, and the KDoc is fixed.
- **P3-12:** the Category field's clipped bounds are y 74–254, a height of 180 (window bounds −36 to 254, so it is partly visible). The assertion `clipped height > 0` passes after both rejections.
- **P3-13:** the IME was already hidden when the 4 s wait started, so Gboard closed in well under 4 s after both rejections. The result is logged.
- **KDoc:** `Measured` has no unused fields, the `ime set` precondition is documented, and the host activity lists the fidelity differences.

**R2, R3 and R4a Retry bounds before the scroll (P3-10):**
- **Final run:** Retry is fully visible in all three, at y 479–584 against a viewport top of 248.
- **Intermittent:** in an earlier run of the same R2 test, Retry was at window y 169–274 with only 16 of 105 px visible (viewport top 258), and the banner text was fully out of view. That timing race (cursor scroll against the keyboard animation) is saved in `.dayflow/p003-evidence/R-logcat-r2-intermittent.txt`. Item 1 of review D037 should say "can be off screen", not "is".
- **Helper change:** the helper now waits for the IME to settle before measuring.

**New screenshots:** `r2-banner-before-scroll`, `r3-banner-before-scroll`, `r4a-banner-before-scroll`. There are 21 in `.dayflow/p003-evidence/screens/`.

**Restored:** font_scale 1.0, user_rotation 0, accelerometer_rotation 1, Gboard still the default IME, test package uninstalled, remote screenshot directory removed. Only `app.dayflow` remains.

**Next action:** the coordinator assigns the full build.
