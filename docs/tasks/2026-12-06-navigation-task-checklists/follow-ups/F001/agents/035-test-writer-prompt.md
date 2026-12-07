F001 repair, review D033 finding 2 (accepted; see follow-ups/F001/agents/033-code-reviewer-result.md and decisions.md "Review D033 dispositions").

In `TaskSplitContentUnitTest.kt`, replace each `later.size >= 3` (around lines 134, 167, 196, 229, 262 and 289) with an exact assertion on the later rows' due dates. Use the dates your fixture produces (expected: 2026-12-18, 2026-12-25, 2027-01-01, 2027-01-08). If the fixture produces something else, report it instead of adapting. Keep every other assertion.

Ownership: that file only. Then run only `TaskSplitContentUnitTest` from `apps/mobile` (`--tests 'app.dayflow.data.TaskSplitContentUnitTest'`). W-impl-a is changing a KDoc comment in `TaskRepository.kt` at the same time; that does not affect your run.

Report: the diff summary, the exact command and its result line.
