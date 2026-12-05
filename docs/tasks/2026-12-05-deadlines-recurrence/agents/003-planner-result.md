# Plan revision 002 (final)

Revision 002 is final and settles the J1 interface. No owner question remains. Your answers U-1 to U-4 are folded in, together with critique findings F-1 to F-12 as you disposed them. Sections 1, 2, 3a, 3b rows AC-19 to AC-23, AC-26 and AC-31, 3c Labels, 3c Header and 3c Delete dialog, the step order in section 5, and the docs list (plus the U-3 and U-4 wording below) stay in force from revision 001. Section 4 is closed: U-1 to U-4 match the revision 001 recommendations.

## Change summary

- **Splits (F-1):** when a series is created, a one-off task becomes recurring, or a series is split, the current row moves to the new series. Its occurrence date becomes the new anchor, which is its due date. The new series starts generating from that anchor.
- **Where the 7-day window applies (F-2):** only when filling in missed dates for a series. A split regenerates from the new anchor up to where the old series had already generated, so missed history is never dropped.
- **No "today" in create and edit (F-3):** they write only the current row. The ViewModel then calls `prepareOccurrences` after a successful recurring save.
- **Generation failures (F-4):** caught on their own. The week and the due list still load, and the next trigger retries.
- **Stopped series (F-5):** an occurrence whose series stopped at or before it shows Repeat as None and asks no scope question.
- **Midnight timer (F-6):** runs in `viewModelScope`, using a pure helper that can be unit-tested.
- **Week placement tests (F-7):** a Robolectric test checks which week an occurrence lands in across the year boundary and the daylight-saving change.
- **"Saved to…" (F-8):** shows only when the saved week differs from the browsed week and the task is new or its week changed.
- **Generation transaction (F-9):** one transaction that touches only series that need it.
- **Fake (F-10):** stays minimal and records the scopes it receives. The scope decision is one shared pure helper, so the ViewModel tests stay meaningful.
- **Header (F-11):** on the current week the range has no click semantics.
- **Migration (F-12):** the implementer chooses AutoMigration or a hand-written Migration. The v1-fixture migration test is required either way.
- **Duplicate I found while revising:** a later occurrence completed early, of the same series, would be regenerated as a second row by a rename-only split. Completed later rows that fall on the new schedule now move to the new series, and the unique index then skips their dates.
- **Repeat without a due date:** now a repository precondition instead of a new validation error. The UI cannot produce it.

## 3c (revised parts)

### Schema v2

The table definition is unchanged from revision 001. Only the meaning of `occurrence_date` is corrected:

- `occurrence_date` is the row's key within its series.
- It does not change when this occurrence alone is edited.
- It is reassigned only when the row moves to a new series (create, one-off to recurring, split). It then equals the new anchor, which is the row's due date.

**Migration (F-12):**
- The implementer uses `AutoMigration(1, 2)` if the configured Room 2.8.5 KMP/KSP setup supports it. Otherwise it writes `Migration(1, 2)` with SQL that matches `2.json` exactly.
- No destructive fallback, in either case.
- The Robolectric v1-fixture test is mandatory.

### Generation (`prepareOccurrences(today, through)`)

- **Which series qualify:** one immediate write transaction selects only series where `generated_through < min(:through, COALESCE(until_date, :through))`. When none qualify, nothing is written, so Room does not re-run the week or due queries.
- **Dates generated per series:**
  - `lower = max(generated_through, today − 7 days)`, exclusive. The earliest generated date is today − 6, which is the 7-day window (U-1).
  - `upper = min(through, until_date ?: through)`.
  - Every grid date in `(lower, upper]` is inserted with `INSERT OR IGNORE`.
- **Each new row:** title, category and notes from the series; `week_start = WeekStart.containing(d)`; `due_date = occurrence_date = d`; `created_at = updated_at = now`; not completed.
- **After inserting:** set `generated_through = upper`.
- **Missed dates:** dates skipped by the 7-day window are never stored.
- **Where the window applies:** only here. It is never used by create, edit, split or delete.
- **Callers:**
  - `through` comes from `generationThrough(selected, current, today)`, which is `min(max(selected.endDate, current.next().endDate), today + 366 days)`.
  - The ViewModel calls it at start-up, on every week selection, on every date-change check, and after every successful save whose result `isRecurring`.

### Series operations

Every operation below runs in one immediate write transaction. "Later" means `occurrence_date >` this row's occurrence date within the same series.

**Create with repeat**
- `require(dueDate != null)`.
- Insert the series: `anchor = generated_through = dueDate`, `until = null`, with the draft as template.
- Insert the row: `week = draft.weekStart`, `due = occurrence_date = dueDate`.
- No further generation (F-3).

**Edit a task that does not repeat** (no series, or its series stopped at or before it), with `repeat == null`
- Plain update of title, category, notes, week and due.
- Any link to the stopped series is kept, as history.
- Scope is ignored.

**Edit a task that does not repeat, adding a repeat** (one-off to recurring)
- New series with `anchor = generated_through = dueDate`.
- The row moves to `(newSeries, occurrence_date = dueDate)` with the draft's fields.
- Scope is ignored.

**Edit an occurrence, "This occurrence"**
- `require(draft.repeat == rule)`.
- Update this row's title, category, notes, week and due.
- `occurrence_date` and the series stay as they are.

**Edit an occurrence, "This and following", with `repeat == null`** (stop)
- `until_date = this occurrence's date`.
- Delete later unfinished rows.
- Update this row.
- Completed rows are kept.

**Edit an occurrence, "This and following", with a repeat** (split)
1. Old series: `until_date = this occurrence's date − 1 day`. Remember its `generated_through` as `G`.
2. Delete later *unfinished* rows of the old series. That includes ones you edited individually (U-2).
3. Create the new series `N` with `anchor A = draft.dueDate` and the draft as template.
4. Move this row to `(N, A)` with the draft's fields. Its week is `draft.weekStart`.
5. Move later *completed* rows of the old series whose occurrence date falls on N's grid to `N`. Their fields and completion are unchanged.
6. Insert, with `INSERT OR IGNORE`, every N grid date in `(A, max(A, G)]`. No 7-day floor here (F-2).
7. Set `N.generated_through = max(A, G)`.

**No-op rule.** A "This and following" edit with no change to the fields, due date or rule writes nothing and returns `TaskUnchanged`, as D-17 requires.

**Deletes**
- "This occurrence", or a task that does not repeat: delete the row physically. The high-water mark stops it coming back.
- "This and following": `until_date = this occurrence's date − 1 day`, then delete this row and later unfinished rows. Completed later rows are kept.

### Domain, J1 types (all in `commonMain`)

```kotlin
// task/Task.kt  (existing fields unchanged; new ones appended with defaults so current call sites compile)
@JvmInline value class SeriesId(val value: String) { companion object { fun random(): SeriesId } }

enum class RepeatRule(val id: String) {
    DAILY("daily"), WEEKLY("weekly");
    companion object { fun fromId(id: String): RepeatRule? }
}

data class Occurrence(
    val seriesId: SeriesId,
    val occurrenceDate: LocalDate,
    val rule: RepeatRule,
    val seriesUntil: LocalDate?,
) {
    /** False once the series was stopped at or before this occurrence (F-5). */
    val repeatsAfter: Boolean get() = seriesUntil == null || seriesUntil > occurrenceDate
}

data class Task(
    /* id, title, category, notes, weekStart, createdAt, updatedAt, completedAt as today */
    val dueDate: LocalDate? = null,
    val occurrence: Occurrence? = null,
) { val isRecurring: Boolean get() = occurrence?.repeatsAfter == true }

data class TaskDraft(
    val title: String, val categoryId: String?, val notes: String?, val weekStart: WeekStart,
    val dueDate: LocalDate? = null,
    val repeat: RepeatRule? = null,          // precondition: repeat != null implies dueDate != null
)

enum class ChangeScope { THIS_OCCURRENCE, THIS_AND_FOLLOWING }

// task/Recurrence.kt  (pure)
const val CATCH_UP_DAYS: Int = 7
const val MAX_HORIZON_DAYS: Int = 366
/** Grid dates d of (rule, anchor) with after < d <= through, ascending; anchor is on the grid. */
fun occurrenceDates(rule: RepeatRule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate>
/** Exclusive lower bound for catch-up: today − CATCH_UP_DAYS. */
fun catchUpFloor(today: LocalDate): LocalDate
fun generationThrough(selected: WeekStart, current: WeekStart, today: LocalDate): LocalDate

// task/DayBoundary.kt  (pure, F-6)
/** Time until the start of the next local day in [timeZone]; uses atStartOfDayIn, so a skipped midnight resolves to the first valid instant. */
fun durationUntilNextLocalMidnight(now: Instant, timeZone: TimeZone): Duration
```

```kotlin
// planner/PlannerUiState.kt  (additions)
data class EditorFields(
    val title: String, val category: Category, val notes: String, val week: WeekStart,
    val dueDate: LocalDate? = null,
    val repeat: RepeatRule? = null,
)
data class DeleteConfirmation(val taskId: TaskId, val title: String, val isRecurring: Boolean = false)

// planner/EditorScope.kt  (pure, F-10)
enum class ScopeChoice { NONE, BOTH, FOLLOWING_ONLY }
/** Repeat shown in the editor for [task]: its rule while it repeats after this occurrence, else null (F-5). */
fun initialRepeat(task: Task): RepeatRule?
/**
 * NONE: no occurrence, or !repeatsAfter (F-5), or only week changed / nothing changed.
 * FOLLOWING_ONLY: repeat differs from initial.repeat.
 * BOTH: title, category, notes or dueDate differ.
 */
fun saveScopeChoice(occurrence: Occurrence?, initial: EditorFields, edited: EditorFields): ScopeChoice
fun deleteScopeChoice(task: Task): ScopeChoice   // BOTH if task.isRecurring else NONE
```

### Interface, J1 (settled)

```kotlin
interface TaskOperations {
    fun observeWeek(weekStart: WeekStart): Flow<List<Task>>                       // TaskDisplayOrder (revised)
    /** Unfinished tasks with dueDate <= [date], any assigned week; ordered dueDate, createdAt, id. */
    fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>>
    /** Idempotent; writes nothing when no series needs generation. Throws on storage failure. */
    suspend fun prepareOccurrences(today: LocalDate, through: LocalDate)
    /** Writes the task (and its series when draft.repeat != null) only; no further generation. */
    suspend fun createTask(draft: TaskDraft): CreateTaskResult
    /** Scope applies only when the stored task isRecurring; see Series operations. */
    suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): EditTaskResult
    suspend fun completeTask(id: TaskId): TaskChangeResult
    suspend fun reopenTask(id: TaskId): TaskChangeResult
    suspend fun deleteTask(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): DeleteTaskResult
}
```

- **Preconditions** (`IllegalArgumentException`, thrown before any write):
  - a repeat without a due date;
  - "This occurrence" with a changed repeat on a recurring task.
- **Result types:** unchanged.
- **Time zone:** the repository never reads one.

### Minimal fake (F-10)

`FakeTaskOperations` implements the J1 interface with row-level effects only:
- **Creating with a repeat:** creates one row with `Occurrence(SeriesId("series-000n"), due, rule, null)`.
- **"This occurrence" edits:** update the row.
- **"This and following" edits:**
  - with a repeat: update the row and move it to a new synthetic series at its due date;
  - with `repeat == null`: update the row and set `seriesUntil` to its occurrence date.
- **`deleteTask`:** removes only the target row.
- **`prepareOccurrences`:** generates nothing. It records each call in `preparedRequests: List<Pair<LocalDate, LocalDate>>`, and supports `prepareFailures: ArrayDeque<Throwable>` and `prepareGate`.
- **Recording:** `editScopes` and `deleteScopes` record the scope passed in each call.
- **Preconditions:** the same as the repository.
- **Series-wide effects:** proved only by the Robolectric tests.

### ViewModel

**When generation runs**
- `prepare()` starts its own `viewModelScope` coroutine with `prepareOccurrences(uiState.today, generationThrough(...))`.
- Failures other than cancellation are caught and ignored, and the next trigger retries (F-4).
- It runs alongside the week and due observations without blocking them. Room re-emits once generation commits.
- It is called at start-up, from `selectWeek` (including when the range is tapped on the current week), from `onDateMayHaveChanged`, and from `onSaved` when the saved task `isRecurring` (F-3).

**Midnight timer (F-6)**
- `midnightJob = viewModelScope.launch { delay(durationUntilNextLocalMidnight(clock.now(), timeZone())); onDateMayHaveChanged() }`.
- `onDateMayHaveChanged` cancels and restarts it, which covers time-zone changes too.

**`onDateMayHaveChanged()`**
1. Recompute `today` and the current week.
2. If the selected week was the old current week and no editor, dialog or category sheet is open, select the new current week.
3. Restart the due observation for the new `today` and reset the overview expansion flags.
4. Run `prepare()` and restart the midnight timer.
5. If nothing changed, only `prepare()` and the timer restart run.

**Due overview**
- Has its own request counter.
- A failure gives `DueOverviewState.Failed`, which `retryDueOverview()` re-observes.

**"Saved to…" (F-8)**
- Shown when `saved.weekStart != selectedWeek` and the task is new or `saved.weekStart != editor.initial.week`.
- Otherwise, if the saved week is the browsed week, the category expands and the task is revealed as today.
- Otherwise the editor closes quietly.

**Scope prompts**
- `save()` calls `saveScopeChoice(...)`:
  - NONE: save with "This occurrence";
  - BOTH: the prompt offers both scopes;
  - FOLLOWING_ONLY: the prompt offers only "This and following".
- `chooseSaveScope(scope)` passes the chosen scope to `editTask`.
- The editor opens with `repeat = initialRepeat(task)`.
- List and editor deletes use `deleteScopeChoice`. `confirmDelete(scope)` and `confirmEditorDelete(scope)` pass the scope through.

The other actions from revision 001 stay as listed.

### Platform hook

- `App(tasks, backHandler, dateChangeEffect: PlatformDateChangeEffect = { })`, with `typealias PlatformDateChangeEffect = @Composable (onChange: () -> Unit) -> Unit`. The default is a no-op, so the device harness keeps compiling.
- `MainActivity` calls `onChange` on lifecycle ON_RESUME and from a not-exported receiver for `ACTION_TIMEZONE_CHANGED`, `ACTION_TIME_CHANGED` and `ACTION_DATE_CHANGED`.
- There is no midnight timer in composables anymore.

### Header (F-11)

- On the current week, the range is a heading with no `clickable` and no role. Its accessible name is "{range}, current week".
- Away from the current week, it is `clickable(role = Button, onClickLabel = "Return to current week")` and shows the return icon.

### Editor

- The field order and the end-of-form trash placement are confirmed (U-3). The D-30 C7 wording changes in DECISIONS.md and V1_SPEC.
- Clear is disabled while a repeat is set.
- An occurrence of a stopped series shows Repeat as None.

## 3b rows that change

| ID | Revised criterion |
| --- | --- |
| AC-18 | As in revision 001, plus: on the current week the range has no click action in its semantics, and its spoken name is "{range}, current week". |
| AC-24 | As in revision 001, plus: saving an edit opened from the overview, without changing the week, closes quietly and keeps the browsed week. "Saved to…" appears only for a new task, or when the week changed to one other than the browsed week. |
| AC-25 | Local midnight (the ViewModel timer), resume and a time-zone change recompute today, the overview, labels and the return icon, and run generation. A view on the old current week follows to the new one only when no editor, dialog or sheet is open. No task's week or deadline changes. |
| AC-27 | As in revision 001, plus: a weekly series anchored Sat 26 Dec 2026, prepared with today = 27 Dec 2026, puts exactly one occurrence in the week of 28 Dec 2026, due 2 Jan 2027. A series across 28 Mar 2027 keeps one occurrence per Saturday. |
| AC-28 | As in revision 001, plus: a "This and following" change of the due date from Saturday to Sunday leaves exactly one row for this occurrence, now in the new series with occurrence date Sunday. Every later generated occurrence is a Sunday. Earlier unfinished occurrences, including those older than 7 days, are kept. |
| AC-29 | As in revision 001, plus: after a stop, reopening the kept occurrence shows Repeat as None, and saving it asks no scope question. |
| AC-30 | As in revision 001, plus: a split never produces two rows for the same series and date, and an occurrence completed early is not duplicated by a rename-only split. If generation fails, the week and the due list still load, and the next trigger generates. |

## 5. Ownership (revised)

The default is still one implementer, with a test writer working in parallel from J1.

**J1 commit (implementer):**
- `task/Task.kt`, `task/Recurrence.kt` and `task/DayBoundary.kt` (all with implementations, since they are small and pure);
- `planner/EditorScope.kt`;
- the additions to `EditorFields` and `DeleteConfirmation`;
- `data/TaskOperations.kt`;
- `TaskRepository` overrides that compile, where new methods may still be `TODO()`;
- the minimal `FakeTaskOperations`.

The build must compile and the existing tests must still pass.

**After J1, implementer** owns `commonMain/**`, `androidMain/**`, `androidApp/**`, `schemas/2.json`, and the docs if no separate doc writer is assigned.
- It keeps the symbols the existing tests use until J2: `relativeWeekLabel`, `describeWeekHeading`, the old header strings in `PlannerText`, and the old dialog paths.

**After J1, test writer** owns `commonTest/**` (including `FakeTaskOperations` and `TestClock`), `androidHostTest/**` and `androidDeviceTest/**`.
- The implementer asks the test writer for any fake changes instead of editing it.

**J2:** the implementer finishes steps 2 to 5 and hands over the list of symbols to remove.
- The test writer updates the existing tests (WeekLabels, PlannerText, header and dialog strings in the device harness) and runs the suites.
- Writes are frozen during the parallel checks. Fixes happen after the join.
- The implementer then deletes the obsolete symbols.

**J3:** required checks and emulator acceptance, as in revision 001.

## 6. Tests added (on top of revision 001)

**Pure (commonTest)**
- `durationUntilNextLocalMidnight`:
  - Europe/London from 2027-03-28T00:30 local gives 22h30m;
  - a zone where midnight is skipped (America/Santiago, 2026-09-06) gives the first valid instant.
- `occurrenceDates`: inclusive and exclusive bounds; the anchor is included when `after < anchor`.
- `catchUpFloor`; `generationThrough`, including the 366-day cap.
- `saveScopeChoice`: NONE for a week-only change, nothing changed, no occurrence, or a stopped series; FOLLOWING_ONLY for a repeat change; BOTH for title, category, notes or due changes.
- `initialRepeat` and `deleteScopeChoice`.

**Robolectric repository**
- Week placement across the year boundary (AC-27) and the daylight-saving change.
- Split Saturday to Sunday: exactly one row for this occurrence, then only Sundays (F-1).
- A split from an occurrence three weeks overdue keeps or regenerates every unfinished date down to the old `generated_through`, with no gap before today − 6 (F-2).
- A rename-only split with a later occurrence completed early: one row on that date, still completed.
- After a stop, the row's `repeatsAfter` is false and later unfinished rows are gone.
- Create and one-off-to-recurring write exactly one row with `generated_through == anchor`.
- `prepareOccurrences` with nothing to generate writes nothing: a recorder on `observeWeek` gets no re-emission (F-9).
- Missed dates older than 7 days are not generated; dates stored before the absence are kept.
- Migration fixture test (mandatory).

**ViewModel (fake)**
- A successful recurring create or split records one `prepareOccurrences(today, through)` call after the save. A non-recurring save records none (F-3).
- A failing `prepareOccurrences` still gives a loaded week and due list, and the next navigation records a new call (F-4).
- Midnight: TestClock at 23:59:30, then advanced to 00:00:00 plus `advanceTimeBy(30.seconds)`, updates `today` and the overview and restarts the timer (F-6).
- The current week follows only when no editor or dialog is open.
- Scope prompts follow `saveScopeChoice`, and `editScopes` and `deleteScopes` record the chosen scope (F-10).
- A stopped occurrence opens with Repeat as None and saves with no prompt (F-5).
- "Saved to…": an overview edit without a week change is quiet; a move to a non-browsed week shows it; a new task saved to another week shows it; an edit moved into the browsed week reveals with no message (F-8).
- Header: no click semantics on the current week (F-11). Check this with a device-harness semantics assertion, since host state tests cannot see it.

The emulator steps, risks and rollback from revision 001 are unchanged.

**Main file paths**
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\decisions.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\agents\002-critic-result.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskOperations.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt`
