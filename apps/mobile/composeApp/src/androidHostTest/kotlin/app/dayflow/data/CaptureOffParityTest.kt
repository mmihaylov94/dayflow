package app.dayflow.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import app.dayflow.testing.TestClock
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * With capture off, schema 16 behaves as phase 1 (schema 15) did: the golden file was recorded by this very test on the
 * phase 1 commit (4878125), before the writer, the triggers and the deterministic ids existed. It holds the rows every
 * step of [runPlannerScenario] wrote (SQLite's `total_changes()` on the writer connection, which also counts rows
 * written by triggers and to device-local tables) and every row at the end, with random ids masked. A column that a later
 * version added is compared only when it has another value than its default.
 */
@RunWith(RobolectricTestRunner::class)
class CaptureOffParityTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Read inside a write transaction: outside one, the driver runs a SELECT on a reader connection, which counts nothing. */
    private suspend fun DayflowDatabase.changes(): Long = useWriterConnection { connection ->
        connection.immediateTransaction { usePrepared("SELECT total_changes()") { it.step(); it.getLong(0) } }
    }

    /** Every row of the planner's tables without random ids and the seed's wall-clock times, in text order. */
    private suspend fun DayflowDatabase.maskedRows(): List<String> = TABLES.flatMap { table ->
        val columns = rawRows("PRAGMA table_info($table)").map { it[1]!! }
        rawRows("SELECT * FROM $table").map { row ->
            columns.zip(row).filterNot { (column, _) -> table == "categories" && column.endsWith("_at") }
                // Columns that later versions added; no step sets one, so each must still have its default.
                .filterNot { (column, value) -> LATER[table].orEmpty().let { column in it && it[column] == value } }
                .joinToString(", ", "$table: ") { (column, value) -> "$column=${value?.replace(UUID, "#")}" }
        }.sorted()
    }

    @Test
    fun writesAndRowsEqualPhaseOne() = runTest {
        val database = databases.open(databases.newName())
        val actual = buildList {
            runPlannerScenario(database, clock) { name, write ->
                val before = database.changes()
                write()
                add("$name: ${database.changes() - before}")
            }
            addAll(database.maskedRows())
        }

        val golden = File("src/androidHostTest/resources/capture/phase1-planner.txt")
        if (!golden.isFile || golden.readLines() != actual) File("build/phase1-planner-actual.txt").writeText(actual.joinToString("\n", postfix = "\n"))
        assertEquals(golden.readLines(), actual)
        assertEquals(listOf("edit nothing: 0", "generate again: 0"), actual.filter { it.endsWith(": 0") }, "only these steps write nothing")
    }

    /** Capture observes: with it on, the same steps leave the same rows. */
    @Test
    fun captureChangesNoRow() = runTest {
        val database = databases.open(databases.newName())
        database.enableCapture()
        runPlannerScenario(database, clock) { _, write -> write() }

        val golden = File("src/androidHostTest/resources/capture/phase1-planner.txt").readLines()
        val rows = database.maskedRows()
        assertEquals(golden.takeLast(rows.size), rows)
        assertEquals(golden.size - 62, rows.size, "the golden file is 62 steps and then the rows")
    }

    private companion object {
        val LATER = SyncSchema.tables.associate { it.table to it.added }
        val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        val TABLES = listOf(
            "tasks", "task_series", "task_checklist_items", "series_checklist_items", "lists", "list_items", "categories", "goals",
            "collapsed_categories", "app_preferences",
        )
    }
}
