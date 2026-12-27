package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.testing.TestCategories
import androidx.room.useReaderConnection
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus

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
    val weekdays: String? = null,
    val dueOffsetDays: Int? = null,
)

/**
 * A real file-backed repository for the recurrence tests, driven only through [TaskOperations] plus one raw
 * read of the series table. [clock] is the repository's clock; "today" is always passed to the repository explicitly.
 *
 * [idFactory] gives the ids of created tasks ([create]). Generation derives its own ids but calls it once per occurrence
 * it considers, so a replacement that throws fails the surrounding write transaction.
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
        repository = TaskRepository(database, clock) { idFactory(); Unit }
    }

    /** Closes and reopens the same database file, as a process restart would. */
    fun reopen() {
        databases.close(database)
        open()
    }

    fun close() = databases.closeAndDeleteAll()

    fun draft(
        title: String = "Water plants",
        categoryId: String? = TestCategories.RANDOM.id.value,
        notes: String? = null,
        due: String? = null,
        repeat: RepeatRule? = null,
        week: WeekStart? = null,
    ): TaskDraft {
        val dueDate = due?.let(::date)
        val weekStart = week ?: WeekStart.containing(dueDate ?: date("2026-12-07"))
        return TaskDraft(title, categoryId?.let(::CategoryId), notes, weekStart, dueDate, repeat?.let(::RepeatSchedule))
    }

    /**
     * Creates [draft] with the caller's [today] (default: the clock's date). A Daily or Choose-days series starts from
     * it (plan revision 003 section A), so a test whose series existed before the clock's date passes that date.
     */
    suspend fun create(draft: TaskDraft, today: LocalDate = clock.today()): Task =
        assertIs<TaskCreated>(repository.createTask(draft, today, idFactory())).task

    /** Creates a weekly series whose first occurrence is due on [due]. Nothing beyond that row is generated. */
    suspend fun createWeekly(due: String, title: String = "Water plants", notes: String? = null): Task =
        create(draft(title = title, notes = notes, due = due, repeat = RepeatRule.WEEKLY))

    /**
     * Creates a daily series due on [due], created on [today] (default: the clock's date). Its first week, from
     * max(the due week's Monday, [today]) to that week's Sunday, is generated at once (plan revision 003 section A).
     */
    suspend fun createDaily(due: String, title: String = "Take vitamins", today: String? = null): Task =
        create(draft(title = title, due = due, repeat = RepeatRule.DAILY), today?.let(::date) ?: clock.today())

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
            "SELECT id, repeat_rule, anchor_date, until_date, generated_through, chain_id, start_date, weekdays, " +
                "due_offset_days FROM task_series ORDER BY id",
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
                            weekdays = if (statement.isNull(7)) null else statement.getText(7),
                            dueOffsetDays = if (statement.isNull(8)) null else statement.getLong(8).toInt(),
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

/**
 * The chain invariant (plan 003 I-1 and K-3), checked on the stored data after an operation.
 *
 * A row's chain position is max(occurrence date, its series' start date). Rows whose occurrence date is before their
 * series' start (a piece anchored before the split date, with its first row moved back; the accepted R-6 case) are
 * left out of the position checks, because they stand for the occurrence they replaced, not for their own date.
 *
 * 1. No two unfinished rows of one chain share a position.
 * 2. Generation cannot add a second occurrence: for every day up to mid 2027, the unfinished rows of the chain at that
 *    position plus the pieces that would still generate that day (after their high-water mark, on their grid, up to
 *    their last date, with no row of their own on it) number at most one. Completed rows of other pieces count as
 *    holders there too, so re-enabling cannot lead to a second row beside a completed one.
 */
internal suspend fun RepositoryHarness.assertChainInvariant(stage: String = "") {
    val all = series()
    val byId = all.associateBy { it.id }
    val rows = tasks(from = "2026-09-28", to = "2027-06-30").filter { it.occurrence != null }
    val where = if (stage.isEmpty()) "" else " ($stage)"

    all.groupBy { it.chainId }.forEach { (chain, pieces) ->
        val chainRows = rows.filter { byId.getValue(it.occurrence!!.seriesId.value).chainId == chain }
        val regular = chainRows.mapNotNull { row ->
            val piece = byId.getValue(row.occurrence!!.seriesId.value)
            val occurrenceDate = row.occurrence!!.occurrenceDate
            val start = date(piece.startDate)
            if (occurrenceDate < start) null else maxOf(occurrenceDate, start) to row
        }

        regular.filter { !it.second.isCompleted }.groupBy { it.first }.forEach { (position, held) ->
            assertEquals(
                1,
                held.size,
                "chain $chain$where: ${held.size} unfinished rows at chain position $position: " +
                    held.map { "${it.second.id.value} in ${it.second.occurrence!!.seriesId.value}" },
            )
        }

        var day = date("2026-09-28")
        val horizon = date("2027-06-30")
        while (day <= horizon) {
            val holders = regular.count { it.first == day }
            val generators = pieces.filter { piece ->
                day > date(piece.generatedThrough) &&
                    day >= date(piece.anchorDate) &&
                    (piece.untilDate == null || day <= date(piece.untilDate)) &&
                    onGrid(piece, day) &&
                    chainRows.none { it.occurrence!!.seriesId.value == piece.id && it.occurrence!!.occurrenceDate == day }
            }
            assertTrue(
                holders + generators.size <= 1,
                "chain $chain$where: $day is held by $holders row(s) and would be generated by ${generators.map { it.id }}",
            )
            day = day.plus(1, DateTimeUnit.DAY)
        }
    }
}

private fun onGrid(piece: SeriesRow, day: LocalDate): Boolean = when (RepeatRule.fromId(piece.repeatRule)) {
    RepeatRule.DAILY -> true
    RepeatRule.WEEKLY -> date(piece.anchorDate).daysUntil(day) % 7 == 0
    RepeatRule.WEEKDAYS -> day.dayOfWeek.isoDayNumber in checkNotNull(piece.weekdays).split(',').map(String::toInt)
    null -> error("Unknown repeat rule ${piece.repeatRule}")
}
