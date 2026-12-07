# 004: Review, device-walk and test-writer findings: dispositions for repair round 1

Date: 2026-12-07. Coordinator decision. Inputs:
- the frozen snapshot c8db9f3 (manifest `evidence/003-freeze-manifest.json`);
- the code review `agents/018-code-reviewer-result.md` (partial) and `agents/020-code-reviewer-result.md` (complete);
- device walk 1 `evidence/002-device-walk-1.md` (F1, F2);
- the test writer's B2 report `agents/017-test-writer-b2-result.md` (D1);
- the docs draft `agents/019-docs-drafter-result.md` (read-only; applied after repairs).

## Dispositions

| ID | Finding | Disposition | Owner |
|---|---|---|---|
| M1 | A "This and following" edit of an occurrence that was moved to a later week (for example by Review) floors the split at the draft week's Monday. The unfinished rows between D and that Monday are deleted and never regenerated. | **Fix.** When this save does not change the row's week (`week == stored.weekStart`), the split anchors as in v6: the first slot of the new schedule on or after D, generation from D + 1, no relocation and no week shift because of the row's earlier move. The earlier-week rule and the k-week relocation (decision 003) still apply when the save itself changes the week, or when no slot of the new schedule is left in the row's current week. Add tests with a gap of at least one day, including a row moved by Review, for Daily and Choose days, dated and undated. | A |
| M1-b | When the save explicitly moves the week forward, unfinished rows after D are deleted, including rows the user had moved, and the in-between slots are not regenerated. | **Accept** as plan revision 003 section B (the user moved the series forward). v6 splits also dropped moved unfinished rows after D. Record as P-34. | — |
| m2 | The ViewModel's reminder pre-check and the repository's split placement disagree, which produces a save failure that Retry can never fix. | **Fix.** A adds one pure placement function in `task/Recurrence.kt` that returns the edited row's slot, week shift and reminder reference date for a split, and the repository uses it. C then makes the ViewModel pre-check call the same function (follow-up after A lands). | A, then C |
| m1 | A restored edit draft written before the stored checklist loaded can delete every checklist item on Save. | **Fix.** Write no draft for an existing checklist task until its items have loaded, or mark the draft's items as not loaded and reload them on restore. Add a test. | C |
| m3 | Details describe Once per week from the row's deadline, so a moved deadline gives the wrong weekday. | **Fix.** Use the series weekday (the occurrence date) for Once per week. Keep "Weekly · {day}" (P-34 item 8). | C |
| m4 | Dropping a stale draft during restore can cancel a fresh editor's pending write. | **Fix.** Drop a stale draft without touching the current editor's job or `lastWrittenDraft`. | C |
| m5 | Most ViewModel editor tests open the editor through `startEditing`, which production no longer reaches. | **Partly fix.** Make `startEditing` and `showCurrentWeek` `internal` (kept as test seams, P-34 item 17). Add tests that open through `openTask` then `editFromDetail` for a plain save, a week-moving save, a recurring "This and following" save and a reminder save. Do not rewrite the existing tests. | C |
| m6 | `TaskOperationsParityTest` series H was switched from Daily to Weekly. | **Accept.** The fake cannot model first-week generation; Daily create is covered by `TaskWeekdayScheduleTest`, `TaskWeekdayAcceptanceTest` and `SeriesStartTest`. | — |
| D1 | A refused Save expands More but does not focus Week, the weekday chips, Due date or Reminder. Two `EditorFocusAcceptanceTest` tests fail. | **Fix.** Make the targets focusable in touch mode, for example with `focusProperties { canFocus = true }`, and keep `bringIntoView`. Cover Due date and Reminder too. | C |
| F1 | The header range breaks inside the year at 360 dp, 200% text ("Dec 7–13, 202" / "6"). | **Fix.** Add a break opportunity after the dash in the display form only, for example U+200B, so `format()` and the spoken form are unchanged. Add a host test that the display form breaks only after the dash. Check 360 dp at 200%. | B |
| F2 | Subtask rows are full outlined fields, not the prototype's compact inline rows (`evidence/prototype/en-US/13`, `16`). | **Fix.** Use compact borderless inline inputs with a leading marker, as in the prototype, and keep the 48 dp touch height and the IME behaviour. | C |
| N1 | The header button speaks "choose week" twice (content description and click label). | **Fix.** Speak it once. | B |
| N2 | Week picker rows declare their click twice. | **Fix.** | B |
| N3 | Weekday chips may announce their selected state twice. | **Defer** to the deferred TalkBack pass. Record. | — |
| N4 | A crash between the edit commit and the draft clear reopens the pre-save fields. | **Accept.** The window is tiny, and the restored editor is marked restored. Record. | — |
| P-34 | Week "Change" placement; muted "Dayflow user" colour. | **Record** as P-34 (no change). | — |

## Execution

- A works in `dayflow-task-flows-a1` (branch `wip/task-flows-a1`, fast-forwarded to c8db9f3) and commits there. C works in the main worktree. Only one Gradle run per worktree at a time.
- At most two implementers run at once: A and C first, then B when A finishes, then C's m2 follow-up on A's helper.
- The same reviewer re-reviews the repaired diff for these findings only. Then one check runner verifies the repaired snapshot.

## Audit note

When D016 resumed W-impl-C, the coordinator issued SendMessage in the same tool batch as the `record` call for that dispatch. The protocol says to record first and then call. The record was written, with identical content and profile, and the resume ran afterwards. No prompt or profile differed. Later dispatches record first.
