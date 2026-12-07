Assignment: D020, dayflow-docs-updater, W-docs, new, verify phase, DRAFT mode.

Goal and done condition: Inspect the implemented behaviour and the current docs. Return an exact proposed patch in your report: the old_text → new_text replacements or new sections per file. Do not edit the working tree. Describe only behaviour present in the code. Device acceptance is still pending, so do not claim device verification. Use a placeholder line such as "Device verification: see task audit" where the docs normally state it.

State: branch feat/2026-12-06-navigation-task-checklists, base 5292be1. Snapshot FROZEN (evidence/001-verify-manifest.json in the task dir docs/tasks/2026-12-06-navigation-task-checklists).

Decisions: owner U-1..U-4 and coordinator C-1..C-5 are in decisions.md. Mark C-1 (grandfathered v5 mismatches), C-4 (the reminder shifts with a deadline-changing move) and the P-33 layout defaults as pending owner review. TalkBack stays deferred by the owner.

Read:
- Plan section 15 "Documentation updates" in plans/003-final.md, plus the plan 002 sections it references (D-49..D-58, P-32, P-33, DESIGN items, V1_SPEC AC-78..AC-109 with supersession markers, and the exact upgrade-note text).
- Section 12 for the AC wording.
- The changed-file list: evidence/001-verify-files.txt.
- The source needed to confirm names and strings: commonMain app/dayflow/planner/PlannerText.kt, ProfileMenu.kt, BottomBar.kt, ChecklistEditorSection.kt, DeadlineConflictDialog.kt, task/DeadlineRule.kt, task/TaskChecklist.kt, data/DayflowDatabase.kt and the TaskChecklistEntities.kt migration spec.
- Docs: docs/DECISIONS.md, DESIGN.md, V1_SPEC.md, PRODUCT_SPEC.md, DATA_MODEL.md, ARCHITECTURE.md, ROADMAP.md, README.md, AGENTS.md and the CLAUDE.md scope paragraph.

Ownership: READ ONLY in this phase.

Dependencies: a check runner and a code reviewer run in parallel. The patch is applied after the wave joins and may be adjusted by review findings.

Checks: NO COMMANDS.

Return: per file, the exact replacements (keep each old_text unique and short), the facts you confirmed in code, the items you could not confirm, and any doc contradiction you found that the plan did not anticipate.
