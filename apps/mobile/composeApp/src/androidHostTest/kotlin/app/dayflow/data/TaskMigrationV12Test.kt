package app.dayflow.data

import app.dayflow.testing.deleteCategoryAsShown
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.searchKey
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Upgrade to schema v12 (V2 section 3): the `categories`, `collapsed_categories` and `app_preferences` tables, the three
 * search-key columns and the category index, then [Migration11To12Spec] seeds the six default categories and backfills
 * every key in Kotlin. A version 11 file is built from the committed, unchanged `11.json`, and Room validates the upgraded
 * file against the latest schema on open (13 since V2 section 4, through the additive 12 to 13 step that
 * [TaskMigrationV13Test] covers). The 1, 6 and 10 to latest paths chain the earlier migrations.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV12Test {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-13T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private fun item(n: Int) = "66666666-0000-4000-8000-" + n.toString().padStart(12, '0')

    private fun schemaFile(version: Int): File {
        val relative = "schemas/app.dayflow.data.DayflowDatabase/$version.json"
        return assertNotNull(
            generateSequence(File("").absoluteFile) { it.parentFile }
                .flatMap { dir -> sequenceOf(File(dir, relative), File(dir, "composeApp/$relative")) }
                .firstOrNull { it.isFile },
            "$relative must be committed",
        )
    }

    private fun schema(version: Int): JSONObject = JSONObject(schemaFile(version).readText()).getJSONObject("database")

    /** Creates a file as Room created it from `[version].json`, runs [rows] and sets user_version to [version]. */
    private fun createDatabase(name: String, version: Int, rows: List<String>) {
        val database = schema(version)
        assertEquals(version, database.getInt("version"))
        databases.track(name)
        withFile(name) { connection ->
            val entities = database.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                connection.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    connection.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = database.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) connection.execSQL(setup.getString(i))
            rows.forEach(connection::execSQL)
            connection.execSQL("PRAGMA user_version = $version")
        }
    }

    private fun <T> withFile(name: String, block: (SQLiteConnection) -> T): T {
        val path = databases.context.getDatabasePath(name).apply { parentFile?.mkdirs() }.absolutePath
        return AndroidSQLiteDriver().open(path).use(block)
    }

    private fun SQLiteConnection.rows(sql: String): List<List<String?>> = prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add((0 until statement.getColumnCount()).map { if (statement.isNull(it)) null else statement.getText(it) })
            }
        }
    }

    private fun userVersion(name: String): Long = withFile(name) { it.rows("PRAGMA user_version").single().single()!!.toLong() }

    /** Each version 11 table's columns as `11.json` declares them. */
    private val v11Columns: Map<String, List<String>> by lazy {
        val entities = schema(11).getJSONArray("entities")
        (0 until entities.length()).associate { i ->
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            entity.getString("tableName") to (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
        }
    }

    private fun v11Select(table: String) =
        "SELECT ${v11Columns.getValue(table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid"

    // The populated version 11 file.

    private val created = 1795000000000L
    private val dailySeries = id(100)

    private fun q(value: String?) = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

    private fun task(
        n: Int,
        title: String,
        week: String?,
        due: String?,
        notes: String? = null,
        category: String = "random",
        series: String? = null,
        occurrence: String? = null,
        reminder: String? = null,
        completed: Long? = null,
        mode: String = "notes",
        priority: String = "medium",
        plannedTime: String? = null,
    ) = "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
        "series_id, occurrence_date, reminder_at, reopened_at, content_mode, priority, planned_time) VALUES ('${id(n)}', " +
        "${q(title)}, ${q(category)}, ${q(notes)}, ${q(week)}, ${created + n}, ${created + n}, ${completed ?: "NULL"}, " +
        "${q(due)}, ${q(series)}, ${q(occurrence)}, ${q(reminder)}, NULL, '$mode', '$priority', ${q(plannedTime)})"

    private fun checklistItem(n: Int, task: Int, title: String, position: Int, checkedAt: Long?, byCompletion: Boolean = false) =
        "INSERT INTO task_checklist_items (id, task_id, title, position, checked_at, checked_by_completion, " +
            "source_list_id, source_item_id, created_at, updated_at) VALUES ('${item(n)}', '${id(task)}', ${q(title)}, " +
            "$position, ${checkedAt ?: "NULL"}, ${if (byCompletion) 1 else 0}, NULL, NULL, $created, $created)"

    private val draftColumns = "id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, viewed_week, " +
        "title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, reminder_at, more_expanded, " +
        "initial_category_id, initial_week_start, updated_at, checklist_pending, priority, planned_time, repeat_end, " +
        "repeat_until, repeat_count, convert_item_id, convert_task_id"

    /** An editor draft of a new task in the `fitness` category; [conversion] makes it a "Convert to task" draft. */
    private fun draft(conversion: Boolean, clone: Boolean = false) =
        "INSERT INTO editor_draft ($draftColumns) VALUES (1, ${if (clone) "NULL" else "NULL"}, '${id(90)}', 'week', NULL, NULL, " +
            "'week', '2026-12-07', ${q(if (clone) "Копие на РАБОТА Проект" else "Купи ХЛЯБ")}, 'fitness', ${q("Бележка ЧЕРНОВА")}, " +
            "'notes', '2026-12-07', '2026-12-10', ${if (clone) "'weekly'" else "NULL"}, NULL, '2026-12-10T09:00', 1, 'fitness', " +
            "'2026-12-07', 1795000000900, 0, 'high', '07:30', ${if (clone) "'count'" else "NULL"}, NULL, ${if (clone) "4" else "NULL"}, " +
            "${if (conversion) "'${item(3)}', '${id(2)}'" else "NULL, NULL"})"

    private fun v11Rows(draft: String = draft(conversion = true)): List<String> = buildList {
        // A weekly High task with Cyrillic title and notes, a planned time and a reminder.
        add(task(1, "РАБОТА Проект", "2026-12-07", "2026-12-10", notes = "Бележки ВАЖНО\nвтори ред", category = "work_tasks", reminder = "2026-12-10T08:00", priority = "high", plannedTime = "08:30"))
        // A completed checklist parent with two open subtasks (completed by the user, subtasks kept open).
        add(task(2, "Опаковане ЗА Пътуване", "2026-12-07", null, completed = created + 400, mode = "checklist", category = "events"))
        add(checklistItem(1, 2, "Паспорт", 0, null))
        add(checklistItem(2, 2, "ЗАРЯДНО Устройство", 1, null))
        add(checklistItem(3, 2, "Билети", 2, created + 300))
        // Backlog tasks: mixed-case ASCII title with no notes, and an empty-notes-free task with an apostrophe.
        add(task(3, "Call The Bank", null, null, category = "shopping"))
        add(task(4, "It's 100% _done_ \\ ok", null, null, notes = "Special %_' chars", category = "fitness"))
        // A Daily series with a reminder template; 9, 12 and 13 Dec were deleted.
        add(
            "INSERT INTO task_series (id, chain_id, title, category_id, notes, repeat_rule, anchor_date, start_date, until_date, " +
                "generated_through, created_at, updated_at, reminder_offset_days, reminder_time, content_mode, weekdays, " +
                "due_offset_days, priority, planned_time, end_count) VALUES ('$dailySeries', '$dailySeries', 'Витамини', " +
                "'fitness', 'Всеки ДЕН', 'daily', '2026-12-07', '2026-12-07', NULL, '2026-12-13', $created, $created, 0, '09:00', " +
                "'notes', NULL, 0, 'high', '07:30', NULL)",
        )
        add(
            "INSERT INTO series_checklist_items (id, series_id, title, position, source_list_id, source_item_id, created_at, " +
                "updated_at) VALUES ('${item(20)}', '$dailySeries', 'Шаблон ЕЛЕМЕНТ', 0, NULL, NULL, $created, $created)",
        )
        add(task(10, "Витамини", "2026-12-07", "2026-12-07", notes = "Всеки ДЕН", category = "fitness", series = dailySeries, occurrence = "2026-12-07", reminder = "2026-12-07T09:00", completed = created + 500))
        add(task(11, "Витамини", "2026-12-07", "2026-12-08", notes = "Всеки ДЕН", category = "fitness", series = dailySeries, occurrence = "2026-12-08", reminder = "2026-12-08T09:00"))
        add(task(12, "Витамини", "2026-12-07", "2026-12-10", notes = "Всеки ДЕН", category = "fitness", series = dailySeries, occurrence = "2026-12-10", reminder = "2026-12-10T09:00"))
        add(task(13, "Витамини", "2026-12-07", "2026-12-11", notes = "Всеки ДЕН", category = "fitness", series = dailySeries, occurrence = "2026-12-11", reminder = "2026-12-11T09:00"))
        add(checklistItem(10, 13, "Шаблон ЕЛЕМЕНТ", 0, null))
        // A list with an item linked to the weekly task, and a plain item.
        add("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('list-1', 'Идеи', 'list', $created, $created)")
        add("INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) VALUES ('list-item-1', 'list-1', 'РАБОТА Проект', 0, NULL, '${id(1)}', $created, $created)")
        add("INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) VALUES ('list-item-2', 'list-1', 'Йога', 1, NULL, NULL, $created, $created)")
        add(draft)
        add("INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES ('${item(5)}', 0, 'Чернова ЕЛЕМЕНТ', NULL, NULL)")
        add("INSERT INTO editor_draft_removed_items (item_id, stack_position, original_index, title, source_list_id, source_item_id) VALUES ('${item(6)}', 0, 1, 'Махнат', NULL, NULL)")
    }

    private suspend fun upgraded(rows: List<String> = v11Rows()): Triple<String, Map<String, List<List<String?>>>, DayflowDatabase> {
        val name = databases.newName()
        createDatabase(name, version = 11, rows = rows)
        val before = withFile(name) { connection -> v11Columns.keys.associateWith { connection.rows(v11Select(it)) } }
        return Triple(name, before, databases.open(name))
    }

    @Test
    fun everyVersionElevenRowKeepsEveryColumn() = runTest {
        val (name, before, database) = upgraded()

        v11Columns.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(v11Select(table).withVisiblePosition(table)), "every version 11 column of $table")
        }
        assertEquals(8, before.getValue("tasks").size, "the fixture is populated")
        assertEquals(1, before.getValue("task_series").size)
        assertEquals(1, before.getValue("editor_draft").size)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun theSixDefaultCategoriesAreSeededInV1Order() = runTest {
        val (_, _, database) = upgraded()

        assertEquals(
            listOf(
                listOf<String?>("work_tasks", "Work Tasks", "work tasks", "work", "0"),
                listOf<String?>("personal_development", "Personal Development", "personal development", "eco", "1"),
                listOf<String?>("fitness", "Fitness", "fitness", "fitness_center", "2"),
                listOf<String?>("events", "Events", "events", "event", "3"),
                listOf<String?>("shopping", "Shopping", "shopping", "shopping_cart", "4"),
                listOf<String?>("random", "Random", "random", "auto_awesome", "5"),
            ),
            database.rawRows("SELECT id, name, name_key, icon, ${positionSql("categories")} FROM categories ORDER BY position"),
        )
        assertEquals(TestCategories.all, CategoryRepository(database, clock).observeCategories().first())
        assertEquals(0, database.count("collapsed_categories"))
        assertEquals(0, database.count("app_preferences"))
    }

    @Test
    fun everyTaskAndSubtaskKeyIsBackfilledAsUnicodeLowercase() = runTest {
        val (_, _, database) = upgraded()

        val tasks = database.rawRows("SELECT id, title, title_key, notes, notes_key FROM tasks")
        assertEquals(8, tasks.size)
        tasks.forEach { (id, title, titleKey, notes, notesKey) ->
            assertEquals(searchKey(title!!), titleKey, "title_key of $id")
            assertEquals(notes?.let(::searchKey), notesKey, "notes_key of $id")
        }
        val items = database.rawRows("SELECT id, title, title_key FROM task_checklist_items")
        assertEquals(4, items.size)
        items.forEach { (id, title, titleKey) -> assertEquals(searchKey(title!!), titleKey, "title_key of item $id") }
        assertEquals("работа проект", database.rawRows("SELECT title_key FROM tasks WHERE id = '${id(1)}'").single().single(), "Cyrillic is folded")
        assertEquals("бележки важно\nвтори ред", database.rawRows("SELECT notes_key FROM tasks WHERE id = '${id(1)}'").single().single())
        assertNull(database.rawRows("SELECT notes_key FROM tasks WHERE id = '${id(3)}'").single().single(), "no notes, no key")
        assertEquals("it's 100% _done_ \\ ok", database.rawRows("SELECT title_key FROM tasks WHERE id = '${id(4)}'").single().single())
    }

    @Test
    fun theBackfilledKeysMakeEveryOldTaskSearchable() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)
        fun query(text: String) = TaskSearchQuery(text, emptySet(), emptySet(), CompletionFilter.ALL, SchedulingFilter.All, PlannedDayFilter.ANY)
        suspend fun titles(text: String) = repository.observeSearch(query(text)).first().tasks.map { it.title }.toSet()

        assertEquals(setOf("РАБОТА Проект"), titles("работа проект"))
        assertEquals(setOf("РАБОТА Проект"), titles("ВАЖНО"))
        assertEquals(setOf("Опаковане ЗА Пътуване"), titles("зарядно"), "a subtask title")
        assertEquals(setOf("Call The Bank"), titles("the bank"))
        assertEquals(setOf("It's 100% _done_ \\ ok"), titles("_done_"))
        assertEquals(setOf("Витамини"), titles("витамини"))
        assertEquals(8, repository.observeSearch(query("")).first().tasks.size)
    }

    @Test
    fun aCompletedParentWithOpenSubtasksReadsAsBefore() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)

        val parent = assertNotNull(repository.getTask(TaskId(id(2))))
        val items = assertNotNull(repository.observeTaskChecklist(parent.id).first()).items

        assertEquals(Instant.fromEpochMilliseconds(created + 400), parent.completedAt)
        assertEquals(listOf(false, false, true), items.map { it.isChecked })
        assertEquals(listOf("Паспорт", "ЗАРЯДНО Устройство", "Билети"), items.map { it.title })
        assertEquals(CategoryId("events"), parent.categoryId)
    }

    @Test
    fun theSeriesKeepsItsTemplateAndAGenerationNeverBringsBackADeletedSlot() = runTest {
        val (_, _, database) = upgraded()
        val repository = TaskRepository(database, clock)

        repository.prepareOccurrences(date("2026-12-12"), date("2026-12-16"))
        repository.prepareOccurrences(date("2026-12-12"), date("2026-12-16"))

        assertEquals(
            listOf("2026-12-07", "2026-12-08", "2026-12-10", "2026-12-11", "2026-12-14", "2026-12-15", "2026-12-16"),
            database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$dailySeries' ORDER BY occurrence_date").map { it.single() },
        )
        assertEquals(
            listOf("0", "09:00", "high"),
            database.rawRows("SELECT reminder_offset_days, reminder_time, priority FROM task_series").single(),
        )
        val generated = database.rawRows("SELECT title_key, notes_key, category_id FROM tasks WHERE occurrence_date >= '2026-12-14'")
        assertEquals(3, generated.size)
        generated.forEach { assertEquals(listOf<String?>("витамини", "всеки ден", "fitness"), it) }
        assertEquals(
            listOf("шаблон елемент"),
            database.rawRows("SELECT DISTINCT title_key FROM task_checklist_items WHERE task_id IN (SELECT id FROM tasks WHERE occurrence_date >= '2026-12-14')").map { it.single() },
        )
    }

    @Test
    fun theLinkedListItemAndItsTaskAreUntouched() = runTest {
        val (_, _, database) = upgraded()

        assertEquals(
            listOf(listOf<String?>("list-item-1", id(1)), listOf<String?>("list-item-2", null)),
            database.rawRows("SELECT id, linked_task_id FROM list_items ORDER BY id"),
        )
        assertEquals("РАБОТА Проект", database.rawRows("SELECT title FROM tasks WHERE id = '${id(1)}'").single().single())
    }

    @Test
    fun theReminderCandidatesAreTheVersionElevenOnes() = runTest {
        val (_, before, database) = upgraded()
        val columns = v11Columns.getValue("tasks")
        val expected = before.getValue("tasks")
            .filter { it[columns.indexOf("completed_at")] == null && it[columns.indexOf("reminder_at")] != null }
            .map { it[columns.indexOf("id")] to it[columns.indexOf("reminder_at")] }
            .sortedWith(compareBy({ it.second }, { it.first }))

        val candidates = TaskRepository(database, clock).reminderCandidates()

        assertEquals(expected, candidates.map { it.id.value to it.reminderAt?.let { at -> "${at.date}T${at.time}" } })
        assertEquals(4, candidates.size)
    }

    @Test
    fun aConversionDraftLoadsWithItsSourceAndItsOldCategoryIdsAndAllItems() = runTest {
        val (_, _, database) = upgraded()

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())

        assertEquals(CategoryId("fitness"), loaded.category)
        assertEquals(CategoryId("fitness"), loaded.initialCategory)
        assertEquals("Купи ХЛЯБ" to "Бележка ЧЕРНОВА", loaded.title to loaded.notes)
        assertEquals(item(3) to id(2), loaded.conversion?.itemId?.value to loaded.conversion?.parentTaskId?.value)
        assertEquals(listOf("Чернова ЕЛЕМЕНТ"), loaded.items.map { it.title })
        assertEquals(listOf("Махнат"), loaded.removedItems.map { it.item.title })
        assertEquals(TaskPriority.HIGH, loaded.priority)
        assertEquals(Instant.fromEpochMilliseconds(1795000000900), loaded.updatedAt)
    }

    @Test
    fun aCloneDraftLoadsWithItsRulesAndAllItems() = runTest {
        val (_, before, database) = upgraded(v11Rows(draft(conversion = false, clone = true)))

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())

        assertNull(loaded.conversion)
        assertEquals(id(90), loaded.newTaskId?.value)
        assertEquals("Копие на РАБОТА Проект", loaded.title)
        assertEquals(CategoryId("fitness"), loaded.category)
        assertEquals(4L, loaded.repeatCount)
        assertEquals(before.getValue("editor_draft"), database.rawRows(v11Select("editor_draft")))
    }

    @Test
    fun theNewTablesAndColumnsExistWithTheirDefaults() = runTest {
        val (_, _, database) = upgraded()

        val tasksColumns = database.rawRows("SELECT name, type, \"notnull\", dflt_value FROM pragma_table_info('tasks')")
            .filter { it[0] in listOf("title_key", "notes_key") }.associate { it[0]!! to it.drop(1) }
        assertEquals(mapOf("title_key" to listOf<String?>("TEXT", "1", "''"), "notes_key" to listOf<String?>("TEXT", "0", null)), tasksColumns.mapValues { (_, v) -> v.map { value -> value.takeUnless { it == "NULL" } } })
        assertEquals(
            setOf("categories", "collapsed_categories", "app_preferences"),
            database.rawRows("SELECT name FROM sqlite_master WHERE type = 'table' AND name IN ('categories', 'collapsed_categories', 'app_preferences')").map { it.single()!! }.toSet(),
        )
        val indexes = database.rawRows("SELECT name FROM sqlite_master WHERE type = 'index'").map { it.single()!! }
        assertTrue("index_categories_name_key" in indexes && "index_tasks_category_id" in indexes, "indexes: $indexes")
    }

    @Test
    fun aTaskCanBeWrittenAndASeededDefaultDeletedAfterTheUpgradeAndStaysDeletedOnReopen() = runTest {
        val (name, _, first) = upgraded()
        assertEquals(
            app.dayflow.task.DeleteCategoryResult.CategoryDeleted(app.dayflow.task.CategoryUsage.NONE, null),
            CategoryRepository(first, clock).deleteCategoryAsShown(CategoryId("personal_development"), null),
        )
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(5, reopened.count("categories"), "an ordinary start never seeds again")
        assertFalse(reopened.rawRows("SELECT id FROM categories").any { it.single() == "personal_development" })
    }

    @Test
    fun aVersionTenFileReachesVersionTwelve() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 10, rows = listOf(task(1, "СТАР Файл", "2026-12-07", "2026-12-09", notes = "СТАРИ бележки")))

        val database = databases.open(name)

        assertEquals(listOf("стар файл", "стари бележки"), database.rawRows("SELECT title_key, notes_key FROM tasks").single())
        assertEquals(6, database.count("categories"))
        assertEquals("СТАР Файл", assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1)))).title)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aVersionSixFileReachesVersionTwelve() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 6,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, " +
                    "due_date, series_id, occurrence_date, reminder_at, reopened_at, content_mode) VALUES ('${id(1)}', " +
                    "'Покупки ХЛЯБ', 'shopping', 'Бележка', '2026-12-07', $created, $created, NULL, '2026-12-09', NULL, NULL, " +
                    "NULL, NULL, 'notes')",
            ),
        )

        val database = databases.open(name)

        assertEquals(listOf("покупки хляб", "бележка"), database.rawRows("SELECT title_key, notes_key FROM tasks").single())
        assertEquals(TestCategories.all, CategoryRepository(database, clock).observeCategories().first())
        assertEquals(CategoryId("shopping"), assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1)))).categoryId)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aVersionOneFileReachesVersionTwelve() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 1,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at) " +
                    "VALUES ('${id(1)}', 'Първа ЗАДАЧА', 'work_tasks', NULL, '2026-12-07', $created, $created, NULL)",
            ),
        )

        val database = databases.open(name)

        assertEquals(listOf("първа задача", null), database.rawRows("SELECT title_key, notes_key FROM tasks").single())
        assertEquals(6, database.count("categories"))
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun aFileFromANewerVersionIsNotWipedAndFailsWithTheDowngradeError() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 11, rows = v11Rows())
        val migrated = databases.open(name)
        assertEquals(6, migrated.count("categories"), "the upgrade ran before the stamp is raised")
        databases.close(migrated)
        withFile(name) { it.execSQL("PRAGMA user_version = 17") }
        assertEquals(17L, userVersion(name))

        val newer = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> {
            awaitMatching(TaskRepository(newer, clock).observeInbox()) { true }
        }
        databases.close(newer)

        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(
            reasons.any { it.contains("from 17 to 16") && it.contains("migration", ignoreCase = true) },
            "expected Room's missing-migration failure from 17 to 16 but got $reasons",
        )
        assertEquals(17L, userVersion(name), "the stamp is untouched")
        withFile(name) { connection ->
            assertEquals("8", connection.rows("SELECT COUNT(*) FROM tasks").single().single())
            assertEquals("6", connection.rows("SELECT COUNT(*) FROM categories").single().single())
        }
    }

    @Test
    fun theCommittedVersionTwelveSchemaHasTheNewTablesAndVersionElevenIsUnchanged() {
        val v12 = schemaFile(12).readText()
        assertTrue("\"version\": 12" in v12)
        assertTrue("`title_key`" in v12 && "`notes_key`" in v12 && "`name_key`" in v12 && "collapsed_categories" in v12 && "app_preferences" in v12)

        val v11 = schemaFile(11).readText()
        assertTrue("\"version\": 11" in v11)
        assertFalse("title_key" in v11)
        assertFalse("categories" in v11)
    }
}
