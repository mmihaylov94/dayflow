**D017 verification: PASS on one run.** The build succeeded first time, so no test edits and no second run. The fingerprint changed between my before and after readings, which I could not pin to a cause.

**Stale call sites:** `ListsRowsTest.kt:325`, `ListsRowsTest.kt:347-348` and `ListsViewModelTest.kt:175` already use the new signatures (`isBought`/`kind`, `kind =`). B's list is stale. They compiled.

**Command** (cwd `C:\Users\mmiha\Programming\Dayflow\apps\mobile`, Git Bash): `./gradlew --no-daemon --stacktrace --continue build --console=plain`
- Exit code 0, BUILD SUCCESSFUL in 5m 46s (wall time 5m47s). 156 tasks: 35 executed, 121 up-to-date.
- The environment is the same as the D010 run (Gradle 9.8.1, JDK 25.0.4.1), so I did not re-record versions.

**Host tests (XML):** 74 classes, 1218 tests, 0 failures, 0 errors, 0 skipped. That is 8 more than the 1210 in D010, matching the 8 new tests.

**Lint:** `:androidApp:lint`, `lintDebug` and `lintVitalAnalyzeRelease` completed. `assembleDebug`, `assembleRelease` and `assembleAndroidDeviceTest` also ran. `checkSharedSources` was UP-TO-DATE, not re-executed. The log has no `FAILED`, `e:` or `error:` lines. I did not parse the lint report, so I have no issue count.

**New tests seen in the XML, all passing**
- `ListsViewModelTest`:
  - `theDeleteQuestionCarriesTheListsKind`
  - `aFailedPreconditionIsDroppedWithoutAMessageAndFreesTheRow`
  - `aFailedPreconditionOfAnyRowWriteIsDroppedWithoutAMessage`
  - `anyOtherFailureOfAMoveStillOffersRetry`
  - `confirmingWhileTheItemHasAnotherWriteInFlightLeavesTheSheetUsable`
- `ListsRowsTest`:
  - `aBoughtPreparingRowSpeaksItsMarkInTheKindsWording`
  - `aSkippedPreparingRowNeverSpeaksTheBoughtMark`
  - `theDeleteQuestionPromisesScheduledTasksOnlyForPlainLists`
- `ListPersistenceTest`, with the live cross-repository check, has 0 failures or errors.

**Fingerprints**
- Before: `688d34e0c8f6055f458379b378d6559b119c09595b1114786c90a5eb358e6093`.
- After: `2210f64d148325b79657cc1b7ed53e2907c3a47ec7aa9ccd5d13fb121294cb59`.
- They differ. The build ran while the docs updater was editing, and `git status` shows modified Markdown (`AGENTS.md`, `CLAUDE.md`, `README.md` and `docs/*.md`).
- I did not diff against a manifest, so I cannot show that only Markdown changed. The coordinator should compare the manifest. The test evidence applies only if the delta is prose-only.

**Logs** (in `C:\Users\mmiha\AppData\Local\Temp\claude\s\212662658297\scratchpad\`)
- `d017-build.log`
- `d017-time.txt`
- `d017-fp-before.txt`
