Assignment: D004, dayflow-planner, W-planner, resume, plan (critique corrections)

Goal and done condition: Return plan revision 003 as a compact, exact amendment to plan 002: for each affected section (§3, §4, §5, §6, §7, §9), the replacement text or added bullets, so that "plan 002 + revision 003" is unambiguous. Do not repeat unchanged sections. Done when every accepted disposition below is reflected and AC numbering stays consistent.

State: branch feat/2026-12-06-lists-checklists, no product code yet. Implementer A (data layer) starts in parallel from plan 002 + these dispositions; do not change anything in §4's settled interface other than what is listed.

Delta: the critic's findings and the coordinator's dispositions are in docs/tasks/2026-12-06-lists-checklists/reviews/001-plan.md (read it; exact findings in agents/003-critic-result.md). All ten were accepted:
1. Test writer fixes the hard-coded "current + 1" downgrade sentinel (TaskMigrationV3Test:411-412) to 6 / DATABASE_VERSION + 1 and asserts the downgrade failure.
2. "Schedule as task" on every unlinked List-kind item, checked or not.
3. WeekChooserSheet takes week, isBusy, title, button text.
4. On AlreadyScheduled the ListsViewModel closes the flow and calls planner.openTaskInPlace.
5. setTripItemSkipped(true) on a bought row clears bought_at (skip wins) [AD]; buying a skipped row still fails a precondition.
6. AC-60: "except AC-62 and AC-64".
7. B owns MainActivity.kt (App(...) call, reads (application as DayflowApplication).listRepository); A owns DayflowApplication.kt and the storage factory. J3 is the first green full build.
8. Add ListOperationsParityTest (androidHostTest): fake vs repository for duplicate scheduling, trip lock, skip-clears-bought, import dedupe.
9. Drop the editTask sweep; keep only the deleteTask detach UPDATE; test tolerant reads with a seeded dangling link.
10. ListsViewModel.reset() clears transient dialogs/sheets; App calls it when the destination leaves Lists.

Ownership: READ ONLY. Checks: NO COMMANDS.
Return: outcome; the revision 003 amendment text; any inconsistency you find between the dispositions and plan 002.
