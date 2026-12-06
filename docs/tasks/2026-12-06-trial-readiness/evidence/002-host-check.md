# Host check 002: post-repair snapshot (verification of record)

- Content fingerprint: `62da90bd73394d97e2b2a60f2989fab0cb37bed0d3a4a65eab0a0c66dae9897f` (manifest: [002-snapshot-manifest.json](002-snapshot-manifest.json)); `fingerprint.mjs --compare` after the run: unchanged.
- Runner: coordinator, sole Gradle user, Windows 11, 2026-12-06.
- Command (from `apps/mobile`): `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --rerun-tasks`
- Result: exit 0, `BUILD SUCCESSFUL in 5m 15s`, 156 actionable tasks executed.
- Host tests: 60 suites, 930 tests, 0 failures, 0 errors, 0 skipped.
- Lint (debug): 0 errors, 3 warnings: `OldTargetApi` (expected), `VectorPath` and `VectorRaster` on the supplied, unedited splash mark. `MissingApplicationIcon` and `UseKtx` are gone.
- Debug APK used for the device route: `dayflow-v3-62da90b-debug.apk`, sha256 `4ef43a4f73144bfa288293cf40ebba1796de2e41747f11a31176892600bb269a`.
- Review gate: re-review D013 approve ([result](../agents/013-rereview-result.md)).
