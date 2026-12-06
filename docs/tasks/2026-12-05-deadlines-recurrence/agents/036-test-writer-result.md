**D036 outcome: green.** `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain` exited 0 on the final run (BUILD SUCCESSFUL in 1m55s). I found no product defects. The first run failed on one test-side premise error in my own test; I fixed it and reran the whole route with fresh fingerprints.

## Test changes
- **`RecurrenceReviewRegressionTest.kt`:** `assertHistoryKept` is now `suspend`, which unblocked `compileAndroidHostTest`.
- **D035 names and signatures:** all matched the code, so nothing else needed reconciling. That covers `mondayFirstLocale`, `DueTodayToggle`, `showsDueLabel()` and `SHOW_FEWER`. The screen parameter stays `onShowAllDue`.
- **`MondayFirstLocaleTest.kt`:** the first run failed on `scriptVariantAndOtherExtensionsAreKept`, with `expected:<[VALENCIA]> but was:<[valencia]>`. The test assumed an upper-case variant, but `Locale.forLanguageTag` keeps BCP 47 variants lower-case. I now compare `variant.lowercase()` to `"valencia"`.
- **Deviation 1:** added `aSplitAdoptsACompletedRowFromAnAlreadyEndedPieceOnTheNewGrid` to `TaskSeriesChainTest`.
  - Setup: complete 2 Jan, stop at 12 Dec, then restart on Sundays from 13 Dec. The completed row is off that grid and stays in the ended series.
  - Then split back to Saturdays from 19 Dec: the 2 Jan row is adopted into the new series, and exactly one 2 Jan row exists after repeated prepares and a reopen.
- **Deviation 4:** added `aRestartedRowReportsTheKeptSeriesThatEndsAtItsPosition`.
  - The restarted row has `chainActiveAfter` true and the old series still ends on 10 Dec.
  - The row can then be stopped and restarted again with no row-count change and one row on 8 Dec.
  - I did not assert a scope prompt after the stop. By my reading, the stop already cuts the old series back to 9 Dec, so the extra confirmation may never appear. That path is not asserted.

## Final run (log and results)
- **Command:** the one above, from `apps/mobile`. Exit 0.
- **Logs:** the final run is `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d036-route2.log`. The first, failed run is `d036-route.log` in the same folder (632 tests, 1 failed).
- **Host tests:** 632 across 41 suites, 0 failed, 0 skipped.
  - `RecurrenceReviewRegressionTest`: 2, all passing.
  - `TaskSeriesChainTest`: 47, all passing.
  - `MondayFirstLocaleTest`: 7, all passing.
  - The result files are timestamped after the final run.
- **Lint:** 0 errors, 2 warnings, `MissingApplicationIcon` and `OldTargetApi`.
- **`checkSharedSources`:** it showed UP-TO-DATE in the final route. It had run in the first attempt, with the same main sources. `assembleAndroidDeviceTest` and the host tests ran.

## Schema and fingerprint
- **Schema:** `1.json` and `2.json` are identical to `HEAD`. `2.json` has identity hash `00082b7445d88d81d02f0982c07b7168` and is byte-identical before and after the build. `git status` on the schemas folder is empty.
- **Fingerprint:** before and after the final run are both `db906f06af383cd0c50967e3dbfc837832d49214b13b6f767bee2d344e41ba99`, so equal. The manifests `.dayflow/p002-before.json` and `.dayflow/p002-after.json` are byte-equal. An earlier fingerprint, `94356eebfd93456338afc58b0c942e5712466462395814501fefff3e1d46faf9`, belongs to the superseded first run.

## Not run
- The emulator and device runs, including `HeaderSemanticsAcceptanceTest`, the picker locales, the in-place upgrade, and the scroll and keep-at-top behaviour.
- The device-harness check that "Due today" appears only in the overview heading. It was not in my brief, so I did not add it to `androidDeviceTest`.
- Android's own `-u-fw-mon` behaviour. The host `WeekFields` checks only show the host JDK honours it.
- The "piece starting exactly at P" case, which no public operation can reach.
- CI.
