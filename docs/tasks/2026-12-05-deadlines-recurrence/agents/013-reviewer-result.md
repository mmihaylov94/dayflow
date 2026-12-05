**Outcome:** I found 4 must-fix problems, all in how splits interact with recurring series in `TaskRepository`. The rest of the reviewed scope has no blocking findings. Checks D012 are still pending and I have not seen their results, so this source review does not certify the build, lint or host tests. I made no visual claims.

## Findings

**1. Must-fix: splitting a series that already has an end date creates a new series with no end date. This causes duplicates or undoes a stop.**
`TaskRepository.kt:283-302` (`split`). Line 291 uses the old high-water mark as `through`, and `newSeries` always sets `untilDate = null` (line 346).
- **Scenario A:** take a weekly Saturday series from 5 Dec, prepared through 9 Jan.
  - Rename the 19 Dec occurrence with "This and following". The old series now ends 18 Dec, and a new series covers 19 Dec to 9 Jan.
  - Then make a series-wide edit (rename, category, notes or due date) on 5 Dec with "This and following". 5 Dec still repeats, because its next date, 12 Dec, is on or before 18 Dec.
  - A second new series is anchored at 5 Dec. It regenerates 12 Dec to 9 Jan with no end date.
  - Result: 19 Dec, 26 Dec, 2 Jan and 9 Jan each have two rows, and every later `prepareOccurrences` adds another pair each Saturday. The unique index does not catch this because the rows are in different series.
- **Scenario B:** stop the series at 19 Dec, then rename 5 Dec with "This and following". The new series has no end date and keeps generating Saturdays forever, so the stop is undone.
- **Smallest fix:**
  - Read the old series' end date before line 287 changes it.
  - Give the new series that same end date.
  - Cap `through = maxOf(anchor, G)` at that end date.
  - Only move completed rows dated on or before it (step 5).
- **Regression tests to add:** split after split, and stop then split. After a further prepare, each date should have exactly one row.

**2. Must-fix (needs a planner decision): turning repeat back on for the last occurrence before a split boundary overlaps the later series.**
`TaskRepository.kt:248-254` (one-off to recurring), together with `Task.kt:59`, `EditorScope.kt:20` and decision C-7.
- **Scenario:** after the 19 Dec split above, 12 Dec opens with Repeat set to None (as C-7 requires).
  - The user chooses Weekly and saves. No scope question is asked.
  - This creates a new series anchored 12 Dec with no end date. The prepare after the save generates 19 Dec, 26 Dec and onward, alongside the series created at 19 Dec.
  - Result: a duplicate every Saturday.
- **Same root cause:** split series pieces don't know about each other. Stop, "Delete this and following" or a rename from before the boundary never reach the later piece. "Stop future repeats" from 5 Dec leaves 19 Dec onward still generating, which contradicts AC-28/AC-29.
- **Smallest durable fix:** a nullable `task_series.next_series_id`, written by split.
  - 2.json is unreleased, so it can be regenerated within v2.
  - Split, stop and delete could then follow the link to later pieces. At minimum, adding a repeat could be blocked or redirected when a later piece exists.
- The alternative is an explicit owner-approved limitation, but that conflicts with "never create duplicates".

**3. Must-fix: moving a due date backwards with "This and following" creates duplicates and an unlimited backlog.**
`TaskRepository.kt:301` generates from the new anchor up to `max(anchor, G)` with no lower limit.
- **Scenario:** a daily series, today 10 Dec, stored through 20 Dec.
  - The user changes today's occurrence to 8 Dec with "This and following".
  - The old series now ends 9 Dec, and its rows for 8 and 9 Dec stay. The new series regenerates from 9 Dec onward.
  - Result: 9 Dec has two unfinished rows.
  - Picking a date months or years back with Daily inserts one overdue row per day from that date, in one transaction. No catch-up limit applies here.
- **Smallest fix:** change the lower bound to `maxOf(anchor, occurrence.occurrenceDate.dayBefore())`, so regeneration never reaches into the old series' remaining range. A weekly move back by more than a week then resumes at the first new date on or after the original date.
- **Regression tests to add:** daily moved back 2 days gives one row per date, and a far-past pick creates no rows before the original date.

**4. Must-fix: a rename-only "This and following" moves the whole series to an occurrence's individually changed due date.**
`TaskRepository.kt:290` (anchor = draft due date), `TaskEditorScreen.kt:759-761` and `WeekLabels.kt:58-59`.
- **Weekly scenario:** a Saturday occurrence on 12 Dec had its due date moved to Mon 14 Dec with "This occurrence".
  - When reopened, the editor already says "Repeats every Monday", which is wrong because the series is on Saturdays.
  - Renaming with "This and following" anchors the new series on 14 Dec, so every later occurrence becomes a Monday.
- **Daily scenario:** the 13 Dec occurrence is deleted and never regenerated. One occurrence is lost.
- **Smallest fix:** when the edit leaves the due date unchanged, anchor the new series at `occurrence.occurrenceDate`, keeping this row's own due date. Base the rule text on the occurrence date when the due date is unchanged from when the editor opened.
- **Tests to add:** one repository regression and one editor check of the rule text.

**5. Optional: misleading documentation.**
`DayflowDatabase.kt:17-19` says the AutoMigration "only adds columns, indexes and a table". The generated SQL actually rebuilds `tasks`: it creates `_new_tasks`, copies the rows, drops the old table, renames and recreates the indexes (C-11). The rebuild itself is sound: it copies every v1 column and the target has no foreign keys. Fix the wording, and the docs drafter (D014) should use the same wording in DATA_MODEL.

**6. Optional: two rows on one date after a forward move.**
`TaskSeriesOperationsTest.kt:476-499` (`completedOldRowOnNewAnchorStaysInOldSeries`) asserts that moving an occurrence forward onto a date that already has a completed old occurrence leaves two rows on that date. Either record this as accepted behaviour or skip creating the new row there.

## Checked with no findings
- **Migration:** the v1 test file uses the production builder, `2.json` matches the entities, and the unique (`series_id`, `occurrence_date`) index allows the NULLs on old rows.
- **Transactions:** immediate write transactions are used throughout, and generation writes nothing when no series needs it.
- **Generation:** the 7-day catch-up window and the high-water mark are correct, and completing or reopening never touches series dates.
- **Overview and categories:** both refer to the same task ID with one shared pending guard, and counts still use the assigned week.
- **Date changes:** the midnight timer restarts after each firing, `onResume` triggers a date check, and the receiver is registered in `onStart` and unregistered in `onStop` with `RECEIVER_NOT_EXPORTED`.
- **"Saved to…" rule (F-8):** shown only for a new task or a changed week, as planned.
- **Header:**
  - The current week has no click semantics.
  - No-break spaces allow a line break only after the dash.
  - The 48 dp minimum is met and the accessible names are as planned.
- **Editor:** field order matches U-3, Clear is disabled while a repeat is set, and the bottom actions stay pinned.
- **Shared code:** no `android.*` or `java.*` imports in `commonMain`.
- **Leftovers and test names:** no debug leftovers, and all test names are Windows-safe.

## Evidence gaps
- **Pending checks:** D012's results for the build, `checkSharedSources`, lint, Room schema export and host tests are pending. The earlier count of 548 passing host tests has not been verified for this snapshot.
- **Device evidence (dayflow-ui-review):**
  - in-place upgrade from v1 to v2 on the emulator;
  - Saturday task completed on Sunday;
  - a time-zone change in Settings;
  - the header and overview at 100% and 200% text;
  - the editor with the keyboard open and the date picker;
  - the scope dialogs;
  - `HeaderSemanticsAcceptanceTest` run on a device.
- CI has not run. Spoken TalkBack stays deferred.

## Next action
Decide on findings 1–4. Finding 2 needs a planner decision: either the `next_series_id` link or an owner-approved limitation. Then the implementer fixes `split` and the conversion path, the test writer adds the repository regressions above, and I re-review just the split, conversion and editor rule-text paths alongside D012's results.

Key files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Task.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\DayflowDatabase.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskSeriesOperationsTest.kt`
