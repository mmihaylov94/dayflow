Assignment: D025, dayflow-test-writer, W-test, resume, repair round 3 regressions (authorized by the owner) — WRITE ONLY, run nothing yet
Goal and done condition: Add host regressions to TaskSeriesChainTest for decisions.md R-12, using the scenarios in agents/023-reviewer-result.md N4:
- (a) daily from 5 Dec, stop at 10 Dec, set Daily again on 10 Dec with due date 8 Dec (R-11 scenario); then on the old 9 Dec occurrence: a stop with "This and following" leaves nothing unfinished after 9 Dec except the R-6 moved row's own date handling as implemented, and a rename with "This and following" leaves exactly one row per date from 9 Dec onward; each followed by further prepares.
- (b) daily; move 10 Dec to 8 Dec with "This and following"; then rename that moved row with "This and following" → 9 Dec has exactly one row and each later date exactly one row; further prepares add only new dates.
- Optionally assert the re-enabled series' start_date equals the occurrence's chain position.
Interfaces unchanged (TaskOperations, SeriesRow with startDate). Names ≤ ~80 chars. R-13 (screen) has no host seam; say so.
State: implementer D024 is changing product files in parallel; do not run Gradle until resumed.
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/**.
Return: tests added and assumptions to reconcile.
