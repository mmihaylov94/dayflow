Assignment: D011, dayflow-implementer, W-impl, resume, cleanup before verification
Goal and done condition: Remove the obsolete product symbols no test references any more: describeWeekHeading, relativeWeekLabel, PlannerText.CURRENT_WEEK/NEXT_WEEK/LAST_WEEK, DayflowTextStyles.weekAction (per agents/010-test-writer-result.md). Keep the headerSecondary palette colour (coordinator decision C-10: approved palette token, removal is a design-doc decision outside this task; it is still asserted by DayflowThemeTest). Make no other behaviour changes. Done when main sources, :androidApp and the test sources compile.
State: J2b green (548 host tests, device-test APK assembled). You are the only writer; test writer idle.
Ownership: commonMain/**, androidMain/**, apps/mobile/androidApp/** only.
Checks: sole check slot. Run `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin :composeApp:compileAndroidHostTestKotlin --console=plain` (or the correct host-test compile task name) from apps/mobile. Do not run the test suites; the verification wave will.
Return: outcome, changed paths, checks, any remaining reference you could not remove.
