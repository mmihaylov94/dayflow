package app.dayflow.testing

import app.dayflow.planner.TaskDateFormat
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/**
 * A [TaskDateFormat] that names the form and value it was asked for, for example "wdm(2026-12-11)" or "dm+y(2027-01-01)",
 * so a test can show that a label takes every date from the formatter and adds the year exactly when asked to, with no
 * fixed-language date left in shared code.
 */
object TaggingTaskDateFormat : TaskDateFormat {
    override fun weekdayDayMonth(date: LocalDate, withYear: Boolean) = tag("wdm", date, withYear)

    override fun dayMonth(date: LocalDate, withYear: Boolean) = tag("dm", date, withYear)

    override fun spokenDate(date: LocalDate, withYear: Boolean) = tag("spoken", date, withYear)

    override fun fullDate(date: LocalDate) = "full($date)"

    override fun reminder(value: LocalDateTime, is24Hour: Boolean) = "reminder${if (is24Hour) "24" else "12"}($value)"

    private fun tag(form: String, date: LocalDate, withYear: Boolean) = "$form${if (withYear) "+y" else ""}($date)"
}
