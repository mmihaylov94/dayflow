**D016 re-review after repair round 1 (snapshot 2, `7c789897…c435c`)**

I reread the three changed files and compared `.dayflow/swipe-toggle-002.diff` with `swipe-toggle-001.diff`. The working tree matches snapshot 2. In `evidence/002-content.json` the changed files are `WeeklyPlannerViewModel.kt`, `SwipeActionRow.kt` and `WeeklyPlannerDeletionTest.kt`. The nine other files I spot-checked are unchanged from manifest 001, including `WeeklyPlannerCompletionTest.kt`, `PlannerIcons.kt`, `FakeTaskOperations.kt`, V1_SPEC.md and DECISIONS.md.

## Status of the earlier findings

**R1: no test that a deferred Retry is used once. Resolved.**
- `deferredDeletionRetryIsOfferedOnlyOnce` (`WeeklyPlannerDeletionTest.kt:628-655`) dismisses the re-offered message, reopens the task, and asserts there is no message and `deleteCalls == 1`.
- If someone dropped the line that removes the entry (`WeeklyPlannerViewModel.kt:427`), the reopen would show the Retry again and the test would fail at `:653`.
- A separate test was the right choice. Adding `onMessageShown` to the existing test would have broken its later `onMessageAction(again)`.

**R2: task-gone assertions that could never fail. Resolved.**
- The message at `:754` now says only what the check proves.
- The always-true `pendingDeletion.isEmpty()` is gone.
- `assertIs<TaskMissing>` at `:752` is still the check that proves the drop.

**R3: a stale re-offer when another delete wins. Resolved, with the K8 correction.**
- `isBeingDeleted` (`WeeklyPlannerViewModel.kt:499-503`) and the condition at `:429` match the K8 contract exactly: no re-offer if the task is missing, if its id is in `pendingDeletion`, or if the editor is open on that task with `isDeleting`.
- There is no moment where an editor delete is covered by neither flag. In `deleteFromEditor` (`:468-469`), `editor = null` and `keepPendingUntilListDrops` run one after the other with no suspension point, both on the main dispatcher. So the completion's `finally` sees the delete either as `isDeleting` or as `pendingDeletion`.
- `deferredDeletionRetryIsNotOfferedAgainWhenTheTasksDeleteStartedMeanwhile` (`:657-696`) would fail on both the D010 code and the pendingDeletion-only version that K8 corrected. Its claim that the list route is refused is accurate: `requestDelete` refuses while the task is pending.
- I traced it by hand. It ends with the editor closed, the task gone, `pendingDeletion` empty, no message, and `deleteCalls == 2`.

**R4: KDoc names physical sides. Resolved for the KDoc.**
- `SwipeActionRow.kt:39-40` now says end/start, which matches `CenterEnd` and `CenterStart`.
- The alignment change is deferred under K7, so it is not a gap for this task.

## New findings (delta only)

**N1. nit (optional): one KDoc is now out of date.**
- `WeeklyPlannerViewModel.kt:63-66` still says a deferred Retry is offered again "unless the task turned out to be gone". It is now also dropped while the task is being deleted.
- Fix: add "or is being deleted (see [isBeingDeleted])". The `changeCompletion` KDoc at `:401-405` is already correct.

**N2. nit (optional): no test covers the `pendingDeletion` half of `isBeingDeleted`.**
- If `id in uiState.pendingDeletion ||` were removed from `:502`, no test would fail. The new test only exercises the in-flight editor case.
- It can happen when the editor delete is confirmed first (the editor closes and the id joins `pendingDeletion`). The completion then finishes with a failure before the list updates.
- Test sketch, deterministic with the fake:
  1. Queue `tasks.changeFailures`, defer the Retry, and start the editor delete with `deleteGate`.
  2. Complete `deleteGate`, then `completionGate`, then call `runCurrent()` once.
  3. Assert the message is `CompletionFailed`, not `DeletionFailed`.
- The queued failure matters. Without it, the completion returns `TaskNotFound` and the `taskMissing` check hides this half.

**Noted, no action:** when the re-offer is skipped, a `CompletionFailed` from the same operation stays visible. Its Retry can call storage while an editor delete is still running, because `changeCompletion` does not check `editor.isDeleting`. That was already true before this task, and storage resolves it harmlessly with `TaskNotFound` or a no-op.

## Checks and evidence
- **Snapshot 1:** D009 recorded a passing `gradlew build` (302/0/0, lint with the 2 known warnings) and `assembleDebug`. The fingerprint was stable before and after.
- **Snapshot 2:** the D009 result does not carry over. The ViewModel and a test file changed, so the build needs to run again.
- **PENDING:**
  - D015 `gradlew build` and `assembleDebug` on snapshot 2.
  - `Android checks` on the updated PR #11 head.
  - Emulator acceptance (R9, for dayflow-ui-review).
  - Applying the doc updates, including R3's skip condition in ARCHITECTURE.md line 55, as K7 records.

## Provisional verdict
No blocking findings in the reviewed scope. R1 through R4 are resolved, and N1 and N2 are optional. The gate stays open until the D015 results arrive.
