package app.dayflow.data

import app.dayflow.testing.TestCategories
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListDeleted
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade from a real schema-v5 database file to v6 (AC-86, C-1, C-2; plan 003 sections 6 and 7). The v5 file is built
 * with raw SQL copied from the exported `schemas/.../5.json`, so Room's schema validation on open must pass, nothing
 * the owner stored may change, and the trip tables and rows are kept byte for byte.
 *
 * The fixture: a weekly series with a reminder template and three rows (one completed, one reopened, one open); an
 * Inbox task; two tasks linked from list items (one completed, one unfinished); a task whose deadline lies outside
 * its week (a grandfathered v5 row, Mon 7 Dec in the week of 30 Nov); a List, a Shopping list and a Checklist with
 * items (a linked pair, a checked item, a dangling link); an `in_progress` trip on the Shopping list (one skipped row,
 * one bought row, one extra, one non-ASCII title) and a `preparing` trip on the Checklist.
 *
 * The v1 to v4 paths to the current version are covered by [TaskMigrationTest], [TaskMigrationV3Test],
 * [TaskMigrationV4Test] and [ListMigrationV5Test], which each assert the new tables, mode `notes` and version 6.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV6Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')

    private val water = "a0000000-0000-4000-8000-00000000000a"

    private val taskColumns = listOf(
        "id", "title", "category_id", "notes", "week_start", "created_at", "updated_at", "completed_at", "due_date",
        "series_id", "occurrence_date", "reminder_at", "reopened_at",
    )
    private val taskNumbers = setOf("created_at", "updated_at", "completed_at", "reopened_at")
    private val seriesColumns = listOf(
        "id", "chain_id", "title", "category_id", "notes", "repeat_rule", "anchor_date", "start_date", "until_date",
        "generated_through", "created_at", "updated_at", "reminder_offset_days", "reminder_time",
    )
    private val seriesNumbers = setOf("created_at", "updated_at", "reminder_offset_days")

    private val seriesRows: List<List<String?>> = listOf(
        listOf(water, water, "Water plants", "random", "Ficus", "weekly", "2026-11-27", "2026-11-27", null, "2026-12-11", "1795000000000", "1795000000000", "-1", "18:30"),
    )

    private val taskRows: List<List<String?>> = listOf(
        listOf(id(1), "Water plants", "random", "Ficus", weekOf("2026-11-27").toString(), "1795000000001", "1795300000000", "1795300000000", "2026-11-27", water, "2026-11-27", "2026-11-26T18:30", null),
        listOf(id(2), "Water plants", "random", "Ficus", weekOf("2026-12-04").toString(), "1795000000002", "1795650000000", null, "2026-12-04", water, "2026-12-04", "2026-12-03T18:30", "1795650000000"),
        listOf(id(3), "Water plants", "random", "Ficus", weekOf("2026-12-11").toString(), "1795000000003", "1795000001003", null, "2026-12-11", water, "2026-12-11", "2026-12-10T18:30", null),
        listOf(id(4), "Call the bank", "random", "Ask about it's fees\nBring the ID", null, "1795100000000", "1795100001000", null, "2026-12-20", null, null, "2026-12-19T09:00", null),
        listOf(id(5), "Stretch", "fitness", null, weekOf("2026-11-30").toString(), "1795200000000", "1795900000000", "1795900000000", null, null, null, null, null),
        listOf(id(6), "Book dentist", "personal_development", "Bring\nthe card", weekOf("2026-12-07").toString(), "1795300000000", "1796000000000", null, "2026-12-10", null, null, "2026-12-05T08:00", "1795950000000"),
        // Grandfathered (C-1): the deadline, Mon 7 Dec, lies outside the assigned week of 30 Nov to 6 Dec.
        listOf(id(7), "Pay rent", "random", null, weekOf("2026-11-30").toString(), "1795400000000", "1795400000000", null, "2026-12-07", null, null, "2026-12-06T09:00", null),
    )

    private val listColumns = listOf("id", "name", "kind", "created_at", "updated_at")
    private val listNumbers = setOf("created_at", "updated_at")
    private val itemColumns = listOf("id", "list_id", "title", "position", "checked_at", "linked_task_id", "created_at", "updated_at")
    private val itemNumbers = setOf("position", "checked_at", "created_at", "updated_at")
    private val tripColumns = listOf("id", "list_id", "phase", "started_at", "updated_at")
    private val tripNumbers = setOf("started_at", "updated_at")
    private val tripItemColumns = listOf("id", "trip_id", "source_item_id", "title", "position", "skipped", "bought_at")
    private val tripItemNumbers = setOf("position", "skipped", "bought_at")

    private val features = "11111111-0000-4000-8000-000000000001"
    private val groceries = "11111111-0000-4000-8000-000000000002"
    private val packing = "11111111-0000-4000-8000-000000000003"

    private val listRows: List<List<String?>> = listOf(
        listOf(features, "Dayflow features", "list", "1795000000000", "1795000000100"),
        listOf(groceries, "Usual groceries", "shopping", "1795000000001", "1795000000200"),
        listOf(packing, "Packing", "checklist", "1795000000002", "1795000000300"),
    )

    private fun item(n: Int, list: String, title: String, position: Int, checked: String? = null, link: String? = null) =
        listOf("22222222-0000-4000-8000-" + n.toString().padStart(12, '0'), list, title, position.toString(), checked, link, "1795000000010", "1795000000020")

    private val itemRows: List<List<String?>> = listOf(
        item(1, features, "Write roadmap", 0, link = id(5)), // linked to a completed task
        item(2, features, "Call the bank idea", 1, link = id(4)), // linked to an unfinished task
        item(3, features, "Checked idea", 2, checked = "1795500000000"),
        item(4, features, "Dangling idea", 3, link = "99999999-0000-4000-8000-0000000000aa"), // no such task
        item(5, features, "Plain idea", 4),
        item(6, groceries, "Bread", 0),
        item(7, groceries, "Eggs", 1),
        item(8, groceries, "Jalapeño ✓", 2),
        item(9, packing, "Passport", 0),
        item(10, packing, "Charger", 1),
    )

    private val tripRows: List<List<String?>> = listOf(
        listOf("33333333-0000-4000-8000-000000000001", groceries, "in_progress", "1795600000000", "1795700000000"),
        listOf("33333333-0000-4000-8000-000000000002", packing, "preparing", "1795600000001", "1795700000001"),
    )

    private fun tripItem(n: Int, trip: Int, source: Int?, title: String, position: Int, skipped: Int = 0, bought: String? = null) =
        listOf(
            "44444444-0000-4000-8000-" + n.toString().padStart(12, '0'),
            "33333333-0000-4000-8000-" + trip.toString().padStart(12, '0'),
            source?.let { "22222222-0000-4000-8000-" + it.toString().padStart(12, '0') },
            title, position.toString(), skipped.toString(), bought,
        )

    private val tripItemRows: List<List<String?>> = listOf(
        tripItem(1, 1, 6, "Bread", 0, skipped = 1), // skipped
        tripItem(2, 1, 7, "Eggs", 1, bought = "1795650000000"), // bought
        tripItem(3, 1, null, "Coffee", 2), // an extra, no source item
        tripItem(4, 1, 8, "Jalapeño ✓", 3), // non-ASCII bytes
        tripItem(5, 2, 9, "Passport", 0),
        tripItem(6, 2, null, "Sunscreen", 1),
    )

    private fun literal(value: String?, numeric: Boolean): String = when {
        value == null -> "NULL"
        numeric -> value
        else -> "'" + value.replace("'", "''") + "'"
    }

    private fun insert(table: String, columns: List<String>, numbers: Set<String>, row: List<String?>): String =
        "INSERT INTO $table (${columns.joinToString()}) VALUES (" +
            columns.indices.joinToString { literal(row[it], columns[it] in numbers) } + ")"

    /** Creates the v5 file exactly as Room 2.8.5 created it from `5.json`: tables, indexes, master row, user_version 5. */
    private fun createV5Database(name: String) {
        databases.track(name)
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        AndroidSQLiteDriver().open(path).use { connection ->
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `tasks` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `category_id` TEXT NOT NULL, " +
                    "`notes` TEXT, `week_start` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "`completed_at` INTEGER, `due_date` TEXT, `series_id` TEXT, `occurrence_date` TEXT, `reminder_at` TEXT, " +
                    "`reopened_at` INTEGER, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_week_start` ON `tasks` (`week_start`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_due_date` ON `tasks` (`due_date`)")
            connection.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_tasks_series_id_occurrence_date` ON `tasks` (`series_id`, `occurrence_date`)",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_completed_at` ON `tasks` (`completed_at`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_tasks_reminder_at` ON `tasks` (`reminder_at`)")
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `task_series` (`id` TEXT NOT NULL, `chain_id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`category_id` TEXT NOT NULL, `notes` TEXT, `repeat_rule` TEXT NOT NULL, `anchor_date` TEXT NOT NULL, " +
                    "`start_date` TEXT NOT NULL, `until_date` TEXT, `generated_through` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, `reminder_offset_days` INTEGER, `reminder_time` TEXT, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_task_series_chain_id` ON `task_series` (`chain_id`)")
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `lists` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `list_items` (`id` TEXT NOT NULL, `list_id` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                    "`position` INTEGER NOT NULL, `checked_at` INTEGER, `linked_task_id` TEXT, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_list_items_list_id_position` ON `list_items` (`list_id`, `position`)")
            connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_list_items_linked_task_id` ON `list_items` (`linked_task_id`)")
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `checklist_trips` (`id` TEXT NOT NULL, `list_id` TEXT NOT NULL, `phase` TEXT NOT NULL, " +
                    "`started_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_checklist_trips_list_id` ON `checklist_trips` (`list_id`)")
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `checklist_trip_items` (`id` TEXT NOT NULL, `trip_id` TEXT NOT NULL, `source_item_id` TEXT, " +
                    "`title` TEXT NOT NULL, `position` INTEGER NOT NULL, `skipped` INTEGER NOT NULL, `bought_at` INTEGER, PRIMARY KEY(`id`))",
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_checklist_trip_items_trip_id` ON `checklist_trip_items` (`trip_id`)")
            connection.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            connection.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'e3fd4f7bfbc27950751336202df1b223')",
            )
            seriesRows.forEach { connection.execSQL(insert("task_series", seriesColumns, seriesNumbers, it)) }
            taskRows.forEach { connection.execSQL(insert("tasks", taskColumns, taskNumbers, it)) }
            listRows.forEach { connection.execSQL(insert("lists", listColumns, listNumbers, it)) }
            itemRows.forEach { connection.execSQL(insert("list_items", itemColumns, itemNumbers, it)) }
            tripRows.forEach { connection.execSQL(insert("checklist_trips", tripColumns, tripNumbers, it)) }
            tripItemRows.forEach { connection.execSQL(insert("checklist_trip_items", tripItemColumns, tripItemNumbers, it)) }
            connection.execSQL("PRAGMA user_version = 5")
        }
    }

    private fun userVersion(name: String): Long =
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            connection.prepare("PRAGMA user_version").use { statement ->
                statement.step()
                statement.getLong(0)
            }
        }

    private suspend fun DayflowDatabase.rows(table: String, columns: List<String>) =
        rawRows("SELECT ${columns.joinToString()} FROM $table ORDER BY id".withVisiblePosition(table))

    private fun sorted(rows: List<List<String?>>) = rows.sortedBy { it[0] }

    private suspend fun upgraded(): DayflowDatabase {
        val name = databases.newName()
        createV5Database(name)
        return databases.open(name)
    }

    // Tasks and series

    @Test
    fun keepsEveryTaskAndSeriesRowIdAndFieldAndAddsModeNotes() = runTest {
        val database = upgraded()

        assertEquals(sorted(taskRows), database.rows("tasks", taskColumns), "every task row, every v5 column")
        assertEquals(sorted(seriesRows), database.rows("task_series", seriesColumns), "every series row and template, every v5 column")
        assertEquals(taskRows.associate { it[0]!! to "notes" }, database.rawTaskModes(), "every task is a notes task")
        assertEquals(mapOf(water to "notes"), database.rawSeriesModes(), "every series is a notes series")
    }

    @Test
    fun everyTaskReadsBackAsANotesTaskWithoutProgress() = runTest {
        val repository = TaskRepository(upgraded(), clock)

        taskRows.forEach { row ->
            val task = checkNotNull(repository.getTask(TaskId(row[0]!!))) { "task ${row[0]} missing" }
            assertEquals(row[1], task.title)
            assertEquals(row[3], task.notes)
            assertEquals(row[4], task.weekStart?.toString())
            assertEquals(row[8], task.dueDate?.toString())
            assertEquals(row[11], task.reminderAt?.toString())
            assertEquals(row[12]?.toLong(), task.reopenedAt?.toEpochMilliseconds())
            assertEquals(TaskContentMode.NOTES, task.contentMode)
            assertNull(task.checklistProgress, "a notes task shows no progress")
        }
    }

    @Test
    fun theUpgradeWritesNothingToAGrandfatheredWeekDeadlineMismatch() = runTest {
        val database = upgraded()
        val repository = TaskRepository(database, clock)

        val rent = checkNotNull(repository.getTask(TaskId(id(7))))

        assertEquals(weekOf("2026-11-30"), rent.weekStart)
        assertEquals(date("2026-12-07"), rent.dueDate)
        assertEquals(sorted(taskRows).single { it[0] == id(7) }, database.rows("tasks", taskColumns).single { it[0] == id(7) })
        assertEquals(listOf(rent), awaitMatching(repository.observeWeek(weekOf("2026-11-30"))) { true }.filter { it.id == rent.id })
    }

    @Test
    fun theSeriesKeepsGeneratingWithoutDuplicatesAndGeneratedRowsAreNotesTasks() = runTest {
        val database = upgraded()
        val repository = TaskRepository(database, clock)

        repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))
        repository.prepareOccurrences(date("2026-12-07"), date("2027-01-08"))

        val dueDates = awaitMatching(repository.observeUnfinishedDueThrough(date("2027-02-01"))) { true }
            .filter { it.occurrence?.seriesId?.value == water }
        assertEquals(
            dates("2026-12-04", "2026-12-11", "2026-12-18", "2026-12-25", "2027-01-01", "2027-01-08"),
            dueDates.map { it.dueDate }.sortedBy { it },
        )
        assertTrue(dueDates.all { it.contentMode == TaskContentMode.NOTES })
        assertEquals(emptyList(), database.rawChecklistItems(), "a notes series copies no items")
    }

    // The new tables

    @Test
    fun createsTheTwoChecklistTablesEmpty() = runTest {
        val database = upgraded()

        database.assertV6TablesAreNewAndTasksAreNotes()
    }

    @Test
    fun aChecklistTaskCanBeCreatedTickedAndCompletedOnTheMigratedFile() = runTest {
        val database = upgraded()
        val repository = TaskRepository(database, clock)
        val tasksBefore = database.rows("tasks", taskColumns)

        val draft = TaskDraft("Pack", TestCategories.RANDOM.id, null, weekOf("2026-12-07"), contentMode = TaskContentMode.CHECKLIST)
            .copy(checklist = listOf(checklistDraftItem("Passport"), checklistDraftItem("Charger")))
        val created = assertIs<TaskCreated>(repository.createTask(draft, clock.today(), TaskId.random())).task
        val items = checkNotNull(awaitMatching(repository.observeTaskChecklist(created.id)) { true }).items
        assertEquals(listOf("Passport", "Charger"), items.map { it.title })
        assertIs<ChecklistItemUpdated>(repository.setChecklistItemChecked(items[0].id, true))

        assertEquals(2, database.rawChecklistItems().size)
        assertEquals(tasksBefore, database.rows("tasks", taskColumns).filter { it[0] != created.id.value }, "no migrated task changed")
    }

    @Test
    fun theContentModeColumnDefaultsToNotesForARowThatDoesNotNameIt() = runTest {
        val database = upgraded()

        database.insertLegacyRow(id(50), week = null, due = null)

        assertEquals("notes", database.rawTaskModes().getValue(id(50)))
    }

    // Lists: kinds, items, trips

    @Test
    fun keepsEveryListAndItemColumnExceptThatShoppingReadsChecklist() = runTest {
        val database = upgraded()

        val expectedLists = sorted(listRows).map { row -> if (row[2] == "shopping") row.toMutableList().also { it[2] = "checklist" } else row }
        assertEquals(expectedLists, database.rows("lists", listColumns), "the only list change is the relabelled kind")
        assertEquals(sorted(itemRows), database.rows("list_items", itemColumns), "every item column, links and checks included")
    }

    @Test
    fun theListsReadsShowTheThreeListsWithTheirKindsAndItemsAndHideTheTrips() = runTest {
        val database = upgraded()
        val lists = ListRepository(database, clock)

        val summaries = awaitMatching(lists.observeLists()) { true }

        assertEquals(
            listOf("Dayflow features" to ListKind.LIST, "Usual groceries" to ListKind.CHECKLIST, "Packing" to ListKind.CHECKLIST),
            summaries.map { it.list.name to it.list.kind },
        )
        assertEquals(listOf(5, 3, 2), summaries.map { it.itemCount }, "trip items are not list items")
        val groceriesDetail = checkNotNull(awaitMatching(lists.observeList(ListId(groceries))) { true })
        assertEquals(listOf("Bread", "Eggs", "Jalapeño ✓"), groceriesDetail.items.map { it.title })
        assertTrue(groceriesDetail.items.all { it.link == null && !it.isChecked }, "no trip state leaks into the items")
    }

    @Test
    fun linkedCheckedAndDanglingItemsReadAsBefore() = runTest {
        val lists = ListRepository(upgraded(), clock)

        val items = checkNotNull(awaitMatching(lists.observeList(ListId(features))) { true }).items

        assertEquals(listOf(true, false, true, false, false), items.map { it.isChecked })
        assertEquals(TaskId(id(5)), items[0].link?.taskId, "linked to the completed task")
        assertTrue(items[0].link?.completedAt != null)
        assertEquals(TaskId(id(4)), items[1].link?.taskId, "linked to the unfinished task")
        assertNull(items[3].link, "a dangling link reads as unlinked")
        assertEquals(Instant.fromEpochMilliseconds(1_795_500_000_000L), items[2].checkedAt)
    }

    @Test
    fun theTripRowsAreByteIdenticalAndNoReadOrOperationTouchesThem() = runTest {
        val database = upgraded()
        val lists = ListRepository(database, clock)
        val tasks = TaskRepository(database, clock)

        assertEquals(sorted(tripRows), database.rows("checklist_trips", tripColumns), "every trip column")
        assertEquals(sorted(tripItemRows), database.rows("checklist_trip_items", tripItemColumns), "every trip item column")
        val bytesBefore = database.tripBytes()

        // Use the app the way a user would, over every list.
        awaitMatching(lists.observeLists()) { true }
        listOf(features, groceries, packing).forEach { awaitMatching(lists.observeList(ListId(it))) { true } }
        awaitMatching(tasks.observeChecklistTemplates()) { true }
        assertIs<ItemAdded>(lists.addItem(ListId(groceries), "Milk"))
        lists.editItem(ListItemId("22222222-0000-4000-8000-000000000006"), "Sourdough")
        lists.moveItem(ListItemId("22222222-0000-4000-8000-000000000007"), 0)
        lists.deleteItem(ListItemId("22222222-0000-4000-8000-000000000008"))
        lists.renameList(ListId(packing), "Holiday packing")
        lists.addFromTasks(ListId(packing), setOf(TaskId(id(6))))

        assertEquals(bytesBefore, database.tripBytes(), "trip rows are byte-identical after using the lists")
    }

    @Test
    fun deletingAListLeavesItsRetainedTripRowsUntouched() = runTest {
        val database = upgraded()
        val lists = ListRepository(database, clock)
        val tripsBefore = database.rows("checklist_trips", tripColumns)
        val tripItemsBefore = database.rows("checklist_trip_items", tripItemColumns)

        assertEquals(ListDeleted(ListId(groceries)), lists.deleteList(ListId(groceries)))
        assertEquals(ListDeleted(ListId(packing)), lists.deleteList(ListId(packing)))

        assertEquals(tripsBefore, database.rows("checklist_trips", tripColumns), "the rows of a deleted list are retained")
        assertEquals(tripItemsBefore, database.rows("checklist_trip_items", tripItemColumns))
        assertEquals(emptyList(), database.rawRows("SELECT id FROM list_items WHERE list_id IN ('$groceries', '$packing')"))
    }

    @Test
    fun aRawShoppingKindWrittenAfterTheUpgradeReadsAsAChecklist() = runTest {
        val database = upgraded()
        val lists = ListRepository(database, clock)
        database.rawExecute("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('late-shop', 'Late shop', 'shopping', 1795100000000, 1795100000000)")

        val kinds = awaitMatching(lists.observeLists()) { true }.associate { it.list.name to it.list.kind }

        assertEquals(ListKind.CHECKLIST, kinds["Late shop"], "an old build or a restore can still write the old kind; it must not crash a read")
        assertTrue(awaitMatching(TaskRepository(database, clock).observeChecklistTemplates()) { true }.any { it.name == "Late shop" })
        assertEquals(ListKind.CHECKLIST, ListKind.fromId("shopping"))
    }

    @Test
    fun theChecklistKindsAreOfferedAsTemplatesOldestFirst() = runTest {
        val tasks = TaskRepository(upgraded(), clock)

        val templates = awaitMatching(tasks.observeChecklistTemplates()) { true }

        assertEquals(listOf("Usual groceries", "Packing"), templates.map { it.name })
        assertEquals(listOf("Bread", "Eggs", "Jalapeño ✓"), templates[0].items.map { it.title })
        assertEquals(listOf("Passport", "Charger"), templates[1].items.map { it.title })
    }

    @Test
    fun aNewListOfEachKindStillWorksOnTheMigratedFile() = runTest {
        val lists = ListRepository(upgraded(), clock)

        val list = assertIs<ListCreated>(lists.createList("Ideas", ListKind.LIST)).list
        val checklist = assertIs<ListCreated>(lists.createList("Hiking", ListKind.CHECKLIST)).list

        assertEquals(listOf(ListKind.LIST, ListKind.CHECKLIST), listOf(list.kind, checklist.kind))
        assertEquals(5, awaitMatching(lists.observeLists()) { true }.size)
    }

    // Version, wipe and the committed schema

    @Test
    fun leavesVersionSixAndWipesNothingOnTheNextOpen() = runTest {
        val name = databases.newName()
        createV5Database(name)
        val database = databases.open(name)
        TaskRepository(database, clock).getTask(TaskId(id(1))) // forces the open and the migration
        databases.close(database)

        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        val reopened = databases.open(name)
        assertEquals(sorted(taskRows), reopened.rows("tasks", taskColumns))
        assertEquals(sorted(tripItemRows), reopened.rows("checklist_trip_items", tripItemColumns))
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun dataWrittenAfterTheUpgradeSurvivesReopeningAndLeavesMigratedRowsIntact() = runTest {
        val name = databases.newName()
        createV5Database(name)
        val first = databases.open(name)
        val repository = TaskRepository(first, clock)
        val draft = TaskDraft("Pack", TestCategories.RANDOM.id, null, weekOf("2026-12-14"), contentMode = TaskContentMode.CHECKLIST)
            .copy(checklist = listOf(checklistDraftItem("Passport")))
        val created = assertIs<TaskCreated>(repository.createTask(draft, clock.today(), TaskId.random())).task
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(sorted(taskRows), reopened.rows("tasks", taskColumns).filter { it[0] != created.id.value })
        assertEquals(listOf("Passport"), reopened.rawItemTitles(created.id))
        assertEquals(sorted(tripRows), reopened.rows("checklist_trips", tripColumns))
        val reread = checkNotNull(TaskRepository(reopened, clock).getTask(created.id))
        assertEquals(TaskContentMode.CHECKLIST, reread.contentMode)
    }

    @Test
    fun aDatabaseFromANewerVersionIsNotWipedAndFailsWithTheDowngradeError() = runTest {
        val name = databases.newName()
        createV5Database(name)
        val first = databases.open(name)
        TaskRepository(first, clock).getTask(TaskId(id(1)))
        databases.close(first)
        // current schema version (16) + 1: a file written by a newer app version than this build knows
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { it.execSQL("PRAGMA user_version = 17") }

        val newer = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> {
            awaitMatching(ListRepository(newer, clock).observeLists()) { true }
        }
        databases.close(newer)

        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(
            reasons.any { it.contains("from 17 to 16") && it.contains("migration", ignoreCase = true) },
            "expected Room's missing-migration failure from 17 to 16 but got $reasons",
        )
        AndroidSQLiteDriver().open(databases.context.getDatabasePath(name).absolutePath).use { connection ->
            fun count(sql: String) = connection.prepare(sql).use { statement ->
                statement.step()
                statement.getLong(0)
            }
            assertEquals(taskRows.size.toLong(), count("SELECT COUNT(*) FROM tasks"))
            assertEquals(listRows.size.toLong(), count("SELECT COUNT(*) FROM lists"))
            assertEquals(itemRows.size.toLong(), count("SELECT COUNT(*) FROM list_items"))
            assertEquals(tripRows.size.toLong(), count("SELECT COUNT(*) FROM checklist_trips"))
            assertEquals(tripItemRows.size.toLong(), count("SELECT COUNT(*) FROM checklist_trip_items"))
            assertEquals(17L, count("PRAGMA user_version"), "the newer file keeps its version")
        }
    }

    @Test
    fun theCommittedSchemaFileDescribesVersionSixWithBothTripTablesAndTheNewTables() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .flatMap { dir -> sequenceOf(File(dir, "schemas/app.dayflow.data.DayflowDatabase/6.json"), File(dir, "composeApp/schemas/app.dayflow.data.DayflowDatabase/6.json")) }
            .firstOrNull { it.isFile }
        val json = assertNotNull(file, "6.json must be committed next to the earlier schema files").readText()

        assertTrue("\"version\": 6" in json)
        listOf(
            "checklist_trips", "checklist_trip_items", "task_checklist_items", "series_checklist_items", "content_mode",
            "checked_by_completion", "source_list_id", "source_item_id",
        ).forEach { assertTrue("\"$it\"" in json || "`$it`" in json, "6.json mentions $it") }
    }

    private suspend fun DayflowDatabase.tripBytes(): List<List<String?>> =
        rawRows("SELECT id, hex(list_id), hex(phase), started_at, updated_at, typeof(started_at) FROM checklist_trips ORDER BY id") +
            rawRows(
                "SELECT id, hex(trip_id), hex(source_item_id), hex(title), position, skipped, bought_at, typeof(bought_at) " +
                    "FROM checklist_trip_items ORDER BY id",
            )
}
