Assignment: D017, dayflow-implementer, W-implementer, resume, phase repair round 2 (group G9, parallel with test writer D018)
Delta: decisions.md K9 accepts the reviewer's N1 (agents/016-reviewer-result.md). It is a comment-only change: the `deferredDeletionRetries` KDoc in `WeeklyPlannerViewModel.kt` (~63-66) must also say the Retry is dropped while the task is being deleted (see [isBeingDeleted]). Do not change any code.
Ownership: `WeeklyPlannerViewModel.kt` (KDoc only).
Checks: NO GRADLE. The test writer runs the full build after you return.
Return: the exact before and after comment text.
