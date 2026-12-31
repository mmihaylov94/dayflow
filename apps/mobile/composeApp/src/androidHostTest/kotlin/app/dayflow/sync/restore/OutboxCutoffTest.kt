package app.dayflow.sync.restore

import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.IntendedChange
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.conflict.RowSnapshot
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.migration.task
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What becomes of each kind of change when a restore gives up everything before its confirmation, and of what depends on it. */
@RunWith(RobolectricTestRunner::class)
class OutboxCutoffTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun MigrationScene.occurrences(after: String = "2026-12-27"): List<String?> =
        database.rawRows("SELECT occurrence_date FROM tasks WHERE occurrence_date > '$after' ORDER BY occurrence_date").map { it.single() }

    private suspend fun MigrationScene.occurrence(date: String): String =
        checkNotNull(database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '$date'").single().single())

    private suspend fun MigrationScene.finish(converges: Boolean = true) {
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertNull(phase())
        if (converges) assertRestored()
    }

    /** M1: an open occurrence and a copy of it must not both be there after the next generation. */
    @Test
    fun anOccurrenceThatTheBackupLacksKeepsTheUsersChange() {
        for (isSent in listOf(false, true)) for (change in listOf("edit", "completion", "subtask")) databases.restoring {
            val case = "$change, ${if (isSent) "sent" else "waiting"}"
            backup()
            tasks().prepareOccurrences(TODAY, LATER)
            if (isSent) assertEquals(RunOutcome.COMPLETED, process.run())
            val id = occurrence("2027-01-04")
            startWaitingRestore()
            val items = database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '$id' ORDER BY sort_key").map { checkNotNull(it.single()) }
            assertEquals(2, items.size)
            when (change) {
                "edit" -> process.edit("UPDATE tasks SET title = 'Mine' WHERE id = '$id'")
                "completion" -> tasks().completeTask(TaskId(id), OpenSubtaskChoice.COMPLETE_ALL)
                else -> tasks().deleteChecklistItem(ChecklistItemId(items[0]))
            }
            val after = rows().filterKeys { it.id == id || it.id in items }

            finish()

            assertEquals(emptyList(), entries(), case)
            assertEquals(after, rows().filterKeys { it.id == id || it.id in items }, case)
            tasks().prepareOccurrences(TODAY, LATER)
            assertEquals(RunOutcome.COMPLETED, process.run(), case)
            assertConverged()
            assertEquals(listOf<String?>("2026-12-28", "2027-01-04", "2027-01-11"), occurrences(), case)
            assertEquals(after, rows().filterKeys { it.id == id || it.id in items }, case)
            assertEquals(2, database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '${occurrence("2027-01-11")}'").size)
        }
    }

    /** M1: the restored series ends before that day, so the change has one entry, and generation does not bring the day back. */
    @Test
    fun anOccurrenceThatTheRestoredSeriesDoesNotHaveBecomesOneEntry() {
        for (isSent in listOf(false, true)) databases.restoring {
            backup { file -> file.copy(taskSeries = file.taskSeries.map { it.copy(endCount = null, untilDate = "2026-12-27") }) }
            tasks().prepareOccurrences(TODAY, LATER)
            if (isSent) assertEquals(RunOutcome.COMPLETED, process.run())
            val id = occurrence("2027-01-04")
            startWaitingRestore()
            process.edit("UPDATE tasks SET title = 'Mine' WHERE id = '$id'")
            finish()
            val entry = entries().single()
            assertEquals(ConflictKind.DELETED to task(id), entry.kind to entry.key)
            assertEquals(JsonPrimitive("Mine"), entry.snapshot?.rows?.get(task(id))?.get("title"))
            tasks().prepareOccurrences(TODAY, LATER)
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(emptyList(), occurrences())
            assertConverged()
        }
    }

    /** Nobody touched these. They follow from the series, which the backup has as it was. */
    @Test
    fun untouchedOccurrencesAreGeneratedFromTheRestoredSeries() = databases.restoring {
        backup()
        tasks().prepareOccurrences(TODAY, LocalDate(2027, 1, 3))
        startWaitingRestore()
        tasks().prepareOccurrences(TODAY, LATER)
        finish()
        assertEquals(emptyList(), occurrences())
        tasks().prepareOccurrences(TODAY, LATER)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(listOf<String?>("2026-12-28", "2027-01-04", "2027-01-11"), occurrences())
        assertConverged()
    }

    /** m3: Undo made a second subtask while the delete of the first one waited. The backup brings the first one back. */
    @Test
    fun aSubtaskThatWasDeletedAndRestoredIsThereOnce() {
        for (undo in listOf("before", "after")) databases.restoring {
            val id = occurrence("2026-12-21")
            backup()
            val item = checkNotNull(database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '$id' AND title = 'Warm-up'").single().single())
            val deleted = assertIs<ChecklistItemDeleted>(tasks().deleteChecklistItem(ChecklistItemId(item))).deleted
            if (undo == "before") tasks().restoreChecklistItem(deleted)
            startWaitingRestore()
            if (undo == "after") tasks().restoreChecklistItem(deleted)
            val copy = checkNotNull(database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '$id' AND title = 'Warm-up'").single().single())
            assertNotEquals(item, copy)
            process.edit("UPDATE task_checklist_items SET title = 'Longer warm-up' WHERE id = '$copy'")
            finish()
            assertEquals(
                setOf(listOf(item, "Longer warm-up")),
                database.rawRows("SELECT id, title FROM task_checklist_items WHERE task_id = '$id' AND title LIKE '%arm-up'").toSet<List<String?>>(), undo,
            )
            assertEquals(2, database.rawRows("SELECT 1 FROM task_checklist_items WHERE task_id = '$id'").size)
            assertEquals(emptyList(), entries())
        }
    }

    /** A delete of what the backup has is meant for it. One of something else is not decided without the user. */
    @Test
    fun aDeleteAfterTheConfirmationAppliesToTheRestoredRow() = databases.restoring {
        backup { file -> file.copy(tasks = file.tasks.map { if (it.id == "a-backlog") it.copy(title = "Another title") else it }) }
        startWaitingRestore()
        tasks().deleteTask(TaskId("a-planned"))
        process.edit("DELETE FROM tasks WHERE id = 'a-backlog'")
        finish()
        assertNull(value("tasks", "a-planned", "id"))
        assertEquals("Another title", value("tasks", "a-backlog", "title"))
        assertEquals(listOf(ConflictKind.NOTICE to task("a-backlog")), entries().map { it.kind to it.key })
    }

    private suspend fun MigrationScene.put(kind: ConflictKind, key: RowKey, code: String? = null, unit: String? = null, txSeqs: Set<Long>? = null, vararg changed: Pair<String, String>) {
        val values = JsonObject(rows().getValue(key) + changed.associate { (column, value) -> column to JsonPrimitive(value) })
        PlannerWriter(database, process.epoch).write(WriteOrigin.REMOTE) {
            RoomConflictStore(database).put(
                this,
                ConflictEntry(
                    "$kind-${key.id}", kind, code, key, unit, unit?.let { JsonPrimitive("Mine") }, unit?.let { values[it] },
                    if (kind == ConflictKind.DELETED || kind == ConflictKind.COPY) RowSnapshot(key, mapOf(key to values)) else null, null,
                    txSeqs?.let { IntendedChange(null, emptyList(), it).toJson() }, clock.now,
                ),
            )
        }
    }

    private suspend fun MigrationScene.transaction(id: String): Long =
        checkNotNull(database.rawRows("SELECT max(tx_seq) FROM sync_outbox WHERE entity_id = '$id'").single().single()).toLong()

    /**
     * m4: an entry goes with the changes that it is about, and stays where it is the only one that still has the user's version.
     * One about a row that was deleted elsewhere goes when the backup brought back exactly that row: a second one would be a copy.
     */
    @Test
    fun entriesAboutGivenUpChangesCloseAndOthersStay() = databases.restoring {
        backup()
        val occurrence = occurrence("2026-12-21")
        process.edit("UPDATE tasks SET title = 'Parked' WHERE id = 'a-planned'")
        process.edit("UPDATE tasks SET title = 'Ended' WHERE id = '$occurrence'")
        put(ConflictKind.INVALID, task("a-planned"), "invalid", txSeqs = setOf(transaction("a-planned")))
        put(ConflictKind.ENDED, task(occurrence), "series_ended")
        put(ConflictKind.FIELD, task("a-backlog"), "field_conflict", unit = "title")
        put(ConflictKind.DELETED, RowKey(SyncEntity.GOAL, "a-read"), "deleted")
        put(ConflictKind.DELETED, RowKey(SyncEntity.CATEGORY, "a-user"), "deleted", changed = arrayOf("name" to "Only here"))
        put(ConflictKind.COPY, RowKey(SyncEntity.GOAL, "a-run"), "copy")
        startWaitingRestore()
        process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")
        put(ConflictKind.INVALID, RowKey(SyncEntity.GOAL, "a-run"), "invalid", txSeqs = setOf(transaction("a-run")))
        assertEquals(7, entries().size)

        finish(converges = false)

        assertEquals(
            setOf(
                ConflictKind.FIELD to "a-backlog", ConflictKind.DELETED to "a-user", ConflictKind.COPY to "a-run",
            ),
            entries().map { it.kind to it.key.id }.toSet(),
        )
        // The change after the confirmation was kept with its entry, was tried once more, and this time the account took it.
        assertEquals("Later", value("goals", "a-run", "name"))
        assertEquals(JsonPrimitive("Later"), live().getValue(RowKey(SyncEntity.GOAL, "a-run"))["name"])
    }
}
