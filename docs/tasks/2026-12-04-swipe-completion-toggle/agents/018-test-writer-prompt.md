Assignment: D018, dayflow-test-writer, W-test-writer, resume, phase repair round 2 (group G9, parallel with implementer D017)
Delta: decisions.md K9 accepts the reviewer's N2 (agents/016-reviewer-result.md, the "N2" sketch).
Add a deterministic test to `WeeklyPlannerDeletionTest.kt` that covers the `pendingDeletion` half of `isBeingDeleted`:
1. The list delete fails.
2. Queue `tasks.changeFailures` and start a gated completion. Retry is deferred.
3. Start an editor delete with `deleteGate`.
4. Complete `deleteGate` first, so the editor closes and the id joins `pendingDeletion`. Then complete the completion gate, and `runCurrent()`.
5. Assert the message is `CompletionFailed`, not `DeletionFailed`, with no extra delete call.
6. Then finish cleanly.
Keep the queued failure: without it, the `taskMissing` check hides this case.
The implementer is making a comment-only KDoc change to `WeeklyPlannerViewModel.kt` in parallel. Do NOT run Gradle in this assignment; I will resume you for the checks.
Ownership: `WeeklyPlannerDeletionTest.kt` only.
Return: the test name and its steps, plus whether removing `id in uiState.pendingDeletion ||` from `isBeingDeleted` would make it fail (by reading the code).
