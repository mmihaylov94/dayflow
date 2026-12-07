All three edits are applied. Your S-F1-1 and S-F1-2 wording matches my text, and AC-28 is untouched. I did not re-read the files after editing.

**docs/DATA_MODEL.md, "Series template" bullet.** The sentence about a split now reads:
> A "This and following" split takes the series' content as one unit (content mode, notes and checklist items). It uses the draft's unit when the save changed the mode, the notes (notes mode) or the checklist structure compared with the stored row, and otherwise copies the old piece's unit. A title-only edit therefore keeps the series' notes, even when this occurrence's own notes were changed earlier with "This occurrence".

**docs/V1_SPEC.md, AC-89.**
- The series-creation list ends with:
  > …re-enabling a repeat, and a split, which takes the series' content mode, notes and checklist items as one unit: the draft's when the save changed the mode, the notes (notes mode) or the checklist, otherwise the old piece's)
- The due-date sentence now reads, with the pending-review sentence you asked for appended:
  > After a "This and following" edit that changes only the due date, or only the title, the new piece's occurrences carry the old piece's notes and checklist items, even when this occurrence's notes were changed earlier with "This occurrence". *Keeping the series' notes after a title-only split (task decision S-F1-2) is pending owner review.*

**docs/DECISIONS.md, D-52.**
- The decision cell now reads:
  > …"This and following" edits the template; a split takes content mode, notes and checklist items as one unit (the draft's when the save changed one of them, otherwise the old piece's) and discards ticks on the deleted future occurrences.
- The rationale cell now reads:
  > Owner prompt 001. Implemented (schema v6, P-32). A split's content rule (mode, notes and items as one unit) is from follow-up F001; keeping the series' notes after a title-only split (S-F1-2) is pending owner review.
