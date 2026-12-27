package app.dayflow.data

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The definition list against the contract and the entities (AC-SY24), and the statements the app may run: none on a
 * synchronized table with a conflict clause (AC-SY23), and nothing newer than SQLite 3.18, which API 26 ships and the
 * newer host SQLite would not notice.
 */
@RunWith(RobolectricTestRunner::class)
class SyncStatementsTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun theDefinitionListEqualsTheContract() {
        fun unitSet(units: List<List<String>>) = units.map { it.toSet() }.toSet()
        assertEquals(CATALOG_TABLES.map { it.name }.toSet(), SyncSchema.tables.map { it.table }.toSet())
        assertEquals(WIRE_NAMES, SyncSchema.tables.associate { it.table to it.entity })
        SyncSchema.tables.forEach { table ->
            val contract = CATALOG_TABLES.single { it.name == table.table }
            assertEquals(unitSet(contract.units), unitSet(table.units.map { it.columns }), table.table)
            assertEquals(contract.createOnly.toSet(), table.createOnly.toSet(), table.table)
            assertEquals(contract.image.toSet(), table.imageColumns.toSet(), table.table)
        }
        assertEquals(mapOf("tasks" to "id", "task_checklist_items" to "task_id"), SyncSchema.tables.mapNotNull { t -> t.untouchedOwner?.let { t.table to it } }.toMap())
    }

    /** A new column fails here until it is captured, sent with a create or named as never captured. */
    @Test
    fun theDefinitionListNamesEveryColumnOnce() = runTest {
        val database = databases.open(databases.newName())
        SyncSchema.tables.forEach { table ->
            val listed = table.units.flatMap { it.columns } + table.createOnly + table.neverCaptured + "id"
            assertEquals(listed.size, listed.toSet().size, "${table.table} lists a column twice")
            assertEquals(database.columns(table.table).map { it.name }.toSet(), listed.toSet(), table.table)
        }
    }

    // The scans read the sources, so a statement counts even when no test runs it.

    private val mainRoots = listOf(File("src/commonMain/kotlin"), File("src/androidMain/kotlin"))
    private val synced = SyncSchema.tables.map { it.table }
    private val entityTables: Map<String, String> by lazy {
        sources().values.flatMap { Regex("@Entity\\(\\s*tableName = \"(\\w+)\"[\\s\\S]*?data class (\\w+)").findAll(it).toList() }
            .associate { it.groupValues[2] to it.groupValues[1] }
    }

    private fun sources(): Map<String, String> = mainRoots.flatMap { root -> root.walk().filter { it.extension == "kt" }.toList() }
        .associate { file ->
            file.name to file.readText().replace("\r\n", "\n")
                .replace(Regex("/\\*[\\s\\S]*?\\*/"), "").replace(Regex("(?m)^\\s*//.*$"), "")
        }

    /** What Room generated from the DAOs and the auto-migrations: the statements as they run. */
    private fun generated(): Map<String, String> = File("build/generated/ksp/android/androidMain/kotlin/app/dayflow/data").walk()
        .filter { it.extension == "kt" }.associate { it.name to it.readText().replace("\r\n", "\n") }

    /** Every string literal of [text], constant pieces of a template included. */
    private fun literals(text: String): List<String> = Regex("\"\"\"([\\s\\S]*?)\"\"\"|\"((?:[^\"\\\\\n]|\\\\.)*)\"").findAll(text)
        .map { it.groupValues[1] + it.groupValues[2] }.toList()

    /** OR ABORT is SQLite's default, which Room writes out for a plain insert; every other clause counts. */
    private val conflictClause = Regex(
        "\\b(?:INSERT|UPDATE)\\s+OR\\s+(?:REPLACE|IGNORE|FAIL|ROLLBACK)\\s+(?:INTO\\s+)?`?(\\S+?)`?(?=[\\s(])|\\bREPLACE\\s+INTO\\s+`?(\\S+?)`?(?=[\\s(])",
        RegexOption.IGNORE_CASE,
    )

    private fun conflictTargets(text: String): List<String> =
        literals(text).flatMap { conflictClause.findAll(it).map { match -> match.groupValues[1] + match.groupValues[2] }.toList() }

    /** Entity classes a DAO inserts with REPLACE or IGNORE, updates that way, or upserts. */
    private fun conflictEntities(text: String): List<String> =
        Regex("@(?:Upsert\\b|(?:Insert|Update)\\([^)]*OnConflictStrategy\\.(?!ABORT|NONE)\\w+[^)]*\\))[\\s\\S]*?fun\\s+\\w+\\(\\s*\\w+:\\s*(?:List<)?(\\w+)")
            .findAll(text).map { it.groupValues[1] }.toList()

    @Test
    fun noStatementOnASynchronizedTableHasAConflictClause() {
        val sources = sources()
        val targets = (sources + generated()).flatMap { (file, text) -> conflictTargets(text).map { file to it } }
        // Only device-local tables, and Room's own identity row. Not even the category seed of the 11 to 12 step is an exception.
        assertEquals(setOf("app_preferences", "collapsed_categories", "editor_draft", "room_master_table"), targets.map { it.second }.toSet() - "\${table}")
        assertEquals(emptyList(), targets.filter { it.second in synced || it.second.startsWith("$") })
        val annotated = sources.values.flatMap(::conflictEntities)
        assertEquals(listOf("EditorDraftEntity"), annotated)
        assertEquals(emptyList(), annotated.map { entityTables.getValue(it) }.filter { it in synced })
        assertTrue(entityTables.values.containsAll(synced), "the entity scan found every table")
        SyncSchema.triggerSql().values.forEach { assertEquals(null, conflictClause.find(it)) }
    }

    @Test
    fun theConflictScanFindsWhatItLooksFor() {
        val dao = """
            |@Upsert
            |suspend fun a(row: TaskEntity)
            |@Insert(onConflict = OnConflictStrategy.IGNORE)
            |suspend fun b(rows: List<GoalEntity>)
            |@Insert(onConflict = OnConflictStrategy.ABORT)
            |suspend fun c(row: ListEntity)
            |@Query("INSERT OR IGNORE INTO tasks (id) VALUES (1)") fun d()
            |@Query("REPLACE INTO `goals` (id) VALUES (1)") fun e()
        """.trimMargin()
        assertEquals(listOf("TaskEntity", "GoalEntity"), conflictEntities(dao))
        assertEquals(listOf("tasks", "goals"), conflictTargets(dao))
    }

    /** Syntax and functions that came after SQLite 3.18.2, or that Android builds of it leave out. */
    private val newerThanFloor = listOf(
        "\\bON\\s+CONFLICT\\b", "\\bDO\\s+(?:NOTHING|UPDATE)\\b", "\\bOVER\\s*\\(", "\\bWINDOW\\s+\\w+\\s+AS\\b", "\\bPARTITION\\s+BY\\b",
        "\\bFILTER\\s*\\(", "\\bRENAME\\s+(?:COLUMN\\b|`?\\w+`?\\s+TO\\b)", "\\bDROP\\s+COLUMN\\b", "\\bRETURNING\\b", "\\bNULLS\\s+(?:FIRST|LAST)\\b",
        "\\bjson(?:_\\w+)?\\s*\\(", "->>", "\\bIIF\\s*\\(", "\\bMATERIALIZED\\b", "\\bGENERATED\\s+ALWAYS\\b", "\\bSTRICT\\s*$",
        "\\b(?:row_number|rank|dense_rank|lag|lead|first_value|last_value|ntile)\\s*\\(", "\\b(?:string_agg|concat|concat_ws|unixepoch|timediff|format|octet_length|unhex)\\s*\\(",
        "\\bIS\\s+(?:NOT\\s+)?(?:TRUE|FALSE|DISTINCT)\\b", "=\\s*(?:TRUE|FALSE)\\b", "^\\s*UPDATE\\b[^;]*\\bSET\\b[^;]*(?<!:)\\bFROM\\b",
        "\\b(?:RIGHT|FULL)\\s+(?:OUTER\\s+)?JOIN\\b", "\\bpragma_\\w+\\s*\\(",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    private fun newerSyntax(sql: String): List<String> {
        // UPDATE ... FROM is looked for outside subqueries only, where 3.18 allows FROM.
        var flat = sql
        while (Regex("\\([^()]*\\)").containsMatchIn(flat)) flat = flat.replace(Regex("\\([^()]*\\)"), " ")
        return newerThanFloor.filter { pattern -> pattern.containsMatchIn(if ("SET" in pattern.pattern) flat else sql) }.map { it.pattern }
    }

    private val statement = Regex("^\\s*(?:SELECT|INSERT|UPDATE|DELETE|REPLACE|CREATE|ALTER|DROP|WITH|PRAGMA)\\b", RegexOption.IGNORE_CASE)

    @Test
    fun everyStatementRunsOnSqlite318() = runTest {
        val schema = databases.open(databases.newName()).rawRows("SELECT sql FROM sqlite_master WHERE sql IS NOT NULL").flatten().filterNotNull()
        val daos = (sources() + generated()).values.flatMap(::literals).filter { statement.containsMatchIn(it) }
        assertTrue(daos.size > 300 && schema.size > 80, "the scan found the statements: ${daos.size}, ${schema.size}")
        assertTrue(generated().keys.containsAll(setOf("SyncDao_Impl.kt", "DayflowDatabase_AutoMigration_15_16_Impl.kt")), "Room's output is read")

        val offending = (schema + daos + SyncSchema.triggerSql().values).associateWith(::newerSyntax).filterValues { it.isNotEmpty() }
        assertEquals(emptyMap(), offending)
    }

    @Test
    fun theFloorScanFindsWhatItLooksFor() {
        listOf(
            "INSERT INTO t (a) VALUES (1) ON CONFLICT (a) DO NOTHING",
            "SELECT row_number() OVER (ORDER BY a) FROM t",
            "SELECT COUNT(*) FILTER (WHERE a) FROM t",
            "ALTER TABLE t RENAME COLUMN a TO b",
            "ALTER TABLE t DROP COLUMN a",
            "SELECT json_extract(a, 'x') FROM t",
            "DELETE FROM t RETURNING a",
            "SELECT a FROM t ORDER BY a NULLS LAST",
            "SELECT IIF(a, 1, 2) FROM t",
            "UPDATE t SET a = 1 FROM u WHERE u.id = t.id",
            "SELECT a FROM t WHERE a = TRUE",
            "UPDATE t SET a = :from FROM u WHERE u.id = t.id",
        ).forEach { assertTrue(newerSyntax(it).isNotEmpty(), it) }
        listOf("ALTER TABLE `t_new` RENAME TO `t`", "UPDATE t SET a = (SELECT b FROM u WHERE u.id = 1) WHERE id = 2", "UPDATE t SET a = :to WHERE a = :from")
            .forEach { assertEquals(emptyList(), newerSyntax(it), it) }
    }

    /** The seed runs with capture off: the 12 file has no `sync_state` yet, and a new file is created with it off. */
    @Test
    fun theSeedIsNeverCapturedAndAddsNothingTwice() = runTest {
        val database = databases.open(databases.newName())
        assertEquals(6, database.count("categories"))
        assertEquals(0, database.count("sync_outbox"))
        assertEquals(1, database.rawRows("SELECT id FROM sync_state WHERE capture_enabled = 0").size)
        val callback = sources().getValue("CategorySeed.kt")
        assertTrue(callback.indexOf("SyncSchema.install(connection)") in 0 until callback.lastIndexOf("override fun onCreate").let { callback.indexOf("insertDefaults(connection)", it) })
    }
}
