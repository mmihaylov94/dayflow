**D042 outcome: green on the first run, with no product defects.** `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain` ran from `apps/mobile` and exited 0 (BUILD SUCCESSFUL in 3m41s).

## Test changes
None. The D041 tests (the V-1 scenarios and the off-grid stray row) passed against the frozen code as written, so I reconciled nothing. The stray-row-on-a-taken-date note from D039 does not affect them, since no stray row in them lands on an occupied date.

## Final run
- **Command:** `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`, exit 0.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d042-route.log`
- **Host tests:** 635 across 41 suites, 0 failed, 0 skipped.
  - `RecurrenceReviewRegressionTest`: 2 tests, 0 failed, 0 skipped.
  - `TaskSeriesChainTest`: 50 tests, 0 failed, 0 skipped.
  - The result files are timestamped after the run began.
- **Lint:** 0 errors, 2 warnings: `MissingApplicationIcon` and `OldTargetApi`.
- **`checkSharedSources`:** it showed UP-TO-DATE, with no source changes since an earlier passing run. `assembleAndroidDeviceTest` and the host tests ran.

## Schema and fingerprint
- **Schema:** `1.json` and `2.json` are identical to `HEAD`. `2.json` has identity hash `00082b7445d88d81d02f0982c07b7168` and is byte-identical before and after the build. `git status` on the schemas folder is empty.
- **Fingerprint:** before and after are both `a5d6fb320dc19e2ab64a7e6401de4d560cf0c81ced2b71dd9f59c82cdff7a2cd`, so equal. The manifests `.dayflow/p002r1-before.json` and `.dayflow/p002r1-after.json` are byte-equal.

## Not run
- Emulator and device runs, including `HeaderSemanticsAcceptanceTest`, the "Show fewer" scroll, the picker locales and the upgrade.
- Android's own `-u-fw-mon` behaviour.
- CI.
