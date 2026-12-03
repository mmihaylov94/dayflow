package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.Category
import app.dayflow.task.TASK_NOTES_MAX_CODE_POINTS
import app.dayflow.task.TASK_TITLE_MAX_CODE_POINTS
import app.dayflow.task.TaskInputField
import app.dayflow.task.countCodePoints

/** Notes show a length counter only once they get close to the limit. */
private const val NOTES_COUNTER_THRESHOLD = 9_000

/** The full-screen task editor for creating and editing a task. Stateless. */
@Composable
fun TaskEditorScreen(
    editor: TaskEditorState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onTitleChange: (String) -> Unit,
    onCategorySelect: (Category) -> Unit,
    onNotesChange: (String) -> Unit,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSave: () -> Unit,
    onRequestClose: () -> Unit,
    onConfirmDiscard: () -> Unit,
    onDismissDiscard: () -> Unit,
) {
    backHandler(true, onRequestClose)
    val fields = editor.fields
    val editable = !editor.isSaving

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
            editor.failure?.let { FailureBanner(it, onRetry = onSave) }

            val titleError = editor.errorFor(TaskInputField.TITLE)
            OutlinedTextField(
                value = fields.title,
                onValueChange = onTitleChange,
                readOnly = !editable,
                label = { Text(PlannerText.TITLE) },
                isError = titleError != null,
                supportingText = {
                    Text(
                        titleError?.let(PlannerText::inputErrorMessage)
                            ?: "${countCodePoints(fields.title.trim())} / $TASK_TITLE_MAX_CODE_POINTS",
                    )
                },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            CategoryPicker(
                selected = fields.category,
                errorText = editor.errorFor(TaskInputField.CATEGORY)?.let(PlannerText::inputErrorMessage),
                enabled = editable,
                onSelect = onCategorySelect,
            )

            WeekPicker(editor, enabled = editable, onPreviousWeek = onPreviousWeek, onNextWeek = onNextWeek)

            val notesError = editor.errorFor(TaskInputField.NOTES)
            val notesCount = countCodePoints(fields.notes)
            OutlinedTextField(
                value = fields.notes,
                onValueChange = onNotesChange,
                readOnly = !editable,
                label = { Text(PlannerText.NOTES_OPTIONAL) },
                isError = notesError != null,
                supportingText = when {
                    notesError != null -> {
                        { Text(PlannerText.inputErrorMessage(notesError)) }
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
                modifier = Modifier.fillMaxWidth(),
            )
        }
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

@Composable
private fun FailureBanner(failure: SaveFailure, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                when (failure) {
                    SaveFailure.STORAGE_ERROR -> PlannerText.SAVE_FAILED
                    SaveFailure.TASK_MISSING -> PlannerText.SAVE_TASK_MISSING
                },
            )
            if (failure == SaveFailure.STORAGE_ERROR) {
                TextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) { Text(PlannerText.RETRY) }
            }
        }
    }
}

@Composable
private fun CategoryPicker(selected: Category?, errorText: String?, enabled: Boolean, onSelect: (Category) -> Unit) {
    Column {
        Text(PlannerText.CATEGORY, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            Category.entries.forEach { category ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(
                            selected = category == selected,
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { onSelect(category) },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = category == selected, onClick = null, enabled = enabled)
                    Text(category.displayName, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
        if (errorText != null) {
            Text(
                text = errorText,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.semantics { error(errorText) },
            )
        }
    }
}

@Composable
private fun WeekPicker(editor: TaskEditorState, enabled: Boolean, onPreviousWeek: () -> Unit, onNextWeek: () -> Unit) {
    val week = editor.fields.week
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(PlannerText.WEEK, style = MaterialTheme.typography.titleSmall)
        Text(
            text = formatWeekRange(week),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { contentDescription = describeWeekRange(week) },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onPreviousWeek,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { contentDescription = PlannerText.MOVE_EARLIER_LABEL },
            ) { Text(PlannerText.EARLIER) }
            OutlinedButton(
                onClick = onNextWeek,
                enabled = enabled,
                modifier = Modifier.weight(1f).semantics { contentDescription = PlannerText.MOVE_LATER_LABEL },
            ) { Text(PlannerText.LATER) }
        }
    }
}
