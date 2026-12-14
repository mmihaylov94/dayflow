package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.task.ChangeScope
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.Task
import app.dayflow.task.TaskPriority
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTextStyles
import app.dayflow.theme.LocalDayflowColors
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate

/**
 * The Weekly and Backlog headers' Search button (AC-CS18): the magnifier, spoken "Search tasks". On Weekly a drag that
 * starts on it is still a week swipe (the header's `periodSwipe` cancels the tap).
 */
@Composable
internal fun SearchButton(onClick: () -> Unit) {
    // 48 dp like the Show completed switch beside it (Material3's IconButton is 40 dp by default).
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(PlannerTestTags.SEARCH_BUTTON)) {
        Icon(PlannerIcons.Search, contentDescription = PlannerText.SEARCH_TASKS)
    }
}

/**
 * The shared Show completed toggle (AC-CS35, decisions/003): a 48 dp switch with the fixed name "Show completed tasks"
 * and its on or off state; the eye is open while completed tasks show and struck through while they are hidden.
 */
@Composable
internal fun ShowCompletedToggle(showCompleted: Boolean, onToggle: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .testTag(PlannerTestTags.SHOW_COMPLETED_TOGGLE)
            .toggleable(value = showCompleted, role = Role.Switch, onValueChange = { onToggle() })
            .semantics { contentDescription = PlannerText.SHOW_COMPLETED_TASKS },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (showCompleted) PlannerIcons.Visibility else PlannerIcons.VisibilityOff,
            contentDescription = null,
        )
    }
}

/** One section of Search's results: the Backlog ([week] null) or a week, with its tasks in the search order. */
internal data class SearchSection(val week: WeekStart?, val tasks: List<Task>)

/** Groups [tasks] (already in the search order: the Backlog first, then weeks newest first) into consecutive sections. */
internal fun searchSections(tasks: List<Task>): List<SearchSection> {
    val sections = mutableListOf<SearchSection>()
    for (task in tasks) {
        val last = sections.lastOrNull()
        if (last != null && last.week == task.weekStart) {
            sections[sections.lastIndex] = last.copy(tasks = last.tasks + task)
        } else {
            sections += SearchSection(task.weekStart, listOf(task))
        }
    }
    return sections
}

/**
 * Search (V2 section 3, AC-CS18 to AC-CS33): a plum top bar with Back, the focused "Search tasks" field (IME Search
 * closes the keyboard), its clear (×) and the Filters button with its active-group badge; then the hint, the loading
 * state (only after 300 ms), the failure with Try again, the empty state (with Clear filters when filters are active)
 * or the results in sections ("Backlog", then each week's range with "Current week" on the current one) and the
 * 300-match footer. Rows are the Backlog's compact rows with the category and the week or "Backlog" beneath the title;
 * they open details, complete with the checkbox, swipe to delete or complete, and long-press for Clone and Delete, and
 * Search draws the delete confirmation and the open-subtasks dialog itself. The result count is a polite live region.
 * Stateless apart from whether the filter sheet is open.
 */
@Composable
fun SearchScreen(
    search: TaskSearchUiState,
    planner: WeeklyPlannerUiState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onTextChange: (String) -> Unit,
    onClearText: () -> Unit,
    onFieldFocused: () -> Unit,
    onRetry: () -> Unit,
    onToggleFilterCategory: (CategoryId) -> Unit,
    onToggleFilterPriority: (TaskPriority) -> Unit,
    onSelectStatus: (CompletionFilter) -> Unit,
    onSelectScheduling: (SchedulingFilter) -> Unit,
    onSetRangeStart: (LocalDate?) -> Unit,
    onSetRangeEnd: (LocalDate?) -> Unit,
    onToggleUndated: () -> Unit,
    onClearFilters: () -> Unit,
    onOpenTask: (Task) -> Unit,
    onSetCompleted: (Task, Boolean) -> Unit,
    onToggleCompletionBySwipe: (Task) -> Unit,
    onCloneTask: (Task) -> Unit,
    onRequestDelete: (Task) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (ChangeScope) -> Unit,
    onChooseOpenSubtasks: (OpenSubtaskChoice) -> Unit,
    onCancelOpenSubtasks: () -> Unit,
    listState: LazyListState = rememberLazyListState(),
    onOpenFilters: () -> Unit = {},
    onCloseFilters: () -> Unit = {},
) {
    val weekdayNames = rememberWeekdayNames()
    val ranges = LocalWeekRangeFormat.current
    val rowActions = TaskRowActions(onClone = onCloneTask, onDelete = onRequestDelete)
    ListScreen(
        title = PlannerText.SEARCH_TASKS,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        header = {
            SearchBar(
                text = search.text,
                activeFilters = search.filters.activeCount,
                requestsFocus = search.requestsFieldFocus,
                onBack = onBack,
                onTextChange = onTextChange,
                onClearText = onClearText,
                onFocused = onFieldFocused,
                onOpenFilters = onOpenFilters,
            )
        },
    ) {
        // While a newer query is Loading the last results stay listed (repair round 1, M2), so the hoisted list state
        // keeps its place and the planner keeps seeing them.
        val shown = search.shownResults
        when {
            search.results == SearchResultsState.Hint -> SearchMessage(PlannerText.SEARCH_HINT)
            search.results == SearchResultsState.Failed -> FailedBody(PlannerText.SEARCH_FAILED, onRetry)
            shown == null -> LoadingBody()
            else -> if (shown.tasks.isEmpty()) {
                Column(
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
                        TextButton(onClick = onClearFilters, modifier = Modifier.heightIn(min = 48.dp).padding(top = 8.dp)) {
                            Text(PlannerText.CLEAR_FILTERS)
                        }
                    }
                }
            } else {
                val results = shown
                val sections = remember(results.tasks) { searchSections(results.tasks) }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize().testTag(PlannerTestTags.SEARCH_RESULTS),
                ) {
                    item(key = "count") {
                        // Spoken when the count changes (AC-CS25); visually hidden behind the first heading's count.
                        Box(
                            Modifier
                                .size(1.dp)
                                .clearAndSetSemantics {
                                    contentDescription = PlannerText.searchResultCount(results.tasks.size)
                                    liveRegion = LiveRegionMode.Polite
                                },
                        )
                    }
                    for (section in sections) {
                        item(key = "section-${section.week?.date ?: "backlog"}") {
                            SearchSectionHeader(section, planner.currentWeek, ranges)
                        }
                        items(section.tasks, key = { "task-${it.id.value}" }) { task ->
                            val isPending = planner.isTaskPending(task.id)
                            Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                                SwipeActionRow(
                                    enabled = !isPending,
                                    onSwipeLeft = { onRequestDelete(task) },
                                    onSwipeRight = { onToggleCompletionBySwipe(task) },
                                    swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    TaskRow(
                                        task = task,
                                        today = planner.today,
                                        isPending = isPending,
                                        dateStyle = RowDateStyle.DATE,
                                        weekdayNames = weekdayNames,
                                        onOpenTask = onOpenTask,
                                        onSetCompleted = onSetCompleted,
                                        showsBell = planner.showsReminderBell(task),
                                        showCategory = true,
                                        categories = search.categories,
                                        actions = rowActions,
                                        metaSuffix = task.weekStart?.let { ranges.format(it) } ?: PlannerText.INBOX,
                                    )
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                    }
                    if (results.truncated) {
                        item(key = "truncated") {
                            Text(
                                text = PlannerText.SEARCH_TRUNCATED,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth().padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (search.isFilterSheetOpen) {
        SearchFilterSheet(
            filters = search.filters,
            effectiveStatus = search.effectiveStatus,
            categories = search.categories,
            currentWeek = planner.currentWeek,
            today = planner.today,
            onToggleCategory = onToggleFilterCategory,
            onTogglePriority = onToggleFilterPriority,
            onSelectStatus = onSelectStatus,
            onSelectScheduling = onSelectScheduling,
            onSetRangeStart = onSetRangeStart,
            onSetRangeEnd = onSetRangeEnd,
            onToggleUndated = onToggleUndated,
            onClearAll = onClearFilters,
            onDismiss = onCloseFilters,
        )
    }

    planner.deleteConfirmation?.let { confirmation ->
        DeleteConfirmationDialog(
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDelete,
            isRecurring = confirmation.isRecurring,
        )
    }
    planner.subtaskChoice?.let { prompt ->
        OpenSubtasksDialog(
            open = prompt.open,
            total = prompt.total,
            onChoose = onChooseOpenSubtasks,
            onCancel = onCancelOpenSubtasks,
        )
    }
}

@Composable
private fun SearchMessage(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(24.dp),
    )
}

/**
 * A results section heading: "Backlog" or the week's range (with "Current week" beneath on the current week) and its
 * count. Also the Goals link sheet's headings (D-113).
 */
@Composable
internal fun SearchSectionHeader(section: SearchSection, currentWeek: WeekStart, ranges: WeekRangeFormat) {
    val title = section.week?.let { ranges.formatForDisplay(it) } ?: PlannerText.INBOX
    val spokenTitle = section.week?.let { ranges.format(it) } ?: PlannerText.INBOX
    val caption = if (section.week == currentWeek) PlannerText.CURRENT_WEEK else null
    Row(
        modifier = Modifier
            .widthIn(max = ListMaxContentWidth)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = listOfNotNull(spokenTitle, caption, PlannerText.searchResultCount(section.tasks.size))
                    .joinToString(", ")
            }
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = DayflowTextStyles.categoryName)
            if (caption != null) {
                Text(caption, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            text = section.tasks.size.toString(),
            style = DayflowTextStyles.count,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * Search's plum top bar: Back, the field (placeholder "Search tasks", focused once when Search opens, IME Search closes
 * the keyboard), the clear (×, "Clear search text", only with text) and Filters ("Filters" or "Filters, n active", with
 * the visual badge hidden from accessibility).
 */
@Composable
private fun SearchBar(
    text: String,
    activeFilters: Int,
    requestsFocus: Boolean,
    onBack: () -> Unit,
    onTextChange: (String) -> Unit,
    onClearText: () -> Unit,
    onFocused: () -> Unit,
    onOpenFilters: () -> Unit,
) {
    val colors = LocalDayflowColors.current
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(requestsFocus) {
        if (requestsFocus) {
            delay(1) // The field must be laid out before it can take focus.
            try {
                focusRequester.requestFocus()
            } catch (e: IllegalStateException) {
                // Not attached yet: the field is focused on the next opening instead.
            }
            keyboard?.show()
            onFocused()
        }
    }
    Surface(color = colors.header, contentColor = colors.onHeader) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(PlannerIcons.ArrowBack, contentDescription = PlannerText.BACK)
            }
            Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                @Suppress("DEPRECATION") // The String overload, as the planner editor uses (ChecklistEditorSection).
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleMedium.copy(color = colors.onHeader),
                    cursorBrush = SolidColor(colors.onHeader),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .focusRequester(focusRequester)
                        .testTag(PlannerTestTags.SEARCH_FIELD)
                        .semantics { contentDescription = PlannerText.SEARCH_TASKS },
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (text.isEmpty()) {
                                Text(
                                    text = PlannerText.SEARCH_TASKS,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.headerSecondary,
                                    modifier = Modifier.clearAndSetSemantics { },
                                )
                            }
                            inner()
                        }
                    },
                )
            }
            if (text.isNotEmpty()) {
                IconButton(onClick = onClearText, modifier = Modifier.size(48.dp).testTag(PlannerTestTags.SEARCH_CLEAR)) {
                    Icon(PlannerIcons.Close, contentDescription = PlannerText.CLEAR_SEARCH_TEXT)
                }
            }
            IconButton(onClick = onOpenFilters, modifier = Modifier.size(48.dp).testTag(PlannerTestTags.SEARCH_FILTERS)) {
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
}
