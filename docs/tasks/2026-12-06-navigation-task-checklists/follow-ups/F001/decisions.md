# F001 decisions

| ID | By | Decision | Reason |
| --- | --- | --- | --- |
| S-F1-0 | Coordinator | PR #22 returned to draft at the start of the round, before any publication. | Owner instruction. |
| S-F1-1 | Coordinator | A split takes content (mode, notes, checklist template items) as one unit: the draft's when the save changed the content compared with the stored row, otherwise the old series' unit. | Owner asked that mode, notes and items stay consistent; a checklist occurrence of a notes series has null notes, so draft notes with series mode lost the notes (F1-1). |
| S-F1-2 | Coordinator | Consequence accepted: a title-only "This and following" edit on a notes occurrence whose notes were changed earlier with "This occurrence" no longer copies those notes to later occurrences; they keep the series' notes. | Same rule the checklist template already follows (critique 003 finding 3); an intentional notes change in the same save still propagates. Reported to the owner in the outcome. |
| S-F1-3 | Coordinator | No device run in this round. | Repository-only rule inside one transaction; host tests run the real Room database through Robolectric; UI and schema unchanged. |
| S-F1-4 | Coordinator | No planner or critic dispatch. | Ordinary owner feedback with a code-established cause and a bounded one-function fix (FOLLOW_UP.md); the independent reviewer checks the decision. |

## Review D033 dispositions

| Finding | Disposition | Action |
| --- | --- | --- |
| 1 (should-fix): record S-F1-2 as a behaviour change pending owner review | Accept | DECISIONS D-52 and V1_SPEC AC-89 state the one-unit rule and mark S-F1-2 pending owner review; the outcome names it with the reviewer's fallback. |
| 2 (nit): `later.size >= 3` is weak | Accept | W-tests pins the exact later due dates in `TaskSplitContentUnitTest`. |
| 3 (nit): add due-date-change and completed-occurrence combinations | Defer | The content rule does not depend on the anchor or on completion. R1–R4 and R3a–R3d pin the rule; there is no evidence of a gap. |
| 4 (nit): the `editTask` KDoc omits content mode and checklist structure from the series-wide fields | Accept | Comment-only fix by W-impl-a. |
