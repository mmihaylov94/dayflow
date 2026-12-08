package app.dayflow.task

import kotlin.jvm.JvmInline
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn

/**
 * The Monday that starts a Monday–Sunday week. A task's assigned week is this calendar date, never a timestamp,
 * so clock or timezone changes cannot move a task.
 *
 * The constructor is private: the only way to obtain a value is [containing] (or [current], [next], [previous]),
 * so a non-Monday week start cannot exist.
 */
@JvmInline
value class WeekStart private constructor(val date: LocalDate) : Comparable<WeekStart> {

    /** The Sunday that ends this week. */
    val endDate: LocalDate get() = date.plus(DAYS_IN_WEEK - 1, DateTimeUnit.DAY)

    fun next(): WeekStart = WeekStart(date.plus(DAYS_IN_WEEK, DateTimeUnit.DAY))

    fun previous(): WeekStart = WeekStart(date.minus(DAYS_IN_WEEK, DateTimeUnit.DAY))

    override fun compareTo(other: WeekStart): Int = date.compareTo(other.date)

    /** ISO-8601 `yyyy-MM-dd` of the Monday. */
    override fun toString(): String = date.toString()

    companion object {
        private const val DAYS_IN_WEEK = 7

        /** The week whose Monday is on or before [date]. */
        fun containing(date: LocalDate): WeekStart =
            WeekStart(date.minus(date.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY))

        /**
         * The week containing today's local date in [timeZone] according to [clock]. Production callers pass
         * `Clock.System` and `TimeZone.currentSystemDefault()`; tests inject fixed values.
         */
        fun current(clock: Clock, timeZone: TimeZone): WeekStart = containing(clock.todayIn(timeZone))
    }
}

/**
 * The ISO 8601 week number (1 to 53) of [week]: the week that contains a year's first Thursday is week 1 of that year,
 * so a week belongs to the year of its Thursday. For example, Mon 28 Dec 2026 to Sun 3 Jan 2027 is week 53 of 2026 and
 * the week of Mon 4 Jan 2027 is week 1 of 2027. Pure local-date arithmetic.
 */
fun isoWeekNumber(week: WeekStart): Int {
    val thursday = week.date.plus(THURSDAY_OFFSET_DAYS, DateTimeUnit.DAY)
    return (thursday.dayOfYear - 1) / DAYS_PER_WEEK + 1
}

private const val THURSDAY_OFFSET_DAYS = 3
private const val DAYS_PER_WEEK = 7
