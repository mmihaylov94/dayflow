Assignment: D036, dayflow-test-writer, W-test, resume, FINISH TESTS + VERIFY (prompt 002)
Goal and done condition: Both implementers have joined (agents/033-implementer-result.md, agents/034-implementer-result.md) and the product is frozen. Finish the tests, then run the full verification route on stable content.
Test work:
1. Fix `RecurrenceReviewRegressionTest.kt:128`: make `assertHistoryKept` `suspend`. Today this blocks compileAndroidHostTest.
2. Reconcile your D035 tests with the actual code and names: `mondayFirstLocale(base: Locale): Locale` in androidMain package app.dayflow.planner; `PlannerRow.DueTodayToggle`; `showsDueLabel()`; `PlannerText.SHOW_FEWER`; the screen parameter is still `onShowAllDue`.
3. Add coverage for the accepted deviations (decisions.md "Prompt 002: implementation deviations"):
   - a split adopts a completed history row dated on or after P from an already-ended piece when it is on the new grid, and generates no second row at that position;
   - `chainActiveAfter` on a restarted row whose kept old series ends at P.
4. Never weaken a no-duplicate or no-loss assertion, or the owner's assertions.
Verify (you are the sole writer and sole check runner; do not touch devices):
1. Fingerprint from the repo root: `node tools/workflow/fingerprint.mjs --manifest > .dayflow/p002-before.json`.
2. From apps/mobile: `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`.
3. Fingerprint again and compare. Check that 1.json and 2.json are byte-identical to HEAD (2.json identity hash 00082b7445d88d81d02f0982c07b7168).
4. Test-side failures: fix them and rerun the whole route. Product-side failures: stop and report them with the failing test and assertion.
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/**.
Return:
- outcome;
- test changes;
- product defects;
- final command, exit code, host test counts (total, failed, skipped; RecurrenceReviewRegressionTest and TaskSeriesChainTest separately), lint errors and warnings with names;
- schema comparison;
- fingerprint before and after, with the full hash;
- log paths;
- items not run.
