package app.dayflow.data

import androidx.room.useReaderConnection
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import kotlin.test.assertIs
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

internal fun date(text: String): LocalDate = LocalDate.parse(text)

/** A row of the `task_series` table, read past the domain mapping (columns as in plan 001 section 3c). */
internal data class SeriesRow(
    val id: String,
    val repeatRule: String,
    val anchorDate: String,
    val untilDate: String?,
    val generatedThrough: String,
    val chainId: String,
    val startDate: String,
)

/**
 * A real file-backed repository for the recurrence tests, driven only through [TaskOperations] plus one raw
 * read of the series table. [clock] is the repository's clock; "today" is always passed to the repository explicitly.
 *
 * [idFactory] can be replaced to make id generation fail, which fails the surrounding write transaction.
 */
internal class RepositoryHarness(start: Instant = Instant.parse("2026-12-05T09:00:00Z")) {
    val databases = TestDatabases()
    val clock = TestClock(start)
    var idFactory: () -> TaskId = { TaskId.random() }

    private val name = databases.newName()
    lateinit var database: DayflowDatabase
        private set
    lateinit var repository: TaskRepository
        private set

    init {
        open()
    }

    private fun open() {
        database = databases.open(name)
        repository = TaskRepository(database, clock) { idFactory() }
    }

    /** Closes and reopens the same database file, as a process restart would. */
    fun reopen() {
        databases.close(database)
        open()
    }

    fun close() = databases.closeAndDeleteAll()

    fun draft(
        title: String = "Water plants",
        categoryId: String? = Category.RANDOM.id,
        notes: String? = null,
        due: String? = null,
        repeat: RepeatRule? = null,
        week: WeekStart? = null,
    ): TaskDraft {
        val dueDate = due?.let(::date)
        val weekStart = week ?: WeekStart.containing(dueDate ?: date("2026-12-07"))
        return TaskDraft(title, categoryId, notes, weekStart, dueDate, repeat)
    }

    suspend fun create(draft: TaskDraft): Task = assertIs<TaskCreated>(repository.createTask(draft)).task

    /** Creates a weekly series whose first occurrence is due on [due]. Nothing beyond that row is generated. */
    suspend fun createWeekly(due: String, title: String = "Water plants", notes: String? = null): Task =
        create(draft(title = title, notes = notes, due = due, repeat = RepeatRule.WEEKLY))

    suspend fun createDaily(due: String, title: String = "Take vitamins"): Task =
        create(draft(title = title, due = due, repeat = RepeatRule.DAILY))

    suspend fun prepare(today: String, through: String) = repository.prepareOccurrences(date(today), date(through))

    /** Every stored task whose assigned week lies in the weeks from [from] to [to], ordered by due date then id. */
    suspend fun tasks(from: String = "2026-09-28", to: String = "2027-03-01"): List<Task> {
        val last = WeekStart.containing(date(to))
        var week = WeekStart.containing(date(from))
        val all = mutableListOf<Task>()
        while (week <= last) {
            all += awaitMatching(repository.observeWeek(week)) { true }
            week = week.next()
        }
        return all.sortedWith(compareBy({ it.dueDate }, { it.id.value }))
    }

    suspend fun dueDates(from: String = "2026-09-28", to: String = "2027-03-01"): List<LocalDate?> =
        tasks(from, to).map { it.dueDate }

    /** The single task due on [due]; fails when there is none or more than one (a duplicate). */
    suspend fun taskOn(due: String): Task = tasks().filter { it.dueDate == date(due) }.also {
        check(it.size == 1) { "Expected exactly one task due $due but found ${it.size}: $it" }
    }.single()

    suspend fun series(): List<SeriesRow> = database.useReaderConnection { connection ->
        connection.usePrepared(
            "SELECT id, repeat_rule, anchor_date, until_date, generated_through, chain_id, start_date FROM task_series ORDER BY id",
        ) { statement ->
            buildList {
                while (statement.step()) {
                    add(
                        SeriesRow(
                            id = statement.getText(0),
                            repeatRule = statement.getText(1),
                            anchorDate = statement.getText(2),
                            untilDate = if (statement.isNull(3)) null else statement.getText(3),
                            generatedThrough = statement.getText(4),
                            chainId = statement.getText(5),
                            startDate = statement.getText(6),
                        ),
                    )
                }
            }
        }
    }

    suspend fun seriesOf(task: Task): SeriesRow {
        val id = checkNotNull(task.occurrence) { "$task is not part of a series" }.seriesId.value
        return series().single { it.id == id }
    }
}

internal fun dates(vararg text: String): List<LocalDate> = text.map(::date)
