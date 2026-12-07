Assignment: D025, dayflow-test-writer, W-tests, resume, repair round 1 (tests, then the sole check runner).

Goal and done condition: Cover review findings 1 to 5 (agents/019-code-reviewer-result.md; dispositions in reviews/002-verify-wave.md) against the repaired code, then run checks.
- **F1** (A's fix, agents/022-implementer-a-result.md): repository regression tests for its risks 1 to 3. A deleted grandfathered task saved with valid input gives `TaskNotFound` and writes nothing. With invalid input it still gives `TaskInputRejected`. Preconditions still run before validation. Mirror F1 in `FakeTaskOperations`, and add a view-model test that Save on a task deleted elsewhere shows the "no longer exists" message, not a Due date error.
- **F2:** make `FakeTaskOperations` mirror the repository for move choices: SetTo/Clear apply to every moving row, and an out-of-week SetTo on a non-conflicting row yields `DeadlineConflicts`. Also mirror the completed-task tick flag. Add a view-model test where a choice from an earlier round is merged into round 2 for a task that now fits, and assert the outcome the repository would produce.
- **F3:** `observeReminderCandidates` does not emit after a tick that leaves the task unfinished, and does emit after a completing tick or a reopening untick (A's risk 4).
- **F4 and F5** (B's fix, agents/023-implementer-b-result.md): B's cases 1 to 7.

State: code is stable (A and B are finished). The docs updater is still editing docs only, so Markdown files may change while you work. That does not affect Gradle.

Ownership: test source sets only (commonTest, androidHostTest, androidDeviceTest). If a test reveals a product defect, report it and do not fix it.

Checks: you are the sole Gradle runner. First compile and run only the new or changed test classes (scoped), and fix test-side failures. Do NOT run the full build. The coordinator will freeze, capture a manifest and assign the full `./gradlew build` once docs join. No device commands.

Return: tests added or changed per finding, the scoped commands and their results, any product defects, and the remaining gaps.
