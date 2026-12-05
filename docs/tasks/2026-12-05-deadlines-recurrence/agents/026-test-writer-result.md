**D026: green on the first run, with no product defects.** `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`, run from `apps/mobile`, exited 0 (BUILD SUCCESSFUL in 1m35s). This is the verification evidence for the round-3 snapshot.

## Test-side changes
None. I checked the existing `start_date` assertions against the D024 behaviour:
- A one-off converted to recurring, and a series re-enabled with its due date unchanged, store start = anchor, because P equals the anchor there.
- The split-piece assertions have P = D.
- Re-enabling with the due date moved later (A > D) now stores start = P, which is less than A. I wrote no test that asserts the old start = anchor for that case, so nothing needed updating.

The four D025 regressions passed as written. No no-duplicate or no-loss assertion was weakened.

## Final run
- **Command:** the one above. Exit 0.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d026-route.log`
- **Host tests:** 598 across 39 suites, 0 failed, 0 errors, 0 skipped. `TaskSeriesChainTest` has 40 tests, all passing; its result file is timestamped 22:31, after this run.
- **Lint:** 0 errors, 2 warnings, from `androidApp/build/reports/lint-results-debug.xml`.
- **`checkSharedSources`:** it showed UP-TO-DATE in the route, with no edits between the D024 compile and this run. `assembleAndroidDeviceTest` and the host tests ran.
- **Fingerprint:** `23c5504744e87d1fe4d4557e4e9f854ae83e379a1974f60bd218269345f0c44f` before and after, so equal.
- **Schema:**
  - `1.json` is identical to `HEAD`.
  - `2.json` has identity hash `00082b7445d88d81d02f0982c07b7168` and is byte-identical before and after the build.
  - `git status` on the schemas folder shows only ` A …/2.json`, the intent-to-add marker.

## Not run
- The R-13 scroll behaviour. It has no host seam and needs an emulator.
- The emulator, `HeaderSemanticsAcceptanceTest` on a device, and the in-place v1 to v2 upgrade. I did not touch devices.
- CI.
