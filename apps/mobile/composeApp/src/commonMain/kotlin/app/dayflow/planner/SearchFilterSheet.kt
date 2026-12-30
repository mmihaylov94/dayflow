package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.yearMonth

/**
 * Search's filter sheet (AC-CS28 to AC-CS33): Category and Priority chips (multi-select, wrapping, names ellipsized),
 * Status (All, Incomplete, Completed; "Following Show completed" until one is chosen), Scheduling (All, Week with its
 * week picker, Backlog), Planned day (Start and End through the date picker, each clearable, the inline range error,
 * and "No planned day"), then "Clear all" and "Show results". Every change applies at once ([filters] is live); "Show
 * results" and dismissal only close the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun SearchFilterSheet(
    filters: SearchFilters,
    effectiveStatus: CompletionFilter,
    categories: List<Category>,
    currentWeek: WeekStart,
    today: LocalDate,
    onToggleCategory: (CategoryId) -> Unit,
    onTogglePriority: (TaskPriority) -> Unit,
    onSelectStatus: (CompletionFilter) -> Unit,
    onSelectScheduling: (SchedulingFilter) -> Unit,
    onSetRangeStart: (LocalDate?) -> Unit,
    onSetRangeEnd: (LocalDate?) -> Unit,
    onToggleUndated: () -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Which picker is open over the sheet: "week", "from" or "to"; the week picker's month is held here.
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerWeekIso by rememberSaveable { mutableStateOf(currentWeek.date.toString()) }
    var pickerMonthIso by rememberSaveable { mutableStateOf(currentWeek.date.yearMonth.toString()) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag(PlannerTestTags.SEARCH_FILTER_SHEET),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            Text(
                text = PlannerText.FILTERS,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            GroupLabel(PlannerText.FILTER_CATEGORY)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (category in categories) {
                    SelectChip(
                        label = category.name,
                        selected = category.id in filters.categories,
                        onClick = { onToggleCategory(category.id) },
                    )
                }
            }
            GroupLabel(PlannerText.FILTER_PRIORITY)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (priority in listOf(TaskPriority.HIGH, TaskPriority.MEDIUM, TaskPriority.LOW)) {
                    SelectChip(
                        label = PlannerText.priorityName(priority),
                        selected = priority in filters.priorities,
                        onClick = { onTogglePriority(priority) },
                    )
                }
            }
            GroupLabel(PlannerText.FILTER_STATUS)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((status, label) in listOf(
                    CompletionFilter.ALL to PlannerText.STATUS_ALL,
                    CompletionFilter.INCOMPLETE to PlannerText.STATUS_INCOMPLETE,
                    CompletionFilter.COMPLETED to PlannerText.STATUS_COMPLETED,
                )) {
                    SelectChip(label = label, selected = effectiveStatus == status, onClick = { onSelectStatus(status) })
                }
            }
            if (filters.status == null) {
                Text(
                    text = PlannerText.FOLLOWING_SHOW_COMPLETED,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            GroupLabel(PlannerText.FILTER_SCHEDULING)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectChip(
                    label = PlannerText.SCHEDULING_ALL,
                    spoken = PlannerText.SCHEDULING_ALL_LABEL,
                    selected = filters.scheduling == SchedulingFilter.All,
                    onClick = { onSelectScheduling(SchedulingFilter.All) },
                )
                SelectChip(
                    label = PlannerText.SCHEDULING_WEEK,
                    spoken = PlannerText.SCHEDULING_WEEK_LABEL,
                    selected = filters.scheduling is SchedulingFilter.Week,
                    onClick = {
                        val week = (filters.scheduling as? SchedulingFilter.Week)?.week ?: currentWeek
                        pickerWeekIso = week.date.toString()
                        pickerMonthIso = week.date.yearMonth.toString()
                        picker = "week"
                    },
                )
                SelectChip(
                    label = PlannerText.SCHEDULING_BACKLOG,
                    spoken = PlannerText.SCHEDULING_BACKLOG_LABEL,
                    selected = filters.scheduling == SchedulingFilter.Backlog,
                    onClick = { onSelectScheduling(SchedulingFilter.Backlog) },
                )
            }
            (filters.scheduling as? SchedulingFilter.Week)?.let { scheduled ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = LocalWeekRangeFormat.current.format(scheduled.week),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = {
                            pickerWeekIso = scheduled.week.date.toString()
                            pickerMonthIso = scheduled.week.date.yearMonth.toString()
                            picker = "week"
                        },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = PlannerText.CHANGE_WEEK },
                    ) { Text(PlannerText.CHANGE) }
                }
            }
            GroupLabel(PlannerText.FILTER_PLANNED_DAY)
            RangeBound(PlannerText.RANGE_START, filters.from, onChoose = { picker = "from" }, onClear = { onSetRangeStart(null) })
            RangeBound(PlannerText.RANGE_END, filters.to, onChoose = { picker = "to" }, onClear = { onSetRangeEnd(null) })
            if (filters.isRangeInvalid) {
                Text(
                    text = PlannerText.RANGE_INVALID,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            FlowRow {
                SelectChip(label = PlannerText.NO_PLANNED_DAY, selected = filters.undated, onClick = onToggleUndated)
            }
            Spacer(Modifier.size(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onClearAll, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(PlannerText.CLEAR_ALL)
                }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(PlannerText.SHOW_RESULTS)
                }
            }
        }
    }

    when (picker) {
        "week" -> WeekPickerDialog(
            selected = WeekStart.containing(LocalDate.parse(pickerWeekIso)),
            month = YearMonth.parse(pickerMonthIso),
            today = today,
            confirmText = PlannerText.CHOOSE_WEEK_CONFIRM,
            onPreviousMonth = { pickerMonthIso = YearMonth.parse(pickerMonthIso).minus(1, DateTimeUnit.MONTH).toString() },
            onNextMonth = { pickerMonthIso = YearMonth.parse(pickerMonthIso).plus(1, DateTimeUnit.MONTH).toString() },
            onSelectWeek = { pickerWeekIso = it.date.toString() },
            onThisWeek = {
                pickerWeekIso = currentWeek.date.toString()
                pickerMonthIso = currentWeek.date.yearMonth.toString()
            },
            onNextWeek = {
                val next = currentWeek.next()
                pickerWeekIso = next.date.toString()
                pickerMonthIso = next.date.yearMonth.toString()
            },
            onConfirm = {
                onSelectScheduling(SchedulingFilter.Week(WeekStart.containing(LocalDate.parse(pickerWeekIso))))
                picker = null
            },
            onDismiss = { picker = null },
        )
        "from", "to" -> {
            val isStart = picker == "from"
            val bound = if (isStart) PlannerText.RANGE_START else PlannerText.RANGE_END
            DueDatePickerDialog(
                initial = (if (isStart) filters.from else filters.to) ?: today,
                title = PlannerText.rangeBoundAction((if (isStart) filters.from else filters.to) != null, bound),
                confirmText = PlannerText.OK,
                onPick = { date ->
                    if (isStart) onSetRangeStart(date) else onSetRangeEnd(date)
                    picker = null
                },
                onDismiss = { picker = null },
            )
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
    )
}

/** A selectable chip at least 48 dp high; a long name ellipsizes on one line. [spoken] replaces the label when given. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectChip(label: String, selected: Boolean, onClick: () -> Unit, spoken: String? = null) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = if (selected) {
            { Icon(PlannerIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(max = 280.dp)
            .then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier),
    )
}

/** One planned-day bound: "Start · Mon 7 Dec 2026" (or "Any"), then Choose or Change and, when set, Clear. */
@Composable
private fun RangeBound(label: String, value: LocalDate?, onChoose: () -> Unit, onClear: () -> Unit) {
    val dates = LocalTaskDateFormat.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "$label · ${value?.let { dates.weekdayDayMonth(it, withYear = true) } ?: PlannerText.RANGE_ANY}",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = onChoose,
            modifier = Modifier.heightIn(min = 48.dp).semantics {
                contentDescription = PlannerText.rangeBoundAction(value != null, label)
            },
        ) { Text(if (value != null) PlannerText.CHANGE else PlannerText.CHOOSE) }
        if (value != null) {
            TextButton(
                onClick = onClear,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = PlannerText.clearRangeBound(label) },
            ) { Text(PlannerText.CLEAR) }
        }
    }
}
