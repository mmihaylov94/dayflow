I read the five target docs and the frozen diff, and I wrote no files. Every proposed claim matches the diff.

## Proposed patch blocks

Each block is an exact `old_string` to `new_string` replacement.

### docs/V1_SPEC.md

**Line 18 (D-30 summary), edit 1**
- old: `swiping from left to right completes an incomplete task with no dialog, and leaves a completed task completed (the checkbox still reopens).`
- new: `swiping from left to right toggles completion with no dialog, by the task's latest shown state at release: an incomplete task is completed and a completed task is reopened, as the checkbox does.`

**Line 18, edit 2**
- old: `a trash icon (right) or a checkmark (left) appears behind the row.`
- new: `a trash icon (right), or a checkmark for an incomplete task or a reopen icon for a completed one (left), appears behind the row.`

**Line 50 (D-30 confirmed), append at the end**
- old: `confirming removes it. v1 has no undo.`
- new: `confirming removes it. v1 has no undo. **Proposed default (P-15 C3):** the list's Retry does nothing while that task's delete is already running; while its completion is running it deletes nothing then and is offered again when the completion finishes.`

**AC-09 (line 70), end of the cell**
- old: `A failed delete keeps the task and offers Retry. |`
- new: `A failed delete keeps the task and offers Retry. In the list, Retry does nothing while that task's delete is already running; while its completion is running, Retry deletes nothing then and is offered again when the completion finishes. |`

**AC-16 (line 77)**
- old: `Dragging left to right past 40% completes an incomplete task with no dialog, and a completed task stays completed. A shorter drag,`
- new: `Dragging left to right past 40% toggles completion with no dialog, by the task's latest shown state: an incomplete task is completed and a completed task is reopened. Its checkbox, position within its category and the header count update once storage confirms. During that drag a checkmark (incomplete) or a reopen icon (completed) shows at the left. A failed swipe completion or reopen keeps the task unchanged and offers Retry. A shorter drag,`

### docs/DECISIONS.md

**D-30 (line 38), edit 1**
- old: `A left-to-right swipe completes an incomplete task with no dialog.`
- new: `A left-to-right swipe toggles completion with no dialog, by the task's latest shown state: it completes an incomplete task and reopens a completed one.`

**D-30, edit 2 (end of the rationale)**
- old: `Deletion stays physical, with no undo or trash (D-16). |`
- This anchor sits in the decision column, so the rationale tail needs its own edit.
- old: `error colour were answered by the user on 2026-12-04. Confirmed by the user on 2026-12-04. |`
- new: `error colour were answered by the user on 2026-12-04. Confirmed by the user on 2026-12-04. The left-to-right toggle was directed by the user on 2026-12-04 and supersedes the earlier "leaves a completed task completed". |`

**P-15 C1**
- old: `the trash (error colour) at the right edge, the checkmark (primary colour) at the left edge; both are decorative.`
- new: `the trash (error colour) at the right edge; at the left edge a checkmark (primary colour) for an incomplete task or the Material `undo` reopen icon (primary colour) for a completed one; all are decorative.`

**P-15 C3**
- old: `The list Retry does nothing while an editor is open.`
- new: `The list Retry does nothing while an editor is open or while that task's delete is already running. While that task's completion is running it deletes nothing then and is offered again as a new message when the completion finishes; this replaces a failed completion's message, and a task found gone drops it.`

**P-15 C5**
- old: `swiping a completed task left to right shows the checkmark and returns to rest with no storage call.`
- new: `a left-to-right swipe toggles completion through the checkbox's path, decided by the task's latest shown state at release rather than the row's snapshot, so a stale row follows the list.`

**P-15 C8**
- old: `(right-to-left deletes, left-to-right completes)`
- new: `(right-to-left deletes, left-to-right toggles completion)`

C2, C4, C6, C7 and P-12 stay unchanged. K6b says the icon came from the primary source.

### docs/ARCHITECTURE.md

**Line 3, edit 1**
- old: `and swipe-to-complete (updated 2026-12-04)`
- new: `and swipe-to-toggle completion (updated 2026-12-04)`

**Line 3, edit 2**
- old: `the deletion and swipe flows were exercised on an Android 16 emulator on 2026-12-04;`
- new: `the deletion and swipe flows were exercised on an Android 16 emulator on 2026-12-04, but the later change of the left-to-right swipe to a completion toggle is host-tested and not yet exercised on an emulator;`

**Line 55**
- old: ``it calls `requestDelete` (right to left) or `completeBySwipe` (left to right) and always returns to rest. `DeleteConfirmationDialog` is shared by both screens.``
- new: ``it calls `requestDelete` (right to left) or `toggleCompletionBySwipe` (left to right) and always returns to rest. Its `swipeRightIcon` argument is a checkmark for an incomplete task and `PlannerIcons.Reopen` for a completed one. `toggleCompletionBySwipe` decides from the task's latest shown state, not the row's snapshot, and goes through `changeCompletion`, the checkbox's guarded path with its `CompletionFailed` Retry. The list's `DeletionFailed` Retry is ignored while an editor is open or that task's delete is pending. While that task's completion is pending it is recorded in `deferredDeletionRetries` and offered again as a new message when the completion ends, unless storage reported the task gone. `DeleteConfirmationDialog` is shared by both screens.``

### docs/IMPLEMENTATION_PLAN.md

**Line 3**
- old: `they were exercised on an Android 16 emulator; a full acceptance-criteria walkthrough`
- new: `they were exercised on an Android 16 emulator. The left-to-right swipe now toggles completion (completes or reopens); that change is host-tested and not yet exercised on an emulator. A full acceptance-criteria walkthrough`

**Line 49**
- old: `a left-to-right swipe completes a task (AC-16).`
- new: `a left-to-right swipe toggles completion, completing or reopening by the task's latest shown state (AC-16, D-30).`

**Line 51**
- old: `completing an already completed task;`
- new: `completing an already completed task (before the swipe became a toggle);`

**Line 52**
- old: `was too short to observe on the device and is host-tested only.`
- new: `was too short to observe on the device and is host-tested only. The deletion Retry that is deferred behind a running completion and offered again afterwards, and a failed swipe reopen with its Retry, are host-tested only.`

### README.md (line 137)

- old: `Swipe a row from left to right to complete it.`
- new: `Swipe a row from left to right to complete it, or to reopen it if it is already completed.`

## Claims checked against the diff

| Claim | Diff evidence |
|---|---|
| The toggle goes by the shown state, not the row's snapshot. | `toggleCompletionBySwipe` uses `shownTask(task.id)` and `!shown.isCompleted`. |
| A task that is no longer shown is ignored. | The function returns early when `shownTask` is null. |
| The swipe shares the checkbox's path and guard. | It calls `changeCompletion`, which returns early when the id is in `pendingCompletion` or `pendingDeletion`. |
| The swipe's Retry repeats the same direction. | `CompletionFailed` carries `completed`; the reopen-failure test shows 2 reopen calls. |
| The reveal is a checkmark for an incomplete task and `Reopen` for a completed one. | `swipeRightIcon = if (task.isCompleted) Reopen else Check`. The trash and the primary tint are unchanged. |
| The reopen icon is Material `undo` v13. | The `PlannerIcons.Reopen` comment says `undo`, v13, with `autoMirror = true`. |
| The Retry is ignored while an editor is open or the task's delete is pending. | The `when` branches `editor != null` and `taskId in pendingDeletion` both return `Unit`. |
| The Retry is deferred while the task's completion is pending. | That branch adds the id to `deferredDeletionRetries`. |
| The deferred Retry is offered again as a new message. | The `finally` block sets a `DeletionFailed` with `nextMessageId()`. |
| It replaces a `CompletionFailed`. | `finally` runs after the `catch`; `deferredDeletionRetryIsOfferedAgainAfterAFailedCompletion` covers it. |
| A task found gone drops it. | The `taskMissing` flag suppresses the message, and the test expects `TaskMissing`. |
| Storage and the swipe's delete threshold are untouched. | The diff has no changes to storage, and `SWIPE_THRESHOLD` is not touched. |
| The test-only deferral scope stays per task. | `deletionRetryIsNotDeferredByAnotherTasksPendingCompletion` (K6a). |

## Open questions and notes

1. **Emulator acceptance.** No patch says the emulator acceptance is done. Once it has run, the line 3 edits in ARCHITECTURE.md and IMPLEMENTATION_PLAN.md need a follow-up. IMPLEMENTATION_PLAN.md also needs a "Verified on emulator (swipe toggle)" entry with exact results.
2. **Stale test counts.** IMPLEMENTATION_PLAN.md line 50 says 292 tests, 0 failures. That is the prior verification record. I left it alone, because the coordinator should replace it only after the actual run, not from this snapshot.
3. **Line 51 qualifier.** The new qualifier "(before the swipe became a toggle)" keeps that historical record true. If you prefer not to touch verification records, drop that edit; line 51 then still reads as a past observation.
4. **RTL icon placement.** `Reopen` is `autoMirror = true`, while the row's reveal icon uses `Alignment.CenterStart`. P-15 C8 says directions are physical and the app is LTR only. I did not mention mirroring in the docs, to avoid inventing a claim. It does not contradict CLAUDE.md or DESIGN.md. I did not check DESIGN.md's text beyond K3's note that its Swipe row agrees.
5. **CLAUDE.md.** I found no factual contradiction with this change, so I propose no edit.
6. **V1_SPEC.md line 18 length.** The line is long and already mixes confirmed and proposed text. The edits keep the existing "Proposed default (P-15)" tail intact.
