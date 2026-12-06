**Outcome: No blocking findings.** Three major findings should still go into the plan before step 1 / J1. They change the "settled" interface and the series semantics, and each fix is a few lines of plan text. The rest are minor or optional.

## Findings

**1. Major: a split can create a duplicate of the current occurrence**
- **Where:** 3c, Schema v2 `occurrence_date` and Series operations ("This and following", one-off to recurring, create). Step 2/3.
- **Evidence:**
  - The plan says `occurrence_date` "never changes, even if this occurrence's due date is edited".
  - A split, though, "starts a new series from this occurrence with the edited … rule and anchor".
  - It never says which series this row ends up in. It also never gives a starting value for `generated_through` on a new series.
- **Consequence:** Take a weekly Saturday series and change the due date to Sunday with "This and following".
  - If the row joins the new series but keeps its old Saturday `occurrence_date`, generation inserts `(newSeries, Sunday)` as a second row. The unique index can't stop it because the keys differ. That breaks R5 / AC-30.
  - If the row stays in the old series, it falls after that series' `until_date` and keeps the old rule.
- **Smallest fix:**
  - On split, on one-off to recurring, and on create: move the current row to `(newSeriesId, occurrence_date = newAnchor = its due date)` and start `generated_through` at `newAnchor`.
  - Narrow the "never changes" wording to "This occurrence" edits.
  - Add a Robolectric test: Saturday to Sunday with "This and following" leaves exactly one row for this occurrence, then Sundays only.

**2. Major: a split permanently loses missed occurrences older than 7 days**
- **Where:** 3c, Series operations ("deleted and regenerated from the new series") together with Generation (the `today − 6` floor).
- **Evidence:** Suppose you edit an overdue occurrence from 3 weeks ago with "This and following", even just to rename it.
  - Its stored unfinished later occurrences are deleted.
  - Regeneration only covers `(max(generated_through, today−6), …]`, so the deleted rows between it and today−7 never come back.
  - The user was told (U-2) that they are "regenerated", and (U-1) that "occurrences already stored before you left are always kept". The prompt (section 4) also says "retain missed occurrences for review".
- **Consequence:** Missed history disappears silently when the user only renames a task.
- **Smallest fix:**
  - Use the catch-up floor only in `prepareOccurrences`. A split regenerates every date from the new anchor up to the old series' `generated_through`, which is already bounded.
  - Add a repository test.

**3. Major: create and split need "today", but the settled interface never passes it**
- **Where:** 3c, Interface additions and Series operations ("Create with repeat … then generates"; split "regenerated").
- **Evidence:**
  - `createTask(draft)` and `editTask(id, draft, scope)` take neither `today` nor `through`.
  - Yet the plan says "The repository never reads the time zone; 'today' is always passed in". `TaskRepository` currently holds only a `Clock` (`TaskRepository.kt:36-40`).
- **Consequence:** The implementer either reads the clock and zone inside the repository, which breaks the plan's own rule, or skips generation. Skipping it means a new daily task due today shows no later occurrences on the current week until the next navigation or date change.
- **Smallest fix:**
  - State that create and split only write the first occurrence and set `generated_through` (as in finding 1).
  - The ViewModel then calls `prepareOccurrences(today, through)` after a successful recurring save, and the fake mirrors this.
  - Add one ViewModel test.

**4. Minor: what happens when `prepareOccurrences` fails is not specified**
- **Where:** 3c Trigger, step 4.
- **Evidence:** The current `observe` (`WeeklyPlannerViewModel.kt:383-400`) turns any exception into `WeekContent.Failed`. The plan doesn't say whether the new write runs inside that `try`, or inside `onDateMayHaveChanged`'s own coroutine.
- **Consequence:**
  - Inside `observe`: a failed write hides tasks that are stored and readable.
  - Outside any catch in `viewModelScope`: the app crashes.
- **Smallest fix:**
  - Catch prepare failures on their own.
  - Load the week and the due list anyway, and retry on the next trigger.
  - Add one ViewModel test with a fake prepare that fails.

**5. Minor: the editor state for the last occurrence of a stopped series is not defined**
- **Where:** 3c Stop, the Domain `Occurrence(…, rule, seriesUntil)`, AC-29.
- **Evidence:** After Stop, the kept row still has `series_id` and a rule. Nothing says the editor then shows Repeat as None or drops the scope prompt.
- **Consequence:** At emulator step 4, reopening the stopped occurrence would still show "Weekly". It would also offer "This and following" when nothing follows, so the stop looks like it failed.
- **Smallest fix:**
  - When `seriesUntil <= occurrenceDate`, show Repeat as None and ask no scope question.
  - Add this case to the AC-29 tests.

**6. Minor: the midnight timer is outside what the tests cover**
- **Where:** 3c, Platform date-change hook ("shared Composable `LaunchedEffect`").
- **Evidence:**
  - The clock and time zone live only in the ViewModel (`WeeklyPlannerViewModel.kt:41-42`).
  - The ViewModel test only calls `onDateMayHaveChanged`, so the wait-until-midnight calculation is never exercised. That includes daylight-saving days.
- **Smallest fix:** Either run the wait in `viewModelScope`, restarting it after each date change, or extract `untilNextLocalMidnight(clock, zone)` as a pure function and unit-test it on a daylight-saving day.

**7. Minor: the tests that cross the year and daylight-saving boundaries only check date arithmetic**
- **Where:** section 6, Recurrence pure functions.
- **Evidence:** Adding days to a `LocalDate` passes by construction. Prompt section 5 is really about which week each occurrence lands in.
- **Smallest fix:** Add a Robolectric case:
  - a series anchored on Sat 26 Dec 2026;
  - `prepareOccurrences(today = 2026-12-27, …)`;
  - `observeWeek(2026-12-28)` returns exactly one occurrence, due 2027-01-02.

**8. Minor: the "Saved to…" rule is ambiguous**
- **Where:** 3c, Behavior changes.
- **Evidence:** Today the message shows when the saved week differs from the browsed one (`WeeklyPlannerViewModel.kt:548`). The plan says "only for a new task or when the editor changed the week". Read literally, a new task saved to the browsed week would now get a message, and so would an edit moved *into* the browsed week.
- **Smallest fix:** Keep the existing "differs from the browsed week" condition, and add "and the task is new or its week changed".

**9. Optional: unconditional series updates cause extra work on every navigation**
- **Where:** 3c Generation.
- **Evidence:** There is one immediate transaction per series per navigation, and `generated_through = max(old, through)` runs every time. Both task observations LEFT JOIN `task_series`, so each arrow tap re-runs both queries.
- **Smallest fix:** Use a single transaction, and only touch series with `generated_through < min(:through, until_date)`.

**10. Optional: the scope semantics would be written twice**
- **Where:** step 3, the fake "mirrors … using `Recurrence.kt`".
- **Evidence:** `Recurrence.kt` covers dates only. Split, stop and delete-following would be implemented once in SQL and again in the in-memory fake. The device harness also uses that fake.
- **Smallest fix:** Either keep the fake's series behaviour minimal and rely on the Robolectric tests, or put the split/stop decision in one pure shared function that both use.

**11. Optional: the header announces an action on the current week that does nothing**
- **Where:** H3 / AC-18.
- **Smallest fix:** On the current week, render the range without click semantics.

**12. Optional: Room's AutoMigration would remove the hand-written SQL**
- **Where:** step 2.
- **Evidence:** The plan names the risk of the migration not matching the exported schema. Every v2 change is an added nullable column, a new table or a new index, which AutoMigration can generate from the committed `1.json`.
- **Smallest fix:** Consider `AutoMigration(1, 2)` and keep the Robolectric fixture test.

**Checked and found sound:**
- **Migration:** adding nullable TEXT columns, the new table and the new indexes passes Room's schema check, and a unique index over all-NULL rows is safe.
- **Wrapping:** `formatWeekRangeForDisplay` already uses no-break spaces, so the range can wrap only after the dash (`WeekLabels.kt:9-20`).
- **Single completion:** completion is guarded by task ID through `pendingCompletion` (`WeeklyPlannerViewModel.kt:343`), so a task shown twice can't be completed twice.
- **Duplicate prevention:** the high-water mark plus the unique index plus `INSERT OR IGNORE` prevents duplicates, apart from finding 1.

## Gaps (not inspected or not verified)
- **Files not read:**
  - `TaskEditorScreen.kt`, `WeeklyPlannerScreen.kt` (header), `App.kt`, `PlannerRows.kt`, `TaskOrdering.kt`, `Task.kt`, `decisions.md`;
  - the device harness;
  - the specs, DESIGN.md and DATA_MODEL.md.
- **Build files not checked:** minSdk, the Room/KSP version (for AutoMigration support in Kotlin Multiplatform), and whether `ContextCompat` is on the `androidApp` classpath.
- **Not verified:**
  - that receivers registered with `RECEIVER_NOT_EXPORTED` get the system time and date broadcasts (I believe they do);
  - how emulator step 3 will change the device clock.

## Next action
Have the planner revise 3c (Series operations, Generation, Interface additions) for findings 1 to 3, with the matching repository and ViewModel tests, before step 1 and the J1 interface commit.

**Files referenced:**
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\agents\001-planner-result.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekLabels.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\1.json
