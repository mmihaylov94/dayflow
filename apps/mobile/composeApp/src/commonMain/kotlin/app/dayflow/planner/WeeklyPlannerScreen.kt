package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.categoryColor
import app.dayflow.task.categoryIcon
import app.dayflow.task.categoryName
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.ChangeScope
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.DayflowColors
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

/**
 * The header range's fully rounded touch target and ripple, matching the round Search and Show completed buttons beside
 * it (AC-TF1, prototype `.weekhead button{border-radius:999px}`).
 */
private val RangeShape = CircleShape

/**
 * The Weekly tab: the plum one-row week header (Search, the range button with its relative label, Show completed), then one
 * rounded list panel with, on the current week, the due overview, then the six collapsible category groups whose task
 * rows swipe to delete (with confirmation) or toggle completion, the plus-only Add task button and its category
 * chooser, the week picker the range opens, and the bottom bar (Backlog, Weekly, Profile). Stateless.
 *
 * A horizontal drag that starts on the header or the panel's open space, a category heading or the Planned today heading
 * changes the week at release ([onSwipeWeek], true for the next week; AC-TF45 to AC-TF48). Task rows and overview rows
 * keep their own swipes, and the category plus, the due toggles and failure row and pending task rows block it.
 *
 * A long press on a task row (Weekly or the due overview) opens its Clone and Delete menu at the press; those are also
 * the row's accessibility actions (AC-TA1 to AC-TA9). The Planned today heading collapses and expands the overview
 * ([onToggleDueTodayCollapsed]). Completing a task with open subtasks asks first ([WeeklyPlannerUiState.subtaskChoice]).
 */
@Composable
fun WeeklyPlannerScreen(
    state: WeeklyPlannerUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    onOpenWeekPicker: () -> Unit,
    onPickerPreviousMonth: () -> Unit,
    onPickerNextMonth: () -> Unit,
    onPickerSelectWeek: (WeekStart) -> Unit,
    onPickerThisWeek: () -> Unit,
    onPickerNextWeek: () -> Unit,
    onConfirmWeekPicker: () -> Unit,
    onDismissWeekPicker: () -> Unit,
    onRetryLoading: () -> Unit,
    onOpenCategoryChooser: () -> Unit,
    onChooseCategory: (CategoryId) -> Unit,
    onDismissCategoryChooser: () -> Unit,
    onAddTaskToCategory: (CategoryId) -> Unit,
    onToggleCategory: (CategoryId) -> Unit,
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
    onSelectTab: (PlannerTab) -> Unit,
    onSwipeWeek: (Boolean) -> Unit,
    onCloneTask: (Task) -> Unit,
    onToggleDueTodayCollapsed: () -> Unit,
    onChooseOpenSubtasks: (OpenSubtaskChoice) -> Unit,
    onCancelOpenSubtasks: () -> Unit,
    onOpenSearch: () -> Unit = {},
    onToggleShowCompleted: () -> Unit = {},
    onHiddenCompletionAnnounced: (Long) -> Unit = {},
    banner: (@Composable () -> Unit)? = null,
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
            topBar = {
                WeekHeader(
                    state = state,
                    isShortWindow = isShortWindow,
                    onOpenWeekPicker = onOpenWeekPicker,
                    onSwipeWeek = onSwipeWeek,
                    onOpenSearch = onOpenSearch,
                    onToggleShowCompleted = onToggleShowCompleted,
                )
            },
            bottomBar = {
                PlannerBottomBar(
                    selected = PlannerTab.Week,
                    onSelectTab = onSelectTab,
                    weeklyReturnsToCurrentWeek = state.weeklyTabReturnsToCurrentWeek,
                )
            },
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
            // The panel ends at the bottom bar (which keeps clear of the navigation bar itself); its content stays inside
            // the side safe insets.
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = PanelShape,
                modifier = Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding()),
            ) {
                // System bars and cutouts only, not the keyboard: the same reference as the button and snackbar, so a
                // keyboard still hiding after the editor closes does not shrink the viewport a reveal measures.
                val sides = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal)
                // Open panel space (empty week, empty area, loading or failure body) swipes the week; rows that own or
                // block a horizontal drag consume it first.
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding())
                        .windowInsetsPadding(sides)
                        .testTag(PlannerTestTags.PLANNER_PANEL)
                        .periodSwipe { step -> onSwipeWeek(step > 0) },
                ) {
                    when (state.content) {
                        is WeekContent.Loading -> LoadingBody()
                        is WeekContent.Failed -> FailedBody(PlannerText.LOAD_FAILED, onRetryLoading)
                        is WeekContent.Loaded -> LoadedBody(
                            banner = banner,
                            rows = state.plannerRows(),
                            showsBell = state::showsReminderBell,
                            today = state.today,
                            weekdayNames = rememberWeekdayNames(),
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
                            rowActions = TaskRowActions(onClone = onCloneTask, onDelete = onRequestDelete),
                            onToggleDueTodayCollapsed = onToggleDueTodayCollapsed,
                            categories = state.categories,
                        )
                    }
                }
            }
        }
    }

    if (state.isCategoryChooserOpen) {
        CategoryChooserSheet(
            categories = state.categories,
            onChoose = onChooseCategory,
            onDismiss = onDismissCategoryChooser,
        )
    }

    state.weekPicker?.let { picker ->
        WeekPickerDialog(
            selected = picker.selected,
            month = picker.month,
            today = state.today,
            confirmText = PlannerText.SHOW_WEEK,
            onPreviousMonth = onPickerPreviousMonth,
            onNextMonth = onPickerNextMonth,
            onSelectWeek = onPickerSelectWeek,
            onThisWeek = onPickerThisWeek,
            onNextWeek = onPickerNextWeek,
            onConfirm = onConfirmWeekPicker,
            onDismiss = onDismissWeekPicker,
        )
    }

    val deleteConfirmation = state.deleteConfirmation
    if (deleteConfirmation != null) {
        DeleteConfirmationDialog(
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDelete,
            isRecurring = deleteConfirmation.isRecurring,
        )
    }

    state.subtaskChoice?.let { prompt ->
        OpenSubtasksDialog(
            open = prompt.open,
            total = prompt.total,
            onChoose = onChooseOpenSubtasks,
            onCancel = onCancelOpenSubtasks,
        )
    }

    // "{title} completed" when a completion hides its row (Show completed off, plan section 9).
    PoliteAnnouncement(state.hiddenCompletion?.text)
    state.hiddenCompletion?.let { announcement ->
        LaunchedEffect(announcement.id) {
            kotlinx.coroutines.delay(HIDDEN_COMPLETION_ANNOUNCEMENT_MS)
            onHiddenCompletionAnnounced(announcement.id)
        }
    }
}

/** How long the "{title} completed" live region keeps its words before it is cleared. */
internal const val HIDDEN_COMPLETION_ANNOUNCEMENT_MS = 1500L

/**
 * The full-width plum header, one row within the content width (AC-18, AC-TF1): Search, the centred range button with
 * its relative label beneath it, and Show completed (post-v2 smoke fixes: no week arrows, superseding the V2 section 3
 * `[search] [‹] [range] [›] [eye]`). The header grows with the text (not a fixed-height top bar); at large text the
 * range wraps only around the dash. In a short window its decorative padding shrinks first. The whole header is a week
 * swipe surface ([onSwipeWeek]) with no direction cue; a drag that crosses the slop in any direction cancels the range
 * button's and the two icon buttons' taps (AC-TF47). The range opens the week picker on every week; the picker keeps
 * its own month arrows.
 */
@Composable
private fun WeekHeader(
    state: WeeklyPlannerUiState,
    isShortWindow: Boolean,
    onOpenWeekPicker: () -> Unit,
    onSwipeWeek: (Boolean) -> Unit,
    onOpenSearch: () -> Unit,
    onToggleShowCompleted: () -> Unit,
) {
    val colors = LocalDayflowColors.current
    // Edge-to-edge: the header draws behind the status bar but keeps its content clear of it and of side cutouts.
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Surface(
        color = colors.header,
        contentColor = colors.onHeader,
        modifier = Modifier
            .testTag(PlannerTestTags.WEEK_HEADER)
            .periodSwipe(consumeAnyDirection = true) { step -> onSwipeWeek(step > 0) },
    ) {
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
                // Post-v2 smoke fixes: `[search] [range] [eye]`. The two 48 dp buttons balance each other, so the range
                // is centred. A drag that starts on either button is still a week swipe and never activates it
                // (AC-CS18, AC-TF47).
                SearchButton(onOpenSearch)
                WeekRange(
                    selected = state.selectedWeek,
                    current = state.currentWeek,
                    onOpenWeekPicker = onOpenWeekPicker,
                    modifier = Modifier.weight(1f),
                )
                ShowCompletedToggle(state.showCompleted, onToggleShowCompleted)
            }
        }
    }
}

/**
 * The header's centred week range with "Current week", "Next week" or "Previous week" beneath it in the same target
 * ([relativeWeek]; none two or more weeks away). On every week the two lines form one fully rounded button, at least
 * 48 dp high, with no icon, that opens the week picker (AC-TF1). It is a heading and a button spoken as "{spoken range}[,
 * {label}], choose week" ([describeWeekHeader]). The name already says what the button does, so the click action has no
 * label and "choose week" is spoken once (N1). The semantics are set before [clickable] so they replace its own click
 * action rather than adding a second one. It is a polite live region, so every week change (swipe, tab, picker) is
 * announced (AC-TF50). It is the header's only week control: TalkBack reaches week selection through it.
 */
@Composable
private fun WeekRange(selected: WeekStart, current: WeekStart, onOpenWeekPicker: () -> Unit, modifier: Modifier) {
    val ranges = LocalWeekRangeFormat.current
    val label = describeWeekHeader(selected, current, ranges)
    val target = modifier
        .clip(RangeShape)
        .clearAndSetSemantics {
            heading()
            contentDescription = label
            role = Role.Button
            liveRegion = LiveRegionMode.Polite
            onClick {
                onOpenWeekPicker()
                true
            }
        }
        .clickable(role = Role.Button, onClick = onOpenWeekPicker)
    val relative = relativeWeek(selected, current)
    Column(
        modifier = target.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = ranges.formatForDisplay(selected),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        if (relative != null) {
            Text(
                text = PlannerText.relativeWeekLabel(relative),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalDayflowColors.current.headerSecondary,
                textAlign = TextAlign.Center,
            )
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
 * The week's rows, one lazy item per row, so a row's list index is its [rowIndexOf], after the [banner] if there is one. Each
 * item draws its own inset divider below the row (outside any sliding content), except the last. Rows are centred within the
 * content width.
 */
@Composable
private fun LoadedBody(
    banner: (@Composable () -> Unit)?,
    rows: List<PlannerRow>,
    showsBell: (Task) -> Boolean,
    today: LocalDate,
    weekdayNames: WeekdayNames,
    isTaskPending: (TaskId) -> Boolean,
    pendingReveal: RevealRequest?,
    listState: LazyListState,
    snackbarClearancePx: Int,
    onAddTaskToCategory: (CategoryId) -> Unit,
    onToggleCategory: (CategoryId) -> Unit,
    onRevealHandled: (Long) -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    onRequestDelete: (Task) -> Unit,
    onToggleCompletionBySwipe: (Task) -> Unit,
    onShowAllDue: () -> Unit,
    onToggleOverdue: () -> Unit,
    onRetryDueOverview: () -> Unit,
    rowActions: TaskRowActions,
    onToggleDueTodayCollapsed: () -> Unit,
    categories: List<Category>,
) {
    val firstRow = if (banner == null) 0 else 1
    KeepAtTopEffect(if (banner == null) rows.firstOrNull()?.key else BANNER_KEY, listState)
    RevealEffect(rows, firstRow, pendingReveal, listState, snackbarClearancePx, onRevealHandled)
    val snackbarClearance = with(LocalDensity.current) { snackbarClearancePx.toDp() }
    // Read after "Show fewer" recomposes the list, so the toggle is found in the collapsed rows (K-5).
    val coroutineScope = rememberCoroutineScope()
    val currentRows by rememberUpdatedState(rows)
    val currentFirstRow by rememberUpdatedState(firstRow)
    val clearancePx = with(LocalDensity.current) { FabClearance.roundToPx() } + snackbarClearancePx
    val currentClearancePx by rememberUpdatedState(clearancePx)
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = ListBottomPadding + snackbarClearance),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        bannerItem(MaxContentWidth, banner)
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
                        onToggle = { onToggleCategory(row.category.id) },
                        onAdd = { onAddTaskToCategory(row.category.id) },
                    )
                    is PlannerRow.TaskItem -> {
                        val task = row.task
                        val isPending = isTaskPending(task.id)
                        // Right to left asks to delete; left to right completes or reopens, revealing a checkmark or
                        // the reopen icon by the shown state. Off while the task has a write pending; the row then
                        // blocks the week swipe instead (an enabled row owns its drags, AC-TF48).
                        SwipeActionRow(
                            enabled = !isPending,
                            onSwipeLeft = { onRequestDelete(task) },
                            onSwipeRight = { onToggleCompletionBySwipe(task) },
                            swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isPending) Modifier.blocksPeriodSwipe() else Modifier),
                        ) {
                            TaskRow(
                                task,
                                today,
                                isPending = isPending,
                                dateStyle = row.dateStyle(),
                                weekdayNames = weekdayNames,
                                onOpenTask = onOpenTask,
                                onSetCompleted = onSetCompleted,
                                showsBell = showsBell(task),
                                actions = rowActions,
                            )
                        }
                    }
                    is PlannerRow.DueTodayHeader -> DueTodayHeader(row, onToggleDueTodayCollapsed)
                    // Overview rows swipe like Weekly rows (AC-TA57): right to left asks to delete, left to right
                    // completes or reopens; an enabled row owns its horizontal drags, so a drag on it never changes the
                    // week (AC-TA58). A pending row blocks the week swipe instead.
                    is PlannerRow.DueItem -> {
                        val task = row.task
                        val isPending = isTaskPending(task.id)
                        SwipeActionRow(
                            enabled = !isPending,
                            onSwipeLeft = { onRequestDelete(task) },
                            onSwipeRight = { onToggleCompletionBySwipe(task) },
                            swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isPending) Modifier.blocksPeriodSwipe() else Modifier),
                        ) {
                            TaskRow(
                                task,
                                today,
                                isPending = isPending,
                                dateStyle = row.dateStyle(),
                                weekdayNames = weekdayNames,
                                onOpenTask = onOpenTask,
                                onSetCompleted = onSetCompleted,
                                showsBell = showsBell(task),
                                // Planned today and Past planned day mix categories, so each row names its own (F001 F2,
                                // AC-CS54); the ordinary weekly rows sit under their category header and stay compact.
                                showCategory = true,
                                categories = categories,
                                actions = rowActions,
                            )
                        }
                    }
                    is PlannerRow.DueTodayToggle -> TextButton(
                        onClick = {
                            onShowAllDue()
                            // "Show fewer" shortens the list above whatever is in view, so bring the preview back.
                            if (row.isExpanded) {
                                coroutineScope.launch {
                                    withFrameNanos { } // Wait for the collapsed rows.
                                    listState.revealCollapsedDueToday(currentRows, currentFirstRow, row.key) { currentClearancePx }
                                }
                            }
                        },
                        modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp).blocksPeriodSwipe(),
                    ) { Text(if (row.isExpanded) PlannerText.SHOW_FEWER else PlannerText.showAllDue(row.count)) }
                    is PlannerRow.OverdueHeader -> Box(Modifier.blocksPeriodSwipe()) { OverdueHeader(row, onToggleOverdue) }
                    PlannerRow.DueFailed -> Box(Modifier.blocksPeriodSwipe()) { DueFailedRow(onRetryDueOverview) }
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

internal const val BANNER_KEY = "sync-banner"

/** The [banner] above the rows of Weekly and the Backlog, as wide as they are and scrolling with them. */
internal fun LazyListScope.bannerItem(maxWidth: Dp, banner: (@Composable () -> Unit)?) {
    if (banner == null) return
    item(key = BANNER_KEY) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { banner() }
    }
}

/**
 * Keeps a list that is at the very top there when rows appear above its first row (R-10), such as the due overview
 * after saving a task due today; otherwise the list keeps the old first row in place and the new rows sit above the
 * viewport. Runs after composition and before the new rows are measured, so the check sees the previous position.
 * The new first row ([firstKey]) is compared with the first row of the list's last layout, which the hoisted
 * [listState] keeps while the editor is open, so rows that appeared meanwhile are caught when this screen returns
 * (R-13). A list the user has scrolled keeps its position, and a pending reveal still runs afterwards.
 */
@Composable
internal fun KeepAtTopEffect(firstKey: Any?, listState: LazyListState) {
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
    firstRow: Int,
    reveal: RevealRequest?,
    listState: LazyListState,
    snackbarClearancePx: Int,
    onRevealHandled: (Long) -> Unit,
) {
    val clearancePx = with(LocalDensity.current) { FabClearance.roundToPx() } + snackbarClearancePx
    val currentClearancePx by rememberUpdatedState(clearancePx)
    if (reveal == null) return
    val row = rows.rowIndexOf(reveal.taskId) ?: return
    val index = firstRow + row
    val key = rows[row].key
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
 * bottom clearance. Otherwise scrolls the "Planned today" heading to the top, so the heading, the preview rows and the
 * toggle show together; when they do not all fit (the toggle is still not fully visible), scrolls the toggle to the top
 * instead.
 */
private suspend fun LazyListState.revealCollapsedDueToday(
    rows: List<PlannerRow>,
    firstRow: Int,
    toggleKey: Any,
    bottomClearancePx: () -> Int,
) {
    // Lazy item indices are the rows' positions, after the banner.
    val toggleIndex = firstRow + rows.indexOfFirst { it.key == toggleKey }.let { if (it < 0) return else it }
    val headerIndex = firstRow + rows.indexOfFirst { it is PlannerRow.DueTodayHeader }
    if (headerIndex < firstRow || headerIndex > toggleIndex) {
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
 * in words, the expansion state and the tap action (A-10); no live region. The "Unknown category" header is always
 * expanded and not a toggle: it has no chevron, no click action and no expansion state (repair round 1, Minor 6).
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
                .then(
                    if (header.isUnknown) {
                        Modifier.clearAndSetSemantics {
                            heading()
                            contentDescription = label
                        }
                    } else {
                        Modifier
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
                    },
                )
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (header.isUnknown) {
                Spacer(Modifier.size(24.dp))
            } else {
                Icon(
                    imageVector = if (header.isExpanded) PlannerIcons.ExpandMore else PlannerIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // The group's icon in the category's colour (post-v2 smoke fixes AC3.4); decorative, the name is read.
            CategoryGlyph(
                icon = category.icon,
                color = category.color,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .semantics { categoryColorKey = category.color.key },
            )
            Text(
                text = category.name,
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
        if (header.isUnknown) {
            // Nothing can be added to a category that is not in the catalog; the space keeps the counts aligned.
            Spacer(Modifier.size(48.dp))
        } else {
            // The plus never starts a week swipe; the toggle area does (AC-TF45, AC-TF48).
            IconButton(onClick = onAdd, modifier = Modifier.blocksPeriodSwipe()) {
                Icon(PlannerIcons.Add, contentDescription = PlannerText.addToCategoryLabel(category))
            }
        }
    }
}

/**
 * The "Planned today" toggle of the current week's overview (AC-TA54): the disclosure chevron, the section name and the
 * number of tasks planned today, laid out like a category header's toggle area and spoken like "Past planned day (N)":
 * one heading with the count, the expansion state and the tap action. Collapsed, the section shows only this header. It
 * stays a week swipe surface (D-70): a horizontal drag changes the week and its consumed moves cancel the tap, so a drag
 * never toggles it (AC-TA58).
 */
@Composable
private fun DueTodayHeader(header: PlannerRow.DueTodayHeader, onToggle: () -> Unit) {
    val isExpanded = !header.isCollapsed
    val label = PlannerText.dueTodayHeaderLabel(header.count)
    val stateText = PlannerText.expansionState(isExpanded)
    val action = PlannerText.expansionAction(isExpanded)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PlannerTestTags.DUE_TODAY_HEADER)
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
            imageVector = if (isExpanded) PlannerIcons.ExpandMore else PlannerIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = PlannerText.DUE_TODAY,
            style = DayflowTextStyles.categoryName,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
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
 * The "Past planned day (N)" toggle of the current week's overview, laid out and spoken like a category header's toggle area:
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
 * A compact task row, at least 52 dp high (AC-102): the square checkbox centred on the category chevron's column, then
 * the wrapping title (with a small bell when [showsBell], see [hasUpcomingReminder]) and, at the trailing edge of the
 * title line, the planned day (and time) in [dateStyle] ([compactDueLabel]), which never wraps or truncates; the title wraps instead.
 * Beneath it the second line ([compactDetail]): "Past planned day" in the error colour, then "Notes" or "Checklist · 1/3". Then
 * the category's icon and name from [categories] when [showCategory]: on the Backlog, the overview (Planned today and Past
 * planned day) and Search, never on the ordinary weekly rows under their category header; "Unknown category" and the
 * default icon for an id not in the catalog. [trailing] (the Backlog's Schedule) sits at the end. A
 * completed task shows a primary checked box and a struck-through title in secondary text. The "Past planned day" wording
 * carries the meaning, so colour is never the only signal (D3).
 */
@Composable
internal fun TaskRow(
    task: Task,
    today: LocalDate,
    isPending: Boolean,
    dateStyle: RowDateStyle,
    weekdayNames: WeekdayNames,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    showsBell: Boolean = false,
    showCategory: Boolean = false,
    categories: List<Category> = emptyList(),
    actions: TaskRowActions? = null,
    trailing: (@Composable () -> Unit)? = null,
    metaSuffix: String? = null,
) {
    // The long-press menu (V2 section 2, AC-TA1 to AC-TA7): off while the task has a completion or delete pending.
    val menu = remember { RowMenuState() }
    val hasMenu = actions != null && !isPending
    LaunchedEffect(hasMenu) { if (!hasMenu) menu.close() }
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
                .testTag(PlannerTestTags.taskRowBody(task.id))
                // Tap opens ("Open"), long press shows the menu ("Show task actions"); Clone and Delete are also
                // custom accessibility actions (AC-TA5). The checkbox is unchanged (M4).
                .longPressMenuTarget(
                    menu = menu,
                    enabled = true,
                    onClickLabel = PlannerText.OPEN_LABEL,
                    onLongClickLabel = PlannerText.SHOW_TASK_ACTIONS,
                    hasMenu = hasMenu,
                    customActions = if (actions == null) {
                        emptyList()
                    } else {
                        listOf(
                            PlannerText.CLONE_TASK to { actions.onClone(task) },
                            PlannerText.DELETE_TASK to { actions.onDelete(task) },
                        )
                    },
                    onClick = { onOpenTask(task) },
                )
                .padding(start = 4.dp, end = if (trailing != null) 4.dp else 16.dp, top = 14.dp, bottom = 14.dp),
        ) {
            if (actions != null) {
                RowActionMenu(
                    state = menu,
                    label = PlannerText.taskActionsLabel(task.title),
                    testTag = PlannerTestTags.TASK_MENU,
                    entries = taskMenuEntries(
                        onClone = { actions.onClone(task) },
                        onDelete = { actions.onDelete(task) },
                    ),
                )
            }
            val due = compactDueLabel(
                task,
                dateStyle,
                today,
                weekdayNames,
                LocalTaskDateFormat.current,
                rememberIs24HourFormat(),
            )
            CompactTitleLine(task, due, showsBell)
            compactDetail(task, today, weekdayNames)?.let { CompactDetailLine(it) }
            if (showCategory) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.testTag(PlannerTestTags.taskRowCategory(task.id)),
                ) {
                    val icon = categories.categoryIcon(task.categoryId)
                    val color = categories.categoryColor(task.categoryId)
                    // Decorative (the name is read) and in the category's colour (AC3.4); the tag and the test-only
                    // keys let device tests check the icon and its colour.
                    CategoryGlyph(
                        icon = icon,
                        color = color,
                        size = 18.dp,
                        modifier = Modifier
                            .testTag(PlannerTestTags.taskRowCategoryIcon(task.id))
                            .semantics {
                                categoryIconKey = icon.key
                                categoryColorKey = color.key
                            },
                    )
                    // Search's meta line (decisions/003): the category name ellipsizes on one line before the week
                    // or "Backlog" suffix, which never wraps; elsewhere the name wraps as before.
                    Text(
                        text = categories.categoryName(task.categoryId),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (metaSuffix != null) 1 else Int.MAX_VALUE,
                        overflow = if (metaSuffix != null) TextOverflow.Ellipsis else TextOverflow.Clip,
                        modifier = Modifier.padding(start = 6.dp).weight(1f, fill = false),
                    )
                    if (metaSuffix != null) {
                        Text(
                            text = " · $metaSuffix",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            softWrap = false,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (trailing != null) {
            Box(Modifier.padding(top = 2.dp, end = 8.dp)) { trailing() }
        }
    }
}

/**
 * A compact row's title line: the wrapping title, the priority marker ([PriorityMarker]: the amber warning triangle
 * spoken "High priority", the blue double chevron spoken "Low priority", nothing for Medium) and the bell on the left,
 * the planned day [due] at the trailing edge. The label is measured first and never wraps or truncates, so a long title
 * at large text wraps beside it; the title shrinks before the marker, so the marker stays visible on long and completed
 * titles.
 */
@Composable
internal fun CompactTitleLine(task: Task, due: CompactDueLabel?, showsBell: Boolean) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.Top) {
        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.Top) {
            Text(
                text = task.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (task.isCompleted) secondary else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                modifier = Modifier.weight(1f, fill = false),
            )
            PriorityMarker(task.priority)
            if (showsBell) {
                Icon(
                    imageVector = PlannerIcons.Notifications,
                    contentDescription = PlannerText.REMINDER_SET_LABEL,
                    tint = secondary,
                    modifier = Modifier.padding(start = 6.dp, top = 2.dp).size(18.dp),
                )
            }
        }
        if (due != null) {
            Text(
                text = due.text,
                style = MaterialTheme.typography.bodyMedium,
                color = secondary,
                softWrap = false,
                maxLines = 1,
                modifier = Modifier
                    .padding(start = 8.dp, top = 2.dp)
                    .semantics { contentDescription = due.spoken },
            )
        }
    }
}

/** The row priority marker's size (AC2.8: 18 to 20 dp). */
internal val PriorityMarkerSize = 18.dp

/**
 * The row marker of [priority] (post-v2 smoke fixes, D-151 proposed): [PriorityMarkerSize], 6 dp after the title and
 * 2 dp down so it sits on the first title line, tinted [priorityTint] in the current theme, with its one spoken label
 * ("High priority" or "Low priority"); nothing at all for Medium, so no gap is reserved. The rows, the review rows and
 * the goal link sheet all draw it.
 */
@Composable
internal fun PriorityMarker(priority: TaskPriority) {
    val icon = priorityMarkerIcon(priority) ?: return
    Icon(
        imageVector = icon,
        contentDescription = PlannerText.priorityLabel(priority),
        tint = priorityTint(priority, LocalDayflowColors.current),
        modifier = Modifier
            .padding(start = 6.dp, top = 2.dp)
            .size(PriorityMarkerSize)
            .testTag(PlannerTestTags.PRIORITY_MARKER)
            .semantics { priorityGlyphKey = priority.id },
    )
}

/**
 * The one glyph mapping for every place a priority symbol appears (rows, review rows, the goal link sheet and the
 * details line): the outlined warning triangle with "!" for High, the double chevron down for Low, none for Medium.
 * Selectors (the editor's priority pills and Search's priority filter) stay text only.
 */
internal fun priorityMarkerIcon(priority: TaskPriority): ImageVector? = when (priority) {
    TaskPriority.HIGH -> PlannerIcons.PriorityHigh
    TaskPriority.LOW -> PlannerIcons.PriorityLow
    TaskPriority.MEDIUM -> null
}

/** [priority]'s glyph colour in [colors]' theme: dark amber for High, cool blue for Low; unspecified for Medium. */
internal fun priorityTint(priority: TaskPriority, colors: DayflowColors): Color = when (priority) {
    TaskPriority.HIGH -> colors.priorityHigh
    TaskPriority.LOW -> colors.priorityLow
    TaskPriority.MEDIUM -> Color.Unspecified
}

/**
 * A compact row's second line: "Past planned day" in the error colour, then "Scheduled Mon", then "Notes" or "Checklist · 1/3" in
 * secondary text, joined by " · ".
 */
@Composable
internal fun CompactDetailLine(detail: CompactDetail) {
    val error = MaterialTheme.colorScheme.error
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val text = buildAnnotatedString {
        if (detail.isOverdue) withStyle(SpanStyle(color = error)) { append(PlannerText.OVERDUE) }
        listOfNotNull(detail.scheduled, detail.content).forEachIndexed { index, part ->
            if (detail.isOverdue || index > 0) append(" · ")
            append(part)
        }
    }
    val spoken = listOfNotNull(
        PlannerText.OVERDUE.takeIf { detail.isOverdue },
        detail.scheduledSpoken,
        detail.contentSpoken,
    ).joinToString(", ")
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = secondary,
        modifier = Modifier.semantics { contentDescription = spoken },
    )
}
