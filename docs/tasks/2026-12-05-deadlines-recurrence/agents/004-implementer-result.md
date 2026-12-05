J1 is done. Every J1 signature compiled as the plan wrote it, the shared-code check passes, and all 326 existing host tests still pass. Nothing was staged or committed. I did not touch schema v2, the ViewModel, the UI or the docs.

## Changed paths
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Task.kt` (modified)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Recurrence.kt` (new)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\DayBoundary.kt` (new)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\EditorScope.kt` (new)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerUiState.kt` (modified)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskOperations.kt` (modified)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt` (modified)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt` (modified)

## Final J1 signatures (as written)
```kotlin
// task/Task.kt
@JvmInline value class SeriesId(val value: String) {
    override fun toString(): String = value
    companion object { fun random(): SeriesId }            // Uuid.random().toString()
}
enum class RepeatRule(val id: String) { DAILY("daily"), WEEKLY("weekly"); companion object { fun fromId(id: String): RepeatRule? } }
data class Occurrence(val seriesId: SeriesId, val occurrenceDate: LocalDate, val rule: RepeatRule, val seriesUntil: LocalDate?) {
    val repeatsAfter: Boolean get() = seriesUntil == null || seriesUntil > occurrenceDate
}
data class Task(/* existing 8 fields unchanged */, val dueDate: LocalDate? = null, val occurrence: Occurrence? = null) {
    val isRecurring: Boolean get() = occurrence?.repeatsAfter == true
}
data class TaskDraft(val title: String, val categoryId: String?, val notes: String?, val weekStart: WeekStart,
    val dueDate: LocalDate? = null, val repeat: RepeatRule? = null)
enum class ChangeScope { THIS_OCCURRENCE, THIS_AND_FOLLOWING }

// task/Recurrence.kt
const val CATCH_UP_DAYS: Int = 7
const val MAX_HORIZON_DAYS: Int = 366
fun occurrenceDates(rule: RepeatRule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate>
fun catchUpFloor(today: LocalDate): LocalDate
fun generationThrough(selected: WeekStart, current: WeekStart, today: LocalDate): LocalDate

// task/DayBoundary.kt  (Instant = kotlin.time.Instant, Duration = kotlin.time.Duration, TimeZone = kotlinx.datetime.TimeZone)
fun durationUntilNextLocalMidnight(now: Instant, timeZone: TimeZone): Duration

// planner/PlannerUiState.kt
data class EditorFields(val title: String, val category: Category, val notes: String, val week: WeekStart,
    val dueDate: LocalDate? = null, val repeat: RepeatRule? = null)
data class DeleteConfirmation(val taskId: TaskId, val title: String, val isRecurring: Boolean = false)

// planner/EditorScope.kt
enum class ScopeChoice { NONE, BOTH, FOLLOWING_ONLY }
fun initialRepeat(task: Task): RepeatRule?
fun saveScopeChoice(occurrence: Occurrence?, initial: EditorFields, edited: EditorFields): ScopeChoice
fun deleteScopeChoice(task: Task): ScopeChoice

// data/TaskOperations.kt
interface TaskOperations {
    fun observeWeek(weekStart: WeekStart): Flow<List<Task>>
    fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>>
    suspend fun prepareOccurrences(today: LocalDate, through: LocalDate)
    suspend fun createTask(draft: TaskDraft): CreateTaskResult
    suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): EditTaskResult
    suspend fun completeTask(id: TaskId): TaskChangeResult
    suspend fun reopenTask(id: TaskId): TaskChangeResult
    suspend fun deleteTask(id: TaskId, scope: ChangeScope = ChangeScope.THIS_OCCURRENCE): DeleteTaskResult
}
```

**Fake additions:**
- `val editScopes: MutableList<ChangeScope>`
- `val deleteScopes: MutableList<ChangeScope>`
- `val preparedRequests: MutableList<Pair<LocalDate, LocalDate>>`
- `var prepareGate: CompletableDeferred<Unit>?`
- `val prepareFailures: ArrayDeque<Throwable>`
- `testTask(...)` gained `dueDate: LocalDate? = null, occurrence: Occurrence? = null`.
- Synthetic series ids look like `SeriesId("series-0001")`.

## Deviations and interpretations
1. **No signature changes needed.** `@JvmInline` already works in commonMain (`TaskId` uses it), and the kotlinx-datetime 0.8.0 names all resolved. No `java.*` imports.
2. **Small additions for consistency:**
   - `SeriesId.toString()` returns the raw value, like `TaskId`.
   - The plan says `preparedRequests` is a `List`; I made it a `MutableList`, following the fake's existing `deletedIds` pattern.
   - `testTask` has the two new optional parameters.
   - The test writer owns these from now on.
3. **Repository before steps 2–3:**
   - `observeUnfinishedDueThrough` and `prepareOccurrences` are `TODO()`.
   - Create and edit check the "repeat needs a due date" rule, but still store only the v1 columns. That means `dueDate` and `repeat` are **silently dropped** until schema v2 lands. Nothing can reach this yet, because the ViewModel never sends those fields.
   - The `scope` parameter is accepted and ignored.
   - Kotlin doesn't allow overrides to repeat default values, so the overrides inherit them. Existing calls like `repository.editTask(id, draft)` still compile.
4. **Interpretations in the fake that step 3 should match** (the plan doesn't spell these out):
   - **Order of checks.** The "repeat needs a due date" check runs right after the call is recorded, before the gate, the queued failures, the scripted rejections and validation. The "This occurrence can't change the repeat" check runs after the row is read, because it needs the stored task.
   - **"This and following" with no series-wide change.** If title, category, notes, due date and rule are all the same, the fake only updates the row: a change to the week alone saves, and no change at all returns `TaskUnchanged`. It doesn't split or create a new series.
   - **One-off becoming recurring.** The row moves to a new synthetic series anchored at its due date. A task whose series has stopped is treated the same way.
   - **Precedence in `saveScopeChoice`.** A change to the repeat wins over other field changes and gives FOLLOWING_ONLY. Fields are compared as typed, without trimming.

## Checks (sole check slot)
- **Command:** `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest --console=plain`, run from `c:\Users\mmiha\Programming\Dayflow\apps\mobile` in Git Bash on Windows 11.
- **Result:** exit 0, BUILD SUCCESSFUL in 55s. 23 result files, 326 tests, 0 failures, 0 errors, 0 skipped. That is the same count the README records.
- **Results:** `apps/mobile/composeApp/build/test-results/testAndroidHostTest/`
- **Full log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\j1-check.log`
- No compiler warnings came from commonMain or the fake; the only warnings are the existing opt-in ones in planner tests. The Room schema output is unchanged.
- **NOT RUN:**
  - The device-harness compile (`assembleAndroidDeviceTest`) and `build` with lint. The device harness uses `FakeTaskOperations`, but my changes to it only add members.
  - No fingerprint or manifest was recorded.

## Next action
The coordinator can join J1 and hand these signatures to the test writer. Then resume me for steps 2–5: schema v2 and migration, the repository (replacing the `TODO()`s and the dropped `dueDate`/`repeat`), the ViewModel, and the UI.
