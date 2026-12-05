Assignment: D041, dayflow-test-writer, W-test, resume, REPAIR TESTS round 1 (prompt 002): V-1 and V-3. Write now; run later
Goal and done condition: Write the tests for decisions.md "Prompt 002: review 006 dispositions" V-1, and apply V-3.
- V-1: host tests for the reviewer's scenario A (daily from Dec 5; complete Dec 8; Dec 6 and following to weekly; reopen Dec 8; Dec 6 and following back to daily) and scenario B (daily; complete Dec 12; stop at Dec 10; reopen Dec 12; set daily again on the Dec 10 row). Assert:
  - exactly one row per date, from the first relevant date through Dec 20;
  - the reopened row keeps its id and edits (make an individual title edit before reopening) and is unfinished;
  - no growth after repeated prepares and a reopen;
  - your chain checker passes.
  - Also add an off-grid stray unfinished row case: it stays in its old series and the new piece does not generate on its date.
- V-3: remove the debug `println` calls from RecurrenceReviewRegressionTest, folding useful values into assertion messages.
State: implementer D039 is changing adoption in data/** now (unfinished rows dated after their own series' last date are also adopted under the same bounds). D040 is editing WeeklyPlannerScreen.kt.
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/**.
Checks: NONE now; you will be resumed to run the full route after the join.
Return: tests added or changed, and any assumptions.
