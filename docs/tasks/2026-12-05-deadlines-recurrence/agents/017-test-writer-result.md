**D017 outcome: green.** `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`, run from `apps/mobile`, exited 0 (BUILD SUCCESSFUL in 1m30s). The host suite passed with no failures, errors or skips. I found no product defects.

## Test-side changes
- **`FakeTaskOperations.kt`:** the split now anchors the new synthetic series at `occurrence.occurrenceDate` when the draft due date equals the stored due date (R-4), and keeps the row's own due date. Otherwise it anchors at the draft due date.
- **`EditorScopeTest.kt`:** the stale comment now says an earlier occurrence of an ended series with no later piece active is not recurring (C-7, C-13).
- **`TaskSeriesChainTest.kt`:**
  - The first route run failed to compile on my own sed slip, which produced `.isRecurring.isRecurring` in three places. I fixed it and reran the whole route.
  - No expectation changed.
  - The class has 23 tests. I said 24 earlier, which was a miscount.
- **`RecurrenceTestSupport.kt`, `OccurrenceTest.kt`, the new `EditorScopeTest.kt` cases:** these needed no changes.

## Final run
- **Command:** the one above. The log is `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d017-route2.log`.
- **Host tests:** 581 across 39 suites, 0 failures, 0 errors, 0 skipped. The 23 `TaskSeriesChainTest` tests, the new `OccurrenceTest` and `EditorScopeTest` cases, and the rest of the existing suite all pass. The result files are timestamped 21:52, after this run.
- **Lint:** 0 errors and 2 warnings, as in D012. The report is `apps/mobile/androidApp/build/reports/lint-results-debug.xml`.
- **Device-test APK:** `assembleAndroidDeviceTest` was up to date from the first, failed route attempt, whose product and test inputs were otherwise identical, so it did not rebuild in the final run.
- **`checkSharedSources`:** also up to date in the final run, for the same reason. It ran in the first attempt.
- **Fingerprint:** `52518062868645ebc969ad182a12fa242f290b6092b3a3425a7f0ccb42899dc5` before and after the final run, so equal. An earlier fingerprint, `df7bf4d0d646208c6fe7d52b3ecf4f177e33e82c2a96f8035c8e76e2a01e19c1`, belongs to the superseded first attempt, which failed to compile. Its log is `d017-route.log`.
- **Schema comparison:** `1.json` is unchanged. `2.json` is byte-identical before and after (sha256 `aabe8c41…d23b`). `git status` on the schemas folder shows only ` A …/2.json`, the intent-to-add marker you mentioned, with no new untracked schema files.

## Not run
- The emulator, the `HeaderSemanticsAcceptanceTest` device run, and the in-place v1 to v2 upgrade on a device.
- CI.

The test files I changed are all under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\`: `androidHostTest\kotlin\app\dayflow\data\TaskSeriesChainTest.kt`, `commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt` and `commonTest\kotlin\app\dayflow\planner\EditorScopeTest.kt`.
