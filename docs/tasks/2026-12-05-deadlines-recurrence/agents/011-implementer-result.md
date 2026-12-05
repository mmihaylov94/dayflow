D011 is done: I removed all six obsolete symbols. Main sources, `:androidApp` and both test source sets compile, `checkSharedSources` passes, and nothing still references the removed names. I made no behaviour changes and left `headerSecondary` in place, per C-10.

## What I removed
- **`planner\WeekLabels.kt`:** `describeWeekHeading` and `relativeWeekLabel`, with their KDoc.
- **`planner\PlannerText.kt`:** `CURRENT_WEEK`, `NEXT_WEEK` and `LAST_WEEK`.
- **`theme\DayflowTheme.kt`:** `DayflowTextStyles.weekAction` and its KDoc.

All three files are under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`.

## Checks
- **Command:** `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin :composeApp:compileAndroidHostTest :composeApp:compileAndroidDeviceTest --console=plain`, run from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`.
- **Task names:** in this Kotlin Multiplatform setup the host-test compile task is `:composeApp:compileAndroidHostTest`, not `compileAndroidHostTestKotlin`. I also compiled the device-test sources (`:composeApp:compileAndroidDeviceTest`), since the device harness shares those symbols.
- **Result:** exit 0, BUILD SUCCESSFUL in 11s, and all five tasks ran. There were no compile errors and no warnings from main or app sources.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d011-compile.log`
- **Not run:** the test suites, `build` and lint, which are left for the verification wave.

## Next action
The verification wave can now run on this snapshot. I'm the last writer and have stopped writing.
