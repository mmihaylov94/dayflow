Assignment: D001, dayflow-planner, W-planner, new, plan (draft)

Goal and done condition: Draft a complete, testable plan for the owner's Lists feature request in `docs/tasks/2026-12-06-lists-checklists/prompts/001.md` (read it in full; it is binding). The plan is done when it states goal, exclusions, acceptance criteria (numbered, testable, including both emulator end-to-end examples verbatim), data model and schema v5 migration, repository/operations contract, ViewModel/UI states and navigation, code map with file ownership split for at most two implementers plus one test writer, documentation updates, verification route (host tests, Room schema export, emulator acceptance), risks, and a compact batch of material clarification questions only where the owner's answer would change scope, data or UX. Mark every UX choice not dictated by the prompt or design guide as an agent default pending owner review.

State: branch feat/2026-12-06-lists-checklists, base origin/main 2885467 (PR #19 merged). Working tree clean apart from the new task record. Snapshot WRITING (no code changes yet).

Decisions (binding):
- Owner-approved pre-trial scope change: Lists (persistent lists and reusable checklists) join the trial-readiness milestone. Weekly planner stays the home screen (D-01). Offline only, no networking/accounts. Excluded: sharing, prices, budgeting, pantry inventory, automatic shopping schedules.
- List items are independent of Inbox and the planner; only an explicit "Schedule as task" creates a task or changes planner counts.
- Linked item ↔ task: schedule once; scheduling again opens the existing task; completion/reopen reflected on the item; define deletion behavior for both sides with protection from accidental deletion.
- Checklist trip ("Start shopping trip"; neutral wording for non-grocery checklists): preparation (usual items preselected, quick exclude, one-off extras) → shopping (only chosen items, check off) → finish restores the reusable list; skip ≠ bought; trip persists across process death/reboot and is resumable.
- Import: explicitly select existing tasks and copy their titles into a list; originals (deadlines, recurrence, reminders, completion history) untouched; retiring old tasks is a separate user choice.
- Architecture rules in AGENTS.md (repository boundary, no android.* in shared code, stable IDs, no destructive migration, no enum ordinals). Room 2.8.5; current schema v4 (`composeApp/schemas/.../4.json`, P-29). Prefer generated AutoMigration(4, 5) if sufficient.
- UI follows docs/DESIGN.md (I2 Damson header, Iris surfaces, shared Back+title frame of Inbox/Review/History, shortcut row S-05/P-26). Prioritize quick selection and one-handed checking.

Read: prompts/001.md; AGENTS.md; docs/ROADMAP.md, DECISIONS.md (D-01, D-26, D-37–D-41, P-23–P-29), DATA_MODEL.md, ARCHITECTURE.md, V1_SPEC.md (acceptance criteria and trial-readiness sections), PRODUCT_SPEC.md, DESIGN.md (Weekly planner, Inbox/Review/History, Interaction, Adaptation). Code under apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/ (data/, planner/ — especially App.kt, WeeklyPlannerViewModel.kt, PlannerUiState.kt, InboxScreen.kt, WeeklyPlannerScreen.kt, TaskOperations.kt, TaskRepository.kt, TaskDao.kt, DayflowDatabase.kt) and androidHostTest migration tests (TaskMigrationV4Test.kt) for patterns. Skim docs/tasks/2026-12-06-trial-readiness/plans/ only if you need a precedent for plan shape.

Ownership: READ ONLY. Do not edit files.
Dependencies: none; you are the only active worker.
Checks: NO COMMANDS.
Return: outcome; the full plan text (I will save it as plans/001-draft.md); numbered clarification questions with 2–4 concrete options each and your recommended option; open risks/gaps.
