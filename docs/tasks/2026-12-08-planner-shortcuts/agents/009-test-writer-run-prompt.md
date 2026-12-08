# Test writer resume (D009, W-tests, resume of D006/D007): integrated test run

The implementer has joined ([agents/008-implementer-result.md](008-implementer-result.md)); production code is now
stable. You are now the sole Gradle runner. Ownership unchanged (test source sets only; no production edits).

1. Fix your compile errors: `WeeklyPlannerShortcutsTest.kt` lines ~405 and ~445 (type inference on
   `listOf(setOf(id) to week)`; use explicit types as `WeeklyPlannerInboxTest.kt:159` does). Remove the unused
   `performTextReplacement` import in `EditorFocusAcceptanceTest` if unused.
2. Update `WeeklyPlannerNavigationTest.backFromReviewHistoryAndListsReturnsToProfileThenToTheListTabOnTheSameWeek`
   for AC-TF49 (tapping the active Weekly tab on another week now returns to the current week) without weakening
   what it verifies about Back/Profile/List navigation and week retention (AC-79).
3. Run from `apps/mobile`: `./gradlew.bat :composeApp:testAndroidHostTest` until it passes, and compile the device
   tests with `./gradlew.bat :composeApp:assembleAndroidDeviceTest` (or the equivalent task the build uses).
4. Device tests: an emulator (Pixel_8, API 36) is booting; check `adb devices` and use an explicit serial
   (`ANDROID_SERIAL`). Run `PlannerShortcutsAcceptanceTest`, `DateCalendarAcceptanceTest`, `SubtaskImeAcceptanceTest`
   and `EditorFocusAcceptanceTest` (class filter via `-Pandroid.testInstrumentationRunnerArguments.class=...` or the
   repository's documented way; see README/docs/CI.md). Do not clear app data of any non-test install.

Fix failures in test code only when the test itself is wrong (e.g. a wrong assumption about tags or timing), never by
weakening an assertion that encodes an acceptance criterion. Report product defects separately with evidence (test
name, failure message, file:line) — do not fix production code.

Report: exact commands, pass/fail counts per suite, test changes made and why, product defects found, and anything
not run.
