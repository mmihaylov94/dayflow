Assignment: D002, dayflow-planner, W-planner, resume, plan (finalize)

Goal and done condition: Finalize your draft (plans/001-draft.md) as revision 002 with the answers below. Return revision 002 as a self-contained delta document: a short header stating it amends 001-draft, then the full replacement text of every section you change (by section number), and "unchanged" for the rest. Do not repeat unchanged sections. Done when every answer and decision below is reflected, all references to the removed legacy-trip flow are gone (sections 3, 6, 7, 10, 11, 12, 13, 14, 15, 16), section 11 records the answers instead of open questions, and the acceptance criteria are renumbered or marked removed consistently.

State: branch feat/2026-12-06-navigation-task-checklists, base 5292be1, snapshot WRITING (no code yet).

Decisions (binding, see docs/tasks/2026-12-06-navigation-task-checklists/decisions.md and clarifications.md):
- U-1 (owner): draft Q1 = A (complete ticks outstanding items flagged `checked_by_completion`; reopen unticks only flagged items).
- U-2 (owner): draft Q2 = A (both modes kept in the draft; Save confirms removal; one mode stored).
- U-3 (owner): draft Q4 = A (one bulk-move conflict dialog).
- U-4 (owner) + C-2 (coordinator interpretation): "The app is not live yet, so there shouldn't be any" in-progress trips. Build no legacy-trip card, view, discard or "Continue in a task" flow; remove `createTask(..., legacyTrip)`, `LegacyTripNotFound`, `discardLegacyTrip`, `ListDetail.legacyTrip`, `ListSummary.hasLegacyTrip`, `LegacyTripCard.kt` and AC-87. Keep the v5 `checklist_trips`/`checklist_trip_items` tables and rows unchanged in v6 (no entity/DAO use beyond what Room needs to keep the tables in the schema), assert their preservation in the migration test, and document in DATA_MODEL that retained trip rows are not shown and that conversion would be a later forward change. Remove trip operations, TripScreen and the trip lock as you planned.
- C-1 (coordinator): draft Q3 = A (grandfather existing mismatches), as written in your section 9.
- The "reference app" gap stays: your navigation placement defaults are accepted as agent defaults pending owner review (P-33).

Also tighten, without expanding scope:
- Confirm whether Room 2.8.5 AutoMigration specs can keep tables that no entity maps (the retained trip tables still need entities if they stay in the schema); state the choice.
- In section 13 state explicitly which existing tests are deleted vs rewritten vs kept, so the test writer's ownership is unambiguous.

Read: your own draft; decisions.md; clarifications.md. Re-read code only where the delta needs confirmation.
Ownership: READ ONLY. Checks: NO COMMANDS. Dependencies: none; you are the only active worker.
Return: outcome; revision 002 delta document (I will save it as plans/002-final.md); any remaining gaps.
