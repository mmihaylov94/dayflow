package app.dayflow.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanged
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.PlannedDayFilter
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.searchKey
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
 * Upgrade to schema v13 (V2 section 4, goals): a new `goals` table, a nullable `tasks.goal_id` with its index and a
 * nullable `editor_draft.goal_id`. Room's generated 12 to 13 auto-migration (no spec, no data step) creates the table,
 * adds `editor_draft.goal_id` with `ALTER TABLE ... ADD COLUMN` and, because `tasks` also gains an index, rebuilds
 * `tasks` by copying every column, so every column of every row is compared below. A populated
 * version 12 file is built from the committed `12.json`, which is the schema published on main (identity hash
 * [V12_IDENTITY_HASH]), and Room validates the upgraded file against `13.json` on open. The 11, 1 and fresh-install
 * paths and the newer-file (stamp 18) refusal are covered too. Method names stay short: Robolectric's temporary
 * database paths hit the Windows path limit.
 */
@RunWith(RobolectricTestRunner::class)
class TaskMigrationV13Test {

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

    /** Each version 12 table's columns as `12.json` declares them. */
    private val v12Columns: Map<String, List<String>> by lazy {
        val entities = schema(12).getJSONArray("entities")
        (0 until entities.length()).associate { i ->
            val entity = entities.getJSONObject(i)
            val fields = entity.getJSONArray("fields")
            entity.getString("tableName") to (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
        }
    }

    private fun v12Select(table: String) =
        "SELECT ${v12Columns.getValue(table).joinToString { "`$it`" }} FROM `$table` ORDER BY rowid"

    // The populated version 12 file.

    private val created = 1795000000000L
    private val series = id(100)
    private val garden = "77777777-0000-4000-8000-000000000001"

    private fun q(value: String?) = if (value == null) "NULL" else "'" + value.replace("'", "''") + "'"

    private fun category(id: String, name: String, icon: String, position: Int, updated: Long = created) =
        "INSERT INTO categories (id, name, name_key, icon, position, created_at, updated_at) VALUES (${q(id)}, ${q(name)}, " +
            "${q(searchKey(name))}, ${q(icon)}, $position, $created, $updated)"

    /** A version 12 task row; its search keys are written beside the title and notes, as version 12 does. */
    private fun task(
        n: Int,
        title: String,
        week: String?,
        due: String? = null,
        notes: String? = null,
        category: String = "work_tasks",
        seriesId: String? = null,
        occurrence: String? = null,
        reminder: String? = null,
        completed: Long? = null,
        reopened: Long? = null,
        mode: String = "notes",
        priority: String = "medium",
        plannedTime: String? = null,
    ) = "INSERT INTO tasks (id, title, title_key, category_id, notes, notes_key, week_start, created_at, updated_at, " +
        "completed_at, due_date, series_id, occurrence_date, reminder_at, reopened_at, content_mode, priority, planned_time) " +
        "VALUES ('${id(n)}', ${q(title)}, ${q(searchKey(title))}, ${q(category)}, ${q(notes)}, ${q(notes?.let(::searchKey))}, " +
        "${q(week)}, ${created + n}, ${created + n}, ${completed ?: "NULL"}, ${q(due)}, ${q(seriesId)}, ${q(occurrence)}, " +
        "${q(reminder)}, ${reopened ?: "NULL"}, '$mode', '$priority', ${q(plannedTime)})"

    private fun checklistItem(n: Int, task: Int, title: String, position: Int, checkedAt: Long?) =
        "INSERT INTO task_checklist_items (id, task_id, title, title_key, position, checked_at, checked_by_completion, " +
            "source_list_id, source_item_id, created_at, updated_at) VALUES ('${item(n)}', '${id(task)}', ${q(title)}, " +
            "${q(searchKey(title))}, $position, ${checkedAt ?: "NULL"}, 0, NULL, NULL, $created, $created)"

    private val v12Rows: List<String> = buildList {
        // The catalog as a user left it: personal_development deleted, Fitness renamed, a custom category, reordered.
        add(category("random", "Random", "auto_awesome", 0))
        add(category("work_tasks", "Work Tasks", "work", 1))
        add(category(garden, "Градина ПРОЛЕТ", "label", 2, updated = created + 10))
        add(category("fitness", "Спорт", "fitness_center", 3, updated = created + 20))
        add(category("events", "Events", "event", 4))
        add(category("shopping", "Shopping", "shopping_cart", 5))
        add("INSERT INTO collapsed_categories (category_id) VALUES ('events')")
        add("INSERT INTO app_preferences (`key`, value) VALUES ('show_completed', 'false')")
        // A High task with Cyrillic title and notes, a planned time and a passed reminder (delivered, still open).
        add(task(1, "РАБОТА Проект", "2026-12-07", "2026-12-10", notes = "Бележки ВАЖНО\nвтори ред", reminder = "2026-12-10T08:00", priority = "high", plannedTime = "08:30"))
        // A completed checklist parent with open subtasks (search keys on the subtasks).
        add(task(2, "Опаковане ЗА Пътуване", "2026-12-07", category = "events", completed = created + 400, mode = "checklist"))
        add(checklistItem(1, 2, "Паспорт", 0, null))
        add(checklistItem(2, 2, "ЗАРЯДНО Устройство", 1, null))
        add(checklistItem(3, 2, "Билети", 2, created + 300))
        // A pending reminder next week, in the custom category.
        add(task(3, "Call The Bank", "2026-12-14", category = garden, reminder = "2026-12-15T10:00", priority = "low"))
        // A reminder that fired and the task was reopened afterwards; a completed task's reminder.
        add(task(4, "Йога", "2026-12-07", category = "fitness", reminder = "2026-12-09T07:00", reopened = created + 700))
        add(task(5, "It's 100% _done_ \\ ok", null, notes = "Special %_' chars", category = "shopping", reminder = "2026-12-08T09:00", completed = created + 300))
        // Choose days (Mon, Wed, Fri) ending after 6 occurrences (7 to 18 Dec): two done, one open with a passed reminder.
        add(
            "INSERT INTO task_series (id, chain_id, title, category_id, notes, repeat_rule, anchor_date, start_date, until_date, " +
                "generated_through, created_at, updated_at, reminder_offset_days, reminder_time, content_mode, weekdays, " +
                "due_offset_days, priority, planned_time, end_count) VALUES ('$series', '$series', 'Тичане', 'fitness', " +
                "'Парк', 'weekdays', '2026-12-07', '2026-12-07', '2026-12-18', '2026-12-13', $created, $created, 0, '09:00', " +
                "'notes', '1,3,5', 0, 'medium', NULL, 6)",
        )
        add(task(20, "Тичане", "2026-12-07", "2026-12-07", notes = "Парк", category = "fitness", seriesId = series, occurrence = "2026-12-07", reminder = "2026-12-07T09:00", completed = created + 500))
        add(task(21, "Тичане", "2026-12-07", "2026-12-09", notes = "Парк", category = "fitness", seriesId = series, occurrence = "2026-12-09", reminder = "2026-12-09T09:00", completed = created + 550))
        add(task(22, "Тичане", "2026-12-07", "2026-12-11", notes = "Парк", category = "fitness", seriesId = series, occurrence = "2026-12-11", reminder = "2026-12-11T09:00"))
        // A list with an item linked to the first task and a plain item.
        add("INSERT INTO lists (id, name, kind, created_at, updated_at) VALUES ('list-1', 'Идеи', 'list', $created, $created)")
        add("INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) VALUES ('list-item-1', 'list-1', 'РАБОТА Проект', 0, NULL, '${id(1)}', $created, $created)")
        add("INSERT INTO list_items (id, list_id, title, position, checked_at, linked_task_id, created_at, updated_at) VALUES ('list-item-2', 'list-1', 'Йога', 1, NULL, NULL, $created, $created)")
        // A Convert-to-task draft with priority, planned time, a weekly repeat ending after 4, its items and removed items.
        add(
            "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
                "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, " +
                "reminder_at, more_expanded, initial_category_id, initial_week_start, updated_at, checklist_pending, " +
                "priority, planned_time, repeat_end, repeat_until, repeat_count, convert_item_id, convert_task_id) " +
                "VALUES (1, NULL, '${id(90)}', 'week', NULL, NULL, 'week', '2026-12-07', 'Купи ХЛЯБ', '$garden', " +
                "'Бележка ЧЕРНОВА', 'notes', '2026-12-07', '2026-12-10', 'weekly', NULL, '2026-12-10T09:00', 1, '$garden', " +
                "'2026-12-07', 1795000000900, 0, 'high', '07:30', 'count', NULL, 4, '${item(3)}', '${id(2)}')",
        )
        add("INSERT INTO editor_draft_items (item_id, position, title, source_list_id, source_item_id) VALUES ('${item(5)}', 0, 'Чернова ЕЛЕМЕНТ', NULL, NULL)")
        add("INSERT INTO editor_draft_removed_items (item_id, stack_position, original_index, title, source_list_id, source_item_id) VALUES ('${item(6)}', 0, 1, 'Махнат', NULL, NULL)")
    }

    /** A populated version 12 file, its every version 12 row as stored, and the file opened at version 13. */
    private suspend fun upgraded(): Triple<String, Map<String, List<List<String?>>>, DayflowDatabase> {
        val name = databases.newName()
        createDatabase(name, version = 12, rows = v12Rows)
        val before = withFile(name) { connection -> v12Columns.keys.associateWith { connection.rows(v12Select(it)) } }
        return Triple(name, before, databases.open(name))
    }

    @Test
    fun v12RowsKept() = runTest {
        val (name, before, database) = upgraded()

        v12Columns.keys.forEach { table ->
            assertEquals(before.getValue(table), database.rawRows(v12Select(table).withVisiblePosition(table)), "every version 12 column of $table")
        }
        assertEquals(8, before.getValue("tasks").size, "the fixture is populated")
        assertEquals(6, before.getValue("categories").size)
        assertEquals(1, before.getValue("collapsed_categories").size)
        assertEquals(1, before.getValue("app_preferences").size)
        assertEquals(1, before.getValue("task_series").size)
        assertEquals(3, before.getValue("task_checklist_items").size)
        assertEquals(2, before.getValue("list_items").size)
        assertEquals(1, before.getValue("editor_draft").size)
        assertEquals(1, before.getValue("editor_draft_items").size)
        assertEquals(1, before.getValue("editor_draft_removed_items").size)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
        assertEquals(17L, LATEST_SCHEMA_VERSION)
    }

    @Test
    fun noGoalAfterV12() = runTest {
        val (_, _, database) = upgraded()

        assertEquals(List(8) { listOf<String?>(null) }, database.rawRows("SELECT goal_id FROM tasks"))
        assertEquals(listOf(listOf<String?>(null)), database.rawRows("SELECT goal_id FROM editor_draft"))
        assertEquals(0, database.count("goals"), "the new goals table starts empty")
        suspend fun column(table: String) =
            database.rawRows("SELECT type, \"notnull\", dflt_value FROM pragma_table_info('$table') WHERE name = 'goal_id'")
                .single().map { value -> value.takeUnless { it == "NULL" } }
        // Room's auto-migration adds a nullable column as `DEFAULT NULL`; that is the same as no default.
        assertEquals(listOf<String?>("TEXT", "0", null), column("tasks"))
        assertEquals(listOf<String?>("TEXT", "0", null), column("editor_draft"))
        assertEquals(
            listOf(listOf<String?>("index_tasks_goal_id")),
            database.rawRows("SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_tasks_goal_id'"),
        )
    }

    @Test
    fun v12CatalogNotReseeded() = runTest {
        val (name, _, first) = upgraded()

        assertEquals(
            listOf("random", "work_tasks", garden, "fitness", "events", "shopping"),
            CategoryRepository(first, clock).observeCategories().first().map { it.id.value },
        )
        assertEquals("Спорт", CategoryRepository(first, clock).getCategory(CategoryId("fitness"))?.name)
        assertNull(CategoryRepository(first, clock).getCategory(CategoryId("personal_development")), "a deleted default stays deleted")
        assertFalse(RoomPlannerPreferences(first).observeShowCompleted().first(), "Show completed stays off")
        assertEquals(setOf(CategoryId("events")), RoomPlannerPreferences(first).observeCollapsedCategories().first())
        databases.close(first)

        val reopened = databases.open(name)

        assertEquals(6, reopened.count("categories"), "an ordinary start never seeds again")
        assertFalse(reopened.rawRows("SELECT id FROM categories").any { it.single() == "personal_development" })
        assertEquals(listOf(listOf<String?>("show_completed", "false")), reopened.rawRows("SELECT `key`, value FROM app_preferences"))
    }

    @Test
    fun v12TasksReadAsBefore() = runTest {
        val (_, before, database) = upgraded()
        val repository = TaskRepository(database, clock)

        val brief = assertNotNull(repository.getTask(TaskId(id(1))))
        assertEquals(TaskPriority.HIGH, brief.priority)
        assertNull(brief.goalId)
        assertEquals(CategoryId(garden), assertNotNull(repository.getTask(TaskId(id(3)))).categoryId)
        val open = assertNotNull(repository.getTask(TaskId(id(22))))
        assertEquals(RepeatEnd.AfterCount(4), open.occurrence?.end, "11, 14, 16 and 18 Dec are left of the 6")
        assertNull(open.goalId)
        // The reminder candidates are the version 12 ones: unfinished rows with a reminder, sent or pending.
        val columns = v12Columns.getValue("tasks")
        val expected = before.getValue("tasks")
            .filter { it[columns.indexOf("completed_at")] == null && it[columns.indexOf("reminder_at")] != null }
            .map { it[columns.indexOf("id")] to it[columns.indexOf("reminder_at")] }
            .sortedWith(compareBy({ it.second }, { it.first }))
        val candidates = repository.reminderCandidates()
        assertEquals(expected, candidates.map { it.id.value to it.reminderAt?.let { at -> "${at.date}T${at.time}" } })
        assertEquals(4, candidates.size)
        // The keys still find old tasks, subtasks and Cyrillic text.
        fun query(text: String) = TaskSearchQuery(text, emptySet(), emptySet(), CompletionFilter.ALL, SchedulingFilter.All, PlannedDayFilter.ANY)
        suspend fun titles(text: String) = repository.observeSearch(query(text)).first().tasks.map { it.title }.toSet()
        assertEquals(setOf("РАБОТА Проект"), titles("важно"))
        assertEquals(setOf("Опаковане ЗА Пътуване"), titles("зарядно"))
    }

    @Test
    fun v12DraftLoads() = runTest {
        val (_, _, database) = upgraded()

        val loaded = assertNotNull(RoomEditorDraftStore(database).load())

        assertEquals("Купи ХЛЯБ" to "Бележка ЧЕРНОВА", loaded.title to loaded.notes)
        assertEquals(CategoryId(garden), loaded.category)
        assertEquals(TaskPriority.HIGH, loaded.priority)
        assertEquals(RepeatRule.WEEKLY, loaded.repeatRule)
        assertEquals(RepeatEndKind.COUNT to 4L, loaded.repeatEndKind to loaded.repeatCount)
        assertEquals(item(3) to id(2), loaded.conversion?.itemId?.value to loaded.conversion?.parentTaskId?.value)
        assertEquals(listOf("Чернова ЕЛЕМЕНТ"), loaded.items.map { it.title })
        assertEquals(listOf("Махнат"), loaded.removedItems.map { it.item.title })
        assertNull(loaded.goalId)
    }

    @Test
    fun goalsOnUpgradedFile() = runTest {
        val (name, _, first) = upgraded()
        val goals = GoalRepository(first, clock)
        val goal = GoalId("goal-1")
        goals.createGoal(GoalDraft("Бягане", GoalKind.LINKED_TASKS, "3"), goal)
        assertIs<GoalLinkChanged>(goals.linkTask(goal, TaskId(id(20))))
        assertIs<GoalLinkChanged>(goals.linkTask(goal, TaskId(id(21))))
        databases.close(first)

        val reopened = databases.open(name)

        val summary = GoalRepository(reopened, clock).observeGoals().first().single()
        assertEquals(2 to 2, summary.linkedCount to summary.completedCount)
        assertNull(TaskRepository(reopened, clock).getTask(TaskId(id(22)))?.goalId, "the other occurrence is not linked")
    }

    @Test
    fun v11ReachesV13() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 11,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at, due_date, " +
                    "series_id, occurrence_date, reminder_at, reopened_at, content_mode, priority, planned_time) VALUES " +
                    "('${id(1)}', 'СТАР Файл', 'fitness', 'СТАРИ бележки', '2026-12-07', $created, $created, NULL, " +
                    "'2026-12-09', NULL, NULL, '2026-12-09T08:00', NULL, 'notes', 'high', '08:00')",
                "INSERT INTO editor_draft (id, target_task_id, new_task_id, editor_return, detail_return, list_id, tab, " +
                    "viewed_week, title, category_id, notes, content_mode, week_start, due_date, repeat_rule, weekdays, " +
                    "reminder_at, more_expanded, initial_category_id, initial_week_start, updated_at, checklist_pending, " +
                    "priority, planned_time, repeat_end, repeat_until, repeat_count, convert_item_id, convert_task_id) " +
                    "VALUES (1, '${id(1)}', NULL, 'week', NULL, NULL, 'week', '2026-12-07', 'Чернова', 'fitness', '', " +
                    "'notes', '2026-12-07', NULL, NULL, NULL, NULL, 0, 'fitness', '2026-12-07', 1795000000900, 0, NULL, " +
                    "NULL, NULL, NULL, NULL, NULL, NULL)",
            ),
        )

        val database = databases.open(name)

        assertEquals(listOf("стар файл", "стари бележки", null), database.rawRows("SELECT title_key, notes_key, goal_id FROM tasks").single())
        assertEquals(6, database.count("categories"), "the 11 to 12 step seeds the defaults once")
        assertEquals(0, database.count("goals"))
        assertNull(assertNotNull(RoomEditorDraftStore(database).load()).goalId)
        assertEquals("СТАР Файл", assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1)))).title)
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun v1ReachesV13() = runTest {
        val name = databases.newName()
        createDatabase(
            name,
            version = 1,
            rows = listOf(
                "INSERT INTO tasks (id, title, category_id, notes, week_start, created_at, updated_at, completed_at) " +
                    "VALUES ('${id(1)}', 'Първа ЗАДАЧА', 'work_tasks', 'Kept', '2026-12-07', $created, $created, NULL)",
            ),
        )

        val database = databases.open(name)

        val task = assertNotNull(TaskRepository(database, clock).getTask(TaskId(id(1))))
        assertEquals(listOf("Първа ЗАДАЧА", "Kept"), listOf(task.title, task.notes))
        assertNull(task.goalId)
        assertEquals(6, database.count("categories"))
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun freshV13Seeds() = runTest {
        val name = databases.newName()
        val database = databases.open(name)

        assertEquals(6, CategoryRepository(database, clock).observeCategories().first().size)
        assertEquals(0, database.count("goals"))
        databases.close(database)
        assertEquals(LATEST_SCHEMA_VERSION, userVersion(name))
    }

    @Test
    fun newerFileRefused() = runTest {
        val name = databases.newName()
        createDatabase(name, version = 12, rows = v12Rows)
        val migrated = databases.open(name)
        assertEquals(0, migrated.count("goals"), "the upgrade ran before the stamp is raised")
        databases.close(migrated)
        withFile(name) { it.execSQL("PRAGMA user_version = 18") }
        assertEquals(18L, userVersion(name))

        val newer = databases.open(name)
        val failure = assertFailsWith<IllegalStateException> {
            awaitMatching(TaskRepository(newer, clock).observeInbox()) { true }
        }
        databases.close(newer)

        val reasons = generateSequence<Throwable>(failure) { it.cause }.mapNotNull { it.message }.toList()
        assertTrue(
            reasons.any { it.contains("from 18 to 17") && it.contains("migration", ignoreCase = true) },
            "expected Room's missing-migration failure from 18 to 17 but got $reasons",
        )
        assertEquals(18L, userVersion(name), "the stamp is untouched")
        withFile(name) { connection ->
            assertEquals("8", connection.rows("SELECT COUNT(*) FROM tasks").single().single())
            assertEquals("6", connection.rows("SELECT COUNT(*) FROM categories").single().single())
        }
    }

    @Test
    fun schemaFiles() {
        val v13 = schemaFile(13).readText()
        assertTrue("\"version\": 13" in v13)
        assertTrue("\"tableName\": \"goals\"" in v13)
        assertTrue("`planned_time` TEXT, `goal_id` TEXT, PRIMARY KEY(`id`)" in v13)
        assertTrue("`convert_task_id` TEXT, `goal_id` TEXT, PRIMARY KEY(`id`)" in v13)
        assertTrue("index_tasks_goal_id" in v13 && "index_tasks_category_id" in v13)

        val v12 = schemaFile(12).readText()
        assertTrue("\"identityHash\": \"$V12_IDENTITY_HASH\"" in v12, "12.json is the schema published on main")
        assertFalse("goal_id" in v12)
        assertFalse("\"goals\"" in v12)
    }

    private companion object {
        /** `12.json`'s identity hash as published on main (43592b4, V2 section 3). */
        const val V12_IDENTITY_HASH = "9013859c3b2ff90ea456e09d394eaf69"
    }
}
