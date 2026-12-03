package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId

/** The weekly screen: week navigation, the six category groups and the Add task action. Stateless. */
@Composable
fun WeeklyPlannerScreen(
    state: WeeklyPlannerUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onCurrentWeek: () -> Unit,
    onRetryLoading: () -> Unit,
    onAddTask: (Category?) -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
) {
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = formatWeekRange(state.selectedWeek),
                                modifier = Modifier.semantics {
                                    heading()
                                    contentDescription = describeWeekRange(state.selectedWeek)
                                },
                            )
                            relativeWeekLabel(state.selectedWeek, state.currentWeek)?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                )
                WeekNavigationRow(onPreviousWeek, onCurrentWeek, onNextWeek)
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { onAddTask(null) }) { Text(PlannerText.ADD_TASK) }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            when (val content = state.content) {
                is WeekContent.Loading -> LoadingBody()
                is WeekContent.Failed -> FailedBody(onRetryLoading)
                is WeekContent.Loaded -> LoadedBody(
                    content = content,
                    pendingCompletion = state.pendingCompletion,
                    listState = listState,
                    onAddTask = onAddTask,
                    onOpenTask = onOpenTask,
                    onSetCompleted = onSetCompleted,
                )
            }
        }
    }
}

@Composable
private fun WeekNavigationRow(onPreviousWeek: () -> Unit, onCurrentWeek: () -> Unit, onNextWeek: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavigationButton(PlannerText.PREVIOUS, PlannerText.PREVIOUS_WEEK_LABEL, onPreviousWeek, Modifier.weight(1f))
        NavigationButton(PlannerText.THIS_WEEK, PlannerText.CURRENT_WEEK_LABEL, onCurrentWeek, Modifier.weight(1f))
        NavigationButton(PlannerText.NEXT, PlannerText.NEXT_WEEK_LABEL, onNextWeek, Modifier.weight(1f))
    }
}

@Composable
private fun NavigationButton(text: String, label: String, onClick: () -> Unit, modifier: Modifier) {
    TextButton(onClick = onClick, modifier = modifier.semantics { contentDescription = label }) {
        Text(text, textAlign = TextAlign.Center)
    }
}

@Composable
private fun LoadingBody() {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Text(PlannerText.LOADING, modifier = Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun FailedBody(onRetryLoading: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(PlannerText.LOAD_FAILED, textAlign = TextAlign.Center)
        Button(onClick = onRetryLoading, modifier = Modifier.padding(top = 16.dp)) { Text(PlannerText.TRY_AGAIN) }
    }
}

@Composable
private fun LoadedBody(
    content: WeekContent.Loaded,
    pendingCompletion: Set<TaskId>,
    listState: LazyListState,
    onAddTask: (Category?) -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
) {
    // The bottom padding keeps the floating Add task button from covering the last row.
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
        if (content.isEmpty) {
            item(key = "empty-week") {
                Text(
                    text = PlannerText.EMPTY_WEEK,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
        content.groups.forEach { group ->
            item(key = "header-${group.category.id}") { CategoryHeader(group.category, onAddTask) }
            if (group.tasks.isEmpty()) {
                item(key = "empty-${group.category.id}") {
                    Text(
                        text = PlannerText.NO_TASKS,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            } else {
                items(group.tasks, key = { it.id.value }) { task ->
                    TaskRow(task, isPending = task.id in pendingCompletion, onOpenTask, onSetCompleted)
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(category: Category, onAddTask: (Category?) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = category.displayName,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        TextButton(
            onClick = { onAddTask(category) },
            modifier = Modifier.semantics { contentDescription = PlannerText.addToCategoryLabel(category) },
        ) { Text(PlannerText.ADD) }
    }
}

@Composable
private fun TaskRow(task: Task, isPending: Boolean, onOpenTask: (Task) -> Unit, onSetCompleted: (Task, Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.Top) {
        Checkbox(
            checked = task.isCompleted,
            onCheckedChange = { onSetCompleted(task, it) },
            enabled = !isPending,
            modifier = Modifier.semantics { contentDescription = PlannerText.completionLabel(task.title, task.isCompleted) },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = PlannerText.EDIT_LABEL) { onOpenTask(task) }
                .padding(horizontal = 8.dp, vertical = 12.dp),
        ) {
            Text(
                text = task.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (task.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
            )
            if (task.notes != null) {
                Text(
                    text = PlannerText.NOTES_INDICATOR,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
