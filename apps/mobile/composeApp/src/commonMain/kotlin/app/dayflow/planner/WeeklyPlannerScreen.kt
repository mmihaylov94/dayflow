package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.AssistChip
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import app.dayflow.task.ChangeScope
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTextStyles
import app.dayflow.theme.LocalDayflowColors
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Bottom list padding, so the floating Add task button never covers the last row. */
private val ListBottomPadding = 96.dp

/** The space the floating button takes at the bottom of the list: its 16 dp margin, 56 dp height and 8 dp more. */
private val FabClearance = 80.dp

/** The widest the header controls and list content grow; wider windows centre them (DESIGN.md "Adaptation"). */
private val MaxContentWidth = 640.dp

/** Below this window height the header drops most of its decorative padding before the list loses space. */
private val ShortWindowHeight = 480.dp

/** The list panel's rounded upper corners, showing against the header colour behind it. */
private val PanelShape = ListPanelShape

/** The shortcut row's lazy item key; it is always the first item, before [plannerRows]. */
private const val SHORTCUTS_KEY = "shortcuts"

/** The header range's pill-shaped touch target, so its focus and pressed states match the pill buttons. */
private val RangeShape = RoundedCornerShape(24.dp)

/**
 * The weekly screen: the plum one-row week header (Previous, range, Next), then one rounded list panel with the
 * shortcut row (Inbox, Review, History, Lists), on the current week the due overview, then the six collapsible category
 * groups whose task rows swipe to delete (with confirmation) or toggle completion, the plus-only Add task button and
 * its category chooser. Stateless.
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
    onConfirmDelete: (ChangeScope) -> Unit,
    onToggleCompletionBySwipe: (Task) -> Unit,
    onShowAllDue: () -> Unit,
    onToggleOverdue: () -> Unit,
    onRetryDueOverview: () -> Unit,
    onOpenShortcut: (PlannerShortcut) -> Unit,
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
                    val shortcuts = state.shortcuts()
                    when (state.content) {
                        is WeekContent.Loading -> Column(Modifier.fillMaxSize()) {
                            ShortcutRow(shortcuts, onOpenShortcut)
                            LoadingBody()
                        }
                        is WeekContent.Failed -> Column(Modifier.fillMaxSize()) {
                            ShortcutRow(shortcuts, onOpenShortcut)
                            FailedBody(PlannerText.LOAD_FAILED, onRetryLoading)
                        }
                        is WeekContent.Loaded -> LoadedBody(
                            shortcuts = shortcuts,
                            onOpenShortcut = onOpenShortcut,
                            rows = state.plannerRows(),
                            showsBell = state::showsReminderBell,
                            today = state.today,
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
                            onShowAllDue = onShowAllDue,
                            onToggleOverdue = onToggleOverdue,
                            onRetryDueOverview = onRetryDueOverview,
                        )
                    }
                }
            }
        }
    }

    if (state.isCategoryChooserOpen) {
        CategoryChooserSheet(onChoose = onChooseCategory, onDismiss = onDismissCategoryChooser)
    }

    val deleteConfirmation = state.deleteConfirmation
    if (deleteConfirmation != null) {
        DeleteConfirmationDialog(
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDelete,
            isRecurring = deleteConfirmation.isRecurring,
        )
    }
}

/**
 * The full-width plum header, one row within the content width (AC-18): Previous week at the start, the week range in
 * the middle and Next week at the end. The header grows with the text (not a fixed-height top bar); at large text the
 * range wraps only between its two dates. In a short window its decorative padding shrinks first.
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
                .padding(top = if (isShortWindow) 0.dp else 4.dp, bottom = if (isShortWindow) 4.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.widthIn(max = MaxContentWidth).fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPreviousWeek) {
                    Icon(PlannerIcons.ChevronLeft, contentDescription = PlannerText.PREVIOUS_WEEK_LABEL)
                }
                WeekRange(
                    selected = state.selectedWeek,
                    current = state.currentWeek,
                    onCurrentWeek = onCurrentWeek,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onNextWeek) {
                    Icon(PlannerIcons.ChevronRight, contentDescription = PlannerText.NEXT_WEEK_LABEL)
                }
            }
        }
    }
}

/**
 * The header's centred week range, a heading. On the current week it is plain text with no click action, spoken as
 * "{range}, current week" (F-11). On any other week the range and a small `today` icon form one pill-shaped button,
 * at least 48 dp high, that returns to the current week and is spoken as "{range}, Return to current week".
 */
@Composable
private fun WeekRange(selected: WeekStart, current: WeekStart, onCurrentWeek: () -> Unit, modifier: Modifier) {
    val label = describeWeekHeader(selected, current)
    val isCurrent = selected == current
    val target = if (isCurrent) {
        modifier.clearAndSetSemantics {
            heading()
            contentDescription = label
        }
    } else {
        modifier
            .clip(RangeShape)
            .clickable(onClickLabel = PlannerText.RETURN_TO_CURRENT_WEEK, role = Role.Button, onClick = onCurrentWeek)
            .clearAndSetSemantics {
                heading()
                contentDescription = label
                role = Role.Button
                onClick(label = PlannerText.RETURN_TO_CURRENT_WEEK) {
                    onCurrentWeek()
                    true
                }
            }
    }
    Row(
        modifier = target.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatWeekRangeForDisplay(selected),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (!isCurrent) {
            Icon(PlannerIcons.Today, contentDescription = null, modifier = Modifier.padding(start = 8.dp).size(20.dp))
        }
    }
}

/**
 * The shortcut row at the top of the weekly list (S-05, design default for owner review): "Inbox N", "Review N" (only
 * while unfinished tasks from earlier weeks exist), "History" and "Lists", as chips that wrap at large text. Each chip is
 * at least 48 dp high to touch and is spoken with its count in words.
 */
@Composable
private fun ShortcutRow(shortcuts: List<PlannerShortcut>, onOpen: (PlannerShortcut) -> Unit) {
    Column(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            shortcuts.forEach { shortcut ->
                val icon = when (shortcut) {
                    is PlannerShortcut.Inbox -> PlannerIcons.Inbox
                    is PlannerShortcut.Review -> null
                    PlannerShortcut.History -> PlannerIcons.History
                    PlannerShortcut.Lists -> PlannerIcons.Checklist
                }
                val label = PlannerText.shortcutLabel(shortcut)
                AssistChip(
                    onClick = { onOpen(shortcut) },
                    label = { Text(PlannerText.shortcutText(shortcut)) },
                    leadingIcon = icon?.let { { Icon(it, contentDescription = null, modifier = Modifier.size(18.dp)) } },
                    modifier = Modifier.clearAndSetSemantics {
                        contentDescription = label
                        role = Role.Button
                        onClick {
                            onOpen(shortcut)
                            true
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun LoadingBody() {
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
internal fun FailedBody(text: String, onRetryLoading: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center)
        Button(onClick = onRetryLoading, modifier = Modifier.padding(top = 16.dp)) { Text(PlannerText.TRY_AGAIN) }
    }
}

/**
 * The shortcut row as the first lazy item, then the week's rows, one lazy item per row, so a row's list index is its
 * [rowIndexOf] plus one. Each item draws its own inset divider below the row (outside any sliding content), except the
 * last. Rows are centred within the content width.
 */
@Composable
private fun LoadedBody(
    shortcuts: List<PlannerShortcut>,
    onOpenShortcut: (PlannerShortcut) -> Unit,
    rows: List<PlannerRow>,
    showsBell: (Task) -> Boolean,
    today: LocalDate,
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
    onShowAllDue: () -> Unit,
    onToggleOverdue: () -> Unit,
    onRetryDueOverview: () -> Unit,
) {
    KeepAtTopEffect(SHORTCUTS_KEY, listState)
    RevealEffect(rows, pendingReveal, listState, snackbarClearancePx, onRevealHandled)
    val snackbarClearance = with(LocalDensity.current) { snackbarClearancePx.toDp() }
    // Read after "Show fewer" recomposes the list, so the toggle is found in the collapsed rows (K-5).
    val coroutineScope = rememberCoroutineScope()
    val currentRows by rememberUpdatedState(rows)
    val clearancePx = with(LocalDensity.current) { FabClearance.roundToPx() } + snackbarClearancePx
    val currentClearancePx by rememberUpdatedState(clearancePx)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = ListBottomPadding + snackbarClearance),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = SHORTCUTS_KEY) {
            Column(Modifier.widthIn(max = MaxContentWidth).fillMaxWidth()) {
                ShortcutRow(shortcuts, onOpenShortcut)
                if (rows.isNotEmpty()) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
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
                            TaskRow(
                                task,
                                today,
                                isPending = isPending,
                                showDueLabel = row.showsDueLabel(),
                                onOpenTask,
                                onSetCompleted,
                                showsBell = showsBell(task),
                            )
                        }
                    }
                    is PlannerRow.DueTodayHeader -> DueTodayHeader(row.count)
                    // Overview rows have no swipe actions; the checkbox and the tappable body are their actions.
                    is PlannerRow.DueItem -> TaskRow(
                        row.task,
                        today,
                        isPending = isTaskPending(row.task.id),
                        showDueLabel = row.showsDueLabel(),
                        onOpenTask,
                        onSetCompleted,
                        showsBell = showsBell(row.task),
                    )
                    is PlannerRow.DueTodayToggle -> TextButton(
                        onClick = {
                            onShowAllDue()
                            // "Show fewer" shortens the list above whatever is in view, so bring the preview back.
                            if (row.isExpanded) {
                                coroutineScope.launch {
                                    withFrameNanos { } // Wait for the collapsed rows.
                                    listState.revealCollapsedDueToday(currentRows, row.key) { currentClearancePx }
                                }
                            }
                        },
                        modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp),
                    ) { Text(if (row.isExpanded) PlannerText.SHOW_FEWER else PlannerText.showAllDue(row.count)) }
                    is PlannerRow.OverdueHeader -> OverdueHeader(row, onToggleOverdue)
                    PlannerRow.DueFailed -> DueFailedRow(onRetryDueOverview)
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
 * Keeps a list that is at the very top there when rows appear above its first row (R-10), such as the due overview
 * after saving a task due today; otherwise the list keeps the old first row in place and the new rows sit above the
 * viewport. Runs after composition and before the new rows are measured, so the check sees the previous position.
 * The new first row ([firstKey]) is compared with the first row of the list's last layout, which the hoisted
 * [listState] keeps while the editor is open, so rows that appeared meanwhile are caught when this screen returns
 * (R-13). A list the user has scrolled keeps its position, and a pending reveal still runs afterwards. With the
 * shortcut row always first, new overview rows appear below it, inside the viewport of a list at the top.
 */
@Composable
private fun KeepAtTopEffect(firstKey: Any?, listState: LazyListState) {
    SideEffect {
        val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
        val laidOutFirstKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
        if (atTop && laidOutFirstKey != null && laidOutFirstKey != firstKey) listState.requestScrollToItem(0)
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
    val rowIndex = rows.rowIndexOf(reveal.taskId) ?: return
    val key = rows[rowIndex].key
    val index = rowIndex + 1 // The shortcut row is lazy item 0.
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
    if (!isFullyVisible(key, bottomClearancePx())) animateScrollToItem(index)
}

/**
 * After "Show fewer" (K-5, V-2): leaves the list alone when the toggle with [toggleKey] is fully visible above the
 * bottom clearance. Otherwise scrolls the "Due today" heading to the top, so the heading, the preview rows and the
 * toggle show together; when they do not all fit (the toggle is still not fully visible), scrolls the toggle to the top
 * instead.
 */
private suspend fun LazyListState.revealCollapsedDueToday(
    rows: List<PlannerRow>,
    toggleKey: Any,
    bottomClearancePx: () -> Int,
) {
    // Lazy item indices: the shortcut row is item 0, so each row's index is one more than its position in [rows].
    val toggleIndex = rows.indexOfFirst { it.key == toggleKey }.let { if (it < 0) return else it + 1 }
    val headerIndex = rows.indexOfFirst { it is PlannerRow.DueTodayHeader }.let { if (it < 0) -1 else it + 1 }
    if (headerIndex < 0 || headerIndex > toggleIndex) {
        revealItem(toggleIndex, toggleKey, bottomClearancePx)
        return
    }
    withFrameNanos { } // Measure against a layout that already contains the collapsed rows.
    if (isFullyVisible(toggleKey, bottomClearancePx())) return
    animateScrollToItem(headerIndex)
    withFrameNanos { } // Measure the settled position.
    if (!isFullyVisible(toggleKey, bottomClearancePx())) animateScrollToItem(toggleIndex)
}

/** Whether the laid-out item with [key] lies fully inside the viewport, above [bottomClearancePx]. */
private fun LazyListState.isFullyVisible(key: Any, bottomClearancePx: Int): Boolean {
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.firstOrNull { it.key == key }
    return item != null &&
        item.offset >= layout.viewportStartOffset &&
        item.offset + item.size <= layout.viewportEndOffset - bottomClearancePx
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
 * The "Due today" heading of the current week's overview: the section name and the number of tasks due today, laid out
 * like a category header without its toggle and plus, and spoken as one heading.
 */
@Composable
private fun DueTodayHeader(count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = PlannerText.dueTodayHeaderLabel(count)
            }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = PlannerText.DUE_TODAY, style = DayflowTextStyles.categoryName, modifier = Modifier.weight(1f))
        Text(
            text = count.toString(),
            style = DayflowTextStyles.count,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * The "Overdue (N)" toggle of the current week's overview, laid out and spoken like a category header's toggle area:
 * the disclosure chevron and the text, one heading with the count in words, the expansion state and the tap action.
 */
@Composable
private fun OverdueHeader(header: PlannerRow.OverdueHeader, onToggle: () -> Unit) {
    val label = PlannerText.overdueHeaderLabel(header.count)
    val stateText = PlannerText.expansionState(header.isExpanded)
    val action = PlannerText.expansionAction(header.isExpanded)
    Row(
        modifier = Modifier
            .fillMaxWidth()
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
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (header.isExpanded) PlannerIcons.ExpandMore else PlannerIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = PlannerText.overdueHeader(header.count),
            style = DayflowTextStyles.categoryName,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
    }
}

/** The due overview's failure row: the message and Try again, which re-observes the due tasks. */
@Composable
private fun DueFailedRow(onRetry: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(PlannerText.DUE_LOAD_FAILED, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.TRY_AGAIN) }
    }
}

/**
 * A task row, at least 52 dp high: the square checkbox centred on the category chevron's column, then the wrapping
 * title (with a small bell when [showsBell], see [hasUpcomingReminder]), the due label when the task has a due date and
 * [showDueLabel] (see [showsDueLabel]), the category's icon and name when [showCategory] (the Inbox) and, when the task
 * has notes, the small notes indicator (T-01). [trailing] (the Inbox's Schedule) sits at the end. Without the label the
 * row is shorter, with the same checkbox and tap target. A completed task shows a primary checked box and a
 * struck-through title in secondary text. An overdue label is in the error colour, but its "Overdue" wording carries the
 * meaning, so colour is never the only signal (D3).
 */
@Composable
internal fun TaskRow(
    task: Task,
    today: LocalDate,
    isPending: Boolean,
    showDueLabel: Boolean,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    showsBell: Boolean = false,
    showCategory: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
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
                .padding(start = 4.dp, end = if (trailing != null) 4.dp else 16.dp, top = 14.dp, bottom = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (task.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showsBell) {
                    Icon(
                        imageVector = PlannerIcons.Notifications,
                        contentDescription = PlannerText.REMINDER_SET_LABEL,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp, top = 2.dp).size(18.dp),
                    )
                }
            }
            val due = task.dueDate
            if (due != null && showDueLabel) {
                val isOverdue = !task.isCompleted && due < today
                Text(
                    text = formatDueLabel(due, today, task.isCompleted),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isOverdue) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (showCategory) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = PlannerIcons.forCategory(task.category),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = task.category.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            if (task.notes != null) {
                Text(
                    text = PlannerText.NOTES_INDICATOR,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) {
            Box(Modifier.padding(top = 2.dp, end = 8.dp)) { trailing() }
        }
    }
}
