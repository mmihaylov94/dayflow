# Decisions

User decisions come from [prompts/001.md](prompts/001.md), which is verbatim and binding. All entries below are agent choices unless marked otherwise.

## 2026-12-04T19:36Z: coordinator, after draft D001

- **K1. No clarification batch.** No question would change scope, data or UX beyond the prompt. See [clarifications.md](clarifications.md).
- **K2. Adopt the draft's choices C1–C5 for finalization.** They are agent choices, to be recorded under P-15:
  - C1: rename the action to `toggleCompletionBySwipe`.
  - C2: use Material `undo` as the reopen icon, with path data copied verbatim from a local source.
  - C3: keep the reveal icons decorative.
  - C4: a deferred deletion Retry is offered again even if the completion fails, and dropped if the task turns out to be gone.
  - C5: a Retry while that task's deletion is already running stays ignored.
- **K3. Leave `docs/DESIGN.md` alone.** It is the user's untracked draft. This task does not edit or commit it. Its Swipe row agrees with the prompt.
- **K4. Publication boundary.** The prompt says to update PR #11 and leave it open for review. Before pushing, return PR #11 to draft (it is currently ready). Never merge it.

## 2026-12-04T19:55Z: coordinator, critique dispositions (K5)

The findings are from [agents/004-critic-result.md](agents/004-critic-result.md). They are numbered as in that report.

- **F1 (important, Room test order is random): accept.**
  - Evidence: `WeeklyPlannerRepositoryIntegrationTest.kt:43` uses a fixed clock, `TaskRepository.kt:39` assigns random IDs, and `TaskOrdering.kt:9-14` breaks ties by ID.
  - Correction: the host test advances the clock between creates.
- **F2 (nit, P-15 C8 missing from the docs list): accept.** The docs draft maps the plan's C1–C5 onto the P-15 C1–C8 numbering explicitly.
- **F3 (nit, fallback icon conflicts with the file header): accept.** If the fallback is used, also update the `PlannerIcons.kt` header comment and P-12.
- **F4 (nit, emulator start state): accept.** Note the category's starting counts and assert +1 and −1 after each swipe, or use an empty category or week.
- **F5 (optional, pin the Risk 1 behavior with a `holdEmissions` swipe test): accept.**
  - Reason: it is cheap and it pins the prompt's "latest observed state" wording.
  - The Risk 1 out-of-scope decision stands.
- **F6 (C4 tie-break sound): noted.** No change.
- **F7 (a re-offered Retry over an open editor is ignored): accept as a doc note in A6/AC-09.** The behavior is unchanged and pre-existing.
- **F8 (the task-gone test must assert an exact count): accept.** Assert `deleteCalls == 2` after a direct `tasks.deleteTask`. No fake changes are needed.

## 2026-12-04T20:10Z: coordinator, implementation join (K6)

- **K6a. Keep the test writer's extra test `deletionRetryIsNotDeferredByAnotherTasksPendingCompletion`.** It pins the per-task scope of the deferral, R5, at negligible cost. Source: [agents/007-test-writer-result.md](agents/007-test-writer-result.md).
- **K6b. Icon source.** The primary source was used: `undo` v13 from the Android Studio bundle, `autoMirrored`. P-12 needs no second-source note. Source: [agents/006-implementer-result.md](agents/006-implementer-result.md).

## 2026-12-04T20:35Z: coordinator, G6 join dispositions (K7)

Sources:
- checks: [agents/009-test-writer-result.md](agents/009-test-writer-result.md)
- review: [agents/010-reviewer-result.md](agents/010-reviewer-result.md)
- docs draft: [agents/011-docs-result.md](agents/011-docs-result.md)

Review findings:
- **R1 (no test that a deferred Retry is used once): accept.** The test writer extends the pending-completion deferral test: a later completion on the same task shows no message.
- **R2 (task-gone test assertions that cannot fail): accept.** The test writer rewords or removes the assertion at `WeeklyPlannerDeletionTest.kt:791` and drops the always-true check at `:794`. `assertIs<TaskMissing>` stays as the real check.
- **R3 (a re-offered Retry can be stale when another delete wins): accept the optional hardening.**
  - Reason: it is a one-condition change.
  - The implementer skips the re-offer when `id in uiState.pendingDeletion`.
  - The test writer adds a test: Retry deferred, then an editor delete starts while the completion is gated, so no `DeletionFailed` is re-offered.
- **R4 (the KDoc names physical sides while alignment follows layout direction): accept the KDoc wording only.** Say start/end. Defer the alignment change: the app is LTR-only, and that code predates this task.

Docs draft:
- **Accept with coordinator modifications at apply time.** The coordinator applies it after emulator acceptance, so the line-3 "not yet exercised" sentences in ARCHITECTURE.md and IMPLEMENTATION_PLAN.md will state the actual emulator result.
- The line-50 test count is updated only from an actual final run.
- ARCHITECTURE.md line 55 gains R3's skip condition.
- The line-51 qualifier is accepted.

This is repair round 1 of at most 2.

## 2026-12-04T20:45Z: coordinator, R3 contract correction (K8)

Source: the test writer's contract question in [agents/013-test-writer-result.md](agents/013-test-writer-result.md).

- **The question was right.** `deleteFromEditor` (`WeeklyPlannerViewModel.kt:464`ff) marks an in-flight delete only through `editor.isDeleting`. `pendingDeletion` is added only after storage confirms (`:487-488`). So the D012 condition `id !in uiState.pendingDeletion` misses the very race R3 describes, where the editor delete is still in flight when the completion returns.
- **Corrected contract.** Do not re-offer the deferred Retry if:
  - the task is missing, or
  - `id in uiState.pendingDeletion`, or
  - an editor is open for that task (`editor.target == EditorTarget.Existing(id)`) with `isDeleting`.
- **Test.** The test writer's R3 test, `deferredDeletionRetryIsNotOfferedAgainWhenTheTasksDeleteStartedMeanwhile`, stays as written.

This is still repair round 1. It is a contract correction within the same finding, not a new round.

## 2026-12-04T21:05Z: coordinator, re-review dispositions (K9)

Source: [agents/016-reviewer-result.md](agents/016-reviewer-result.md). R1–R4 are resolved.

- **N1 (stale `deferredDeletionRetries` KDoc): accept.** This is a comment-only edit to `WeeklyPlannerViewModel.kt:63-66`, done by the implementer.
- **N2 (no test for the `pendingDeletion` half of `isBeingDeleted`): accept.** The test writer adds the reviewer's deterministic test: a queued change failure, the editor delete completing first, then the completion failing, so the message is `CompletionFailed`, not `DeletionFailed`.
- **"Noted, no action" (`CompletionFailed` Retry during an editor delete): no change.** The behavior predates this task, and storage resolves it harmlessly.

This is repair round 2 of 2, the last. The emulator acceptance runs on the snapshot-2 APK in parallel. N1 is a comment and N2 is a test, so neither changes app behavior. The reviewer must confirm that delta before the emulator evidence is carried to the final snapshot.

## 2026-12-04T20:11:35Z: user decision and coordinator plan (K10)

- **User decision (clarifications Q1):** one extra repair round, round 3, is authorized to fix the stuck-row defect in this task. The limit is not reset beyond that single authorized round.
- **Coordinator plan:**
  - The implementer fixes `SwipeActionRow.kt` so that no change to `enabled` can cancel a return animation.
  - Regression check: the repo has no Compose UI-test dependency, and AGENTS.md forbids dependencies not needed for behavior. So the regression evidence is a repeated emulator run (20 or more toggle swipes, each checked for rest position). This is recorded as the automation obstacle; no new test dependency is added.
  - Then: full checks, the emulator rerun, a targeted review of the round-3 delta together with the snapshot-3 delta and the docs diff, then delivery.

## 2026-12-04T21:40Z: coordinator, final review dispositions (K11)

Source: [agents/022-reviewer-result.md](agents/022-reviewer-result.md). Gate closed with no blockers.
- **D1 (AC-09 and V1_SPEC:50 omit the drop conditions): accept.** The coordinator applied the reviewer's exact wording, ", unless the task is gone or a delete of it started meanwhile", to both sentences in docs/V1_SPEC.md.
  - This is a pure prose delta: comparing manifest 009 with 007 shows only docs/V1_SPEC.md changed.
  - The D021 checks and evidence 006 remain valid for the final content, as the reviewer stated in item 6.
- **Recorded gaps (not blocking):**
  - no automated UI test for the stuck-row fix (automation obstacle, K10)
  - `enabled` flipping during an active drag was verified by code reading only
  - TalkBack and large text not run
  - failure and deferral paths host-tested only
