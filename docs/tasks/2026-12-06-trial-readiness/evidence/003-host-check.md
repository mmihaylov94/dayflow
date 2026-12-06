# Host check 003: final snapshot after the splash scale (verification of record)

- Content fingerprint: `0354f278bceb4b3da52d2c923f5e7ea7749a59043f115ab4e444dafd968f0ded` (manifest: [003-snapshot-manifest.json](003-snapshot-manifest.json)); `fingerprint.mjs --compare` after the run: unchanged.
- Delta from check 002 (`--compare 002-snapshot-manifest.json`): one changed file, `androidApp/src/main/res/drawable/dayflow_splash_mark.xml` (U-8/S-10: content wrapped in a 0.92 scale group around the viewport centre; the inner geometry is byte-identical to `docs/branding/dayflow_splash_mark.xml`, see [D014 result](../agents/014-impl-a-result.md)).
- Runner: coordinator, sole Gradle user, Windows 11, 2026-12-06.
- Command (from `apps/mobile`): `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --rerun-tasks`
- Result: exit 0, `BUILD SUCCESSFUL in 5m 1s`, 156 actionable tasks executed.
- Host tests: 60 suites, 930 tests, 0 failures, 0 errors, 0 skipped.
- Lint (debug): 0 errors, 3 warnings: `OldTargetApi` (expected), `VectorPath` and `VectorRaster` on the supplied splash mark geometry (unchanged inside the wrapper).
- Debug APK for the final device recapture: `dayflow-v3-0354f27-debug.apk`, sha256 `81baa81a96b991f4733595ae33940857ae502b64bf9fd9b9dbe8acaac8e3c264`.
- Later documentation-only edits do not touch Gradle inputs; delivery compares the committed content against this manifest.
