# 013 Prompt 003 checks (D036, W-tests, verify)

Result: PASS. No failures, no skipped checks in scope.

## Environment

- Date 2026-12-05 (local clock 18:49-18:55, FLEST), Windows 11 (10.0.26300), Git Bash.
- JDK openjdk 25.0.4.1; Node v26.13.1; Gradle 9.8.1 (wrapper); AGP 9.4.1 per the build.
- Working directory `apps/mobile`. No device was used.

## Fingerprint (frozen snapshot, manifest `evidence/012-content.json`)

| Point | Value |
| --- | --- |
| Before the build | `71637bfb378cfdc59d292aae3c47eaae58381c6e09a71cb733f55ef40656314e` |
| After the build | `71637bfb378cfdc59d292aae3c47eaae58381c6e09a71cb733f55ef40656314e` |
| `--compare 012-content.json` | exit 0, unchanged, added/removed/changed all empty |

Both equal the expected value, so the evidence is valid for this snapshot.

## Commands and results

1. `.\gradlew.bat --no-daemon --stacktrace --continue build` (run as `./gradlew.bat`). BUILD SUCCESSFUL in 47 s, but 154 of 156 tasks were UP-TO-DATE, so the host tests were not re-executed. This run is not used as test evidence.
2. Same command with `--rerun-tasks`, so nothing could be reused. **BUILD SUCCESSFUL in 3m 48s, 156 of 156 actionable tasks executed, exit 0.** Log: `.dayflow/p003-evidence/013-build-rerun.log` (the first run is `013-build.log`; both are ignored local files).
   - Scope covered: `checkSharedSources`, `testAndroidHostTest`, lint, debug and release assembly, and `assembleAndroidDeviceTest` (as part of `check`).
   - Host tests, summed from `composeApp/build/test-results/testAndroidHostTest/*.xml`: 23 result files, **326 tests, 0 failures, 0 errors, 0 skipped**.
   - Lint (`androidApp/build/reports/lint-results-debug.xml`): 0 errors, 2 warnings (the 2 known warnings).
   - Device-test APK `composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk` rebuilt at 18:54.
3. Schema status: `git status --short --untracked-files=all -- composeApp/schemas` from `apps/mobile` printed nothing. The committed schemas still match.
4. Debug-APK dex check: `androidApp/build/outputs/apk/debug/androidApp-debug.apk` was rebuilt in step 2. Its 9 `classes*.dex` files were searched as raw strings:
   - `FakeTaskOperations`: 0 matches
   - `app/dayflow/acceptance`: 0 matches
   - `app/dayflow/testing`: 0 matches
   - Control `WeeklyPlannerViewModel`: 23 matches, so the search method works.

## Device-run freshness

The final R and V device runs were not edited afterwards. Last modification times of the device-test sources (local time) against the evidence files:

| File | Modified |
| --- | --- |
| `RetryAcceptanceTest.kt` | 18:42:14 |
| `EditorValidationAcceptanceTest.kt` | 18:34:08 |
| `AcceptanceSupport.kt` | 18:34:21 |
| `AcceptanceHostActivity.kt` | 17:31:32 |
| `HarnessSmokeTest.kt` | 17:35:25 |
| `composeApp/build.gradle.kts` | 17:30:32 |
| `gradle/libs.versions.toml` | 17:29:47 |
| `R-instrument.txt` (final R run) | 18:45:55 |
| `V-instrument.txt` (final V run) | 18:47:25 |

- The last source edit (18:42:14) precedes both final runs.
- The APK that ran was installed after the 18:42 edit: the build at 18:42 was followed by the `install -r -t` that preceded the V and final R runs.
- The fingerprint is unchanged from the frozen manifest, so the sources checked now equal the sources the device runs used.
- Limitation: this relies on file times, the install order recorded in the session, and the fingerprint. The APK on the device was uninstalled afterwards, so it cannot be hashed.

## Not run

- Device tests (R, V) were not re-run, by assignment. Their results stay in `.dayflow/p003-evidence/` as recorded: R 6/6 OK, V 2/2 OK.
- The Node workflow tooling checks were not run, because no workflow tooling changed in this snapshot.
