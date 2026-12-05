# D001 plan: deadlines, due overview, daily/weekly recurrence and compact week header (draft)

This is a complete draft, ready for critique. Nothing was written, run or spawned. Four owner questions are open (section 4). Each has a recommendation that the plan already assumes. I aligned the deadline and recurrence UI with the confirmed Damson/Iris direction. A dedicated visual design review is still useful, because "Pick date" adds a date picker and recurring deletes get a scope dialog, and neither exists in the current design.

## 1. Goal and exclusions

**Goal.** Ship the first part of the milestone after v1 in the weekly planner:
- a compact one-row week header;
- an optional deadline (due date) per task, with due labels on task rows and new ordering inside each category;
- an inline "Due today" and "Overdue" overview on the current week;
- daily and weekly recurrence where each occurrence is its own task;
- schema v2 with a migration that keeps all existing data;
- the docs updated so this milestone is clearly separate from the original v1.

**Excluded (recorded as follow-up only).** Inbox, unfinished-task review, completion history, one reminder per task. Also excluded: a Today screen (removed from the roadmap), notifications, day assignment, recurrence rules other than daily/weekly, new libraries, iOS/backend/sync, spoken TalkBack (stays deferred) and merging.

**Must stay as they are.** Damson colours, Iris rows, category-first creation (D-27), the compact editor with pinned Cancel/Save (D-31, AC-17), shared code free of `android.*`, persistence behind the repository, local calendar dates versus instant timestamps, no destructive migration.

## 2. Current behavior

- **Header** (`planner/WeeklyPlannerScreen.kt:192-258`): an arrow row with a centred "This week" `TextButton`, the range on its own line, then the relative label. The spoken name comes from `describeWeekHeading` (`WeekLabels.kt:29`). The strings are in `PlannerText.kt:16-20, 59`. D-31 and P-13 describe this layout.
- **Data** (`data/TaskEntity.kt`): table `tasks` has no due date or series columns; `DayflowDatabase.kt:15` is version 1; `AndroidTaskStorage.kt:17` has no migrations. The committed schema is `schemas/.../1.json`.
- **Ordering** (`task/TaskOrdering.kt`): category, then incomplete before complete, then `createdAt`, then id (D-15).
- **Reading tasks** (`data/TaskDao.kt:24`): tasks are only read by `week_start`. There is no query across weeks.
- **Interface** (`data/TaskOperations.kt`): observeWeek, create, edit, complete, reopen, delete. No scopes, no due query.
- **ViewModel** (`planner/WeeklyPlannerViewModel.kt`):
  - It reads the clock and time zone only on navigation (`selectWeek`, line 358).
  - Nothing refreshes it at midnight, on resume or on a time-zone change.
  - `onSaved` shows "Saved to…" whenever the saved week differs from the browsed week (line 548).
  - `shownTask` (line 507) only looks at category groups.
- **Rows** (`planner/PlannerRows.kt`): only `EmptyWeek`, `Header` and `TaskItem`.
- **Editor** (`planner/TaskEditorScreen.kt:240-351`): Title, Category, Notes, Week, then the trash button (D-30 C7 says "directly below Week").
- **Delete dialog**: one fixed text (D-30).
- **Platform hooks**: `App.kt:25` only takes a back-handler slot. `MainActivity` provides `BackHandler`.
- **Tests**: `FakeTaskOperations` (commonTest, also used by the device harness) copies the repository's semantics. The device harness `RetryAcceptanceTest` refers to header and delete strings.

## 3. Requirements

### 3a. Confirmed (from prompts/001.md)

**Header (H)**
- H1: One pinned row: Previous week, the range, Next week. The "This week" label and the relative-label row are removed.
- H2: The arrows still move exactly one week.
- H3: Tapping the range on any other week returns to the current local week, and a small return icon shows inside the same tap target. On the current week, tapping does nothing.
- H4: The year stays clear across New Year. At 200% text the range may wrap only between its two dates. Targets are at least 48 dp, focus is visible, and the accessible name gives the range plus the return action when there is one.

**Deadlines (D)**
- D1: A Due date row with Today, Tomorrow, Pick date and Clear. It stores a local date. Existing tasks migrate with no deadline. A task with only a week stays as quick to create as now.
- D2: Week and deadline are independent. Changing one keeps the other.
- D3: Dated rows show a text label: "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec". Text, not just colour.
- D4: Inside each category: unfinished dated tasks (earliest deadline first), then unfinished undated, then completed. Ties go by `createdAt`, then id.

**Due overview (O)**
- O1: Only on the current week, at the top of the scrolling list. "Due today" shows only when there are unfinished tasks due today: up to 3 titles with checkboxes, and "Show all N" expands inline. A separate "Overdue (N)" row starts collapsed. Empty sections are hidden. Other weeks show no overview.
- O2: Deadlines are queried across all assigned weeks. Category counts still count only tasks assigned to that week.
- O3: An overview row and its category row are the same task. Tapping either opens the same editor. Completing from either updates both, once, after storage confirms. Closing the editor keeps the browsed week. The view refreshes at local midnight, on resume and on a time-zone change.

**Recurrence (R)**
- R1: Repeat offers None, Daily and Weekly. Choosing a repeat without a due date asks for the first due date. Weekly repeats on that weekday. The rule shows in plain words before Save.
- R2: Each occurrence has its own identity, deadline and completion. Later occurrences go in the week containing their due date. They appear whether or not earlier ones are finished. A late completion does not shift the series. Completed and missed occurrences are kept.
- R3: Complete and reopen affect one occurrence. Moving an occurrence's week keeps its deadline and the rest of the series.
- R4: Edits and deletes that could affect later occurrences offer "This occurrence" and "This and following", and the confirmation names the scope. Stopping a series keeps its history.
- R5: Generation is bounded. No duplicates from browsing, relaunching, retrying a save or toggling completion. A long absence does not create an unlimited backlog.

**Verification (V)**
- V1: The test and emulator scenarios in section 6.

### 3b. Acceptance criteria

These are proposed for V1_SPEC under a new "Milestone 1.1" section, with superseded v1 lines annotated.

| ID | Testable criterion | Relationship to v1 |
| --- | --- | --- |
| AC-18 | The header is one row: Previous, range, Next, with no "This week" text and no relative label. The arrows move ±1 week, including 28 Dec 2026 – 3 Jan 2027. On another week, tapping the range selects the current week and the return icon shows. On the current week, tapping changes nothing. At 200% text the range breaks only after the dash. Every target is ≥48 dp. The spoken name is the range, plus "Return to current week" when away. | Supersedes the AC-02 "This week" control and the relative-label part of the spoken heading |
| AC-19 | A v1 database with tasks (incomplete, completed, notes absent and present) upgrades to v2 with every field the same and no due date or series. Nothing is wiped. | New (migration policy) |
| AC-20 | The editor has a Due date row (Today, Tomorrow, Pick date, Clear). Save stores the local date. A week-only task saves with the same taps as before. Changing the week keeps the due date and the reverse. | Extends the editor table |
| AC-21 | Dated rows show "Due today", "Due {EEE d MMM}" (year added when it differs from today's) or "Overdue · {d MMM}". A completed task never shows "Overdue". | New |
| AC-22 | Order inside a category is as D4, with equal-date ties by `createdAt` then id. Category order and counts are unchanged. | Supersedes the D-15 ordering inside a category |
| AC-23 | Current week: "Due today" appears only with ≥1 unfinished task due today. It shows ≤3 rows, then "Show all N" expands inline. "Overdue (N)" starts collapsed. Both are hidden when empty and absent on other weeks. | New |
| AC-24 | A task assigned to next week and due today appears in the overview and in next week's category. This week's counts are unchanged. Completing it from the overview updates both after one storage call. Editing from the overview returns to the browsed week. | New |
| AC-25 | Local midnight, resume after the date changes, and a time-zone change all recompute "today", the overview, the labels and the return icon. No task's week or deadline changes. | New (extends D-13/D-14) |
| AC-26 | Repeat (None, Daily, Weekly). Without a due date, choosing one asks for a date, and cancelling leaves Repeat at None. The rule shows in words before Save ("Repeats every Saturday", "Repeats daily"). | New |
| AC-27 | Occurrences are separate tasks with their own deadline and completion, placed in the week of their due date. Completing a Saturday occurrence on Sunday leaves exactly one occurrence on the next Saturday, with the same date. | New |
| AC-28 | Editing an occurrence's title, category, notes, due date or repeat asks for the scope. "This occurrence" changes only that row. "This and following" changes it and later unfinished occurrences, and earlier ones are untouched. Changing only the week asks nothing. A Repeat change offers only "This and following". | New |
| AC-29 | Deleting an occurrence (editor or swipe) offers both scopes, and the confirm button names the scope. Stopping a series (Repeat set to None, "This and following") keeps this occurrence and all earlier and completed ones. | Extends the AC-09 dialog |
| AC-30 | Repeated browsing, relaunch, a retried save and completion toggles never create a second row for the same series and date. Generation stops at the horizon. After an absence, only missed occurrences inside the catch-up window are created. | New |
| AC-31 | All new flows work offline and survive a restart. | Extends AC-10 |

AC-01 and AC-03 to AC-17 stay valid. AC-09's exact dialog text stays for tasks that don't repeat.

### 3c. Implementation choices (agent defaults, recorded as P-17 and up, not owner-approved)

**Schema v2** (non-destructive, Room `Migration(1, 2)` in commonMain)

| Change | Definition |
| --- | --- |
| `tasks.due_date` | TEXT NULL, ISO `yyyy-MM-dd` |
| `tasks.series_id` | TEXT NULL |
| `tasks.occurrence_date` | TEXT NULL. The series date the occurrence was generated for. It never changes, even if this occurrence's due date is edited. |
| New table `task_series` | `id` TEXT PK, `title`, `category_id`, `notes`, `repeat_rule` TEXT NOT NULL (stable ids `daily`/`weekly`, never ordinals), `anchor_date` TEXT NOT NULL (first due date; it fixes the weekday), `until_date` TEXT NULL (last date, inclusive), `generated_through` TEXT NOT NULL (high-water mark), `created_at`, `updated_at` |
| `index_tasks_due_date` | Index on `due_date` |
| `index_tasks_series_id_occurrence_date` | **UNIQUE** on (`series_id`, `occurrence_date`). SQLite allows multiple NULLs, so tasks that don't repeat are unaffected. |

- No foreign key: adding one would need a table rebuild. The repository enforces the link, and series rows are never deleted (history).
- The migration SQL must match the exported `2.json` exactly: types, nullability and index names.
- `buildDayflowDatabase` adds the migration, still with no destructive fallback.

**Generation**
- Pure shared functions in `task/Recurrence.kt` are used by both the repository and the fake:
  - occurrence n is `anchor + n days` (daily) or `anchor + 7n days` (weekly), computed only on `LocalDate`, so time zones, daylight saving and the year boundary have no effect;
  - `WeekStart.containing(date)` gives each new occurrence's week;
  - the catch-up and horizon bounds below.
- Trigger: `prepareOccurrences(today, through)`. The ViewModel calls it before observing a week, at launch and when the date changes. `through = min(max(selectedWeek.endDate, currentWeek.next().endDate), today + 366 days)`.
- Each series is processed in one immediate write transaction:
  - dates in `(max(generated_through, today − 6 days), min(through, until_date)]` are inserted with `INSERT OR IGNORE`;
  - `generated_through` then becomes `max(old, through)`.
- Why there are no duplicates: the high-water mark means a deleted occurrence is never regenerated, and the unique index makes retries and concurrent runs harmless. Completing never touches series dates, so a late completion cannot shift the series.
- Long absence: missed dates older than the catch-up window (7 days, see Q1) are skipped and never stored.
- Limit: weeks more than a year ahead show only occurrences already stored.

**Series operations**
- **Create with repeat**: one transaction inserts the series and the first occurrence (with the editor's week and `due = anchor`), then generates.
- **Turning a one-off task into a recurring one**: the task becomes the first occurrence.
- **Edit, "This occurrence"**: updates only that row; its occurrence date stays the same.
- **Edit, "This and following"**: splits the series.
  - The old series' `until_date` becomes the day before this occurrence.
  - A new series starts from this occurrence with the edited title, category, notes, rule and anchor.
  - Later *unfinished* stored occurrences of the old series are deleted and regenerated from the new series.
  - Completed ones are always kept.
- **Delete, "This occurrence"**: physical delete; the high-water mark prevents it coming back.
- **Delete, "This and following"**: deletes this row and later unfinished ones, and sets `until_date` to the day before this occurrence.
- **Stop** (Repeat set to None): `until_date` becomes this occurrence's date, this occurrence is kept, and later unfinished ones are deleted.
- Scope is ignored for tasks that don't repeat.

**Domain**
- `RepeatRule { DAILY("daily"), WEEKLY("weekly") }`.
- `Task` gains `dueDate: LocalDate?` and `occurrence: Occurrence?` (seriesId, occurrenceDate, rule, seriesUntil). These are read through a LEFT JOIN result object, so Room's observation also follows `task_series`.
- `TaskDraft` gains `dueDate` and `repeat: RepeatRule?`.
- `ChangeScope { THIS_OCCURRENCE, THIS_AND_FOLLOWING }`.
- Validation: a repeat needs a due date, so add `TaskInputError.RepeatNeedsDueDate` with field `DUE_DATE`, ordered after NOTES.
- `TaskDisplayOrder` is rewritten per D4.

**Interface additions** (settled; `TaskRepository` and `FakeTaskOperations` both implement it)

```kotlin
fun observeWeek(weekStart: WeekStart): Flow<List<Task>>                 // unchanged
fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>>      // due_date <= date, completed_at NULL, any week; dueDate, createdAt, id
suspend fun prepareOccurrences(today: LocalDate, through: LocalDate)    // idempotent
suspend fun createTask(draft: TaskDraft): CreateTaskResult
suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): EditTaskResult
suspend fun completeTask(id: TaskId): TaskChangeResult                  // one occurrence
suspend fun reopenTask(id: TaskId): TaskChangeResult
suspend fun deleteTask(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): DeleteTaskResult
```

Precondition: changing the repeat of a recurring occurrence requires `THIS_AND_FOLLOWING`; otherwise the call fails with `IllegalArgumentException`. The repository never reads the time zone; "today" is always passed in.

**ViewModel and UI state**

State additions:
- `WeeklyPlannerUiState`:
  - `today: LocalDate`;
  - `dueOverview: DueOverviewState`, which is Hidden, Loaded(dueToday, overdue) or Failed. Failed shows one inline "Couldn't load due tasks" row with Try again;
  - `isDueTodayExpanded` and `isOverdueExpanded`. These last for the session and reset when the date changes;
  - `DeleteConfirmation` gains `isRecurring`.
- `EditorFields` gains `dueDate` and `repeat`.
- `TaskEditorState` gains `datePicker: DatePickerPurpose?` (DUE or REPEAT_START) and `scopePrompt: ScopePrompt?(allowThisOccurrence)`.

New actions: `setDueToday`, `setDueTomorrow`, `openDuePicker`, `pickDate`, `dismissDatePicker`, `clearDueDate`, `selectRepeat`, `chooseSaveScope`, `dismissScopePrompt`, `confirmDelete(scope)`, `onDateMayHaveChanged`, `toggleDueTodayExpanded`, `toggleOverdueExpanded`, `retryDueOverview`.

Behavior changes:
- `shownTask` also searches the overview.
- "Saved to…" shows only for a new task or when the editor changed the week, so editing from the overview stays quiet.
- When the date changes:
  - today and the current week are recomputed;
  - the due observation restarts;
  - occurrences are prepared;
  - if the user was on the current week and no editor or dialog is open, the view follows to the new current week; otherwise the browsed week is kept.

**Platform date-change hook**
- `App(tasks, backHandler, dateChangeEffect)`, where `typealias PlatformDateChangeEffect = @Composable (onChange: () -> Unit) -> Unit`. This mirrors `PlatformBackHandler`.
- `MainActivity` implements it with lifecycle ON_RESUME and a context receiver for `ACTION_TIMEZONE_CHANGED`, `ACTION_TIME_CHANGED` and `ACTION_DATE_CHANGED`, registered as not exported.
- Shared code adds a midnight timer: a `LaunchedEffect` that waits until the next local midnight using the injected clock and time zone.
- No new dependencies.

**Rows**
- New `PlannerRow` types: `DueTodayHeader(n)`, `DueItem(task, section)`, `ShowAllDue(n)`, `OverdueHeader(n, expanded)`.
- Keys are prefixed `due-` or `overdue-`, so a task shown twice never collides.
- `rowIndexOf` still matches only `TaskItem`.
- Overview rows have a checkbox and a tappable title, but no swipe.

**Editor**
- Order: Title, Category, Notes, Week, Due date, Repeat, trash (Q3).
- Due chips go in a wrapping row.
- Pick date uses the Compose Multiplatform material3 `DatePickerDialog`, converting the date to and from UTC midnight milliseconds.
- Clear is disabled while Repeat is set.
- Rule text goes under Repeat.

**Labels**
- `formatDueLabel(due, today, completed)` in `WeekLabels.kt`. No "Due tomorrow" variant; tomorrow shows as "Due {EEE d MMM}".
- Header: `formatWeekRangeForDisplay` is kept. A new return icon from the Material set (proposed `today`, not the `undo` used for reopen) is added to `PlannerIcons` with its source comment (P-12).

**Delete dialog for occurrences**
- Same question text. "Delete this occurrence" (filled primary) and "Delete this and following" (outlined), plus Cancel.
- Tasks that don't repeat keep the exact D-30 dialog.

### 3d. Owner decisions still open

Q1 to Q4 below. Everything else is confirmed or an agent default listed in 3c.

## 4. Owner questions (recommendation already assumed in the plan)

1. **How many missed occurrences to create after an absence.**
   - Recommendation: create missed occurrences only from the last 7 days (at most 7 for daily, at most 1 for weekly). Older dates are skipped. Occurrences stored before the absence always stay.
   - Consequence: anything older than 7 days never appears for the future unfinished-task review. A bigger window means a longer Overdue list after a holiday.
2. **What "This and following" does to later occurrences already generated and individually changed** (for example, one you moved to another week).
   - Recommendation: replace them, like calendar apps do, but always keep completed ones.
   - Consequence: those individual tweaks are lost. Keeping them would add per-occurrence override tracking and more complex splits.
3. **Editor field order and trash position.**
   - Recommendation: Title, Category, Notes, Week, Due date, Repeat, then the trash.
   - Consequence: the confirmed D-30 C7 wording ("directly below Week") changes to "at the end of the form". The alternative, with Due and Repeat between Category and Notes, puts scheduling higher but changes the order in V1_SPEC.
4. **Roadmap label and what remains of v2.**
   - Recommendation: call the new milestone "v1.1 — Trial readiness", listing this task and the four follow-ups. Remove only the Today view from v2 and keep "optional day assignment" there for later review. Move "basic daily/weekly recurrence" out of v3 and "one reminder per task" out of v3 P1.
   - Consequence: documentation only. Dropping day assignment too would shrink v2 to backup/restore.

## 5. Implementation steps, dependencies and ownership

**Default: one implementer.** A test writer can prepare tests in parallel once step 1's interfaces are committed (join condition J1).

| # | Step | Depends on | Files |
| --- | --- | --- | --- |
| 1 | Domain and pure logic: `Task`, `TaskDraft`, `RepeatRule`, `Occurrence`, `ChangeScope`, validation error, `Recurrence.kt` (dates, catch-up, horizon), new `TaskDisplayOrder`, `formatDueLabel` | – | `task/*`, `planner/WeekLabels.kt` |
| 2 | Schema v2: entities, DAO (join result, due query, insert-or-ignore, series statements), `Migration(1,2)`, version 2, exported `2.json`, migration added in Android storage | 1 | `data/TaskEntity.kt`, new `data/TaskSeriesEntity.kt`, `TaskDao.kt`, `DayflowDatabase.kt`, new `data/Migrations.kt`, `TaskMapping.kt`, `androidMain/.../AndroidTaskStorage.kt`, `schemas/.../2.json` |
| 3 | Repository and interface: create/edit/delete with scopes, `prepareOccurrences`, `observeUnfinishedDueThrough`; `FakeTaskOperations` mirrors them using `Recurrence.kt` | 1, 2 | `data/TaskOperations.kt`, `TaskRepository.kt`, `commonTest/.../FakeTaskOperations.kt` |
| 4 | ViewModel: today, date-change handling, overview state, generation trigger, editor due/repeat/picker/scope, scoped delete, quieter "Saved to…" | 3 | `planner/WeeklyPlannerViewModel.kt`, `PlannerUiState.kt`, `PlannerRows.kt`, `TaskGrouping.kt` |
| 5 | UI: compact header, overview rows, due labels, editor rows, date picker, scope dialogs, return icon, strings; `App` slot; `MainActivity` hook | 4 | `WeeklyPlannerScreen.kt`, `TaskEditorScreen.kt`, `DeleteConfirmationDialog.kt`, `PlannerText.kt`, `PlannerIcons.kt`, `App.kt`, `androidApp/.../MainActivity.kt` |
| 6 | Tests and device-harness updates (strings changed) | 3–5 | `commonTest/**`, `androidHostTest/**`, `androidDeviceTest/**` |
| 7 | Docs (list below) | 1–5, Q answers | `docs/**`, `AGENTS.md` Scope, `CLAUDE.md` summary line |
| 8 | Required checks, emulator acceptance, screenshots | 6 | – |

**Optional two-implementer split.** Only use this after J1 (step 1 and the step-3 interface signatures committed):
- A owns `task/`, `data/`, `androidMain/`, `schemas/`, `FakeTaskOperations` and `androidHostTest/data/*`.
- B owns `planner/`, `App.kt`, `MainActivity.kt` and `androidDeviceTest/`.
- B codes the ViewModel against the fake. Join J2 is when A's repository passes the Robolectric tests, before B's integration test and the emulator pass.
- Recommendation: stay with one implementer. The ViewModel and editor depend heavily on the scope semantics.

**Docs to update**
- `ROADMAP.md`: v1.1 row; remove the Today view; move recurrence and reminder (Q4).
- `PRODUCT_SPEC.md`: milestone requirements FR-09 to FR-12; scope boundary for v1 versus the milestone; follow-up list.
- `V1_SPEC.md`: Milestone 1.1 section with AC-18 to AC-31; mark superseded lines (header, D-15 ordering, editor table, trash position).
- `DECISIONS.md`:
  - new confirmed entries: D-32 (milestone and roadmap, Today removed), D-33 (compact header, superseding the D-31 header part and P-13), D-34 (deadline field, labels and ordering, superseding D-15's order inside a category), D-35 (due overview), D-36 (recurrence semantics as stated in the prompt);
  - P-17 and up for the agent choices in 3c;
  - Q answers once given.
- `DATA_MODEL.md`: schema v2, series table, unique key, generation rules, migration; remove "no recurrence fields".
- `ARCHITECTURE.md`: interface additions, the date-change slot, overview state, generation.
- `DESIGN.md`: header region and typography (drop the "This week" 24/32 style), the overview region, the due label on task rows, editor Due/Repeat/scope dialog, status as "pending" until verified.
- `IMPLEMENTATION_PLAN.md`: milestone step and migration tests.
- `AGENTS.md` Scope and the `CLAUDE.md` summary: active release now includes the milestone.
- `README.md`: only if commands change (not expected).

## 6. Verification, device checks, risks and rollback

**Cases the test writer can prepare after J1**

- **Recurrence (pure functions):**
  - Daily and weekly dates.
  - A weekly series starting Sat 26 Dec 2026 gives 2 Jan 2027.
  - A series across the 2027 European daylight-saving change (28 Mar) still gives Saturdays.
  - Catch-up window bounds; horizon cap; `until_date` respected.
- **Ordering:** equal due dates broken by `createdAt` then id; dated before undated before completed; completed overdue tasks sorted with the completed.
- **Labels:** today, future, past, a different year, and completed tasks not shown as overdue.
- **Robolectric migration:**
  - Build a v1 file from the `1.json` statements with raw SQL and `user_version=1`, add 3 tasks (completed, notes absent and present), open with the v2 builder and migration.
  - Room validates the schema. All fields are equal, due and series are null, and an equal-date ordering fixture is kept.
- **Robolectric repository:**
  - The cross-week due query: next week's task due today is returned, and this week's list doesn't include it.
  - `prepareOccurrences` run twice, or in parallel, inserts no extra rows.
  - A deleted occurrence is not regenerated.
  - Completing or reopening doesn't add rows.
  - Splitting and stopping keep completed and earlier occurrences.
  - Persistence after closing and reopening the database.
- **ViewModel (fake):**
  - Midnight rollover with a TestClock moves "today" and the overview, and Sunday to Monday follows the current week per the rule.
  - Overview: hidden on other weeks, ≤3 rows plus Show all, Overdue collapsed.
  - Completing from the overview makes one call.
  - Editing from the overview keeps the browsed week and shows no "Saved to…".
  - Week change keeps the due date and the reverse.
  - Scope prompts: a week-only change asks nothing; a Repeat change offers only "This and following".
  - Repeat with no due date opens the picker, and cancelling leaves None.
  - Recurring delete offers both scopes.
- **Header:** `onCurrentWeek` on the current week does nothing; the accessible name has and lacks the return action as expected.
- **Device harness:** update string references; optionally add header and overview checks at font scale 2.0.

**Required checks**
- `checkSharedSources`, `testAndroidHostTest`, `build` (lint, schema export) as listed in the README.
- CI's three required checks on the PR head.

**Emulator acceptance** (Pixel 8, Android 16)
1. **Upgrade in place:** install the current `main` APK, add tasks, install the branch APK over it without uninstalling, and check every task survives (AC-19).
2. **Cross-week deadline:** create a task assigned to next week and due today. Find it in today's overview, edit it, complete it, and check its week and both weeks' counts (AC-24).
3. **Saturday series:** set the device clock to a Saturday and create a weekly task due that day. Set the clock to Sunday and complete it. Browse to the next Saturday's week and check it appears exactly once. Also browse back and forth and relaunch (AC-27, AC-30).
4. Edit one occurrence with "This occurrence" (AC-28). Stop future repeats with Repeat set to None and "This and following" (AC-29).
5. Airplane mode, force-stop, relaunch: everything persists (AC-31).
6. Visual checks:
   - header and overview at 100% and 200% text, with zero due tasks and with many (more than 3, plus overdue);
   - the editor with the keyboard open (AC-17 still holds with the new rows);
   - screenshots of the current week, a different week and the recurring-task editor.
7. Time-zone change in Settings while the app is in the foreground updates "today".

Spoken TalkBack stays deferred.

**Risks**
- **Migration and exported schema mismatch** would crash on open for existing users. The Robolectric fixture test and the in-place upgrade check cover this.
- **Date-picker conversion.** Converting between UTC milliseconds and the local date can shift the date by one day. Unit-test the conversion.
- **Broadcast receiver flag.** Android 14 and later require an export flag on receivers registered from code. Use `ContextCompat.registerReceiver` with not-exported, which comes through androidx.core via activity.
- **ViewModel size** (already about 600 lines) grows further. Consider a small `EditorScheduling` helper without adding a new layer.
- **Generation in the write transaction** may delay week loads. The horizon bound limits this.
- **ISO date comparison in SQL** relies on 4-digit years. Acceptable.
- **Device harness** breaks on the changed header and dialog strings unless updated.

**Rollback**
- Once a device's database is v2, the older v1 APK cannot open it (Room refuses downgrades, and destructive fallback is banned). Going back means uninstalling, which loses local data, or shipping a fix forward.
- The owner has not started real use, so the risk is limited to test devices and emulators, but this belongs in the PR.
- Reverting the code before release is a plain git revert. `1.json` stays committed.

**Relevant paths**
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\prompts\001.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\` (TaskEntity, TaskDao, DayflowDatabase, TaskRepository, TaskOperations, TaskMapping)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\` (Task, TaskOrdering, WeekStart, TaskResults)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\` (WeeklyPlannerViewModel, PlannerUiState, PlannerRows, WeekLabels, WeeklyPlannerScreen, TaskEditorScreen, PlannerText)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\data\AndroidTaskStorage.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\MainActivity.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\1.json`
