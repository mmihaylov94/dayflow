package app.dayflow.data

import app.dayflow.goals.GoalId
import app.dayflow.task.CategoryId
import app.dayflow.task.ChainPiece
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistProgress
import app.dayflow.task.MAX_REPEAT_COUNT
import app.dayflow.task.MIN_REPEAT_COUNT
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.task.remainingSlots
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber

/**
 * Maps a stored row to the domain model. The category id is kept as stored, even when it is not in the catalog (only an
 * out-of-band edit can cause that): the row is never dropped or re-categorized and renders as "Unknown category"
 * (AC-CS14).
 *
 * [repeatRule], [seriesUntil], [seriesWeekdays], [chainContinues] and [chainActiveAfter] are the joined series columns
 * ([TaskWithSeries]); a row with a series link needs them, and a broken link (missing series, unknown rule or missing
 * occurrence date) fails loudly too. An unknown `content_mode` or `priority`, or a malformed `planned_time`, fails loudly
 * as well. [checklistDone] and [checklistTotal] are the row's item counts; they become [Task.checklistProgress] for a
 * checklist task only. [end] and [endDate] become the occurrence's repeat end ([TaskWithSeries.toTask] computes them).
 */
internal fun TaskEntity.toTask(
    repeatRule: String? = null,
    seriesUntil: String? = null,
    seriesWeekdays: String? = null,
    chainContinues: Boolean = false,
    chainActiveAfter: Boolean = false,
    checklistDone: Int = 0,
    checklistTotal: Int = 0,
    end: RepeatEnd = RepeatEnd.Never,
    endDate: LocalDate? = null,
): Task = Task(
    id = TaskId(id),
    title = title,
    categoryId = CategoryId(categoryId),
    notes = notes,
    weekStart = weekStart?.let { WeekStart.containing(LocalDate.parse(it)) },
    createdAt = Instant.fromEpochMilliseconds(createdAt),
    updatedAt = Instant.fromEpochMilliseconds(updatedAt),
    completedAt = completedAt?.let(Instant::fromEpochMilliseconds),
    dueDate = dueDate?.let(LocalDate::parse),
    occurrence = seriesId?.let { series ->
        Occurrence(
            seriesId = SeriesId(series),
            occurrenceDate = LocalDate.parse(
                occurrenceDate ?: throw IllegalStateException("Task $id in series $series has no occurrence date"),
            ),
            rule = repeatRule?.let(RepeatRule::fromId)
                ?: throw IllegalStateException("Task $id has missing series $series or unknown rule '$repeatRule'"),
            seriesUntil = seriesUntil?.let(LocalDate::parse),
            chainContinues = chainContinues,
            chainActiveAfter = chainActiveAfter,
            weekdays = weekdaysFromStorage(seriesWeekdays, "series $series"),
            end = end,
            endDate = endDate,
        )
    },
    reminderAt = reminderAt?.let(::reminderFromStorage),
    reopenedAt = reopenedAt?.let(Instant::fromEpochMilliseconds),
    contentMode = contentMode(),
    checklistProgress = ChecklistProgress(checklistDone, checklistTotal).takeIf {
        contentMode() == TaskContentMode.CHECKLIST
    },
    priority = TaskPriority.fromId(priority)
        ?: throw IllegalStateException("Task $id has unknown priority '$priority'"),
    plannedTime = plannedTime?.let(::plannedTimeFromStorage),
    goalId = goalId?.let(::GoalId),
)

/**
 * The row as a [Task], with [Occurrence.end] and [Occurrence.endDate] from its chain's end piece. Repositories call it
 * only through [toTasksWithEnds], which reads [pieces]:
 * - the chain has no end ([TaskWithSeries.chainEnd] null): [RepeatEnd.Never];
 * - the end piece has an "After N" count: [RepeatEnd.AfterCount] with the slots left from this occurrence through the
 *   chain's end ([chainRemaining]) over [pieces], the active pieces of the row's chain; it falls back to a date end when
 *   they are not given or the count cannot be taken (an open or inconsistent piece, or no slot left);
 * - otherwise [RepeatEnd.OnDate] of the chain end.
 *
 * The end date is the chain end in both limited cases. A chain with no active piece left (every piece ended before its
 * anchor) reads as ending on the row's own series' last date.
 */
internal fun TaskWithSeries.toTask(pieces: Map<String, List<TaskSeriesEntity>>): Task {
    val (end, endDate) = occurrenceEnd(pieces)
    return task.toTask(
        repeatRule,
        untilDate,
        weekdays,
        chainContinues,
        chainActiveAfter,
        checklistDone,
        checklistTotal,
        end,
        endDate,
    )
}

private fun TaskWithSeries.occurrenceEnd(pieces: Map<String, List<TaskSeriesEntity>>): Pair<RepeatEnd, LocalDate?> {
    val seriesId = task.seriesId ?: return RepeatEnd.Never to null
    if (!chainActive) {
        val own = untilDate?.let(LocalDate::parse) ?: return RepeatEnd.Never to null
        return RepeatEnd.OnDate(own) to own
    }
    val end = chainEnd?.let(LocalDate::parse) ?: return RepeatEnd.Never to null
    val count = chainEndCount ?: return RepeatEnd.OnDate(end) to end
    val chain = chainId?.let(pieces::get) ?: return RepeatEnd.OnDate(end) to end
    val occurrenceDate = task.occurrenceDate?.let(LocalDate::parse) ?: return RepeatEnd.OnDate(end) to end
    val own = ChainPiece(
        schedule = scheduleFromStorage(repeatRule, weekdays, "Series $seriesId"),
        anchor = LocalDate.parse(checkNotNull(anchorDate) { "Series $seriesId has no anchor" }),
        start = LocalDate.parse(checkNotNull(startDate) { "Series $seriesId has no start" }),
        until = untilDate?.let(LocalDate::parse),
    )
    val remaining = chainRemaining(seriesId, own, occurrenceDate, chain)
    // A count the editor could not hold falls back to the date it stands for: below 1 (an inconsistent read) or above
    // MAX_REPEAT_COUNT, which a row of an earlier piece reaches when a later piece was given a new count (D014 M1).
    return if (remaining != null && remaining in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT && count >= MIN_REPEAT_COUNT) {
        RepeatEnd.AfterCount(remaining) to end
    } else {
        RepeatEnd.OnDate(end) to end
    }
}

/**
 * The slots left from the occurrence on [occurrenceDate] of the piece [own] (series [ownId]) through its chain's end
 * ([remainingSlots]), where [chain] are the chain's active pieces; null when [own] or a piece after the occurrence's
 * chain position has no end, which only an open chain (never counted) or an inconsistent read can give.
 */
internal fun chainRemaining(
    ownId: String,
    own: ChainPiece,
    occurrenceDate: LocalDate,
    chain: List<TaskSeriesEntity>,
): Int? {
    if (own.until == null) return null
    val position = maxOf(occurrenceDate, own.start)
    val later = chain.filter { it.id != ownId && LocalDate.parse(it.startDate) > position }.map { it.toChainPiece() }
    if (later.any { it.until == null }) return null
    return remainingSlots(own, occurrenceDate, later)
}

/** This piece as the remaining-count rule sees it. */
internal fun TaskSeriesEntity.toChainPiece(): ChainPiece = ChainPiece(
    schedule = scheduleFromStorage(repeatRule, weekdays, "Series $id"),
    anchor = LocalDate.parse(anchorDate),
    start = LocalDate.parse(startDate),
    until = untilDate?.let(LocalDate::parse),
)

/** A stored rule and weekdays as a [RepeatSchedule]; an unknown rule or mismatched weekdays fail loudly. */
internal fun scheduleFromStorage(rule: String?, weekdays: String?, owner: String): RepeatSchedule {
    val repeatRule = rule?.let(RepeatRule::fromId) ?: throw IllegalStateException("$owner has unknown rule '$rule'")
    val days = weekdaysFromStorage(weekdays, owner)
    check((repeatRule == RepeatRule.WEEKDAYS) == days.isNotEmpty()) { "$owner has rule '$rule' with weekdays '$weekdays'" }
    return RepeatSchedule(repeatRule, days)
}

/** Reads a stored `planned_time` (`HH:mm`); a malformed value can only come from an out-of-band edit and fails loudly. */
internal fun plannedTimeFromStorage(value: String): LocalTime = LocalTime.parse(value)

/** Ascending ISO day numbers joined by commas (`1,3,5`), as stored in `weekdays`; null for an empty set. */
internal fun Set<DayOfWeek>.toWeekdaysStorage(): String? =
    takeIf { it.isNotEmpty() }?.map { it.isoDayNumber }?.sorted()?.joinToString(",")

/**
 * Reads a stored `weekdays` value of [owner]; null is the empty set. A malformed value (not ascending distinct day
 * numbers 1 to 7) can only come from an out-of-band edit and fails loudly.
 */
internal fun weekdaysFromStorage(value: String?, owner: String): Set<DayOfWeek> {
    if (value == null) return emptySet()
    val numbers = value.split(',').map {
        it.toIntOrNull()?.takeIf { n -> n in 1..7 } ?: throw IllegalStateException("$owner has invalid weekdays '$value'")
    }
    if (numbers.isEmpty() || numbers != numbers.distinct().sorted()) {
        throw IllegalStateException("$owner has invalid weekdays '$value'")
    }
    return numbers.mapTo(linkedSetOf()) { DayOfWeek(it) }
}

/** The stored content mode; an unknown id can only come from an out-of-band edit and fails loudly. */
internal fun TaskEntity.contentMode(): TaskContentMode = TaskContentMode.fromId(contentMode)
    ?: throw IllegalStateException("Task $id has unknown content mode '$contentMode'")

/** One task's items, read in display order, as the app shows them at positions 0..n-1. */
internal fun List<TaskChecklistItemEntity>.toChecklistItems(): List<ChecklistItem> =
    mapIndexed { position, row -> row.toChecklistItem(position) }

/** The stored item at its visible [position] (its rank within its task). */
internal fun TaskChecklistItemEntity.toChecklistItem(position: Int): ChecklistItem = ChecklistItem(
    id = ChecklistItemId(id),
    title = title,
    position = position,
    checkedAt = checkedAt?.let(Instant::fromEpochMilliseconds),
    checkedByCompletion = checkedByCompletion,
    sourceListId = sourceListId,
    sourceItemId = sourceItemId,
)

/** ISO-8601 `yyyy-MM-dd`, as stored in the date columns. */
internal fun LocalDate.toStorage(): String = toString()

/** ISO-8601 Monday, as stored in `week_start`. */
internal fun WeekStart.toStorage(): String = toString()

/** ISO-8601 Monday, as stored in `week_start`; null (the Inbox) stays null. */
internal fun WeekStart?.toStorage(): String? = this?.toString()

/** `yyyy-MM-ddTHH:mm`, as stored in `reminder_at`: minute precision, so text order is time order. */
internal fun LocalDateTime.toReminderStorage(): String = "${date}T${time.toStorage()}"

/** Reads a stored `reminder_at`; a malformed value can only come from an out-of-band edit and fails loudly. */
internal fun reminderFromStorage(value: String): LocalDateTime = LocalDateTime.parse(value)

/** `HH:mm`, as stored in `task_series.reminder_time`. */
internal fun LocalTime.toStorage(): String =
    "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

/** Epoch milliseconds UTC, as stored in the instant columns. */
internal fun Instant.toStorage(): Long = toEpochMilliseconds()

/**
 * The current instant truncated to whole milliseconds, the precision that is stored. Using it for every write
 * means a returned [Task] equals the same task read back later.
 */
internal fun Clock.nowForStorage(): Instant = Instant.fromEpochMilliseconds(now().toEpochMilliseconds())
