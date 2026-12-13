package app.dayflow.lists.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.categoryName
import app.dayflow.theme.DayflowTextStyles

/**
 * "Add from tasks" (U-5, AC-71): every task, unfinished and completed, grouped "Backlog" first and then weeks newest
 * first. Each row is one selection target named "Select “{title}”" (never a completion control); a completed task
 * says "Completed" under its title in normal weight, and a task whose title is already on the list says "Already on
 * the list". Nothing is preselected. The pinned "Add N to list" copies the selected titles. Back returns to the list.
 * Stateless.
 */
@Composable
internal fun ImportTasksScreen(
    state: ListsUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggle: (Task) -> Unit,
    onConfirm: () -> Unit,
) {
    val selected = state.importSelection.size
    val candidates = state.importCandidates
    ListScreen(
        title = ListsText.ADD_FROM_TASKS,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = {
            if (candidates is ImportCandidatesState.Loaded && candidates.tasks.isNotEmpty()) {
                PinnedBottom {
                    Button(
                        onClick = onConfirm,
                        enabled = selected > 0 && !state.isImporting,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = if (state.isImporting) ListsText.ADDING else ListsText.addSelected(selected),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        },
    ) {
        when (candidates) {
            ImportCandidatesState.Loading -> LoadingBody()
            ImportCandidatesState.Failed -> FailedBody(ListsText.IMPORT_LOAD_FAILED, onRetry)
            is ImportCandidatesState.Loaded -> {
                val titles = state.loadedDetail?.items?.map { it.title }.orEmpty()
                val rows = importRows(candidates.tasks, titles, state.importSelection)
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                            when (row) {
                                ImportRow.Empty -> Text(
                                    text = ListsText.IMPORT_EMPTY,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                                is ImportRow.Header -> ImportGroupHeader(row)
                                is ImportRow.Item ->
                                    ImportTaskRow(row, enabled = !state.isImporting, categories = state.categories, onToggle = onToggle)
                            }
                            if (index < rows.lastIndex) RowDivider()
                        }
                    }
                }
            }
        }
    }
}

/** A group heading: "Backlog" or the week range, and the number of tasks, spoken as one heading. */
@Composable
private fun ImportGroupHeader(header: ImportRow.Header) {
    val ranges = LocalWeekRangeFormat.current
    val (text, spoken) = when (val group = header.group) {
        ImportGroup.Inbox -> PlannerText.INBOX to PlannerText.INBOX
        is ImportGroup.Week -> ranges.formatForDisplay(group.week) to ranges.describe(group.week)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = ListsText.importGroupLabel(spoken, header.count)
            }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = DayflowTextStyles.categoryName, modifier = Modifier.weight(1f))
        Text(
            text = header.count.toString(),
            style = DayflowTextStyles.count,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * A candidate row, at least 52 dp: the whole row toggles the selection, with a decorative checkbox, the title (normal
 * weight, never struck through), the category and "Completed" / "Already on the list" in secondary text.
 */
@Composable
private fun ImportTaskRow(
    row: ImportRow.Item,
    enabled: Boolean,
    categories: List<Category>,
    onToggle: (Task) -> Unit,
) {
    val task = row.task
    val label = ListsText.importSelectLabel(task.title, task.isCompleted, row.isAlreadyOnList)
    val action = if (row.isSelected) PlannerText.CLEAR_SELECTION_LABEL else PlannerText.SELECT_LABEL
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .toggleable(value = row.isSelected, enabled = enabled, role = Role.Checkbox) { onToggle(task) }
            .clearAndSetSemantics {
                contentDescription = label
                toggleableState = ToggleableState(row.isSelected)
                role = Role.Checkbox
                if (enabled) {
                    onClick(label = action) {
                        onToggle(task)
                        true
                    }
                }
            }
            .padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(
            checked = row.isSelected,
            onCheckedChange = null,
            enabled = enabled,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                uncheckedColor = MaterialTheme.colorScheme.outline,
                checkmarkColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier.padding(12.dp),
        )
        Column(Modifier.weight(1f).padding(start = 4.dp, top = 14.dp, bottom = 14.dp)) {
            Text(text = task.title, style = MaterialTheme.typography.bodyLarge)
            val secondary = MaterialTheme.colorScheme.onSurfaceVariant
            Text(categories.categoryName(task.categoryId), style = MaterialTheme.typography.bodyMedium, color = secondary)
            if (task.isCompleted) {
                Text(ListsText.COMPLETED, style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
            if (row.isAlreadyOnList) {
                Text(ListsText.ALREADY_ON_LIST, style = MaterialTheme.typography.bodyMedium, color = secondary)
            }
        }
    }
}
