package app.dayflow

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dayflow.data.ListOperations
import app.dayflow.data.TaskOperations
import app.dayflow.lists.ui.ListsDestination
import app.dayflow.lists.ui.ListsMessage
import app.dayflow.lists.ui.ListsText
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.planner.HistoryScreen
import app.dayflow.planner.InboxScreen
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerDestination
import app.dayflow.planner.PlannerText
import app.dayflow.planner.ProfileScreen
import app.dayflow.planner.ReviewScreen
import app.dayflow.planner.TaskEditorScreen
import app.dayflow.planner.WeeklyPlannerScreen
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.planner.reminderNotices
import app.dayflow.planner.rememberWeekRangeFormat
import app.dayflow.reminder.NoReminderAccess
import app.dayflow.reminder.PlatformReminderAccess
import app.dayflow.task.TaskId
import app.dayflow.theme.DayflowTheme
import kotlin.time.Clock
import kotlinx.datetime.TimeZone

/** Delivers system Back to shared code; each platform host supplies its own (Android: `BackHandler`). */
typealias PlatformBackHandler = @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit

/**
 * Lets the platform tell shared code that the local date may have changed: it calls `onChange` when the app resumes and
 * when the system time, date or time zone changes (Android: lifecycle ON_RESUME and a not-exported receiver). Local
 * midnight itself is handled by the planner's own timer.
 */
typealias PlatformDateChangeEffect = @Composable (onChange: () -> Unit) -> Unit

/**
 * Shared root composable. Platform hosts call this with the task and list stores, a back handler and optionally a
 * date-change effect (the default does nothing, so hosts without one still compile); no platform APIs here.
 *
 * - [reminderAccess] supplies the platform's notification and exact-alarm state and actions; the default reports full
 *   access with no-op actions. The planner decides when to ask for notification permission (once, when a reminder time
 *   is confirmed and permission was never asked) and which notices the editor shows.
 * - [openTaskRequest] is a task to open from a reminder notification, or null. Each new value is handed to the planner
 *   once ([WeeklyPlannerViewModel.openTaskFromReminder]), then [onOpenTaskRequestHandled] is called and the host clears
 *   it.
 *
 * The screen under the editor follows the planner's destination: the Weekly tab (home), the Inbox tab or the Profile
 * tab, each with the bottom bar, or the review, the history or Lists opened from the Profile page. Lists has its own
 * [ListsViewModel]; it is reset whenever the destination leaves Lists, and its request to open an already scheduled
 * item's task opens the planner's editor over Lists. Both ViewModels' messages show through the one snackbar host;
 * opening an editor dismisses the visible one (AC-104).
 *
 * Week ranges everywhere come from the platform's locale formatter ([rememberWeekRangeFormat]), provided once here as
 * [LocalWeekRangeFormat]; snackbar text uses the same instance.
 */
@Composable
fun App(
    tasks: TaskOperations,
    lists: ListOperations,
    backHandler: PlatformBackHandler,
    dateChangeEffect: PlatformDateChangeEffect = {},
    reminderAccess: PlatformReminderAccess = { NoReminderAccess },
    openTaskRequest: TaskId? = null,
    onOpenTaskRequestHandled: () -> Unit = {},
) {
    DayflowTheme {
        CompositionLocalProvider(LocalWeekRangeFormat provides rememberWeekRangeFormat()) {
            PlannerRoot(tasks, lists, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)
        }
    }
}

/** [App]'s content inside the theme and the week range formatter; see [App]. */
@Composable
private fun PlannerRoot(
    tasks: TaskOperations,
    lists: ListOperations,
    backHandler: PlatformBackHandler,
    dateChangeEffect: PlatformDateChangeEffect,
    reminderAccess: PlatformReminderAccess,
    openTaskRequest: TaskId?,
    onOpenTaskRequestHandled: () -> Unit,
) {
    val ranges = LocalWeekRangeFormat.current
    val viewModel = viewModel { WeeklyPlannerViewModel(tasks, Clock.System, TimeZone::currentSystemDefault) }
    val listsViewModel = viewModel { ListsViewModel(lists, Clock.System, TimeZone::currentSystemDefault) }
    val state = viewModel.uiState
    val listsState = listsViewModel.uiState
    dateChangeEffect(viewModel::onDateMayHaveChanged)
    // Hoisted so the scroll positions and messages survive opening and closing the editor.
    val listState = rememberLazyListState()
    val inboxListState = rememberLazyListState()
    val reviewListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val listsOverviewListState = rememberLazyListState()
    // Keyed by the open list: another list starts at its top, while the same list keeps its place under the editor.
    val listDetailListState = rememberSaveable(listsState.openListId?.value, saver = LazyListState.Saver) {
        LazyListState()
    }
    val importListState = rememberSaveable(listsState.openListId?.value, saver = LazyListState.Saver) {
        LazyListState()
    }
    val snackbarHostState = remember { SnackbarHostState() }

    val access = reminderAccess()
    val currentAccess by rememberUpdatedState(access)
    SideEffect { viewModel.onNotificationAccessChanged(access.notifications) }
    val notificationRequest = state.notificationRequest
    LaunchedEffect(notificationRequest?.id) {
        if (notificationRequest == null) return@LaunchedEffect
        currentAccess.requestNotifications()
        viewModel.acknowledgeNotificationRequest(notificationRequest.id)
    }

    val currentOnOpenTaskRequestHandled by rememberUpdatedState(onOpenTaskRequestHandled)
    LaunchedEffect(openTaskRequest) {
        if (openTaskRequest == null) return@LaunchedEffect
        viewModel.openTaskFromReminder(openTaskRequest)
        currentOnOpenTaskRequestHandled()
    }

    // Leaving Lists (Back to its tab, a reminder tap, Show on a message) clears its transient state.
    LaunchedEffect(state.destination) {
        if (state.destination != PlannerDestination.Lists) listsViewModel.reset()
    }

    // Scheduling an item that is already linked opens the existing task over Lists, only while Lists shows.
    val openRequest = listsState.openTaskRequest
    LaunchedEffect(openRequest?.id) {
        if (openRequest == null) return@LaunchedEffect
        if (viewModel.uiState.destination == PlannerDestination.Lists) {
            viewModel.openTaskInPlace(openRequest.taskId)
        }
        listsViewModel.acknowledgeOpenTaskRequest(openRequest.id)
    }

    val listsMessage = listsState.message
    LaunchedEffect(listsMessage?.id) {
        if (listsMessage == null) return@LaunchedEffect
        val action = ListsText.messageAction(listsMessage)
        val result = snackbarHostState.showSnackbar(
            message = ListsText.messageText(listsMessage, ranges),
            actionLabel = action,
            withDismissAction = action != null,
            duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        when {
            result != SnackbarResult.ActionPerformed -> listsViewModel.onMessageShown(listsMessage)
            listsMessage is ListsMessage.Scheduled -> {
                listsViewModel.onMessageShown(listsMessage)
                viewModel.showTaskInWeek(listsMessage.week, listsMessage.category, listsMessage.taskId)
            }
            else -> listsViewModel.onMessageAction(listsMessage)
        }
    }

    val message = state.message
    LaunchedEffect(message?.id) {
        if (message == null) return@LaunchedEffect
        val action = PlannerText.messageAction(message)
        val result = snackbarHostState.showSnackbar(
            message = PlannerText.messageText(message, ranges),
            actionLabel = action,
            withDismissAction = action != null,
            duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.onMessageAction(message)
        } else {
            viewModel.onMessageShown(message)
        }
    }

    // Opening any editor dismisses the visible snackbar, including a Lists message (the planner clears its own).
    val isEditorOpen = state.editor != null
    LaunchedEffect(isEditorOpen) {
        if (isEditorOpen) snackbarHostState.currentSnackbarData?.dismiss()
    }

    val editor = state.editor
    if (editor != null) {
        TaskEditorScreen(
            editor = editor,
            today = state.today,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onTitleChange = viewModel::updateTitle,
            onCategorySelect = viewModel::selectCategory,
            onNotesChange = viewModel::updateNotes,
            onShowWeekControls = viewModel::showWeekControls,
            onPreviousWeek = viewModel::moveEditorToPreviousWeek,
            onNextWeek = viewModel::moveEditorToNextWeek,
            onSave = viewModel::save,
            onFocusRequestHandled = viewModel::acknowledgeFocusRequest,
            onRequestClose = viewModel::requestCloseEditor,
            onConfirmDiscard = viewModel::confirmDiscard,
            onDismissDiscard = viewModel::dismissDiscardPrompt,
            onRequestDelete = viewModel::requestDeleteFromEditor,
            onDismissDelete = viewModel::dismissEditorDelete,
            onConfirmDelete = viewModel::confirmEditorDelete,
            onRetryDelete = viewModel::retryEditorDelete,
            onSetDueToday = viewModel::setDueToday,
            onSetDueTomorrow = viewModel::setDueTomorrow,
            onOpenDuePicker = viewModel::openDuePicker,
            onPickDate = viewModel::pickDate,
            onDismissDatePicker = viewModel::dismissDatePicker,
            onClearDueDate = viewModel::clearDueDate,
            onSelectRepeat = viewModel::selectRepeat,
            onChooseSaveScope = viewModel::chooseSaveScope,
            onDismissScopePrompt = viewModel::dismissScopePrompt,
            onScheduleWeek = viewModel::scheduleEditorWeek,
            onMoveToInbox = viewModel::moveEditorToInbox,
            onOpenReminderPicker = viewModel::openReminderPicker,
            onPickReminderTime = viewModel::pickReminderTime,
            onDismissReminderTimePicker = viewModel::dismissReminderTimePicker,
            onRemoveReminder = viewModel::removeReminder,
            reminderNotices = reminderNotices(editor.fields.reminderAt, access.notifications, access.exactTiming),
            onOpenNotificationSettings = { currentAccess.openNotificationSettings() },
            onAllowExactTiming = { currentAccess.openExactAlarmSettings() },
            templates = state.checklistTemplates,
            onSelectContentMode = viewModel::selectContentMode,
            onSelectTemplate = viewModel::selectTemplate,
            onToggleTemplateItem = viewModel::toggleTemplateItem,
            onSelectAllTemplateItems = viewModel::selectAllTemplateItems,
            onClearTemplateItems = viewModel::clearTemplateItems,
            onNewChecklistItemChange = viewModel::updateNewChecklistItem,
            onAddChecklistItem = viewModel::addChecklistItem,
            onRenameChecklistItem = viewModel::renameChecklistItem,
            onRemoveChecklistItem = viewModel::removeChecklistItem,
            onAddFromTemplate = viewModel::addFromTemplate,
            onSetChecklistItemChecked = viewModel::setChecklistItemChecked,
            onRetryChecklist = viewModel::retryChecklist,
            onConfirmContentRemoval = viewModel::confirmContentRemoval,
            onDismissContentRemoval = viewModel::dismissContentRemoval,
        )
    } else {
        when (state.destination) {
            PlannerDestination.Week -> WeeklyPlannerScreen(
                state = state,
                listState = listState,
                snackbarHostState = snackbarHostState,
                onPreviousWeek = viewModel::showPreviousWeek,
                onNextWeek = viewModel::showNextWeek,
                onOpenWeekPicker = viewModel::openWeekPicker,
                onPickerPreviousMonth = viewModel::showPickerPreviousMonth,
                onPickerNextMonth = viewModel::showPickerNextMonth,
                onPickerSelectWeek = viewModel::selectPickerWeek,
                onPickerThisWeek = { viewModel.selectPickerShortcut(next = false) },
                onPickerNextWeek = { viewModel.selectPickerShortcut(next = true) },
                onConfirmWeekPicker = viewModel::confirmWeekPicker,
                onDismissWeekPicker = viewModel::dismissWeekPicker,
                onRetryLoading = viewModel::retryLoading,
                onOpenCategoryChooser = viewModel::openCategoryChooser,
                onChooseCategory = viewModel::chooseCategory,
                onDismissCategoryChooser = viewModel::dismissCategoryChooser,
                onAddTaskToCategory = viewModel::startNewTask,
                onToggleCategory = viewModel::toggleCategory,
                onRevealHandled = viewModel::acknowledgeReveal,
                onOpenTask = viewModel::startEditing,
                onSetCompleted = viewModel::setCompleted,
                onRequestDelete = viewModel::requestDelete,
                onDismissDelete = viewModel::dismissDelete,
                onConfirmDelete = viewModel::confirmDelete,
                onToggleCompletionBySwipe = viewModel::toggleCompletionBySwipe,
                onShowAllDue = viewModel::toggleDueTodayExpanded,
                onToggleOverdue = viewModel::toggleOverdueExpanded,
                onRetryDueOverview = viewModel::retryDueOverview,
                onSelectTab = viewModel::selectTab,
            )
            PlannerDestination.Inbox -> InboxScreen(
                state = state,
                listState = inboxListState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = viewModel::retryInbox,
                onOpenTask = viewModel::startEditing,
                onSetCompleted = viewModel::setCompleted,
                onSchedule = viewModel::openScheduleChooser,
                onToggleCompleted = viewModel::toggleInboxCompletedExpanded,
                onOpenCategoryChooser = viewModel::openCategoryChooser,
                onChooseCategory = viewModel::chooseCategory,
                onDismissCategoryChooser = viewModel::dismissCategoryChooser,
                onChooserPreviousWeek = viewModel::moveChooserToPreviousWeek,
                onChooserNextWeek = viewModel::moveChooserToNextWeek,
                onChooserSelectWeek = viewModel::selectChooserWeek,
                onConfirmMove = viewModel::confirmMove,
                onDismissChooser = viewModel::dismissWeekChooser,
                onChooseConflictDate = viewModel::chooseConflictDate,
                onPickConflictDate = viewModel::pickConflictDate,
                onDismissConflictDatePicker = viewModel::dismissConflictDatePicker,
                onUseSameWeekday = viewModel::useSameWeekdayForConflicts,
                onClearConflictDeadlines = viewModel::clearConflictDeadlines,
                onCancelConflict = viewModel::cancelConflict,
                onSelectTab = viewModel::selectTab,
            )
            PlannerDestination.Profile -> ProfileScreen(
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onSelectTab = viewModel::selectTab,
                onOpenLists = viewModel::openLists,
                onOpenHistory = viewModel::openHistory,
                onOpenReview = viewModel::openReview,
            )
            PlannerDestination.Review -> ReviewScreen(
                state = state,
                listState = reviewListState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = viewModel::retryReview,
                onToggleSelection = viewModel::toggleReviewSelection,
                onSelectAll = viewModel::selectAllReview,
                onClearSelection = viewModel::clearReviewSelection,
                onOpenMoveChooser = viewModel::openMoveChooser,
                onChooserPreviousWeek = viewModel::moveChooserToPreviousWeek,
                onChooserNextWeek = viewModel::moveChooserToNextWeek,
                onChooserSelectWeek = viewModel::selectChooserWeek,
                onConfirmMove = viewModel::confirmMove,
                onDismissChooser = viewModel::dismissWeekChooser,
                onChooseConflictDate = viewModel::chooseConflictDate,
                onPickConflictDate = viewModel::pickConflictDate,
                onDismissConflictDatePicker = viewModel::dismissConflictDatePicker,
                onUseSameWeekday = viewModel::useSameWeekdayForConflicts,
                onClearConflictDeadlines = viewModel::clearConflictDeadlines,
                onCancelConflict = viewModel::cancelConflict,
            )
            PlannerDestination.History -> HistoryScreen(
                state = state,
                listState = historyListState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = viewModel::retryHistory,
                onOpenTask = viewModel::startEditing,
            )
            PlannerDestination.Lists -> ListsDestination(
                viewModel = listsViewModel,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                overviewListState = listsOverviewListState,
                detailListState = listDetailListState,
                importListState = importListState,
                onExit = viewModel::navigateBack,
                onOpenTask = viewModel::openTaskInPlace,
            )
        }
    }
}
