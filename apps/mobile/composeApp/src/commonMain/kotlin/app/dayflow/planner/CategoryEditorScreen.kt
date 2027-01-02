package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.countCodePoints
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.categorySwatch
import app.dayflow.theme.isDayflowDark
import kotlinx.coroutines.delay

/**
 * The full-screen Create category / Edit category editor (V2.1, D-187), built like the goal and task editors: the plum
 * [CompactTopBar] with Back and the title, for Edit category the light-red [TopBarDeleteAction] "Delete category" at its
 * top right ([onDelete], the usual delete flow, its dialogs shown over the editor), one scrolling column, and Cancel with
 * Create or Save ([EditorActions], "Saving…" while it writes) pinned at the bottom above the navigation bar or the
 * keyboard. The column, top to bottom: the live preview (the icon in its color beside the trimmed name, decorative
 * because the rows below say the same); the "Name" field (sentence capitalization; Done hides the keyboard, it does not
 * save) whose supporting text is the "n/40" counter or the error as a polite live region; and the "Icon" and "Color" rows
 * with the current value, which open [CategoryIconDialog] and [CategoryColorDialog] (D-220). A stored icon or color key the
 * app does not know reads "Shown as Label" or "Shown as Plum" and is kept until another is applied (AC3.10). While it saves or
 * a delete runs ([isDeleting]) every control is disabled. The top bar's Back and Cancel call [onRequestClose]; system Back
 * calls [onBack] (the ViewModel's ordered back). The Name field takes focus once, on Create only.
 */
@Composable
internal fun CategoryEditorScreen(
    editor: CategoryEditorState,
    isDeleting: Boolean,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    pickers: CategoryPickerActions,
    onSave: () -> Unit,
    onRequestClose: () -> Unit,
    onDelete: () -> Unit,
) {
    backHandler(true, onBack)
    val enabled = !editor.isSaving && !isDeleting
    Scaffold(
        modifier = Modifier.testTag(PlannerTestTags.CATEGORY_EDITOR),
        topBar = {
            CompactTopBar(
                title = if (editor.id == null) CategoryText.CREATE_CATEGORY else CategoryText.EDIT_CATEGORY,
                enabled = enabled,
                onBack = onRequestClose,
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                trailing = if (editor.id != null) {
                    { TopBarDeleteAction(CategoryText.DELETE_CATEGORY, enabled = enabled, onClick = onDelete) }
                } else {
                    null
                },
            )
        },
        bottomBar = {
            EditorActions(
                saveLabel = when {
                    editor.isSaving -> PlannerText.SAVING
                    editor.id == null -> PlannerText.CREATE
                    else -> PlannerText.SAVE
                },
                enabled = enabled,
                isCompact = false,
                onCancel = onRequestClose,
                onSave = onSave,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth()
                    .widthIn(max = ListMaxContentWidth)
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                CategoryPreview(editor)
                CategoryNameField(editor, enabled, onNameChange)
                Spacer(Modifier.height(12.dp))
                PickerRow(
                    label = CategoryText.ICON,
                    value = CategoryText.shownIconName(editor.icon),
                    tag = PlannerTestTags.CATEGORY_ICON_ROW,
                    enabled = enabled,
                    onOpen = pickers::openIconPicker,
                ) { CategoryGlyph(editor.shownIcon, editor.shownColor) }
                Spacer(Modifier.height(12.dp))
                PickerRow(
                    label = CategoryText.COLOR,
                    value = CategoryText.shownColorName(editor.color),
                    tag = PlannerTestTags.CATEGORY_COLOR_ROW,
                    enabled = enabled,
                    onOpen = pickers::openColorPicker,
                ) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .background(categorySwatch(editor.shownColor, isDayflowDark()), CircleShape)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    )
                }
            }
        }
    }
    when (val picker = editor.picker) {
        null -> Unit
        is CategoryPicker.Icons -> CategoryIconDialog(picker, editor.shownColor, pickers)
        is CategoryPicker.Colors -> CategoryColorDialog(picker, editor.shownIcon, pickers)
    }
}

/** "Discard changes?" over the changed editor: Discard closes it, Keep editing (or Back, or a tap outside) stays. */
@Composable
internal fun CategoryDiscardDialog(onDiscard: () -> Unit, onKeepEditing: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(PlannerText.DISCARD_TITLE) },
        text = { Text(PlannerText.DISCARD_TEXT) },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.DISCARD) }
        },
        dismissButton = {
            TextButton(onClick = onKeepEditing, modifier = Modifier.heightIn(min = 48.dp)) { Text(PlannerText.KEEP_EDITING) }
        },
    )
}

/**
 * The "Name" field: single line, sentence capitalization, IME Done hides the keyboard (Save is pinned below and the
 * rows follow, D-187). The supporting text is the "n/40" counter or the error, a polite live region. It takes focus
 * once on Create (kept across rotation, so it is not taken again).
 */
@Composable
private fun CategoryNameField(editor: CategoryEditorState, enabled: Boolean, onNameChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // An editor that returns after process death with an open dialog leaves the keyboard closed behind it.
    var focusTaken by rememberSaveable { mutableStateOf(editor.picker != null) }
    if (editor.id == null && !focusTaken) {
        LaunchedEffect(Unit) {
            delay(1)
            runCatching { focus.requestFocus() }
            focusTaken = true
        }
    }
    val error = editor.liveError()
    OutlinedTextField(
        value = editor.name,
        onValueChange = onNameChange,
        label = { Text(PlannerText.CATEGORY_NAME) },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = {
            Text(
                text = error?.let(::categoryNameErrorText)
                    ?: PlannerText.categoryNameCounter(countCodePoints(editor.name.trim()), CATEGORY_NAME_MAX_CODE_POINTS),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = Modifier.fillMaxWidth().testTag(PlannerTestTags.CATEGORY_NAME_FIELD).focusRequester(focus),
    )
}

/**
 * The live preview: the chosen icon in the shown color beside the trimmed name (or a placeholder). Decorative for
 * accessibility; tests read its [categoryIconKey] and [categoryColorKey].
 */
@Composable
private fun CategoryPreview(editor: CategoryEditorState) {
    val trimmed = editor.name.trim()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .heightIn(min = 56.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(PlannerTestTags.CATEGORY_EDITOR_PREVIEW)
            .clearAndSetSemantics {
                categoryIconKey = editor.shownIcon.key
                categoryColorKey = editor.shownColor.key
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryGlyph(editor.shownIcon, editor.shownColor)
        Text(
            text = trimmed.ifEmpty { CategoryText.PREVIEW_PLACEHOLDER },
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (trimmed.isEmpty()) FontWeight.Normal else FontWeight.Medium,
            color = if (trimmed.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/**
 * One choice of the editor: its [label], the chosen value as a picture and a name, and a chevron. TalkBack reads both texts. It
 * opens a dialog, so a text field behind it gives up the keyboard first.
 */
@Composable
private fun PickerRow(label: String, value: String, tag: String, enabled: Boolean, onOpen: () -> Unit, picture: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    val interactions = remember { MutableInteractionSource() }
    val hasFocus by interactions.collectIsFocusedAsState()
    val shape = RoundedCornerShape(12.dp)
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .testTag(tag)
            .clickable(interactions, LocalIndication.current, enabled, role = Role.Button) {
                if (!hasFocus) focusManager.clearFocus()
                onOpen()
            }
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            picture()
            Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
        }
        Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private class ReopenedEditor(val saved: String?)

private fun reopenedEditorSaver(viewModel: CategoriesViewModel) = Saver<ReopenedEditor, String>(
    save = { viewModel.savedEditor().orEmpty() },
    restore = { ReopenedEditor(it.ifEmpty { null }) },
)

/**
 * Ties the editor to the app, always composed: after process death the editor returns with everything typed and picked and with
 * its open dialog, and [onOpenCategories] shows the screen it belongs to.
 */
@Composable
internal fun CategoryEditorEffect(viewModel: CategoriesViewModel, onOpenCategories: () -> Unit) {
    val reopened = rememberSaveable(saver = reopenedEditorSaver(viewModel)) { ReopenedEditor(null) }
    val openCategories by rememberUpdatedState(onOpenCategories)
    LaunchedEffect(Unit) {
        if (reopened.saved != null && viewModel.restoreEditor(reopened.saved)) openCategories()
    }
}
