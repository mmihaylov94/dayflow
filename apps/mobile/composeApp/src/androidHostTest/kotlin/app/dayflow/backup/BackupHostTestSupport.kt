package app.dayflow.backup

import androidx.room.useReaderConnection
import app.dayflow.data.ChecklistTripEntity
import app.dayflow.data.CollapsedCategoryEntity
import app.dayflow.data.GoalRepository
import app.dayflow.data.ORDERED_TABLES
import app.dayflow.data.PREFERENCE_SHOW_COMPLETED
import app.dayflow.data.positionSql
import app.dayflow.data.toEntity
import app.dayflow.goals.GoalId
import app.dayflow.data.ChecklistTripItemEntity
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.EditorDraftEntity
import app.dayflow.data.EditorDraftItemEntity
import app.dayflow.data.EditorDraftRemovedItemEntity
import app.dayflow.data.ListEntity
import app.dayflow.data.ListItemEntity
import app.dayflow.data.ListRepository
import app.dayflow.data.TaskEntity
import app.dayflow.data.TaskRepository
import app.dayflow.lists.ListKind
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.task.searchKey
import app.dayflow.testing.TestCategories
import kotlin.test.assertIs
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** Every table the backup covers, with its primary key (the dump order). */
internal val BACKUP_TABLES = listOf(
    "tasks" to "id",
    "task_series" to "id",
    "task_checklist_items" to "id",
    "series_checklist_items" to "id",
    "lists" to "id",
    "list_items" to "id",
    "checklist_trips" to "id",
    "checklist_trip_items" to "id",
    "editor_draft" to "id",
    "editor_draft_items" to "item_id",
    "editor_draft_removed_items" to "item_id",
    "categories" to "id",
    "collapsed_categories" to "category_id",
    "app_preferences" to "`key`",
    "goals" to "id",
)

/**
 * A full dump of every backed-up table: per table, every row as `column=value` text in primary-key order (null as
 * `NULL`), with the visible position in place of the sort key. Two databases with equal dumps hold the same data, ids, positions and links.
 */
internal suspend fun DayflowDatabase.tableDump(): Map<String, List<String>> = useReaderConnection { connection ->
    BACKUP_TABLES.associate { (table, key) ->
        // The pending-restore marker is device state, not backed-up data; tests assert it separately.
        val where = if (table == "app_preferences") " WHERE `key` != 'backup.pending_restore'" else ""
        // A restore derives new keys from the positions (format 3), so a dump compares the position a key gives, as `position`.
        val ordered = table in ORDERED_TABLES
        val columns = if (ordered) "*, ${positionSql(table)}" else "*"
        table to connection.usePrepared("SELECT $columns FROM $table$where ORDER BY $key") { statement ->
            buildList {
                while (statement.step()) {
                    add(
                        (0 until statement.getColumnCount()).filterNot { ordered && statement.getColumnName(it) == "sort_key" }.joinToString(", ") { i ->
                            val value = if (statement.isNull(i)) "NULL" else statement.getText(i)
                            "${statement.getColumnName(i)}=$value"
                        },
                    )
                }
            }
        }
    }
}

/** [BackupFileIo] in memory, for controller tests on real databases. */
internal class InMemoryBackupFileIo : BackupFileIo {
    val files = mutableMapOf<String, ByteArray>()

    override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) {
        files[handle.value] = bytes.copyOf()
    }

    override suspend fun read(handle: BackupFileHandle, maxBytes: Long): ByteArray {
        val bytes = files[handle.value] ?: throw BackupIoException(BackupIoFailure.Failed, "missing")
        if (bytes.size > maxBytes) throw BackupIoException(BackupIoFailure.TooLarge, "too large")
        return bytes
    }
}

/**
 * Fills [database] like a used install: tasks made through the repositories (a weekly checklist series with a reminder
 * template, generated and partly completed and deleted occurrences, a planned task with priority and time, a list item
 * scheduled as a task) plus legacy-style rows the app keeps but no longer writes (a `shopping` list, trip rows with an
 * orphan, a non-Monday `week_start`, a dangling list link, a version 9 style draft with a null priority, its items and
 * removed subtasks). [tag] makes the ids and texts differ between two seeded databases.
 */
internal suspend fun seedPopulated(database: DayflowDatabase, clock: Clock, tag: String = "a"): Unit {
    val tasks = TaskRepository(database, clock)
    val lists = ListRepository(database, clock)
    val today = LocalDate(2026, 12, 7)
    val week = WeekStart.containing(today)
    val series = assertIs<TaskCreated>(
        tasks.createTask(
            TaskDraft(
                title = "Gym 💪 $tag",
                categoryId = TestCategories.FITNESS.id,
                notes = null,
                weekStart = week,
                dueDate = today,
                repeat = RepeatSchedule(RepeatRule.WEEKLY),
                reminderAt = LocalDateTime(2026, 12, 7, 18, 0),
                contentMode = TaskContentMode.CHECKLIST,
                checklist = listOf(
                    ChecklistDraftItem(ChecklistItemId("$tag-warmup"), "Warm-up"),
                    ChecklistDraftItem(ChecklistItemId("$tag-stretch"), "Stretch ünd cool down"),
                ),
                priority = TaskPriority.HIGH,
                repeatEnd = RepeatEnd.AfterCount(6),
            ),
            today,
            TaskId("$tag-series-task"),
        ),
    ).task
    tasks.prepareOccurrences(today, LocalDate(2026, 12, 27))
    tasks.completeTask(series.id, null)
    // A deleted occurrence stays deleted only through generated_through, so it must round-trip exactly.
    val deleted = database.backupDao().tasks().single { it.seriesId != null && it.occurrenceDate == "2026-12-14" }
    tasks.deleteTask(TaskId(deleted.id))
    assertIs<TaskCreated>(
        tasks.createTask(
            TaskDraft(
                title = "Café visit — Zoë $tag",
                categoryId = TestCategories.EVENTS.id,
                notes = "Bring the 📷",
                weekStart = week,
                dueDate = LocalDate(2026, 12, 9),
                plannedTime = LocalTime(14, 30),
                priority = TaskPriority.LOW,
                reminderAt = LocalDateTime(2026, 12, 9, 14, 0),
            ),
            today,
            TaskId("$tag-planned"),
        ),
    )
    assertIs<TaskCreated>(
        tasks.createTask(
            TaskDraft(title = "Backlog idea $tag", categoryId = TestCategories.RANDOM.id, notes = null, weekStart = null),
            today,
            TaskId("$tag-backlog"),
        ),
    )
    val list = assertIs<ListCreated>(lists.createList("Errands $tag", ListKind.LIST)).list
    val item = assertIs<ItemAdded>(lists.addItem(list.id, "Post office")).item
    assertIs<ItemScheduled>(lists.scheduleItem(item.id, TestCategories.RANDOM.id, week))

    val dao = database.backupDao()
    dao.insertTasks(
        listOf(
            TaskEntity(
                id = "$tag-legacy-wednesday", title = "Legacy row $tag", titleKey = searchKey("Legacy row $tag"),
                categoryId = "shopping", notes = null, notesKey = null, weekStart = "2026-12-09", createdAt = 1_000, updatedAt = 1_000, completedAt = null,
            ),
        ),
    )
    dao.insertLists(listOf(ListEntity("$tag-shopping", "Groceries 🛒", "shopping", 1_000, 2_000)))
    dao.insertListItems(listOf(ListItemEntity("$tag-dangling", list.id.value, "Gone task", "k", null, "$tag-gone", 1, 2)))
    dao.insertTrips(listOf(ChecklistTripEntity("$tag-trip", "$tag-shopping", "in_progress", 1_000, 2_000)))
    dao.insertTripItems(
        listOf(
            ChecklistTripItemEntity("$tag-trip-item", "$tag-trip", null, "Milk", 0, false, 3_000),
            ChecklistTripItemEntity("$tag-orphan", "$tag-no-trip", "x", "Bread", 1, true, null),
        ),
    )
    dao.insertDrafts(
        listOf(
            EditorDraftEntity(
                targetTaskId = "$tag-planned", newTaskId = null, editorReturn = "week", detailReturn = "week",
                listId = null, tab = "week", viewedWeek = "2026-12-07", title = "Edited ✏️ $tag",
                categoryId = "events", notes = "", contentMode = "checklist", weekStart = "2026-12-07",
                dueDate = "2026-12-09", repeatRule = null, weekdays = null, reminderAt = null, moreExpanded = false,
                initialCategoryId = "events", initialWeekStart = "2026-12-07", updatedAt = 4_000,
            ),
        ),
    )
    dao.insertDraftItems(listOf(EditorDraftItemEntity("$tag-draft-item", 0, "Draft subtask", null, null)))
    dao.insertDraftRemovedItems(listOf(EditorDraftRemovedItemEntity("$tag-removed", 0, 1, "Removed", "l", "i")))

    // V2 sections: a user category, a collapsed category, the backed-up preference and two goals, one with a link.
    dao.insertCategories(listOf(CategoryRecord("$tag-user", "Работа $tag", "label", 6, 1_500, 2_500).toEntity(sortKey = "z")))
    dao.insertCollapsedCategories(listOf(CollapsedCategoryEntity("fitness")))
    dao.putPreference(PREFERENCE_SHOW_COMPLETED, "false")
    dao.insertGoals(
        listOf(
            GoalRecord("$tag-read", "Read 📚 $tag", "linked_tasks", 300, 0, null, 1_000, 2_000).toEntity(),
            GoalRecord("$tag-run", "Run $tag", "numeric", 5_000, 1_250, "km", 1_000, 2_000).toEntity(),
        ),
    )
    GoalRepository(database, clock).linkTask(GoalId("$tag-read"), TaskId("$tag-backlog"))
}
