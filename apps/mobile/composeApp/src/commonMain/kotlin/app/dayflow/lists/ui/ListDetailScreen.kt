package app.dayflow.lists.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListKind
import app.dayflow.planner.CategoryChooserSheet
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PlannerText
import app.dayflow.planner.SwipeActionRow
import app.dayflow.planner.WeekChooserSheet
import app.dayflow.task.Category
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.theme.DayflowTextStyles

/**
 * A list's detail without an active trip, titled with the list's name. "Add from tasks" at the top, then the items
 * ([listDetailRows]); the quick-add field is pinned at the bottom above the keyboard. A List has square checkboxes, a
 * collapsed "Done (N)" section, swipes (right to left asks to delete, left to right checks or unchecks) and each
 * row's menu offers "Schedule as task" (unlinked items) or "Open task", Edit, Move up, Move down and Delete. A Shopping
 * list or Checklist has no check-off or scheduling and pins its start button under the quick-add (hidden while the
 * keyboard is open). Tapping a row edits
 * its title. Reordering uses Move up/down only (menu and accessibility actions); there is no drag. Stateless.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListDetailScreen(
    state: ListsUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleChecked: (ListItem) -> Unit,
    onToggleDone: () -> Unit,
    onEdit: (ListItem) -> Unit,
    onDelete: (ListItem) -> Unit,
    onMove: (ListItem, Int) -> Unit,
    onSchedule: (ListItem) -> Unit,
    onOpenTask: (TaskId) -> Unit,
    onAddFromTasks: () -> Unit,
    onQuickAddChange: (String) -> Unit,
    onQuickAdd: () -> Unit,
    onStartTrip: () -> Unit,
    onChooseCategory: (Category) -> Unit,
    onSchedulePreviousWeek: () -> Unit,
    onScheduleNextWeek: () -> Unit,
    onScheduleSelectWeek: (WeekStart) -> Unit,
    onConfirmSchedule: () -> Unit,
    onDismissSchedule: () -> Unit,
) {
    val detail = state.loadedDetail
    ListScreen(
        title = detail?.list?.name ?: openListName(state),
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = {
            if (detail != null) {
                PinnedBottom {
                    EntryField(
                        entry = state.quickAdd,
                        label = ListsText.ADD_ITEM,
                        onValueChange = onQuickAddChange,
                        onSubmit = onQuickAdd,
                    )
                    val kind = detail.list.kind
                    // With the keyboard open only the field shows, so the list keeps its room (landscape, large text).
                    if (kind.supportsTrips && !WindowInsets.isImeVisible) {
                        Button(
                            onClick = onStartTrip,
                            enabled = !state.isPending(detail.list.id),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
                        ) { Text(ListsText.startTrip(kind), textAlign = TextAlign.Center) }
                    }
                }
            }
        },
    ) {
        when (state.detail) {
            ListDetailState.Loading -> LoadingBody()
            ListDetailState.Failed -> FailedBody(ListsText.LIST_LOAD_FAILED, onRetry)
            ListDetailState.Missing -> MessageBody(ListsText.LIST_MISSING)
            is ListDetailState.Loaded -> if (detail == null) {
                LoadingBody()
            } else {
                val kind = detail.list.kind
                val rows = listDetailRows(detail.items, kind, state.isDoneExpanded)
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "add-from-tasks") {
                        Row(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth().padding(horizontal = 8.dp)) {
                            TextButton(onClick = onAddFromTasks, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(ListsText.ADD_FROM_TASKS)
                            }
                        }
                    }
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                            when (row) {
                                ListItemRow.Empty -> Text(
                                    text = ListsText.ITEMS_EMPTY,
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                )
                                is ListItemRow.DoneHeader -> SectionToggle(
                                    text = ListsText.doneHeader(row.count),
                                    label = ListsText.doneHeaderLabel(row.count),
                                    isExpanded = row.isExpanded,
                                    onToggle = onToggleDone,
                                )
                                is ListItemRow.Item -> ItemRow(
                                    row = row,
                                    kind = kind,
                                    isPending = state.isPending(row.item.id),
                                    onToggleChecked = onToggleChecked,
                                    onEdit = onEdit,
                                    onDelete = onDelete,
                                    onMove = onMove,
                                    onSchedule = onSchedule,
                                    onOpenTask = onOpenTask,
                                )
                            }
                            if (index < rows.lastIndex) RowDivider()
                        }
                    }
                }
            }
        }
    }

    when (val flow = state.schedule) {
        is ScheduleFlow.ChooseCategory ->
            CategoryChooserSheet(onChoose = onChooseCategory, onDismiss = onDismissSchedule)
        is ScheduleFlow.ChooseWeek -> WeekChooserSheet(
            week = flow.week,
            isBusy = flow.isBusy,
            title = ListsText.SCHEDULE_IN_WEEK,
            confirmText = if (flow.isBusy) ListsText.SCHEDULING else PlannerText.SCHEDULE,
            currentWeek = flow.currentWeek,
            onPreviousWeek = onSchedulePreviousWeek,
            onNextWeek = onScheduleNextWeek,
            onSelectWeek = onScheduleSelectWeek,
            onConfirm = onConfirmSchedule,
            onDismiss = onDismissSchedule,
        )
        null -> Unit
    }
}

/** The open list's name from the overview while its detail loads; empty when unknown. */
internal fun openListName(state: ListsUiState): String {
    val id = state.openListId ?: return ""
    return (state.lists as? ListsOverviewState.Loaded)?.lists?.firstOrNull { it.list.id == id }?.list?.name.orEmpty()
}

/**
 * One reusable item. In a List it swipes (right to left asks to delete, left to right checks or unchecks; the menu is
 * the tap path for both) and has its checkbox; elsewhere it has neither.
 */
@Composable
private fun ItemRow(
    row: ListItemRow.Item,
    kind: ListKind,
    isPending: Boolean,
    onToggleChecked: (ListItem) -> Unit,
    onEdit: (ListItem) -> Unit,
    onDelete: (ListItem) -> Unit,
    onMove: (ListItem, Int) -> Unit,
    onSchedule: (ListItem) -> Unit,
    onOpenTask: (TaskId) -> Unit,
) {
    val item = row.item
    if (kind.supportsCheckOff) {
        SwipeActionRow(
            enabled = !isPending,
            onSwipeLeft = { onDelete(item) },
            onSwipeRight = { onToggleChecked(item) },
            swipeRightIcon = if (item.isChecked) PlannerIcons.Reopen else PlannerIcons.Check,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ItemRowContent(row, kind, isPending, onToggleChecked, onEdit, onDelete, onMove, onSchedule, onOpenTask)
        }
    } else {
        ItemRowContent(row, kind, isPending, onToggleChecked, onEdit, onDelete, onMove, onSchedule, onOpenTask)
    }
}

/**
 * An item row, at least 52 dp high: in a List the square checkbox (named "Check off “{title}”"), then the wrapping
 * title (struck through in secondary text when checked) and, for a linked item, "Scheduled · {range}"; the body edits
 * the title and carries Move up/down as accessibility actions; the trailing menu holds every action.
 */
@Composable
private fun ItemRowContent(
    row: ListItemRow.Item,
    kind: ListKind,
    isPending: Boolean,
    onToggleChecked: (ListItem) -> Unit,
    onEdit: (ListItem) -> Unit,
    onDelete: (ListItem) -> Unit,
    onMove: (ListItem, Int) -> Unit,
    onSchedule: (ListItem) -> Unit,
    onOpenTask: (TaskId) -> Unit,
) {
    val item = row.item
    val checkable = kind.supportsCheckOff
    val checked = checkable && item.isChecked
    val link = item.link
    val moveActions = buildList<Pair<String, () -> Unit>> {
        row.moveUpIndex?.let { index -> add(ListsText.MOVE_UP to { onMove(item, index) }) }
        row.moveDownIndex?.let { index -> add(ListsText.MOVE_DOWN to { onMove(item, index) }) }
    }
    val menu = buildList<Pair<String, () -> Unit>> {
        if (checkable) {
            if (link == null) {
                add(ListsText.SCHEDULE_AS_TASK to { onSchedule(item) })
            } else {
                add(ListsText.OPEN_TASK to { onOpenTask(link.taskId) })
            }
        }
        add(ListsText.EDIT to { onEdit(item) })
        addAll(moveActions)
        add(PlannerText.DELETE to { onDelete(item) })
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = if (checkable) 4.dp else 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (checkable) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onToggleChecked(item) },
                enabled = !isPending,
                colors = CheckboxDefaults.colors(
                    checkedColor = MaterialTheme.colorScheme.primary,
                    uncheckedColor = MaterialTheme.colorScheme.outline,
                    checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .padding(top = 2.dp)
                    .semantics { contentDescription = ListsText.checkLabel(item.title, checked) },
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 52.dp)
                .clickable(enabled = !isPending, onClickLabel = PlannerText.EDIT_LABEL) { onEdit(item) }
                .semantics {
                    customActions = moveActions.map { (text, action) ->
                        CustomAccessibilityAction(text) {
                            action()
                            true
                        }
                    }
                }
                .padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 14.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (checked) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                textDecoration = if (checked) TextDecoration.LineThrough else null,
            )
            if (link != null) {
                Text(
                    text = ListsText.scheduledLabel(link),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.padding(top = 2.dp, end = 4.dp)) {
            RowMenu(label = ListsText.itemActionsLabel(item.title), enabled = !isPending, entries = menu)
        }
    }
}

/**
 * A collapsible section toggle ("Done (N)"), laid out and spoken like the Inbox's "Completed (N)": the disclosure
 * chevron and the text, one heading with the count in words, the expansion state and the tap action.
 */
@Composable
internal fun SectionToggle(text: String, label: String, isExpanded: Boolean, onToggle: () -> Unit) {
    val stateText = PlannerText.expansionState(isExpanded)
    val action = PlannerText.expansionAction(isExpanded)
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
            imageVector = if (isExpanded) PlannerIcons.ExpandMore else PlannerIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = text, style = DayflowTextStyles.categoryName, modifier = Modifier.weight(1f).padding(start = 8.dp))
    }
}

/** A plain section heading with its count, spoken as one heading ("Bought (N)"). */
@Composable
internal fun SectionHeading(text: String, label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = label
            }
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = text, style = DayflowTextStyles.categoryName, modifier = Modifier.weight(1f))
    }
}

/** A centred line in the panel (a missing list). */
@Composable
internal fun MessageBody(text: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * The pinned bottom region within the content width, above the navigation bar or the open keyboard (whichever is
 * taller), like the editor's action row; [content] stacks vertically.
 */
@Composable
internal fun PinnedBottom(content: @Composable () -> Unit) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = ListMaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) { content() }
    }
}

/**
 * A pinned single-line entry (the quick-add or "Add extra") with a trailing 48 dp plus. The keyboard's Done also adds
 * and the field keeps focus for the next entry. A rejection or failure shows under the field; the plus is off while an
 * add waits for storage.
 */
@Composable
internal fun EntryField(entry: TextEntry, label: String, onValueChange: (String) -> Unit, onSubmit: () -> Unit) {
    val message = when (val problem = entry.problem) {
        is EntryProblem.Rejected -> ListsText.titleError(problem.error)
        EntryProblem.Failed -> ListsText.SAVE_FAILED
        null -> null
    }
    OutlinedTextField(
        value = entry.text,
        onValueChange = onValueChange,
        label = { Text(label) },
        isError = message != null,
        supportingText = message?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        trailingIcon = {
            IconButton(onClick = onSubmit, enabled = !entry.isSaving) {
                Icon(PlannerIcons.Add, contentDescription = label)
            }
        },
        shape = ListFieldShape,
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                hintText = label
                if (message != null) error(message)
            },
    )
}
