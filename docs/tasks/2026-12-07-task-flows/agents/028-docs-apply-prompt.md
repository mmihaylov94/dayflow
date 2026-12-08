APPLY mode. Apply your draft (`agents/019-docs-drafter-result.md`) in the main worktree `C:/Users/mmiha/Programming/dayflow-task-flows`, with the corrections below. Edit only the documentation files you listed: DESIGN.md (not the owner's "Current design reference" text), V1_SPEC.md, DECISIONS.md, DATA_MODEL.md, ARCHITECTURE.md, README.md, AGENTS.md, CLAUDE.md, ROADMAP.md and PRODUCT_SPEC.md line 26. Do not touch code, `docs/task-flow-prototype.html` or the task audit. Do not commit. Two implementers are committing code in parallel, so stage nothing.

Corrections from the repair rounds (decisions 004 and 005 in the task's `decisions/`):

1. **Focus defect (D1): fixed.**
   - Remove the "known open defect" caveat from AC-TF17, D-65 and the V1_SPEC status paragraph.
   - AC-TF17 now also covers Due date and Reminder: a refused Save focuses the Week button, the first weekday chip, Pick date or the Reminder button. The controls are focusable in touch mode.

2. **F1 (header wrap): fixed in code.** The display form adds a zero-width break after a same-month dash (U+200B; the plain and spoken forms are unchanged). In the DESIGN status paragraph and inconsistency notes, say F1 and F2 were fixed in repair round 1 and that the on-screen checks are recorded in the audit. Do not claim the 360 dp / 200% recheck: it is pending in the final device pass.

3. **F2: fixed.** Subtask rows are compact borderless inline fields with a leading marker, at least 48 dp, and a filled "Add subtask" trailing row.

4. **Split of a row moved to another week (M1, R1).**
   - In DATA_MODEL ("Series start and undated repeats", Splits bullet) and D-67: when the save keeps the row's week and that week differs from D's week (a row moved earlier, for example by Review), the split anchors at the first slot on or after D. Generation runs from D + 1 as in v6, and the row stays on D, or on F if D is no longer a slot. The row keeps the user's deadline and is not relocated.
   - The earlier-week floor and the k-week relocation apply only when the save changes the week, or when no slot is left in the row's week (Friday → Tue/Thu).
   - One pure function, `splitPlacement` (`task/Recurrence.kt`), places the row for both the repository and the editor's reminder check.
   - Add AC-TF30b (H): a Review-moved Daily or Choose days row renamed or changed with "This and following" loses no unfinished slot after D and never recreates D.

5. **P-34 additions** (renumber as needed):
   - (17) `startEditing` and `showCurrentWeek` are kept as internal test seams.
   - (18) A save that explicitly moves a series to a later week drops unfinished rows after D, including rows the user had moved, and does not regenerate the slots in between (as v6 splits dropped moved rows).
   - (19) The details repeat line names a Once per week series by its occurrence day. A dated series row whose deadline was removed for "This occurrence" reads "Once per week", and an undated series row given a deadline reads "Weekly · {day}".
   - (20) When a split moves the row a week, a reminder picked in the new week also moves forward a week, and the editor refuses it with "within 6 days" (it agrees with storage).
   - (21) While an existing task's checklist is loading, or has failed to load, editor changes are not drafted.
   - (22) The subtask field uses the deprecated `BasicTextField(String)` overload, with a narrow suppression.

6. **Verification wording.** Keep every claim to what is recorded now:
   - host tests;
   - the device acceptance classes on emulator-5554 (Android 16);
   - device walk 1 in en-US.
   - API 26 and 32, en-GB on a device, and the final device pass are still pending. I will update those lines after the pass. Mark them clearly so they are easy to find, for example "Not yet run:".

7. **Drafter's choices:**
   - Keep the deadline-clear note in D-64 with a cross-reference.
   - Add P-35 for the v7 migration, mirroring P-32, with identity hash `cb7f832b266f6dc6d5ce32689c7187e6`.
   - Skip IMPLEMENTATION_PLAN.md.

Then report:
- each edited file, with the edits that differ from the draft;
- any OLD string that did not match, and what you did instead;
- anything you left unresolved.
