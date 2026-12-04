package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** Bottom list padding, so the floating Add task button never covers the last row. */
private val ListBottomPadding = 96.dp

/** The space the floating button takes at the bottom of the list: its 16 dp margin, 56 dp height and 8 dp more. */
private val FabClearance = 80.dp

/**
 * The weekly screen: the week header with arrow navigation, the six collapsible category groups whose task rows swipe to
 * delete (with confirmation) or toggle completion, the plus-only Add task button and its category chooser. Stateless.
 */
@Composable
fun WeeklyPlannerScreen(
    state: WeeklyPlannerUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onCurrentWeek: () -> Unit,
    onRetryLoading: () -> Unit,
    onOpenCategoryChooser: () -> Unit,
    onChooseCategory: (Category) -> Unit,
    onDismissCategoryChooser: () -> Unit,
    onAddTaskToCategory: (Category) -> Unit,
    onToggleCategory: (Category) -> Unit,
    onRevealHandled: (Long) -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    onRequestDelete: (Task) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onToggleCompletionBySwipe: (Task) -> Unit,
) {
    Scaffold(
        topBar = { WeekHeader(state, onPreviousWeek, onCurrentWeek, onNextWeek) },
        floatingActionButton = {
            FloatingActionButton(onClick = onOpenCategoryChooser) {
                Icon(PlannerIcons.Add, contentDescription = PlannerText.ADD_TASK)
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            when (state.content) {
                is WeekContent.Loading -> LoadingBody()
                is WeekContent.Failed -> FailedBody(onRetryLoading)
                is WeekContent.Loaded -> LoadedBody(
                    rows = state.plannerRows(),
                    isTaskPending = state::isTaskPending,
                    pendingReveal = state.pendingReveal,
                    listState = listState,
                    onAddTaskToCategory = onAddTaskToCategory,
                    onToggleCategory = onToggleCategory,
                    onRevealHandled = onRevealHandled,
                    onOpenTask = onOpenTask,
                    onSetCompleted = onSetCompleted,
                    onRequestDelete = onRequestDelete,
                    onToggleCompletionBySwipe = onToggleCompletionBySwipe,
                )
            }
        }
    }

    if (state.isCategoryChooserOpen) {
        CategoryChooserSheet(onChoose = onChooseCategory, onDismiss = onDismissCategoryChooser)
    }

    if (state.deleteConfirmation != null) {
        DeleteConfirmationDialog(onConfirm = onConfirmDelete, onDismiss = onDismissDelete)
    }
}

/**
 * A row with the previous arrow, "This week" and the next arrow, then the week range on its own full-width line and the
 * relative label. The header grows with the text (not a fixed-height top bar); the arrow row comes first so it stays in
 * place whatever the range wraps to and whether there is a relative label (A-15).
 */
@Composable
private fun WeekHeader(
    state: WeeklyPlannerUiState,
    onPreviousWeek: () -> Unit,
    onCurrentWeek: () -> Unit,
    onNextWeek: () -> Unit,
) {
    // Edge-to-edge: the header draws behind the status bar but keeps its content clear of it and of side cutouts.
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(modifier = Modifier.fillMaxWidth().windowInsetsPadding(insets).padding(top = 4.dp, bottom = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPreviousWeek) {
                    Icon(PlannerIcons.ChevronLeft, contentDescription = PlannerText.PREVIOUS_WEEK_LABEL)
                }
                TextButton(
                    onClick = onCurrentWeek,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .semantics { contentDescription = PlannerText.CURRENT_WEEK_LABEL },
                ) { Text(PlannerText.THIS_WEEK, textAlign = TextAlign.Center) }
                IconButton(onClick = onNextWeek) {
                    Icon(PlannerIcons.ChevronRight, contentDescription = PlannerText.NEXT_WEEK_LABEL)
                }
            }
            // The heading speaks the range and the relative label, so the label below is not spoken a second time.
            Text(
                text = formatWeekRangeForDisplay(state.selectedWeek),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .semantics {
                        heading()
                        contentDescription = describeWeekHeading(state.selectedWeek, state.currentWeek)
                    },
            )
            relativeWeekLabel(state.selectedWeek, state.currentWeek)?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).clearAndSetSemantics {},
                )
            }
        }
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
    rows: List<PlannerRow>,
    isTaskPending: (TaskId) -> Boolean,
    pendingReveal: RevealRequest?,
    listState: LazyListState,
    onAddTaskToCategory: (Category) -> Unit,
    onToggleCategory: (Category) -> Unit,
    onRevealHandled: (Long) -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    onRequestDelete: (Task) -> Unit,
    onToggleCompletionBySwipe: (Task) -> Unit,
) {
    RevealEffect(rows, pendingReveal, listState, onRevealHandled)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(bottom = ListBottomPadding),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(rows, key = { it.key }) { row ->
            when (row) {
                PlannerRow.EmptyWeek -> Text(
                    text = PlannerText.EMPTY_WEEK,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
                is PlannerRow.Header -> CategoryHeader(
                    header = row,
                    onToggle = { onToggleCategory(row.category) },
                    onAdd = { onAddTaskToCategory(row.category) },
                )
                is PlannerRow.TaskItem -> {
                    val task = row.task
                    val isPending = isTaskPending(task.id)
                    // Right to left asks to delete; left to right completes or reopens, revealing a checkmark or the
                    // reopen icon by the shown state. Off while the task has a write pending.
                    SwipeActionRow(
                        enabled = !isPending,
                        onSwipeLeft = { onRequestDelete(task) },
                        onSwipeRight = { onToggleCompletionBySwipe(task) },
                        swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TaskRow(task, isPending = isPending, onOpenTask, onSetCompleted)
                    }
                }
            }
        }
    }
}

/**
 * Handles a pending reveal once the rows contain its task (an emission may arrive after the request): scrolls only if
 * the row is not already fully visible above the floating button, then acknowledges the request (U-04).
 */
@Composable
private fun RevealEffect(
    rows: List<PlannerRow>,
    reveal: RevealRequest?,
    listState: LazyListState,
    onRevealHandled: (Long) -> Unit,
) {
    if (reveal == null) return
    val index = rows.rowIndexOf(reveal.taskId) ?: return
    val key = rows[index].key
    val clearancePx = with(LocalDensity.current) { FabClearance.roundToPx() }
    LaunchedEffect(reveal.id, index) {
        try {
            listState.revealItem(index, key, clearancePx)
        } catch (e: CancellationException) {
            // Leaving the screen cancels this effect; keep the request so it runs when the list shows again.
            ensureActive()
            // Otherwise only the scroll was cancelled because the user scrolled; they took over, so it is done.
        }
        onRevealHandled(reveal.id)
    }
}

/**
 * Leaves the list alone when the item with [key] is fully visible above [bottomClearancePx]; otherwise scrolls item
 * [index] to the top of the viewport. Near the end of the list the bottom padding keeps it above the floating button.
 */
private suspend fun LazyListState.revealItem(index: Int, key: Any, bottomClearancePx: Int) {
    withFrameNanos { } // Measure against a layout that already contains the row.
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.key == key }
    val fullyVisible = item != null &&
        item.offset >= layout.viewportStartOffset &&
        item.offset + item.size <= layout.viewportEndOffset - bottomClearancePx
    if (!fullyVisible) animateScrollToItem(index)
}

/**
 * A category header: one 48 dp row with no extra top padding. The toggle area (indicator, name, count) and the plus
 * button are separate touch targets, so adding a task never changes expansion. The toggle area is spoken as one
 * heading with the name, the count in words, the expansion state and the tap action (A-10); no live region.
 */
@Composable
private fun CategoryHeader(header: PlannerRow.Header, onToggle: () -> Unit, onAdd: () -> Unit) {
    val category = header.category
    val label = PlannerText.categoryHeaderLabel(category, header.completedCount, header.totalCount)
    val stateText = PlannerText.expansionState(header.isExpanded)
    val action = PlannerText.expansionAction(header.isExpanded)
    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(onClickLabel = action, role = Role.Button, onClick = onToggle)
                .clearAndSetSemantics {
                    heading()
                    contentDescription = label
                    stateDescription = stateText
                    role = Role.Button
                    onClick(label = action) {
                        onToggle()
                        true
                    }
                }
                .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = PlannerIcons.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(if (header.isExpanded) 180f else 0f),
            )
            Text(
                text = category.displayName,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp),
            )
            Text(
                text = PlannerText.countText(header.completedCount, header.totalCount),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        IconButton(onClick = onAdd) {
            Icon(PlannerIcons.Add, contentDescription = PlannerText.addToCategoryLabel(category))
        }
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
