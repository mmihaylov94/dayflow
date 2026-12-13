package app.dayflow.planner

import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskPriority
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** [cloneFields] (AC-TA8 to AC-TA10): what a task clone copies and what it resets. Pure; no ViewModel. */
class CloneFieldsTest {

    private val thisWeek = week("2026-12-07")
    private val day = LocalDate.parse("2026-12-10")
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")

    private fun ids(): () -> ChecklistItemId {
        var n = 0
        return { ChecklistItemId("new-${++n}") }
    }

    @Test
    fun aNotesTaskCopiesItsContentWeekPlannedDayTimeAndPriority() {
        val task = testTask(
            "n",
            title = "Water plants",
            category = TestCategories.FITNESS,
            weekStart = thisWeek,
            notes = "Back garden",
            dueDate = day,
            priority = TaskPriority.HIGH,
            plannedTime = LocalTime(18, 30),
        )

        val fields = cloneFields(task, emptyList(), ids())

        assertEquals("Water plants", fields.title)
        assertEquals(TestCategories.FITNESS.id, fields.category)
        assertEquals("Back garden", fields.notes)
        assertEquals(thisWeek, fields.week)
        assertEquals(day, fields.dueDate)
        assertEquals(LocalTime(18, 30), fields.plannedTime)
        assertEquals(TaskPriority.HIGH, fields.priority)
        assertEquals(TaskContentMode.NOTES, fields.contentMode)
        assertEquals(emptyList(), fields.subtasks)
    }

    @Test
    fun aBacklogTaskClonesToTheBacklog() {
        val fields = cloneFields(testTask("b", weekStart = null), emptyList(), ids())

        assertNull(fields.week)
        assertNull(fields.dueDate)
        assertNull(fields.plannedTime)
    }

    @Test
    fun aPlannedTimeWithoutAPlannedDayIsNotCopied() {
        val task = testTask("t", weekStart = thisWeek, dueDate = null, plannedTime = LocalTime(9, 0))

        assertNull(cloneFields(task, emptyList(), ids()).plannedTime)
    }

    @Test
    fun theReminderIsResetAndTheRepeatIsNone() {
        val task = testTask(
            "r",
            weekStart = thisWeek,
            dueDate = day,
            reminderAt = LocalDateTime.parse("2026-12-10T08:00"),
        )

        val fields = cloneFields(task, emptyList(), ids())

        assertNull(fields.reminderAt)
        assertNull(fields.repeat)
        assertEquals(emptySet(), fields.weekdays)
        assertEquals(RepeatEndKind.NEVER, fields.repeatEndKind)
        assertNull(fields.repeatUntil)
        assertEquals("", fields.repeatCountText)
    }

    @Test
    fun aRecurringOccurrenceClonesToAnIndependentTaskWithNoRepeat() {
        val occurrence = testTask(
            "o",
            title = "Stretch",
            weekStart = thisWeek,
            dueDate = day,
            occurrence = Occurrence(SeriesId("series-o"), day, RepeatRule.WEEKLY, null),
        )

        val fields = cloneFields(occurrence, emptyList(), ids())

        assertNull(fields.repeat, "the clone repeats nothing")
        assertEquals(RepeatEndKind.NEVER, fields.repeatEndKind)
        assertEquals("Stretch", fields.title)
        assertEquals(day, fields.dueDate)
    }

    @Test
    fun aChecklistTaskCopiesItsSubtaskTitlesInPositionOrderWithNewIdsAndNoTemplateSource() {
        val task = testTask("c", title = "Pack", weekStart = thisWeek)
            .copy(contentMode = TaskContentMode.CHECKLIST, notes = null)
        val stored = listOf(
            testChecklistItem("x3", "Adapter", position = 2),
            testChecklistItem("x1", "Passport", position = 0, checkedAt = ticked, checkedByCompletion = true),
            testChecklistItem("x2", "Charger", position = 1, sourceListId = "list", sourceItemId = "item"),
        )

        val fields = cloneFields(task, stored, ids())

        assertEquals(TaskContentMode.CHECKLIST, fields.contentMode)
        assertEquals("", fields.notes)
        assertEquals(listOf("Passport", "Charger", "Adapter"), fields.subtasks.map { it.title })
        assertEquals(listOf("new-1", "new-2", "new-3"), fields.subtasks.map { it.id.value })
        assertTrue(fields.subtasks.none { it.id.value in setOf("x1", "x2", "x3") }, "no stored identity is reused")
        assertTrue(fields.subtasks.all { it.sourceListId == null && it.sourceItemId == null })
    }

    @Test
    fun aClonedChecklistHoldsNoTicksBecauseADraftItemCarriesNone() {
        val task = testTask("c", weekStart = thisWeek).copy(contentMode = TaskContentMode.CHECKLIST)
        val stored = listOf(testChecklistItem("x1", "Done", checkedAt = ticked), testChecklistItem("x2", "Open", position = 1))

        val fields = cloneFields(task, stored, ids())

        // A ChecklistDraftItem has no tick field: the copy can only be unchecked when saved.
        assertEquals(listOf("Done", "Open"), fields.subtasks.map { it.title })
    }

    @Test
    fun aNotesTaskIgnoresAnyStoredChecklistRows() {
        val task = testTask("n", weekStart = thisWeek, notes = "Plain")

        val fields = cloneFields(task, listOf(testChecklistItem("x1", "Stray")), ids())

        assertEquals(emptyList(), fields.subtasks)
        assertEquals("Plain", fields.notes)
    }

    @Test
    fun cloningTwiceGivesDifferentIdsWithTheDefaultGenerator() {
        val task = testTask("c", weekStart = thisWeek).copy(contentMode = TaskContentMode.CHECKLIST)
        val stored = listOf(testChecklistItem("x1", "Bread"))

        val first = cloneFields(task, stored)
        val second = cloneFields(task, stored)

        assertTrue(first.subtasks.single().id != second.subtasks.single().id)
        assertTrue(first.subtasks.single().id.value != "x1")
    }
}
