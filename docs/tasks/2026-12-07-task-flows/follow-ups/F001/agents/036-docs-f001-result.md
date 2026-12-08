F001 documentation is applied to the five docs you named. Nothing is committed or staged, and every OLD string matched. I did not run any checks.

**`C:/Users/mmiha/Programming/dayflow-task-flows/docs/DECISIONS.md`**
- **D-62:** the "fixed English formats" sentence now points to D-69. The "Mixed formats are P-34" note is removed.
- **D-69 (new, after D-68):** locale task dates, covering `TaskDateFormat` and `LocalTaskDateFormat`. It records that dates are formatted in GMT and that the unchanged items stay unchanged. Status is host-tested; device checks and screenshots are marked "Not yet run".
- **D-65:** now describes the Repeat, schedule and weekday pills (equal-width, filled primary, no check icon, wrapping rule, radio and toggle semantics).
- **D-66:** now covers `checklist_pending` drafts. It says an unknown checklist is never stored as empty. It also says the rows and the content-mode choice are disabled, Save is held and Retry reloads.
- **D-67:** now has a "Reminders (F001)" sentence. An explicit reminder is kept as entered, and an inherited one moves with the row. It names `splitReminder` and `startReminder`.
- **P-34:**
  - (1), (20), (21) and (23) are marked "Withdrawn" and point to D-69, D-67, D-66 and D-65.
  - (26) is new: date-text differences from the prototype (no seconds, padded 24-hour times, no "ч." suffix, ICU spacing, the deadline-outside-week message shape).
  - (27) is new: on create, add repeat and restart, a dated reminder moves with its deadline even when picked.
  - (24) and (25) are untouched.
- **P-35:** adds the `checklist_pending` column and changes the 7.json hash.

**`C:/Users/mmiha/Programming/dayflow-task-flows/docs/V1_SPEC.md`**
- **Section header and status line:** now "AC-TF1 to AC-TF43" and "D-59 to D-69", with a note that F001 is host-tested only. The Release boundary paragraph says AC-TF1 to AC-TF43.
- **Existing rows:** AC-TF3, TF17, TF23, TF27 and TF34 are amended with chip-to-pill wording and cross-references. AC-TF30 now says an inherited reminder moves with the row and an explicit one is kept.
- **New rows:** AC-TF39 (pending draft), AC-TF40 (locale dates, with the en-US, en-GB and bg-BG examples), AC-TF41 (pills), AC-TF42 (explicit and inherited reminders) and AC-TF43 (add-repeat reminder window).

**`C:/Users/mmiha/Programming/dayflow-task-flows/docs/DATA_MODEL.md`**
- **`editor_draft` row:** adds `checklist_pending` and the load rules.
- **Series-start section:** the k relocation bullet and the Splits bullet now describe `startReminder` and `splitReminder`.
- **Hash:** the v7 identity hash line is changed.

**`C:/Users/mmiha/Programming/dayflow-task-flows/docs/ARCHITECTURE.md`**
- **New bullets:** "Task dates (D-69)" and "Repeat pills (D-65)".
- **Editor draft bullet:** extended with `checklistPending`, `isChecklistUnknown`, `subtasksFromDraft` and the shared reminder functions.
- **Layout line:** adds `TaskDateFormat.android`.

**`C:/Users/mmiha/Programming/dayflow-task-flows/docs/DESIGN.md`**
- **Status lines:** the D-59 to D-68 ranges become D-69.
- **F001 sentence:** one added to the implementation status, saying it is host-tested only.
- **Verification item 9:** adds bg-BG and the Mon/Wed/Fri pills.

**Open points**
- **7.json hash:** the full value `91c3c18ef7812ce81128d6f24ad0c9dc` comes from the `identityHash` line in the a1 worktree's `7.json` (`dayflow-task-flows-a1`), not from this worktree. It will change if the schema is regenerated before merge, so check it against the merged file.
- **Stale ranges outside my assignment:** these still say "D-59 to D-68", and some say "25 items" or "AC-TF1–38" for P-34 or the AC range. I left them alone: `README.md` (line 5), `AGENTS.md` (line 11), `CLAUDE.md` (line 5), `docs/ROADMAP.md` (lines 8 and 16), and `docs/tasks/2026-12-07-task-flows/outcomes/001.md`. `docs/DATA_MODEL.md` line 3 correctly keeps "D-66 to D-68", since D-69 is not a data decision.
- **Unconfirmed from the code:**
  - AC-TF42's "next generated occurrence takes the same offset" follows D-68. The F001 reports I read show no test for it by name.
  - AC-TF40's bg-BG and en-US strings come from the implementer's report of the Robolectric host tests. I did not re-read those tests.
- **Coordinator's P-34 item numbers:** the file already had items (1) to (25), so (23) existed. The new items are (26) and (27).
