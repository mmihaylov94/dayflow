# 009 Snapshot for prompt 002 (product and tests frozen)

- Recorded by the coordinator at 2026-12-05T22:23:15Z (UTC). Base: c66badd.
- Fingerprint: `db906f06af383cd0c50967e3dbfc837832d49214b13b6f767bee2d344e41ba99` ([009-content.json](009-content.json)), equal before and after the D036 check run.
- D036 route: `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest`, exit 0. 632 host tests across 41 suites, 0 failed, 0 skipped. Lint: 0 errors, 2 known warnings. 1.json and 2.json are byte-identical to HEAD; 2.json hash is 00082b7445d88d81d02f0982c07b7168 ([agents/036-test-writer-result.md](../agents/036-test-writer-result.md)).
- RED evidence on c66badd: [p002/008-red-RecurrenceReviewRegressionTest.xml](p002/008-red-RecurrenceReviewRegressionTest.xml) ([agents/031-test-writer-result.md](../agents/031-test-writer-result.md)).
- Changed and new app paths since c66badd:

  - apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/RecurrenceTestSupport.kt
  - apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSeriesChainTest.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskDao.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskMapping.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskSeriesEntity.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/EditorScope.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerRows.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerText.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerUiState.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerScreen.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Task.kt
  - apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/EditorScopeTest.kt
  - apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerRowsDueTest.kt
  - apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerDueOverviewTest.kt
  - apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/WeeklyPlannerRecurrenceTest.kt
  - apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/RecurrenceReviewRegressionTest.kt
  - apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/planner/MondayFirstLocaleTest.kt
  - apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/CalendarLocale.android.kt
  - apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/CalendarLocale.kt
