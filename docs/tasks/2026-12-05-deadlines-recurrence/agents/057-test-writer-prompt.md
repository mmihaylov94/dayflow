Assignment: D057, dayflow-test-writer, W-test, resume, FIX + CHECK (prompt 003, review finding R3-2)
1. Rewrite the class KDoc of `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/planner/MondayFirstLocaleTest.kt` (lines 20–26). It still describes only `fw` and points to K-6, which is resolved. The new KDoc should say:
   - the picker locale gets `fw=mon` and `rg=gbzzzz`, and these tests check the keywords, retention of language, country, script, variant and other extensions, the ill-formed fallback, and `WeekFields` on the host JVM;
   - the host JDK applies `rg` to date patterns and Android does not (decision Q-6), so the date-entry format is proven on the device by `MondayFirstDatePickerAcceptanceTest`, not here.
   This is a comment-only change. Ownership: that file only.
2. Stable content: the implementer's D055 comment-only edits to `TaskEditorScreen.kt` and `CalendarLocale.android.kt` are done. The docs updater is editing prose docs only (README.md, docs/*.md) in parallel; they don't affect Gradle.
3. Check, as sole runner, after confirming the daemon is idle: from `apps/mobile`, run `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.MondayFirstLocaleTest' --console=plain`. Use the exact task names if they differ, and say so. No device runs: the change is comment-only, as the reviewer stated.
Return: the new KDoc text, the exit code, the test count, and the log path.
