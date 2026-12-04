package app.dayflow

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dayflow.data.TaskOperations
import app.dayflow.planner.PlannerText
import app.dayflow.planner.TaskEditorScreen
import app.dayflow.planner.WeeklyPlannerScreen
import app.dayflow.planner.WeeklyPlannerViewModel
import kotlin.time.Clock
import kotlinx.datetime.TimeZone

/** Delivers system Back to shared code; each platform host supplies its own (Android: `BackHandler`). */
typealias PlatformBackHandler = @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit

/** Shared root composable. Platform hosts call this with the task store and a back handler; no platform APIs here. */
@Composable
fun App(tasks: TaskOperations, backHandler: PlatformBackHandler) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        val viewModel = viewModel { WeeklyPlannerViewModel(tasks, Clock.System, TimeZone::currentSystemDefault) }
        val state = viewModel.uiState
        // Hoisted so the scroll position and messages survive opening and closing the editor.
        val listState = rememberLazyListState()
        val snackbarHostState = remember { SnackbarHostState() }

        val message = state.message
        LaunchedEffect(message?.id) {
            if (message == null) return@LaunchedEffect
            val action = PlannerText.messageAction(message)
            val result = snackbarHostState.showSnackbar(
                message = PlannerText.messageText(message),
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

        val editor = state.editor
        if (editor != null) {
            TaskEditorScreen(
                editor = editor,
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
            )
        } else {
            WeeklyPlannerScreen(
                state = state,
                listState = listState,
                snackbarHostState = snackbarHostState,
                onPreviousWeek = viewModel::showPreviousWeek,
                onNextWeek = viewModel::showNextWeek,
                onCurrentWeek = viewModel::showCurrentWeek,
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
            )
        }
    }
}
