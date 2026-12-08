# Docs updater resume (D015, W-docs, APPLY mode)

Apply your draft [agents/011-docs-draft-result.md](011-docs-draft-result.md) to the listed files (README.md, AGENTS.md,
CLAUDE.md, docs/V1_SPEC.md, docs/DECISIONS.md, docs/DESIGN.md, docs/DATA_MODEL.md, docs/ARCHITECTURE.md,
docs/ROADMAP.md). Edit only those documentation files. Coordinator corrections to apply with it:

1. Your open points are confirmed: `TaskMigrationV9Test.kt` exists; the earlier migration tests use 10 as the
   newer-version stamp; `9.json` identity hash `2349f6d8d649e8f7389039ee28f276d4`.
2. Repair round 1 changed behaviour ([agents/013-implementer-repair-result.md](013-implementer-repair-result.md)):
   - While a horizontal drag is claimed, the arrow in the drag direction is tinted (Weekly header chevrons — also for a
     panel drag — week picker month arrows, date calendar month arrows when enabled, compact chooser arrows), cleared
     on release or cancel. Mention it in D-70/D-71 and the DESIGN swipe row (the prototype's direction cue).
   - Trash and Undo buttons take touch-mode focus only while focus is being moved to them, so IME Next on the trailing
     field never lands on them; they remain ordinary buttons for keyboard, D-pad and TalkBack. Replace P-34 (34)'s
     second half accordingly (no "focusable in touch mode, so they join Tab and D-pad traversal").
   - Announcements are cleared for one frame before being set again so repeats are spoken; the Undo bar itself is not a
     separate live region. Adjust "announced politely" wording where it describes the bar.
3. Verification wording: do not enumerate "API 26 and the locale device checks are not claimed" (the coordinator is
   running them now). Say "verification is recorded in the task audit `docs/tasks/2026-12-08-planner-shortcuts/`;
   spoken TalkBack is outstanding" instead, everywhere your draft used the longer phrase (V1_SPEC status, DESIGN item 10,
   README, CLAUDE.md, DECISIONS P-34 if present).
4. Keep README's historical `MondayFirstDatePickerAcceptanceTest` mentions as your draft proposed.

Return the list of files changed and any draft edit you could not apply exactly (with the reason).
