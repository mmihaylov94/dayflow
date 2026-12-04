# Brief to dayflow-docs-updater — 2026-12-03T21:20Z

Update Dayflow's documentation to match the verified change for task
docs/tasks/2026-12-03-weekly-planner-ui-refinements. Documentation only: no code, tests or audit records.

## Read first

- AGENTS.md (documentation rules), CLAUDE.md, README.md.
- Task record: prompts/001.md (the request; it asks to "update specs and decisions, explicitly superseding
  the general-Add-with-no-category behaviour"), plans/002-final.md as amended by plans/003-revised.md,
  decisions.md (U-01..U-06 user decisions; A-01..A-17 agent choices, with A-13 superseding A-04 and A-15
  revising PC-11's header placement; PC and CR dispositions), verification.md V-02..V-05 (what was
  actually verified and what was not).
- The current product code under apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ as the
  source of truth for behaviour.

## Update

1. docs/DECISIONS.md
   - New D-27 superseding D-24: category-first creation. The plus-only "Add task" button opens a sheet of
     the six categories; choosing one opens the editor with that category in the viewed week; dismissing
     creates nothing; each category header keeps its own add button. No editor without a category. Mark
     D-24 as superseded by D-27 (keep its row; do not delete history).
   - New D-28 for the weekly list: all six category headers always shown (P-02 becomes confirmed — move or
     mark it accordingly) with completed/total counts from stored data; empty categories start collapsed,
     populated ones expanded, and untouched categories follow that rule live as contents change (U-06);
     manual expand/collapse choices kept per week for the session only (not persisted, reset on a fresh
     launch; no schema change); a save into the viewed week and the "Saved to…" Show action expand the
     destination by clearing its recorded choice and scroll the task fully into view (scroll only, no
     highlight, no screen-reader focus move: U-04); a manual toggle cancels a pending reveal.
   - Validation feedback: a failed save focuses the first invalid field (title, category, notes order) and
     brings it into view, keeping content (D-29 or within D-28 if you judge it fits better; keep IDs
     sequential).
   - Fix D-15's stale sentence ("Showing all six category headings (P-02) stays proposed…").
   - Proposed entries for agent choices the user may revisit: P-11 for A-01 (expansion state in the
     ViewModel for its lifetime, rather than saved state) and P-12 for A-07 (icons as shared ImageVectors from
     Material Icons path data, Apache-2.0, no new dependency; note the copied path data per CR-9). Optionally
     P-13 for A-15 (week header order: arrows, range, relative label) if you think it belongs in DECISIONS.
2. docs/V1_SPEC.md: replace general-Add-without-category behaviour; describe the chooser sheet, header add
   buttons, editor field order (title, category dropdown, notes, week with "Change" → previous/next week
   arrows), collapsible headers with counts, reveal after save/Show, validation focus, and week navigation
   (icon arrows with accessible labels, "This week", date range that wraps only between the two dates).
   Keep the spec's existing style and acceptance-criteria numbering; supersede, don't silently drop.
3. docs/ARCHITECTURE.md: where it describes the planner UI/state, add the row model (`plannerRows`,
   `PlannerRow`), per-week expansion choices and one-shot reveal/focus requests acknowledged by id, and
   the chooser sheet; keep it short.
4. README.md:118: rewrite the usage paragraph to the new controls (arrows with "This week", "Add task" →
   choose a category, a header's plus, collapsing headers, editor week "Change"). Keep "Deleting tasks is
   not available yet."
5. docs/IMPLEMENTATION_PLAN.md (and CLAUDE.md/AGENTS.md only if a statement there is now false, e.g. the
   CLAUDE.md sentence listing what the planner UI implements): record these refinements as done where that
   plan tracks steps.

Do not claim verification beyond verification.md: focus, scrolling and layout were checked on the emulator;
TalkBack speech was not verified; a category focus request is host-tested only.

## Report

Files changed with a one-line summary each, the new/changed decision IDs, anything you found inconsistent
between docs and code (report it, don't change code), and anything you chose not to change and why.
