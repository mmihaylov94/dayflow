package app.dayflow.live

import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 1 and 2: one device takes a task off its day while the other moves it to another time of that day. */
@RunWith(RobolectricTestRunner::class)
class PlannedDayLiveTest : LiveTest() {
    private suspend fun LiveScene.prepare(): TaskId {
        val task = a.create(draft("Dentist", at = "10:00"))
        a.sync()
        b.sync()
        a.edit(task) { copy(dueDate = null, plannedTime = null) }
        b.edit(task) { copy(plannedTime = time("14:00")) }
        return task
    }

    private suspend fun LiveDevice.day(id: TaskId) = task(id).let { it.dueDate to it.plannedTime }

    @Test
    fun theDeviceThatClearsTheDaySyncsFirst() = live("user1") {
        val task = prepare()
        a.sync()
        b.sync()

        assertNoEntries(a)
        val entry = b.entries().single()
        assertEquals(ConflictKind.FIELD to "schedule", entry.kind to entry.unit)
        converge()
        assertEquals(listOf(null to null, null to null), listOf(a, b).map { it.day(task) })

        b.choose(ConflictAction.KEEP_MINE)
        converge(b, a)
        assertEquals(listOf(MONDAY to time("14:00"), MONDAY to time("14:00")), listOf(a, b).map { it.day(task) })
        assertNoEntries()
    }

    @Test
    fun theDeviceThatChangesTheTimeSyncsFirst() = live("user1") {
        val task = prepare()
        b.sync()
        a.sync()

        assertNoEntries(b)
        val entry = a.entries().single()
        assertEquals(ConflictKind.FIELD to "schedule", entry.kind to entry.unit)
        converge()
        assertEquals(listOf(MONDAY to time("14:00"), MONDAY to time("14:00")), listOf(a, b).map { it.day(task) })

        a.choose(ConflictAction.KEEP_MINE)
        converge()
        assertEquals(listOf(null to null, null to null), listOf(a, b).map { it.day(task) })
        assertNoEntries()
    }
}
