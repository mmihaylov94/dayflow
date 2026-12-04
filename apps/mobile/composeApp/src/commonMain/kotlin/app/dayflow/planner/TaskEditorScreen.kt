package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.Category
import app.dayflow.task.TASK_NOTES_MAX_CODE_POINTS
import app.dayflow.task.TASK_TITLE_MAX_CODE_POINTS
import app.dayflow.task.TaskInputField
import app.dayflow.task.WeekStart
import app.dayflow.task.countCodePoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

/** Notes show a length counter only once they get close to the limit. */
private const val NOTES_COUNTER_THRESHOLD = 9_000

/** Where a focus request lands: the field's focus target and the area (field plus supporting text) to show. */
private class FieldTarget(val focus: FocusRequester, val view: BringIntoViewRequester)

/**
 * The full-screen task editor for creating and editing a task. Fields in order: title, category dropdown, notes,
 * assigned week, then the delete button when editing a stored task. Save and Cancel sit in the top bar, which stays
 * above the keyboard (A-11). Stateless.
 */
@Composable
fun TaskEditorScreen(
    editor: TaskEditorState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onTitleChange: (String) -> Unit,
    onCategorySelect: (Category) -> Unit,
    onNotesChange: (String) -> Unit,
    onShowWeekControls: () -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSave: () -> Unit,
    onFocusRequestHandled: (Long) -> Unit,
    onRequestClose: () -> Unit,
    onConfirmDiscard: () -> Unit,
    onDismissDiscard: () -> Unit,
    onRequestDelete: () -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onRetryDelete: () -> Unit,
) {
    backHandler(true, onRequestClose)
    val fields = editor.fields
    val editable = !(editor.isSaving || editor.isDeleting)

    val title = remember { FieldTarget(FocusRequester(), BringIntoViewRequester()) }
    val category = remember { FieldTarget(FocusRequester(), BringIntoViewRequester()) }
    val notes = remember { FieldTarget(FocusRequester(), BringIntoViewRequester()) }
    val focusRequest = editor.focusRequest
    LaunchedEffect(focusRequest) {
        if (focusRequest == null) return@LaunchedEffect
        val target = when (focusRequest.field) {
            TaskInputField.TITLE -> title
            TaskInputField.CATEGORY -> category
            TaskInputField.NOTES -> notes
        }
        // Focusing the read-only category field does not open its menu.
        target.focus.requestFocus()
        withFrameNanos { } // Let focus and keyboard padding settle before scrolling.
        try {
            target.view.bringIntoView()
        } catch (e: CancellationException) {
            // Leaving the editor cancels this effect; keep the request so it runs when the editor shows again.
            ensureActive()
            // Otherwise only the scroll was cancelled, by the user scrolling or another field asking to be shown. The
            // request is still done, so a later recomposition does not take focus back.
        }
        // Acknowledged only once the scroll has ended: clearing the request restarts this effect, which would cancel it.
        onFocusRequestHandled(focusRequest.id)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    TextButton(onClick = onRequestClose, enabled = editable) { Text(PlannerText.CANCEL) }
                },
                title = {
                    Text(if (editor.target == EditorTarget.New) PlannerText.NEW_TASK else PlannerText.EDIT_TASK)
                },
                actions = {
                    Button(onClick = onSave, enabled = editable, modifier = Modifier.padding(end = 8.dp)) {
                        Text(if (editor.isSaving) PlannerText.SAVING else PlannerText.SAVE)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            editor.failure?.let { failure ->
                when (failure) {
                    SaveFailure.STORAGE_ERROR -> FailureBanner(PlannerText.SAVE_FAILED, onRetry = onSave)
                    SaveFailure.TASK_MISSING -> FailureBanner(PlannerText.SAVE_TASK_MISSING, onRetry = null)
                }
            }
            if (editor.deleteFailed) FailureBanner(PlannerText.DELETE_FAILED, onRetry = onRetryDelete)

            val titleError = editor.errorFor(TaskInputField.TITLE)?.let(PlannerText::inputErrorMessage)
            OutlinedTextField(
                value = fields.title,
                onValueChange = onTitleChange,
                readOnly = !editable,
                label = { Text(PlannerText.TITLE) },
                isError = titleError != null,
                supportingText = {
                    Text(titleError ?: "${countCodePoints(fields.title.trim())} / $TASK_TITLE_MAX_CODE_POINTS")
                },
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(title.focus)
                    .bringIntoViewRequester(title.view)
                    .semantics { if (titleError != null) error(titleError) },
            )

            CategoryDropdown(
                selected = fields.category,
                errorText = editor.errorFor(TaskInputField.CATEGORY)?.let(PlannerText::inputErrorMessage),
                enabled = editable,
                target = category,
                onSelect = onCategorySelect,
            )

            val notesError = editor.errorFor(TaskInputField.NOTES)?.let(PlannerText::inputErrorMessage)
            val notesCount = countCodePoints(fields.notes)
            OutlinedTextField(
                value = fields.notes,
                onValueChange = onNotesChange,
                readOnly = !editable,
                label = { Text(PlannerText.NOTES_OPTIONAL) },
                isError = notesError != null,
                supportingText = when {
                    notesError != null -> {
                        { Text(notesError) }
                    }
                    notesCount > NOTES_COUNTER_THRESHOLD -> {
                        {
                            Text(
                                "${PlannerText.groupThousands(notesCount)} / " +
                                    PlannerText.groupThousands(TASK_NOTES_MAX_CODE_POINTS),
                            )
                        }
                    }
                    else -> null
                },
                minLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(notes.focus)
                    .bringIntoViewRequester(notes.view)
                    .semantics { if (notesError != null) error(notesError) },
            )

            WeekField(
                week = fields.week,
                controlsOpen = editor.isWeekControlsOpen,
                enabled = editable,
                onChange = onShowWeekControls,
                onPreviousWeek = onPreviousWeek,
                onNextWeek = onNextWeek,
            )

            if (editor.canDelete) {
                // No tint of its own: the button's content colour is the error colour and dims while disabled.
                IconButton(
                    onClick = onRequestDelete,
                    enabled = editable,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(PlannerIcons.Delete, contentDescription = PlannerText.DELETE_TASK_LABEL)
                }
            }
        }
    }

    if (editor.isConfirmingDelete) {
        DeleteConfirmationDialog(onConfirm = onConfirmDelete, onDismiss = onDismissDelete)
    }

    if (editor.isConfirmingDiscard) {
        AlertDialog(
            onDismissRequest = onDismissDiscard,
            title = { Text(PlannerText.DISCARD_TITLE) },
            text = { Text(PlannerText.DISCARD_TEXT) },
            confirmButton = { TextButton(onClick = onConfirmDiscard) { Text(PlannerText.DISCARD) } },
            dismissButton = { TextButton(onClick = onDismissDiscard) { Text(PlannerText.KEEP_EDITING) } },
        )
    }
}

/** A save or delete failure, announced politely; Retry shows only when [onRetry] is given. */
@Composable
private fun FailureBanner(text: String, onRetry: (() -> Unit)?) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(text)
            if (onRetry != null) {
                TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) { Text(PlannerText.RETRY) }
            }
        }
    }
}

/**
 * A read-only exposed dropdown labelled "Category" that shows the current value; its menu lists all six categories in
 * catalog order and marks the current one. An unpredicted repository rejection of the category shows as the field's
 * error.
 */
@Composable
private fun CategoryDropdown(
    selected: Category,
    errorText: String?,
    enabled: Boolean,
    target: FieldTarget,
    onSelect: (Category) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val menuShown = expanded && enabled
    ExposedDropdownMenuBox(expanded = menuShown, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(
            value = selected.displayName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(PlannerText.CATEGORY) },
            leadingIcon = { Icon(PlannerIcons.forCategory(selected), contentDescription = null) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuShown) },
            isError = errorText != null,
            supportingText = errorText?.let { { Text(it) } },
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled)
                .fillMaxWidth()
                .focusRequester(target.focus)
                .bringIntoViewRequester(target.view)
                .semantics { if (errorText != null) error(errorText) },
        )
        ExposedDropdownMenu(expanded = menuShown, onDismissRequest = { expanded = false }) {
            Category.entries.forEach { category ->
                // The current category is marked in bold primary text and spoken as selected.
                val isCurrent = category == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            text = category.displayName,
                            color = if (isCurrent) MaterialTheme.colorScheme.primary else Color.Unspecified,
                            fontWeight = if (isCurrent) FontWeight.Bold else null,
                        )
                    },
                    leadingIcon = { Icon(PlannerIcons.forCategory(category), contentDescription = null) },
                    onClick = {
                        onSelect(category)
                        expanded = false
                    },
                    modifier = Modifier.semantics { this.selected = isCurrent },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/**
 * The assigned week, compact: the "Week" label, the range and a "Change" button that wraps onto its own line when the
 * range needs the width. Change shows inline previous/next week buttons, one week per tap (U-03).
 */
@Composable
private fun WeekField(
    week: WeekStart,
    controlsOpen: Boolean,
    enabled: Boolean,
    onChange: () -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
) {
    val range = formatWeekRangeForDisplay(week)
    val rangeModifier = Modifier.semantics { contentDescription = describeWeekRange(week) }
    Column {
        Text(PlannerText.WEEK, style = MaterialTheme.typography.titleSmall)
        if (controlsOpen) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPreviousWeek, enabled = enabled) {
                    Icon(PlannerIcons.ChevronLeft, contentDescription = PlannerText.MOVE_EARLIER_LABEL)
                }
                Text(
                    text = range,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = rangeModifier.weight(1f),
                )
                IconButton(onClick = onNextWeek, enabled = enabled) {
                    Icon(PlannerIcons.ChevronRight, contentDescription = PlannerText.MOVE_LATER_LABEL)
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = range, style = MaterialTheme.typography.bodyLarge, modifier = rangeModifier)
                TextButton(
                    onClick = onChange,
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = PlannerText.CHANGE_WEEK_LABEL },
                ) { Text(PlannerText.CHANGE) }
            }
        }
    }
}
