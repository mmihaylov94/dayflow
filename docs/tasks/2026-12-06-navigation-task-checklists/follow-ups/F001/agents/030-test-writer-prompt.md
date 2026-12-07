Follow-up F001 on PR #22, same task. Round brief: docs/tasks/2026-12-06-navigation-task-checklists/follow-ups/F001/plan.md. Read its "F1-1" and "Regression tests" sections; they are the spec. Context: follow-ups/F001/context.md.

Changed facts since your last assignment:
- Owner finding F1-1: a recurring task's notes are lost after a title-only "This and following" split.
- Cause, at `TaskRepository.split`, lines 654–672 at `0751d75`: when `contentChanged` (draft vs. stored row) is false, the new piece copies the old series' mode and items, but `newSeries` takes `notes` from the draft. A checklist occurrence of a Notes series therefore gives the piece NOTES mode with null notes.
- Decision S-F1-1: a split takes mode, notes and template items as one unit.
- Decision S-F1-2: see plan R4.

Your assignment (RED):
1. Write R1–R4 and the invariant from the plan as repository tests in `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/`. Use a new class or additions to `TaskChecklistRecurrenceTest`, whichever fits; reuse its harness. For R3, first check which cases already exist in `TaskChecklistRecurrenceTest` or the other recurrence tests. Cite them by name, and add only the missing ones.
2. Do the setup through the public repository API, as a user would: create, `editTask` with "This occurrence", reread the row, then `editTask` with "This and following". Build the title-only draft from the reread row, as the editor does, so only the title differs. Assert:
   - the edited row;
   - every later unfinished occurrence, including regenerated ones (use a window that generates at least two later dates);
   - the new piece's raw series row (mode, notes, series items).
3. Run only the new or changed classes on the unfixed code from `apps/mobile` (`./gradlew :composeApp:testAndroidHostTest --tests '<class>'` or the task the README names). Do not change production code.

Ownership: test files under `androidHostTest/.../data/` only. Do not edit `TaskRepository.kt`. Do not weaken assertions.

Report:
- each test's name and file;
- which tests fail on the unfixed code, with the exact assertion message for each failure (expected RED: R1, R2's notes assertion, R4);
- which pass (expected: R3);
- the exact command and its result line.

Join condition: you are the only writer of these files during this step. W-impl-A starts the fix after your report.
