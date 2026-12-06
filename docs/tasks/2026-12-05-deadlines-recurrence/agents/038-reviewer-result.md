**Outcome:** I found no must-fix issue in the prompt 002 app changes (snapshot `db906f06…ba99`, base c66badd). I have one should-fix: a duplicate-task case that already existed on c66badd. It contradicts the restated I-1 claim. There are also two nits and one test-plan gap. The gate stays open until the emulator results and CI arrive.

I couldn't run `git diff c66badd`, so I reviewed the current contents of the changed and new files listed in evidence/009-snapshot.md.

## What I checked
- **Bug 1, traced through the code:** after the weekly split, the completed Dec 8 row is left in the daily series S1, past S1's end. It has `repeatsAfter` false and `chainActiveAfter` true. On restart, `clearChainFrom` cuts the weekly piece S2 back to end on Dec 7 and deletes its Dec 13 and Dec 20 rows. The new daily series is anchored and starts on Dec 8, with high-water mark Dec 20. It generates Dec 9 to 20 once each.
- **Bug 2, traced through the code:** P is Dec 10 and nothing is cleared. The new series has `generated_through` = max(Dec 1, Dec 9) = Dec 9. Adoption only takes rows dated Dec 10 or later, so the completed Dec 8 row stays in S1 with S1 still ending Dec 10. It keeps its id, `completedAt` and edits, and still opens as Daily.
- **Earlier dispositions:** R-3, R-4, R-6, R-9, R-11 and R-12 all still hold. So do the split, stop and delete semantics.
- **K-2:** the cut range is regenerated with no catch-up floor, through the shared `GenerationRange`.
- **Deviations 1 to 4:** all safe.
  - Deviation 2 can only raise the high-water mark when the chain end is before P − 1. The new piece generates nothing there anyway.
  - Deviation 3: active pieces that end before P have no unfinished rows left, apart from the case in finding 1.
  - Deviation 4: a stop cuts the kept series back to P − 1, so the extra confirmation never actually appears.
- **Transactions:** every new path runs inside the existing immediate write transaction. The chain end is read before anything is updated.
- **DAO queries:** I found no SQL errors in `series_chain_active_after`, `findActivePiecesFrom`, `deleteUnfinishedFrom` or `findCompletedInChainFrom`.
- **Safety properties:**
  - No completed row is ever deleted.
  - Nothing is generated before P, because the new piece's lower bound and high-water mark are at least P − 1.
  - The kept series S can't generate at or after P. Its `repeatsAfter` is false and its high-water mark is at or past its end.
- **Re-enable confirmation:** `saveScopeChoice` returns FOLLOWING_ONLY, and the ViewModel shows the "this and following" prompt for it. The repository ignores the scope on this path. The K-4 simplification was applied.
- **Item 3 (overview toggle):** shown only above three tasks, one stable `due-toggle` key, labels "Show all N" / "Show fewer". The flag lives in the ViewModel, resets when three or fewer are due, and resets on a date change.
- **Item 4:** `showsDueLabel` is false only for rows under "Due today". The checkbox, tap target and notes indicator are unchanged.
- **Item 5 (picker):**
  - commonMain only has the expect declaration, so it stays platform-free.
  - The K-7 fallback is in place.
  - The saver restores with the current locale and keeps the UTC conversion.
  - Rotation keeps the same locale, so the picker state is restored.
- **Test changes:**
  - The K-1 narrowing is appropriate. `chainContinues` turns true by design here, while `initialRepeat`, rule, series, end date, anchor, id, `completedAt`, title, notes and due date are all still checked.
  - The lower-case comparison of the variant in `MondayFirstLocaleTest` is correct, since BCP 47 normalises variants to lower case.
  - The new tests assert full lists of due dates, run repeated prepares and reopen the database.

## Findings

**1. Should-fix: a reopened history row can end up with a generated duplicate on the same date. This was already possible on c66badd.**
- **Where:**
  - `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt:194-201`: adoption candidates are completed rows only.
  - `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt:171-178`: `findActivePiecesFrom` skips pieces that end before P.
  - `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt:346-366`: `restart` keeps S, including its rows after P.
- **Scenario A (split):**
  1. Daily series from Dec 5; complete Dec 8.
  2. Change Dec 6 and following to Weekly. Dec 8 stays in S1, which now ends Dec 5.
  3. Reopen Dec 8.
  4. Change Dec 6 and following back to Daily.

  The cleanup and adoption both miss S1 (it ends on Dec 5, before P = Dec 6), and the reopened row isn't completed. The new piece generates Dec 7 to 20, so Dec 8 ends up with two unfinished tasks.
- **Scenario B (restart):**
  1. Daily series; complete Dec 12 early.
  2. Stop at Dec 10.
  3. Reopen Dec 12.
  4. Set Daily again on the Dec 10 row.

  K-1 keeps S1, which still holds the reopened Dec 12 row. Prepare then generates a second Dec 12.
- **Consequence:** two unfinished tasks on one date, which the K-3 checker's first rule would flag. Nothing is lost. But it contradicts the wording in `TaskRepository.kt:53-56`, `TaskSeriesEntity.kt:20-21` and decisions.md:89 ("generation can never produce two unfinished rows at one chain position"). It also cuts against prompt 001's "nothing creates duplicates" and prompt 002's "prevent duplicate future tasks". It isn't a regression, and I missed it in my earlier rounds.
- **Smallest fix:**
  - Let adoption also relink unfinished rows that sit after their own series' last date. In `findCompletedInChainFrom`, change the filter to `tasks.completed_at IS NOT NULL OR (task_series.until_date IS NOT NULL AND tasks.occurrence_date > task_series.until_date)`. Both split and restart already delete in-range unfinished rows before adopting, so only these stray rows are newly picked up, and they keep their id and edits.
  - Add host tests for scenarios A and B.
  - If you don't fix it, narrow the I-1 wording in those three places and record it as a known limitation.

**2. Nit (UX, to judge on the emulator): after "Show fewer", the K-5 scroll puts the toggle at the top and leaves the three-row preview above the screen.**
- **Where:** `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt:405-418`, using `revealItem` at lines 489-497.
- **What happens:** when the toggle isn't fully visible after collapsing, `animateScrollToItem(toggleIndex)` scrolls the toggle to the top of the list. The "Due today" heading and the three preview rows end up just above the viewport. This meets K-5 ("toggle visible"), but the prompt says "restores the three-row preview".
- **Smallest fix:** if the heading through the toggle fits on screen, scroll to the "Due today" heading's index instead. Otherwise keep the current behaviour.

**3. Nit: debug `println` calls in the committed regression test.**
- **Where:** `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\RecurrenceReviewRegressionTest.kt:68, 91, 119, 129`.
- **Consequence:** noise in the test output only; they came from the owner's review test.
- **Smallest fix:** remove them, or fold the values into the assertion messages.

**4. Nit (test-plan gap): plan 003's device-harness check for item 4 wasn't added.**
- The plan called for a check that "Due today" appears only in the overview heading. D036 didn't add it.
- `showsDueLabel` has unit tests and the `TaskRow` wiring is trivial, so the planned emulator check (overview rows without the subtitle, category rows still showing it, Overdue rows keeping their dated labels) can stand in, as long as it's recorded explicitly.

## Gate verdict
There is no blocking finding in the reviewed source. I recommend fixing finding 1 now: it's small and comes with two tests. If you don't, the I-1 wording has to be corrected and the limitation recorded. The gate stays open until I've assessed the emulator results.

## Remaining evidence gaps
1. **Emulator checks, still pending:**
   - overview collapse and expand, and completing tasks while expanded;
   - the K-5 scroll at 200% text or with 10+ tasks due today;
   - no subtitle in Due-today rows;
   - en-US and en-GB pickers in both flows (Monday first, US month-first and UK day-first entry, pick/save/reopen keeps 11 Dec, rotation);
   - the re-enable prompt and both bug sequences through the UI, including after a force-stop.
2. **CI:** the three required checks haven't run on the final PR head.
3. **Older Android:** `-u-fw-mon` on API 26–33 can't be checked on the device you allow (K-6). Record it as a limitation.
4. **Docs:** I didn't review the D037 changes, except to confirm the I-1 statement at decisions.md:89 (see finding 1).
5. **Spoken TalkBack:** deferred.
