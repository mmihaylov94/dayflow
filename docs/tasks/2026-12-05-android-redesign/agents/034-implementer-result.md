The harness is built and working. The device-test APK compiles, and the smoke test passed on emulator-5554 (OK, 1 test). The full `build` passed, and the debug APK's dex has no test classes in it. I changed nothing in commonMain, androidMain, androidApp, the production manifests or FakeTaskOperations.

**Changed files**
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\build.gradle.kts`: device test set up with `withDeviceTestBuilder { sourceSetTreeName = "test" }`, runner AndroidJUnitRunner, `targetSdk { version = release(36) }` taken from the catalog, the four test dependencies, and `check` now depends on `assembleAndroidDeviceTest`.
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\gradle\libs.versions.toml`: added `androidx.test:runner` 1.7.0, `androidx.test.ext:junit` 1.3.0 and `org.jetbrains.compose.ui:ui-test-junit4` at the Compose Multiplatform version, which on Android resolves to androidx Compose UI 1.13.0. `activity-compose` was already in the catalog.
- New files under `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidDeviceTest\`: `AndroidManifest.xml`, plus `AcceptanceHostActivity.kt`, `AcceptanceSupport.kt` and `HarnessSmokeTest.kt` in `kotlin\app\dayflow\acceptance\`.

**Tasks, APK and commands**
- `gradlew tasks --all` shows `assembleAndroidDeviceTest`, `connectedAndroidDeviceTest`, `installAndroidDeviceTest` and `compileAndroidDeviceTest`.
- APK: `apps/mobile/composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk`. It is self-instrumenting. The test package is `app.dayflow.composeapp.test`, with targetSdk 36 and minSdk 26.
- Install: `adb -s emulator-5554 install -r -t <apk>`
- Run: `adb -s emulator-5554 shell am instrument -w -r -e class app.dayflow.acceptance.HarnessSmokeTest app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`

**Check results**
- **Smoke test:** passed in 11.5 s. The log shows targetSdk=36 and identical clipped and unclipped bounds for the row. The screenshot shows the edge-to-edge plum header with light status icons. Afterwards I uninstalled the test package, deleted the smoke screenshot and changed no emulator settings.
- **Full build:** `.\gradlew --no-daemon --stacktrace --continue build` from `apps/mobile` succeeded in 4m47s. 326 host tests ran with 0 failures, lint showed the 2 known warnings, `assembleAndroidDeviceTest` ran as part of it, and the schema status is clean.
- **Dex check:** `apkanalyzer dex packages` on the debug APK only lists the main packages (data, planner, task, theme). A string search of all 9 `classes*.dex` files found 0 matches for `FakeTaskOperations`, `app/dayflow/acceptance` or `app/dayflow/testing`. As a control, the same search does find `WeeklyPlannerViewModel`.

**Gaps and findings**
- The smoke test does not exercise `realTap`, `imeVisible`, `awaitImeVisible` or `awaitImeSettled`, so they have only been compiled. The first real use will be in the test writer's tests.
- I used the v2 `createAndroidComposeRule` (`androidx.compose.ui.test.junit4.v2`) because the original one is deprecated in this version. The v2 rule queues coroutines instead of running them immediately, so the test writer should call `waitForIdle()` after actions.
- Small additions beyond the agreed interface: `assertCompletelyVisible` takes an optional `name`, and there is a `logTargetSdk()` helper that `startApp` also calls.
- The test APK also contains all the commonTest tests, so device runs must filter by class with `-e class`.
- The commonTest compile shows opt-in warnings; these already existed and also appear in the host build.

**Next step:** the test writer (W-tests) writes `RetryAcceptanceTest` and `EditorValidationAcceptanceTest` against `AcceptanceSupport.kt`.
