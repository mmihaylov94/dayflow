package app.dayflow.data

import app.dayflow.task.DeadlineChoice
import app.dayflow.task.ChangeScope
import app.dayflow.task.ReconcileReason
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.planReminders
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Reminders on recurring series (AC-46, AC-51; C-1, C-2, C-8, C-14): the template of offset and time, how each scope
 * treats it, the six-day window, restart, adopted rows, catch-up rows and the daily-wake query.
 *
 * Fixture: a weekly Friday series "Water plants" created on Fri 11 Dec 2026 with a reminder the evening before
 * (offset -1 day, 18:30), generated through Fri 8 Jan 2027: rows due 11, 18 and 25 Dec and 1 and 8 Jan.
 */
@RunWith(RobolectricTestRunner::class)
class TaskSeriesReminderTest {

    private val harness = RepositoryHarness() // clock: Sat 5 Dec 2026
    private val repository get() = harness.repository

    private val original = mapOf(
        "2026-12-11" to "2026-12-10T18:30",
        "2026-12-18" to "2026-12-17T18:30",
        "2026-12-25" to "2026-12-24T18:30",
        "2027-01-01" to "2026-12-31T18:30",
        "2027-01-08" to "2027-01-07T18:30",
    )

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private suspend fun fixture(reminder: String? = "2026-12-10T18:30"): Task {
        val first = harness.create(harness.reminderDraft(reminder, due = "2026-12-11", repeat = RepeatRule.WEEKLY))
        harness.prepare("2026-12-05", "2027-01-08")
        return first
    }

    /** Reminder of every stored occurrence by due date. */
    private suspend fun reminders(): Map<String, String?> {
        val pairs = harness.tasks("2026-11-01", "2027-03-01").map { it.dueDate.toString() to it.reminderAt?.toString() }
        assertEquals(pairs.map { it.first }.distinct(), pairs.map { it.first }, "a due date has two rows: $pairs")
        return pairs.toMap()
    }

    private suspend fun row(due: String): Task = harness.taskOn(due)

    private suspend fun edit(task: Task, scope: ChangeScope, change: (TaskDraft) -> TaskDraft) =
        repository.editTask(task.id, change(draftOf(task)), scope, harness.clock.today())

    private suspend fun templates() = harness.rawTemplates().values.toSet()

    private val evening = RawTemplate(-1, "18:30")

    // The template and the rows it generates (AC-51)

    @Test
    fun aRepeatingTaskStoresATemplateAndGeneratedRowsGetIt() = runTest {
        val first = fixture()

        assertEquals(setOf(evening), templates())
        assertEquals(at("2026-12-10T18:30"), first.reminderAt)
        assertEquals(original, reminders())
        assertEquals(1, harness.series().size)
    }

    @Test
    fun theOffsetIsRelativeToEachDueDate() = runTest {
        harness.create(harness.reminderDraft("2026-12-29T07:05", due = "2027-01-02", repeat = RepeatRule.WEEKLY, week = weekOf("2026-12-28")))
        harness.prepare("2026-12-29", "2027-01-30")

        assertEquals(
            mapOf(
                "2027-01-02" to "2026-12-29T07:05",
                "2027-01-09" to "2027-01-05T07:05",
                "2027-01-16" to "2027-01-12T07:05",
                "2027-01-23" to "2027-01-19T07:05",
                "2027-01-30" to "2027-01-26T07:05",
            ),
            reminders(),
        )
        assertEquals(setOf(RawTemplate(-4, "07:05")), templates())
    }

    @Test
    fun aDailySeriesGivesEveryDayItsReminderAtTheSameTime() = runTest {
        harness.create(harness.reminderDraft("2026-12-11T08:00", due = "2026-12-11", repeat = RepeatRule.DAILY))
        harness.prepare("2026-12-11", "2026-12-14")

        // Plan revision 003 section A: created on Sat 5 Dec for the week of 7 Dec, the series starts on Mon 7 Dec and its
        // first week is generated at once, each day with its own reminder.
        assertEquals(
            mapOf(
                "2026-12-07" to "2026-12-07T08:00",
                "2026-12-08" to "2026-12-08T08:00",
                "2026-12-09" to "2026-12-09T08:00",
                "2026-12-10" to "2026-12-10T08:00",
                "2026-12-11" to "2026-12-11T08:00",
                "2026-12-12" to "2026-12-12T08:00",
                "2026-12-13" to "2026-12-13T08:00",
                "2026-12-14" to "2026-12-14T08:00",
            ),
            reminders(),
        )
        assertEquals(setOf(RawTemplate(0, "08:00")), templates())
    }

    @Test
    fun aReminderAfterTheDueDateIsAPositiveOffset() = runTest {
        harness.create(harness.reminderDraft("2026-12-13T09:15", due = "2026-12-11", repeat = RepeatRule.WEEKLY))
        harness.prepare("2026-12-05", "2026-12-25")

        assertEquals(setOf(RawTemplate(2, "09:15")), templates())
        assertEquals("2026-12-27T09:15", reminders()["2026-12-25"])
    }

    @Test
    fun aSeriesWithoutAReminderHasNoTemplateAndNoReminders() = runTest {
        fixture(reminder = null)

        assertEquals(setOf(RawTemplate(null, null)), templates())
        assertTrue(reminders().values.all { it == null })
        assertEquals(emptyList(), repository.reminderCandidates())
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-05")))
    }

    @Test
    fun theTemplateSurvivesReopeningAndKeepsGeneratingTheSameWay() = runTest {
        fixture()

        harness.reopen()
        harness.prepare("2026-12-12", "2027-01-22")

        assertEquals(
            original + mapOf("2027-01-15" to "2027-01-14T18:30", "2027-01-22" to "2027-01-21T18:30"),
            reminders(),
        )
    }

    // The window (AC-46)

    @Test
    fun sixDayOffsetsAreAcceptedAndSevenIsRejectedBeforeWriting() = runTest {
        harness.create(harness.reminderDraft("2026-12-14T07:05", due = "2026-12-20", repeat = RepeatRule.WEEKLY)) // -6
        harness.create(harness.reminderDraft("2026-12-26T23:59", due = "2026-12-20", repeat = RepeatRule.WEEKLY, title = "After")) // +6
        assertEquals(setOf(RawTemplate(-6, "07:05"), RawTemplate(6, "23:59")), templates())
        val before = harness.rawSnapshot()
        var idCalls = 0
        harness.idFactory = { idCalls++; TaskId.random() }

        assertFailsWith<IllegalArgumentException> {
            repository.createTask(harness.reminderDraft("2026-12-13T07:05", due = "2026-12-20", repeat = RepeatRule.WEEKLY), harness.clock.today(), TaskId.random()) // -7
        }
        assertFailsWith<IllegalArgumentException> {
            repository.createTask(harness.reminderDraft("2026-12-27T07:05", due = "2026-12-20", repeat = RepeatRule.DAILY), harness.clock.today(), TaskId.random()) // +7
        }

        assertEquals(before, harness.rawSnapshot())
        assertEquals(0, idCalls, "no id was generated, so nothing was started")
    }

    @Test
    fun aOneOffTaskIsNotSubjectToTheWindow() = runTest {
        val task = harness.create(harness.reminderDraft("2027-02-01T07:05", due = "2026-12-20"))

        assertEquals(at("2027-02-01T07:05"), task.reminderAt)
        assertEquals(emptyMap(), harness.rawTemplates())
    }

    @Test
    fun addingARepeatToAOneOffTakesItsReminderAsTemplate() = runTest {
        val task = harness.create(harness.reminderDraft("2026-12-09T09:00", due = "2026-12-11"))

        val saved = assertIs<TaskUpdated>(edit(task, ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }).task
        harness.prepare("2026-12-05", "2026-12-25")

        assertEquals(at("2026-12-09T09:00"), saved.reminderAt)
        assertEquals(setOf(RawTemplate(-2, "09:00")), templates())
        assertEquals("2026-12-16T09:00", reminders()["2026-12-18"])
        assertEquals("2026-12-23T09:00", reminders()["2026-12-25"])
    }

    @Test
    fun addingARepeatBeyondTheWindowIsRejectedNothingChanges() = runTest {
        val task = harness.create(harness.reminderDraft("2026-12-01T09:00", due = "2026-12-11"))
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> { edit(task, ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) } }

        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun thisAndFollowingBeyondTheWindowIsRejectedNothingChanges() = runTest {
        fixture()
        val target = row("2026-12-25")
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> {
            edit(target, ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2026-12-01T07:00")) }
        }
        assertFailsWith<IllegalArgumentException> {
            edit(target, ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2027-01-02T07:00")) } // +8
        }

        assertEquals(before, harness.rawSnapshot())
    }

    // Scopes

    @Test
    fun thisOccurrenceChangesOnlyThatRowsReminder() = runTest {
        fixture()

        val saved = assertIs<TaskUpdated>(
            edit(row("2026-12-18"), ChangeScope.THIS_OCCURRENCE) { it.copy(reminderAt = at("2027-02-01T08:00")) },
        ).task
        harness.prepare("2026-12-05", "2027-01-22")

        assertEquals(at("2027-02-01T08:00"), saved.reminderAt)
        assertEquals(
            original + mapOf(
                "2026-12-18" to "2027-02-01T08:00",
                "2027-01-15" to "2027-01-14T18:30",
                "2027-01-22" to "2027-01-21T18:30",
            ),
            reminders(),
        )
        assertEquals(setOf(evening), templates())
        assertEquals(1, harness.series().size, "no split")
    }

    @Test
    fun thisAndFollowingGivesLaterRowsTheNewOffsetAndTime() = runTest {
        fixture()

        val saved = assertIs<TaskUpdated>(
            edit(row("2026-12-25"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2026-12-25T07:15")) },
        ).task

        assertEquals(at("2026-12-25T07:15"), saved.reminderAt)
        assertEquals(
            mapOf(
                "2026-12-11" to "2026-12-10T18:30",
                "2026-12-18" to "2026-12-17T18:30",
                "2026-12-25" to "2026-12-25T07:15",
                "2027-01-01" to "2027-01-01T07:15",
                "2027-01-08" to "2027-01-08T07:15",
            ),
            reminders(),
        )
        assertEquals(setOf(evening, RawTemplate(0, "07:15")), templates(), "the earlier piece keeps its template")
        harness.prepare("2026-12-12", "2027-01-22")
        assertEquals("2027-01-15T07:15", reminders()["2027-01-15"], "later generation uses the new template")
        harness.assertChainInvariant("after the reminder split")
    }

    @Test
    fun removingTheReminderThisAndFollowingClearsLaterOnes() = runTest {
        fixture()

        edit(row("2026-12-25"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = null) }
        harness.prepare("2026-12-12", "2027-01-22")

        val after = reminders()
        assertEquals(original.getValue("2026-12-11"), after["2026-12-11"])
        assertEquals(original.getValue("2026-12-18"), after["2026-12-18"])
        assertTrue(after.filterKeys { it >= "2026-12-25" }.values.all { it == null }, "later occurrences have no reminder: $after")
        assertEquals(setOf(evening, RawTemplate(null, null)), templates())
        assertFalse(repository.hasActiveReminderTemplate(date("2027-01-01")))
    }

    @Test
    fun aDeadlineOnlySplitKeepsTheOldTemplateAndRowReminder() = runTest {
        fixture() // C-2
        val target = row("2026-12-25")

        val saved = assertIs<TaskUpdated>(
            edit(target, ChangeScope.THIS_AND_FOLLOWING) { it.copy(dueDate = date("2026-12-26")) },
        ).task
        harness.prepare("2026-12-12", "2027-01-30")

        assertEquals(date("2026-12-26"), saved.dueDate)
        assertEquals(at("2026-12-24T18:30"), saved.reminderAt, "the edited row keeps its stored reminder, it is not recomputed")
        assertEquals(
            mapOf(
                "2026-12-11" to "2026-12-10T18:30",
                "2026-12-18" to "2026-12-17T18:30",
                "2026-12-26" to "2026-12-24T18:30",
                "2027-01-02" to "2027-01-01T18:30",
                "2027-01-09" to "2027-01-08T18:30",
                "2027-01-16" to "2027-01-15T18:30",
                "2027-01-23" to "2027-01-22T18:30",
                "2027-01-30" to "2027-01-29T18:30",
            ),
            reminders(),
        )
        assertEquals(setOf(evening), templates(), "both pieces carry the old template")
        assertEquals(2, harness.series().size)
        harness.assertChainInvariant("after the deadline-only split")
    }

    @Test
    fun aDeadlineMovedBeyondTheWindowIsNotRejected() = runTest {
        fixture()

        // The unchanged reminder (24 Dec) is now 12 days before the new due date, but it does not become a template.
        val saved = assertIs<TaskUpdated>(
            edit(row("2026-12-25"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(dueDate = date("2027-01-05"), weekStart = weekOf("2027-01-05")) },
        ).task

        assertEquals(date("2027-01-05"), saved.dueDate)
        assertEquals(at("2026-12-24T18:30"), saved.reminderAt)
        assertEquals(setOf(evening), templates())
    }

    @Test
    fun aTitleOnlySplitRegeneratesLaterRowsFromTheOldTemplate() = runTest {
        fixture()
        edit(row("2027-01-01"), ChangeScope.THIS_OCCURRENCE) { it.copy(reminderAt = at("2027-01-01T06:00")) }
        assertEquals("2027-01-01T06:00", reminders()["2027-01-01"])

        edit(row("2026-12-18"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(title = "Garden watering") }

        assertEquals(setOf(evening), templates(), "the reminder did not change, so both pieces carry the old template")
        assertEquals(original, reminders(), "an individually edited later row counts as changed (U-2) and is replaced from the template")
    }

    // Restart (R1-3: the new piece takes the row's own reminder as its template, as for a task that never had a series)

    private suspend fun stoppedAtDec18(): Task {
        fixture()
        edit(row("2026-12-18"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(repeat = null) }
        return row("2026-12-18")
    }

    @Test
    fun stoppingTheSeriesRemovesLaterReminders() = runTest {
        stoppedAtDec18()

        assertEquals(original.filterKeys { it <= "2026-12-18" }, reminders())
        assertEquals(setOf("2026-12-10T18:30", "2026-12-17T18:30"), repository.reminderCandidates().map { it.reminderAt.toString() }.toSet())
    }

    @Test
    fun restartingWithTheReminderUnchangedTakesTheRowsReminderAsTheTemplate() = runTest {
        val stopped = stoppedAtDec18()

        assertIs<TaskUpdated>(edit(stopped, ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) })
        harness.prepare("2026-12-18", "2027-01-08")

        assertEquals(original, reminders())
        assertEquals(setOf(evening), templates())
        harness.assertChainInvariant("after the restart")
    }

    @Test
    fun restartingWithAnEditedReminderTakesTheNewTemplate() = runTest {
        val stopped = stoppedAtDec18()

        assertIs<TaskUpdated>(
            edit(stopped, ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), reminderAt = at("2026-12-18T09:00")) },
        )
        harness.prepare("2026-12-18", "2027-01-08")

        assertEquals(
            mapOf(
                "2026-12-11" to "2026-12-10T18:30",
                "2026-12-18" to "2026-12-18T09:00",
                "2026-12-25" to "2026-12-25T09:00",
                "2027-01-01" to "2027-01-01T09:00",
                "2027-01-08" to "2027-01-08T09:00",
            ),
            reminders(),
        )
        assertEquals(setOf(evening, RawTemplate(0, "09:00")), templates())
    }

    @Test
    fun restartingAfterAReminderEditMadeWhileStoppedTakesTheEditedReminder() = runTest {
        val stopped = stoppedAtDec18()
        // While stopped the row is a one-off: its reminder is edited on the row alone; the old series keeps its template.
        assertIs<TaskUpdated>(edit(stopped, ChangeScope.THIS_OCCURRENCE) { it.copy(reminderAt = at("2026-12-18T18:00")) })
        assertEquals(setOf(evening), templates())

        // Repeat is turned back on without touching the reminder.
        assertIs<TaskUpdated>(edit(row("2026-12-18"), ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) })
        harness.prepare("2026-12-18", "2027-01-08")

        assertEquals(
            mapOf(
                "2026-12-11" to "2026-12-10T18:30",
                "2026-12-18" to "2026-12-18T18:00",
                "2026-12-25" to "2026-12-25T18:00",
                "2027-01-01" to "2027-01-01T18:00",
                "2027-01-08" to "2027-01-08T18:00",
            ),
            reminders(),
        )
        assertEquals(setOf(evening, RawTemplate(0, "18:00")), templates())
        harness.assertChainInvariant("after the restart")
    }

    @Test
    fun restartingAfterAnEditOutsideTheWindowIsRejectedNothingChanges() = runTest {
        val stopped = stoppedAtDec18()
        assertIs<TaskUpdated>(edit(stopped, ChangeScope.THIS_OCCURRENCE) { it.copy(reminderAt = at("2026-12-01T09:00")) })
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> {
            edit(row("2026-12-18"), ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        }

        assertEquals(before, harness.rawSnapshot())
    }

    @Test
    fun restartingBeyondTheWindowIsRejectedNothingChanges() = runTest {
        val stopped = stoppedAtDec18()
        val before = harness.rawSnapshot()
        harness.clock.advanceBy(1.minutes)

        assertFailsWith<IllegalArgumentException> {
            edit(stopped, ChangeScope.THIS_OCCURRENCE) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY), reminderAt = at("2026-12-01T09:00")) }
        }

        assertEquals(before, harness.rawSnapshot())
    }

    // Adopted rows (C-8)

    @Test
    fun rowsAdoptedByANewPieceKeepTheirOwnReminders() = runTest {
        fixture()
        edit(row("2027-01-01"), ChangeScope.THIS_OCCURRENCE) { it.copy(reminderAt = at("2027-01-01T06:00")) }
        repository.completeTask(row("2026-12-25").id)
        repository.completeTask(row("2027-01-01").id)
        val completedBefore = setOf(row("2026-12-25").id, row("2027-01-01").id)

        edit(row("2026-12-18"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2026-12-18T07:00")) }

        val newSeries = checkNotNull(row("2026-12-18").occurrence).seriesId
        assertEquals(newSeries, row("2026-12-25").occurrence?.seriesId, "the completed 25 Dec row was adopted")
        assertEquals(newSeries, row("2027-01-01").occurrence?.seriesId, "the completed 1 Jan row was adopted")
        assertEquals(completedBefore, setOf(row("2026-12-25").id, row("2027-01-01").id), "same rows, same ids")
        assertEquals(
            mapOf(
                "2026-12-11" to "2026-12-10T18:30",
                "2026-12-18" to "2026-12-18T07:00",
                "2026-12-25" to "2026-12-24T18:30",
                "2027-01-01" to "2027-01-01T06:00",
                "2027-01-08" to "2027-01-08T07:00",
            ),
            reminders(),
            "adopted rows keep their own reminder; unfinished later rows follow the new template",
        )
        assertTrue(row("2026-12-25").isCompleted && row("2027-01-01").isCompleted)
        harness.assertChainInvariant("after adopting")
    }

    // Catch-up and the planner

    @Test
    fun catchUpRowsKeepPastRemindersButNeverFire() = runTest {
        harness.create(harness.reminderDraft("2026-12-10T18:30", due = "2026-12-11", repeat = RepeatRule.WEEKLY))

        // The app was not opened for a month: only dates after today minus 7 days are generated (U-1).
        harness.prepare(today = "2027-01-05", through = "2027-01-15")

        assertEquals(
            mapOf(
                "2026-12-11" to "2026-12-10T18:30",
                "2027-01-01" to "2026-12-31T18:30",
                "2027-01-08" to "2027-01-07T18:30",
                "2027-01-15" to "2027-01-14T18:30",
            ),
            reminders(),
            "18 and 25 Dec are older than the catch-up window and never stored; 1 Jan is stored with its past reminder",
        )
        val now = Instant.parse("2027-01-05T12:00:00Z")
        ReconcileReason.entries.forEach { reason ->
            val plan = planReminders(
                candidates = repository.reminderCandidates(),
                now = now,
                zone = TimeZone.UTC,
                scheduled = emptyMap(),
                delivered = emptyMap(),
                reason = reason,
            )

            assertEquals(listOf(at("2027-01-07T18:30"), at("2027-01-14T18:30")), plan.schedule.map { it.reminderAt }, "$reason")
            assertEquals(emptyList(), plan.deliverNow, "$reason: past reminders that were never scheduled are never delivered")
            assertEquals(emptySet(), plan.cancel, "$reason")
            assertEquals(emptySet(), plan.pending, "$reason")
        }
    }

    @Test
    fun oneDateNeverHasTwoRemindersAfterSplits() = runTest {
        fixture()
        edit(row("2026-12-25"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2026-12-25T07:15")) }
        edit(row("2026-12-18"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(title = "Renamed") }
        harness.prepare("2026-12-12", "2027-01-22")
        harness.reopen()
        harness.prepare("2026-12-12", "2027-01-22")
        harness.prepare("2026-12-19", "2027-02-05")

        val candidates = repository.reminderCandidates()
        val dues = candidates.map { it.dueDate }

        assertEquals(dues.distinct(), dues, "one reminder per due date")
        assertEquals(candidates.map { it.reminderAt }.distinct(), candidates.map { it.reminderAt })
        assertEquals(candidates.size, harness.tasks("2026-11-01", "2027-03-01").size)
        harness.assertChainInvariant("after splits")
    }

    @Test
    fun movingAnOccurrenceShiftsItsReminderWithItsDeadlineAndNothingIsRegenerated() = runTest {
        fixture()
        val moved = row("2026-12-18")

        repository.moveTasks(setOf(moved.id), weekOf("2026-12-28"), mapOf(moved.id to DeadlineChoice.SetTo(date("2026-12-29"))))
        harness.prepare("2026-12-12", "2027-01-22")

        // C-4: the reminder keeps its distance from the deadline (one day before), so it moves 11 days with it.
        assertEquals(at("2026-12-28T18:30"), repository.getTask(moved.id)?.reminderAt)
        assertEquals(weekOf("2026-12-28"), repository.getTask(moved.id)?.weekStart)
        assertEquals(setOf(evening), templates())
        assertEquals(
            listOf(date("2026-12-18")),
            harness.tasks("2026-11-01", "2027-03-01").mapNotNull { it.occurrence?.occurrenceDate }.filter { it == date("2026-12-18") },
            "still exactly one row for that occurrence",
        )
        assertEquals(
            original - "2026-12-18" + mapOf("2026-12-29" to "2026-12-28T18:30", "2027-01-15" to "2027-01-14T18:30", "2027-01-22" to "2027-01-21T18:30"),
            reminders(),
            "the series continued past its high-water mark: one row per occurrence, none regenerated",
        )
    }

    // Stop and delete following

    @Test
    fun deletingFollowingRemovesLaterRemindersAndTheirCandidates() = runTest {
        fixture()

        assertIs<TaskDeleted>(repository.deleteTask(row("2026-12-18").id, ChangeScope.THIS_AND_FOLLOWING))

        assertEquals(mapOf("2026-12-11" to "2026-12-10T18:30"), reminders())
        assertEquals(listOf(at("2026-12-10T18:30")), repository.reminderCandidates().map { it.reminderAt })
    }

    @Test
    fun deletingOnlyThisOccurrenceRemovesOnlyItsReminder() = runTest {
        fixture()

        repository.deleteTask(row("2026-12-18").id, ChangeScope.THIS_OCCURRENCE)

        assertEquals(original - "2026-12-18", reminders())
        harness.prepare("2026-12-12", "2027-01-08")
        assertEquals(original - "2026-12-18", reminders(), "the deleted occurrence is not generated again")
    }

    // The daily-wake query (C-1)

    @Test
    fun noSeriesMeansNoActiveTemplate() = runTest {
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-05")))
        harness.create(harness.reminderDraft("2026-12-09T09:00", due = "2026-12-11"))
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-05")), "a one-off reminder is not a template")
    }

    @Test
    fun anOpenEndedSeriesWithATemplateIsActiveForever() = runTest {
        fixture()

        assertTrue(repository.hasActiveReminderTemplate(date("2026-12-05")))
        assertTrue(repository.hasActiveReminderTemplate(date("2030-01-01")))
    }

    @Test
    fun aSeriesStoppedAtADateIsActiveThroughItsLastDateOnly() = runTest {
        stoppedAtDec18()

        assertTrue(repository.hasActiveReminderTemplate(date("2026-12-17")))
        assertTrue(repository.hasActiveReminderTemplate(date("2026-12-18")), "its last date is today")
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-19")))
        assertFalse(repository.hasActiveReminderTemplate(date("2027-06-01")))
    }

    @Test
    fun aSeriesDeletedFromItsFirstOccurrenceIsNeverActive() = runTest {
        val first = fixture()

        repository.deleteTask(first.id, ChangeScope.THIS_AND_FOLLOWING)

        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-05")), "ended before its own anchor")
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-10")))
        assertEquals(emptyMap(), reminders())
    }

    @Test
    fun aSplitPieceWithATemplateKeepsTheWakeActive() = runTest {
        fixture()
        edit(row("2026-12-25"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2026-12-25T07:15")) }
        assertTrue(repository.hasActiveReminderTemplate(date("2030-01-01")), "the new piece repeats with a template")

        edit(row("2027-01-01"), ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = null) }

        assertFalse(repository.hasActiveReminderTemplate(date("2027-01-01")), "both pieces with templates have ended")
        assertFalse(repository.hasActiveReminderTemplate(date("2030-01-01")))
    }

    @Test
    fun aSeriesRowIsNotATemplateUntilTheReminderIsSet() = runTest {
        val first = fixture(reminder = null)
        assertFalse(repository.hasActiveReminderTemplate(date("2026-12-05")))

        edit(first, ChangeScope.THIS_AND_FOLLOWING) { it.copy(reminderAt = at("2026-12-10T18:30")) }

        assertTrue(repository.hasActiveReminderTemplate(date("2026-12-05")))
        assertEquals(setOf(RawTemplate(null, null), evening), templates(), "the earlier piece has none, the new piece takes the reminder")
    }
}
