F001 GREEN and host check. You are the sole Gradle runner.

Frozen snapshot: follow-ups/F001/evidence/002-freeze-manifest.json, fingerprint 885ed5f4…4a2ac6. The product delta is the `TaskRepository.kt` split fix (D031, agents/031-implementer-a-result.md) plus your `TaskSplitContentUnitTest.kt`. Do not edit any file.

From `apps/mobile`, run in this order:
1. The six `TaskSplitContentUnitTest` tests by name (GREEN for R1, R2, R4, R3d, R3a, R3b) and `TaskChecklistRecurrenceTest.aChecklistOnlySplitUpdatesTemplateAndLaterOccurrences` (R3c).
2. Once: `./gradlew checkSharedSources build assembleAndroidDeviceTest --rerun-tasks --continue`.

Report:
- the exit code of each command;
- totals for tests, failures and skipped (from the result XMLs);
- lint and schema status;
- whether the run changed any tracked or untracked source file (compare `git status --short` and the hash of `git diff` before and after);
- the result line for each named test.
