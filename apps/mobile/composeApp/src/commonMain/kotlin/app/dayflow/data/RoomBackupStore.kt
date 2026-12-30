package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.backup.AccountBoundStore
import app.dayflow.backup.AppPreferenceRecord
import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.BackupStore
import app.dayflow.backup.CategoryRecord
import app.dayflow.backup.CollapsedCategoryRecord
import app.dayflow.backup.DraftItemRecord
import app.dayflow.backup.DraftRecord
import app.dayflow.backup.DraftRemovedItemRecord
import app.dayflow.backup.EditorDraftSection
import app.dayflow.backup.GoalRecord
import app.dayflow.backup.ListItemRecord
import app.dayflow.backup.ListRecord
import app.dayflow.backup.PendingRestoreMarker
import app.dayflow.backup.RestoreFaultInjector
import app.dayflow.backup.RestoreIntoAccountException
import app.dayflow.backup.RestorePhase
import app.dayflow.backup.SeriesChecklistItemRecord
import app.dayflow.backup.SeriesRecord
import app.dayflow.backup.TaskChecklistItemRecord
import app.dayflow.backup.TaskRecord
import app.dayflow.backup.TripItemRecord
import app.dayflow.backup.TripRecord
import app.dayflow.backup.counts
import app.dayflow.task.Keyed
import app.dayflow.task.SortKeyOrder
import app.dayflow.task.SortKeys
import app.dayflow.task.categoryNameKey
import app.dayflow.task.compareBytes
import app.dayflow.task.searchKey

/** The Room schema version a backup records ([DayflowDatabase] `version`); a host test keeps them equal. */
internal const val BACKUP_ROOM_SCHEMA_VERSION: Int = 16

/**
 * The `app_preferences` key of the pending-restore marker ([PendingRestoreMarker]); never exported, refused in files.
 */
internal const val PREFERENCE_PENDING_RESTORE = "backup.pending_restore"

/** The `app_preferences` keys a backup carries; every other key is device state (the marker included). */
internal val BACKED_UP_PREFERENCE_KEYS: Set<String> = setOf(PREFERENCE_SHOW_COMPLETED)

/**
 * The tables no backup carries: the ones Room keeps for itself and SQLite or Android create, and the device-local tables
 * of schema 16, which describe this installation's synchronization and open editor and mean nothing on another one. The
 * inventory guard checks that every other table in the database is a backup section.
 */
internal val BACKUP_EXCLUDED_TABLES: Set<String> = setOf(
    "room_master_table",
    "sqlite_sequence",
    "android_metadata",
    "sync_state",
    "sync_row_state",
    "sync_outbox",
    "sync_row_images",
    "sync_tx_context",
    "sync_tombstones",
    "sync_conflicts",
    "sync_stage_rows",
    "sync_stage_meta",
    "sync_replace_journal",
    "editor_draft_baseline",
)

/**
 * The production [BackupStore] on [DayflowDatabase] (v2 section 5), and the [PendingRestoreMarker].
 *
 * - [readSnapshot] reads all 15 backed-up tables in one deferred read transaction, so the snapshot is consistent while other
 *   writes run (each table in primary-key order); `app_preferences` is filtered to [BACKED_UP_PREFERENCE_KEYS].
 * - [replaceAll] runs one immediate write transaction of its own, one of the two that do not go through
 *   [PlannerWriter]. Its first statement refuses with [RestoreIntoAccountException] while change capture is on: the data
 *   then belongs to an account, and replacing it here would lose changes that are not sent yet and leave the account with
 *   other data. Nothing changes, the epoch included. Otherwise it runs with origin [WriteOrigin.REPLACE]: it deletes
 *   every backed-up table's rows and the draft's baseline, inserts the snapshot's without replacing (search keys and the
 *   category name key rebuilt, as the repositories write them), writes the marker and checks every table's count. SQLite's
 *   journal rolls everything back on any exception thrown inside (a `CancellationException` included), and on process
 *   death the next open recovers the old data. As observed in host tests (Robolectric) with Room 2.8.5, cancelling the
 *   caller does not interrupt a running transaction, which then commits as a whole (`RoomBackupStoreTest` pins this).
 *   After the commit, still inside `useWriterConnection`, it advances [epoch], so no write can start between the
 *   commit and the advance (D-147). Room's invalidation tracker refreshes every observer once, after the commit. The
 *   open database instance shared by all repositories stays valid. Nothing is reseeded.
 * - The four ordered tables store `sort_key` and the file carries `position` (format 3 is unchanged): an export writes
 *   each row's rank within its parent ([ranks]) and a restore gives each parent's rows the initial keys in
 *   (`position`, `id`) order ([sortKeys]), as the 14 to 15 migration does.
 *
 * It never calls `requireCurrent`: the restore and the marker clear carry no data epoch. [faultInjector] is a test
 * seam inside the transaction.
 */
class RoomBackupStore internal constructor(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter = DataEpochCounter(),
    private val faultInjector: RestoreFaultInjector = RestoreFaultInjector.None,
) : BackupStore, AccountBoundStore, PendingRestoreMarker {
    private val dao = database.backupDao()
    private val syncDao = database.syncDao()
    private val syncContext = SyncWriteContext(database)

    override val schemaVersion: Int = BACKUP_ROOM_SCHEMA_VERSION

    override suspend fun readSnapshot(): BackupSnapshot = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            val taskItems = dao.taskChecklistItems()
            val taskItemRanks = ranks(taskItems, { it.taskId }) { Keyed(it.id, it.sortKey) }
            val seriesItems = dao.seriesChecklistItems()
            val seriesItemRanks = ranks(seriesItems, { it.seriesId }) { Keyed(it.id, it.sortKey) }
            val listItems = dao.listItems()
            val listItemRanks = ranks(listItems, { it.listId }) { Keyed(it.id, it.sortKey) }
            BackupSnapshot(
                tasks = dao.tasks().map { it.toRecord() },
                taskSeries = dao.series().map { it.toRecord() },
                taskChecklistItems = taskItems.map { it.toRecord(taskItemRanks.getValue(it.id)) },
                seriesChecklistItems = seriesItems.map { it.toRecord(seriesItemRanks.getValue(it.id)) },
                lists = dao.lists().map { it.toRecord() },
                listItems = listItems.map { it.toRecord(listItemRanks.getValue(it.id)) },
                legacyChecklistTrips = dao.trips().map { it.toRecord() },
                legacyChecklistTripItems = dao.tripItems().map { it.toRecord() },
                editorDraft = EditorDraftSection(
                    draft = dao.drafts().singleOrNull()?.toRecord(),
                    items = dao.draftItems().map { it.toRecord() },
                    removedItems = dao.draftRemovedItems().map { it.toRecord() },
                ),
                reminderDelivery = emptyList(),
                categories = dao.categories().mapIndexed { position, row -> row.toRecord(position) },
                collapsedCategories = dao.collapsedCategories().map { CollapsedCategoryRecord(it.categoryId) },
                appPreferences = dao.appPreferences()
                    .filter { it.key in BACKED_UP_PREFERENCE_KEYS }
                    .map { AppPreferenceRecord(it.key, it.value) },
                goals = dao.goals().map { it.toRecord() },
            )
        }
    }

    override suspend fun replaceAll(snapshot: BackupSnapshot, restoreId: Long): Long =
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
                if (belongsToAccount()) throw RestoreIntoAccountException()
                syncContext.run(WriteOrigin.REPLACE) {
                    dao.deleteTasks()
                    dao.deleteSeries()
                    dao.deleteTaskChecklistItems()
                    dao.deleteSeriesChecklistItems()
                    dao.deleteLists()
                    dao.deleteListItems()
                    dao.deleteTrips()
                    dao.deleteTripItems()
                    dao.deleteDrafts()
                    dao.deleteDraftItems()
                    dao.deleteDraftRemovedItems()
                    dao.deleteDraftBaseline()
                    dao.deleteCategories()
                    dao.deleteCollapsedCategories()
                    dao.deleteAppPreferences()
                    dao.deleteGoals()
                    faultInjector.reached(RestorePhase.DELETED, 0)

                    var inserted = 0
                    suspend fun <T> insert(rows: List<T>, write: suspend (List<T>) -> Unit) {
                        if (rows.isNotEmpty()) write(rows)
                        inserted += rows.size
                        faultInjector.reached(RestorePhase.INSERTING, inserted)
                    }
                    insert(snapshot.taskSeries.map { it.toEntity() }) { dao.insertSeries(it) }
                    insert(snapshot.tasks.map { it.toEntity() }) { dao.insertTasks(it) }
                    val taskItemKeys = sortKeys(snapshot.taskChecklistItems, { it.taskId }, { it.position }) { it.id }
                    insert(snapshot.taskChecklistItems.map { it.toEntity(taskItemKeys.getValue(it.id)) }) { dao.insertTaskChecklistItems(it) }
                    val seriesItemKeys = sortKeys(snapshot.seriesChecklistItems, { it.seriesId }, { it.position }) { it.id }
                    insert(snapshot.seriesChecklistItems.map { it.toEntity(seriesItemKeys.getValue(it.id)) }) { dao.insertSeriesChecklistItems(it) }
                    insert(snapshot.lists.map { it.toEntity() }) { dao.insertLists(it) }
                    val listItemKeys = sortKeys(snapshot.listItems, { it.listId }, { it.position }) { it.id }
                    insert(snapshot.listItems.map { it.toEntity(listItemKeys.getValue(it.id)) }) { dao.insertListItems(it) }
                    insert(snapshot.legacyChecklistTrips.map { it.toEntity() }) { dao.insertTrips(it) }
                    insert(snapshot.legacyChecklistTripItems.map { it.toEntity() }) { dao.insertTripItems(it) }
                    val categoryKeys = sortKeys(snapshot.categories, { }, { it.position }) { it.id }
                    insert(snapshot.categories.map { it.toEntity(categoryKeys.getValue(it.id)) }) { dao.insertCategories(it) }
                    insert(snapshot.collapsedCategories.map { CollapsedCategoryEntity(it.categoryId) }) {
                        dao.insertCollapsedCategories(it)
                    }
                    insert(snapshot.appPreferences.map { AppPreferenceEntity(it.key, it.value) }) {
                        dao.insertAppPreferences(it)
                    }
                    insert(snapshot.goals.map { it.toEntity() }) { dao.insertGoals(it) }
                    insert(listOfNotNull(snapshot.editorDraft.draft?.toEntity())) { dao.insertDrafts(it) }
                    insert(snapshot.editorDraft.items.map { it.toEntity() }) { dao.insertDraftItems(it) }
                    insert(snapshot.editorDraft.removedItems.map { it.toEntity() }) { dao.insertDraftRemovedItems(it) }
                    dao.putPreference(PREFERENCE_PENDING_RESTORE, restoreId.toString())

                    val expected = snapshot.tableCounts(markerRows = 1)
                    val actual = dao.countRows()
                    check(actual == expected) { "Restored row counts $actual differ from the backup's $expected" }
                    faultInjector.reached(RestorePhase.VERIFIED, inserted)
                }
            }
            // Committed; the writer is still held, so no write starts between the commit and the advance.
            epoch.advance()
        }

    override suspend fun currentCounts(): BackupCounts = readSnapshot().counts()

    /** Capture is turned on by the transaction that binds the database to an account. */
    override suspend fun belongsToAccount(): Boolean = syncDao.captureEnabled() == true

    override suspend fun pendingRestoreId(): Long? = database.useReaderConnection { connection ->
        connection.deferredTransaction { dao.preference(PREFERENCE_PENDING_RESTORE)?.toLongOrNull() }
    }

    override suspend fun clearPendingRestore(id: Long) {
        database.useWriterConnection { connection ->
            connection.immediateTransaction { dao.deletePreference(PREFERENCE_PENDING_RESTORE, id.toString()) }
        }
    }
}

/** Each row's rank 0..n-1 by [SortKeyOrder] within its [parent]: the `position` an export writes. Row id to rank. */
private fun <T> ranks(rows: List<T>, parent: (T) -> Any, keyed: (T) -> Keyed): Map<String, Int> = buildMap {
    rows.groupBy(parent, keyed).values.forEach { siblings ->
        siblings.sortedWith(SortKeyOrder).forEachIndexed { rank, row -> put(row.id, rank) }
    }
}

/** The sort key a restore gives each row, from its [position] (ties by id) within its [parent]. Row id to key. */
private fun <T> sortKeys(
    rows: List<T>,
    parent: (T) -> Any,
    position: (T) -> Int,
    id: (T) -> String,
): Map<String, String> = buildMap {
    rows.groupBy(parent).values.forEach { siblings ->
        val order = siblings.sortedWith { a, b ->
            val byPosition = position(a).compareTo(position(b))
            if (byPosition != 0) byPosition else compareBytes(id(a), id(b))
        }
        order.zip(SortKeys.initial(order.size)) { row, key -> put(id(row), key) }
    }
}

private fun BackupSnapshot.tableCounts(markerRows: Int) = BackupTableCounts(
    tasks = tasks.size,
    series = taskSeries.size,
    taskChecklistItems = taskChecklistItems.size,
    seriesChecklistItems = seriesChecklistItems.size,
    lists = lists.size,
    listItems = listItems.size,
    trips = legacyChecklistTrips.size,
    tripItems = legacyChecklistTripItems.size,
    drafts = if (editorDraft.draft == null) 0 else 1,
    draftItems = editorDraft.items.size,
    draftRemovedItems = editorDraft.removedItems.size,
    categories = categories.size,
    collapsedCategories = collapsedCategories.size,
    appPreferences = appPreferences.size + markerRows,
    goals = goals.size,
)

internal fun TaskEntity.toRecord() = TaskRecord(
    id = id,
    title = title,
    categoryId = categoryId,
    notes = notes,
    weekStart = weekStart,
    createdAt = createdAt,
    updatedAt = updatedAt,
    completedAt = completedAt,
    dueDate = dueDate,
    seriesId = seriesId,
    occurrenceDate = occurrenceDate,
    reminderAt = reminderAt,
    reopenedAt = reopenedAt,
    contentMode = contentMode,
    priority = priority,
    plannedTime = plannedTime,
    goalId = goalId,
)

/** The derived search keys are rebuilt as the repositories write them (V2 section 3), never read from a file. */
internal fun TaskRecord.toEntity() = TaskEntity(
    id = id,
    title = title,
    titleKey = searchKey(title),
    categoryId = categoryId,
    notes = notes,
    notesKey = notes?.let(::searchKey),
    weekStart = weekStart,
    createdAt = createdAt,
    updatedAt = updatedAt,
    completedAt = completedAt,
    dueDate = dueDate,
    seriesId = seriesId,
    occurrenceDate = occurrenceDate,
    reminderAt = reminderAt,
    reopenedAt = reopenedAt,
    contentMode = contentMode,
    priority = priority,
    plannedTime = plannedTime,
    goalId = goalId,
)

internal fun TaskSeriesEntity.toRecord() = SeriesRecord(
    id, chainId, title, categoryId, notes, repeatRule, anchorDate, startDate, untilDate, generatedThrough, createdAt,
    updatedAt, reminderOffsetDays, reminderTime, contentMode, weekdays, dueOffsetDays, priority, plannedTime, endCount,
)

internal fun SeriesRecord.toEntity() = TaskSeriesEntity(
    id, chainId, title, categoryId, notes, repeatRule, anchorDate, startDate, untilDate, generatedThrough, createdAt,
    updatedAt, reminderOffsetDays, reminderTime, contentMode, weekdays, dueOffsetDays, priority, plannedTime, endCount,
)

internal fun TaskChecklistItemEntity.toRecord(position: Int) = TaskChecklistItemRecord(
    id = id,
    taskId = taskId,
    title = title,
    position = position,
    checkedAt = checkedAt,
    checkedByCompletion = checkedByCompletion,
    sourceListId = sourceListId,
    sourceItemId = sourceItemId,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** The derived search key is rebuilt, never read from a file. */
internal fun TaskChecklistItemRecord.toEntity(sortKey: String) = TaskChecklistItemEntity(
    id = id,
    taskId = taskId,
    title = title,
    titleKey = searchKey(title),
    sortKey = sortKey,
    checkedAt = checkedAt,
    checkedByCompletion = checkedByCompletion,
    sourceListId = sourceListId,
    sourceItemId = sourceItemId,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun SeriesChecklistItemEntity.toRecord(position: Int) = SeriesChecklistItemRecord(
    id, seriesId, title, position, sourceListId, sourceItemId, createdAt, updatedAt,
)

internal fun SeriesChecklistItemRecord.toEntity(sortKey: String) = SeriesChecklistItemEntity(
    id, seriesId, title, sortKey, sourceListId, sourceItemId, createdAt, updatedAt,
)

internal fun ListEntity.toRecord() = ListRecord(id, name, kind, createdAt, updatedAt)

internal fun ListRecord.toEntity() = ListEntity(id, name, kind, createdAt, updatedAt)

internal fun ListItemEntity.toRecord(position: Int) = ListItemRecord(
    id, listId, title, position, checkedAt, linkedTaskId, createdAt, updatedAt,
)

internal fun ListItemRecord.toEntity(sortKey: String) = ListItemEntity(
    id, listId, title, sortKey, checkedAt, linkedTaskId, createdAt, updatedAt,
)

internal fun ChecklistTripEntity.toRecord() = TripRecord(id, listId, phase, startedAt, updatedAt)

internal fun TripRecord.toEntity() = ChecklistTripEntity(id, listId, phase, startedAt, updatedAt)

internal fun ChecklistTripItemEntity.toRecord() = TripItemRecord(
    id, tripId, sourceItemId, title, position, skipped, boughtAt,
)

internal fun TripItemRecord.toEntity() = ChecklistTripItemEntity(
    id, tripId, sourceItemId, title, position, skipped, boughtAt,
)

internal fun EditorDraftEntity.toRecord() = DraftRecord(
    id, targetTaskId, newTaskId, editorReturn, detailReturn, listId, tab, viewedWeek, title, categoryId, notes,
    contentMode, weekStart, dueDate, repeatRule, weekdays, reminderAt, moreExpanded, initialCategoryId,
    initialWeekStart, updatedAt, checklistPending, priority, plannedTime, repeatEnd, repeatUntil, repeatCount,
    convertItemId, convertTaskId, goalId,
)

internal fun DraftRecord.toEntity() = EditorDraftEntity(
    id, targetTaskId, newTaskId, editorReturn, detailReturn, listId, tab, viewedWeek, title, categoryId, notes,
    contentMode, weekStart, dueDate, repeatRule, weekdays, reminderAt, moreExpanded, initialCategoryId,
    initialWeekStart, updatedAt, checklistPending, priority, plannedTime, repeatEnd, repeatUntil, repeatCount,
    convertItemId, convertTaskId, goalId,
)

internal fun EditorDraftItemEntity.toRecord() = DraftItemRecord(itemId, position, title, sourceListId, sourceItemId)

internal fun DraftItemRecord.toEntity() = EditorDraftItemEntity(itemId, position, title, sourceListId, sourceItemId)

internal fun EditorDraftRemovedItemEntity.toRecord() = DraftRemovedItemRecord(
    itemId, stackPosition, originalIndex, title, sourceListId, sourceItemId,
)

internal fun DraftRemovedItemRecord.toEntity() = EditorDraftRemovedItemEntity(
    itemId, stackPosition, originalIndex, title, sourceListId, sourceItemId,
)

internal fun CategoryEntity.toRecord(position: Int) = CategoryRecord(id, name, icon, position, createdAt, updatedAt, color)

/**
 * The derived name key is rebuilt as the catalog writes it ([categoryNameKey]); the color key is stored as given (an
 * unknown key included, AC3.10).
 */
internal fun CategoryRecord.toEntity(sortKey: String) = CategoryEntity(
    id = id,
    name = name,
    nameKey = categoryNameKey(name),
    icon = icon,
    sortKey = sortKey,
    createdAt = createdAt,
    updatedAt = updatedAt,
    color = color,
)

internal fun GoalEntity.toRecord() = GoalRecord(
    id, name, kind, targetHundredths, currentHundredths, unit, createdAt, updatedAt,
)

internal fun GoalRecord.toEntity() = GoalEntity(
    id, name, kind, targetHundredths, currentHundredths, unit, createdAt, updatedAt,
)
