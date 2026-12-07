The slice A1 gap tests are written and pass, and I found no product defects. They are four new files, and the full suite plus `checkSharedSources` pass in the a1 worktree (`apps/mobile`).

## Check results
| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` (final run) | 0 | 1494 tests, 0 failures, 0 skipped. A1 had 1466. |
| `./gradlew.bat :composeApp:checkSharedSources --rerun` | 0 | BUILD SUCCESSFUL |

New-class counts: `TaskWeekdayAcceptanceTest` 16, `ReminderReconcilerWeekdayTest` 3, `RoomEditorDraftStoreRaceTest` 3, `SeriesStartYearBoundaryTest` 6. All pass.

Failed attempts before the final run:
- Two test files had Windows path-length problems from long test names, which I fixed by shortening the names. The failure is `SQLITE_CANTOPEN`, because Robolectric puts the method name in its data-dir path.
- Three assertions of mine were wrong: unpadded dates, the reconciler's schedule count, and "Friday becomes plain". None of them revealed a product problem, so I fixed them, and none was weakened to make a test pass.
- No A1 test or production file changed.

## New files
All paths are under `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/src/`. Nothing is committed.

- **`androidHostTest/kotlin/app/dayflow/data/TaskWeekdayAcceptanceTest.kt`** (16 tests):
  - **AC-TF28:** undated rows are never due, Overdue or in the Inbox, even after their week has passed. Generated rows each have their own checklist copy and complete independently.
  - **AC-TF28b:** on Thursday, browsing back and preparing from an earlier day, including after a restart, never adds a Monday or Wednesday row.
  - **AC-TF28c:** an unselected-day deadline (due Sun 13) is offset and clamped in later weeks: Mon 14 is due Wed 16, Wed 16 is due Fri 18, Fri 18 is due Sun 20, and every deadline stays in its row's week.
  - **AC-TF29:** a dated Mon/Wed/Fri series across a revisit, a restart and a browse two weeks ahead has exactly three rows a week, with no duplicate `(series_id, occurrence_date)`. An undated Daily series has one row per day.
  - **AC-TF30:**
    - **Title-only split:** the Friday This-and-following change keeps Monday (completed) and Wednesday (unfinished) byte-identical. The old series ends Thursday, the new piece starts Friday, and there is no second Friday.
    - **Stop on Friday:** with Monday completed and Wednesday unfinished, both stay byte-identical, and Friday remains the last occurrence.
  - **AC-TF30a:** a dated Once-per-week split from Fri to Wed re-anchors the grid on Wed 9 (rows due 9, 16, 23), as v6 does.
  - **AC-TF32:** re-enabling on a stopped Wednesday leaves the completed Monday row untouched and in its old series. The new piece starts on Wednesday, with no extra rows.
  - **AC-TF33:** undated Once per week gives one undated row per week. Dated Once per week is due seven days apart. Dated Daily is due on each of its own days, for the current week and for a future week.
  - **AC-TF34:**
    - **Dated reminders:** each row's reminder is the deadline minus one day, including when the deadline falls on an unselected day.
    - **Undated window:** a reminder up to 6 days before or after the row's date is accepted, and 7 days either side is refused with nothing written.
    - **Undated Daily:** the reminder follows each day.
- **`androidHostTest/kotlin/app/dayflow/reminder/ReminderReconcilerWeekdayTest.kt`** (3 tests, AC-TF34): this is in `reminder/`, outside the stated folders, because that is where `ReminderHarness` lives.
  - Undated Mon/Wed/Fri gives one scheduled reminder per generated row, at 09:00 on its own day. Alarms are set and delivered once each across ten days, with next week's included.
  - An undated "day before at 20:00" fires on the day before each row.
  - A dated series keeps the offset from each deadline.
- **`androidHostTest/kotlin/app/dayflow/data/RoomEditorDraftStoreRaceTest.kt`** (3 tests, AC-TF23a store part):
  - Fifteen rounds of 24 concurrent saves and clears plus 12 concurrent loads never mix drafts. No reader sees a half draft, and the item counts match the stored draft.
  - A save and a clear queued together apply whole, in some order.
  - Twelve items keep numeric order, a later save replaces rather than appends, and positions are 0, 1, 2.
- **`commonTest/kotlin/app/dayflow/task/SeriesStartYearBoundaryTest.kt`** (6 tests, AC-TF28 to 28c and AC-TF33): `seriesStart` across W52, W53 and the year rollover.
  - Saturday of W52 moves to Monday of W53, and Sunday of W53 to Monday of W1. A dated deadline moves across the year end.
  - Deadlines are clamped inside a week that straddles New Year.
  - Daily starts today on the last day of a week and on the Monday of a future week. A dated Daily series is offset 0.

## Defects
None.

## Gaps left on purpose
- **Message and label:** "Saved to {range}" and "Scheduled Mon/Wed/Fri" are planner strings, outside this slice, so AC-TF28's row labels are not covered here.
- **Overdue query:** there is no separate query for it. "Not due or Overdue" is covered through `observeUnfinishedDueThrough` with a far-future date, and the Inbox.
- **Concurrent save/clear:** this is proven by state consistency and whole-draft reads, not by observing lock order. Room runs on its own executors, so a deterministic ordering test would need production hooks.
- **Other AC-TF23a store cases** (no resurrection after Save, crash between task write and clear, restore context): these belong to the ViewModel with `FakeEditorDraftStore`, which is B2, not storage.
- **v6 WEEKLY split parity beyond Fri to Wed:** the existing `TaskSeriesChainTest` and `TaskSeriesOperationsTest` tests cover it, and they pass unchanged.

**Back to the B1 task:** the B1 report above stands unchanged.
