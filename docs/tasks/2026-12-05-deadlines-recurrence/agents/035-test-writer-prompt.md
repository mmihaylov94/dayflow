Assignment: D035, dayflow-test-writer, W-test, resume, WRITE TESTS against the settled contract (prompt 002)
Goal and done condition: Write the tests in plan 003 "Tests per item" (agents/030-planner-result.md), as amended by decisions.md "Prompt 002: plan 003 critique dispositions" K-1..K-7. Done when the tests are written. You run nothing now; you will be resumed to run checks after the implementers join.
Specifics:
- K-1: in RecurrenceReviewRegressionTest line 119, replace whole-`Occurrence` equality with the rule-bearing fields: rule, seriesId, seriesUntil (Dec 10 must stay), occurrence date and anchor (if exposed). Keep the owner's `initialRepeat` assertion and the id, completedAt, title, notes and due-date checks. `chainContinues` is derived and expected to flip.
- K-3: a chain checker in RecurrenceTestSupport keyed by chain position max(occurrence_date, series start_date). It asserts no two unfinished rows of one chain at one position and that no position after a piece's high-water mark lies in two active pieces' ranges (restated I-1). Call it after operations in TaskSeriesChainTest and the new tests.
- K-2: re-enable with today at least P + 14 days. The missed occurrences of the cut piece remain, one per date.
- Item 1 extras:
  - a piece starting exactly at P is ended;
  - split, stop and delete-following each work when an earlier piece still runs past the row;
  - completed rows on the new grid at or after P are adopted, and off-grid ones are kept;
  - `chainActiveAfter` is true for the stray Dec 8 row and false after re-enable;
  - `saveScopeChoice` returns FOLLOWING_ONLY for that re-enable (EditorScopeTest);
  - the ViewModel shows the prompt (fake: `Occurrence.chainActiveAfter` defaults to false).
- Item 2 extras: R-9 still holds at or after P, and nothing is generated between the anchor and P.
- Item 3:
  - Row tests: 4 due collapsed gives 3 items plus `DueTodayToggle(4, false)`; expanded gives 4 items plus `DueTodayToggle(4, true)`; 3 due gives no toggle; key "due-toggle" in both states.
  - ViewModel tests: expanded, then complete one, gives count 3, no toggle and the flag reset; the flag survives the editor; a date change resets it.
  - Update existing tests that reference ShowAllDue.
- Item 4: `showsDueLabel` for TaskItem, DueItem in Overdue and DueItem in Due today.
- Item 5: a Robolectric host test of the androidMain `Locale -> Locale` function (implementer D034 reports its name; until then target `internal fun mondayFirstLocale(base: Locale): Locale` in package app.dayflow.planner and adjust after). It keeps language, country and script, adds `fw=mon`, and falls back on an ill-formed legacy locale. Also confirm that `WeekFields.of(result).firstDayOfWeek == MONDAY` for en-US and en-GB on the host JVM (note that this is not proof for Android).
State: implementers D033 (data/**, task/**, planner/EditorScope.kt) and D034 (UX planner files, androidMain planner) are writing in parallel. Write against the settled interfaces in their briefs (agents/033-implementer-prompt.md, agents/034-implementer-prompt.md).
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/**.
Checks: NONE while files change.
Return: the files and tests added or changed, assumptions about interfaces still unconfirmed, and the cases you could not express.
