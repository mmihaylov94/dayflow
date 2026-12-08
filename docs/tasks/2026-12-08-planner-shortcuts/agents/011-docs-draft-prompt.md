# Documentation drafter brief (D011, W-docs, new) — DRAFT mode, read-only

Task docs/tasks/2026-12-08-planner-shortcuts, repository root c:\Users\mmiha\Programming\Dayflow. Writes are
frozen at fingerprint c5dc27a612492551d0328ecec98d9ac53480219d5a74354e40a47d6057b666a6. Remain read-only and return an exact proposed patch (unified-diff style or exact
old/new text blocks per file) — do not edit files.

Behaviour to document is what the code now does: final plan [plan/002-final.md](../plan/002-final.md) →
[agents/004-planner-revise-result.md](004-planner-revise-result.md), as implemented per
[agents/008-implementer-result.md](008-implementer-result.md), with user answers [questions/001.md](../questions/001.md).
Verify claims against the code; do not describe planned-but-absent behaviour.

Documents (keep changes concise, consistent with existing style and numbering):
- docs/V1_SPEC.md: AC-TF45..AC-TF61 (and any status/range lines that enumerate AC-TF ranges).
- docs/DECISIONS.md: D-70..D-73 as proposed in the plan (owner-approved via the approved prototype and this request),
  and P-34 implementation-default notes (delete dialog body-vs-title per Q2; platform slop vs prototype 9 px; Undo bar
  position; week picker keeps Latin digits; edge zone uses max(18 dp, system gesture inset); blank non-trailing rows
  also get a trash button).
- docs/DESIGN.md: swipe row / feedback table, "Current design reference" incl. the Dayflow date calendar.
- docs/DATA_MODEL.md: schema v9, `editor_draft_removed_items`.
- docs/ARCHITECTURE.md only if a module/component boundary statement changes (gestures file, calendar).
- docs/ROADMAP.md if v1.1 parts enumerate the task flows (decide with reason).
- README.md: device-test list (`MondayFirstDatePickerAcceptanceTest` was replaced by `DateCalendarAcceptanceTest`;
  new `PlannerShortcutsAcceptanceTest`), schema mentions.
- AGENTS.md and CLAUDE.md: schema version mentions and the one-paragraph status in CLAUDE.md (shared guidance lives in
  AGENTS.md); keep them consistent. Device evidence and verification will be recorded in the task audit; do not claim
  spoken TalkBack, API 26 or locale device checks as done.
- docs/PRODUCT_SPEC.md only if it enumerates these interactions.

Return: per-file exact patch, and a list of files you decided not to change with a one-line reason each.
