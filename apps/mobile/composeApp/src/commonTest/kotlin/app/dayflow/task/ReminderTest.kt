package app.dayflow.task

import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * Pure reminder rules (AC-46, AC-49, AC-50, AC-51): wall-clock resolution around daylight saving, the alarm plan (cap,
 * missed delivery by reason, delivered record, pending versus cancel) and the series template helpers.
 */
class ReminderTest {

    private val london = TimeZone.of("Europe/London")
    private val newYork = TimeZone.of("America/New_York")
    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val now = Instant.parse("2026-12-08T12:00:00Z")

    private fun at(text: String) = LocalDateTime.parse(text)

    private fun date(text: String) = LocalDate.parse(text)

    private fun task(id: String, reminder: String?, completed: Boolean = false) = testTask(
        id = id,
        weekStart = week,
        completedAt = if (completed) Instant.parse("2026-12-01T08:00:00Z") else null,
        reminderAt = reminder?.let(::at),
    )

    private fun plan(
        candidates: List<Task>,
        scheduled: Map<String, String> = emptyMap(),
        delivered: Map<String, String> = emptyMap(),
        reason: ReconcileReason = ReconcileReason.DataChanged,
        zone: TimeZone = TimeZone.UTC,
        time: Instant = now,
        limit: Int = MAX_SCHEDULED_REMINDERS,
    ) = planReminders(
        candidates = candidates,
        now = time,
        zone = zone,
        scheduled = scheduled.entries.associate { TaskId(it.key) to at(it.value) },
        delivered = delivered.entries.associate { TaskId(it.key) to at(it.value) },
        reason = reason,
        limit = limit,
    )

    private fun ids(vararg id: String) = id.map(::TaskId).toSet()

    // Wall-clock resolution around daylight saving (AC-50)

    @Test
    fun aLondonTimeSkippedByTheSpringChangeFiresTheGapLaterAtHalfPastTwoBst() {
        val instant = at("2027-03-28T01:30").resolveReminderInstant(london)

        assertEquals(Instant.parse("2027-03-28T01:30:00Z"), instant)
        assertEquals(at("2027-03-28T02:30"), instant.toLocalDateTime(london))
    }

    @Test
    fun aLondonTimeThatOccursTwiceInAutumnUsesTheEarlierOne() {
        val instant = at("2026-10-25T01:30").resolveReminderInstant(london)

        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), instant)
        // The later occurrence, 01:30 GMT, is an hour after.
        assertEquals(Instant.parse("2026-10-25T01:30:00Z"), instant + 1.hours)
    }

    @Test
    fun timesOutsideTheChangeKeepTheirWallClockOnBothSides() {
        assertEquals(Instant.parse("2027-03-28T00:59:00Z"), at("2027-03-28T00:59").resolveReminderInstant(london))
        assertEquals(Instant.parse("2027-03-28T01:00:00Z"), at("2027-03-28T02:00").resolveReminderInstant(london))
        // 02:00 on 25 Oct exists only once, after the clocks went back (GMT), so it is 02:00Z.
        assertEquals(Instant.parse("2026-10-25T02:00:00Z"), at("2026-10-25T02:00").resolveReminderInstant(london))
        assertEquals(Instant.parse("2026-10-25T08:00:00Z"), at("2026-10-25T08:00").resolveReminderInstant(london))
    }

    @Test
    fun theSameRulesApplyInAnotherZone() {
        // New York, 14 Mar 2027: 02:30 does not exist and fires at 03:30 EDT. 1 Nov 2026: 01:30 occurs twice, the EDT one first.
        assertEquals(Instant.parse("2027-03-14T07:30:00Z"), at("2027-03-14T02:30").resolveReminderInstant(newYork))
        assertEquals(Instant.parse("2026-11-01T05:30:00Z"), at("2026-11-01T01:30").resolveReminderInstant(newYork))
    }

    @Test
    fun theSameWallClockResolvesToDifferentInstantsInDifferentZones() {
        val reminder = at("2026-12-08T09:00")

        assertEquals(Instant.parse("2026-12-08T09:00:00Z"), reminder.resolveReminderInstant(london))
        assertEquals(Instant.parse("2026-12-08T14:00:00Z"), reminder.resolveReminderInstant(newYork))
    }

    @Test
    fun reminderMinuteDropsSecondsAndNanosecondsOnly() {
        assertEquals(at("2026-12-08T09:30"), reminderMinute(LocalDateTime(2026, 12, 8, 9, 30, 59, 999_000_000)))
        assertEquals(at("2026-12-08T09:30"), reminderMinute(at("2026-12-08T09:30")))
    }

    // The plan: schedule, cap, order

    @Test
    fun aFutureReminderIsScheduledAtItsResolvedInstantInTheCurrentZone() {
        val result = plan(listOf(task("a", "2026-12-08T13:00")), zone = newYork)

        // 13:00 in New York is 18:00Z, which is after now.
        assertEquals(
            listOf(PlannedReminder(TaskId("a"), at("2026-12-08T13:00"), Instant.parse("2026-12-08T18:00:00Z"))),
            result.schedule,
        )
        assertEquals(emptyList(), result.deliverNow)
        assertEquals(emptySet(), result.cancel)
        assertEquals(emptySet(), result.pending)
    }

    @Test
    fun theScheduleIsEarliestFirstWithTiesByTaskId() {
        val result = plan(
            listOf(
                task("c", "2026-12-09T08:00"),
                task("b", "2026-12-08T13:00"),
                task("a", "2026-12-08T13:00"),
                task("d", "2026-12-08T12:30"),
            ),
        )

        assertEquals(listOf("d", "a", "b", "c"), result.schedule.map { it.taskId.value })
    }

    private fun numbered(n: Int): Task {
        val hour = (n / 6).toString().padStart(2, '0')
        val minute = (n % 6 * 10).toString().padStart(2, '0')
        return task("t" + n.toString().padStart(2, '0'), "2026-12-09T$hour:$minute")
    }

    private fun record(result: ReminderPlan) = result.schedule.associate { it.taskId.value to it.reminderAt.toString() }

    @Test
    fun noMoreThanFiftyAlarmsAreScheduledAndTheEarliestWin() {
        val tasks = (1..60).map(::numbered)

        val result = plan(tasks)

        assertEquals((1..50).map { numbered(it).id }, result.schedule.map { it.taskId })
        assertEquals(emptySet(), result.cancel, "tasks beyond the cap that were never scheduled need no cancelling")
    }

    @Test
    fun anEarlierReminderPushesTheLastAlarmOutAndAFinishedOneLetsTheNextBackIn() {
        val tasks = (1..51).map(::numbered)
        val first = plan(tasks)
        assertEquals((1..50).map { numbered(it).id }, first.schedule.map { it.taskId })

        // An earlier reminder is added: the 50th alarm no longer fits and is cancelled.
        val urgent = task("urgent", "2026-12-08T12:05")
        val second = plan(tasks + urgent, scheduled = record(first))
        assertEquals(listOf(TaskId("urgent")) + (1..49).map { numbered(it).id }, second.schedule.map { it.taskId })
        assertEquals(setOf(numbered(50).id), second.cancel)

        // The first reminder's task is done: the next check schedules the one that had been left out.
        val third = plan(tasks.drop(1) + urgent, scheduled = record(second))
        assertEquals(listOf(TaskId("urgent")) + (2..50).map { numbered(it).id }, third.schedule.map { it.taskId })
        assertEquals(setOf(numbered(1).id), third.cancel)
    }

    @Test
    fun aGroupOfRemindersAtOneInstantIsNeverCutAtTheCap() {
        val same = (1..3).map { task("same$it", "2026-12-08T13:00") }
        val small = plan(listOf(task("early", "2026-12-08T12:30")) + same + task("later", "2026-12-08T14:00"), limit = 2)
        assertEquals(listOf("early", "same1", "same2", "same3"), small.schedule.map { it.taskId.value })
        assertEquals(emptySet(), small.cancel)

        val crowd = (1..MAX_SCHEDULED_REMINDERS + 2).map { task("c" + it.toString().padStart(2, '0'), "2026-12-08T13:00") }
        val full = plan(crowd + task("after", "2026-12-08T13:01"))
        assertEquals(crowd.map { it.id }, full.schedule.map { it.taskId }, "all reminders of the crowded minute are set")
        assertTrue(full.schedule.none { it.taskId.value == "after" }, "a later reminder is still left out")
    }

    @Test
    fun aCustomLimitIsHonoured() {
        val result = plan(listOf(task("a", "2026-12-08T13:00"), task("b", "2026-12-08T14:00")), limit = 1)

        assertEquals(listOf("a"), result.schedule.map { it.taskId.value })
    }

    // The plan: who is not a candidate

    @Test
    fun completedTasksAndTasksWithoutAReminderAreNeverScheduled() {
        val result = plan(listOf(task("done", "2026-12-08T13:00", completed = true), task("none", null)))

        assertEquals(emptyList(), result.schedule)
    }

    @Test
    fun aCompletedDeletedChangedOrReminderlessTaskHasItsAlarmCancelled() {
        val result = plan(
            candidates = listOf(
                task("done", "2026-12-08T13:00", completed = true),
                task("cleared", null),
                task("changed", "2026-12-08T15:00"),
                task("kept", "2026-12-08T16:00"),
            ),
            scheduled = mapOf(
                "done" to "2026-12-08T13:00",
                "cleared" to "2026-12-08T13:00",
                "changed" to "2026-12-08T14:00",
                "kept" to "2026-12-08T16:00",
                "deleted" to "2026-12-08T17:00",
            ),
        )

        assertEquals(ids("done", "cleared", "deleted"), result.cancel)
        assertEquals(listOf("changed", "kept"), result.schedule.map { it.taskId.value })
        assertEquals(listOf(at("2026-12-08T15:00"), at("2026-12-08T16:00")), result.schedule.map { it.reminderAt })
    }

    // The plan: missed reminders by reason (AC-50)

    private val missedByAlarm = task("late", "2026-12-08T10:00") // two hours before now (UTC)

    @Test
    fun onlyBootTimeChangesAndASignInDeliverAMissedReminder() {
        val delivering = ReconcileReason.entries.filter { it.deliversMissed }

        assertEquals(
            setOf(ReconcileReason.Boot, ReconcileReason.TimeZoneChanged, ReconcileReason.TimeChanged, ReconcileReason.SignedIn),
            delivering.toSet(),
        )
        delivering.forEach { reason ->
            val result = plan(listOf(missedByAlarm), scheduled = mapOf("late" to "2026-12-08T10:00"), reason = reason)

            assertEquals(listOf(TaskId("late")), result.deliverNow.map { it.id }, "$reason delivers")
            assertEquals(ids("late"), result.cancel, "$reason: a delivered reminder's alarm and record entry go")
            assertEquals(emptySet(), result.pending, "$reason")
            assertEquals(emptyList(), result.schedule, "$reason")
        }
    }

    @Test
    fun everyOtherReasonKeepsAMissedReminderPendingAndLeavesItsAlarmAlone() {
        ReconcileReason.entries.filterNot { it.deliversMissed }.forEach { reason ->
            val result = plan(listOf(missedByAlarm), scheduled = mapOf("late" to "2026-12-08T10:00"), reason = reason)

            assertEquals(emptyList(), result.deliverNow, "$reason never delivers late")
            assertEquals(ids("late"), result.pending, "$reason keeps the entry pending in the record")
            assertEquals(emptySet(), result.cancel, "$reason must not cancel an alarm that may still be pending")
            assertEquals(emptyList(), result.schedule, "$reason")
        }
    }

    @Test
    fun aReminderAtMostTwentyFourHoursLateIsDeliveredAndOlderOnesAreDropped() {
        assertEquals(24.hours, MISSED_REMINDER_WINDOW)
        val scheduled = mapOf("a" to "2026-12-07T12:00", "b" to "2026-12-07T11:59")
        val result = plan(
            listOf(task("a", "2026-12-07T12:00"), task("b", "2026-12-07T11:59")),
            scheduled = scheduled,
            reason = ReconcileReason.Boot,
        )

        assertEquals(listOf("a"), result.deliverNow.map { it.id.value }, "exactly 24 hours late still counts")
        assertEquals(ids("a", "b"), result.cancel, "the too-old entry is cancelled and never delivered")
        assertEquals(emptySet(), result.pending)
    }

    @Test
    fun aMissedReminderOlderThanTheWindowIsDroppedForEveryReason() {
        ReconcileReason.entries.forEach { reason ->
            val result = plan(
                listOf(task("old", "2026-12-07T11:00")),
                scheduled = mapOf("old" to "2026-12-07T11:00"),
                reason = reason,
            )

            assertEquals(emptyList(), result.deliverNow, "$reason")
            assertEquals(emptySet(), result.pending, "$reason")
            assertEquals(ids("old"), result.cancel, "$reason")
        }
    }

    @Test
    fun aPastReminderThatWasNeverScheduledIsNeverDeliveredWhateverTheReason() {
        // A catch-up occurrence stored with a reminder already past, or a reopened task whose reminder has passed (C-5).
        ReconcileReason.entries.forEach { reason ->
            val result = plan(listOf(missedByAlarm), reason = reason)

            assertEquals(emptyList(), result.deliverNow, "$reason")
            assertEquals(emptyList(), result.schedule, "$reason")
            assertEquals(emptySet(), result.cancel, "$reason")
            assertEquals(emptySet(), result.pending, "$reason")
        }
    }

    @Test
    fun aReminderThatWasChangedSinceItWasScheduledIsNotDeliveredLate() {
        val result = plan(
            listOf(missedByAlarm),
            scheduled = mapOf("late" to "2026-12-08T09:00"),
            reason = ReconcileReason.Boot,
        )

        assertEquals(emptyList(), result.deliverNow)
        assertEquals(ids("late"), result.cancel, "the stale entry is removed")
    }

    @Test
    fun aMissedReminderOfACompletedTaskIsNotDelivered() {
        val result = plan(
            listOf(task("late", "2026-12-08T10:00", completed = true)),
            scheduled = mapOf("late" to "2026-12-08T10:00"),
            reason = ReconcileReason.Boot,
        )

        assertEquals(emptyList(), result.deliverNow)
        assertEquals(ids("late"), result.cancel)
    }

    @Test
    fun theMissedWindowIsMeasuredAtTheCurrentZonesInstant() {
        // 07:00 New York is 12:00Z: scheduled, not yet missed, at 11:59Z; missed one minute later.
        val reminder = task("ny", "2026-12-08T07:00")
        val scheduled = mapOf("ny" to "2026-12-08T07:00")

        val before = plan(listOf(reminder), scheduled, time = Instant.parse("2026-12-08T11:59:00Z"), zone = newYork, reason = ReconcileReason.Boot)
        val after = plan(listOf(reminder), scheduled, time = Instant.parse("2026-12-08T12:00:00Z"), zone = newYork, reason = ReconcileReason.Boot)

        assertEquals(listOf("ny"), before.schedule.map { it.taskId.value })
        assertEquals(emptyList(), before.deliverNow)
        assertEquals(emptyList(), after.schedule, "a reminder at exactly now is no longer in the future")
        assertEquals(listOf("ny"), after.deliverNow.map { it.id.value })
    }

    @Test
    fun missedRemindersAreDeliveredEarliestFirst() {
        val result = plan(
            listOf(task("b", "2026-12-08T09:00"), task("a", "2026-12-08T09:00"), task("c", "2026-12-08T08:00")),
            scheduled = mapOf("a" to "2026-12-08T09:00", "b" to "2026-12-08T09:00", "c" to "2026-12-08T08:00"),
            reason = ReconcileReason.TimeChanged,
        )

        assertEquals(listOf("c", "a", "b"), result.deliverNow.map { it.id.value })
    }

    // The delivered record

    @Test
    fun aReminderRecordedAsDeliveredIsNotScheduledAgainAfterAWestwardZoneChange() {
        // Delivered at 09:00 London (09:00Z). The phone then moves west: 09:00 in New York is 14:00Z, still ahead.
        val reminder = task("a", "2026-12-08T09:00")
        val afterDelivery = Instant.parse("2026-12-08T09:05:00Z")
        val scheduled = mapOf("a" to "2026-12-08T09:00")

        val withoutRecord = plan(listOf(reminder), scheduled, zone = newYork, time = afterDelivery, reason = ReconcileReason.TimeZoneChanged)
        assertEquals(listOf("a"), withoutRecord.schedule.map { it.taskId.value }, "control: without the record it would fire again")

        val withRecord = plan(
            listOf(reminder),
            scheduled = scheduled,
            delivered = mapOf("a" to "2026-12-08T09:00"),
            zone = newYork,
            time = afterDelivery,
            reason = ReconcileReason.TimeZoneChanged,
        )
        assertEquals(emptyList(), withRecord.schedule)
        assertEquals(emptyList(), withRecord.deliverNow)
        assertEquals(ids("a"), withRecord.cancel, "the lingering alarm and record entry are removed")
    }

    @Test
    fun aDeliveredRecordDoesNotStopAChangedReminderOfTheSameTask() {
        val result = plan(
            listOf(task("a", "2026-12-08T18:00")),
            delivered = mapOf("a" to "2026-12-08T09:00"),
        )

        assertEquals(listOf("a"), result.schedule.map { it.taskId.value })
    }

    @Test
    fun aReminderRecordedAsDeliveredIsNotDeliveredLateEither() {
        val result = plan(
            listOf(missedByAlarm),
            scheduled = mapOf("late" to "2026-12-08T10:00"),
            delivered = mapOf("late" to "2026-12-08T10:00"),
            reason = ReconcileReason.Boot,
        )

        assertEquals(emptyList(), result.deliverNow)
        assertEquals(ids("late"), result.cancel)
    }

    // Plan invariants

    @Test
    fun aTaskIsInAtMostOneOfScheduleCancelAndForgetAndEveryDeliveryIsAlsoCancelled() {
        val candidates = listOf(
            task("future", "2026-12-08T13:00"),
            task("missed", "2026-12-08T10:00"),
            task("old", "2026-12-06T10:00"),
            task("done", "2026-12-08T13:00", completed = true),
            task("moved", "2026-12-08T14:00"),
        )
        val scheduled = mapOf(
            "future" to "2026-12-08T13:00",
            "missed" to "2026-12-08T10:00",
            "old" to "2026-12-06T10:00",
            "done" to "2026-12-08T13:00",
            "moved" to "2026-12-08T13:30",
            "gone" to "2026-12-08T13:00",
        )
        ReconcileReason.entries.forEach { reason ->
            val result = plan(candidates, scheduled, reason = reason)
            val scheduledIds = result.schedule.map { it.taskId }

            assertEquals(scheduledIds.toSet().size, scheduledIds.size, "$reason: one alarm per task")
            assertTrue(scheduledIds.toSet().intersect(result.cancel).isEmpty(), "$reason schedule/cancel")
            assertTrue(scheduledIds.toSet().intersect(result.pending).isEmpty(), "$reason schedule/pending")
            assertTrue(result.pending.intersect(result.cancel).isEmpty(), "$reason pending/cancel")
            assertTrue(result.cancel.containsAll(result.deliverNow.map { it.id }), "$reason deliveries are cancelled")
        }
    }

    @Test
    fun theScheduledRecordIsExactlyTheRemindersToHaveAlarmsFor() {
        // Applying the plan to the record, as the platform does, leaves exactly the schedule: no alarm outlives its task.
        val candidates = listOf(task("a", "2026-12-08T13:00"), task("b", "2026-12-08T14:00"))
        val first = plan(candidates)
        val record = first.schedule.associate { it.taskId.value to it.reminderAt.toString() }

        val unchanged = plan(candidates, scheduled = record)
        assertEquals(first.schedule, unchanged.schedule)
        assertEquals(emptySet(), unchanged.cancel)
        assertEquals(emptySet(), unchanged.pending)

        val afterDelete = plan(candidates.drop(1), scheduled = record)
        assertEquals(ids("a"), afterDelete.cancel)
        assertEquals(listOf("b"), afterDelete.schedule.map { it.taskId.value })
    }

    // Template helpers (AC-46, AC-51)

    @Test
    fun theWindowConstantsAreSixDaysFiftyAlarmsAndTwentyFourHours() {
        assertEquals(6, MAX_REMINDER_OFFSET_DAYS)
        assertEquals(50, MAX_SCHEDULED_REMINDERS)
        assertEquals(24.hours, MISSED_REMINDER_WINDOW)
    }

    @Test
    fun aTemplateIsTheDayOffsetAndTimeOfAReminderFromItsDueDate() {
        val earlier = reminderTemplateFor(date("2026-12-11"), at("2026-12-10T18:30"))
        val sameDay = reminderTemplateFor(date("2026-12-11"), at("2026-12-11T07:00"))
        val later = reminderTemplateFor(date("2026-12-11"), at("2026-12-13T09:15"))

        assertEquals(ReminderTemplate(-1, LocalTime(18, 30)), earlier)
        assertEquals(ReminderTemplate(0, LocalTime(7, 0)), sameDay)
        assertEquals(ReminderTemplate(2, LocalTime(9, 15)), later)
    }

    @Test
    fun theTemplateWindowIsSixDaysEitherWayInclusiveAndNullBeyond() {
        val due = date("2026-12-11")

        assertEquals(-6, reminderTemplateFor(due, at("2026-12-05T08:00"))?.offsetDays)
        assertEquals(6, reminderTemplateFor(due, at("2026-12-17T23:59"))?.offsetDays)
        assertNull(reminderTemplateFor(due, at("2026-12-04T23:59")))
        assertNull(reminderTemplateFor(due, at("2026-12-18T00:00")))
        assertNull(reminderTemplateFor(due, at("2027-12-11T08:00")))
    }

    @Test
    fun theOffsetIsCountedInCalendarDaysNotHours() {
        // 23:59 the evening before is one day earlier even though it is a minute before the due date starts.
        assertEquals(-1, reminderTemplateFor(date("2026-12-11"), at("2026-12-10T23:59"))?.offsetDays)
        assertEquals(1, reminderTemplateFor(date("2026-12-11"), at("2026-12-12T00:00"))?.offsetDays)
    }

    @Test
    fun aTemplateTakesTheTimeToTheMinute() {
        val template = reminderTemplateFor(date("2026-12-11"), LocalDateTime(2026, 12, 10, 18, 30, 45, 5))

        assertEquals(LocalTime(18, 30), template?.time)
    }

    @Test
    fun aTemplateAppliedToADueDateGivesThatDaysReminderAcrossMonthAndYearBoundaries() {
        val template = ReminderTemplate(-3, LocalTime(8, 5))

        assertEquals(at("2026-12-08T08:05"), template.reminderFor(date("2026-12-11")))
        assertEquals(at("2026-11-28T08:05"), template.reminderFor(date("2026-12-01")))
        assertEquals(at("2026-12-29T08:05"), template.reminderFor(date("2027-01-01")))
        assertEquals(at("2028-02-26T10:00"), ReminderTemplate(-3, LocalTime(10, 0)).reminderFor(date("2028-02-29")))
        assertEquals(at("2027-03-03T10:00"), ReminderTemplate(3, LocalTime(10, 0)).reminderFor(date("2027-02-28")))
    }

    @Test
    fun aTemplateAppliedToTheDueDateItCameFromGivesTheOriginalReminder() {
        val due = date("2026-12-31")
        listOf(at("2026-12-25T06:45"), at("2026-12-31T23:59"), at("2027-01-06T00:00")).forEach { reminder ->
            assertEquals(reminder, reminderTemplateFor(due, reminder)?.reminderFor(due))
        }
    }

    @Test
    fun aTemplateRejectsAnOffsetBeyondSixDaysAndATimeWithSeconds() {
        ReminderTemplate(6, LocalTime(0, 0))
        ReminderTemplate(-6, LocalTime(23, 59))
        assertFailsWith<IllegalArgumentException> { ReminderTemplate(7, LocalTime(8, 0)) }
        assertFailsWith<IllegalArgumentException> { ReminderTemplate(-7, LocalTime(8, 0)) }
        assertFailsWith<IllegalArgumentException> { ReminderTemplate(0, LocalTime(8, 0, 1)) }
    }

    // Which saves take the template from the draft (C-2, C-14)

    private fun stored(reminder: String?, recurring: Boolean = true, series: Boolean = true): Task = testTask(
        id = "stored",
        weekStart = week,
        dueDate = date("2026-12-11"),
        occurrence = if (series) {
            Occurrence(
                SeriesId("series"),
                date("2026-12-11"),
                RepeatRule.WEEKLY,
                seriesUntil = if (recurring) null else date("2026-12-11"),
            )
        } else {
            null
        },
        reminderAt = reminder?.let(::at),
    )

    private fun draft(reminder: String?, repeat: RepeatRule? = RepeatRule.WEEKLY, due: String? = "2026-12-11") = TaskDraft(
        title = "Water plants",
        categoryId = TestCategories.RANDOM.id,
        notes = null,
        weekStart = week,
        dueDate = due?.let(::date),
        repeat = repeat?.let(::RepeatSchedule),
        reminderAt = reminder?.let(::at),
    )

    @Test
    fun aDraftWithoutARepeatNeverTakesATemplate() {
        ChangeScope.entries.forEach { scope ->
            assertFalse(takesReminderTemplateFromDraft(null, draft("2026-12-10T08:00", repeat = null), scope))
            assertFalse(takesReminderTemplateFromDraft(stored("2026-12-09T08:00"), draft("2026-12-10T08:00", repeat = null), scope))
        }
    }

    @Test
    fun creatingARepeatingTaskAndAddingARepeatToATaskThatNeverHadOneTakeTheDraftsTemplate() {
        ChangeScope.entries.forEach { scope ->
            assertTrue(takesReminderTemplateFromDraft(null, draft("2026-12-10T08:00"), scope))
            assertTrue(takesReminderTemplateFromDraft(null, draft(null), scope))
            assertTrue(takesReminderTemplateFromDraft(stored("2026-12-10T08:00", series = false), draft("2026-12-10T08:00"), scope))
        }
    }

    @Test
    fun thisOccurrenceNeverTakesATemplate() {
        assertFalse(
            takesReminderTemplateFromDraft(stored("2026-12-10T08:00"), draft("2026-12-14T09:00"), ChangeScope.THIS_OCCURRENCE),
        )
    }

    @Test
    fun thisAndFollowingTakesATemplateOnlyWhenTheReminderItselfChanged() {
        val scope = ChangeScope.THIS_AND_FOLLOWING
        val current = stored("2026-12-10T08:00")

        assertTrue(takesReminderTemplateFromDraft(current, draft("2026-12-10T09:00"), scope), "time changed")
        assertTrue(takesReminderTemplateFromDraft(current, draft("2026-12-09T08:00"), scope), "date changed")
        assertTrue(takesReminderTemplateFromDraft(current, draft(null), scope), "removed")
        assertTrue(takesReminderTemplateFromDraft(stored(null), draft("2026-12-10T08:00"), scope), "added")
        assertFalse(takesReminderTemplateFromDraft(current, draft("2026-12-10T08:00"), scope), "unchanged, a deadline-only split")
        assertFalse(takesReminderTemplateFromDraft(current, draft("2026-12-10T08:00", due = "2026-12-30"), scope), "unchanged with a new due date")
        assertFalse(takesReminderTemplateFromDraft(stored(null), draft(null), scope), "no reminder before or after")
    }

    @Test
    fun theReminderComparisonIsAtMinutePrecision() {
        val sameMinute = draft(null).copy(reminderAt = LocalDateTime(2026, 12, 10, 8, 0, 42))

        assertFalse(takesReminderTemplateFromDraft(stored("2026-12-10T08:00"), sameMinute, ChangeScope.THIS_AND_FOLLOWING))
    }

    @Test
    fun addingARepeatAgainToAStoppedSeriesAlwaysTakesTheDraftsReminderWhateverTheScope() {
        val stopped = stored("2026-12-10T08:00", recurring = false)

        // R1-3: a restart takes the row's own (possibly edited) reminder, as for a task that never had a series.
        ChangeScope.entries.forEach { scope ->
            assertTrue(takesReminderTemplateFromDraft(stopped, draft("2026-12-10T09:00"), scope), "changed, $scope")
            assertTrue(takesReminderTemplateFromDraft(stopped, draft("2026-12-10T08:00"), scope), "unchanged, $scope")
            assertTrue(takesReminderTemplateFromDraft(stopped, draft(null), scope), "none, $scope")
        }
    }

    @Test
    fun aDraftReminderFitsTheTemplateWhenItIsWithinSixDaysOfTheDueDateOrHasNothingToMeasure() {
        assertTrue(draftReminderFitsTemplate(draft(null)))
        assertTrue(draftReminderFitsTemplate(draft("2026-12-05T08:00")), "6 days before")
        assertTrue(draftReminderFitsTemplate(draft("2026-12-17T08:00")), "6 days after")
        assertFalse(draftReminderFitsTemplate(draft("2026-12-04T08:00")), "7 days before")
        assertFalse(draftReminderFitsTemplate(draft("2026-12-18T08:00")), "7 days after")
        assertTrue(draftReminderFitsTemplate(draft("2027-06-01T08:00", repeat = null, due = null)), "no due date to measure from")
        assertTrue(draftReminderFitsTemplate(draft("2027-06-01T08:00", due = null)))
    }

    @Test
    fun aReminderAtExactlyNowIsAlreadyPastButOneSecondAheadIsStillScheduled() {
        val reminder = task("a", "2026-12-08T12:00")

        assertEquals(1, plan(listOf(reminder), time = now - 1.seconds).schedule.size)
        assertEquals(0, plan(listOf(reminder), time = now).schedule.size)
        assertEquals(0, plan(listOf(reminder), time = now + 1.minutes).schedule.size)
    }
}
