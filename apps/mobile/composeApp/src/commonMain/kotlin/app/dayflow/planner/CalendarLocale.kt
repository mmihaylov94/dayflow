package app.dayflow.planner

import androidx.compose.material3.CalendarLocale
import androidx.compose.runtime.Composable

/**
 * The device locale with Monday as the first day of the week, for the date picker's calendar grid. Month and weekday
 * names, the selected-date display and the date-entry pattern still follow the device locale; only the first column
 * changes.
 */
@Composable
internal expect fun rememberMondayFirstCalendarLocale(): CalendarLocale
