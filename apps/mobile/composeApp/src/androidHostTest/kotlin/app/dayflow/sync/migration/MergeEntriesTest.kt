package app.dayflow.sync.migration

import app.dayflow.data.PlannerWriter
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.RoomConflictStore
import app.dayflow.sync.migration.ui.SetupText
import app.dayflow.sync.push.COMPLETION_CHANGED
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val PLANNED = task("a-planned")
private val BACKLOG = task("a-backlog")
private val SERIES_TASK = task("a-series-task")
private val RUN = RowKey(SyncEntity.GOAL, "a-run")

/** What the user is asked after adding a device's data to an account that has some of it differently (AC-MG3). */
@RunWith(RobolectricTestRunner::class)
class MergeEntriesTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun JsonObject.with(vararg columns: Pair<String, String>) = JsonObject(this + columns.associate { (name, value) -> name to JsonPrimitive(value) })

    private suspend fun MigrationScene.merge(change: suspend () -> Unit = {}) {
        process.confirm(MigrationChoice.MERGE)
        change()
        process.migrations.skipExport()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    /** One of each: exactly one entry per difference, and none about a default category that this device never changed. */
    @Test
    fun eachDifferenceIsAskedOnce() = databases.migration {
        val mine = rows()
        val occurrence = task(checkNotNull(database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '2026-12-21'").single().single()))
        val category = RowKey(SyncEntity.CATEGORY, "a-user")
        val fitness = RowKey(SyncEntity.CATEGORY, "fitness")
        val items = mine.filter { (key, values) -> key.entity == SyncEntity.TASK_ITEM && values["task_id"] == JsonPrimitive(SERIES_TASK.id) }
        assertEquals(2, items.size)
        val moved = mine.filterKeys { it.entity == SyncEntity.TASK_ITEM }.filterValues { it["task_id"] == JsonPrimitive(occurrence.id) }
        fill(
            mine - category - occurrence - items.keys - moved.keys +
                (PLANNED to mine.getValue(PLANNED).with("title" to "Theirs", "completed_at" to "2026-12-20T10:00:00.000Z")) +
                (fitness to mine.getValue(fitness).with("name" to "Sport")) +
                (RowKey(SyncEntity.CATEGORY, "c-theirs") to mine.getValue(category)) +
                (task("their-occurrence") to mine.getValue(occurrence)),
            BACKLOG, SERIES_TASK,
        )
        merge()
        val entries = entries()
        assertEquals(
            setOf(
                listOf(ConflictKind.FIELD, "field_conflict", PLANNED, "title"),
                listOf(ConflictKind.NOTICE, COMPLETION_CHANGED, PLANNED, "completion"),
                listOf(ConflictKind.DELETED, "deleted", BACKLOG, null),
                listOf(ConflictKind.DELETED, "deleted", SERIES_TASK, null),
                listOf(ConflictKind.NOTICE, "name_taken", category, "name"),
                listOf(ConflictKind.COPY, "natural_key_conflict", occurrence, null),
            ),
            entries.map { listOf(it.kind, it.code, it.key, it.unit) }.toSet(),
        )
        assertEquals(6, entries.size)
        val title = entries.single { it.kind == ConflictKind.FIELD }
        assertEquals(mine.getValue(PLANNED)["title"], title.local)
        assertEquals(JsonPrimitive("Theirs"), title.server)
        val lost = entries.single { it.key == SERIES_TASK }.snapshot
        assertEquals(items.keys + SERIES_TASK, lost?.rows?.keys)
        assertEquals(mine.getValue(SERIES_TASK)["title"], lost?.rows?.get(SERIES_TASK)?.get("title"))
        assertEquals("Sport", database.rawRows("SELECT name FROM categories WHERE id = 'fitness'").single().single())
        assertTrue(SERIES_TASK !in rows())
    }

    /** The notice names what is left at every moment: what was decided is no longer there, and what comes later is. */
    @Test
    fun theNoticeCountsWhatIsLeftToDecide() = databases.migration {
        val mine = rows()
        fill(mine + listOf(PLANNED, BACKLOG).associateWith { mine.getValue(it).with("title" to "Theirs") } + (RUN to mine.getValue(RUN).with("name" to "Theirs")))
        merge()
        val store = RoomConflictStore(database)
        val writer = PlannerWriter(database, process.epoch)
        // One that watches, as the card does.
        suspend fun assertSays(text: String) = process.background { process.notices.open.first { open -> SetupText.notice(open.single()).second == text } }
        coroutineScope {
            val seen = ArrayList<String>()
            val watch = launch(Dispatchers.Default) { process.notices.open.collect { open -> synchronized(seen) { seen += SetupText.notice(open.single()).second } } }
            val entries = entries()
            assertEquals(3, entries.size)
            val texts = listOf(
                "3 differences need your decision. Open Sync conflicts below.",
                "2 differences need your decision. Open Sync conflicts below.",
                "1 difference needs your decision. Open Sync conflicts below.",
                "No differences are left to decide.",
            )
            texts.forEachIndexed { index, text ->
                if (index > 0) writer.write(WriteOrigin.REMOTE) { store.close(this, entries[index - 1].id) }
                assertSays(text)
                process.background { while (synchronized(seen) { seen.lastOrNull() } != text) delay(5.milliseconds) }
            }
            // A notice is nothing to decide.
            writer.write(WriteOrigin.REMOTE) { store.put(this, entries[0].copy(id = "later", kind = ConflictKind.NOTICE)) }
            assertSays(texts.last())
            writer.write(WriteOrigin.REMOTE) { store.put(this, entries[0]) }
            assertSays(texts[2])
            watch.cancel()
        }
    }

    /** The user went on with the rows while they were on their way: their last word counts, and it asks once. */
    @Test
    fun whatChangedSinceTheUploadAsksForItself() = databases.migration {
        val mine = rows()
        fill(
            mine + (PLANNED to mine.getValue(PLANNED).with("title" to "Theirs")) + (RUN to mine.getValue(RUN).with("name" to "Theirs")),
            BACKLOG, SERIES_TASK,
        )
        merge {
            process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
            process.edit("UPDATE tasks SET title = 'Kept' WHERE id = 'a-backlog'")
            process.edit("DELETE FROM task_checklist_items WHERE task_id = 'a-series-task'", "DELETE FROM tasks WHERE id = 'a-series-task'")
            process.edit("DELETE FROM goals WHERE id = 'a-run'")
        }
        val entries = entries()
        assertEquals(JsonPrimitive("Mine"), entries.single { it.key == PLANNED }.local)
        assertEquals(JsonPrimitive("Kept"), entries.single { it.key == BACKLOG }.snapshot?.rows?.get(BACKLOG)?.get("title"))
        assertTrue(entries.none { it.key == SERIES_TASK }, "deleted on both sides")
        assertTrue(RUN in rows(), "nobody here has seen the account's version, so it is not deleted")
        assertEquals(1, entries.count { it.key == RUN })
        assertEquals(entries.size, entries.map { it.key to it.unit }.toSet().size)
    }

    /**
     * M18, M19, M31: the account has an earlier state of this planner. The same step taken at another time is no difference,
     * and neither is how far a series was generated. The later mark counts, so what was deleted here does not come back.
     */
    @Test
    fun whatMeansTheSameAsksNothing() {
        for (isScheduleSame in listOf(true, false)) databases.migration {
            database.exec("UPDATE tasks SET completed_at = 1000 WHERE id = 'a-series-task'")
            database.exec("UPDATE task_checklist_items SET checked_at = 1000 WHERE task_id = 'a-series-task'")
            val mine = rows()
            val checked = mine.entries.first { (key, values) -> key.entity == SyncEntity.TASK_ITEM && values["task_id"] == JsonPrimitive(SERIES_TASK.id) }.key
            val series = mine.keys.single { it.entity == SyncEntity.TASK_SERIES }
            assertEquals(JsonPrimitive("2026-12-27"), mine.getValue(series)["generated_through"])
            val later = mine.filter { (key, values) -> key.entity == SyncEntity.TASK && values["occurrence_date"] == JsonPrimitive("2026-12-21") }.keys
            val laterItems = mine.filterValues { values -> later.any { values["task_id"] == JsonPrimitive(it.id) } }.keys
            var account = mine.getValue(series).with("generated_through" to "2026-12-13")
            if (!isScheduleSame) account = account.with("planned_time" to "07:15")
            fill(
                mine - later - laterItems + (series to account) +
                    (SERIES_TASK to mine.getValue(SERIES_TASK).with("completed_at" to "2026-12-08T10:00:00.000Z")) +
                    (checked to mine.getValue(checked).with("checked_at" to "2026-12-08T10:00:00.000Z")),
            )
            merge()
            assertEquals(if (isScheduleSame) emptyList() else listOf<Any?>("recurrence"), entries().map { it.unit })
            assertEquals(if (isScheduleSame) 0 else 1, process.notices.open.first().single().open)
            assertEquals(JsonPrimitive(if (isScheduleSame) "2026-12-27" else "2026-12-13"), live().getValue(series)["generated_through"])
            TaskRepository(database, clock, epoch = process.epoch).prepareOccurrences(LocalDate(2026, 12, 13), LocalDate(2026, 12, 27))
            val days = database.rawRows("SELECT occurrence_date FROM tasks WHERE occurrence_date IS NOT NULL ORDER BY 1").map { it.single() }
            // The account's series has another schedule, so its own mark counts, and no day of it may be missing.
            assertEquals(listOfNotNull("2026-12-07", "2026-12-14".takeIf { !isScheduleSame }, "2026-12-21"), days)
        }
    }

    /** The account holds no link to a task that is gone, and the device shows such an item as one without a link. */
    @Test
    fun aLinkToNothingIsNoDifference() {
        for (isCheckedOff in listOf(false, true)) databases.migration {
            val item = linkToNothing()
            val mine = rows()
            val stored = mine + (item to JsonObject(mine.getValue(item) + ("linked_task_id" to JsonNull)))
            fill(stored)
            merge { if (isCheckedOff) checkOff(item) }
            assertEquals(emptyList(), entries())
            if (isCheckedOff) assertTrue(live().getValue(item)["checked_at"] != JsonNull) else assertEquals(stored, rows())
        }
    }

    /** The task is gone only here, so the account has the link, and the change started from it. */
    @Test
    fun aLinkThatOnlyTheAccountCanFollowStaysWhatAChangeStartedFrom() = databases.migration {
        val item = linkToNothing()
        fill(rows() + (task("a-gone") to rows().getValue(BACKLOG)))
        merge { checkOff(item) }
        assertEquals(emptyList(), entries())
        assertEquals(JsonNull, live().getValue(item)["linked_task_id"])
        assertTrue(live().getValue(item)["checked_at"] != JsonNull)
    }

    /** As the app does it: an item that shows no link gets its own check mark. */
    private suspend fun MigrationScene.checkOff(item: RowKey) =
        process.edit("UPDATE list_items SET checked_at = 5000, linked_task_id = NULL WHERE id = '${item.id}'")

    /** The same data twice, as after a sign-out during the first upload, is no difference at all. */
    @Test
    fun theSameDataAsksNothing() = databases.migration {
        fill(rows())
        val before = rows()
        merge()
        assertEquals(before, rows())
        assertEquals(emptyList(), entries())
        assertEquals(listOf(SyncNotice.Kind.DONE), notices())
    }
}
