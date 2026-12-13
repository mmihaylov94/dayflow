package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.categoryName
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTextStyles
import kotlinx.datetime.LocalDate

/**
 * "Unfinished from earlier weeks": unfinished tasks in weeks before the current one, grouped by week, oldest first.
 * Each row has a selection checkbox ("Select {title}", never completion) and the body toggles it too; "Select all" and
 * "Clear" act on every row, and the pinned "Move N to…" opens the week chooser. Opening, selecting and Back write
 * nothing (AC-40). Stateless.
 */
@Composable
fun ReviewScreen(
    state: WeeklyPlannerUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleSelection: (Task) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenMoveChooser: () -> Unit,
    onChooserPreviousWeek: () -> Unit,
    onChooserNextWeek: () -> Unit,
    onChooserSelectWeek: (WeekStart) -> Unit,
    onConfirmMove: () -> Unit,
    onDismissChooser: () -> Unit,
    onChooseConflictDate: () -> Unit,
    onPickConflictDate: (LocalDate) -> Unit,
    onDismissConflictDatePicker: () -> Unit,
    onUseSameWeekday: () -> Unit,
    onClearConflictDeadlines: () -> Unit,
    onCancelConflict: () -> Unit,
) {
    val selectedCount = state.reviewSelection.size
    val review = state.review
    ListScreen(
        title = PlannerText.REVIEW_TITLE,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = {
            if (review is TaskListState.Loaded && review.tasks.isNotEmpty()) {
                MoveBar(selectedCount, onOpenMoveChooser)
            }
        },
    ) {
        // Names need the catalog: until its first emission the rows wait, so none reads "Unknown category" (repair 1).
        if (!state.isCatalogLoaded) LoadingBody() else when (review) {
            TaskListState.Loading -> LoadingBody()
            TaskListState.Failed -> FailedBody(PlannerText.REVIEW_LOAD_FAILED, onRetry)
            is TaskListState.Loaded -> if (review.tasks.isEmpty()) {
                Text(
                    text = PlannerText.REVIEW_EMPTY,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .widthIn(max = ListMaxContentWidth)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                )
            } else {
                val rows = reviewRows(review.tasks, state.reviewSelection)
                val weekdayNames = rememberWeekdayNames()
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "review-actions") {
                        SelectionActions(
                            hasSelection = selectedCount > 0,
                            allSelected = selectedCount == review.tasks.size,
                            onSelectAll = onSelectAll,
                            onClear = onClearSelection,
                        )
                    }
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                            when (row) {
                                is ReviewRow.WeekHeader -> ReviewWeekHeader(row)
                                is ReviewRow.Item ->
                                    ReviewTaskRow(row, state.today, weekdayNames, state.categories, onToggleSelection)
                            }
                            if (index < rows.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    state.weekChooser?.let { chooser ->
        MoveChooser(
            chooser = chooser,
            currentWeek = state.currentWeek,
            today = state.today,
            onPreviousWeek = onChooserPreviousWeek,
            onNextWeek = onChooserNextWeek,
            onSelectWeek = onChooserSelectWeek,
            onConfirm = onConfirmMove,
            onDismiss = onDismissChooser,
            onChooseConflictDate = onChooseConflictDate,
            onPickConflictDate = onPickConflictDate,
            onDismissConflictDatePicker = onDismissConflictDatePicker,
            onUseSameWeekday = onUseSameWeekday,
            onClearConflictDeadlines = onClearConflictDeadlines,
            onCancelConflict = onCancelConflict,
        )
    }
}

/** "Select all" and "Clear" at the top of the list. */
@Composable
private fun SelectionActions(hasSelection: Boolean, allSelected: Boolean, onSelectAll: () -> Unit, onClear: () -> Unit) {
    Row(
        modifier = Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onSelectAll, enabled = !allSelected, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(PlannerText.SELECT_ALL)
        }
        TextButton(onClick = onClear, enabled = hasSelection, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(PlannerText.CLEAR)
        }
    }
}

/** A week group's heading: the range and the number of tasks, spoken as one heading. */
@Composable
private fun ReviewWeekHeader(header: ReviewRow.WeekHeader) {
    val ranges = LocalWeekRangeFormat.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = PlannerText.reviewWeekLabel(ranges.describe(header.week), header.count)
            }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = ranges.formatForDisplay(header.week),
            style = DayflowTextStyles.categoryName,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = header.count.toString(),
            style = DayflowTextStyles.count,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * A compact review row (AC-102): the selection checkbox, named "Select {title}" (it never completes the task), then the
 * title with the planned day's short weekday at the trailing edge ("7 Dec" outside its week), the second line ("Past planned day",
 * "Notes" or "Checklist · 1/3"), the category and, for an occurrence of a repeating task, "Repeats daily/weekly". The
 * body toggles the selection as well.
 */
@Composable
private fun ReviewTaskRow(
    row: ReviewRow.Item,
    today: LocalDate,
    weekdayNames: WeekdayNames,
    categories: List<Category>,
    onToggle: (Task) -> Unit,
) {
    val task = row.task
    Row(modifier = Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.Top) {
        Checkbox(
            checked = row.isSelected,
            onCheckedChange = { onToggle(task) },
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                uncheckedColor = MaterialTheme.colorScheme.outline,
                checkmarkColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = PlannerText.selectLabel(task.title) },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clickable(
                    onClickLabel = if (row.isSelected) PlannerText.CLEAR_SELECTION_LABEL else PlannerText.SELECT_LABEL,
                ) { onToggle(task) }
                .padding(start = 4.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
        ) {
            CompactTitleLine(
                task = task,
                due = compactDueLabel(
                    task,
                    RowDateStyle.WEEKDAY,
                    today,
                    weekdayNames,
                    LocalTaskDateFormat.current,
                    rememberIs24HourFormat(),
                ),
                showsBell = false,
            )
            compactDetail(task, today, weekdayNames)?.let { CompactDetailLine(it) }
            val secondary = MaterialTheme.colorScheme.onSurfaceVariant
            Text(categories.categoryName(task.categoryId), style = MaterialTheme.typography.bodyMedium, color = secondary)
            task.reviewRepeatLabel()?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
        }
    }
}

/** The pinned "Move N to…" button, full width above the navigation bar; disabled while nothing is selected. */
@Composable
private fun MoveBar(selectedCount: Int, onMove: () -> Unit) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Button(
                onClick = onMove,
                enabled = selectedCount > 0,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(PlannerText.moveSelected(selectedCount), textAlign = TextAlign.Center) }
        }
    }
}
