package app.dayflow.data

import app.dayflow.testing.TestCategories
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemList
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListDetail
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListKind
import app.dayflow.lists.ListSummary
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

/** Shared fixtures for the Lists repository, trip, linked-task, import, persistence and migration tests. */

/** Every row of the four list tables, each ordered by id and read past the domain mapping. */
internal suspend fun DayflowDatabase.rawListTables(): Map<String, List<List<String?>>> =
    listOf("lists", "list_items", "checklist_trips", "checklist_trip_items").associateWith { table ->
        rawRows("SELECT * FROM $table ORDER BY id")
    }

/** Every row of `tasks` and `task_series`, every column, for "no task changed" comparisons. */
internal suspend fun DayflowDatabase.rawTaskTables(): Map<String, List<List<String?>>> =
    listOf("tasks", "task_series").associateWith { table -> rawRows("SELECT * FROM $table ORDER BY id") }

internal suspend fun DayflowDatabase.count(table: String): Int = rawRows("SELECT COUNT(*) FROM $table").single().single()!!.toInt()

/** A database with the four list tables and the task tables, a real file, a manual clock and predictable ids. */
internal class ListHarness(start: Instant = Instant.parse("2026-12-05T09:00:00Z")) {
    val databases = TestDatabases()
    val clock = TestClock(start)
    private val name = databases.newName()
    private var counter = 0

    /** Ids ListRepository generates, in creation order. Replace it to make id generation fail mid-transaction. */
    var idFactory: () -> String = { "11111111-0000-4000-8000-" + (++counter).toString().padStart(12, '0') }

    lateinit var database: DayflowDatabase
        private set
    lateinit var tasks: TaskRepository
        private set
    lateinit var lists: ListRepository
        private set

    init {
        open()
    }

    private fun open() {
        database = databases.open(name)
        tasks = TaskRepository(database, clock)
        lists = ListRepository(database, clock) { idFactory() }
    }

    /** Closes and reopens the same database file, as a process restart would. */
    fun reopen() {
        databases.close(database)
        open()
    }

    /** A second repository on the same file while the first stays open, as after a process kill without clean shutdown. */
    fun openSecondRepository(): ListRepository = ListRepository(databases.open(name), clock) { idFactory() }

    fun close() = databases.closeAndDeleteAll()

    suspend fun createList(name: String = "Usual groceries", kind: ListKind = ListKind.LIST): ItemList =
        assertIs<ListCreated>(lists.createList(name, kind)).list

    suspend fun addItem(list: ListId, title: String): ListItem = assertIs<ItemAdded>(lists.addItem(list, title)).item

    suspend fun addItems(list: ListId, vararg titles: String): List<ListItem> = titles.map { addItem(list, it) }

    /** A list of [kind] with the given items, in that order. */
    suspend fun listWith(kind: ListKind, vararg titles: String, name: String = "Usual groceries"): Pair<ItemList, List<ListItem>> {
        val list = createList(name, kind)
        return list to addItems(list.id, *titles)
    }

    suspend fun detail(id: ListId): ListDetail? = awaitMatching(lists.observeList(id)) { true }

    suspend fun items(id: ListId): List<ListItem> = checkNotNull(detail(id)) { "list $id is missing" }.items

    suspend fun titles(id: ListId): List<String> = items(id).map { it.title }

    suspend fun summaries(): List<ListSummary> = awaitMatching(lists.observeLists()) { true }

    /** A task in [week] (the week of 7 Dec 2026 by default), or in the Inbox when [week] is null. */
    suspend fun task(
        title: String,
        week: WeekStart? = weekOf("2026-12-07"),
        category: Category = TestCategories.RANDOM,
        notes: String? = null,
        due: String? = null,
    ): Task = assertIs<TaskCreated>(
        tasks.createTask(TaskDraft(title, category.id, notes, week, due?.let(::date)), clock.today(), TaskId.random()),
    ).task

    /** All list tables and task tables together, to prove that an operation wrote nothing. */
    suspend fun everything(): Map<String, List<List<String?>>> = database.rawListTables() + database.rawTaskTables()

    /** Runs [block] and asserts that no row of any list or task table changed. */
    suspend fun assertNothingWritten(label: String, block: suspend () -> Unit) {
        val before = everything()
        block()
        assertEquals(before, everything(), "$label wrote something")
    }
}

/** The title and week of every task, as the planner shows it, for compact assertions. */
internal fun List<Task>.brief(): List<String> = map { "${it.title}@${it.weekStart ?: "inbox"}" }

/**
 * After an upgrade from v1 to v4 to the current schema (AC-73, AC-86): the four list tables exist and are empty, the two
 * checklist tables exist and are empty, every task and series reads mode `notes`, and a list works on the migrated file
 * without touching a single task or series row.
 */
internal suspend fun DayflowDatabase.assertListTablesAreNewAndUsable(clock: kotlin.time.Clock) {
    assertV6TablesAreNewAndTasksAreNotes()
    assertEquals(
        listOf("lists", "list_items", "checklist_trips", "checklist_trip_items").associateWith { emptyList<List<String?>>() },
        rawListTables(),
        "the four tables are created empty",
    )
    val tasksBefore = rawTaskTables()
    val repository = ListRepository(this, clock)

    val list = assertIs<ListCreated>(repository.createList("Ideas", ListKind.LIST)).list
    assertIs<ItemAdded>(repository.addItem(list.id, "First idea"))

    assertEquals(listOf("First idea"), awaitMatching(repository.observeList(list.id)) { true }?.items?.map { it.title })
    assertEquals(tasksBefore, rawTaskTables(), "using the new tables changed no task or series row")
}
