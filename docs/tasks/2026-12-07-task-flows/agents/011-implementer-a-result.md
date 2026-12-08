# Slice A1 (storage and domain): report

Slice A1 is finished in `C:/Users/mmiha/Programming/dayflow-task-flows-a1`, and all three checks from the brief pass. Nothing was committed, pushed or published, and I did not touch the other worktree. Two of my choices go beyond the plan's literal text and need your decision (deviations 3 and 4 below). No contract change was needed.

## Check results (run in `apps/mobile`, final state)

| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | 0 | 1464 tests, 0 failures, 0 skipped (from the JUnit XML) |
| `./gradlew.bat :composeApp:checkSharedSources` | 0 | BUILD SUCCESSFUL |
| `./gradlew.bat build` | 0 | BUILD SUCCESSFUL in 11m 29s |

The suite went from 1414 tests (slice 0) to 1464. My first run after the A1 changes had 27 failures. Each is either fixed in code or listed under changed expectations below.

## seriesStart signature (`task/Recurrence.kt`)

```kotlin
data class SeriesStart(val floor: LocalDate, val slot: LocalDate, val weekShift: Int, val dueOffset: Int?)
fun seriesStart(schedule: RepeatSchedule, week: WeekStart, today: LocalDate, deadline: LocalDate?, position: LocalDate?): SeriesStart
```

- It is pure, and it throws `IllegalArgumentException` for WEEKLY.
- New public helpers in the same file:
  - `isSlot(schedule, date)`
  - `firstSlotOnOrAfter(schedule, date)`
  - `dueOffsetDays(schedule, deadline)`
  - `generatedDueDate(occurrence, offsetDays?)`, which returns `min(occ + offset, Sunday)`, or null when undated.
  - `occurrenceDates(schedule, ...)`
- These internal functions now take a schedule: `nextOccurrenceDate` and `isOccurrenceDate`. The old rule-only overloads are kept.
- The `stepDays` WEEKDAYS throw is now unreachable; WEEKDAYS is handled separately.

## Schema v7 and migration evidence

**New columns on `task_series`:**
- `weekdays TEXT NULL`: ascending ISO day numbers, for example `1,3,5`.
- `due_offset_days INTEGER NULL`: null means an undated series.

**New table `editor_draft`:**
- `id INTEGER NOT NULL` is the primary key. It is always 1 and written with REPLACE.
- Other columns: `target_task_id`, `new_task_id`, `editor_return NOT NULL`, `detail_return`, `list_id`, `tab NOT NULL`, `viewed_week NOT NULL`, `title`, `category_id`, `notes`, `content_mode`, `week_start`, `due_date`, `repeat_rule`, `weekdays`, `reminder_at`, `more_expanded INTEGER NOT NULL`, `initial_category_id`, `initial_week_start`, `updated_at INTEGER NOT NULL`.

**New table `editor_draft_items`:** `item_id` (primary key), `position`, `title`, `source_list_id`, `source_item_id`.

**Migration:** `AutoMigration(6, 7, spec = Migration6To7Spec)`. Its post-migrate step runs `UPDATE task_series SET due_offset_days = 0`. The exported schema is `composeApp/schemas/app.dayflow.data.DayflowDatabase/7.json` (new file).

**Evidence, from the new `TaskMigrationV7Test`:**
- It builds a real v6 file from the committed `6.json` (create statements, indexes and identity hash), so Room really validates the 6→7 step.
- The fixture holds:
  - a notes task
  - a completed checklist task with one user tick and one completion tick
  - an Inbox task
  - a daily series and a weekly checklist series, each with a reminder template
  - a split chain
  - a stopped series with completed history
  - a list-linked task
- What it asserts:
  - Every row and every v6 column of `tasks`, `task_series`, `task_checklist_items`, `series_checklist_items`, `lists` and `list_items` is unchanged.
  - `user_version` is 7.
  - Every series has `weekdays` NULL and `due_offset_days` 0.
  - Both draft tables are empty, and `load()` returns null.
  - Generation after the migration follows the v6 rules exactly (dates, deadlines, reminders and fresh checklist copies).
  - `7.json` contains the new columns and tables.
- The existing 1→6 migration tests now assert version 7, so they cover the whole 1→7 chain.

## Changed files

**Domain (`commonMain/.../task/`):**
- `Recurrence.kt`: the weekday grid and the helpers listed above.
- `Task.kt`: `repeatsAfter` uses the schedule; KDoc updated.
- `DeadlineRule.kt`: `validateTaskDraft` reports `RepeatNeedsWeek`.
- `Reminder.kt`: KDoc only (undated template base).

**Storage (`commonMain/.../data/`):**
- `TaskSeriesEntity.kt`, `TaskDao.kt` and `TaskMapping.kt` carry the two new columns. Malformed `weekdays` fails loudly with `IllegalStateException`.
- `DayflowDatabase.kt`: version 7, the new entities, `editorDraftDao()` and `Migration6To7Spec`.
- New files: `EditorDraftEntities.kt`, `EditorDraftDao.kt` and `RoomEditorDraftStore.kt`. The store uses a mutex, and each save or clear is one immediate transaction. Unknown return or tab ids load as WEEK; any other unreadable value loads as no draft.
- `TaskOperations.kt`: KDoc of the preconditions only.
- `TaskRepository.kt`:
  - `createTask` and `editTask` use `today`. The temporary WEEKDAYS and repeat-needs-a-due-date preconditions are removed; the only one left is "a repeat needs a week".
  - New series, added repeats and restarts are planned by `planNewSeries`. Daily and WEEKDAYS go through `seriesStart`: they generate F through the end of F's week in the same transaction, and when k &gt; 0 the row's week, deadline and reminder move by whole weeks. WEEKLY keeps the v6 rules.
  - Splits are planned per section B (`planSplit`).
  - Generation and adoption follow the schedule. Each generated row gets its own deadline from `generatedDueDate`, its reminder from that deadline (or from its date when undated), and its own checklist copy.
  - `changesSeries` compares the whole schedule.
  - A series whose stored rule and weekdays disagree fails loudly.

**Wiring and test doubles:**
- `androidMain/.../data/AndroidTaskStorage.kt`: `DayflowStorage.drafts`.
- `androidApp/.../DayflowApplication.kt`: `editorDraftStore`.
- `commonTest/.../testing/FakeTaskOperations.kt`: places rows the way the repository does and checks the undated reminder window. Old preconditions removed.
- New `FakeEditorDraftStore.kt`: lock, gates, queued failures and call records.

**Tests:**
- `RecurrenceTestSupport.kt`: `onGrid` handles schedules, and the create helpers take an optional `today`.
- New: `SeriesStartTest` (commonTest), `TaskWeekdayScheduleTest`, `TaskMigrationV7Test` and `RoomEditorDraftStoreTest`.
- `TaskMappingTest`: three new weekday tests.

## Changed existing expectations

| Test | Old | New | Rule |
|---|---|---|---|
| 5 migration tests: `ListMigrationV5Test`, `TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`, `TaskMigrationV6Test` (user_version and newer-database cases) | user_version 6; "newer" file is v7; "from 7 to 6" | 7; newer file is v8; "from 8 to 7" | schema v7 |
| `TaskDeadlineRepositoryTest.aRepeatWithoutADueDateThrowsAndWritesNothing` | repeat without a due date throws | renamed `aRepeatWithoutAWeekThrowsAndWritesNothing`: repeat without a week throws, with or without a due date | A (deadline optional, week required) |
| `TaskDeadlineRepositoryTest.repeatPreconditionComesBeforeValidationAndLookup` | precondition triggered by a missing due date | same assertions, triggered by a missing week | A |
| `TaskDeadlineRepositoryTest.anEditWithARepeatButNoDueDateLeavesTheTaskUntouched` | edit with repeat and no due date throws | renamed `...NoWeek...`: edit with repeat and no week throws; task untouched, no series | A |
| `TaskSeriesOperationsTest.aCompletedOneOffTaskThatBecomesRecurringStaysCompleted` | 1 task | 2 tasks; the extra is the unfinished 6 Dec row (strengthened) | A, first week generated |
| `TaskSeriesReminderTest.aDailySeriesGivesEveryDayItsReminderAtTheSameTime` | reminders for 11 to 14 Dec | 7 to 14 Dec, all at 08:00 | A, F = Mon 7 |
| `ReminderReconcilerTest.dailyMinusOneOffsetDeliversEveryDayForTenDaysAcrossReboot` | deliveries 8 to 16 Dec | 7 to 16 Dec | A, series starts on today |
| `ReminderReconcilerTest.backgroundChecksGenerateOnlySeriesWithAReminderTemplate` | "Stretch" rows: [7 Dec] | 7 to 13 Dec, made by the create; background checks still add none | A |
| `TaskSeriesChainTest.aCreatedSeriesStartsAtItsAnchor` | startDate 8 Dec | startDate and anchor 7 Dec; row occurrence 8 Dec | A |
| `TaskSeriesChainTest.aReEnabledSeriesStartsAtTheOccurrencePositionNotItsAnchor` | anchor 8 Dec; due dates include 10 Dec | anchor 10 Dec (F = P); row stays on 10 Dec, due 8 Dec; due dates 11 to 20 | A (restart, Overdue kept) |
| `TaskSeriesChainTest.reEnablingADailyRepeatMovedEarlierGeneratesNothingBeforeTheOldDate` | the edit generates nothing; later dates 10 to 20 | edit generates 11 to 13 Dec; row on 10 Dec due 8 Dec; later 11 to 20; still nothing before 10 Dec | A |
| `TaskSeriesChainTest.aDailySeriesMovedBackTwoDaysHasOneRowPerDate` | due dates …9, 10 to 20; one row due 10 Dec | row keeps occurrence 10 Dec (due 8 Dec); due dates …9, 11 to 20; occurrence dates 5 to 20 each once | B, same week: S = D |
| `TaskSeriesChainTest.renamingMovedRowAfterADailyMoveBackLeavesOneRowPerDate` | expected due dates include 10 Dec | 11 to 20 Dec (row on occurrence 10 Dec, due 8 Dec) | B |

Setup-only changes (`today` passed to `createDaily`; no assertion changed):
- `TaskOccurrenceGenerationTest`: `generatedPastOccurrencesAppearInTheDueQuery`, `deletedOccurrenceIsNeverGeneratedAgain`, `dailyCatchUpAfterLongAbsenceKeepsEarlierStoredRows` and `sevenDaysAgoIsOutsideAndSixDaysAgoInsideTheWindow`.
- `TaskMoveReviewRepositoryTest.aDailySeriesMoveLeavesTheOtherDaysAlone`.
- Why: each scenario has a series that already existed on its past start date. Under rule A, creating it with the clock's later date would start it later.

One script input changed: in `TaskOperationsParityTest`, series "H" is now WEEKLY instead of DAILY. A daily series now generates its first week, which the fake's documented row-level recurrence does not model. The test checks the reminder window, which is the same for every rule, and its log expectations are unchanged.

## Deviations and interpretations

1. **Repeat without a week is still a precondition.** The repository and the fake throw `IllegalArgumentException`, and `validateTaskDraft` also reports `RepeatNeedsWeek`, so the editor can show it.
2. **The undated reminder window is checked when the repository writes.** It can only be computed once the row's occurrence date S is known, and S depends on `today`.
   - On create it is checked before validation.
   - On edit it is checked inside the transaction, before any write, so it comes after the validation result. That differs from the usual C-8 ordering.
3. **Split when the draft's week is earlier than D's week (needs your decision).** I take F as the first slot on or after that week's Monday, not on or after max(D, Monday).
   - The plan's formula can never produce "the edited row may sit before P", which the plan text says can happen. This reading keeps v6's `aFarPastDueDateCreatesNoRowsBeforeTheOriginalOccurrence` passing unchanged.
   - Nothing is generated before P in either reading.
4. **Splits that change neither the schedule, the week nor the deadline keep the row on D (needs your decision).** This is v6 rule R-4; generation still starts at F.
   - The plan is silent on this. Under its literal text, renaming a daily row that was earlier moved into another week with "This occurrence" would move the row and drop an occurrence. That would break `renamingADailyOccurrenceWithAMovedDueDateLosesNoOccurrence`.
   - In the same-week case this gives the plan's own result.
5. **Splits never move the row's week (k = 0, as the plan says).** One side effect: when no slot is left in D's week (for example, Friday changed to Tue/Thu), the row goes to next Tuesday but keeps the old week. `TaskWeekdayScheduleTest` asserts this explicitly so it stays visible. You may want to shift the week instead.
6. **Restart upper bound.** A Daily or WEEKDAYS restart generates up to the later of the end of F's week and the cleared high-water mark. A Daily or WEEKDAYS split generates from max(F, P) to max(F, high-water mark), capped at the chain end.
7. **Adoption can now take a completed row on the anchor itself**, as long as it is not on the edited row's date. For WEEKLY this is the same as v6, because the anchor is always the row's date.

## Notes for B2

**Getting the draft store:**
- In the app: `(application as DayflowApplication).editorDraftStore`, which is `DayflowStorage.drafts`, a `RoomEditorDraftStore` on the shared database.
- In tests: `FakeEditorDraftStore` in `commonTest/.../testing/`, with `loadGate`, `saveGate` and `clearGate`, failure queues, `savedDrafts` and `stored`.
- One store per process: the lock belongs to the instance.

**Rejections and messages:**
- `createTask` or `editTask` with a repeat and no week throws `IllegalArgumentException` ("A repeating task needs a week"). Before saving, check `validateTaskDraft`, which returns `TaskInputError.RepeatNeedsWeek` (field WEEK). `NoWeekdays` (field WEEKDAYS) is still the editor's own check from slice 0.
- A dated repeat's reminder more than 6 days from its deadline still throws through `draftReminderFitsTemplate`.
- An undated repeat's reminder is measured from the row's occurrence date S. Pre-check it with `seriesStart(schedule, week, today, null, position).slot` and `reminderTemplateFor(slot, reminder) != null`; otherwise the save throws `IllegalArgumentException` ("A repeating task's reminder must be within 6 days of its due date or, without one, its occurrence date").

**What saves now do:**
- A create or add-repeat with Daily or WEEKDAYS can return a task whose week, deadline and reminder moved forward by k weeks (`seriesStart(...).weekShift`). Use the returned task's `weekStart` for "Saved to {week}".
- Generated rows have `dueDate` null for undated series. `Occurrence.weekdays` and `Occurrence.schedule` are filled from storage.

## Limitations

- Everything here is host-tested only. Nothing was run on a device; device tests and `planner/` are outside my ownership.
- Deviations 3 to 5 are my interpretations and need your confirmation.

Scratch logs (the three check runs are `check1.log`, `check2.log` and `check3.log`) are in `C:\Users\mmiha\AppData\Local\Temp\claude\s\795399077274\scratchpad`.
