package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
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
import app.dayflow.theme.DayflowTextStyles
import app.dayflow.theme.LocalDayflowColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** Bottom list padding, so the floating Add task button never covers the last row. */
private val ListBottomPadding = 96.dp

/** The space the floating button takes at the bottom of the list: its 16 dp margin, 56 dp height and 8 dp more. */
private val FabClearance = 80.dp

/** The widest the header controls and list content grow; wider windows centre them (DESIGN.md "Adaptation"). */
private val MaxContentWidth = 640.dp

/** Below this window height the header drops most of its decorative padding before the list loses space. */
private val ShortWindowHeight = 480.dp

/** The list panel's rounded upper corners, showing against the header colour behind it. */
private val PanelShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

/**
 * The weekly screen: the plum week header with arrow navigation, then one rounded list panel with the six collapsible
 * category groups whose task rows swipe to delete (with confirmation) or toggle completion, the plus-only Add task
 * button and its category chooser. Stateless.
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
    // The Scaffold stacks a visible snackbar right above the floating button, so the list keeps that much more room
    // at its end and the reveal treats it as covered too.
    var snackbarHeightPx by remember { mutableIntStateOf(0) }
    val snackbarClearancePx = if (snackbarHostState.currentSnackbarData != null) snackbarHeightPx else 0
    BoxWithConstraints {
        val isShortWindow = maxHeight < ShortWindowHeight
        Scaffold(
            // Header-coloured behind the panel, so its rounded corners show.
            containerColor = LocalDayflowColors.current.header,
            topBar = { WeekHeader(state, isShortWindow, onPreviousWeek, onCurrentWeek, onNextWeek) },
            floatingActionButton = {
                FloatingActionButton(
                    onClick = onOpenCategoryChooser,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(PlannerIcons.Add, contentDescription = PlannerText.ADD_TASK)
                }
            },
            snackbarHost = {
                SnackbarHost(snackbarHostState, modifier = Modifier.onSizeChanged { snackbarHeightPx = it.height })
            },
        ) { innerPadding ->
            // The panel runs behind the navigation bar; its content stays inside the bottom and side safe insets, so
            // the list's viewport ends at the top of the navigation bar.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = PanelShape,
                modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding()),
            ) {
                // System bars and cutouts only, not the keyboard: the same reference as the button and snackbar, so a
                // keyboard still hiding after the editor closes does not shrink the viewport a reveal measures.
                val insets = WindowInsets.systemBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                Box(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
                    when (state.content) {
                        is WeekContent.Loading -> LoadingBody()
                        is WeekContent.Failed -> FailedBody(onRetryLoading)
                        is WeekContent.Loaded -> LoadedBody(
                            rows = state.plannerRows(),
                            isTaskPending = state::isTaskPending,
                            pendingReveal = state.pendingReveal,
                            listState = listState,
                            snackbarClearancePx = snackbarClearancePx,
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
 * The full-width plum header: a row with the previous arrow, the centred "This week" action and the next arrow, then
 * the centred week range on its own line and the relative label, all within the content width. The header grows with
 * the text (not a fixed-height top bar); the arrow row comes first so it stays in place whatever the range wraps to and
 * whether there is a relative label (A-15). In a short window its decorative padding shrinks first.
 */
@Composable
private fun WeekHeader(
    state: WeeklyPlannerUiState,
    isShortWindow: Boolean,
    onPreviousWeek: () -> Unit,
    onCurrentWeek: () -> Unit,
    onNextWeek: () -> Unit,
) {
    val colors = LocalDayflowColors.current
    // Edge-to-edge: the header draws behind the status bar but keeps its content clear of it and of side cutouts.
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Surface(color = colors.header, contentColor = colors.onHeader) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .padding(top = if (isShortWindow) 0.dp else 4.dp, bottom = if (isShortWindow) 4.dp else 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()) {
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
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.onHeader),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .semantics { contentDescription = PlannerText.CURRENT_WEEK_LABEL },
                    ) {
                        Text(PlannerText.THIS_WEEK, style = DayflowTextStyles.weekAction, textAlign = TextAlign.Center)
                    }
                    IconButton(onClick = onNextWeek) {
                        Icon(PlannerIcons.ChevronRight, contentDescription = PlannerText.NEXT_WEEK_LABEL)
                    }
                }
                // The heading speaks the range and the relative label, so the label below is not spoken a second time.
                Text(
                    text = formatWeekRangeForDisplay(state.selectedWeek),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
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
                        color = colors.headerSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clearAndSetSemantics {},
                    )
                }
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

/**
 * The week's rows, one lazy item per row so list indices match [rowIndexOf]. Each item draws its own inset divider
 * below the row (outside any sliding content), except the last. Rows are centred within the content width.
 */
@Composable
private fun LoadedBody(
    rows: List<PlannerRow>,
    isTaskPending: (TaskId) -> Boolean,
    pendingReveal: RevealRequest?,
    listState: LazyListState,
    snackbarClearancePx: Int,
    onAddTaskToCategory: (Category) -> Unit,
    onToggleCategory: (Category) -> Unit,
    onRevealHandled: (Long) -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    onRequestDelete: (Task) -> Unit,
    onToggleCompletionBySwipe: (Task) -> Unit,
) {
    RevealEffect(rows, pendingReveal, listState, snackbarClearancePx, onRevealHandled)
    val snackbarClearance = with(LocalDensity.current) { snackbarClearancePx.toDp() }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = ListBottomPadding + snackbarClearance),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            Column(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()) {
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
                        // Right to left asks to delete; left to right completes or reopens, revealing a checkmark or
                        // the reopen icon by the shown state. Off while the task has a write pending.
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

/**
 * Handles a pending reveal once the rows contain its task (an emission may arrive after the request): scrolls only if
 * the row is not already fully visible above the floating button and any visible snackbar, then acknowledges the
 * request (U-04). A change in the snackbar's height does not restart the reveal; the latest height is used.
 */
@Composable
private fun RevealEffect(
    rows: List<PlannerRow>,
    reveal: RevealRequest?,
    listState: LazyListState,
    snackbarClearancePx: Int,
    onRevealHandled: (Long) -> Unit,
) {
    val clearancePx = with(LocalDensity.current) { FabClearance.roundToPx() } + snackbarClearancePx
    val currentClearancePx by rememberUpdatedState(clearancePx)
    if (reveal == null) return
    val index = rows.rowIndexOf(reveal.taskId) ?: return
    val key = rows[index].key
    LaunchedEffect(reveal.id, index) {
        try {
            listState.revealItem(index, key) { currentClearancePx }
        } catch (e: CancellationException) {
            // Leaving the screen cancels this effect; keep the request so it runs when the list shows again.
            ensureActive()
            // Otherwise only the scroll was cancelled because the user scrolled; they took over, so it is done.
        }
        onRevealHandled(reveal.id)
    }
}

/**
 * Leaves the list alone when the item with [key] is fully visible above the bottom clearance; otherwise scrolls item
 * [index] to the top of the viewport. Near the end of the list the bottom padding keeps it above the floating button
 * and any visible snackbar.
 */
private suspend fun LazyListState.revealItem(index: Int, key: Any, bottomClearancePx: () -> Int) {
    withFrameNanos { } // Measure against a layout that already contains the row.
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.key == key }
    val fullyVisible = item != null &&
        item.offset >= layout.viewportStartOffset &&
        item.offset + item.size <= layout.viewportEndOffset - bottomClearancePx()
    if (!fullyVisible) animateScrollToItem(index)
}

/**
 * A category header, at least 56 dp high: the disclosure chevron (right when collapsed, down when expanded, not
 * animated), the outline category icon, the wrapping name and the completed/total count, then the plus at the trailing
 * edge, so counts and plus buttons line up down the list. The toggle area and the plus button are separate touch
 * targets, so adding a task never changes expansion. The toggle area is spoken as one heading with the name, the count
 * in words, the expansion state and the tap action (A-10); no live region.
 */
@Composable
private fun CategoryHeader(header: PlannerRow.Header, onToggle: () -> Unit, onAdd: () -> Unit) {
    val category = header.category
    val label = PlannerText.categoryHeaderLabel(category, header.completedCount, header.totalCount)
    val stateText = PlannerText.expansionState(header.isExpanded)
    val action = PlannerText.expansionAction(header.isExpanded)
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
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
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (header.isExpanded) PlannerIcons.ExpandMore else PlannerIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Icon(
                imageVector = PlannerIcons.forCategory(category),
                contentDescription = null,
                modifier = Modifier.padding(start = 8.dp),
            )
            Text(
                text = category.displayName,
                style = DayflowTextStyles.categoryName,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            Text(
                text = PlannerText.countText(header.completedCount, header.totalCount),
                style = DayflowTextStyles.count,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        IconButton(onClick = onAdd) {
            Icon(PlannerIcons.Add, contentDescription = PlannerText.addToCategoryLabel(category))
        }
    }
}

/**
 * A task row, at least 52 dp high: the square checkbox centred on the category chevron's column, then the wrapping
 * title and, when the task has notes, the small notes indicator (T-01). A completed task shows a primary checked box
 * and a struck-through title in secondary text.
 */
@Composable
private fun TaskRow(task: Task, isPending: Boolean, onOpenTask: (Task) -> Unit, onSetCompleted: (Task, Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.Top) {
        Checkbox(
            checked = task.isCompleted,
            onCheckedChange = { onSetCompleted(task, it) },
            enabled = !isPending,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                uncheckedColor = MaterialTheme.colorScheme.outline,
                checkmarkColor = MaterialTheme.colorScheme.onPrimary,
            ),
            // Centres the box on the title's first line.
            modifier = Modifier
                .padding(top = 2.dp)
                .semantics { contentDescription = PlannerText.completionLabel(task.title, task.isCompleted) },
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clickable(onClickLabel = PlannerText.EDIT_LABEL) { onOpenTask(task) }
                .padding(start = 4.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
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
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
