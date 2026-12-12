package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.task.WeekStart
import app.dayflow.task.contains
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.yearMonth

// The Dayflow date calendar (AC-TF52, AC-TF61, D-71): a Monday-first month grid that replaces Material's date picker
// for the planned day, the repeat end date, the reminder date and a move conflict's date. There is no typed-date mode.

/**
 * The months the calendar can show: null (any month) without [bounds]; otherwise the month of [bounds]'s Monday through
 * the month of its Sunday, so a week spanning two months (or a year end, 28 Dec 2026 to 3 Jan 2027) reaches both.
 */
internal fun browsableMonths(bounds: WeekStart?): ClosedRange<YearMonth>? =
    bounds?.let { it.date.yearMonth..it.endDate.yearMonth }

/** Whether a month arrow or swipe of [step] (+1 next, -1 previous) from [month] stays within [browsableMonths]. */
internal fun canStepMonth(month: YearMonth, step: Int, bounds: WeekStart?): Boolean {
    val range = browsableMonths(bounds) ?: return true
    return month.plus(step, DateTimeUnit.MONTH) in range
}

/** [month] moved by [step] months, or [month] unchanged when [canStepMonth] is false. */
internal fun stepMonth(month: YearMonth, step: Int, bounds: WeekStart?): YearMonth =
    if (canStepMonth(month, step, bounds)) month.plus(step, DateTimeUnit.MONTH) else month

/**
 * [month]'s grid cells, Monday first: null for each blank before the 1st and after the last day, so the size is a
 * multiple of 7. February 2027 (starting on a Monday) has no leading blank; November 2026 (starting on a Sunday) has six.
 */
internal fun calendarMonthCells(month: YearMonth): List<LocalDate?> {
    val first = month.firstDay
    val leading = first.dayOfWeek.isoDayNumber - 1
    val days = month.lastDay.day
    val trailing = (DAYS_PER_WEEK - (leading + days) % DAYS_PER_WEEK) % DAYS_PER_WEEK
    return List(leading) { null } + List(days) { LocalDate(month.year, month.month, it + 1) } + List(trailing) { null }
}

/** Whether [date] can be chosen: any date without [bounds], otherwise only [bounds]'s Monday to Sunday. */
internal fun isSelectableDay(date: LocalDate, bounds: WeekStart?): Boolean = bounds == null || bounds.contains(date)

private const val DAYS_PER_WEEK = 7

/** [month] moved into [browsableMonths] when it lies outside it (the nearest end); unchanged otherwise. */
private fun clampMonth(month: YearMonth, bounds: WeekStart?): YearMonth {
    val range = browsableMonths(bounds) ?: return month
    return month.coerceIn(range.start, range.endInclusive)
}

/**
 * The date calendar in a dialog (AC-TF61), opened on [initial] and its month, with [title] ("Choose a planned day" or
 * "Choose the reminder date"), Cancel and [confirmText] ("Use date" for the due and conflict dates, "Next" for the
 * reminder date). With [bounds] only that Monday–Sunday week can be chosen (section 9) and the arrows and swipes reach
 * only the months it touches; without, any date and month. Material's [DatePickerDialog] is only the container, so the
 * dialog window and its stacking stay as before. The selection and the shown month are saved as ISO strings, so they
 * survive rotation; Back and tapping outside cancel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DueDatePickerDialog(
    initial: LocalDate,
    title: String,
    confirmText: String,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
    bounds: WeekStart? = null,
) {
    var selectedIso by rememberSaveable(bounds) { mutableStateOf(initial.toString()) }
    var monthIso by rememberSaveable(bounds) { mutableStateOf(clampMonth(initial.yearMonth, bounds).toString()) }
    val selected = LocalDate.parse(selectedIso)
    val month = YearMonth.parse(monthIso)
    val canConfirm = isSelectableDay(selected, bounds)
    // The dialog's window has its own second-pointer guard (F001 G2), provided into the dialog (CompositionLocals reach
    // it). The window hook covers real input in the dialog window, including touches around the box (F002); the
    // Compose guard on the dialog box (calendar and buttons) remains for Compose test injection and as a fallback.
    val gestureGuard = rememberShortcutGestureGuard()
    CompositionLocalProvider(LocalShortcutGestureGuard provides gestureGuard) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = { if (canConfirm) onPick(selected) }, enabled = canConfirm) { Text(confirmText) }
            },
            modifier = Modifier.shortcutGestureGuard(gestureGuard),
            dismissButton = { TextButton(onClick = onDismiss) { Text(PlannerText.CANCEL) } },
        ) {
            InstallWindowGestureGuard(gestureGuard)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 16.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { heading() },
                )
                DateCalendar(
                    selected = selected,
                    month = month,
                    bounds = bounds,
                    onSelect = { selectedIso = it.toString() },
                    onStep = { step -> monthIso = stepMonth(month, step, bounds).toString() },
                )
            }
        }
    }
}

/**
 * The calendar body (prototype `calendarGrid`): [selected] as the locale's full date (announced politely), [month]'s
 * locale title between the previous- and next-month arrows, Monday-first weekday headings, then a grid of day buttons at
 * least 48 dp high in the locale's digits. Each day is named by its full date with role Button and a selected state;
 * days outside [bounds] are disabled and the blanks are empty. The arrows and a horizontal swipe on this area call
 * [onStep] (+1 next, -1 previous) only when [canStepMonth] allows; beyond the bound the arrow is disabled.
 */
@Composable
private fun DateCalendar(
    selected: LocalDate,
    month: YearMonth,
    bounds: WeekStart?,
    onSelect: (LocalDate) -> Unit,
    onStep: (Int) -> Unit,
) {
    val dates = LocalTaskDateFormat.current
    val ranges = LocalWeekRangeFormat.current
    val weekdays = rememberWeekdayNames()
    val canPrevious = canStepMonth(month, -1, bounds)
    val canNext = canStepMonth(month, 1, bounds)
    // The claimed month drag's direction (+1 next, -1 previous, 0 none) tints that arrow, only while it is enabled.
    var turn by remember { mutableIntStateOf(0) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(PlannerTestTags.DATE_CALENDAR)
            // The dialog's window is inset from the screen, so there is no edge zone (AC-TF61).
            .periodSwipe(edgeZone = false, onTurn = { turn = it }) { step ->
                if (canStepMonth(month, step, bounds)) onStep(step)
            },
    ) {
        Text(
            text = dates.fullDate(selected),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SwipeArrowButton(
                icon = PlannerIcons.ChevronLeft,
                contentDescription = PlannerText.PREVIOUS_MONTH_LABEL,
                highlighted = turn < 0,
                highlightColor = MaterialTheme.colorScheme.surfaceVariant,
                onClick = { onStep(-1) },
                enabled = canPrevious,
            )
            Text(
                text = ranges.monthTitle(month.year, month.month),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            SwipeArrowButton(
                icon = PlannerIcons.ChevronRight,
                contentDescription = PlannerText.NEXT_MONTH_LABEL,
                highlighted = turn > 0,
                highlightColor = MaterialTheme.colorScheme.surfaceVariant,
                onClick = { onStep(1) },
                enabled = canNext,
            )
        }
        // The headings only explain the columns; each day's own name carries its full date.
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics {}) {
            weekdays.short.forEach {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            calendarMonthCells(month).chunked(DAYS_PER_WEEK).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    week.forEach { day ->
                        if (day == null) {
                            Spacer(Modifier.weight(1f).heightIn(min = 48.dp))
                        } else {
                            DayCell(
                                text = dates.dayOfMonth(day),
                                label = dates.fullDate(day),
                                isSelected = day == selected,
                                enabled = isSelectableDay(day, bounds),
                                onSelect = { onSelect(day) },
                                modifier = Modifier.weight(1f).testTag(PlannerTestTags.dateDay(day)),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One day button, at least 48 dp high: the day number in a circle, filled when [isSelected], muted when not [enabled].
 * One semantics declaration names it [label] with role Button, its selected state and, while disabled, Disabled.
 */
@Composable
private fun DayCell(
    text: String,
    label: String,
    isSelected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                selected = isSelected
                if (!enabled) disabled()
                onClick {
                    if (enabled) onSelect()
                    enabled
                }
            }
            .selectable(selected = isSelected, enabled = enabled, role = Role.Button, onClick = onSelect),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isSelected) scheme.primary else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = when {
                    isSelected -> scheme.onPrimary
                    enabled -> scheme.onSurface
                    else -> scheme.onSurface.copy(alpha = 0.38f)
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}
