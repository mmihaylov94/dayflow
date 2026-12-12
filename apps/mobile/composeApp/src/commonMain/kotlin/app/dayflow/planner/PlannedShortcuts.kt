package app.dayflow.planner

import app.dayflow.task.WeekStart
import app.dayflow.task.contains
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** The editor's Planned day shortcuts (V2 section 1, B8). */
enum class DayShortcut { TODAY, TOMORROW }

/**
 * The shortcuts the editor shows for a task in [week] on [today] (B8): derived, never stored, so they follow the editor's
 * week, midnight and a time-zone change by recomposition.
 * - No week (the Backlog): Today and Tomorrow.
 * - The week containing [today]: Today, and Tomorrow only while tomorrow is in that week (never on Sunday).
 * - Any other week: none.
 *
 * An invalid shortcut is hidden, not disabled. Pick date and Clear are always shown.
 */
fun plannedDayShortcuts(week: WeekStart?, today: LocalDate): Set<DayShortcut> {
    if (week == null) return setOf(DayShortcut.TODAY, DayShortcut.TOMORROW)
    if (!week.contains(today)) return emptySet()
    val tomorrow = today.plus(1, DateTimeUnit.DAY)
    return if (week.contains(tomorrow)) setOf(DayShortcut.TODAY, DayShortcut.TOMORROW) else setOf(DayShortcut.TODAY)
}

/** The date [shortcut] sets relative to [today]. */
fun DayShortcut.date(today: LocalDate): LocalDate = when (this) {
    DayShortcut.TODAY -> today
    DayShortcut.TOMORROW -> today.plus(1, DateTimeUnit.DAY)
}

/**
 * Whether Pick date shows selected: a planned [day] is set and no visible shortcut in [shortcuts] names it (critique
 * finding 10), so on a week other than the current one any set day selects Pick date.
 */
fun pickDateSelected(day: LocalDate?, shortcuts: Set<DayShortcut>, today: LocalDate): Boolean =
    day != null && shortcuts.none { it.date(today) == day }
