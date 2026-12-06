I've implemented implementer A's data-layer and wiring slice, and my files compile. The Room KSP step ran cleanly and exported `5.json`, and `checkSharedSources` passed. The full `:composeApp:compileAndroidMain` fails, but only in implementer B's in-progress `App.kt`. Its two `when` blocks (lines 152 and 177) don't handle the new `Lists` destination yet. The compiler reported no other errors or warnings in `data/` or `lists/`. My files have not passed code generation yet, because the build stops at B's `App.kt` errors first.

**Changed and new files**
- New, all under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`:
  - `lists\ListModels.kt`, `lists\ListValidation.kt`, `lists\ListResults.kt`
  - `data\ListOperations.kt`, `data\ListEntities.kt`, `data\ListDao.kt`, `data\ListMapping.kt`, `data\ListRepository.kt`
- Edited:
  - `data\DayflowDatabase.kt`: version 5, the four new tables, `AutoMigration(from = 4, to = 5)` and `listDao()`.
  - `data\TaskDao.kt`: new `observeAll()`, which returns every task.
  - `data\TaskRepository.kt`: the `deleteTask` detach (`#9`). It runs in both branches, inside the same transaction, before the row is deleted. There is no sweep in `editTask`.
- Edited outside commonMain:
  - `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidMain\kotlin\app\dayflow\data\AndroidTaskStorage.kt`: adds `class DayflowStorage internal constructor(val tasks: TaskRepository, val lists: ListRepository)` and `fun createDayflowStorage(context: Context, clock: Clock = Clock.System): DayflowStorage`. Both repositories share one database.
  - `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\DayflowApplication.kt`: holds the storage lazily and exposes `taskRepository` and `listRepository` as getters.
- Generated: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\schemas\app.dayflow.data.DayflowDatabase\5.json`. I did not edit `MainActivity.kt`, any tests, UI or docs.

**`ListOperations` signature (package `app.dayflow.data`)**
```kotlin
interface ListOperations {
    fun observeLists(): Flow<List<ListSummary>>
    fun observeList(id: ListId): Flow<ListDetail?>
    fun observeImportCandidates(): Flow<List<Task>>
    suspend fun createList(name: String, kind: ListKind): ListResult
    suspend fun renameList(id: ListId, name: String): ListResult
    suspend fun deleteList(id: ListId): ListResult
    suspend fun addItem(listId: ListId, title: String): ItemResult
    suspend fun editItem(id: ListItemId, title: String): ItemResult
    suspend fun deleteItem(id: ListItemId): ItemResult
    suspend fun moveItem(id: ListItemId, toIndex: Int): ItemResult
    suspend fun setItemChecked(id: ListItemId, checked: Boolean): ItemResult
    suspend fun scheduleItem(id: ListItemId, category: Category, week: WeekStart): ScheduleResult
    suspend fun addFromTasks(listId: ListId, taskIds: Set<TaskId>): ImportResult
    suspend fun startTrip(listId: ListId): TripResult
    suspend fun setTripItemSkipped(id: TripItemId, skipped: Boolean): TripResult
    suspend fun addTripExtra(tripId: TripId, title: String): TripResult
    suspend fun removeTripExtra(id: TripItemId): TripResult
    suspend fun setTripPhase(tripId: TripId, phase: TripPhase): TripResult
    suspend fun setTripItemBought(id: TripItemId, bought: Boolean): TripResult
    suspend fun finishTrip(tripId: TripId): TripResult
}
```
Contract rules, as written in the KDoc:
- **Check order:** preconditions first, then text rejection, then not-found.
- **Preconditions** (each throws `IllegalArgumentException`):
  - `addItem`, `editItem`, `deleteItem`, `moveItem` and `addFromTasks` while a trip is active.
  - `moveItem` with an index outside `0 until itemCount`.
  - `setItemChecked` or `scheduleItem` on a list that isn't a List.
  - `startTrip` on a List.
  - `setTripItemBought(true)` on a skipped row.
  - `removeTripExtra` on a row that isn't an extra.
- `setTripItemSkipped(true)` on a bought row clears `bought_at` in the same write (`#5`).

**Models and validation (package `app.dayflow.lists`)**
```kotlin
@JvmInline value class ListId(val value: String)      // also ListItemId, TripId, TripItemId; each has companion random()
enum class ListKind(val id: String) { LIST("list"), SHOPPING("shopping"), CHECKLIST("checklist");
    val supportsCheckOff: Boolean; val supportsTrips: Boolean; companion object { fun fromId(id: String): ListKind? } }
enum class TripPhase(val id: String) { PREPARING("preparing"), IN_PROGRESS("in_progress"); companion object { fun fromId(id: String): TripPhase? } }
data class ItemList(val id: ListId, val name: String, val kind: ListKind, val createdAt: Instant, val updatedAt: Instant)
data class ListSummary(val list: ItemList, val itemCount: Int, val tripPhase: TripPhase?)
data class LinkedTask(val taskId: TaskId, val weekStart: WeekStart?, val completedAt: Instant?)
data class ListItem(val id: ListItemId, val title: String, val position: Int, val checkedAt: Instant?, val link: LinkedTask?) { val isChecked: Boolean }
data class ListDetail(val list: ItemList, val items: List<ListItem>, val trip: Trip?)
data class Trip(val id: TripId, val phase: TripPhase, val items: List<TripItem>)
data class TripItem(val id: TripItemId, val sourceItemId: ListItemId?, val title: String, val skipped: Boolean, val boughtAt: Instant?) { val isExtra: Boolean; val isBought: Boolean }
val ImportCandidateOrder: Comparator<Task>   // Inbox first, weeks newest first, unfinished before completed, createdAt, id
const val LIST_TEXT_MAX_CODE_POINTS: Int = TASK_TITLE_MAX_CODE_POINTS
sealed interface ListTextError { data object Blank; data class TooLong(val codePoints: Int, val maxCodePoints: Int) }
sealed interface ListTextValidationResult { data class Valid(val text: String); data class Invalid(val error: ListTextError) }
fun validateListText(text: String): ListTextValidationResult
```

**Result types** (one top-level class per outcome, as in `TaskResults.kt`)
```kotlin
sealed interface ListResult; sealed interface ItemResult; sealed interface ScheduleResult; sealed interface ImportResult; sealed interface TripResult
ListCreated(list: ItemList): ListResult;  ListUpdated(list): ListResult;  ListUnchanged(list): ListResult;  ListDeleted(id: ListId): ListResult
ListNotFound(id: ListId): ListResult, ItemResult, ImportResult, TripResult
ListTextRejected(error: ListTextError): ListResult, ItemResult, TripResult
ItemAdded(item: ListItem); ItemUpdated(item); ItemUnchanged(item); ItemDeleted(id: ListItemId)    // : ItemResult
ItemNotFound(id: ListItemId): ItemResult, ScheduleResult
ItemScheduled(item: ListItem, task: Task); AlreadyScheduled(item: ListItem, task: Task)           // : ScheduleResult
ItemsImported(added: List<ListItem>, skippedDuplicates: Int, missing: Set<TaskId>): ImportResult
TripStarted(trip); TripAlreadyActive(trip); TripUpdated(trip); TripUnchanged(trip); TripFinished(id: TripId); TripNotFound(id: TripId); TripItemNotFound(id: TripItemId)   // : TripResult
```

**`5.json`**
- The identity hash is `e3fd4f7bfbc27950751336202df1b223` (4.json's is `82eb8c4e2b3d60ec233996423e0866c7`).
- Compared with 4.json, the `tasks` and `task_series` entries are byte-for-byte identical.
- The only additions are the four tables `lists`, `list_items`, `checklist_trips` and `checklist_trip_items`. Their four indexes are `index_list_items_list_id_position`, a unique `index_list_items_linked_task_id`, a unique `index_checklist_trips_list_id` and `index_checklist_trip_items_trip_id`.
- The only other change is the new hash in the setup query.
- The generated `DayflowDatabase_AutoMigration_4_5_Impl` contains only those four `CREATE TABLE` statements and four `CREATE INDEX` statements.

**Checks run** (from `apps/mobile`, after confirming the only Gradle daemon was idle and no other build was running)
1. `./gradlew.bat :composeApp:kspAndroidMain --console=plain -q`: passed, and `5.json` was exported.
2. `./gradlew.bat :composeApp:compileAndroidMain --console=plain`, run twice: failed, but only on the two `App.kt` errors described above. Filtering the output for my files found nothing.
3. `./gradlew.bat :composeApp:checkSharedSources --console=plain -q`: passed.

Not run: the full `build`, any host tests, and compiling `:androidApp`, which is blocked by the same `App.kt` errors.

**Where I went beyond or differ from the plan**
1. **Shared import order.** `ImportCandidateOrder` is new. `addFromTasks` takes a `Set` but has to append "in the order of the candidate list", so the order must live in shared code. B's import screen should use the order `observeImportCandidates` returns rather than re-sorting.
2. **Detach statement location.** The detach UPDATE lives in `ListDao.detachTask` (it writes `list_items`) and `TaskRepository` calls it through `database.listDao()`. `TaskDao` only gains `observeAll()`.
3. **One ID generator.** `ListRepository(database, clock, newId: () -> String)` uses the same generator for list, item, trip, trip-item and the scheduled task's IDs.
4. **Stale links.** A link to a deleted task is cleared only by `setItemChecked(true)` or `scheduleItem`, not by edit or move. Reads already show such an item as unlinked and unchecked.
5. **Smaller choices:**
   - `observeList` re-reads everything in one read transaction whenever any of the four list tables or `tasks` changes, so a trip never shows up half-written.
   - `skippedDuplicates` counts distinct titles.
   - Moves and deletes also refresh `updated_at` on the items whose position shifts.
   - Every trip write refreshes the trip's `updated_at`.
6. **`createTaskRepository` kept.** The existing `TaskStoragePersistenceTest.createTaskRepositoryUsesAppPrivateDatabase` still calls it, and its KDoc now says the app uses `createDayflowStorage`. The test writer could move that test to `createDayflowStorage` and then it could be removed.

**Open questions**
- None of this blocks anyone. Deviations 1 and 5 are agent defaults the owner should review.
- The signatures above are final, and I'll tell you before changing any of them.
- B reads `(application as DayflowApplication).listRepository` in `MainActivity.kt`.
