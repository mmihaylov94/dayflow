The D021 patch is applied across all ten owned files, and every `old_text` anchor matched on the first try, so none were skipped. I ran no commands and did not re-read the files afterwards.

**Deviations from the draft**
- **AGENTS.md and CLAUDE.md:** I did not add "shopping trips" to the exclusions in either file. This follows your disposition, and the rest of each patch is applied.
- **README "Using the planner":** I edited only the shortcut-row sentence and the schema-version line, and added one sentence on the Notes or Checklist choice and week-bounded deadlines. The older stale text ("This week" button, trash button under the week) is untouched.
- **DECISIONS.md P-12:** `PlannerIcons.kt` has 22 lazy `ImageVector` declarations, so I changed "15" to "22". That count includes icons added before this task.

**Applied per file**
- **docs/DECISIONS.md**
  - The header date.
  - Supersession markers on D-33, D-34, D-36, D-37, D-38, D-42, D-43, D-44, D-48, P-26 and P-31.
  - New rows D-49 to D-58, P-32 and P-33, and the P-12 count.
  - C-1, C-4 and the P-33 defaults are marked pending owner review, and TalkBack is marked deferred.
- **docs/V1_SPEC.md**
  - Inline markers on the intro lines, AC-18 to AC-24, AC-34 to AC-46 and AC-57 to AC-76.
  - The Lists part status, Trips paragraph and kind table, and the Release boundary text.
  - A new section for AC-78 to AC-109 with the verbatim upgrade note. Device results are left as "see the task audit".
- **docs/DATA_MODEL.md**
  - The status line, the `dueDate` and `contentMode` rows, a new "Task checklists (schema v6)" section, the Lists rows and bullets, and Move, Deletion and Validation.
  - Migration policy for v6, including the v6 identity hash and the 5-to-6 bullet with the upgrade note and the grandfathering rule.
  - I deleted the Trip lock and Finish bullets.
- **docs/DESIGN.md, first pass**
  - The status paragraph, week header, task row and editor slot.
  - A new Navigation section and a Checklist mode and deadline conflicts paragraph.
  - The shortcut row became a Bottom bar row.
- **docs/DESIGN.md, second pass**
  - The three trip rows became one Checklist detail row.
  - The Lists UI status paragraph, the trial-readiness status line, the Inbox/Review/History Back wording, the Inbox row, the Lists intro, overview row, New list kinds row, delete-dialog row and import success text.
  - Acceptance items 6 and 7 are updated, and a new item 8 covers navigation and checklists.
- **README.md, AGENTS.md, CLAUDE.md**
  - The README status paragraph, docs table, shortcut-row sentence, editor sentence and schema line.
  - The AGENTS D-58 range and the Lists and second-change scope sentence.
  - The CLAUDE.md scope paragraph.
- **docs/PRODUCT_SPEC.md:** the status paragraph, FR-10, FR-13, FR-18, FR-20 and FR-21, new FR-22 and FR-23, and the scope boundary.
- **docs/ROADMAP.md:** the D-58 range, the v1.1 contents, audit paths, remaining-review list, "four parts" and the schema v6 sentence.
- **docs/ARCHITECTURE.md**
  - The status paragraph, `moveTasks` and `moveTask` rows, and new checklist rows.
  - The create sentence, the `validateTaskDraft` and `TaskCompletionWriter` paragraph, and the Lists section.
  - The AutoMigration list, source layout, two new Screen state bullets, and the trip row deletion.
  - I added a missing comma in the AutoMigration list after the first edit.

**Not changed**
- `DESIGN.md`: the "Week chooser" row and the Interaction table's "Save a recurring task" row. They do not name the conflict dialogs, and I left them as they were.
- `DECISIONS.md` P-30: its "stamp version 6" downgrade sentinel is left as v5-era history. P-32 states the new stamp of 7.
- `docs/WORKFLOW_CONFIG_CONTRACT.md` was not read.
