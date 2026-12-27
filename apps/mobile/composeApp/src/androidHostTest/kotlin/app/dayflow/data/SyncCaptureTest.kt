package app.dayflow.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Change capture of schema 16 (P-75, P-94, P-95; AC-SY2, AC-SY22): the triggers of [SyncSchema] together with
 * [PlannerWriter], on every synchronized table and column. Only this helper and the device test turn capture on.
 */
@RunWith(RobolectricTestRunner::class)
class SyncCaptureTest {
    private val harness = RepositoryHarness()
    private val database get() = harness.database
    private val writer get() = PlannerWriter(database, epoch)
    private val epoch = DataEpochCounter()

    @AfterTest
    fun tearDown() = harness.close()

    private suspend fun lastTx() = database.rawRows("SELECT last_tx_seq FROM sync_state").single().single()!!.toLong()

    private suspend fun rows(table: String) = database.rawRows("SELECT * FROM $table ORDER BY 1")

    private suspend fun assertNoContext() = assertEquals(emptyList(), rows("sync_tx_context"), "the context is empty after a transaction")

    @Test
    fun aWriteWithoutAContextAbortsItsTransaction() = runTest {
        CATALOG_TABLES.forEach { database.writeAs(WriteOrigin.SEED, database.insertSql(it.name, "stored", 1)) }
        database.enableCapture()

        CATALOG_TABLES.forEach { table ->
            val before = rows(table.name)
            listOf(
                database.insertSql(table.name, "new", 2),
                "UPDATE ${table.name} SET created_at = created_at + 1 WHERE id = 'stored'",
                "DELETE FROM ${table.name} WHERE id = 'stored'",
            ).forEach { statement ->
                val failure = assertFails(statement) {
                    database.useWriterConnection { connection ->
                        connection.immediateTransaction {
                            database.exec("INSERT INTO app_preferences (`key`, value) VALUES ('before', 'x')")
                            database.exec(statement)
                        }
                    }
                }
                assertTrue("sync context missing" in failure.message.orEmpty(), "$statement: $failure")
                assertEquals(emptyList(), rows("app_preferences"), "the whole transaction rolled back: $statement")
                assertEquals(before, rows(table.name), statement)
            }
        }
        assertEquals(emptyList(), database.outbox())
    }

    @Test
    fun theChangeAndItsEntriesRollBackTogether() = runTest {
        database.enableCapture()
        assertFailsWith<IllegalStateException> {
            writer.write {
                group(WriteIntent(GroupKind.DELETE, "test"))
                database.exec(database.insertSql("goals", "g", 1))
                assertEquals(1, database.count("sync_outbox"), "captured inside the transaction")
                error("after the write")
            }
        }
        val stale = epoch.value.value
        epoch.advance()
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(stale)) { writer.write { database.exec(database.insertSql("goals", "g", 1)) } }
        }
        // A failure of the storage itself, after an entry and its image were written.
        assertFails { writer.write { repeat(2) { database.exec(database.insertSql("goals", "g", 1)) } } }

        listOf("goals", "sync_outbox", "sync_row_images").forEach { assertEquals(0, database.count(it), it) }
        assertEquals(0L, lastTx(), "a rolled back transaction uses no number")
        assertNoContext()

        writer.write { database.exec(database.insertSql("goals", "g", 1)) }
        assertEquals(listOf(1L), database.outbox().map { it.tx })
        assertEquals(1L, lastTx())
        assertNoContext()
    }

    @Test
    fun onlyUserAndGeneratedChangesAreCaptured() = runTest {
        database.enableCapture()
        WriteOrigin.entries.forEach { origin ->
            val after = database.outbox().lastOrNull()?.seq ?: 0
            CATALOG_TABLES.forEach { table ->
                database.writeAs(
                    origin,
                    database.insertSql(table.name, "x", 1),
                    "UPDATE ${table.name} SET ${table.units.last().single()} = ${if (table.name == "goals") "7" else "'7'"} WHERE id = 'x'",
                    "DELETE FROM ${table.name} WHERE id = 'x'",
                )
            }
            val entries = database.outbox(after)
            if (origin == WriteOrigin.USER || origin == WriteOrigin.GENERATED) {
                assertEquals(CATALOG_TABLES.flatMap { t -> listOf("create", "update", "delete").map { WIRE_NAMES.getValue(t.name) to it } }, entries.map { it.entity to it.kind })
                assertEquals(setOf(origin.id), entries.mapTo(mutableSetOf()) { it.origin })
            } else {
                assertEquals(emptyList(), entries, origin.id)
            }
            assertNoContext()
        }
    }

    /** Every column of every table: changed alone, to a value and, where allowed, to NULL and back. */
    @Test
    fun anUpdateCapturesTheWholeUnitOfAChangedColumn() = runTest {
        database.enableCapture()
        CATALOG_TABLES.forEach { table ->
            val columns = database.columns(table.name).filter { it.name != "id" }
            database.writeAs(WriteOrigin.SEED, database.insertSql(table.name, "x", 1))
            val stored = columns.associate { it.name to it.text(1) as String? }.toMutableMap()
            columns.forEach { column ->
                val changes = listOf(column.literal(2) to column.text(2)) +
                    if (column.nullable) listOf("NULL" to null, column.literal(3) to column.text(3)) else emptyList()
                changes.forEach { (literal, value) ->
                    val after = database.outbox().lastOrNull()?.seq ?: 0
                    database.writeAs(WriteOrigin.USER, "UPDATE ${table.name} SET ${column.name} = $literal WHERE id = 'x'")
                    val unit = table.units.firstOrNull { column.name in it }.orEmpty()
                    assertEquals(
                        unit.map { listOf("update", it, stored[it], if (it == column.name) value else stored[it]) }.toSet(),
                        database.outbox(after).map { listOf(it.kind, it.column, it.from, it.to) }.toSet(),
                        "${table.name}.${column.name} = $literal",
                    )
                    assertEquals(unit.size, database.outbox(after).size)
                    stored[column.name] = value
                }
            }
        }
        assertEquals(0, database.count("sync_row_images"), "an update has no image")
    }

    @Test
    fun imagesHoldEveryCapturedAndCreateOnlyColumn() = runTest {
        database.enableCapture()
        CATALOG_TABLES.forEach { table ->
            val columns = database.columns(table.name).associateBy { it.name }
            val nulls = columns.values.filter { it.nullable }
            database.writeAs(WriteOrigin.USER, database.insertSql(table.name, "x", 1))
            val created = database.outbox().last()
            assertEquals("create" to null, created.kind to created.base)
            assertEquals(table.image.associateWith { columns.getValue(it).text(1) }, database.image(created.seq), table.name)

            val entity = WIRE_NAMES.getValue(table.name)
            database.exec("INSERT OR REPLACE INTO sync_row_state (entity, id, known_revision, generated_untouched) VALUES ('$entity', 'x', 41, 0)")
            if (nulls.isNotEmpty()) database.writeAs(WriteOrigin.REMOTE, "UPDATE ${table.name} SET ${nulls.joinToString { "${it.name} = NULL" }}")
            database.writeAs(WriteOrigin.USER, "DELETE FROM ${table.name}")
            val deleted = database.outbox().last()
            assertEquals("delete" to "41", deleted.kind to deleted.base, "the delete is based on the revision the device saw")
            assertEquals(
                table.image.associateWith { name -> columns.getValue(name).let { if (it.nullable) null else it.text(1) } },
                database.image(deleted.seq),
                table.name,
            )
        }
    }

    @Test
    fun aGroupCoversItsTransactionAndIsDeclaredFirst() = runTest {
        database.enableCapture()
        writer.write(WriteOrigin.USER) {
            group(WriteIntent(GroupKind.SERIES, "test", "t-0"))
            database.exec(database.insertSql("goals", "a", 1))
            asOrigin(WriteOrigin.GENERATED) { database.exec(database.insertSql("goals", "b", 1)) }
            database.exec(database.insertSql("goals", "c", 1))
        }
        val entries = database.outbox()
        assertEquals(listOf("user", "generated", "user"), entries.map { it.origin })
        assertNotNull(entries.map { it.group }.distinct().single())
        assertEquals("""{"kind":"series","type":"test","sourceTaskId":"t-0"}""", entries.map { it.intent }.distinct().single())

        assertFailsWith<IllegalStateException> {
            writer.write { database.exec("DELETE FROM goals WHERE id = 'a'"); group(WriteIntent(GroupKind.DELETE, "late")) }
        }
        assertFailsWith<IllegalStateException> { writer.write { repeat(2) { group(WriteIntent(GroupKind.DELETE, "twice")) } } }
        assertEquals(entries, database.outbox())
        assertNoContext()
    }

    /** Without capture the writer only reads: no context, no number, no entry, and an intent is never built. */
    @Test
    fun nothingIsWrittenWhileCaptureIsOff() = runTest {
        writer.write {
            group(WriteIntent(GroupKind.DELETE, "unused") { error("built without capture") })
            asOrigin(WriteOrigin.GENERATED) { database.exec(database.insertSql("tasks", "t", 1)) }
        }
        SYNC_TABLES.filter { it != "sync_state" }.forEach { assertEquals(0, database.count(it), it) }
        assertEquals(listOf(listOf<String?>("none", "0", "0")), database.rawRows("SELECT binding_state, capture_enabled, last_tx_seq FROM sync_state"))
    }

    // The untouched flag (C-04).

    private suspend fun flagged(id: String = "t") {
        database.writeAs(WriteOrigin.REPLACE, "DELETE FROM tasks", "DELETE FROM task_checklist_items", "DELETE FROM sync_row_state")
        database.writeAs(WriteOrigin.GENERATED, database.insertSql("tasks", id, 1))
        database.writeAs(WriteOrigin.GENERATED, itemSql("i", id))
        assertEquals(true, database.untouched(id), "a generated occurrence starts untouched, its copied items included")
    }

    private fun itemSql(id: String, task: String) = "INSERT INTO task_checklist_items (id, task_id, title, title_key, sort_key, checked_at, " +
        "checked_by_completion, source_list_id, source_item_id, created_at, updated_at) VALUES ('$id', '$task', 'a', 'a', 'V', NULL, 0, NULL, NULL, 1, 1)"

    @Test
    fun aUserChangeOfTheTaskOrItsItemsTouchesTheOccurrence() = runTest {
        database.enableCapture()
        val touching = listOf(
            "UPDATE tasks SET title = 'mine' WHERE id = 't'",
            "UPDATE tasks SET notes = NULL WHERE id = 't'",
            "DELETE FROM tasks WHERE id = 't'",
            itemSql("new", "t"),
            "UPDATE task_checklist_items SET checked_at = 9 WHERE id = 'i'",
            "UPDATE task_checklist_items SET task_id = 'elsewhere' WHERE id = 'i'",
            "DELETE FROM task_checklist_items WHERE id = 'i'",
        )
        touching.forEach { sql ->
            flagged()
            listOf(WriteOrigin.GENERATED, WriteOrigin.REMOTE).forEach { origin ->
                assertFailsWith<IllegalStateException> {
                    writer.write(origin) {
                        database.exec(sql)
                        assertEquals(true, database.untouched("t"), "$origin: $sql")
                        error("undo")
                    }
                }
            }
            database.writeAs(WriteOrigin.USER, sql)
            assertEquals(false, database.untouched("t"), sql)
        }

        // An item that arrives from another task touches the task it arrives at.
        flagged()
        database.writeAs(WriteOrigin.SEED, itemSql("other", "elsewhere"))
        database.writeAs(WriteOrigin.USER, "UPDATE task_checklist_items SET task_id = 't' WHERE id = 'other'")
        assertEquals(false, database.untouched("t"))
    }

    @Test
    fun derivedColumnsAndOtherRowsDoNotTouchTheOccurrence() = runTest {
        database.enableCapture()
        flagged()
        val before = database.outbox()
        database.writeAs(
            WriteOrigin.USER,
            "UPDATE tasks SET updated_at = 99, title_key = 'k', notes_key = 'k'",
            "UPDATE task_checklist_items SET updated_at = 99, title_key = 'k'",
        )
        assertEquals(before, database.outbox(), "an update of derived columns captures nothing")
        assertEquals(true, database.untouched("t"))
        database.writeAs(WriteOrigin.USER, database.insertSql("tasks", "u", 2), itemSql("other", "u"))
        assertEquals(true, database.untouched("t"))
        assertNull(database.untouched("u"), "the user's own task has no flag")
    }

    /** The known revision survives, and a flag left behind by an earlier row of the id does not. */
    @Test
    fun insertingAnIdAgainSetsTheFlagFromItsNewOrigin() = runTest {
        database.enableCapture()
        flagged()
        database.exec("UPDATE sync_row_state SET known_revision = 5")
        database.writeAs(WriteOrigin.REMOTE, "DELETE FROM tasks")
        assertEquals(true, database.untouched("t"))
        database.writeAs(WriteOrigin.USER, database.insertSql("tasks", "t", 1))
        assertEquals(false, database.untouched("t"))
        database.writeAs(WriteOrigin.REMOTE, "DELETE FROM tasks")
        database.writeAs(WriteOrigin.GENERATED, database.insertSql("tasks", "t", 1))
        assertEquals(true, database.untouched("t"))
        assertEquals("5", database.rawRows("SELECT known_revision FROM sync_row_state").single().single())
    }

    /** D-114 with C-04: a split regenerates its later dates; the one that takes over a goal is the user's. */
    @Test
    fun anOccurrenceWithACarriedGoalIsNeverUntouched() = runTest {
        database.enableCapture()
        val repository = harness.repository
        val goals = GoalRepository(database, harness.clock)
        goals.createGoal(GoalDraft("Run", GoalKind.LINKED_TASKS, "3"), GoalId("g"))
        val items = listOf(ChecklistDraftItem(ChecklistItemId("d-1"), "Shoes"))
        val first = harness.create(
            harness.draft(due = "2026-12-07", repeat = RepeatRule.DAILY).copy(contentMode = TaskContentMode.CHECKLIST, checklist = items),
            date("2026-12-07"),
        )
        suspend fun on(day: String) = database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '$day'").single().single()!!
        assertNull(database.untouched(first.id.value))
        assertEquals(true, database.untouched(on("2026-12-11")))
        goals.linkTask(GoalId("g"), TaskId(on("2026-12-11")))
        assertEquals(false, database.untouched(on("2026-12-11")), "linking a goal is a user's change")

        val split = checkNotNull(repository.getTask(TaskId(on("2026-12-09"))))
        repository.editTask(
            split.id,
            TaskDraft("Changed", split.categoryId, null, split.weekStart, split.dueDate, RepeatSchedule(RepeatRule.DAILY)).copy(
                contentMode = TaskContentMode.CHECKLIST,
                checklist = harness.checklist(split.id).map { ChecklistDraftItem(it.id, it.title) },
            ),
            ChangeScope.THIS_AND_FOLLOWING,
            date("2026-12-07"),
        )
        assertEquals("g", database.rawRows("SELECT goal_id FROM tasks WHERE occurrence_date = '2026-12-11'").single().single())
        assertNull(database.untouched(on("2026-12-11")), "the carried goal makes it the user's")
        assertEquals(true, database.untouched(on("2026-12-12")))
        val creates = database.outbox().filter { it.kind == "create" }
        assertEquals("user", creates.single { it.id == on("2026-12-11") }.origin)
        val carriedItem = database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '${on("2026-12-11")}'").single().single()
        assertEquals("user", creates.single { it.id == carriedItem }.origin, "its items too")
        assertEquals("generated", creates.single { it.id == on("2026-12-12") }.origin)
    }

    private companion object {
        val SYNC_TABLES = BACKUP_EXCLUDED_TABLES.filter { it.startsWith("sync_") }
    }
}
