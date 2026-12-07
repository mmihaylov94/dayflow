# Implementer A, slice 0 (contracts): report

Slice 0 is finished and all three checks pass. I did not commit, push or switch branches, and I did not touch Room entities, DAOs, migrations, schema JSON, `App.kt`, `androidApp` or `AndroidTaskStorage.kt`. That last file needed no change because nothing in it calls `createTask` or `editTask`. Paths below are relative to `apps/mobile/composeApp/src/`.

## Check results (run once each after the last edit, from `apps/mobile`)

| Command | Exit | Result |
|---|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest --continue` (`android-host-tests`) | 0 | 1414 tests, 0 failures, 0 errors, 0 skipped (from the XML reports). `IsoWeekNumberTest` ran. |
| `./gradlew.bat :composeApp:checkSharedSources` (`android-shared-check`) | 0 | BUILD SUCCESSFUL. Gradle marked it up to date, so it was not re-executed in this invocation. |
| `./gradlew.bat :composeApp:compileAndroidDeviceTest` | 0 | Device-test sources compile. No device or emulator run. |

An earlier host-test run had 13 failures. They were all expected: 6 category-order tests and 7 tests that depended on the repository generating the created task's ID. All are fixed below.

## Final contract signatures

```kotlin
// task/Task.kt
enum class RepeatRule(val id: String) { DAILY("daily"), WEEKLY("weekly"), WEEKDAYS("weekdays"); ... fromId(id) }
data class RepeatSchedule(val rule: RepeatRule, val weekdays: Set<DayOfWeek> = emptySet()) {
    init { require((rule == RepeatRule.WEEKDAYS) == weekdays.isNotEmpty()) { ... } }
}
data class Occurrence(
    val seriesId: SeriesId, val occurrenceDate: LocalDate, val rule: RepeatRule, val seriesUntil: LocalDate?,
    val chainContinues: Boolean = false, val chainActiveAfter: Boolean = false,
    val weekdays: Set<DayOfWeek> = emptySet(),   // same invariant, enforced in init
) { val schedule: RepeatSchedule get() = RepeatSchedule(rule, weekdays) ... }
data class TaskDraft(..., val repeat: RepeatSchedule? = null, ...)   // "repeat needs dueDate" kept

// task/TaskInputValidation.kt (ordinal = validation order, AC-TF17)
enum class TaskInputField { TITLE, CATEGORY, NOTES, CHECKLIST, WEEK, WEEKDAYS, DUE_DATE, REMINDER }
data object TaskInputError.RepeatNeedsWeek   // field WEEK
data object TaskInputError.NoWeekdays        // field WEEKDAYS

// data/TaskOperations.kt
suspend fun createTask(draft: TaskDraft, today: LocalDate, id: TaskId): CreateTaskResult
suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE, today: LocalDate): EditTaskResult

// data/EditorDraftStore.kt (new)
interface EditorDraftStore { suspend fun load(): EditorDraft?; suspend fun save(draft: EditorDraft); suspend fun clear() }
enum class EditorReturn(val id: String) { WEEK, INBOX, PROFILE, REVIEW, HISTORY, LISTS, LIST_DETAIL("list_detail"), DETAIL; fromId(id): EditorReturn? }
enum class EditorDraftTab(val id: String) { WEEK, INBOX, PROFILE; fromId(id) }
data class EditorDraft(
    val targetTaskId: TaskId?, val newTaskId: TaskId?, val editorReturn: EditorReturn, val detailReturn: EditorReturn?,
    val listId: ListId?, val tab: EditorDraftTab, val viewedWeek: WeekStart, val title: String, val category: Category,
    val notes: String, val contentMode: TaskContentMode, val weekStart: WeekStart?, val dueDate: LocalDate?,
    val repeatRule: RepeatRule?, val weekdays: Set<DayOfWeek>, val reminderAt: LocalDateTime?, val moreExpanded: Boolean,
    val initialCategory: Category, val initialWeekStart: WeekStart?, val updatedAt: Instant, val items: List<ChecklistDraftItem>,
)

// planner/WeekRangeFormat.kt (new; interface only)
interface WeekRangeFormat {
    fun format(week: WeekStart): String
    fun formatForDisplay(week: WeekStart): String
    fun describe(week: WeekStart): String
    fun monthTitle(year: Int, month: Month): String
}

// task/WeekStart.kt
fun isoWeekNumber(week: WeekStart): Int

// task/Category.kt: WORK_TASKS, PERSONAL_DEVELOPMENT, FITNESS, EVENTS, SHOPPING, RANDOM (IDs unchanged)

// planner/PlannerUiState.kt
TaskEditorState.newTaskId: TaskId? = null   // set when a new-task editor opens
```

**Category ordinal:** it is not persisted anywhere. `Category.ordinal` is used only for the in-memory sort in `TaskOrdering.kt`. Room stores `category_id` strings, and no SQL orders by category.

## Changed files

**Contracts (main):**
- `commonMain/.../task/Task.kt`: `WEEKDAYS`, `RepeatSchedule` and its invariant, `Occurrence.weekdays`/`.schedule`, `TaskDraft.repeat` type, precondition KDoc.
- `commonMain/.../task/TaskInputValidation.kt`: the three new fields and two new errors. They are not wired into validation, so behaviour is unchanged.
- `commonMain/.../task/Category.kt`: display order.
- `commonMain/.../task/WeekStart.kt`: `isoWeekNumber`.
- `commonMain/.../data/TaskOperations.kt`: new signatures and contract text.
- `commonMain/.../data/EditorDraftStore.kt` (new): interface and model.
- `commonMain/.../planner/WeekRangeFormat.kt` (new): interface.

**Call sites (main):**
- `commonMain/.../data/TaskRepository.kt`:
  - `createTask` stores the supplied `id`. Occurrence rows still use the constructor's `newTaskId`.
  - `today` is accepted and ignored.
  - Schedule-aware comparison in the "This occurrence" precondition.
  - Temporary WEEKDAYS precondition (see deviations).
- `commonMain/.../planner/WeeklyPlannerViewModel.kt`:
  - `openEditor` sets `newTaskId = TaskId.random()` for `EditorTarget.New`.
  - `startSave` passes `uiState.today` and `newTaskId`, so a retry reuses the same ID.
- `commonMain/.../planner/PlannerUiState.kt`: `toDraft` wraps the rule in `RepeatSchedule`; adds the `newTaskId` field.

**Outside the listed files, needed only because the new enum cases broke exhaustive `when`s:**
- `commonMain/.../task/Recurrence.kt`: `stepDays` WEEKDAYS branch throws `UnsupportedOperationException`. Unreachable because of the write precondition. A1 replaces it.
- `commonMain/.../planner/PlannerText.kt`:
  - WEEKDAYS branches in `repeatsLabel`, `repeatName` and `repeatRuleText`.
  - `inputErrorMessage` for the two new errors, using the prototype's wording: "Choose a week for this repeating task." and "Choose at least one weekday."
- `commonMain/.../planner/TaskEditorScreen.kt` (a Compose screen): the focus `when` maps WEEK, WEEKDAYS and REMINDER to the existing Due date target, with a comment. Nothing reports those fields yet. B2 gives each its own target.

**Test support:**
- `commonTest/.../testing/FakeTaskOperations.kt`:
  - Uses the supplied ID and throws if it already exists, matching the repository.
  - Records `saveTodays` and `createIds`.
  - Schedule comparisons and the same WEEKDAYS precondition.
  - The `task-000N` ID counter is removed.
- `commonTest/.../testing/TestClock.kt`: added `fun Clock.today(zone: TimeZone = TimeZone.UTC): LocalDate`. This is what tests pass as `today`.
- `androidHostTest/.../data/RecurrenceTestSupport.kt` and `TrialReadinessTestSupport.kt`:
  - `harness.create` and `createInbox` pass `harness.idFactory()` as the create ID, so existing ID-ordering tests keep control of IDs.
  - Draft helpers wrap `RepeatRule` in `RepeatSchedule`.
  - `onGrid` gets a WEEKDAYS branch.
- `commonTest/.../task/IsoWeekNumberTest.kt` (new): covers 2020-W53, 2021-W52, 28 Dec 2026 = W53, 3 Jan 2027 = W53, 4 Jan 2027 = W1, Dec 2026 rows = W49–53, and the 2026 week 1 that starts in December 2025.

**Tests:**
- **Every call site gets `today` (and an ID for creates):** a script rewrote 262 calls across 33 files, plus manual edits. `today` comes from the test's own clock: `clock.today()`, `harness.clock.today()` or `h.clock.today(h.zone)`. Create IDs are `TaskId.random()`, or the harness `idFactory()` as above.
- **Repeat values wrapped:** `RepeatRule.X` passed as `TaskDraft.repeat` became `RepeatSchedule(RepeatRule.X)`, and the `draftOf` helpers use `?.schedule` or `initialRepeat(task)?.let(::RepeatSchedule)`.
- **Changed because creates now take the caller's ID:** in `TaskRepositoryTest`:
  - `createGeneratesExactlyOneIdPerCreatedTask` is replaced by `createStoresTheCallersIdAndGeneratesNone`.
  - The colliding-ID test now passes the same ID twice.
  - `observeWeekReturnsStableOrder` passes fixed IDs directly and uses the new category order.
- **Category-order expectations updated:** `CategoryTest`, `TaskGroupingTest`, `PlannerRowsTest`, `WeeklyPlannerWeekNavigationTest`, `TaskOrderingDueDateTest`, `TaskOrderingTest`.
- **`androidDeviceTest/.../RetryAcceptanceTest.kt`:** it asserted the fake's old `TaskId("task-0001")`. It now reads the ID from `createIds` and also checks that the retry sent the same ID. I compiled this file but did not run it.

## Deviations from the plan
1. **`CompactRowAcceptanceTest` was not changed.** It has no category-order assertion. Only `RetryAcceptanceTest` in the device tests depended on the contract.
2. **Temporary WEEKDAYS write precondition.** It is in the repository and the fake, and documented on `TaskDraft` and `TaskOperations`. A WEEKDAYS draft is rejected with `IllegalArgumentException` before any write. Without it, a weekday series would be stored without its days (there is no column yet) and would then fail the `Occurrence` invariant when read back. A1 removes it with schema v7.
3. **`editTask` keeps the `scope = THIS_OCCURRENCE` default** in front of `today`, so calls without a scope use the named argument `today =`.
4. **The draft keeps `repeatRule` and `weekdays` separately**, not as a `RepeatSchedule`. The editor can hold "Choose days" with no day selected, which the invariant forbids.
5. **The ViewModel passes `uiState.today` without calling `syncToday()` first.** Calling it would change behaviour around midnight, which this slice must avoid. B2 should add the call (revision 002 asks for it).
6. **The `seriesStart(...)` helper signature (revision 002 section 7) was not added.** The slice 0 brief does not list it. A1 owns it in `Recurrence.kt`.

## Notes for A1
- Remove the WEEKDAYS precondition and the `repeat needs dueDate` precondition in `TaskRepository.requireDraftPreconditions` and `FakeTaskOperations.requireRepeatHasDueDate`. Also remove the `stepDays` WEEKDAYS throw and the `onGrid` WEEKDAYS `error` in `RecurrenceTestSupport.kt`.
- `TaskMapping` still builds `Occurrence` with empty weekdays. Read `task_series.weekdays` there.
- `Occurrence.repeatsAfter` and `nextOccurrenceDate` need the schedule.
- `today` reaches `createTask`/`editTask` in the repository but is unused.
- Test `today` values come from each test's clock. The `RepositoryHarness` clock starts on Sat 5 Dec 2026. Many Daily-series tests create series in earlier or current weeks, so the series-start rule will change their expectations as plan section B predicts.
- `createTask` now honours the caller's ID. The repository's `newTaskId` constructor generator is used only for occurrence rows.

## Notes for B1 and B2
- `WeekRangeFormat` is an interface only. There is no English fallback object, no CompositionLocal and no Android actual. B1 owns those. Per revision 003, the English double goes in `commonTest/.../testing/`.
- `TaskEditorState.newTaskId` already holds the pre-generated ID. B2 should store it in `EditorDraft.newTaskId`.
- B2 must produce `NoWeekdays` from editor state before building a `RepeatSchedule`, because the constructor throws for WEEKDAYS with no days. It must also replace the placeholders in `PlannerText` and the `TaskEditorScreen` focus mapping.
- `FakeTaskOperations.saveTodays` and `createIds` are available for assertions.

**Limitations:** no device or emulator tests were run, and `android-build` was not run because the brief does not require it for slice 0. The task audit files under `docs/tasks/` were not touched by me.
