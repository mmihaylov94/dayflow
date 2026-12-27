package app.dayflow.data

import app.dayflow.backup.BackupSnapshot
import app.dayflow.contract.ContractFiles
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The deterministic ids of generated occurrences (P-77, AC-SY9) and the slots generation leaves alone. */
@RunWith(RobolectricTestRunner::class)
class GeneratedIdsTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T09:00:00Z"))
    private val ids = OccurrenceIds(AndroidSha1Digest)
    private val today = date("2026-12-07")

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    // The contract vectors.

    private val contract by lazy { Json.parseToJsonElement(ContractFiles.conformance("identifiers.json")).jsonObject }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun cases(key: String) = contract.getValue(key).jsonArray.map { it.jsonObject }

    @Test
    fun theNamespaceAndFormatsAreTheContracts() {
        assertEquals(contract.text("namespace"), OccurrenceIds.NAMESPACE.toString())
        assertEquals(
            mapOf(
                "occurrence" to "${OccurrenceIds.OCCURRENCE}<seriesId>:<yyyy-MM-dd>",
                "occurrence_item" to "${OccurrenceIds.ITEM}<occurrenceId>:<seriesItemId>",
            ),
            contract.getValue("names").jsonObject.mapValues { it.value.jsonPrimitive.content },
        )
    }

    @Test
    fun publishedVectors() {
        val published = cases("published")
        assertTrue(published.any { it.text("name") == "www.example.com" && it.text("id") == "2ed6657d-e927-568b-95e1-2665a8aea6a2" })
        published.forEach { assertEquals(it.text("id"), ids.uuidV5(Uuid.parse(it.text("namespace")), it.text("name"))) }
    }

    @Test
    fun occurrenceVectors() {
        assertTrue(cases("occurrences").size + cases("occurrenceItems").size >= 6)
        cases("occurrences").forEach {
            assertEquals(it.text("id"), ids.occurrence(it.text("seriesId"), LocalDate.parse(it.text("date"))))
            assertEquals(it.text("id"), ids.uuidV5(OccurrenceIds.NAMESPACE, it.text("name")))
        }
        cases("occurrenceItems").forEach {
            assertEquals(it.text("id"), ids.item(it.text("occurrenceId"), it.text("seriesItemId")))
            assertEquals(it.text("id"), ids.uuidV5(OccurrenceIds.NAMESPACE, it.text("name")))
        }
    }

    // Generation.

    private suspend fun DayflowDatabase.occurrences() =
        rawRows("SELECT occurrence_date, id, title, title_key, category_id, due_date, week_start FROM tasks WHERE series_id IS NOT NULL ORDER BY 1, 2")

    private suspend fun DayflowDatabase.items() =
        rawRows("SELECT id, task_id, title, title_key, sort_key FROM task_checklist_items ORDER BY id")

    private suspend fun DayflowDatabase.seriesId() = rawRows("SELECT id FROM task_series").single().single()!!

    /** A daily series with two subtasks, its first week generated. */
    private suspend fun daily(database: DayflowDatabase) {
        val draft = TaskDraft("Витамини", app.dayflow.task.CategoryId("random"), null, weekOf("2026-12-07"), today, RepeatSchedule(RepeatRule.DAILY))
            .withChecklist("D3", "Цинк")
        TaskRepository(database, clock).createTask(draft, today, TaskId("mine"))
    }

    @Test
    fun twoFilesFromOneSnapshotGenerateTheSameRows() = runTest {
        val source = databases.open(databases.newName())
        daily(source)
        val snapshot: BackupSnapshot = RoomBackupStore(source).readSnapshot()

        val (first, second) = List(2) { databases.open(databases.newName()).also { RoomBackupStore(it).replaceAll(snapshot, 1) } }
        assertEquals(first.occurrences(), source.occurrences(), "a restore changes no id")
        TaskRepository(first, clock).prepareOccurrences(today, date("2026-12-20"))
        // The other device catches up later, in two steps.
        val later = TaskRepository(second, TestClock(Instant.parse("2026-12-09T20:00:00Z")))
        later.prepareOccurrences(date("2026-12-09"), date("2026-12-16"))
        later.prepareOccurrences(date("2026-12-09"), date("2026-12-20"))

        assertEquals(14, first.occurrences().size)
        assertEquals(first.occurrences(), second.occurrences())
        assertEquals(28, first.items().size)
        assertEquals(first.items(), second.items())
        val series = first.seriesId()
        assertEquals(ids.occurrence(series, date("2026-12-20")), first.occurrences().last()[1])
        assertEquals("mine", first.occurrences().first()[1], "the task the user created keeps its random id")
    }

    /** Rows from before schema 16 have random ids; generation goes on around them and changes none. */
    @Test
    fun randomIdsStayAndTheirSlotsAreTaken() = runTest {
        val database = databases.open(databases.newName())
        daily(database)
        database.exec("UPDATE tasks SET id = 'random-' || occurrence_date WHERE id != 'mine'")
        database.exec("DELETE FROM task_checklist_items WHERE task_id NOT IN (SELECT id FROM tasks)")
        val before = database.occurrences()
        // As if the mark had been lost: the (series, date) of every row still holds its slot.
        database.exec("UPDATE task_series SET generated_through = '2026-12-06'")
        TaskRepository(database, clock).prepareOccurrences(today, date("2026-12-14"))
        assertEquals(before, database.occurrences().dropLast(1))
        assertEquals("2026-12-14", database.occurrences().last()[0])
    }

    /** What changed the slot, and the ids that must not come back when the mark is behind it. */
    @Test
    fun aMovedDetachedOrDeletedSlotIsNotGeneratedAgain() = runTest {
        val database = databases.open(databases.newName())
        daily(database)
        database.enableCapture()
        val repository = TaskRepository(database, clock)
        val series = database.seriesId()
        fun id(day: String) = ids.occurrence(series, date(day))
        repository.moveTasks(setOf(TaskId(id("2026-12-09"))), weekOf("2026-12-14"), mapOf(TaskId(id("2026-12-09")) to app.dayflow.task.DeadlineChoice.SetTo(date("2026-12-15"))))
        database.writeAs(WriteOrigin.REMOTE, "UPDATE tasks SET series_id = NULL, occurrence_date = NULL WHERE id = '${id("2026-12-10")}'")
        repository.deleteTask(TaskId(id("2026-12-11")))
        // Deleted by another device: only the server's tombstone is left here.
        database.writeAs(WriteOrigin.REMOTE, "DELETE FROM tasks WHERE id IN ('${id("2026-12-12")}', '${id("2026-12-13")}')")
        database.exec("INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task', '${id("2026-12-12")}', 3, 'deleted', 1)")
        database.exec("INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task', '${id("2026-12-13")}', 3, 'replaced', 1)")
        val before = database.rawRows("SELECT id FROM tasks").flatten().toSet()

        repository.prepareOccurrences(today, date("2026-12-13"))
        assertEquals(before, database.rawRows("SELECT id FROM tasks").flatten().toSet(), "the high-water mark alone keeps every slot closed")

        // A restore of an older backup uncovers the dates again.
        database.writeAs(WriteOrigin.REPLACE, "UPDATE task_series SET generated_through = '2026-12-07'")
        repository.prepareOccurrences(today, date("2026-12-13"))
        val added = database.rawRows("SELECT id FROM tasks").flatten().toSet() - before
        assertEquals(setOf<String?>(id("2026-12-13")), added, "only the slot a replace superseded comes back")
        assertEquals("2026-12-13", database.rawRows("SELECT generated_through FROM task_series").single().single())
        assertEquals(2, database.rawItemTitles(TaskId(id("2026-12-13"))).size)
    }

    /** A subtask the user removed or moved keeps its id from being used again; the rest of the occurrence is generated. */
    @Test
    fun aTakenItemIdIsSkipped() = runTest {
        val database = databases.open(databases.newName())
        daily(database)
        val occurrence = ids.occurrence(database.seriesId(), date("2026-12-14"))
        val (first, second) = database.rawRows("SELECT id FROM series_checklist_items ORDER BY sort_key").map { ids.item(occurrence, it.single()!!) }
        database.exec("INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task_checklist_item', '$first', 3, 'deleted', 1)")
        TaskRepository(database, clock).prepareOccurrences(today, date("2026-12-14"))
        assertEquals(listOf(second), database.rawRows("SELECT id FROM task_checklist_items WHERE task_id = '$occurrence'").flatten())
    }

    @Test
    fun theHighWaterMarkNeverMovesBack() = runTest {
        val database = databases.open(databases.newName())
        daily(database)
        val dao = database.taskDao()
        assertEquals(0, dao.updateGeneratedThrough(database.seriesId(), "2026-12-09"))
        assertEquals(0, dao.updateGeneratedThrough(database.seriesId(), "2026-12-13"))
        assertEquals("2026-12-13", database.rawRows("SELECT generated_through FROM task_series").single().single())
        assertEquals(1, dao.updateGeneratedThrough(database.seriesId(), "2026-12-14"))
    }

    /** A split starts another series, so its occurrences on the same dates are other rows with other ids. */
    @Test
    fun anotherSeriesHasOtherIds() = runTest {
        val database = databases.open(databases.newName())
        daily(database)
        val repository = TaskRepository(database, clock)
        val old = database.seriesId()
        val split = checkNotNull(repository.getTask(TaskId(ids.occurrence(old, date("2026-12-10")))))
        val plain = draftOf(split).copy(title = "Tea", contentMode = split.contentMode, checklist = emptyList())
        repository.editTask(split.id, plain.withChecklist("Cup"), ChangeScope.THIS_AND_FOLLOWING, today)
        val (series, id) = database.rawRows("SELECT series_id, id FROM tasks WHERE occurrence_date = '2026-12-11'").single()
        assertNotEquals(old, series)
        assertEquals(ids.occurrence(series!!, date("2026-12-11")), id)
        assertEquals(split.id.value, database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '2026-12-10'").single().single())
    }
}
