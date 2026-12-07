Follow-up F001 on PR #22, same task. Draft mode: read only. Return an exact proposed patch and edit nothing.

Changed behaviour, from follow-ups/F001/plan.md, decisions.md S-F1-1/S-F1-2, and the diff at follow-ups/F001/evidence/002-product.diff:
- A "This and following" split now takes a series' content as one unit: content mode, notes and checklist template items.
- It takes the draft's unit when the save changed the mode, the notes (notes mode) or the checklist structure, compared with the stored row. Otherwise it copies the old piece's unit.
- Before, notes always came from the draft, even when mode and items came from the old piece. That lost the series' notes after a title-only edit of a checklist occurrence of a Notes series.
- Consequence S-F1-2: a title-only series edit of an occurrence whose notes were changed earlier with "This occurrence" now keeps the series' notes for later occurrences.

Find every documentation sentence that states the split's content, template or notes rule, and propose the minimal exact edits. Likely places:
- `docs/DATA_MODEL.md` "Series template" (around line 83) and the split row (around line 63);
- the relevant D-5x decision in `docs/DECISIONS.md`;
- the `docs/V1_SPEC.md` AC on recurrence plus checklists;
- `docs/DESIGN.md`, only if it states the rule.

Do not touch the task records. Report the exact old and new text for each edit, and list the places you checked that need no change.
