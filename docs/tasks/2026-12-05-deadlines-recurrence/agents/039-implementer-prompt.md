Assignment: D039, dayflow-implementer, W-impl, resume, REPAIR round 1 (prompt 002): V-1
Goal and done condition: Fix review 006 finding 1 (agents/038-reviewer-result.md) as decided in decisions.md "Prompt 002: review 006 dispositions" V-1.
- Adoption (split and restart) also relinks unfinished rows dated after their own series' last date (the stray rows a reopen leaves), using the same bounds as completed rows: at or after P, after the anchor, on the new grid, within its bounds, and not colliding. They keep their id and edits.
- Off-grid stray rows stay put. The reviewer's suggested SQL filter is `tasks.completed_at IS NOT NULL OR (task_series.until_date IS NOT NULL AND tasks.occurrence_date > task_series.until_date)` in `findCompletedInChainFrom`; rename it if the name becomes misleading.
- Reviewer scenarios that must end with no duplicate:
  - A: daily from Dec 5; complete Dec 8; Dec 6 and following to weekly; reopen Dec 8; Dec 6 and following back to daily.
  - B: daily; complete Dec 12; stop at Dec 10; reopen Dec 12; set daily again on the Dec 10 row.
- Keep the I-1 KDoc accurate.
Ownership: data/**, task/**, planner/EditorScope.kt (unchanged otherwise). No schema change. Do not edit tests; the test writer (D041) is writing the scenario A and B tests at the same time, and implementer D040 is editing WeeklyPlannerScreen.kt.
Checks: focused only, from apps/mobile: `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*' --console=plain`. If a compile error comes from a file you do not own, report it.
Return: files changed, behaviour, focused command, exit code, counts, and anything the test writer must know.
