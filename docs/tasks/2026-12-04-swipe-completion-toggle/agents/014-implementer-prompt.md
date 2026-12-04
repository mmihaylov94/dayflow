Assignment: D014, dayflow-implementer, W-implementer, resume, phase repair round 1 (R3 contract correction)
Delta: decisions.md K8. Your D012 condition `id !in uiState.pendingDeletion` misses an editor delete that is still in flight. Such a delete is shown only by `editor.isDeleting`, and the task joins `pendingDeletion` only after storage confirms (`deleteFromEditor`, ~464-491).
Change the re-offer condition in `changeCompletion`'s `finally` to also skip when an editor is open for that task (`EditorTarget.Existing(id)`) and `isDeleting` is true. A small private helper is fine. Update the comment and KDoc to match.
The test `deferredDeletionRetryIsNotOfferedAgainWhenTheTasksDeleteStartedMeanwhile` in `WeeklyPlannerDeletionTest.kt` encodes this contract. Read it but do not edit it.
Ownership: `WeeklyPlannerViewModel.kt` only.
Checks: run `:composeApp:checkSharedSources :composeApp:compileAndroidMain` only. Do not run host tests; the test writer runs them next.
Return: a diff summary and the commands you ran with their outcomes.
