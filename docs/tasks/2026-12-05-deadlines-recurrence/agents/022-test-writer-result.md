**D022: green on the first run, with no product defects.** `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`, run from `apps/mobile`, exited 0 (BUILD SUCCESSFUL in 3m11s). This is the verification evidence for snapshot 003.

## Test-side changes
- **R-11 regression:** I added `reEnablingADailyRepeatMovedEarlierGeneratesNothingBeforeTheOldDate` to `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskSeriesChainTest.kt`.
  - The scenario is a daily series stopped at 10 Dec, then Daily set again on the 10 Dec row with its due date moved to 8 Dec.
  - After the edit the rows are 5, 6, 7, 8, 8 and 9 Dec, and the edit generates nothing.
  - The two 8 Dec rows are the accepted R-6 case, and the test asserts both explicitly.
  - After `prepare` through 20 Dec, 9 Dec has exactly one row and each date from 10 to 20 Dec has exactly one row.
  - A repeat `prepare` changes nothing, and `prepare` through 22 Dec adds only 21 and 22 Dec.
- **D020 assumptions:** no other test edits were needed. The implementer's reading, a split piece starting at max(D, the old piece's start), equals D in every scenario the tests use. The assumptions about the moved row on stop and rename also held. No reviewer no-duplicate or no-loss assertion was weakened.

## Final run
- **Command:** the one above, from `apps/mobile`. Exit 0.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d022-route.log`
- **Host tests:** 594 across 39 suites, 0 failed, 0 errors, 0 skipped. `TaskSeriesChainTest` has 36 tests, all passing; its result file is timestamped 22:16, after this run.
- **Lint:** 0 errors, 2 warnings, from `androidApp/build/reports/lint-results-debug.xml`.
- **`checkSharedSources`:** it showed UP-TO-DATE in the route. It had passed in D021 on identical main sources, and only test files changed since.
- **`assembleAndroidDeviceTest`:** it ran in this route.
- **Fingerprint:** `ca0eef287b4db9e33165219ea7b911c7f30f8acca03a9a67a29d933e653767e3` before and after, so equal.
- **Schema:**
  - `1.json` is identical to `HEAD`.
  - `2.json` has identity hash `00082b7445d88d81d02f0982c07b7168` and is byte-identical before and after the build.
  - `git status` on the schemas folder shows only ` A …/2.json`, the intent-to-add marker, and no new files.

## Not run
- The emulator, `HeaderSemanticsAcceptanceTest` on a device, the in-place v1 to v2 upgrade on a device, and the R-10 scroll behaviour. Per your instruction I did not touch devices, and R-10 has no host seam.
- CI.
