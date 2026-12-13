package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/**
 * The week-bounded deadline rule (plan 003 section 9, AC-95, AC-101): [deadlineFitsWeek], the write-boundary
 * [validateTaskDraft] with grandfathering (C-1), the checklist item title rule, and [shiftedReminder] (C-4, AC-109).
 */
class DeadlineRuleTest {
    private fun date(text: String) = LocalDate.parse(text)

    private fun week(day: String) = WeekStart.containing(date(day))

    private fun draft(
        week: WeekStart?,
        due: String?,
        mode: TaskContentMode = TaskContentMode.NOTES,
        checklist: List<ChecklistDraftItem> = emptyList(),
    ) = TaskDraft("Task", TestCategories.RANDOM.id, null, week, due?.let(::date), contentMode = mode, checklist = checklist)

    private fun stored(week: WeekStart?, due: String?) = Task(
        id = TaskId("t"),
        title = "Task",
        categoryId = TestCategories.RANDOM.id,
        notes = null,
        weekStart = week,
        createdAt = kotlin.time.Instant.parse("2026-12-01T08:00:00Z"),
        updatedAt = kotlin.time.Instant.parse("2026-12-01T08:00:00Z"),
        completedAt = null,
        dueDate = due?.let(::date),
    )

    private fun item(title: String) = ChecklistDraftItem(ChecklistItemId.random(), title)

    // deadlineFitsWeek

    @Test
    fun theWeekIsMondayToSundayInclusive() {
        val w = week("2026-12-07")

        assertTrue(w.contains(date("2026-12-07")))
        assertTrue(w.contains(date("2026-12-13")))
        assertFalse(w.contains(date("2026-12-06")), "the Sunday before")
        assertFalse(w.contains(date("2026-12-14")), "the Monday after")
    }

    @Test
    fun mondaySeventhDecemberDoesNotFitTheWeekOf30NovemberButFitsTheWeekOf7December() {
        // The reported regression: a deadline on Mon 7 Dec in the week 30 Nov to 6 Dec.
        assertFalse(deadlineFitsWeek(week("2026-11-30"), date("2026-12-07")))
        assertTrue(deadlineFitsWeek(week("2026-12-07"), date("2026-12-07")))
    }

    @Test
    fun theWeekEdgesAreInclusive() {
        val w = week("2026-11-30")

        assertTrue(deadlineFitsWeek(w, date("2026-11-30")), "Monday")
        assertTrue(deadlineFitsWeek(w, date("2026-12-06")), "Sunday")
        assertFalse(deadlineFitsWeek(w, date("2026-11-29")), "Sunday before")
        assertFalse(deadlineFitsWeek(w, date("2026-12-07")), "Monday after")
    }

    @Test
    fun anInboxTaskOrATaskWithoutADeadlineAlwaysFits() {
        assertTrue(deadlineFitsWeek(null, date("2031-01-01")))
        assertTrue(deadlineFitsWeek(null, null))
        assertTrue(deadlineFitsWeek(week("2026-12-07"), null))
    }

    @Test
    fun theRuleHoldsAcrossAYearBoundary() {
        val w = week("2026-12-28") // 28 Dec 2026 to 3 Jan 2027

        assertTrue(deadlineFitsWeek(w, date("2027-01-03")))
        assertFalse(deadlineFitsWeek(w, date("2027-01-04")))
    }

    // validateTaskDraft: create (no stored task)

    @Test
    fun createRejectsADeadlineOutsideItsWeek() {
        val w = week("2026-11-30")

        assertEquals(
            listOf(TaskInputError.DueOutsideWeek(w, date("2026-12-07"))),
            validateTaskDraft(draft(w, "2026-12-07"), null),
        )
        assertEquals(
            listOf(TaskInputError.DueOutsideWeek(w, date("2026-11-29"))),
            validateTaskDraft(draft(w, "2026-11-29"), null),
        )
    }

    @Test
    fun createAcceptsEveryDayOfTheWeekAndAnyDateInTheInbox() {
        val w = week("2026-11-30")

        (0..6).forEach { offset ->
            val day = date("2026-11-30").plus(offset, DateTimeUnit.DAY)
            assertEquals(emptyList(), validateTaskDraft(draft(w, day.toString()), null), "day $day")
        }
        assertEquals(emptyList(), validateTaskDraft(draft(null, "2031-06-15"), null))
        assertEquals(emptyList(), validateTaskDraft(draft(w, null), null))
    }

    @Test
    fun theErrorsAreOnTheDueDateField() {
        val error = validateTaskDraft(draft(week("2026-11-30"), "2026-12-07"), null).single()

        assertEquals(TaskInputField.DUE_DATE, error.field)
    }

    // validateTaskDraft: edit and grandfathering (C-1, AC-101)

    @Test
    fun anEditThatChangesTheDueDateMustFit() {
        val w = week("2026-12-07")
        val before = stored(w, "2026-12-08")

        assertEquals(emptyList(), validateTaskDraft(draft(w, "2026-12-13"), before))
        assertEquals(
            listOf(TaskInputError.DueOutsideWeek(w, date("2026-12-14"))),
            validateTaskDraft(draft(w, "2026-12-14"), before),
        )
    }

    @Test
    fun anEditThatChangesTheWeekMustFit() {
        val before = stored(week("2026-12-07"), "2026-12-08")
        val next = week("2026-12-14")

        assertEquals(
            listOf(TaskInputError.DueOutsideWeek(next, date("2026-12-08"))),
            validateTaskDraft(draft(next, "2026-12-08"), before),
            "moving the week away from the unchanged deadline is a violation",
        )
        assertEquals(emptyList(), validateTaskDraft(draft(next, null), before), "clearing the deadline resolves it")
        assertEquals(emptyList(), validateTaskDraft(draft(null, "2026-12-08"), before), "the Inbox accepts any date")
    }

    @Test
    fun aGrandfatheredMismatchIsKeptByAnEditThatChangesNeitherWeekNorDueDate() {
        val mismatched = stored(week("2026-11-30"), "2026-12-07")

        assertEquals(emptyList(), validateTaskDraft(draft(week("2026-11-30"), "2026-12-07"), mismatched))
    }

    @Test
    fun aGrandfatheredMismatchStopsBeingKeptOnceTheWeekOrTheDueDateChanges() {
        val oldWeek = week("2026-11-30")
        val mismatched = stored(oldWeek, "2026-12-07")

        assertEquals(
            listOf(TaskInputError.DueOutsideWeek(oldWeek, date("2026-12-08"))),
            validateTaskDraft(draft(oldWeek, "2026-12-08"), mismatched),
            "another date that still misses the week",
        )
        assertEquals(emptyList(), validateTaskDraft(draft(oldWeek, "2026-12-02"), mismatched), "a date inside the week")
        assertEquals(emptyList(), validateTaskDraft(draft(week("2026-12-07"), "2026-12-07"), mismatched), "the week that holds it")
        assertEquals(
            listOf(TaskInputError.DueOutsideWeek(week("2026-12-14"), date("2026-12-07"))),
            validateTaskDraft(draft(week("2026-12-14"), "2026-12-07"), mismatched),
            "another week that still misses the date",
        )
    }

    // validateTaskDraft: checklist items

    @Test
    fun checklistItemsFollowTheTitleRuleAndAreReportedByIndex() {
        val long = "x".repeat(TASK_TITLE_MAX_CODE_POINTS + 1)
        val items = listOf(item("Bread"), item("   "), item(long), item("  ok  "), item(""))

        val errors = validateTaskDraft(draft(null, null, TaskContentMode.CHECKLIST, items), null)

        assertEquals(
            listOf(
                TaskInputError.ChecklistItemBlank(1),
                TaskInputError.ChecklistItemTooLong(2, TASK_TITLE_MAX_CODE_POINTS + 1, TASK_TITLE_MAX_CODE_POINTS),
                TaskInputError.ChecklistItemBlank(4),
            ),
            errors,
        )
        assertTrue(errors.all { it.field == TaskInputField.CHECKLIST })
    }

    @Test
    fun anItemAtTheLimitAfterTrimmingIsAccepted() {
        val atLimit = "  " + "x".repeat(TASK_TITLE_MAX_CODE_POINTS) + "  "

        assertEquals(emptyList(), validateTaskDraft(draft(null, null, TaskContentMode.CHECKLIST, listOf(item(atLimit))), null))
    }

    @Test
    fun theLimitCountsCodePointsNotUtf16Units() {
        val emoji = "😀".repeat(TASK_TITLE_MAX_CODE_POINTS) // 200 code points, 400 UTF-16 units

        assertEquals(emptyList(), validateTaskDraft(draft(null, null, TaskContentMode.CHECKLIST, listOf(item(emoji))), null))
        assertEquals(
            listOf(TaskInputError.ChecklistItemTooLong(0, TASK_TITLE_MAX_CODE_POINTS + 1, TASK_TITLE_MAX_CODE_POINTS)),
            validateTaskDraft(draft(null, null, TaskContentMode.CHECKLIST, listOf(item(emoji + "x"))), null),
        )
    }

    @Test
    fun anEmptyChecklistIsValidAndNotesDraftsStoreNoItemsSoTheirItemsAreNotChecked() {
        assertEquals(emptyList(), validateTaskDraft(draft(null, null, TaskContentMode.CHECKLIST, emptyList()), null))
        assertEquals(emptyList(), validateTaskDraft(draft(null, null, TaskContentMode.NOTES, listOf(item(" "))), null))
    }

    @Test
    fun checklistErrorsComeBeforeDueDateErrors() {
        val w = week("2026-11-30")

        val errors = validateTaskDraft(draft(w, "2026-12-07", TaskContentMode.CHECKLIST, listOf(item(" "))), null)

        assertEquals(listOf(TaskInputField.CHECKLIST, TaskInputField.DUE_DATE), errors.map { it.field })
    }

    // shiftedReminder (C-4, AC-109)

    @Test
    fun theReminderShiftsByTheSameNumberOfDaysAndKeepsItsTime() {
        // Due Thu 3 Dec, reminder Wed 2 Dec 18:00, moved to Thu 10 Dec: reminder Wed 9 Dec 18:00.
        assertEquals(
            LocalDateTime.parse("2026-12-09T18:00"),
            shiftedReminder(LocalDateTime.parse("2026-12-02T18:00"), date("2026-12-03"), date("2026-12-10")),
        )
    }

    @Test
    fun theReminderShiftsBackwardsAndKeepsMinutes() {
        assertEquals(
            LocalDateTime.parse("2026-11-26T07:05"),
            shiftedReminder(LocalDateTime.parse("2026-12-03T07:05"), date("2026-12-10"), date("2026-12-03")),
        )
    }

    @Test
    fun theShiftCrossesMonthAndYearBoundaries() {
        assertEquals(
            LocalDateTime.parse("2027-01-04T09:30"),
            shiftedReminder(LocalDateTime.parse("2026-12-28T09:30"), date("2026-12-29"), date("2027-01-05")),
        )
    }

    @Test
    fun aMoveToTheSameDueDateOrWithoutADueDateLeavesTheReminderAlone() {
        val reminder = LocalDateTime.parse("2026-12-02T18:00")

        assertEquals(reminder, shiftedReminder(reminder, date("2026-12-03"), date("2026-12-03")))
        assertEquals(reminder, shiftedReminder(reminder, null, date("2026-12-10")), "no old deadline")
        assertEquals(reminder, shiftedReminder(reminder, date("2026-12-03"), null), "deadline cleared (D-38)")
    }

    @Test
    fun withoutAReminderNothingIsInvented() {
        assertNull(shiftedReminder(null, date("2026-12-03"), date("2026-12-10")))
    }

    @Test
    fun theShiftKeepsTheOffsetFromTheDeadline() {
        val oldDue = date("2026-12-04")
        val reminder = LocalDateTime.parse("2026-11-29T08:00") // 5 days before
        val newDue = date("2026-12-17")

        val shifted = shiftedReminder(reminder, oldDue, newDue)!!

        assertEquals(reminder.date.daysUntil(oldDue), shifted.date.daysUntil(newDue))
        assertEquals(reminder.time, shifted.time)
    }
}
