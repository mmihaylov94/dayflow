package app.dayflow.live

import app.dayflow.sync.RunOutcome
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rules.text
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 22 and 23: the server cannot say any more what changed, so the device starts again and keeps its work. */
@RunWith(RobolectricTestRunner::class)
class ResetLiveTest : LiveTest() {
    // Its own name, because the account keeps what an earlier run left.
    private val changed = "Changed by B ${Uuid.random()}"

    private suspend fun LiveDevice.delete(id: TaskId) {
        tick()
        assertIs<TaskDeleted>(tasks.deleteTask(id))
    }

    private fun LiveDevice.snapshots() = network.requests.count { it.path.startsWith("/v1/sync/snapshot") }

    @Test
    fun aDeviceThatWasAwayTooLongStartsAgainAndKeepsItsWork() = live("workspace") {
        val edited = a.create(draft("Edited there"))
        val deleted = a.create(draft("Deleted there"))
        val untouched = a.create(draft("Forgotten"))
        val unwanted = a.create(draft("Unwanted"))
        converge()

        // B is away. It changes a task, makes one and deletes one, and it changes a task that A deletes.
        b.edit(edited) { copy(notes = "From B") }
        b.edit(deleted) { copy(title = changed) }
        val made = b.create(draft("Made by B", items = arrayOf("One", "Two")))
        b.delete(unwanted)
        a.edit(edited) { copy(title = "Edited by A") }
        listOf(deleted, untouched).forEach { a.delete(it) }
        a.sync()
        assertTrue(a.tombstones().keys.map { it.id }.containsAll(listOf(deleted.value, untouched.value)))

        // Half a year later, for everybody.
        backend.post("/clock/advance", "days" to 181)
        listOf(a, b).forEach { it.clock.advanceBy(181.days) }
        backend.post("/retention/run")
        assertEquals(0, counts().getValue("entities").jsonObject.getValue("task").jsonObject.getValue("tombstones").count)

        b.network.requests.clear()
        b.sync()
        assertEquals(1, b.snapshots(), "the server asked for a reset")
        listOf(untouched, deleted, unwanted).forEach { assertNull(b.tasks.getTask(it)) }
        assertEquals("Edited by A" to "From B", b.task(edited).let { it.title to it.notes })
        assertEquals(listOf("One", "Two"), b.titles(made))
        val entry = b.entries().single()
        assertEquals(ConflictKind.DELETED to deleted.value, entry.kind to entry.key.id)
        assertEquals(changed, assertNotNull(entry.snapshot).rows.getValue(entry.key).text("title"))
        assertConverged(b)

        // A was never too far behind for the server, and has forgotten the same tombstones by itself.
        a.network.requests.clear()
        a.sync()
        assertEquals(0, a.snapshots())
        assertEquals(setOf(unwanted.value), a.tombstones().keys.map { it.id }.toSet())
        assertConverged(a, b)

        b.choose(ConflictAction.RESTORE)
        converge(b, a)
        assertEquals(1, a.rows().values.count { it.text("title") == changed })
        assertNoEntries()
    }

    /** As after a restore into the account on another device, but without changing a row. */
    @Test
    fun anotherDataGenerationStartsAgainAndKeepsTheWork() = live("user6") {
        val edited = a.create(draft("Paint"))
        val unwanted = a.create(draft("Unwanted"))
        val gone = a.create(draft("Gone"))
        converge()

        // The server has this one, but B does not know that.
        val sent = b.create(draft("Sent", items = arrayOf("One")))
        backend.post("/sync/drop-response", "email" to persona.email, "installationId" to b.installationId)
        assertEquals(RunOutcome.OFFLINE, b.run())
        b.edit(sent) { copy(title = "Sent and changed", checklist = checklist + subtask("Two")) }
        b.edit(edited) { copy(notes = "From B") }
        val made = b.create(draft("Made by B"))
        b.delete(unwanted)
        a.edit(edited) { copy(title = "Painted by A") }
        a.delete(gone)
        a.sync()

        val before = counts().string("dataGeneration").toInt()
        backend.post("/generation/raise", "email" to persona.email)
        b.clock.advanceBy(1.minutes)
        b.network.requests.clear()
        b.sync()
        assertEquals(1, b.snapshots())
        val refused = b.network.requests.first()
        assertTrue(refused.isPush, "the frozen batch went first and was refused")
        val replayed = b.network.pushes.drop(1)
        assertTrue(replayed.none { it.batchId == refused.batchId })
        // The server may have had a create before, so it comes with what it was. This one is new.
        val create = replayed.flatMap { it.operations }.single { it["id"]?.jsonPrimitive?.content == made.value }
        assertTrue("base" in create && "values" in create, "${create.keys}")
        assertEquals("Painted by A" to "From B", b.task(edited).let { it.title to it.notes })
        assertEquals("Sent and changed" to listOf("One", "Two"), b.task(sent).title to b.titles(sent))
        listOf(unwanted, gone).forEach { assertNull(b.tasks.getTask(it)) }

        a.network.requests.clear()
        a.sync()
        assertEquals(1, a.snapshots())
        converge()
        assertEquals(before + 1, counts().string("dataGeneration").toInt())
        assertEquals("Made by B", a.task(made).title)
        assertEquals(listOf("One", "Two"), a.titles(sent))
        assertNoEntries()
    }
}
