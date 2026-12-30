package app.dayflow.planner

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTextStyles
import kotlinx.datetime.LocalDate
import app.dayflow.theme.LocalDayflowColors

/** Bottom list padding, so the floating Add button never covers the last row. */
private val InboxBottomPadding = 96.dp

/**
 * The Backlog tab: tasks with no week. The plum header has the title only (no Back arrow, prototype `toolbar`); a flat list of
 * unfinished tasks (by planned day, undated last, then priority and time), each with its checkbox, "Mon 7 Dec" day,
 * category and a Schedule button that opens the week chooser, then a collapsed "Completed (N)" section; the plus-only
 * Add button ("Add to Backlog") opens the category chooser for a new task with no week; the bottom bar (Backlog, Weekly,
 * Profile). A long press on a row's body (or its "Clone task" and "Delete task" accessibility actions) opens the task
 * menu; the Backlog draws the delete confirmation and the "Complete open subtasks too?" dialog itself (M1). System Back
 * calls [onBack], which returns to Weekly. Stateless.
 */
@Composable
fun InboxScreen(
    state: WeeklyPlannerUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    onSchedule: (Task) -> Unit,
    onToggleCompleted: () -> Unit,
    onOpenCategoryChooser: () -> Unit,
    onChooseCategory: (CategoryId) -> Unit,
    onDismissCategoryChooser: () -> Unit,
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
    onSelectTab: (PlannerTab) -> Unit,
    onCloneTask: (Task) -> Unit,
    onRequestDelete: (Task) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (ChangeScope) -> Unit,
    onChooseOpenSubtasks: (OpenSubtaskChoice) -> Unit,
    onCancelOpenSubtasks: () -> Unit,
    onOpenSearch: () -> Unit = {},
    onToggleShowCompleted: () -> Unit = {},
    onHiddenCompletionAnnounced: (Long) -> Unit = {},
    banner: (@Composable () -> Unit)? = null,
) {
    val weekdayNames = rememberWeekdayNames()
    // Backlog rows offer the task menu too (unfinished and Completed, AC-TA1); they keep Schedule and gain no swipe.
    val rowActions = TaskRowActions(onClone = onCloneTask, onDelete = onRequestDelete)
    ListScreen(
        title = PlannerText.INBOX,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        header = { InboxHeader(state.showCompleted, onOpenSearch, onToggleShowCompleted) },
        bottomBar = { PlannerBottomBar(selected = PlannerTab.Inbox, onSelectTab = onSelectTab) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenCategoryChooser,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(PlannerIcons.Add, contentDescription = PlannerText.ADD_TO_INBOX)
            }
        },
    ) {
        // Names need the catalog: until its first emission the rows wait, so none reads "Unknown category" (repair 1).
        if (!state.isCatalogLoaded) LoadingBody() else when (val inbox = state.inbox) {
            TaskListState.Loading -> LoadingBody()
            TaskListState.Failed -> FailedBody(PlannerText.INBOX_LOAD_FAILED, onRetry)
            is TaskListState.Loaded -> {
                val rows = inboxRows(inbox.tasks, state.isInboxCompletedExpanded, state.showCompleted)
                // A banner that appears while the list is at its top shows there, not above it.
                if (banner != null) KeepAtTopEffect(BANNER_KEY, listState)
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = InboxBottomPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    bannerItem(ListMaxContentWidth, banner)
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                            when (row) {
                                InboxRow.Empty -> Text(
                                    text = PlannerText.INBOX_EMPTY,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                                is InboxRow.Item -> {
                                    val task = row.task
                                    TaskRow(
                                        task = task,
                                        today = state.today,
                                        isPending = state.isTaskPending(task.id),
                                        dateStyle = RowDateStyle.DATE,
                                        weekdayNames = weekdayNames,
                                        onOpenTask = onOpenTask,
                                        onSetCompleted = onSetCompleted,
                                        showsBell = state.showsReminderBell(task),
                                        showCategory = true,
                                        categories = state.categories,
                                        actions = rowActions,
                                        trailing = if (task.isCompleted) {
                                            null
                                        } else {
                                            {
                                                TextButton(
                                                    onClick = { onSchedule(task) },
                                                    enabled = !state.isTaskPending(task.id),
                                                    modifier = Modifier.heightIn(min = 48.dp),
                                                ) { Text(PlannerText.SCHEDULE) }
                                            }
                                        },
                                    )
                                }
                                is InboxRow.CompletedHeader -> CompletedHeader(row, onToggleCompleted)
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

    if (state.isCategoryChooserOpen) {
        CategoryChooserSheet(
            categories = state.categories,
            onChoose = onChooseCategory,
            onDismiss = onDismissCategoryChooser,
        )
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

    // The menu's Delete and a completion with open subtasks ask over the Backlog itself (M1, AC-TA3).
    state.deleteConfirmation?.let { confirmation ->
        DeleteConfirmationDialog(
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDelete,
            isRecurring = confirmation.isRecurring,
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

/**
 * The Backlog's "Completed (N)" toggle, laid out and spoken like the due overview's "Past planned day (N)": the disclosure chevron
 * and the text, one heading with the count in words, the expansion state and the tap action.
 */
@Composable
private fun CompletedHeader(header: InboxRow.CompletedHeader, onToggle: () -> Unit) {
    val label = PlannerText.completedHeaderLabel(header.count)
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
            text = PlannerText.completedHeader(header.count),
            style = DayflowTextStyles.categoryName,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
    }
}

/**
 * The Backlog tab's plum header: the title "Backlog" (a heading) on one line at the start, at least 48 dp high below the
 * status bar and growing with large text. System Back still returns to Weekly.
 */
@Composable
private fun InboxHeader(showCompleted: Boolean, onOpenSearch: () -> Unit, onToggleShowCompleted: () -> Unit) {
    val colors = LocalDayflowColors.current
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    Surface(color = colors.header, contentColor = colors.onHeader) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = PlannerText.INBOX,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 12.dp, end = 12.dp).semantics { heading() },
            )
            // V2 section 3: the same Search and Show completed controls as Weekly, trailing.
            SearchButton(onOpenSearch)
            ShowCompletedToggle(showCompleted, onToggleShowCompleted)
        }
    }
}
