# 010 Snapshot after prompt 002 repair round 1

- Recorded by the coordinator at 2026-12-05T22:46:02Z (UTC).
- Fingerprint: `a5d6fb320dc19e2ab64a7e6401de4d560cf0c81ced2b71dd9f59c82cdff7a2cd` ([010-content.json](010-content.json)), equal before and after the D042 route.
- Delta from 009: [010-delta-from-009.json](010-delta-from-009.json). It changes TaskDao.kt, TaskRepository.kt and WeeklyPlannerScreen.kt (V-1, V-2) and the tests RecurrenceReviewRegressionTest.kt and TaskSeriesChainTest.kt (V-1, V-3).
- D042 route: `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest`, exit 0. 635 host tests across 41 suites, 0 failed, 0 skipped. Lint: 0 errors, 2 known warnings. Schemas byte-identical ([agents/042-test-writer-result.md](../agents/042-test-writer-result.md)).
- Debug APK built by that route: androidApp-debug.apk, 13912495 B, 2026-12-06 00:43 EET. This is the APK used for the emulator evidence.
