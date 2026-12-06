package app.dayflow.data

import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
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
    category: Category = Category.RANDOM,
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
    repeat = task.occurrence?.takeIf { it.repeatsAfter }?.rule,
    reminderAt = task.reminderAt,
)

internal suspend fun RepositoryHarness.createInbox(
    title: String = "Call the bank",
    notes: String? = null,
    due: String? = null,
    reminder: String? = null,
): Task = assertIs<TaskCreated>(repository.createTask(inboxDraft(title, notes, due, reminder))).task

internal suspend fun RepositoryHarness.inbox(): List<Task> = awaitMatching(repository.observeInbox()) { true }

internal suspend fun RepositoryHarness.completedTasks(): List<Task> = awaitMatching(repository.observeCompleted()) { true }

internal suspend fun RepositoryHarness.unfinishedBefore(week: WeekStart): List<Task> =
    awaitMatching(repository.observeUnfinishedBefore(week)) { true }

internal suspend fun RepositoryHarness.dueThrough(day: String): List<Task> =
    awaitMatching(repository.observeUnfinishedDueThrough(date(day))) { true }

internal suspend fun RepositoryHarness.weekTasks(week: WeekStart): List<Task> = awaitMatching(repository.observeWeek(week)) { true }

internal fun weekOf(day: String): WeekStart = WeekStart.containing(LocalDate.parse(day))
