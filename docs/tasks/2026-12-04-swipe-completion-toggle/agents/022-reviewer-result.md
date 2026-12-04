**D022 final targeted review: swipe completion toggle (snapshots 3 and 4, docs at `084f5f61…`)**

Gate closed: no blocking findings in the reviewed scope. One optional docs nit is below. The remaining gaps belong to delivery or are recorded limits.

## Status of each item

**1. N1 (out-of-date `deferredDeletionRetries` KDoc): resolved.**
- `WeeklyPlannerViewModel.kt:63-67` now says the Retry is dropped if the task is gone or is being deleted, and links to `[isBeingDeleted]`.
- Between snapshots 2 and 4, the only ViewModel change is this comment.

**2. N2 (no test for the `pendingDeletion` half of `isBeingDeleted`): resolved.**
- The test is `deferredDeletionRetryIsNotOfferedAgainOnceTheTasksDeleteIsPendingUntilTheListDropsIt` (`swipe-toggle-004.diff:711-759`).
- I traced it by hand:
  1. With the list held back, the editor delete finishes first. The editor closes and `pendingDeletion` becomes `{id}`.
  2. The completion then throws its queued failure. The fake throws before it looks the task up, so `taskMissing` stays false.
- If `id in uiState.pendingDeletion ||` were removed, a `DeletionFailed` would replace the message and the `assertIs<CompletionFailed>` at line 746 would fail.
- D019 recorded it running and passing, with 305 tests, 0 failures and 0 skipped.

**3. Round-3 stuck-row fix (`SwipeActionRow.kt:64-69`): resolved.**
- **Root cause confirmed from the source.** Before the fix, the return animation ran inside the `LaunchedEffect(enabled)` coroutine. Re-enabling the row restarted the effect, which cancelled that animation part-way. The release's own return had already been cancelled by the Animatable's mutex.
- **Fix.** The disabled return is now launched in the composable's `scope`. That scope is cancelled only when the row leaves composition. At that point `remember` resets the offset to 0 anyway, so nothing is left off rest.
- **Can it still strand the row?** Not that I can find. Each return started in `scope` can now only be cancelled by:
  - another return to 0, which then finishes the job
  - a new drag's `snapTo`
- **Disabled while the finger is down.** Changing `enabled` re-keys the gesture handler before the effect's coroutine runs, so no stray drag movement can arrive afterwards. The restarted detector only starts on a fresh touch, so a finger still down does nothing.
- **A new drag still cancels a return.** `onHorizontalDrag` still calls `snapTo`, which takes the same mutex. This is unchanged.
- **Disabled rows stay inert.** `pointerInput(enabled)` still returns early. With no detector running, user input cannot cancel the disabled return.
- The new comment is accurate.

**4. Emulator evidence as the regression check: acceptable, with one recorded gap.**
- Evidence 006 recorded 24 of 24 toggle swipes at rest, read 2 s after release with uiautomator, at a fingerprint checked again before install. Evidence 004 recorded 3 of 12 stuck on snapshot 2, still stuck after 7 s.
- At the old failure rate, 24 clean swipes by chance is about 0.75^24, roughly 0.1%. A stuck row stays stuck, so a 2 s read cleanly separates stuck from still moving. Each toggle disables and then re-enables the row, which is the exact race.
- The obstacle is genuine: there is no Compose UI-test dependency, and K10 and AGENTS.md rule out adding one.
- **Gaps:**
  - Nothing automated prevents this regressing later.
  - The case where `enabled` flips during an active drag was not exercised on the device. I covered it only by reading the code.
  - I have not observed any of this visually myself.

**5. Documentation claims against the code and evidence: verified, with one nit (D1).**
- **D-30:** the toggle "by the task's latest shown state", and that the user's direction supersedes "leaves a completed task completed". Both match the code and the prompt.
- **P-15 numbering:** P-15 keeps its own numbering, and the plan's C1–C5 labels are not reused.
  - C1 now covers the checkmark or `undo` reveal, all decorative.
  - C2, C4, C6 and C7 are unchanged.
  - C3 adds the editor-open and delete-running rules, the deferral, the replacement of the completion-failure message, and the drop when the task is gone or a delete started meanwhile.
  - C5 is replaced by the toggle and the stale-row rule.
  - C8 now reads "left-to-right toggles completion".
  - All of these match `onMessageAction`, `changeCompletion` and `isBeingDeleted`.
- **AC-16 and V1_SPEC:18** match the behaviour and the reveal icons. AC-16's sentence about a failed completion or reopen offering Retry is host-tested.
- **ARCHITECTURE line 55** is accurate: the return runs in the row's own scope, `swipeRightIcon`, `toggleCompletionBySwipe` through `changeCompletion`, the Retry routing, and the two parts of `isBeingDeleted`.
- **README and IMPLEMENTATION_PLAN:**
  - The 305-test and lint claims match D021, and the emulator claims match evidence 006.
  - Deferred Retry and failed reopen are correctly marked as host-tested only.
  - The historical "(before the swipe became a toggle)" qualifier is correct.
- No documentation outside the task records still refers to `completeBySwipe`.

**6. The docs change is prose only, so the D021 checks still apply.**
- Comparing manifests 005 and 007 on the files I spot-checked:
  - The code, test and build files are byte-identical: `SwipeActionRow.kt`, `WeeklyPlannerViewModel.kt`, `WeeklyPlannerDeletionTest.kt` and `composeApp/build.gradle.kts`.
  - AGENTS.md and CLAUDE.md are unchanged, so no instruction file changed.
  - Of the files I compared, only Markdown changed: README.md and V1_SPEC.md here. Evidence 008 reports five changed Markdown files.
- No test or build step reads the changed Markdown. `tools/workflow` does not reference these five files.
- So D021 (`build` 305/0/0, lint unchanged, `assembleDebug`) and the evidence 006 emulator run both apply to the final content. Evidence 004 no longer needs carrying over, because 006 reran on snapshot 4, which includes the snapshot-3 changes.

## New finding

**D1. nit (optional): AC-09 and `V1_SPEC.md:50` leave out the cases where the Retry is dropped.**
- **Where:** both say a Retry tapped during a completion "is offered again when the completion finishes".
- **The gap:**
  - They omit "unless the task is gone or being deleted". P-15 C3, plan A6 and the code all include it.
  - They omit K5 F7's note that a re-offered Retry while an editor is open does nothing. P-15 C3's general editor-open rule only implies it.
- **Scenario:** someone checking AC-09 literally would expect a re-offer even after the task was deleted.
- **Smallest fix:** append "unless the task is gone or a delete of it started meanwhile" to both sentences. That edit is prose-only and needs no re-run of checks, only a new manifest comparison.

## Remaining gaps (none block this review)
- `Android checks` on the updated PR #11 head has not run yet.
- TalkBack and large text were not run on the toggle. There is no screen-reader swipe action, and the checkbox remains the accessible route.
- The failure, Retry and deferral paths are host-tested only, as recorded.
- No automated UI test covers the stuck-row fix.

## Final verdict
Gate closed for the code review of this task's change at fingerprint `084f5f61…`. D1 is optional.
