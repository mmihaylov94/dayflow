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

/**
 * Grid dates d of ([rule], [anchor]) with [after] < d <= [through], ascending; anchor is on the grid.
 *
 * Occurrence n is `anchor + n days` (daily) or `anchor + 7n days` (weekly), n >= 0, computed only on local dates, so
 * time zones, daylight saving and the year boundary have no effect. No date before [anchor] is on the grid.
 */
fun occurrenceDates(rule: RepeatRule, anchor: LocalDate, after: LocalDate, through: LocalDate): List<LocalDate> {
    val step = rule.stepDays
    val firstIndex = if (after < anchor) 0 else anchor.daysUntil(after) / step + 1
    val dates = mutableListOf<LocalDate>()
    var date = anchor.plus(firstIndex * step, DateTimeUnit.DAY)
    while (date <= through) {
        dates += date
        date = date.plus(step, DateTimeUnit.DAY)
    }
    return dates
}

/** Exclusive lower bound for catch-up: today − [CATCH_UP_DAYS]. */
fun catchUpFloor(today: LocalDate): LocalDate = today.minus(CATCH_UP_DAYS, DateTimeUnit.DAY)

/**
 * The last date to generate for: the later of the selected week's end and the end of the week after the current one,
 * capped at today + [MAX_HORIZON_DAYS].
 */
fun generationThrough(selected: WeekStart, current: WeekStart, today: LocalDate): LocalDate =
    minOf(maxOf(selected.endDate, current.next().endDate), today.plus(MAX_HORIZON_DAYS, DateTimeUnit.DAY))

/** The grid date that follows [date] under [rule]. */
internal fun nextOccurrenceDate(rule: RepeatRule, date: LocalDate): LocalDate =
    date.plus(rule.stepDays, DateTimeUnit.DAY)

/** Whether [date] is a grid date of ([rule], [anchor]). */
internal fun isOccurrenceDate(rule: RepeatRule, anchor: LocalDate, date: LocalDate): Boolean =
    date >= anchor && anchor.daysUntil(date) % rule.stepDays == 0

private val RepeatRule.stepDays: Int
    get() = when (this) {
        RepeatRule.DAILY -> 1
        RepeatRule.WEEKLY -> 7
        // Slice A1 makes the grid schedule-aware; until then no weekday series can be stored (write precondition).
        RepeatRule.WEEKDAYS -> throw UnsupportedOperationException("Weekday schedules have no fixed step")
    }
