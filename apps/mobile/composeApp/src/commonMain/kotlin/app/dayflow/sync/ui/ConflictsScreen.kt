package app.dayflow.sync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.account.ui.AccountNote
import app.dayflow.account.ui.AccountProgressNote
import app.dayflow.planner.CompactTopBar
import app.dayflow.planner.DeleteConfirmationDialog
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.OpenSubtasksDialog
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.planner.rememberWeekdayNames
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictDetails
import kotlin.math.max
import kotlinx.datetime.LocalDate

private val CardShape: Shape = RoundedCornerShape(16.dp)
private val RowShape: Shape = RoundedCornerShape(12.dp)
private const val SHOWN_LINES = 4

/** The page to reopen, read once from the saved state: whether one was open, and its entry. No text of the entry. */
private class ReopenedPage(val isOpen: Boolean, val entryId: String?)

private fun reopenedPageSaver(viewModel: ConflictsViewModel) = Saver<ReopenedPage, List<String>>(
    save = { viewModel.uiState.let { state -> if (state.isOpen) arrayListOf(state.openEntryId.orEmpty()) else arrayListOf() } },
    restore = { saved -> ReopenedPage(saved.isNotEmpty(), saved.firstOrNull()?.ifEmpty { null }) },
)

@Composable
private fun rememberConflictsFormat(today: LocalDate): ConflictsFormat {
    val ranges = LocalWeekRangeFormat.current
    val dates = LocalTaskDateFormat.current
    val weekdays = rememberWeekdayNames()
    val is24Hour = rememberIs24HourFormat()
    return remember(ranges, dates, weekdays, is24Hour, today) { ConflictsFormat(ranges, dates, weekdays, is24Hour, today) }
}

/**
 * Ties the pages to the app, always composed: they belong to Profile, so leaving it closes them; after process death the
 * open page returns; the message after a choice shows as a snackbar; and a choice that needs an edit opens the task editor
 * through [onOpenEditor] with its hint.
 */
@Composable
fun ConflictsEffects(
    viewModel: ConflictsViewModel,
    isOnProfile: Boolean,
    today: LocalDate,
    snackbarHostState: SnackbarHostState,
    onOpenProfile: () -> Unit,
    onOpenEditor: (request: ConflictEditorRequest, hint: String) -> Unit,
) {
    val reopened = rememberSaveable(saver = reopenedPageSaver(viewModel)) { ReopenedPage(isOpen = false, entryId = null) }
    val openProfile by rememberUpdatedState(onOpenProfile)
    val openEditor by rememberUpdatedState(onOpenEditor)
    var isStarted by remember { mutableStateOf(false) }
    LaunchedEffect(isOnProfile) {
        // Profile survives a rotation, and then so do the pages. After process death a restored draft may have opened Profile.
        val saved = reopened.takeIf { !isStarted && it.isOpen && !viewModel.uiState.isOpen }
        isStarted = true
        if (!isOnProfile) viewModel.leave()
        if (saved != null) {
            openProfile()
            if (saved.entryId == null) viewModel.open() else viewModel.openEntry(saved.entryId)
        }
    }
    val message = viewModel.uiState.message
    LaunchedEffect(message?.id) {
        if (message == null) return@LaunchedEffect
        snackbarHostState.showSnackbar(message.text)
        viewModel.onMessageShown(message)
    }
    val format = rememberConflictsFormat(today)
    val request = viewModel.uiState.editorRequest
    LaunchedEffect(request?.id) {
        if (request == null) return@LaunchedEffect
        viewModel.onEditorOpened(request)
        openEditor(request, format.editorHint(request.outcome))
    }
}

/**
 * The list of conflicts and notices, or the page of the open entry, as designed in the prototype. Shows nothing unless
 * [ConflictsUiState.isOpen]. [onExportBackup] opens the Backup page; without it a change that is too large offers only Discard.
 */
@Composable
fun ConflictsPages(
    viewModel: ConflictsViewModel,
    today: LocalDate,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onExportBackup: (() -> Unit)? = null,
) {
    val state = viewModel.uiState
    if (!state.isOpen) return
    backHandler(true, viewModel::back)
    val format = rememberConflictsFormat(today)
    val listState = rememberLazyListState()
    // The choices after which the list has started at its top. Coming back without one keeps its place.
    val shownClosed = remember { mutableIntStateOf(state.closed) }
    val entry = state.openEntry
    if (entry != null) EntryPage(entry, format, state, viewModel, snackbarHostState, onExportBackup)
    else ListPage(state, listState, shownClosed, viewModel, snackbarHostState)
    state.question?.let { question ->
        val asked = state.entries?.firstOrNull { it.id == question.entryId } ?: return@let
        Question(question, asked, viewModel)
    }
}

@Composable
private fun Question(question: ConflictsQuestion, entry: ConflictDetails, viewModel: ConflictsViewModel) = when (question) {
    is ConflictsQuestion.Discard -> AlertDialog(
        onDismissRequest = viewModel::dismissQuestion,
        title = { Text(ConflictsText.DISCARD_TITLE) },
        text = { Text("${ConflictsText.discard(entry, question.also)} ${ConflictsText.CANNOT_UNDO}") },
        confirmButton = { Button(onClick = viewModel::confirm) { Text(ConflictsText.DISCARD) } },
        dismissButton = { TextButton(onClick = viewModel::dismissQuestion) { Text(ConflictsText.CANCEL) } },
    )
    is ConflictsQuestion.DeleteCopy -> DeleteConfirmationDialog(onConfirm = { viewModel.confirm() }, onDismiss = viewModel::dismissQuestion)
    is ConflictsQuestion.OpenSubtasks ->
        OpenSubtasksDialog(question.open, question.total, onChoose = viewModel::answerOpenSubtasks, onCancel = viewModel::dismissQuestion)
}

@Composable
private fun PageFrame(
    title: String,
    isWorking: Boolean,
    onBack: () -> Unit,
    snackbarHostState: SnackbarHostState,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    topBar = {
        CompactTopBar(
            title = title,
            enabled = !isWorking,
            onBack = onBack,
            insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        )
    },
    bottomBar = bottomBar,
    snackbarHost = { SnackbarHost(snackbarHostState) },
    content = content,
)

// The list

@Composable
private fun ListPage(
    state: ConflictsUiState,
    listState: LazyListState,
    shownClosed: MutableIntState,
    viewModel: ConflictsViewModel,
    snackbarHostState: SnackbarHostState,
) {
    val top = remember { FocusRequester() }
    // Also after a choice, so that a screen reader goes on at the top and not where a closed entry was.
    LaunchedEffect(state.entries != null, state.closed) {
        if (shownClosed.intValue != state.closed) {
            listState.scrollToItem(0)
            shownClosed.intValue = state.closed
        }
        withFrameNanos { }
        runCatching { top.requestFocus() }
    }
    PageFrame(ConflictsText.TITLE, state.isWorking, viewModel::back, snackbarHostState) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val width = Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()
            item(key = "top") {
                Column(width) {
                    when {
                        state.hasFailed -> {
                            AccountNote(ConflictsText.LOAD_FAILED, isError = true)
                            TextButton(onClick = viewModel::retry, modifier = Modifier.heightIn(min = 48.dp)) { Text(ConflictsText.TRY_AGAIN) }
                        }
                        state.entries == null -> AccountProgressNote(ConflictsText.LOADING)
                    }
                    if (state.entries != null) {
                        Text(
                            if (state.conflicts.isEmpty()) ConflictsText.NONE else ConflictsText.INTRO,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.focusRequester(top).focusable(),
                        )
                    }
                }
            }
            items(state.conflicts, key = { it.id }) { ConflictCard(it, enabled = !state.isWorking, width) { viewModel.openEntry(it.id) } }
            if (state.notices.isNotEmpty()) {
                item(key = "notices") {
                    Column(width.padding(top = 12.dp)) {
                        Text(
                            ConflictsText.NOTICES,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.semantics { heading() },
                        )
                        Muted(ConflictsText.NOTICES_BODY)
                    }
                }
                items(state.notices, key = { it.id }) { notice ->
                    val note = state.note?.takeIf { it.entryId == notice.id }
                    NoticeCard(notice, note, enabled = !state.isWorking, width) { viewModel.choose(notice, it) }
                }
            }
        }
    }
}

@Composable
private fun ConflictCard(details: ConflictDetails, enabled: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val name = ConflictsText.heading(details)
    val line = ConflictsText.line(details)
    PageCard(
        modifier.clearAndSetSemantics {
            role = Role.Button
            contentDescription = "$name, $line"
            if (enabled) onClick { onOpen(); true }
        },
        onClick = onOpen.takeIf { enabled },
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Muted(line)
            }
            Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeCard(details: ConflictDetails, note: ConflictsNote?, enabled: Boolean, modifier: Modifier, onChoose: (ConflictAction) -> Unit) {
    val text = ConflictsText.notice(details)
    PageCard(modifier) {
        // As wide as the card, so that the actions sit at its edge also below a text that is shorter than the card.
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 6.dp)) {
            if (note != null) FocusedNote(ConflictsText.alert(note.alert, details), note.id)
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = if (note != null) 10.dp else 0.dp))
            FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                details.actions.sortedBy { it == ConflictAction.DISMISS }.forEach { action ->
                    val label = ConflictsText.action(action, details)
                    val isDismiss = action == ConflictAction.DISMISS
                    TextButton(
                        onClick = { onChoose(action) },
                        enabled = enabled,
                        colors = if (isDismiss) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                        else ButtonDefaults.textButtonColors(),
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = ConflictsText.spokenNoticeAction(label, text) },
                    ) { Text(label, Modifier.clearAndSetSemantics {}) }
                }
            }
        }
    }
}

// One entry

@Composable
private fun EntryPage(
    details: ConflictDetails,
    format: ConflictsFormat,
    state: ConflictsUiState,
    viewModel: ConflictsViewModel,
    snackbarHostState: SnackbarHostState,
    onExportBackup: (() -> Unit)?,
) {
    val shown = remember(details, format) { format.entry(details) }
    val note = state.note?.takeIf { it.entryId == details.id }
    val scroll = rememberScrollState()
    val title = remember { FocusRequester() }
    LaunchedEffect(details.id) {
        withFrameNanos { }
        if (note == null) runCatching { title.requestFocus() }
    }
    LaunchedEffect(note?.id) { if (note != null) scroll.animateScrollTo(0) }
    PageFrame(
        ConflictsText.ENTRY_TITLE, state.isWorking, viewModel::back, snackbarHostState,
        bottomBar = {
            EntryActions {
                shown.actions.forEach { action -> ActionButton(action.label, action.isPrimary, !state.isWorking) { viewModel.choose(details, action.action) } }
                if (shown.offersExport && onExportBackup != null) ActionButton(ConflictsText.EXPORT_BACKUP, isPrimary = true, !state.isWorking, onExportBackup)
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .verticalScroll(scroll)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (note != null) FocusedNote(ConflictsText.alert(note.alert, details), note.id)
            if (state.isWorking) AccountProgressNote(ConflictsText.WORKING)
            Column {
                Text(
                    shown.heading,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.focusRequester(title).focusable().semantics { heading() },
                )
                if (shown.type.isNotEmpty()) Muted(shown.type)
            }
            Text(shown.why, style = MaterialTheme.typography.bodyLarge)
            if (shown.limit != null) AccountNote(shown.limit, isError = false)
            shown.sides.forEach { SideCard(it) }
            if (shown.rule != null) RuleCard(shown.rule, shown.ruleHelp)
        }
    }
}

@Composable
private fun SideCard(side: ShownSide) = Surface(
    shape = RowShape,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = Modifier.fillMaxWidth(),
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column {
            Text(
                side.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.semantics { heading() },
            )
            Muted(side.note)
        }
        side.details.forEach { Detail(it) }
    }
}

@Composable
private fun Detail(detail: ShownDetail) {
    var isWhole by rememberSaveable(detail.label, detail.value) { mutableStateOf(false) }
    var isCut by remember(detail.value) { mutableStateOf(false) }
    Column {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Muted(detail.label)
            Text(
                detail.value,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (isWhole) Int.MAX_VALUE else SHOWN_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!isWhole) isCut = it.hasVisualOverflow },
            )
        }
        if (isCut && !isWhole) {
            TextButton(onClick = { isWhole = true }, contentPadding = PaddingValues(0.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                Text(ConflictsText.SHOW_FULL_TEXT)
            }
        }
    }
}

@Composable
private fun RuleCard(rule: String, help: String?) = PageCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            ConflictsText.WHY_NOT,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.semantics { heading() },
        )
        Text(rule, style = MaterialTheme.typography.bodyLarge)
        if (help != null) Muted(help)
    }
}

/** The footer above the navigation bar: its buttons side by side while every label fits on its line, and stacked otherwise. */
@Composable
private fun EntryActions(content: @Composable () -> Unit) = Surface(color = MaterialTheme.colorScheme.surface) {
    Layout(
        content = content,
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .wrapContentWidth()
            .widthIn(max = ListMaxContentWidth)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) { buttons, constraints ->
        val gap = 10.dp.roundToPx()
        val width = constraints.maxWidth
        val count = max(1, buttons.size)
        val column = (width - gap * (count - 1)) / count
        val fits = buttons.all { it.maxIntrinsicWidth(Constraints.Infinity) <= column }
        val each = if (fits) column else width
        val height = if (fits) buttons.maxOfOrNull { it.minIntrinsicHeight(each) } ?: 0 else 0
        val placed = buttons.map { it.measure(Constraints(minWidth = each, maxWidth = each, minHeight = height)) }
        val total = if (fits) placed.maxOfOrNull { it.height } ?: 0 else placed.sumOf { it.height } + gap * (count - 1)
        layout(width, total) {
            var offset = 0
            placed.forEach {
                if (fits) it.placeRelative(offset, 0) else it.placeRelative(0, offset)
                offset += gap + if (fits) it.width else it.height
            }
        }
    }
}

@Composable
private fun ActionButton(label: String, isPrimary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = 48.dp)
    if (isPrimary) Button(onClick, modifier, enabled) { Text(label, textAlign = TextAlign.Center) }
    else OutlinedButton(onClick, modifier, enabled, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Text(label, textAlign = TextAlign.Center)
    }
}

// Shared pieces

/** Why a choice wasn't carried out: announced, and focused so that it is read before the values below it. */
@Composable
private fun FocusedNote(text: String, id: Long) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(id) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    // On the text itself: a focused parent would leave a screen reader at the top of the page.
    AccountNote(text, isError = true, modifier = Modifier.focusRequester(focus).focusable())
}

@Composable
private fun PageCard(modifier: Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val color = MaterialTheme.colorScheme.surfaceVariant
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    if (onClick == null) Surface(modifier, CardShape, color, border = border) { Column(content = content) }
    else Surface(onClick, modifier, shape = CardShape, color = color, border = border) { Column(content = content) }
}

@Composable
private fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
