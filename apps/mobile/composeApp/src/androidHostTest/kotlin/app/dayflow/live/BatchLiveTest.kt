package app.dayflow.live

import app.dayflow.data.rawRows
import app.dayflow.sync.SyncTrigger
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A create and its deletion that do not travel together, and a deletion that the server has forgotten. */
@RunWith(RobolectricTestRunner::class)
class BatchLiveTest : LiveTest() {
    private suspend fun LiveDevice.delete(id: TaskId) {
        tick()
        assertIs<TaskDeleted>(tasks.deleteTask(id))
    }

    /** Several batches of offline work; the answer to the create, or to the later deletion, is lost, and the app ends. */
    @Test
    fun aRowCreatedAndDeletedInDifferentBatchesStaysAway() = live("user4") {
        for (lost in listOf("create", "delete")) {
            val brief = a.create(draft("Brief", items = arrayOf("One", "Two")))
            val others = (1..4).map { a.create(draft("Lasting $it, $lost")) }
            others.forEach { a.edit(it) { copy(notes = "Changed") } }
            a.delete(brief)
            val last = a.create(draft("Last, $lost"))
            a.sendAtMost(3)
            a.network.requests.clear()
            a.dieBeforeAnswer { sent -> sent.isPush && sent.operations.any { it.string("kind") == lost && it.string("id") == brief.value } }
            // The other device sees whatever the account has at this moment.
            b.sync()
            assertEquals(lost == "create", b.tasks.getTask(brief) != null)
            a.start()
            a.sync(SyncTrigger.MANUAL)
            val pushes = a.network.pushes
            assertTrue(pushes.size > 3, "${pushes.size} batches")
            val again = pushes.groupBy { it.batchId }.values.single { it.size == 2 }
            assertContentEquals(again[0].bytes, again[1].bytes)
            converge()
            listOf(a, b).forEach { device ->
                assertNull(device.tasks.getTask(brief))
                assertEquals("deleted", device.tombstones().entries.single { it.key.id == brief.value }.value)
                others.forEach { assertEquals("Changed", device.task(it).notes) }
                assertEquals("Last, $lost", device.task(last).title)
            }
            assertNoEntries()
        }
    }

    /** AC-SY9: how far the series was generated outlives the tombstone, for a device that knew the day and one that did not. */
    @Test
    fun aDayDeletedBeforeTheRetentionDoesNotComeBack() = live("user4") {
        val first = a.create(draft("Weekly").copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)))
        val through = MONDAY.plus(20, DateTimeUnit.DAY)
        listOf(a, b).forEach { it.tasks.prepareOccurrences(it.today, through) }
        converge()
        val series = checkNotNull(a.task(first).occurrence).seriesId.value
        suspend fun LiveDevice.dates() = database.rawRows("SELECT occurrence_date FROM tasks WHERE series_id = '$series' ORDER BY occurrence_date").map { it.single() }
        val all = listOf<String?>("2027-01-04", "2027-01-11", "2027-01-18")
        assertEquals(all, a.dates())
        // B is away from here on and still shows the day.
        val gone = TaskId(checkNotNull(a.database.rawRows("SELECT id FROM tasks WHERE series_id = '$series' AND occurrence_date = '2027-01-11'").single().single()))
        a.delete(gone)
        a.sync()

        backend.post("/clock/advance", "days" to 181)
        backend.post("/retention/run")
        assertEquals(0, counts().getValue("entities").jsonObject.getValue("task").jsonObject.getValue("tombstones").count)
        listOf(a, b).forEach { it.clock.advanceBy(181.days) }
        b.network.requests.clear()
        a.sync(SyncTrigger.MANUAL)
        b.sync(SyncTrigger.MANUAL)
        assertEquals(1, b.network.requests.count { it.path.startsWith("/v1/sync/snapshot") }, "B is behind the retention")
        val new = join(device("N"))
        listOf(a, b, new).forEach { device ->
            device.tasks.prepareOccurrences(MONDAY, through.plus(7, DateTimeUnit.DAY))
            assertEquals(all - "2027-01-11" + "2027-01-25", device.dates(), device.name)
        }
        converge()
        new.sync()
        assertEquals(b.dates(), new.dates())
        assertNoEntries(a, b, new)
        assertConverged(a, b, new)
    }
}
