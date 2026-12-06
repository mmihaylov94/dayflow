D052 is done. The host test is corrected, the build is green, and all four picker tests pass on the three emulators. The one exception is a first-run timeout on API 26, which passed on two reruns.

## File change
`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\MondayFirstLocaleTest.kt` is the only file I edited.
- I replaced `dateEntryPatternsKeepTheirLocaleOrder` with `theLanguageAndCountryThatChooseTheDateEntryOrderAreKept`.
- It no longer asserts the host date pattern for the `rg` locale.
- It checks that `mondayFirstLocale` keeps language and country for US and UK, and that the unmodified US and UK patterns differ in order.
- A comment names `MondayFirstDatePickerAcceptanceTest` as the format proof.
- The keyword, fallback and `WeekFields` checks are unchanged, and I did not touch the device tests.

## Results
- **Host and build:** the Gradle daemon was idle before the run. `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain` gave BUILD SUCCESSFUL in 3m 3s.
  - `testAndroidHostTest`: 41 suites, 636 tests, 0 failures, 0 errors, 0 skipped. `MondayFirstLocaleTest` has 8 tests, all passing.
  - Lint: 0 errors, 2 warnings, `OldTargetApi` and `MissingApplicationIcon`. The only compiler warning is the existing deprecated `Locale(String,String,String)` at `MondayFirstLocaleTest.kt:90`.
  - The schema files are identical to HEAD, and `2.json` has md5 07a53b898e25a7405251e2538087d9e4.
- **emulator-5556 (API 32), the picker tests:** OK (4 tests).
- **emulator-5558 (API 26):**
  - The first run, right after install, had 1 failure out of 4. `deadlinePickerStartsOnMondayInEnGb` hit a `ComposeTimeoutException` (10 s) at `MondayFirstDatePickerAcceptanceTest.kt:127`. That is the `awaitText(CHOOSE_DUE_DATE)` after reopening the editor and tapping "Pick date". The other three passed in that run.
  - Two reruns of the unchanged class each gave OK (4 tests).
  - This looks like a cold-start timing flake on the slowest emulator, but I did not prove that. It is a risk for any API 26 run.
- **emulator-5554 (API 36):** OK (4 tests). I installed only the test APK, cleared no data, and `app.dayflow` was still installed afterwards. Headers read Monday to Sunday on all four tests.
- **Weekday headers:** Monday to Sunday in every logged test on all three devices. The guard lines show en-US as the system locale and the forced locale on the activity. The en-US and en-GB entry, save and reopen steps passed on all three.
- **Full harness, emulator-5556** (`-e package app.dayflow.acceptance`): 16 tests, 2 failures.
  - The two failures are `EditorValidationAcceptanceTest.v1_notesTooLong_…` and `v2_categoryRejected_…`. Both stop on their own precondition, `font_scale must be 2.0 but is 1.0`, because those tests expect a font scale of 2.0, landscape and Gboard. This is not caused by the locale hook.
  - The other 14 tests passed.
  - I temporarily set font scale 2.0 and landscape, and the class then gave OK (2 tests). I restored the settings: `font_scale` is deleted again (null), and `accelerometer_rotation` is 1 with `user_rotation` 0.

## System locale
`ro.product.locale` is `en-US` on all three emulators, and `persist.sys.locale` is empty. `settings get system system_locales` is null on 5556 and 5558, and `en-US` on 5554.

## Uninstalls
`app.dayflow.composeapp.test` was uninstalled from emulator-5556 and emulator-5558 (both "Success"). On 5554 it was uninstalled right after its run ("Success"). A second uninstall at the end failed with `DELETE_FAILED_INTERNAL_ERROR` because the package was already gone. No `app.dayflow.composeapp.test` was left on any device. `app.dayflow` remains on 5556 and 5554, and 5558 never had it.

## Defects
None in production code.
- **API 26 flake:** the first-run timeout above. You may want a retry policy or a longer wait for that device.
- **Harness precondition:** the validation tests need the worst-case environment, so a plain harness run reports 2 failures.
- **Screenshots:** I did not keep green-run screenshots. The test APKs are uninstalled and I did not pull them first. The RED screenshots are in `d050-shots`.

## Logs
All paths are under `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\`:
- `d052-build.log`
- `d052-host-MondayFirstLocaleTest.xml`
- `d052-green-emulator-5556.txt`
- `d052-green-emulator-5556-logcat.txt`
- `d052-green-emulator-5558.txt` (the first run, with the failure)
- `d052-green-emulator-5558-run2.txt`
- `d052-green-emulator-5558-run3.txt`
- `d052-green-emulator-5554.txt`
- `d052-green-emulator-5554-logcat.txt`
- `d052-harness-emulator-5556.txt`
- `d052-harness-validation-env-emulator-5556.txt`

The `d052-green-emulator-5558-logcat.txt` file I wrote is empty because I used the wrong logcat tag. The 5558 logcat lines were read live and are not saved.
