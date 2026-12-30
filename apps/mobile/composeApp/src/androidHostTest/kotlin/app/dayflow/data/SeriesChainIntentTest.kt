package app.dayflow.data

import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.push.BatchLimits
import app.dayflow.sync.push.FreezeOutcome
import app.dayflow.sync.push.RoomBatchBuilder
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What a series group stores of the chain it changes: every piece as it was before the group, with the revision whose
 * content this device had seen. The batch builder reads it when it sends the group.
 */
@RunWith(RobolectricTestRunner::class)
class SeriesChainIntentTest {
    private val harness = RepositoryHarness()
    private val database get() = harness.database
    private val tasks get() = harness.repository
    private val today = date("2026-12-07")

    @AfterTest
    fun tearDown() = harness.close()

    /** A daily series from 7 December, stored through 20 December, which the server confirmed at 1200. */
    private suspend fun confirmedSeries(): String {
        harness.createDaily("2026-12-07", today = "2026-12-07")
        harness.prepare("2026-12-07", "2026-12-20")
        val id = harness.series().single().id
        know(id, 1200)
        database.enableCapture()
        return id
    }

    private suspend fun know(series: String, revision: Long) =
        database.exec("INSERT INTO sync_row_state (entity, id, known_revision, generated_untouched) VALUES ('task_series', '$series', $revision, 0)")

    /** The intent of the one group that [block] makes; null when its changes are ordinary. */
    private suspend fun intentOf(block: suspend () -> Unit): JsonObject? {
        val seq = database.outbox().lastOrNull()?.seq ?: 0
        block()
        val entries = database.outbox(seq)
        assertTrue(entries.isNotEmpty())
        return entries.map { it.intent }.distinct().single()?.let { Json.parseToJsonElement(it).jsonObject }
    }

    private suspend fun edit(task: Task, change: (TaskDraft) -> TaskDraft) {
        assertIs<TaskUpdated>(tasks.editTask(task.id, change(draftOf(task)), ChangeScope.THIS_AND_FOLLOWING, today))
    }

    private suspend fun split(day: String, title: String) = intentOf { edit(harness.taskOn(day)) { it.copy(title = title) } }

    private fun chain(id: String, vararg pieces: Pair<String, Long?>) =
        JsonObject(mapOf("id" to JsonPrimitive(id), "pieces" to JsonObject(pieces.associate { (piece, revision) -> piece to (revision?.let { JsonPrimitive(it) } ?: JsonNull) })))

    private fun type(intent: JsonObject?) = assertNotNull(intent).getValue("type")

    @Test
    fun aSplitStoresThePiecesItWasBasedOn() = runTest {
        val first = confirmedSeries()
        val intent = split("2026-12-10", "Tea")
        assertEquals(JsonPrimitive("series_split"), type(intent))
        assertEquals(chain(first, first to 1200), intent?.get("chain"), "without the new piece")
        assertEquals(2, harness.series().size)
    }

    @Test
    fun everyLaterChangeStoresEveryPiece() = runTest {
        val first = confirmedSeries()
        split("2026-12-10", "Tea")
        val second = harness.series().single { it.id != first }.id

        // The first split still waits, so the server has no revision of its piece.
        assertEquals(chain(first, first to 1200, second to null), split("2026-12-14", "Coffee")?.get("chain"))
        val third = harness.series().single { it.id !in setOf(first, second) }.id
        know(second, 1300)

        val stop = intentOf { edit(harness.taskOn("2026-12-17")) { it.copy(repeat = null) } }
        assertEquals(JsonPrimitive("series_stop"), type(stop))
        assertEquals(chain(first, first to 1200, second to 1300, third to null), stop?.get("chain"))

        val restart = intentOf { edit(harness.taskOn("2026-12-17")) { it.copy(repeat = RepeatSchedule(RepeatRule.DAILY)) } }
        assertEquals(JsonPrimitive("series_enable"), type(restart))
        assertEquals(chain(first, first to 1200, second to 1300, third to null), restart?.get("chain"))
        val fourth = harness.series().single { it.id !in setOf(first, second, third) }.id

        val delete = intentOf { assertIs<TaskDeleted>(tasks.deleteTask(harness.taskOn("2026-12-18").id, ChangeScope.THIS_AND_FOLLOWING)) }
        assertEquals(JsonPrimitive("series_delete_following"), type(delete))
        assertEquals(chain(first, first to 1200, second to 1300, third to null, fourth to null), delete?.get("chain"))
    }

    @Test
    fun deletingTheFollowingOnesOfAnUnsplitSeriesStoresItsOnePiece() = runTest {
        val first = confirmedSeries()
        val intent = intentOf { tasks.deleteTask(harness.taskOn("2026-12-12").id, ChangeScope.THIS_AND_FOLLOWING) }
        assertEquals(chain(first, first to 1200), intent?.get("chain"))
    }

    @Test
    fun aNewChainStoresNone() = runTest {
        confirmedSeries()
        val create = intentOf { harness.createWeekly("2026-12-08", title = "Plants") }
        assertEquals(JsonPrimitive("series_create"), type(create))
        assertNull(create?.get("chain"))

        val single = harness.create(harness.draft(title = "Once", due = "2026-12-09"))
        val enable = intentOf { edit(single) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) } }
        assertEquals(JsonPrimitive("series_enable"), type(enable))
        assertNull(enable?.get("chain"))
    }

    @Test
    fun aChangeOfOneOccurrenceStoresNone() = runTest {
        confirmedSeries()
        val task = harness.taskOn("2026-12-10")
        assertNull(intentOf { tasks.editTask(task.id, draftOf(task).copy(title = "Tea"), ChangeScope.THIS_OCCURRENCE, today) })
        val delete = intentOf { tasks.deleteTask(harness.taskOn("2026-12-11").id) }
        assertEquals(JsonPrimitive("task_delete"), type(delete))
        assertNull(delete?.get("chain"))
    }

    /** The stored form is the one the batch builder reads: the newest known revision goes out and the pieces stay here. */
    @Test
    fun theBuilderSendsTheRevisionOfTheStoredPieces() = runTest {
        confirmedSeries()
        database.exec("UPDATE sync_state SET cursor = 1200, data_generation = 1, installation_id = 'device' WHERE id = 1")
        split("2026-12-10", "Tea")
        val builder = RoomBatchBuilder(database, PlannerWriter(database, DataEpochCounter()), RoomConflictStore(database), harness.clock)
        val batch = assertIs<FreezeOutcome.Frozen>(builder.freezeNext(BatchLimits())).batch
        val group = Json.parseToJsonElement(batch.request.body).jsonObject.getValue("changes").jsonArray.single().jsonObject
        val sent = group.getValue("intent").jsonObject
        assertEquals(JsonPrimitive(1200), sent["chainRevision"])
        assertTrue("chain" !in sent)
    }

    @Test
    fun aSeriesThatIsGoneStoresNone() = runTest {
        database.enableCapture()
        val intent = intentOf {
            PlannerWriter(database, DataEpochCounter()).write {
                group(WriteIntent(GroupKind.SERIES, "test", chainOf = "missing"))
                database.exec(database.insertSql("goals", "g", 1))
            }
        }
        assertEquals(setOf("kind", "type"), assertNotNull(intent).keys)
    }
}
