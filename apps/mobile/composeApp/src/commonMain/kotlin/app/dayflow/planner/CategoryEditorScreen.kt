package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.CATEGORY_NAME_MAX_CODE_POINTS
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.countCodePoints
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.categoryTint
import app.dayflow.theme.isDayflowDark
import app.dayflow.theme.swatchCheckColor
import kotlinx.coroutines.delay

/** A swatch or icon cell: the 48 dp touch target both grids use. */
private val ChoiceCell = 48.dp

/** The gap between grid cells, both ways. */
private val ChoiceGap = 4.dp

/**
 * The columns of the color and icon grids for [contentWidth] (V2.1, D-187): as many 48 dp cells with 4 dp gaps as fit,
 * from 4 (a narrow window or large display size) to 8 (a tablet), so the two grids line up.
 */
internal fun categoryChoiceColumns(contentWidth: Dp): Int =
    ((contentWidth + ChoiceGap) / (ChoiceCell + ChoiceGap)).toInt().coerceIn(4, 8)

/**
 * The full-screen Create category / Edit category editor (V2.1, D-187), built like the goal and task editors: the plum
 * [CompactTopBar] with Back and the title, for Edit category the light-red [TopBarDeleteAction] "Delete category" at its
 * top right ([onDelete], the usual delete flow, its dialogs shown over the editor), one scrolling column, and Cancel with
 * Create or Save ([EditorActions], "Saving…" while it writes) pinned at the bottom above the navigation bar or the
 * keyboard. The column, top to bottom: the live preview (the icon in its color beside the trimmed name, decorative
 * because the choices are announced); the "Name" field (sentence capitalization; Done hides the keyboard, it does not
 * save) whose supporting text is the "n/40" counter or the error as a polite live region; "Color", the 32 named swatches;
 * and "Icon", the 96 icons under their group headings, drawn in the shown color. Both grids are single-select radio
 * groups ([categoryChoiceColumns] columns). A stored color key that is not in the vocabulary selects no swatch, shows
 * "None selected" and a help line, and previews as Plum (AC3.10); an unknown icon key selects no icon and previews as
 * Label. While it saves or a delete runs ([isDeleting]) every control is disabled. The top bar's Back and Cancel call
 * [onRequestClose]; system Back calls [onBack] (the ViewModel's ordered back). The Name field takes focus once, on
 * Create only.
 */
@Composable
internal fun CategoryEditorScreen(
    editor: CategoryEditorState,
    isDeleting: Boolean,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onNameChange: (String) -> Unit,
    onSelectIcon: (CategoryIcon) -> Unit,
    onSelectColor: (CategoryColor) -> Unit,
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
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentWidth()
                    .widthIn(max = ListMaxContentWidth)
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                val columns = categoryChoiceColumns(maxWidth)
                Column {
                    CategoryPreview(editor)
                    CategoryNameField(editor, enabled, onNameChange)
                    ColorChoices(editor, enabled, columns, onSelectColor)
                    IconChoices(editor, enabled, columns, onSelectIcon)
                }
            }
        }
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
 * choices follow, D-187). The supporting text is the "n/40" counter or the error, a polite live region. It takes focus
 * once on Create (kept across rotation, so it is not taken again).
 */
@Composable
private fun CategoryNameField(editor: CategoryEditorState, enabled: Boolean, onNameChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focusTaken by rememberSaveable { mutableStateOf(false) }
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

/** A choice heading ("Color", "Icon"), with an optional [detail] beside it that is not announced. */
@Composable
private fun ChoiceHeading(text: String, detail: String? = null) {
    Row(Modifier.padding(top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (detail != null) {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics {},
            )
        }
    }
}

/**
 * [items] in rows of [columns] weighted cells (at least 48 dp each) with 4 dp gaps both ways; the last row is padded
 * with spacers so every cell has the same width. Plain rows, not a lazy grid: the editor's one column scrolls.
 */
@Composable
private fun <T> ChoiceGrid(items: List<T>, columns: Int, modifier: Modifier = Modifier, cell: @Composable (T, Modifier) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ChoiceGap)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ChoiceGap)) {
                row.forEach { item -> cell(item, Modifier.weight(1f).heightIn(min = ChoiceCell)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * The 32 swatches, single select: each a 48 dp radio named by [CategoryText.colorName] (tagged
 * [PlannerTestTags.categoryColorSwatch]), a 32 dp dot in its tint, with a check and a 40 dp ring when selected. None is
 * selected while [CategoryEditorState.color] is null; the heading then reads "None selected" and a help line follows.
 */
@Composable
private fun ColorChoices(editor: CategoryEditorState, enabled: Boolean, columns: Int, onSelect: (CategoryColor) -> Unit) {
    val dark = isDayflowDark()
    ChoiceHeading(CategoryText.COLOR, editor.color?.let(CategoryText::colorName) ?: CategoryText.NO_COLOR_SELECTED)
    ChoiceGrid(CategoryColor.entries, columns, Modifier.selectableGroup()) { color, cellModifier ->
        val selected = editor.color == color
        Box(
            contentAlignment = Alignment.Center,
            modifier = cellModifier
                .clip(RoundedCornerShape(12.dp))
                .testTag(PlannerTestTags.categoryColorSwatch(color.key))
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(color) })
                .semantics { contentDescription = CategoryText.colorName(color) },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(32.dp).background(categoryTint(color, dark), CircleShape),
                ) {
                    if (selected) {
                        Icon(
                            imageVector = PlannerIcons.Check,
                            contentDescription = null,
                            tint = swatchCheckColor(dark),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
    if (editor.id != null && editor.color == null) {
        Text(
            text = CategoryText.UNKNOWN_COLOR_HELP,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * The 96 icons, single select, under their group headings ([CategoryText.groupName]: subtle, `labelMedium`, announced as
 * headings): each a 48 dp radio named by [CategoryText.iconName] (tagged [PlannerTestTags.categoryIconOption]) and drawn
 * in the shown color, with the neutral fill and a 2 dp ring when selected. One radio group across every heading.
 */
@Composable
private fun IconChoices(editor: CategoryEditorState, enabled: Boolean, columns: Int, onSelect: (CategoryIcon) -> Unit) {
    Spacer(Modifier.size(12.dp))
    ChoiceHeading(CategoryText.ICON)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        CategoryIcon.entries.groupBy { it.group }.forEach { (group, icons) ->
            Text(
                text = CategoryText.groupName(group),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
            )
            ChoiceGrid(icons, columns) { icon, cellModifier ->
                val selected = editor.icon == icon
                val shape = RoundedCornerShape(12.dp)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = cellModifier
                        .clip(shape)
                        .then(
                            if (selected) {
                                Modifier
                                    .background(MaterialTheme.colorScheme.surfaceVariant, shape)
                                    .border(2.dp, MaterialTheme.colorScheme.onSurface, shape)
                            } else {
                                Modifier
                            },
                        )
                        .testTag(PlannerTestTags.categoryIconOption(icon.key))
                        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(icon) })
                        .semantics { contentDescription = CategoryText.iconName(icon) },
                ) {
                    CategoryGlyph(icon, editor.shownColor)
                }
            }
        }
    }
}
