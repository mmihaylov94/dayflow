Assignment: D042, dayflow-test-writer, W-test, resume, VERIFY repair round 1 (prompt 002)
Goal and done condition: Both implementers have joined (agents/039-implementer-result.md: adoption renamed `findAdoptableInChainFrom`/`adoptFromChain` and now relinks stray unfinished rows; agents/040-implementer-result.md: the "Show fewer" scroll in WeeklyPlannerScreen.kt). The product is frozen. Reconcile your D041 tests with the actual behaviour, then run the full verification route on stable content.
- Note from D039: a stray row on a date that is already taken stays in its old series. Expect it there, not deleted.
- Do not weaken any no-duplicate, no-loss or owner assertion.
Verify (you are the sole writer and sole check runner; do not touch devices):
1. From the repo root: `node tools/workflow/fingerprint.mjs --manifest > .dayflow/p002r1-before.json`.
2. From apps/mobile: `./gradlew :composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest --console=plain`.
3. Fingerprint again (`.dayflow/p002r1-after.json`) and compare. Check that 1.json and 2.json are byte-identical to HEAD (2.json hash 00082b7445d88d81d02f0982c07b7168).
4. Test-side failures: fix them and rerun the whole route. Product-side failures: stop and report.
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/**.
Return:
- outcome;
- test changes;
- product defects;
- final command and exit code;
- host test counts: total, failed and skipped, with RecurrenceReviewRegressionTest and TaskSeriesChainTest shown separately;
- lint errors and warnings, by name;
- schema comparison;
- fingerprint before and after, as full hashes;
- log paths;
- what was not run.
