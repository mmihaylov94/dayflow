package app.dayflow.task

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** Missed occurrences are generated only for dates after today minus this many days (U-1). */
const val CATCH_UP_DAYS: Int = 7

/** Generation never reaches further than this many days after today. */
const val MAX_HORIZON_DAYS: Int = 366

private const val DAYS_IN_WEEK = 7

/**
 * Grid dates d of ([schedule], [anchor]) with [after] < d <= [through], ascending; [anchor] is on the grid.
 *
 * - [RepeatRule.DAILY]: `anchor + n days`; [RepeatRule.WEEKLY] (Once per week): `anchor + 7n days`, n >= 0.
 * - [RepeatRule.WEEKDAYS] (Choose days): every date on or after [anchor] whose weekday is selected. Its anchor is
 *   always a selected day ([seriesStart]).
 *
 * Computed only on local dates, so time zones, daylight saving and the year boundary have no effect. No date before
 * [anchor] is on the grid.
 */
fun occurrenceDates(schedule: RepeatSchedule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate> {
    val dates = mutableListOf<LocalDate>()
    when (schedule.rule) {
        RepeatRule.DAILY, RepeatRule.WEEKLY -> {
            val step = schedule.rule.stepDays()
            val firstIndex = if (after < anchor) 0 else anchor.daysUntil(after) / step + 1
            var date = anchor.plus(firstIndex * step, DateTimeUnit.DAY)
            while (date <= through) {
                dates += date
                date = date.plus(step, DateTimeUnit.DAY)
            }
        }
        RepeatRule.WEEKDAYS -> {
            var date = maxOf(anchor, after.plus(1, DateTimeUnit.DAY))
            while (date <= through) {
                if (date.dayOfWeek in schedule.weekdays) dates += date
                date = date.plus(1, DateTimeUnit.DAY)
            }
        }
    }
    return dates
}

/** [occurrenceDates] for a rule without weekdays ([RepeatRule.DAILY] or [RepeatRule.WEEKLY]). */
fun occurrenceDates(rule: RepeatRule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate> =
    occurrenceDates(RepeatSchedule(rule), anchor, after, through)

/** Exclusive lower bound for catch-up: today − [CATCH_UP_DAYS]. */
fun catchUpFloor(today: LocalDate): LocalDate = today.minus(CATCH_UP_DAYS, DateTimeUnit.DAY)

/**
 * The last date to generate for: the later of the selected week's end and the end of the week after the current one,
 * capped at today + [MAX_HORIZON_DAYS].
 */
fun generationThrough(selected: WeekStart, current: WeekStart, today: LocalDate): LocalDate =
    minOf(maxOf(selected.endDate, current.next().endDate), today.plus(MAX_HORIZON_DAYS, DateTimeUnit.DAY))

/** The grid date that follows the grid date [date] under [schedule]. */
internal fun nextOccurrenceDate(schedule: RepeatSchedule, date: LocalDate): LocalDate = when (schedule.rule) {
    RepeatRule.DAILY, RepeatRule.WEEKLY -> date.plus(schedule.rule.stepDays(), DateTimeUnit.DAY)
    RepeatRule.WEEKDAYS -> firstSlotOnOrAfter(schedule, date.plus(1, DateTimeUnit.DAY))
}

/** [nextOccurrenceDate] for a rule without weekdays. */
internal fun nextOccurrenceDate(rule: RepeatRule, date: LocalDate): LocalDate =
    nextOccurrenceDate(RepeatSchedule(rule), date)

/** Whether [date] is a grid date of ([schedule], [anchor]). */
internal fun isOccurrenceDate(schedule: RepeatSchedule, anchor: LocalDate, date: LocalDate): Boolean =
    date >= anchor && when (schedule.rule) {
        RepeatRule.DAILY, RepeatRule.WEEKLY -> anchor.daysUntil(date) % schedule.rule.stepDays() == 0
        RepeatRule.WEEKDAYS -> date.dayOfWeek in schedule.weekdays
    }

/** [isOccurrenceDate] for a rule without weekdays. */
internal fun isOccurrenceDate(rule: RepeatRule, anchor: LocalDate, date: LocalDate): Boolean =
    isOccurrenceDate(RepeatSchedule(rule), anchor, date)

private fun RepeatRule.stepDays(): Int = when (this) {
    RepeatRule.DAILY -> 1
    RepeatRule.WEEKLY -> DAYS_IN_WEEK
    RepeatRule.WEEKDAYS -> throw IllegalArgumentException("A weekday schedule has no fixed step")
}

/**
 * Whether [date] is a slot of a day-based [schedule]: every day for [RepeatRule.DAILY], a selected weekday for
 * [RepeatRule.WEEKDAYS]. [RepeatRule.WEEKLY] has no slots; its grid follows its anchor.
 */
fun isSlot(schedule: RepeatSchedule, date: LocalDate): Boolean = when (schedule.rule) {
    RepeatRule.DAILY -> true
    RepeatRule.WEEKDAYS -> date.dayOfWeek in schedule.weekdays
    RepeatRule.WEEKLY -> throw IllegalArgumentException("Once per week has no slots")
}

/** The first slot ([isSlot]) of a day-based [schedule] on or after [date]; at most 6 days later. */
fun firstSlotOnOrAfter(schedule: RepeatSchedule, date: LocalDate): LocalDate {
    var day = date
    while (!isSlot(schedule, day)) day = day.plus(1, DateTimeUnit.DAY)
    return day
}

/**
 * The deadline offset a day-based [schedule] stores for an occurrence due on [deadline] (plan revision 003 section A):
 * `max(0, deadline − B)`. The base B is [deadline] itself when it is a slot; otherwise the latest slot before it in its
 * week, or, when none comes before it, the week's first slot. So it is 0 for [RepeatRule.DAILY] and whenever the
 * deadline's weekday is selected.
 */
fun dueOffsetDays(schedule: RepeatSchedule, deadline: LocalDate): Int {
    if (isSlot(schedule, deadline)) return 0
    val monday = WeekStart.containing(deadline).date
    var base: LocalDate? = null
    var day = monday
    while (day < deadline) {
        if (isSlot(schedule, day)) base = day
        day = day.plus(1, DateTimeUnit.DAY)
    }
    val b = base ?: firstSlotOnOrAfter(schedule, monday)
    return maxOf(0, b.daysUntil(deadline))
}

/**
 * The deadline of a generated occurrence on [occurrence] for a series storing [offsetDays] (null: an undated series):
 * `min(occurrence + offset, Sunday of the occurrence's week)`. With a non-negative offset it never falls before the
 * occurrence date and never leaves its week.
 */
fun generatedDueDate(occurrence: LocalDate, offsetDays: Int?): LocalDate? {
    val offset = offsetDays ?: return null
    return minOf(occurrence.plus(offset, DateTimeUnit.DAY), WeekStart.containing(occurrence).endDate)
}

/**
 * Where a new Daily or Choose-days series starts ([seriesStart]).
 * - [floor] (F) is the series' anchor and start date and the start of its generation: no date before it is ever
 *   generated, not even by catch-up.
 * - [slot] (S) is the edited row's occurrence date. It only places the row.
 * - [weekShift] (k) is the number of whole weeks the edited row moves forward: 0 when a slot is left in its week,
 *   otherwise its week becomes the week of [floor] and its deadline and reminder move by k weeks.
 * - [dueOffset] is the series' `due_offset_days` ([dueOffsetDays] of the shifted deadline), null for an undated series.
 */
data class SeriesStart(val floor: LocalDate, val slot: LocalDate, val weekShift: Int, val dueOffset: Int?)

/**
 * The start of a Daily or Choose-days [schedule] created, added to a task that never had a series, restarted or
 * re-enabled (plan revision 003 section A, owner decision Q4). Pure.
 *
 * - The earliest allowed date E is `max(week's Monday, today)`, raised to [position] (the chain position P, restart or
 *   re-enable only).
 * - F is the first slot on or after E; k is the number of weeks from [week] to F's week.
 * - S is the [deadline] moved forward k weeks when that is a slot on or after F; otherwise, and for an undated series,
 *   S = F.
 *
 * Not for Once per week ([RepeatRule.WEEKLY]), which keeps its v6 anchor.
 */
fun seriesStart(
    schedule: RepeatSchedule,
    week: WeekStart,
    today: LocalDate,
    deadline: LocalDate?,
    position: LocalDate?,
): SeriesStart {
    require(schedule.rule != RepeatRule.WEEKLY) { "Once per week keeps its own anchor" }
    val earliest = maxOf(week.date, today).let { if (position == null) it else maxOf(it, position) }
    val floor = firstSlotOnOrAfter(schedule, earliest)
    val weekShift = week.date.daysUntil(WeekStart.containing(floor).date) / DAYS_IN_WEEK
    val shifted = deadline?.plus(weekShift * DAYS_IN_WEEK, DateTimeUnit.DAY)
    val slot = if (shifted != null && shifted >= floor && isSlot(schedule, shifted)) shifted else floor
    return SeriesStart(floor, slot, weekShift, shifted?.let { dueOffsetDays(schedule, it) })
}
