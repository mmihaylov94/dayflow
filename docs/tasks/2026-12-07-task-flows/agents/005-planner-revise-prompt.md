# Planner resume (D005): plan revision 003 after critique

The independent critique is `agents/004-critic-result.md`; the coordinator's dispositions are `decisions/001-critique-dispositions.md` (all findings accepted, with the directions stated there). Return **plan revision 003** as a delta against revisions 001+002, with exact replacement text, covering:

1. B1 + M1: the corrected series-start rule (generation floor F vs edited-row slot S vs deadline offset base), with dated and undated Daily/Choose-days ACs (future week, current week created Monday and Thursday, Saturday relocation, the user-entered past deadline kept on the edited row).
2. M2: split anchor per rule (Once per week dated keeps v6; Daily/Choose days slot rule; draft week different from D's week) and the existing split tests expected to change, if any.
3. M3 + M4: the draft lifecycle (serialised writes, debounce cancel/join, pre-generated task ID for new-task drafts, return-context columns and fallbacks, draft load before `openTaskRequest`, reminder tap while a draft is open). Update the draft table columns.
4. M5: the revised work split — slice 0 by A including compile-only call-site updates and directly affected test expectations; A slice 1 (storage/domain) in parallel with B1 (navigation, picker, Profile, ranges); then B2 (details, editor, subtasks, draft); owners for `DayflowApplication`/`App` wiring and `isoWeekNumber`; interface freeze points; which checks each slice runs.
5. The minor items as dispositioned (spoken " to ", no default English parameters, Robolectric sdk config, fixed key, P-34 deviations: mixed date formats, "Saved to" with Show, case (c), edited-row past deadline, details meter, picker visuals; DESIGN.md Q4 note; keyboard rules; undated Once per week convention; added verification).
Keep it concise and implementation-ready; this revision is what implementers will receive.
