package app.dayflow.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LocalContentColor
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus

private val RowShape = RoundedCornerShape(12.dp)

/** The week number column is a little wider than a day column (prototype `.week-calendar` columns). */
private const val WEEK_NUMBER_WEIGHT = 1.15f

/**
 * The Monday-to-Sunday weeks [month]'s grid shows, top to bottom: from the week containing the 1st through the week
 * containing the last day. December 2026 gives the weeks of 30 Nov, 7, 14, 21 and 28 Dec (ISO weeks 49–53); January
 * 2027 starts with the week of 28 Dec 2026 (week 53), then 4 Jan 2027 (week 1). Pure local-date arithmetic.
 */
internal fun weekPickerRows(month: YearMonth): List<WeekStart> {
    val last = month.lastDay
    return generateSequence(WeekStart.containing(month.firstDay)) { it.next() }.takeWhile { it.date <= last }.toList()
}

/**
 * The week picker (AC-TF5 to AC-TF7, prototype `weekCalendar`), a modal sheet titled "Choose week": This week and Next
 * week, the "Selected week: {range}" line, the month title between previous- and next-month arrows, then [month]'s
 * Monday-first grid with a "Wk" column of ISO week numbers ([isoWeekNumber]) and locale weekday headings. Each Mon–Sun
 * row, adjacent-month days included (muted), is one selection target, named "Week {n}, {spoken range}" with role
 * Button and its selected state; [selected]'s row is filled. Then Cancel and [confirmText] ("Show week" when browsing;
 * the editor passes "Use week"). [extraContent], if any, sits under the grid (the editor's Move to Inbox).
 *
 * Stateless: the month arrows and a horizontal swipe on the month area call [onPreviousMonth] / [onNextMonth] (only the
 * shown month changes, one month per gesture), a row [onSelectWeek], the shortcuts [onThisWeek] / [onNextWeek]. Cancel,
 * Back, a downward swipe or a tap outside call [onDismiss], which keeps the original week; only [onConfirm] acts on
 * [selected].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekPickerDialog(
    selected: WeekStart,
    month: YearMonth,
    confirmText: String,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectWeek: (WeekStart) -> Unit,
    onThisWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    extraContent: (@Composable () -> Unit)? = null,
) {
    val ranges = LocalWeekRangeFormat.current
    val weekdays = rememberWeekdayNames()
    // The claimed month drag's direction (+1 next, -1 previous, 0 none) tints the matching month arrow.
    var turn by remember { mutableIntStateOf(0) }
    // The sheet's window has its own second-pointer guard (F001 G2), provided into the sheet (CompositionLocals reach
    // it). The window hook covers real input in the whole sheet window, backdrop, strip and insets included (F002).
    // The Compose guard nodes on the drag handle and on the content (which also takes the bottom inset padding) remain
    // for Compose test injection and as a fallback; see ShortcutGestureGuard for why not on the sheet's `modifier`.
    val gestureGuard = rememberShortcutGestureGuard()
    CompositionLocalProvider(LocalShortcutGestureGuard provides gestureGuard) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            dragHandle = { GuardedDragHandle(gestureGuard) },
            contentWindowInsets = { sheetTopInsets() },
        ) {
            InstallWindowGestureGuard(gestureGuard)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shortcutGestureGuard(gestureGuard)
                    .windowInsetsPadding(sheetBottomInsets())
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                Text(
                    text = PlannerText.CHOOSE_WEEK,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onThisWeek, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(PlannerText.THIS_WEEK)
                    }
                    TextButton(onClick = onNextWeek, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(PlannerText.NEXT_WEEK)
                    }
                }
                // The month area: a horizontal swipe shows the next (left) or previous (right) month; the selected week
                // stays (AC-TF51). It starts anywhere in it, the week-number column included.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .testTag(PlannerTestTags.PICKER_MONTH_AREA)
                        .periodSwipe(onTurn = { turn = it }) { step ->
                            if (step > 0) onNextMonth() else onPreviousMonth()
                        },
                ) {
                    Text(
                        text = PlannerText.selectedWeek(ranges.formatForDisplay(selected)),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(vertical = 8.dp)
                            .semantics {
                                contentDescription = PlannerText.selectedWeek(ranges.describe(selected))
                                liveRegion = LiveRegionMode.Polite
                            },
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SwipeArrowButton(
                            icon = PlannerIcons.ChevronLeft,
                            contentDescription = PlannerText.PREVIOUS_MONTH_LABEL,
                            highlighted = turn < 0,
                            highlightColor = MaterialTheme.colorScheme.surfaceVariant,
                            onClick = onPreviousMonth,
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
                            onClick = onNextMonth,
                        )
                    }
                    // The headings only explain the columns; each row's own name carries its week and dates.
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics {},
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HeadingCell(PlannerText.WEEK_NUMBER_COLUMN, Modifier.weight(WEEK_NUMBER_WEIGHT))
                        weekdays.short.forEach { HeadingCell(it, Modifier.weight(1f)) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        weekPickerRows(month).forEach { week ->
                            WeekRow(
                                week = week,
                                month = month,
                                isSelected = week == selected,
                                label = PlannerText.weekRowLabel(isoWeekNumber(week), ranges.describe(week)),
                                onSelect = { onSelectWeek(week) },
                            )
                        }
                    }
                }
                extraContent?.invoke()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(PlannerText.CANCEL) }
                    Button(onClick = onConfirm, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text(confirmText)
                    }
                }
            }
        }
    }
}

@Composable
private fun HeadingCell(text: String, modifier: Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier,
    )
}

/**
 * One Mon–Sun row, at least 48 dp high: the bold ISO week number with a rule after it, then the seven day numbers,
 * those outside [month] muted. The whole row is one target; the day numbers are not separate nodes.
 */
@Composable
private fun WeekRow(week: WeekStart, month: YearMonth, isSelected: Boolean, label: String, onSelect: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val content = if (isSelected) scheme.onPrimary else scheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RowShape)
            .background(if (isSelected) scheme.primary else Color.Transparent)
            // One semantics declaration (N2): it comes before selectable, so it replaces selectable's own role, state
            // and click action instead of declaring the click a second time; selectable keeps the touch handling.
            .clearAndSetSemantics {
                contentDescription = label
                role = Role.Button
                selected = isSelected
                onClick {
                    onSelect()
                    true
                }
            }
            .selectable(selected = isSelected, role = Role.Button, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides content) {
            Row(Modifier.weight(WEEK_NUMBER_WEIGHT), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = isoWeekNumber(week).toString(),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .width(1.dp)
                        .height(24.dp)
                        .background(if (isSelected) scheme.onPrimary.copy(alpha = 0.4f) else scheme.outlineVariant),
                )
            }
            for (offset in 0 until 7) {
                val day = week.date.plus(offset, DateTimeUnit.DAY)
                val inMonth = day.year == month.year && day.month == month.month
                Text(
                    text = day.day.toString(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = when {
                        isSelected -> content
                        inMonth -> scheme.onSurface
                        else -> scheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
