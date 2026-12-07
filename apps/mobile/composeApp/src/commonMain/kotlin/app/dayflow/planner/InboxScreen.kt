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
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTextStyles
import kotlinx.datetime.LocalDate
import app.dayflow.theme.LocalDayflowColors

/** Bottom list padding, so the floating Add button never covers the last row. */
private val InboxBottomPadding = 96.dp

/**
 * The Inbox tab: tasks with no week. The plum header has the Profile button and menu and the title; a flat list of
 * unfinished tasks (with a due date first, earliest first, then undated), each with its checkbox, "Mon 7 Dec" deadline,
 * category and a Schedule button that opens the week chooser, then a collapsed "Completed (N)" section; the plus-only
 * Add button ("Add to Inbox") opens the category chooser for a new task with no week; the bottom bar. System Back calls
 * [onBack], which returns to Weekly. Stateless.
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
    onChooseCategory: (Category) -> Unit,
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
    onOpenProfileMenu: () -> Unit,
    onDismissProfileMenu: () -> Unit,
    onOpenLists: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReview: () -> Unit,
) {
    val weekdayNames = rememberWeekdayNames()
    ListScreen(
        title = PlannerText.INBOX,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        header = {
            InboxHeader {
                ProfileMenuButton(
                    isOpen = state.isProfileMenuOpen,
                    onOpen = onOpenProfileMenu,
                    onDismiss = onDismissProfileMenu,
                    onOpenLists = onOpenLists,
                    onOpenHistory = onOpenHistory,
                    onOpenReview = onOpenReview,
                )
            }
        },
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
        when (val inbox = state.inbox) {
            TaskListState.Loading -> LoadingBody()
            TaskListState.Failed -> FailedBody(PlannerText.INBOX_LOAD_FAILED, onRetry)
            is TaskListState.Loaded -> {
                val rows = inboxRows(inbox.tasks, state.isInboxCompletedExpanded)
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = InboxBottomPadding),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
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
        CategoryChooserSheet(onChoose = onChooseCategory, onDismiss = onDismissCategoryChooser)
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

/**
 * The Inbox's "Completed (N)" toggle, laid out and spoken like the due overview's "Overdue (N)": the disclosure chevron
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
 * The Inbox tab's plum header: [profile] at the top left, then the title "Inbox" (a heading) on one line, at least
 * 48 dp high below the status bar and growing with large text.
 */
@Composable
private fun InboxHeader(profile: @Composable () -> Unit) {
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
            profile()
            Text(
                text = PlannerText.INBOX,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 4.dp, end = 12.dp).semantics { heading() },
            )
        }
    }
}
