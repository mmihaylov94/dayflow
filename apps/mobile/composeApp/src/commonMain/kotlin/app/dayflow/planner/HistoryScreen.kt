package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.theme.DayflowTextStyles
import kotlinx.datetime.LocalDate

/**
 * "Completed": every completed task (any week, the Backlog, occurrences), newest first, grouped by local completion date
 * under "Today", "Yesterday" or the date. Rows show the title, "Category · HH:mm" and, for an occurrence, its plain due
 * label; tapping opens the editor. There is no checkbox or swipe, so a stray tap cannot erase a completion time (C-12).
 * Stateless.
 */
@Composable
fun HistoryScreen(
    state: WeeklyPlannerUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenTask: (Task) -> Unit,
) {
    ListScreen(
        title = PlannerText.HISTORY_TITLE,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
    ) {
        // Names need the catalog: until its first emission the rows wait, so none reads "Unknown category" (repair 1).
        if (!state.isCatalogLoaded) LoadingBody() else when (val history = state.history) {
            HistoryState.Loading -> LoadingBody()
            HistoryState.Failed -> FailedBody(PlannerText.HISTORY_LOAD_FAILED, onRetry)
            is HistoryState.Loaded -> if (history.entries.isEmpty()) {
                Text(
                    text = PlannerText.HISTORY_EMPTY,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentWidth()
                        .widthIn(max = ListMaxContentWidth)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                )
            } else {
                val rows = historyRows(history.entries)
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                            when (row) {
                                is HistoryRow.DateHeader -> Text(
                                    text = formatHistoryDate(row.date, state.today, LocalTaskDateFormat.current),
                                    style = DayflowTextStyles.categoryName,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 16.dp)
                                        .semantics { heading() },
                                )
                                is HistoryRow.Item -> HistoryTaskRow(row.entry, state.today, state.categories, onOpenTask)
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
}

/** A completed task: the title, "Category · HH:mm" and an occurrence's due label. Tapping opens the editor. */
@Composable
private fun HistoryTaskRow(
    entry: HistoryEntry,
    today: LocalDate,
    categories: List<Category>,
    onOpenTask: (Task) -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClickLabel = PlannerText.OPEN_LABEL) { onOpenTask(entry.task) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(entry.task.title, style = MaterialTheme.typography.bodyLarge)
        Text(entry.detailText(categories), style = MaterialTheme.typography.bodyMedium, color = secondary)
        entry.dueLabel(today, LocalTaskDateFormat.current)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = secondary) }
    }
}
