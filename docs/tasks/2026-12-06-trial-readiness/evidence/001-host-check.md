# Host check 001: frozen snapshot before review repairs

- Content fingerprint: `c494fc0c9edf23e9992f5f9796189d2b1fb3aacbcaedef9a48f531ebb9d32f29` (`node tools/workflow/fingerprint.mjs --manifest`; manifest in [001-snapshot-manifest.json](001-snapshot-manifest.json)).
- Runner: coordinator, sole Gradle user, Windows 11, 2026-12-06.
- Command (from `apps/mobile`): `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --rerun-tasks`
- Result: exit 0, `BUILD SUCCESSFUL in 12m 28s`, 156 actionable tasks executed.
- Host tests (JUnit XML under `composeApp/build/test-results/`): 60 suites, 922 tests, 0 failures, 0 errors, 0 skipped.
- Lint (`androidApp/build/reports/lint-results-debug.txt`): 0 errors, 7 warnings.
  - `OldTargetApi` (expected, targetSdk 36).
  - `VectorRaster` and `VectorPath` on `res/drawable/dayflow_splash_mark.xml`: this is the supplied approved asset and must not be edited (prompt: "Use the supplied vector geometry and outlined lettering").
  - 4× `UseKtx` in `DayflowApplication.kt` / `MainActivity.kt` (repair round 1).
  - `MissingApplicationIcon` is gone (AC-53 host part).
- Superseded by the post-repair check; kept as evidence for review 001.
