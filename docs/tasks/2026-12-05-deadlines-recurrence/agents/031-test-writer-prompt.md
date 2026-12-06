Assignment: D031, dayflow-test-writer, W-test, resume, RED REGRESSIONS on c66badd
Goal and done condition: Bring the owner's two failing review tests from .dayflow/rt-d1b9d6/Review18Test.kt into the committed host suite and prove both fail on the unchanged product code at c66badd. Read prompts/002.md items 1 and 2 verbatim.
Requirements:
- Put them in a committed androidHostTest file under app/dayflow/data (a new RecurrenceReviewRegressionTest.kt or TaskSeriesChainTest.kt, your choice), using RepositoryHarness. Keep the owner's scenarios exactly; strengthen assertions to the prompt:
  1. Overlapping series: after the steps, exactly one occurrence per scheduled date from Dec 7 to Dec 20 (at least Dec 13 and Dec 20 each exactly one), after repeated prepareOccurrences and after reopen (check both before and after reopen; prepare again after reopen).
  2. Restart history: the completed Dec 8 occurrence keeps its original rule (initialRepeat == DAILY, same series id as before restart), its task id, its completion timestamp and an individual edit made before the stop (e.g. a "This occurrence" title or notes edit on Dec 8 before completing). Compare before/after the restart and after reopen.
- Do not change production code. Do not weaken or drop the owner's assertions.
Checks: you are sole check runner; product is frozen at c66badd (implementer idle). From apps/mobile run only the new tests, e.g. `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.<YourClass>' --console=plain`. Expected: both fail, for the reasons in the prompt. A failure for another reason (compile error, harness mistake) is a test-side defect: fix it and rerun.
Ownership: androidHostTest/** only. No devices.
Return: file and test names, exact failure messages/assertion output per test (the observed duplicate dates, the observed Dec 8 repeat/series/timestamp), command, exit code, log path, and anything in the scenario that the harness could not express.
