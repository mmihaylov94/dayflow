package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.BackupStore
import app.dayflow.backup.DraftItemRecord
import app.dayflow.backup.DraftRecord
import app.dayflow.backup.DraftRemovedItemRecord
import app.dayflow.backup.EditorDraftSection
import app.dayflow.backup.ListItemRecord
import app.dayflow.backup.ListRecord
import app.dayflow.backup.RestoreFaultInjector
import app.dayflow.backup.RestorePhase
import app.dayflow.backup.SeriesChecklistItemRecord
import app.dayflow.backup.SeriesRecord
import app.dayflow.backup.TaskChecklistItemRecord
import app.dayflow.backup.TaskRecord
import app.dayflow.backup.TripItemRecord
import app.dayflow.backup.TripRecord
import app.dayflow.task.searchKey

/** The Room schema version a backup records ([DayflowDatabase] `version`); a host test keeps them equal. */
internal const val BACKUP_ROOM_SCHEMA_VERSION: Int = 13

/**
 * The production [BackupStore] on [DayflowDatabase] (v2 section 5).
 *
 * - [readSnapshot] reads the 11 tables this provisional format covers in one deferred read transaction, so the snapshot is consistent while other
 *   writes run (each table in primary-key order).
 * - [replaceAll] runs one immediate write transaction (the repositories' `useWriterConnection { immediateTransaction }`
 *   pattern): it deletes every table's rows, inserts the snapshot's without replacing, and checks every table's count.
 *   SQLite's journal rolls everything back on any exception thrown inside (a `CancellationException` included),
 *   and on process death the next open recovers the old data. As observed in host tests (Robolectric) with Room
 *   2.8.5, cancelling the caller does not interrupt a running transaction, which then commits as a whole
 *   (`RoomBackupStoreTest` pins this). Room's invalidation tracker refreshes every observer once, after the commit.
 *   The open database instance shared by all repositories stays valid.
 *
 * Rows are copied column for column ([BackupSnapshot] mirrors the entities), so legacy values round-trip unchanged.
 * [faultInjector] is a test seam inside the transaction.
 */
class RoomBackupStore internal constructor(
    private val database: DayflowDatabase,
    private val faultInjector: RestoreFaultInjector = RestoreFaultInjector.None,
) : BackupStore {
    private val dao = database.backupDao()

    override val schemaVersion: Int = BACKUP_ROOM_SCHEMA_VERSION

    override suspend fun readSnapshot(): BackupSnapshot = database.useReaderConnection { connection ->
        connection.deferredTransaction {
            BackupSnapshot(
                tasks = dao.tasks().map { it.toRecord() },
                taskSeries = dao.series().map { it.toRecord() },
                taskChecklistItems = dao.taskChecklistItems().map { it.toRecord() },
                seriesChecklistItems = dao.seriesChecklistItems().map { it.toRecord() },
                lists = dao.lists().map { it.toRecord() },
                listItems = dao.listItems().map { it.toRecord() },
                legacyChecklistTrips = dao.trips().map { it.toRecord() },
                legacyChecklistTripItems = dao.tripItems().map { it.toRecord() },
                editorDraft = EditorDraftSection(
                    draft = dao.drafts().singleOrNull()?.toRecord(),
                    items = dao.draftItems().map { it.toRecord() },
                    removedItems = dao.draftRemovedItems().map { it.toRecord() },
                ),
                reminderDelivery = emptyList(),
            )
        }
    }

    override suspend fun replaceAll(snapshot: BackupSnapshot) {
        database.useWriterConnection { connection ->
            connection.immediateTransaction {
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
                faultInjector.reached(RestorePhase.DELETED, 0)

                var inserted = 0
                suspend fun <T> insert(rows: List<T>, write: suspend (List<T>) -> Unit) {
                    if (rows.isNotEmpty()) write(rows)
                    inserted += rows.size
                    faultInjector.reached(RestorePhase.INSERTING, inserted)
                }
                insert(snapshot.taskSeries.map { it.toEntity() }) { dao.insertSeries(it) }
                insert(snapshot.tasks.map { it.toEntity() }) { dao.insertTasks(it) }
                insert(snapshot.taskChecklistItems.map { it.toEntity() }) { dao.insertTaskChecklistItems(it) }
                insert(snapshot.seriesChecklistItems.map { it.toEntity() }) { dao.insertSeriesChecklistItems(it) }
                insert(snapshot.lists.map { it.toEntity() }) { dao.insertLists(it) }
                insert(snapshot.listItems.map { it.toEntity() }) { dao.insertListItems(it) }
                insert(snapshot.legacyChecklistTrips.map { it.toEntity() }) { dao.insertTrips(it) }
                insert(snapshot.legacyChecklistTripItems.map { it.toEntity() }) { dao.insertTripItems(it) }
                insert(listOfNotNull(snapshot.editorDraft.draft?.toEntity())) { dao.insertDrafts(it) }
                insert(snapshot.editorDraft.items.map { it.toEntity() }) { dao.insertDraftItems(it) }
                insert(snapshot.editorDraft.removedItems.map { it.toEntity() }) { dao.insertDraftRemovedItems(it) }

                val expected = snapshot.tableCounts()
                val actual = dao.countRows()
                check(actual == expected) { "Restored row counts $actual differ from the backup's $expected" }
                faultInjector.reached(RestorePhase.VERIFIED, inserted)
            }
        }
    }

    override suspend fun countTasks(): Int = database.useReaderConnection { connection ->
        connection.deferredTransaction { dao.countTasks() }
    }
}

private fun BackupSnapshot.tableCounts() = BackupTableCounts(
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
)

/**
 * The derived search keys are rebuilt as the repositories write them (V2 section 3), never read from a file. The goal
 * link is not in this format yet (integration step before the goals section), so a restored task has no goal.
 */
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
    goalId = null,
)

internal fun TaskSeriesEntity.toRecord() = SeriesRecord(
    id, chainId, title, categoryId, notes, repeatRule, anchorDate, startDate, untilDate, generatedThrough, createdAt,
    updatedAt, reminderOffsetDays, reminderTime, contentMode, weekdays, dueOffsetDays, priority, plannedTime, endCount,
)

internal fun SeriesRecord.toEntity() = TaskSeriesEntity(
    id, chainId, title, categoryId, notes, repeatRule, anchorDate, startDate, untilDate, generatedThrough, createdAt,
    updatedAt, reminderOffsetDays, reminderTime, contentMode, weekdays, dueOffsetDays, priority, plannedTime, endCount,
)

internal fun TaskChecklistItemEntity.toRecord() = TaskChecklistItemRecord(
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
internal fun TaskChecklistItemRecord.toEntity() = TaskChecklistItemEntity(
    id = id,
    taskId = taskId,
    title = title,
    titleKey = searchKey(title),
    position = position,
    checkedAt = checkedAt,
    checkedByCompletion = checkedByCompletion,
    sourceListId = sourceListId,
    sourceItemId = sourceItemId,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun SeriesChecklistItemEntity.toRecord() = SeriesChecklistItemRecord(
    id, seriesId, title, position, sourceListId, sourceItemId, createdAt, updatedAt,
)

internal fun SeriesChecklistItemRecord.toEntity() = SeriesChecklistItemEntity(
    id, seriesId, title, position, sourceListId, sourceItemId, createdAt, updatedAt,
)

internal fun ListEntity.toRecord() = ListRecord(id, name, kind, createdAt, updatedAt)

internal fun ListRecord.toEntity() = ListEntity(id, name, kind, createdAt, updatedAt)

internal fun ListItemEntity.toRecord() = ListItemRecord(
    id, listId, title, position, checkedAt, linkedTaskId, createdAt, updatedAt,
)

internal fun ListItemRecord.toEntity() = ListItemEntity(
    id, listId, title, position, checkedAt, linkedTaskId, createdAt, updatedAt,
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
    convertItemId, convertTaskId,
)

/** The draft's goal is not in this format yet (integration step before the goals section): restored as none. */
internal fun DraftRecord.toEntity() = EditorDraftEntity(
    id, targetTaskId, newTaskId, editorReturn, detailReturn, listId, tab, viewedWeek, title, categoryId, notes,
    contentMode, weekStart, dueDate, repeatRule, weekdays, reminderAt, moreExpanded, initialCategoryId,
    initialWeekStart, updatedAt, checklistPending, priority, plannedTime, repeatEnd, repeatUntil, repeatCount,
    convertItemId, convertTaskId, goalId = null,
)

internal fun EditorDraftItemEntity.toRecord() = DraftItemRecord(itemId, position, title, sourceListId, sourceItemId)

internal fun DraftItemRecord.toEntity() = EditorDraftItemEntity(itemId, position, title, sourceListId, sourceItemId)

internal fun EditorDraftRemovedItemEntity.toRecord() = DraftRemovedItemRecord(
    itemId, stackPosition, originalIndex, title, sourceListId, sourceItemId,
)

internal fun DraftRemovedItemRecord.toEntity() = EditorDraftRemovedItemEntity(
    itemId, stackPosition, originalIndex, title, sourceListId, sourceItemId,
)
