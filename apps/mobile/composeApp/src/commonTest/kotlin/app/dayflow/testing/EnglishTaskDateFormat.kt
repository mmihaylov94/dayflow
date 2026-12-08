package app.dayflow.testing

import app.dayflow.planner.TaskDateFormat
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.format.DayOfWeekNames
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number

/**
 * A fixed English [TaskDateFormat] for shared tests, in the shapes the Android formatter gives for en-GB (F001 FU3):
 * "Thu 31 Dec", "31 Dec", spoken "Thursday 31 December", full "Thursday 31 December 2026" and the reminder
 * "30/12/2026, 09:00" (24-hour) or "30/12/2026, 9:00 am" (12-hour); " 2027" is added when a year is asked for. The real
 * locale output is checked in `AndroidTaskDateFormatTest`. Test-only; production has no English fallback.
 */
object EnglishTaskDateFormat : TaskDateFormat {
    override fun weekdayDayMonth(date: LocalDate, withYear: Boolean): String =
        "${shortWeekday(date)} ${dayMonth(date, withYear)}"

    override fun dayMonth(date: LocalDate, withYear: Boolean): String =
        year("${date.day} ${MonthNames.ENGLISH_ABBREVIATED.names[date.month.number - 1]}", date, withYear)

    override fun spokenDate(date: LocalDate, withYear: Boolean): String =
        year("${fullWeekday(date)} ${date.day} ${MonthNames.ENGLISH_FULL.names[date.month.number - 1]}", date, withYear)

    override fun fullDate(date: LocalDate): String = spokenDate(date, withYear = true)

    override fun reminder(value: LocalDateTime, is24Hour: Boolean): String {
        val d = value.date
        val numeric = "${two(d.day)}/${two(d.month.number)}/${d.year}"
        val time = if (is24Hour) {
            "${two(value.hour)}:${two(value.minute)}"
        } else {
            val hour = (value.hour + 11) % 12 + 1
            "$hour:${two(value.minute)} ${if (value.hour < 12) "am" else "pm"}"
        }
        return "$numeric, $time"
    }

    private fun shortWeekday(date: LocalDate) = DayOfWeekNames.ENGLISH_ABBREVIATED.names[date.dayOfWeek.isoDayNumber - 1]

    private fun fullWeekday(date: LocalDate) = DayOfWeekNames.ENGLISH_FULL.names[date.dayOfWeek.isoDayNumber - 1]

    private fun year(text: String, date: LocalDate, withYear: Boolean) = if (withYear) "$text ${date.year}" else text

    private fun two(value: Int) = value.toString().padStart(2, '0')
}
