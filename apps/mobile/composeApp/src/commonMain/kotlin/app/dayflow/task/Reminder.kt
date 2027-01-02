package app.dayflow.task

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant

/** A series reminder template's offset from each occurrence's due date is within ± this many days. */
const val MAX_REMINDER_OFFSET_DAYS: Int = 6

/** At most this many reminder alarms are scheduled at once; each check schedules the next ones. */
const val MAX_SCHEDULED_REMINDERS: Int = 50

/** A missed reminder is delivered only when it is at most this late, and only for [ReconcileReason.deliversMissed]. */
val MISSED_REMINDER_WINDOW: Duration = 24.hours

/**
 * [value] at minute precision (seconds and nanoseconds dropped), the precision a reminder is stored and compared at.
 * The repository applies it to every draft reminder before comparing or writing.
 */
fun reminderMinute(value: LocalDateTime): LocalDateTime =
    LocalDateTime(value.date, LocalTime(value.time.hour, value.time.minute))

/**
 * The instant a reminder at wall-clock time [this] fires in [zone], the zone the device is in when it is scheduled.
 * A time that does not exist because clocks went forward fires the length of the gap later (Europe/London,
 * 2027-03-28 01:30 fires at 02:30 BST); a time that occurs twice because clocks went back uses the earlier one
 * (2026-10-25 01:30 fires at 00:30Z).
 */
fun LocalDateTime.resolveReminderInstant(zone: TimeZone): Instant = toInstant(zone)

/**
 * A recurring series' reminder: each generated occurrence gets a reminder at [time] on its base date plus
 * [offsetDays]. The base is the occurrence's deadline in a dated series and its occurrence date in an undated one
 * (schema v7). [offsetDays] is within ±[MAX_REMINDER_OFFSET_DAYS]; [time] has minute precision.
 */
data class ReminderTemplate(val offsetDays: Int, val time: LocalTime) {
    init {
        require(offsetDays in -MAX_REMINDER_OFFSET_DAYS..MAX_REMINDER_OFFSET_DAYS) {
            "Reminder offset $offsetDays is outside ±$MAX_REMINDER_OFFSET_DAYS days"
        }
        require(time.second == 0 && time.nanosecond == 0) { "Reminder time $time is not a whole minute" }
    }

    /** The reminder of an occurrence whose base date (deadline, or occurrence date when undated) is [baseDate]. */
    fun reminderFor(baseDate: LocalDate): LocalDateTime =
        LocalDateTime(baseDate.plus(offsetDays, DateTimeUnit.DAY), time)
}

/**
 * The template that gives a task with base date [dueDate] (its deadline, or its occurrence date in an undated series)
 * the reminder [reminderAt] (at minute precision), or null when the reminder is more than [MAX_REMINDER_OFFSET_DAYS]
 * days from that date.
 */
fun reminderTemplateFor(dueDate: LocalDate, reminderAt: LocalDateTime): ReminderTemplate? {
    val offset = dueDate.daysUntil(reminderAt.date)
    if (offset !in -MAX_REMINDER_OFFSET_DAYS..MAX_REMINDER_OFFSET_DAYS) return null
    return ReminderTemplate(offset, reminderMinute(reminderAt).time)
}

/**
 * Whether saving [draft] over [stored] with [scope] splits a recurring series: "This and following" with a repeat on a
 * recurring task. When such a save takes the reminder template from the draft, the window is measured only from the
 * split's placement ([splitPlacement], [splitReminder], within ±[MAX_REMINDER_OFFSET_DAYS] days of
 * [SplitPlacement.reminderBase]: the deadline moved k weeks or, undated, the new slot S), never from the draft's
 * unmoved deadline ([draftReminderFitsTemplate] does not apply; F002 G1).
 */
fun splitsRecurringSeries(stored: Task?, draft: TaskDraft, scope: ChangeScope): Boolean =
    draft.repeat != null && stored != null && stored.isRecurring && scope == ChangeScope.THIS_AND_FOLLOWING

/**
 * Whether saving [draft] over [stored] (null for a new task) with [scope] takes the series reminder template from the
 * draft's reminder and due date, so the draft's reminder must be within the window: [draftReminderFitsTemplate] for a
 * create, an added repeat or a restart; the split's placement for a split ([splitsRecurringSeries]):
 * - creating a repeating task, adding a repeat to a task that never had a series, or adding a repeat again to a task
 *   whose series no longer repeats after it (a restart, R1-3): the row may have been edited since its series stopped,
 *   so its own reminder is the current one;
 * - "This and following" with a repeat on a recurring task, only when the reminder itself changed in this save (C-2).
 *   Otherwise the new series piece keeps the old template.
 *
 * "This occurrence" on a recurring task and edits without a repeat never take a template. The reminder comparison is
 * at minute precision.
 */
fun takesReminderTemplateFromDraft(stored: Task?, draft: TaskDraft, scope: ChangeScope): Boolean {
    if (draft.repeat == null) return false
    if (stored == null || !stored.isRecurring) return true
    val reminderChanged = draft.reminderAt?.let(::reminderMinute) != stored.reminderAt
    return scope == ChangeScope.THIS_AND_FOLLOWING && reminderChanged
}

/**
 * Whether [draft]'s reminder can become a series template measured from its deadline: it has no reminder, or no due
 * date, or its reminder is within ±[MAX_REMINDER_OFFSET_DAYS] days of the due date. An undated repeat measures from
 * the edited row's occurrence date instead, which depends on today ([seriesStart]); the write boundary checks that one
 * against [reminderTemplateFor] before writing. Not for a split ([splitsRecurringSeries]), whose deadline may move.
 */
fun draftReminderFitsTemplate(draft: TaskDraft): Boolean {
    val reminder = draft.reminderAt ?: return true
    val due = draft.dueDate ?: return true
    return reminderTemplateFor(due, reminder) != null
}

/**
 * Why a reminder check runs. Only [Boot], [TimeZoneChanged], [TimeChanged] and [SignedIn] deliver missed reminders
 * ([deliversMissed]); every other check never delivers late, and leaves a passed reminder that may still fire pending
 * ([ReminderPlan.pending]).
 */
enum class ReconcileReason(val deliversMissed: Boolean = false) {
    DataChanged,
    AppStart,
    Resume,
    Boot(deliversMissed = true),
    TimeZoneChanged(deliversMissed = true),
    TimeChanged(deliversMissed = true),

    /** A session was stored, which ends a pause. */
    SignedIn(deliversMissed = true),
    PackageReplaced,
    ExactPermissionChanged,
    AlarmFired,
    DailyWake,
}

/** An alarm to have set: [taskId]'s reminder [reminderAt], which fires at [at]. */
data class PlannedReminder(val taskId: TaskId, val reminderAt: LocalDateTime, val at: Instant)

/**
 * The outcome of [planReminders]. Applying it means:
 * - [schedule]: exactly these alarms should be set (setting one again replaces it), earliest first.
 * - [deliverNow]: post these missed reminders now and record them as delivered.
 * - [cancel]: cancel these tasks' alarms and remove them from the scheduled record: the task is finished, gone, its
 *   reminder changed or was already delivered, it is beyond the cap, it is more than the late window late, or it is
 *   delivered now.
 * - [pending]: reminders whose unchanged time has passed but that may still fire (an inexact or slightly late alarm,
 *   or a missed one a later boot or time change may deliver). They stay in the scheduled record with their alarm left
 *   untouched until they are delivered, cancelled or more than the late window late; the alarm-time check decides
 *   whether one posts.
 *
 * The scheduled record after applying the plan is [schedule] plus [pending]. A task ID appears in at most one of
 * [schedule], [cancel] and [pending]; every [deliverNow] task is also in [cancel].
 */
data class ReminderPlan(
    val schedule: List<PlannedReminder>,
    val deliverNow: List<Task>,
    val cancel: Set<TaskId>,
    val pending: Set<TaskId>,
)

/**
 * Plans reminder alarms. Pure: [now] and [zone] are passed in.
 *
 * [candidates] are the unfinished tasks with a reminder (others are ignored). [scheduled] is the record of alarms set
 * by the previous check, and [delivered] the reminder value last delivered per task; both are keyed by task ID.
 *
 * For each candidate whose reminder value is not the one recorded as delivered, the reminder resolves to an instant in
 * [zone] ([resolveReminderInstant]):
 * - after [now]: scheduled, keeping the [limit] earliest; reminders at the same instant as the last one kept are kept
 *   too, so a group with one instant is never cut at the cap (R1-5);
 * - at or before [now], at most [lateWindow] ago, with that value in [scheduled]: delivered now when [reason]
 *   [ReconcileReason.deliversMissed], otherwise left pending (in the record, alarm untouched);
 * - anything else that has passed is never delivered: it is cancelled when it is in [scheduled].
 *
 * Every other ID in [scheduled] is cancelled.
 */
fun planReminders(
    candidates: List<Task>,
    now: Instant,
    zone: TimeZone,
    scheduled: Map<TaskId, LocalDateTime>,
    delivered: Map<TaskId, LocalDateTime>,
    reason: ReconcileReason,
    limit: Int = MAX_SCHEDULED_REMINDERS,
    lateWindow: Duration = MISSED_REMINDER_WINDOW,
): ReminderPlan {
    val future = mutableListOf<PlannedReminder>()
    val deliverNow = mutableListOf<Task>()
    val pending = mutableSetOf<TaskId>()
    candidates.forEach { task ->
        val reminder = task.reminderAt
        if (task.isCompleted || reminder == null || delivered[task.id] == reminder) return@forEach
        val at = reminder.resolveReminderInstant(zone)
        val wasScheduled = scheduled[task.id] == reminder
        when {
            at > now -> future += PlannedReminder(task.id, reminder, at)
            wasScheduled && now - at <= lateWindow ->
                if (reason.deliversMissed) deliverNow += task else pending += task.id
        }
    }
    val sorted = future.sortedWith(compareBy({ it.at }, { it.taskId.value }))
    val lastKept = sorted.getOrNull(limit - 1)?.at
    val schedule = if (lastKept == null) sorted else sorted.takeWhile { it.at <= lastKept }
    val kept = schedule.mapTo(mutableSetOf()) { it.taskId } + pending
    return ReminderPlan(
        schedule = schedule,
        deliverNow = deliverNow.sortedWith(compareBy({ it.reminderAt }, { it.id.value })),
        cancel = scheduled.keys - kept,
        pending = pending,
    )
}
