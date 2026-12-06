Assignment: D007, dayflow-test-writer, W-test, resume, PREPARE in source tree
Goal and done condition: (1) Move your prepared pure tests from .dayflow/prepared-tests/ into apps/mobile/composeApp/src/commonTest/** and adapt them to the actual J1 signatures in agents/004-implementer-result.md and the decisions below (merge ordering cases into TaskOrderingTest if cleaner). (2) Write the Robolectric repository and migration tests from your design list items 1-15 (agents/005-test-writer-result.md) in androidHostTest/** against the settled interface. Done when the files are written; do not run them.
State: J1 joined. Branch feat/2026-12-05-deadlines-recurrence, uncommitted changes. The implementer (D006) is now WRITING schema v2, the repository, TaskOrdering and formatDueLabel in commonMain/androidMain — inspect those only as moving references, not a stable snapshot.
Delta since your last assignment (decisions.md C-4..C-9, answering your ambiguities):
- C-4: completed past-due shows plain "Due Fri 4 Dec"; ordinary spaces around U+00B7; year suffix " yyyy" when the due year differs from today's. Signature formatDueLabel(due: LocalDate, today: LocalDate, completed: Boolean): String (planner/WeekLabels.kt) — implementer is writing it now.
- C-5: completed tasks order by createdAt, id regardless of due date.
- C-6: repeat change wins (FOLLOWING_ONLY); comparison uses normalized (trimmed) values, so whitespace-only edits do not prompt.
- C-7: repeatsAfter is true only when the next grid date after occurrenceDate is <= seriesUntil (or seriesUntil null). An earlier occurrence of a split old series reports false.
- C-8: preconditions first. C-9: through <= generated_through writes nothing.
- "This and following" with no series-wide change just updates the row (week-only saves; nothing changed -> TaskUnchanged).
- Migration may be AutoMigration or hand-written; the v1-fixture test is mandatory and must not assume which.
Ownership: apps/mobile/composeApp/src/commonTest/** (incl. FakeTaskOperations, TestClock), androidHostTest/**, androidDeviceTest/**. No product code, Gradle or schema files. ViewModel tests and device-harness string updates wait for the implementer's next slice (do not write them yet unless they depend only on settled J1 types).
Dependencies: parallel implementer D006. Join J2a = both reports.
Checks: NO COMMANDS (no Gradle) — sources are moving.
Return: outcome, files written with case counts, assumptions about not-yet-written product code, product questions/defects suspected, next action.
