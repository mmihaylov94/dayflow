All edits are applied in `C:/Users/mmiha/Programming/dayflow-task-flows`. I touched only the documentation files you listed, staged and committed nothing, and did not touch code, the prototype HTML or the task audit. No OLD string failed to match.

## Edited files and differences from the draft

- **`docs/DESIGN.md`**
  - Owner prose unchanged. Added the Q1–Q4 note (Q4 verbatim), the status paragraph and 13 baseline "Superseded" marks, plus verification item 9.
  - The status says F1 and F2 were fixed in repair round 1 and the on-screen checks are in the audit. "Not yet run:" lists the 360 dp / 200% header recheck, API 26 and 32, en-GB on a device, the final device pass and TalkBack.
- **`docs/V1_SPEC.md`**
  - Superseded marks on the old ACs and the new "Task flows part" (AC-TF1 to AC-TF38). The old AC-TF37 stays; the repo-wide no-`INTERNET` check is AC-TF38.
  - AC-TF17 now covers the Week button, first weekday chip, Pick date and Reminder button, with no open-defect caveat.
  - AC-TF20 now describes the compact rows. AC-TF3 mentions the zero-width break. AC-TF30b is added.
  - The status paragraph is limited to recorded checks, with "Not yet run:" for the rest.
- **`docs/DECISIONS.md`**
  - D-59 to D-68, supersession marks on D-49, D-50, D-52, P-28 and P-33, P-34 with items 1–22, and P-35 (v7 migration, hash `cb7f832b266f6dc6d5ce32689c7187e6`).
  - D-67 and D-65 carry your split rule and focus wording. D-64 keeps the deadline-clear note and cross-references D-67.
- **`docs/DATA_MODEL.md`**
  - Schema v7 columns and tables, the series-start section, the editor-draft section, the category order, the 6→7 migration (cites P-35) and the hash.
  - The Splits bullet now has `splitPlacement` and the two cases: row kept in a week different from D's, and week change or no slot left.
- **`docs/ARCHITECTURE.md`**
  - Signatures, `DayflowStorage` with drafts, the v7 migration, navigation and Profile, inline subtasks, `App` slots and `stopEffect`, plus new Week ranges and Editor draft bullets and the layout lines.
  - The Week ranges bullet mentions the zero-width display break.
- **`README.md`** carries the status sentence, the prototype row and v7. It also updates the "Using the planner" text and the device test class list. **`AGENTS.md`, `CLAUDE.md`, `docs/ROADMAP.md`** and **`docs/PRODUCT_SPEC.md`** line 26 are updated as drafted. All verification wording is limited to host tests, the device classes on emulator-5554 (Android 16) and device walk 1. The ROADMAP edit needed one follow-up fix for a missing period.

## Unresolved

- **Re-read needed before editing.** Edits failed with "file not read yet" until I re-read each file. All of them then applied cleanly.
- **Repair-round detail not checked.** I did not read `decisions/004` and `005`, so the repair-round text rests on your summary. D-67 only names them as "refined by decisions 004 and 005". Check that the D-67 split wording matches the code, and that the `splitPlacement` file path is right.
- **Table cell separators.** AC-87 keeps its `\|` as in the original; the other table edits use plain pipes.
- **Details line wording.** The AC-TF28 details line "Weekly · Mon, Wed, Fri · This occurrence: Mon" is as in the plan. P-34 item 19 describes how the repeat line changes for Once per week rows, so reconcile if AC-TF28's wording differs in code.
- **Counts left out.** I put no host-test or device-test counts in the docs, as before.
- **Final device pass.** The "Not yet run" lines in DESIGN, V1_SPEC, README, ROADMAP, CLAUDE.md, DECISIONS (D-62, P-35) and DATA_MODEL are the ones to update after the pass. A search for "Not yet run" finds them.
