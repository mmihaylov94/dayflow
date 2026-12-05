D035 is written: tests for prompt 002 items 1 to 5 and amendments K-1 to K-7. I ran nothing, so none of it has been compiled or run.

## Files changed or added (all under `apps/mobile/composeApp/src/`)

**`androidHostTest/kotlin/app/dayflow/data/`**
- **`RecurrenceTestSupport.kt`** gains the K-3 chain checker `RepositoryHarness.assertChainInvariant(stage)`. It reads the stored series and rows.
  - Unfinished rows of a chain may not share a position, where position is max(occurrence date, series start).
  - For every day up to 30 Jun 2027, rows holding that position (completed ones included) plus pieces that would still generate it (after their high-water mark, on their grid, up to their last date, with no own row there) number at most one.
- **`RecurrenceReviewRegressionTest.kt`**:
  - K-1: line 119 now compares rule, occurrence date, series end (must stay 10 Dec), and the series row's id, rule, anchor and last date. `chainContinues` and `chainActiveAfter` are excluded. The `initialRepeat`, id, `completedAt`, title, notes and due-date checks are kept.
  - Overlap test additions: the stray 8 Dec row has `chainActiveAfter` true before the re-enable and false after. Every date 9 to 20 Dec is a single daily occurrence. The chain checker runs after the split and at the end of the test.
- **`TaskSeriesChainTest.kt`**: all 40 existing tests now run through `chainTest { }`, which calls the checker at the end. The `renameFrom`, `stopAt` and `moveThisAndFollowing` helpers call it after each operation. 6 new tests:
  - `reEnablingInsideAWeeklyPieceCutsItAndKeepsOneRowPerDate`. It checks one daily row per date from 8 Dec, the weekly piece cut to end 7 Dec, and no growth after repeated prepares or a reopen.
  - `missedOccurrencesOfTheCutPieceAreRegeneratedWithoutAFloor`. This is K-2, with `prepare(today = 23 Dec)` and 9 to 16 Dec still present.
  - `anAdoptedCompletedRowJoinsTheNewSeriesOnce`.
  - `aCompletedRowOffTheNewGridIsKeptInItsOldSeries`. Re-enable as weekly on Sundays; the Saturday 2 Jan completed row stays in its old series.
  - `aWeeklyRestartMovedEarlierGeneratesNothingBeforeTheOldDate`. The anchor is three weeks earlier, and the moved row is due 28 Nov.
- **`androidHostTest/.../planner/MondayFirstLocaleTest.kt`** (new, 7 tests, Robolectric runner) tests `mondayFirstLocale(Locale)`, whose name D034 confirmed in `CalendarLocale.android.kt`.
  - It checks `fw=mon` and `toLanguageTag()` is `en-US-u-fw-mon`.
  - Language, country, script, variant and other extensions are kept, and an existing `fw` is replaced.
  - A one-letter variant, which is ill-formed, falls back to the same base object (K-7).
  - On the host JVM, `WeekFields` first day is Monday for en-US and en-GB, Sunday without the keyword for US, and month and weekday names, date-entry patterns and their order are unchanged.

**`commonTest/kotlin/app/dayflow/`**
- **`planner/PlannerRowsDueTest.kt`** was updated for `DueTodayToggle(count, isExpanded)` and key `due-toggle`, with new tests:
  - 4 due collapsed gives 3 items and the collapsed toggle; expanded gives 4 and the expanded toggle.
  - 3 or fewer due gives no toggle, even with the flag set.
  - The toggle key stays the same in both states.
  - The `showAllDue` and `SHOW_FEWER` labels.
  - `showsDueLabel` for `TaskItem`, `DueItem` in Overdue and `DueItem` in Due today (item 4).
- **`planner/WeeklyPlannerDueOverviewTest.kt`** had its `ShowAllDue` references updated, with 5 new ViewModel tests:
  - Show fewer restores the preview in the same week with no editor open.
  - Completing while expanded updates the count, drops the toggle at 3, and resets the flag.
  - A 4th task after that starts collapsed.
  - The flag survives `startEditing` and `requestCloseEditor`.
  - A new day collapses it even with four due on the new day.
- **`planner/EditorScopeTest.kt`** has 5 new tests: `saveScopeChoice` gives `FOLLOWING_ONLY` for a re-enable with `chainActiveAfter`; `NONE` without a new repeat or without the flag; the stray row still opens with Repeat None; `chainActiveAfter` defaults to false.
- **`planner/WeeklyPlannerRecurrenceTest.kt`** has 3 new ViewModel tests. Re-enable on a stray row shows the `THIS_AND_FOLLOWING`-only prompt and sends that scope. A stray row saved without a repeat, and a stopped row with no active piece, ask nothing.
- **`FakeTaskOperations.kt`** needs no change: `chainActiveAfter` defaults to false, and the R-4 anchor in the fake's split was done in D017.

## Assumptions still unconfirmed

- **K-3 checker:** applied literally, it fails the accepted move-back case, where the moved row has occurrence date 8 Dec but its piece starts 10 Dec. That row sits at position 10, beside the generated 10 Dec row. I excluded rows whose occurrence date is before their series' start from the position checks, and documented that in the checker.
- **Ownership of the 10 Dec row:** the checker assumes the moved-back row stands for the occurrence it replaced, not for its own date.
- **Cut-piece end date:** `until = P - 1 day`, i.e. 7 Dec for the weekly piece.
- **Re-enable high-water mark:** `max(A, P - 1)`, so a weekly restart three weeks earlier generates nothing before 19 Dec. Off-grid completed rows after P are kept in their old series.
- **`DueTodayToggle`:** I used `PlannerRow.DueTodayToggle(count, isExpanded)`, the key `"due-toggle"`, `PlannerText.SHOW_FEWER`, and `showsDueLabel()` callable as `row.showsDueLabel()`.
- **Host JDK and `fw=mon`:** the host test assumes its JDK's `WeekFields.of(Locale)` honours the keyword. If it does not, those tests fail for a host reason, not a product one. Either way this is not proof for Android.

## Cases I could not express

- **"A piece starting exactly at P is ended".** No sequence of public operations reaches a piece starting at exactly the row's position. It needs a row whose position equals another piece's start, and splits always move the split row out. This needs a DAO or repository unit-level test. I can add one if you want it.
- **"Split, stop and delete-following work when an earlier piece still runs past the row".** Only the re-enable path reaches a still-running earlier piece (the stray row), and a stray row cannot be split, stopped or deleted-following, because it does not repeat. The re-enable tests cover the cutting.
- **The device harness check that "Due today" appears only in the overview heading.** It was not in this brief, so I did not add it to `androidDeviceTest`.
- **R-13/K-5 scroll behaviour, the emulator picker locales, and Android's own `-u-fw-mon` behaviour on API 26 to 33.** There is no host seam for these.

I'm waiting for the join before running anything.
