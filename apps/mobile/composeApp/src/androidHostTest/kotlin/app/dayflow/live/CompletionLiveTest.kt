package app.dayflow.live

import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.resolveReminderInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Scenarios 21 and 24: completion on both devices, and what it means for reminders. */
@RunWith(RobolectricTestRunner::class)
class CompletionLiveTest : LiveTest() {
    private suspend fun LiveDevice.complete(id: TaskId) {
        tick()
        assertIs<TaskUpdated>(tasks.completeTask(id, OpenSubtaskChoice.COMPLETE_ALL))
    }

    private suspend fun LiveDevice.reopen(id: TaskId) {
        tick()
        assertIs<TaskUpdated>(tasks.reopenTask(id))
    }

    /** Alone, and with subtasks, which makes it a group. */
    @Test
    fun aCompletionOnBothDevicesIsOne() = live("user5") {
        val plain = a.create(draft("Call"))
        val grouped = a.create(draft("Shop", items = arrayOf("Milk", "Bread")))
        converge()

        b.clock.advanceBy(3.hours)
        listOf(a, b).forEach { device -> listOf(plain, grouped).forEach { device.complete(it) } }
        val first = listOf(plain, grouped).map { a.task(it).completedAt }
        converge()

        listOf(a, b).forEach { device -> assertEquals(first, listOf(plain, grouped).map { device.task(it).completedAt }, device.name) }
        assertNoEntries()
    }

    /** The other device's completion arrives while this one's waits (slice S4b's open question). */
    @Test
    fun aCompletionMadeWhileTheOtherArrivesIsOne() = live("user5") {
        val task = a.create(draft("Pay", items = arrayOf("Rent", "Power")))
        converge()
        a.complete(task)
        a.sync()

        b.clock.advanceBy(3.hours)
        var isDone = false
        b.network.onRequest = {
            if (!it.isPush && !isDone) {
                isDone = true
                b.complete(task)
            }
            null
        }
        converge(b, a)
        assertTrue(isDone)
        assertEquals(a.task(task).completedAt, b.task(task).completedAt)

        b.reopen(task)
        converge(b, a)
        assertFalse(a.task(task).isCompleted)
        assertNoEntries()
    }

    @Test
    fun aCompletionAgainstAReopenIsANoticeWithTheOppositeAction() = live("user5") {
        val plain = a.create(draft("Post"))
        val grouped = a.create(draft("Pack up", items = arrayOf("Box", "String")))
        listOf(plain, grouped).forEach { a.complete(it) }
        converge()

        for (task in listOf(plain, grouped)) {
            a.reopen(task)
            a.sync()
            b.reopen(task)
            b.complete(task)
            b.sync()
            converge()
            assertEquals(listOf(false, false), listOf(a, b).map { it.task(task).isCompleted })
            assertNoEntries(a)
            val entry = b.entries().single()
            assertEquals(ConflictKind.NOTICE to "completion_changed", entry.kind to entry.code)

            b.choose(ConflictAction.COMPLETE_AGAIN, OpenSubtaskChoice.COMPLETE_ALL)
            converge(b, a)
            assertEquals(listOf(true, true), listOf(a, b).map { it.task(task).isCompleted })
            assertNoEntries()
        }
    }

    /** Up to the record of the alarms that are set; that they fire needs Android. */
    @Test
    fun aCompletionElsewhereEndsTheReminder() = live("user5") {
        val nine = LocalDateTime(2027, 1, 6, 9, 0)
        val task = a.create(draft("Medicine").copy(reminderAt = nine))
        converge()
        assertEquals(nine, b.reminders.scheduled()[task])

        a.complete(task)
        a.sync()
        val before = b.remindersChecked
        b.sync()
        assertEquals(before + 1, b.remindersChecked)
        assertFalse(task in b.reminders.scheduled())
        assertConverged(a, b)

        val unchanged = b.remindersChecked
        b.sync()
        assertEquals(unchanged, b.remindersChecked, "a run without news checks nothing")
    }

    @Test
    fun aReminderKeepsItsLocalTimeInAnotherZone() = live("user5") {
        val nine = LocalDateTime(2027, 1, 6, 9, 0)
        val task = a.create(draft("Water the plants").copy(reminderAt = nine))
        converge()
        val here = assertNotNull(a.task(task).reminderAt).resolveReminderInstant(TimeZone.of("Pacific/Auckland"))
        val there = assertNotNull(b.task(task).reminderAt).resolveReminderInstant(TimeZone.of("America/New_York"))
        assertEquals(nine, b.task(task).reminderAt)
        assertEquals(18.hours, there - here, "each at nine by its own clock")

        b.edit(task) { copy(reminderAt = LocalDateTime(2027, 1, 6, 7, 30)) }
        converge(b, a)
        assertEquals(LocalDateTime(2027, 1, 6, 7, 30), a.task(task).reminderAt)
        assertNoEntries()
    }
}
