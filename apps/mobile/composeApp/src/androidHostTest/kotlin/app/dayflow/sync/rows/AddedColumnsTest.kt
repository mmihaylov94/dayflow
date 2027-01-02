package app.dayflow.sync.rows

import app.dayflow.data.TestDatabases
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rules.changedUnits
import app.dayflow.sync.wire.completed
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Goals written before 3.1.0 gave them more columns: sent without them, and read with their defaults. */
@RunWith(RobolectricTestRunner::class)
class AddedColumnsTest {
    private val databases = TestDatabases()
    private val later = mapOf("status" to "active", "description" to null, "plan" to null, "start_date" to null, "target_date" to null)
    private val current = live(GOAL, 5).values
    private val old = JsonObject(current - later.keys)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    @Test
    fun anOldImageIsSentWithoutTheColumnsItNeverHad() {
        val image = checkNotNull(storedOf(SyncEntity.GOAL, current))
        assertEquals(current, wireOf(SyncEntity.GOAL, image))
        assertEquals(old, wireOf(SyncEntity.GOAL, image - later.keys))
        // Only these may be missing. Any other column is sent as it always was.
        assertEquals(json(null), wireOf(SyncEntity.GOAL, image - "unit")["unit"])
    }

    @Test
    fun anOldRowIsReadWithTheDefaults() {
        assertEquals(storedOf(SyncEntity.GOAL, current), storedOf(SyncEntity.GOAL, old))
        assertEquals(current, old.completed(SyncEntity.GOAL))
        assertEquals(json("paused"), JsonObject(old + ("status" to json("paused"))).completed(SyncEntity.GOAL)["status"])
        assertSame(current, current.completed(SyncEntity.GOAL))
        assertNull(storedOf(SyncEntity.GOAL, JsonObject(old - "kind")), "every other column is needed")
        assertEquals(old - "kind" + later.mapValues { json(it.value) }, JsonObject(old - "kind").completed(SyncEntity.GOAL).toMap())
    }

    @Test
    fun aMissingColumnIsNoDifference() {
        assertEquals(emptyMap(), changedUnits(SyncEntity.GOAL, old, current))
        assertEquals(emptyMap(), changedUnits(SyncEntity.GOAL, current, old))
        val dated = JsonObject(current + ("target_date" to json("2027-03-01")))
        fun dates(target: String?) = values("start_date" to null, "target_date" to target)
        assertEquals(mapOf("dates" to UnitChange(dates(null), dates("2027-03-01"))), changedUnits(SyncEntity.GOAL, old, dated))
    }

    @Test
    fun aServerRowWithoutThemIsStoredWithTheDefaults() = runBlocking {
        val device = RowWriterHarness.open(databases)
        device.apply(ServerRow.Live(GOAL, 5, JsonObject(old + ("name" to json("Elsewhere")))))
        val stored = assertNotNull(device.row(GOAL)).values
        assertEquals("Elsewhere", stored["name"])
        assertEquals(later, stored.filterKeys { it in later })
    }
}
