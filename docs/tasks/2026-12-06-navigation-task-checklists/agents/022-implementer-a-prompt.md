Assignment: D022, dayflow-implementer, W-impl-a, resume, repair round 1.

Goal and done condition: Fix code-review findings 1 and 3 (agents/019-code-reviewer-result.md; dispositions in reviews/002-verify-wave.md) within your data-layer ownership:
1. `TaskRepository.kt` around 309-317: the edit or save path must return `TaskNotFound(id)` when the stored row is missing inside the transaction, before `validateTaskDraft` applies the week rule. Keep the input-only rejection path above it unchanged. Scenario: a grandfathered task (week 30 Nov, due 7 Dec) is deleted while its editor is open, then Save is pressed. The result must be `TaskNotFound`, not `DueOutsideWeek`.
2. Around 171-174, plus `TaskDao` 86-91 (`findReminderCandidates` / `observeReminderCandidates`): reminder reconciliation must not re-run on a checklist tick. Either strip `checklistProgress` before the `distinctUntilChanged`, or use a projection without the progress subqueries for the reminder queries. Choose the smaller change. Reconcile behaviour and the completion and reminder cancellation must stay unchanged.

State: branch feat/2026-12-06-navigation-task-checklists, uncommitted. WRITING: you, Implementer B (view model and UI only) and the docs updater (docs only) run in parallel on disjoint files.

Ownership: commonMain `app/dayflow/data/**` and `app/dayflow/task/**` only. No tests (the test writer adds the regression tests afterwards). Leave `FakeTaskOperations` to the test writer.

Checks: NO COMMANDS. No Gradle, because the test writer runs the build after both repairs join. Keep the edits small enough to verify by reading.

Return: the changed files with line ranges, what changed and why, any interface change (expected: none), and the risks the test writer should cover.
