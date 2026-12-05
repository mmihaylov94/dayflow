**Outcome:** PASS for D036. The fingerprint was unchanged before and after the build, and `--compare 012-content.json` exited 0. The report is `docs/tasks/2026-12-05-android-redesign/evidence/013-p003-checks.md`. No failures.

**Fingerprint:** `71637bfb378cfdc59d292aae3c47eaae58381c6e09a71cb733f55ef40656314e` before and after, matching the expected value.

**Build:**
- **First run:** `./gradlew.bat --no-daemon --stacktrace --continue build` succeeded in 47 s, but 154 of 156 tasks were up to date, so the host tests did not re-execute.
- **Evidence run:** I reran it with `--rerun-tasks`. It succeeded in 3m 48s with all 156 tasks executed. That run is the evidence.
- **Covered:** `checkSharedSources`, host tests, lint, debug and release assembly, and `assembleAndroidDeviceTest`.
- **Host tests:** 326 tests, 0 failures, 0 errors, 0 skipped.
- **Lint:** 0 errors and the 2 known warnings.
- **Schema status:** empty, so the committed schemas still match.

**Dex check:** the debug APK's 9 `classes*.dex` files have 0 matches for `FakeTaskOperations`, `app/dayflow/acceptance` and `app/dayflow/testing`. The control `WeeklyPlannerViewModel` gives 23 matches, so the search works.

**Device-run freshness:** the last test-source edit was `RetryAcceptanceTest.kt` at 18:42:14. The final R run finished at 18:45:55 and the final V run at 18:47:25. The APK was installed after that edit, and the fingerprint equals the frozen manifest. This rests on file times, the install order and the fingerprint; the test APK was uninstalled afterwards, so it cannot be hashed.

**Not run:**
- No device was used, and the R and V runs were not repeated.
- The Node workflow tooling checks were not run, because no tooling changed.
