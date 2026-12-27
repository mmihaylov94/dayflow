package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.assertIs
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** Shared fixtures for the Inbox, review, history, reminder and v3 migration repository tests (plan 003 phase 1). */

internal fun at(text: String): LocalDateTime = LocalDateTime.parse(text)

/** A row of `tasks` as stored, read past the domain mapping. Instants are epoch milliseconds. */
internal data class RawTask(
    val id: String,
    val weekStart: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long?,
    val dueDate: String?,
    val seriesId: String?,
    val occurrenceDate: String?,
    val reminderAt: String?,
)

/** The reminder template columns of a `task_series` row. */
internal data class RawTemplate(val offsetDays: Int?, val time: String?)

/** Every row of [sql], each column as text (null for SQL NULL). Integer columns come back as their decimal text. */
internal suspend fun DayflowDatabase.rawRows(sql: String): List<List<String?>> = useReaderConnection { connection ->
    connection.usePrepared(sql) { statement ->
        buildList {
            while (statement.step()) {
                add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }
}

/** Runs one statement that returns no rows, such as a trigger definition. */
internal suspend fun DayflowDatabase.rawExecute(sql: String) {
    useWriterConnection { connection -> connection.usePrepared(sql) { it.step() } }
}

/** Every stored task keyed by id. */
internal suspend fun RepositoryHarness.rawTasks(): Map<String, RawTask> = database.rawTasks()

internal suspend fun DayflowDatabase.rawTasks(): Map<String, RawTask> = rawRows(
    "SELECT id, week_start, created_at, updated_at, completed_at, due_date, series_id, occurrence_date, reminder_at " +
        "FROM tasks ORDER BY id",
).associate { row ->
    row[0]!! to RawTask(
        id = row[0]!!,
        weekStart = row[1],
        createdAt = row[2]!!.toLong(),
        updatedAt = row[3]!!.toLong(),
        completedAt = row[4]?.toLong(),
        dueDate = row[5],
        seriesId = row[6],
        occurrenceDate = row[7],
        reminderAt = row[8],
    )
}

internal suspend fun RepositoryHarness.rawTask(id: TaskId): RawTask? = rawTasks()[id.value]

/** The reminder template of every series, keyed by series id. */
internal suspend fun RepositoryHarness.rawTemplates(): Map<String, RawTemplate> =
    database.rawRows("SELECT id, reminder_offset_days, reminder_time FROM task_series ORDER BY id")
        .associate { it[0]!! to RawTemplate(it[1]?.toInt(), it[2]) }

/** The whole of both tables, for "nothing was written" comparisons. */
internal suspend fun RepositoryHarness.rawSnapshot(): List<List<String?>> =
    database.rawRows("SELECT * FROM tasks ORDER BY id") + database.rawRows("SELECT * FROM task_series ORDER BY id")

/** The Inbox task [title] draft: no week. */
internal fun RepositoryHarness.inboxDraft(
    title: String = "Call the bank",
    notes: String? = null,
    due: String? = null,
    reminder: String? = null,
    category: Category = TestCategories.RANDOM,
): TaskDraft = TaskDraft(
    title = title,
    categoryId = category.id,
    notes = notes,
    weekStart = null,
    dueDate = due?.let(::date),
    reminderAt = reminder?.let(::at),
)

/** A week-assigned draft with a reminder; the week defaults to the one containing [due] (or 7 Dec 2026). */
internal fun RepositoryHarness.reminderDraft(
    reminder: String?,
    title: String = "Water plants",
    due: String? = null,
    repeat: RepeatRule? = null,
    week: WeekStart? = null,
    notes: String? = null,
): TaskDraft = draft(title = title, notes = notes, due = due, repeat = repeat, week = week).copy(reminderAt = reminder?.let(::at))

/** A draft that saves [task] unchanged, ready to be modified with `copy`. */
internal fun draftOf(task: Task): TaskDraft = TaskDraft(
    title = task.title,
    categoryId = task.categoryId,
    notes = task.notes,
    weekStart = task.weekStart,
    dueDate = task.dueDate,
    repeat = task.occurrence?.takeIf { it.repeatsAfter }?.schedule,
    reminderAt = task.reminderAt,
)

internal suspend fun RepositoryHarness.createInbox(
    title: String = "Call the bank",
    notes: String? = null,
    due: String? = null,
    reminder: String? = null,
): Task = assertIs<TaskCreated>(repository.createTask(inboxDraft(title, notes, due, reminder), clock.today(), idFactory())).task

internal suspend fun RepositoryHarness.inbox(): List<Task> = awaitMatching(repository.observeInbox()) { true }

internal suspend fun RepositoryHarness.completedTasks(): List<Task> = awaitMatching(repository.observeCompleted()) { true }

internal suspend fun RepositoryHarness.unfinishedBefore(week: WeekStart): List<Task> =
    awaitMatching(repository.observeUnfinishedBefore(week)) { true }

internal suspend fun RepositoryHarness.dueThrough(day: String): List<Task> =
    awaitMatching(repository.observeUnfinishedDueThrough(date(day))) { true }

internal suspend fun RepositoryHarness.weekTasks(week: WeekStart): List<Task> = awaitMatching(repository.observeWeek(week)) { true }

internal fun weekOf(day: String): WeekStart = WeekStart.containing(LocalDate.parse(day))

// Plan 003 fixtures: the week-bounded deadline rule and checklists.

private fun sql(value: String?): String = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

/**
 * Inserts a raw task row the way a v5 database could hold it, past the write boundary, so a test can read a
 * grandfathered week/deadline mismatch (C-1). Plain tasks: no series, mode `notes`. Use it only where a test needs a
 * deadline outside the week; every other fixture must use a valid pair or an Inbox task (fixture convention).
 *
 * [week] is the Monday of the assigned week or null for the Inbox; [due] is the deadline. Returns the stored task.
 */
internal suspend fun RepositoryHarness.insertLegacyRow(
    id: String,
    week: String?,
    due: String?,
    title: String = "Legacy $id",
    category: Category = TestCategories.RANDOM,
    notes: String? = null,
    createdAt: Long = 1_795_000_000_000L,
    completedAt: Long? = null,
    reminder: String? = null,
): Task {
    database.insertLegacyRow(id, week, due, title, category, notes, createdAt, completedAt, reminder)
    return checkNotNull(repository.getTask(TaskId(id))) { "legacy row $id was not stored" }
}

internal suspend fun DayflowDatabase.insertLegacyRow(
    id: String,
    week: String?,
    due: String?,
    title: String = "Legacy $id",
    category: Category = TestCategories.RANDOM,
    notes: String? = null,
    createdAt: Long = 1_795_000_000_000L,
    completedAt: Long? = null,
    reminder: String? = null,
) {
    rawExecute(
        "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
            "series_id, occurrence_date, reminder_at, reopened_at) VALUES (${sql(id)}, ${sql(title)}, ${sql(category.id.value)}, " +
            "${sql(notes)}, ${sql(week)}, $createdAt, ${completedAt ?: createdAt}, ${completedAt ?: "NULL"}, ${sql(due)}, " +
            "NULL, NULL, ${sql(reminder)}, NULL)",
    )
}

/** A row of `task_checklist_items` as stored. */
internal data class RawChecklistItem(
    val id: String,
    val taskId: String,
    val title: String,
    val position: Int,
    val checkedAt: Long?,
    val checkedByCompletion: Boolean,
    val sourceListId: String?,
    val sourceItemId: String?,
)

/** Every stored task checklist item, ordered by task then position. */
internal suspend fun DayflowDatabase.rawChecklistItems(): List<RawChecklistItem> = rawRows(
    "SELECT id, task_id, title, ${positionSql("task_checklist_items")}, checked_at, checked_by_completion, source_list_id, source_item_id " +
        "FROM task_checklist_items ORDER BY task_id, position, id",
).map {
    RawChecklistItem(it[0]!!, it[1]!!, it[2]!!, it[3]!!.toInt(), it[4]?.toLong(), it[5] == "1", it[6], it[7])
}

/** The titles of the stored items of [task], in position order. */
internal suspend fun DayflowDatabase.rawItemTitles(task: TaskId): List<String> =
    rawChecklistItems().filter { it.taskId == task.value }.map { it.title }

/** A row of `series_checklist_items`: series id, title, position, source list id and source item id. */
internal data class RawSeriesItem(val seriesId: String, val title: String, val position: Int, val sourceListId: String?, val sourceItemId: String?)

internal suspend fun DayflowDatabase.rawSeriesChecklistItems(): List<RawSeriesItem> = rawRows(
    "SELECT series_id, title, ${positionSql("series_checklist_items")}, source_list_id, source_item_id FROM series_checklist_items ORDER BY series_id, position, id",
).map { RawSeriesItem(it[0]!!, it[1]!!, it[2]!!.toInt(), it[3], it[4]) }

/** Stored `content_mode` of every task and series, keyed by id. */
internal suspend fun DayflowDatabase.rawTaskModes(): Map<String, String> =
    rawRows("SELECT id, content_mode FROM tasks").associate { it[0]!! to it[1]!! }

internal suspend fun DayflowDatabase.rawSeriesModes(): Map<String, String> =
    rawRows("SELECT id, content_mode FROM task_series").associate { it[0]!! to it[1]!! }

/** Items whose task row does not exist (the orphan invariant: always empty). */
internal suspend fun DayflowDatabase.orphanedChecklistItems(): List<String> = rawRows(
    "SELECT id FROM task_checklist_items WHERE task_id NOT IN (SELECT id FROM tasks)",
).map { it[0]!! }

internal fun checklistDraftItem(title: String, sourceListId: String? = null, sourceItemId: String? = null): ChecklistDraftItem =
    ChecklistDraftItem(ChecklistItemId.random(), title, sourceListId, sourceItemId)

/** The checklist of [id] as the editor reads it, in position order. */
internal suspend fun RepositoryHarness.checklist(id: TaskId): List<ChecklistItem> =
    checkNotNull(awaitMatching(repository.observeTaskChecklist(id)) { true }) { "task $id has no checklist (missing task)" }.items

/** [draft] as a checklist draft with [titles] as one-off items. */
internal fun TaskDraft.withChecklist(vararg titles: String): TaskDraft =
    copy(contentMode = TaskContentMode.CHECKLIST, notes = null, checklist = titles.map { checklistDraftItem(it) })

/** [draft] with the checklist of [task] kept as is (same ids, titles and order), ready to be modified. */
internal suspend fun RepositoryHarness.checklistDraftOf(task: Task): TaskDraft = draftOf(task).copy(
    contentMode = TaskContentMode.CHECKLIST,
    checklist = checklist(task.id).map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) },
)

internal suspend fun RepositoryHarness.tick(item: ChecklistItem, checked: Boolean = true) =
    repository.setChecklistItemChecked(item.id, checked)

/**
 * After an upgrade to v6 (AC-86): the checklist tables exist and are empty, every task and series reads mode `notes`
 * and the checklist API works on the migrated file.
 */
internal suspend fun DayflowDatabase.assertV6TablesAreNewAndTasksAreNotes() {
    kotlin.test.assertEquals(emptyList(), rawRows("SELECT id FROM task_checklist_items"), "task_checklist_items starts empty")
    kotlin.test.assertEquals(emptyList(), rawRows("SELECT id FROM series_checklist_items"), "series_checklist_items starts empty")
    kotlin.test.assertTrue(rawTaskModes().values.all { it == "notes" }, "every migrated task is a notes task: ${rawTaskModes()}")
    kotlin.test.assertTrue(rawSeriesModes().values.all { it == "notes" }, "every migrated series is a notes series: ${rawSeriesModes()}")
}
