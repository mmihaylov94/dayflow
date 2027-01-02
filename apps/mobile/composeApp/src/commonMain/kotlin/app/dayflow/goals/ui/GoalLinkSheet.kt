package app.dayflow.goals.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.goals.GoalId
import app.dayflow.planner.FailedBody
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PlannerText
import app.dayflow.planner.PriorityMarker
import app.dayflow.planner.SearchFilterSheet
import app.dayflow.planner.SearchResultsState
import app.dayflow.planner.SearchSectionHeader
import app.dayflow.planner.TaskSearchUiState
import app.dayflow.planner.TaskSearchViewModel
import app.dayflow.planner.rememberIs24HourFormat
import app.dayflow.planner.rememberWeekdayNames
import app.dayflow.planner.searchSections
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.task.categoryIcon
import app.dayflow.task.categoryName
import app.dayflow.task.categoryPaint
import app.dayflow.theme.CategoryGlyph
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

/** Test tags of the Goals link sheet (D-113). */
object GoalsTestTags {
    const val LINK_SHEET = "goals-link-sheet"
    const val LINK_SEARCH_FIELD = "goals-link-search-field"
    const val LINK_SEARCH_CLEAR = "goals-link-search-clear"
    const val LINK_SEARCH_FILTERS = "goals-link-search-filters"
    const val LINK_RESULTS = "goals-link-results"
    const val LINK_NOTICE = "goals-link-notice"
    const val LINK_NOTICE_RETRY = "goals-link-notice-retry"
    const val LINK_NOTICE_DISMISS = "goals-link-notice-dismiss"
}

/**
 * The link sheet's search callbacks, all forwarded to the root's second [TaskSearchViewModel] (key
 * "goal-link-search"), never to Search's own; see [of].
 */
data class GoalLinkSearchActions(
    val onTextChange: (String) -> Unit,
    val onClearText: () -> Unit,
    val onFieldFocused: () -> Unit,
    val onRetry: () -> Unit,
    val onToggleCategory: (CategoryId) -> Unit,
    val onTogglePriority: (TaskPriority) -> Unit,
    val onSelectStatus: (CompletionFilter) -> Unit,
    val onSelectScheduling: (SchedulingFilter) -> Unit,
    val onSetRangeStart: (LocalDate?) -> Unit,
    val onSetRangeEnd: (LocalDate?) -> Unit,
    val onToggleUndated: () -> Unit,
    val onClearFilters: () -> Unit,
    val onOpenFilters: () -> Unit,
    val onCloseFilters: () -> Unit,
) {
    companion object {
        /** Every action bound to [viewModel]. */
        fun of(viewModel: TaskSearchViewModel) = GoalLinkSearchActions(
            onTextChange = viewModel::updateText,
            onClearText = viewModel::clearText,
            onFieldFocused = viewModel::acknowledgeFieldFocus,
            onRetry = viewModel::retry,
            onToggleCategory = viewModel::toggleCategory,
            onTogglePriority = viewModel::togglePriority,
            onSelectStatus = viewModel::selectStatus,
            onSelectScheduling = viewModel::selectScheduling,
            onSetRangeStart = viewModel::setRangeStart,
            onSetRangeEnd = viewModel::setRangeEnd,
            onToggleUndated = viewModel::toggleUndated,
            onClearFilters = viewModel::clearFilters,
            onOpenFilters = viewModel::openFilterSheet,
            onCloseFilters = viewModel::closeFilterSheet,
        )
    }
}

/**
 * The "Link a task" sheet (V2 section 4, D-113): section 3's search with its own state. A full-height sheet with
 * "Link a task" and Done, the "Search tasks" field (focused with the keyboard when the sheet opens), its clear (×) and
 * the Filters button with its badge, the help line, then Search's hint, loading, failure, empty state (with Clear
 * filters) or the results in Search's sections and order, capped at 300. Each row shows the title and priority, the
 * live category name and icon ("Unknown category" when it is gone), the week or Backlog, "Completed", and "Linked to
 * {goal}" or "Linked to this goal". A tap calls [onLink] and the sheet stays open; a row linked to this goal is not
 * tappable. The filter sheet opens over it, and the move confirmation shows while [GoalPickerState.replaceConfirmation]
 * is set. A link outcome ([GoalPickerState.notice]) shows inside the sheet, above the results, without touching the
 * search, filters or scroll ([LinkNotice]). Done, Back or a scrim tap call [onDismiss]; the caller resets [search] then.
 * [isLinkedHere] says which results are on the goal already; for a goal form that is what its Save would store.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoalLinkSheet(
    picker: GoalPickerState,
    search: TaskSearchUiState,
    goalNames: Map<GoalId, String>,
    pending: Set<TaskId>,
    currentWeek: WeekStart,
    today: LocalDate,
    listState: LazyListState,
    actions: GoalLinkSearchActions,
    onLink: (Task) -> Unit,
    onConfirmReplace: () -> Unit,
    onDismissReplace: () -> Unit,
    onDismiss: () -> Unit,
    onRetryNotice: (Task?) -> Unit = {},
    onDismissNotice: () -> Unit = {},
    isLinkedHere: (Task) -> Boolean = { it.goalId == picker.goalId },
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag(GoalsTestTags.LINK_SHEET),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Text(
                    text = GoalsText.LINK_A_TASK,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(GoalsText.DONE) }
            }
            LinkSearchBar(
                text = search.text,
                activeFilters = search.filters.activeCount,
                requestsFocus = search.requestsFieldFocus,
                actions = actions,
            )
            Text(
                text = GoalsText.LINK_SHEET_HELP,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            picker.notice?.let { notice ->
                // The task as the live results show it now: Retry re-checks it, and is offered only while it is listed.
                val current = search.shownResults?.tasks?.firstOrNull { notice.concerns(it.id) }
                LinkNotice(
                    notice = notice,
                    retryAvailable = picker.noticeRetryable(current),
                    searchAgain = current == null && (notice as? GoalsMessage.WriteFailed)?.write is GoalWrite.Link,
                    onRetry = { onRetryNotice(current) },
                    onDismiss = onDismissNotice,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LinkResults(picker.goalId, isLinkedHere, search, goalNames, pending, currentWeek, today, listState, actions, onLink)
            }
        }
    }

    if (search.isFilterSheetOpen) {
        SearchFilterSheet(
            filters = search.filters,
            effectiveStatus = search.effectiveStatus,
            categories = search.categories,
            currentWeek = currentWeek,
            today = today,
            onToggleCategory = actions.onToggleCategory,
            onTogglePriority = actions.onTogglePriority,
            onSelectStatus = actions.onSelectStatus,
            onSelectScheduling = actions.onSelectScheduling,
            onSetRangeStart = actions.onSetRangeStart,
            onSetRangeEnd = actions.onSetRangeEnd,
            onToggleUndated = actions.onToggleUndated,
            onClearAll = actions.onClearFilters,
            onDismiss = actions.onCloseFilters,
        )
    }

    picker.replaceConfirmation?.let { task ->
        AlertDialog(
            onDismissRequest = onDismissReplace,
            title = { Text(GoalsText.replaceTitle(task.title, goalNames[picker.goalId])) },
            text = { Text(GoalsText.replaceText(task.goalId?.let(goalNames::get), onSave = picker.inForm)) },
            confirmButton = {
                TextButton(onClick = onConfirmReplace, modifier = Modifier.heightIn(min = 48.dp)) { Text(GoalsText.MOVE) }
            },
            dismissButton = {
                TextButton(onClick = onDismissReplace, modifier = Modifier.heightIn(min = 48.dp)) { Text(GoalsText.CANCEL) }
            },
        )
    }
}

/**
 * A link outcome inside the sheet (G2), in the editor's failure-banner pattern: the error container, announced politely
 * when it appears or changes. A failed write reads "Couldn't link “{title}”." with Retry only when Retry can act
 * ([retryAvailable], see [noticeRetryable]); a failed link whose task the search no longer lists adds "Search for it
 * again to retry." ([searchAgain]); a failed link to another goal than this sheet's reads "Couldn't link “{title}” to
 * {goal}." with Dismiss only (m-1); a vanished target reads "That task or goal no longer exists.". Dismiss closes it.
 * Both buttons are at least 48 dp high.
 */
@Composable
private fun LinkNotice(
    notice: GoalsMessage,
    retryAvailable: Boolean,
    searchAgain: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val canRetry = notice is GoalsMessage.WriteFailed && retryAvailable
    val text = listOfNotNull(GoalsText.messageText(notice), GoalsText.SEARCH_TO_RETRY.takeIf { searchAgain }).joinToString(" ")
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag(GoalsTestTags.LINK_NOTICE)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(modifier = Modifier.align(Alignment.End)) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(GoalsTestTags.LINK_NOTICE_DISMISS),
                ) { Text(GoalsText.DISMISS) }
                if (canRetry) {
                    TextButton(
                        onClick = onRetry,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(GoalsTestTags.LINK_NOTICE_RETRY),
                    ) { Text(GoalsText.RETRY) }
                }
            }
        }
    }
}

/** The light search field (placeholder "Search tasks", IME Search closes the keyboard), its clear and Filters. */
@Composable
private fun LinkSearchBar(text: String, activeFilters: Int, requestsFocus: Boolean, actions: GoalLinkSearchActions) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var fieldFocused by remember { mutableStateOf(false) }
    val currentRequestsFocus by rememberUpdatedState(requestsFocus)
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(requestsFocus) {
        if (!requestsFocus) return@LaunchedEffect
        // The sheet lays its content out while it animates in, so a request can fail (throw, or simply not take). Only
        // the field really gaining focus acknowledges the request ([acknowledgeFocus] from onFocusChanged below); until
        // then it is retried, and after the last attempt it stays pending, so a later tap on the field acknowledges it.
        repeat(FOCUS_ATTEMPTS) {
            if (fieldFocused) {
                if (currentRequestsFocus) acknowledgeFocus(keyboard, currentActions)
                return@LaunchedEffect
            }
            try {
                focusRequester.requestFocus()
            } catch (e: IllegalStateException) {
                // Not attached yet: tried again after the delay.
            }
            delay(FOCUS_RETRY_MS)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = actions.onTextChange,
            singleLine = true,
            placeholder = { Text(PlannerText.SEARCH_TASKS, modifier = Modifier.clearAndSetSemantics { }) },
            leadingIcon = { Icon(PlannerIcons.Search, contentDescription = null) },
            trailingIcon = if (text.isEmpty()) {
                null
            } else {
                {
                    IconButton(
                        onClick = actions.onClearText,
                        modifier = Modifier.size(48.dp).testTag(GoalsTestTags.LINK_SEARCH_CLEAR),
                    ) {
                        Icon(PlannerIcons.Close, contentDescription = PlannerText.CLEAR_SEARCH_TEXT)
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { state ->
                    fieldFocused = state.isFocused
                    if (state.isFocused && currentRequestsFocus) acknowledgeFocus(keyboard, currentActions)
                }
                .focusRequester(focusRequester)
                .testTag(GoalsTestTags.LINK_SEARCH_FIELD)
                .semantics { contentDescription = PlannerText.SEARCH_TASKS },
        )
        IconButton(
            onClick = actions.onOpenFilters,
            modifier = Modifier.size(48.dp).testTag(GoalsTestTags.LINK_SEARCH_FILTERS),
        ) {
            Box {
                Icon(PlannerIcons.FilterList, contentDescription = PlannerText.filtersLabel(activeFilters))
                if (activeFilters > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 8.dp, y = (-6).dp)
                            .sizeIn(minWidth = 16.dp, minHeight = 16.dp)
                            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                            .clearAndSetSemantics { },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = activeFilters.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** How often, and how many times, the sheet's field is asked to take focus when it opens (about 3 s in all). */
private const val FOCUS_RETRY_MS = 50L
private const val FOCUS_ATTEMPTS = 60

/** The field has focus: the keyboard shows and the one-shot focus request is handled. */
private fun acknowledgeFocus(keyboard: SoftwareKeyboardController?, actions: GoalLinkSearchActions) {
    keyboard?.show()
    actions.onFieldFocused()
}

/** Search's result states for the sheet, with link rows instead of task rows. */
@Composable
private fun LinkResults(
    goalId: GoalId,
    isLinkedHere: (Task) -> Boolean,
    search: TaskSearchUiState,
    goalNames: Map<GoalId, String>,
    pending: Set<TaskId>,
    currentWeek: WeekStart,
    today: LocalDate,
    listState: LazyListState,
    actions: GoalLinkSearchActions,
    onLink: (Task) -> Unit,
) {
    val ranges = LocalWeekRangeFormat.current
    val names = rememberWeekdayNames()
    val dates = LocalTaskDateFormat.current
    val is24Hour = rememberIs24HourFormat()
    val shown = search.shownResults
    when {
        search.results == SearchResultsState.Hint -> CenteredMessage(PlannerText.SEARCH_HINT)
        search.results == SearchResultsState.Failed -> FailedBody(PlannerText.SEARCH_FAILED, actions.onRetry)
        shown == null -> LoadingBody()
        shown.tasks.isEmpty() -> Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = PlannerText.SEARCH_EMPTY,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (search.filters.activeCount > 0) {
                TextButton(onClick = actions.onClearFilters, modifier = Modifier.heightIn(min = 48.dp).padding(top = 8.dp)) {
                    Text(PlannerText.CLEAR_FILTERS)
                }
            }
        }
        else -> {
            val sections = remember(shown.tasks) { searchSections(shown.tasks) }
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize().testTag(GoalsTestTags.LINK_RESULTS),
            ) {
                item(key = "count") {
                    Box(
                        Modifier
                            .size(1.dp)
                            .clearAndSetSemantics {
                                contentDescription = PlannerText.searchResultCount(shown.tasks.size)
                                liveRegion = LiveRegionMode.Polite
                            },
                    )
                }
                for (section in sections) {
                    item(key = "section-${section.week?.date ?: "backlog"}") {
                        SearchSectionHeader(section, currentWeek, ranges)
                    }
                    items(section.tasks, key = { "task-${it.id.value}" }) { task ->
                        val linkedHere = isLinkedHere(task)
                        LinkRow(
                            task = task,
                            where = task.weekStart?.let { ranges.format(it) } ?: PlannerText.INBOX,
                            day = goalRowDayParts(task, today, names, dates, is24Hour),
                            status = when {
                                linkedHere -> GoalsText.LINKED_TO_THIS_GOAL
                                task.goalId == null || task.goalId == goalId -> null
                                else -> goalNames[task.goalId]?.let(GoalsText::linkedTo) ?: GoalsText.LINKED_TO_ANOTHER_GOAL
                            },
                            linkedHere = linkedHere,
                            pending = task.id in pending,
                            categories = search.categories,
                            onLink = { onLink(task) },
                        )
                    }
                }
                if (shown.truncated) {
                    item(key = "truncated") {
                        Text(
                            text = PlannerText.SEARCH_TRUNCATED,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * One result row, a single button spoken as "Link {title}, {priority}, {category}, {week or Backlog}, {day}, Completed,
 * Linked to {goal}" (only the parts that apply; {day} is [goalRowDayParts], such as "Scheduled Monday" or "Planned
 * Monday 14 December, Past planned day"). A row linked to this goal drops "Link", reads "Linked to this goal" and is
 * disabled, as is a row whose write waits. The visible meta line shows the same parts, " · "-joined ([linkRowParts]).
 */
@Composable
private fun LinkRow(
    task: Task,
    where: String,
    day: List<GoalRowPart>,
    status: String?,
    linkedHere: Boolean,
    pending: Boolean,
    categories: List<Category>,
    onLink: () -> Unit,
) {
    val parts = linkRowParts(categories.categoryName(task.categoryId), where, day, task.isCompleted, status)
    val label = GoalsText.linkRowLabel(
        title = task.title,
        linkedHere = linkedHere,
        details = listOfNotNull(PlannerText.priorityLabel(task.priority)) + parts.map { it.spoken },
    )
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(enabled = !linkedHere && !pending, role = Role.Button, onClick = onLink)
                .semantics(mergeDescendants = true) { contentDescription = label }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            // Everything shown is in the row's label, so the parts are not read again.
            Column(Modifier.weight(1f).clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // The marker sits on the first title line, as on the planner rows, in the shared priority colour.
                Row(verticalAlignment = Alignment.Top) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else null,
                        ),
                        color = if (task.isCompleted) muted else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    PriorityMarker(task.priority)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // The category icon in its colour (AC3.4).
                    CategoryGlyph(
                        icon = categories.categoryIcon(task.categoryId),
                        paint = categories.categoryPaint(task.categoryId),
                        size = 16.dp,
                    )
                    GoalRowMeta(parts, MaterialTheme.typography.bodySmall, Modifier.padding(start = 4.dp))
                }
            }
            Icon(
                imageVector = if (linkedHere) PlannerIcons.Check else PlannerIcons.Add,
                contentDescription = null,
                tint = if (linkedHere) muted else MaterialTheme.colorScheme.primary,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(24.dp),
    )
}
