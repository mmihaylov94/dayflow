# Host check 002 (F001): GREEN and full check on the fixed content

- Content fingerprint: `b020ce4ef29ab91653138d47bbddc6016f11c311e94af3c7ead03cf5384e7b3b` ([manifest](002-snapshot-manifest.json)); `fingerprint.mjs --compare` after the run: only Markdown changed (the parallel docs pass D023), no code, test, schema or resource path.
- Runner: coordinator, sole Gradle user, Windows 11, 2026-12-06.
- Command (from `apps/mobile`): `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --rerun-tasks`.
- Result: exit 0, `BUILD SUCCESSFUL in 5m 33s`.
- Host tests: 63 suites, 958 tests, 0 failures, 0 errors, 0 skipped (930 before F001).
- Lint (debug): 0 errors, 3 warnings (`OldTargetApi`, `VectorPath`, `VectorRaster`), unchanged.
- Debug APK: `dayflow-v4-b020ce4-debug.apk`, sha256 `e7adf1cb13ca2bbe269b4cc19452915a2c1075f9221ed1438cfcc3c89daf70c1`.

## GREEN for the RED regressions (same class, same names as [001-red.md](001-red.md))

| Test | Result |
| --- | --- |
| `aReminderChangedToTomorrowIgnoresTheOldAlarmAndKeepsTomorrows` | pass |
| `changingADeliveredReminderRemovesOnlyItsOldNotification` | pass |
| `theSameAlarmObjectFiredTwiceAfterANotesEditPostsOnce` | pass |
| `aTimeChangeCheckPostsAMissedReminderAndCancelsAStaleOne` | pass |
| `aCompletedTaskPostsNothingWhenTheLateAlarmArrives` | pass |
| `anEditOfNotesBeforeTheLateAlarmStillDeliversOnce` | pass |
| `aDeletedTaskPostsNothingWhenTheLateAlarmArrives` | pass |
| `aMoveToAnotherWeekBeforeTheLateAlarmStillDeliversOnce` | pass |
| `aBootCheckPostsAMissedReminderAndCancelsAStaleOne` | pass |
| `aRemovedReminderPostsNothingWhenTheOldAlarmArrives` | pass |

The four tests that failed in RED (`anEditOfNotesBeforeTheLateAlarmStillDeliversOnce`, `theSameAlarmObjectFiredTwiceAfterANotesEditPostsOnce`, `aMoveToAnotherWeekBeforeTheLateAlarmStillDeliversOnce`, `changingADeliveredReminderRemovesOnlyItsOldNotification`) pass unchanged; the two CF-1 tests were added after RED as guards for the fix (D020).

Also in this run: `TaskReopenedAtRepositoryTest` (13), `TaskMigrationV4Test` (4), `ReminderRescheduleReceiverTest` (11, including the S-F1-3 rewrite and `aReopenAfterItsTimeSuppressesTheBootDelivery`), and the unchanged `ReminderReconcilerTest.reopenedAfterItsTimeAPendingInexactAlarmDoesNotPost`.
