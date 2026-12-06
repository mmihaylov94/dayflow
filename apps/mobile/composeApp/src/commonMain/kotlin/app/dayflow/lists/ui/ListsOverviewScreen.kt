package app.dayflow.lists.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.lists.ListId
import app.dayflow.lists.ListSummary
import app.dayflow.planner.FailedBody
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.LoadingBody
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PlannerText
import app.dayflow.task.TaskId

/** Bottom list padding, so the floating New list button never covers the last row. */
private val OverviewBottomPadding = 96.dp

/**
 * Lists, drawn for the planner's Lists destination from [viewModel]'s state: the overview, a list's detail (or its
 * trip) and "Add from tasks". Back inside Lists goes from the import to the detail and from the detail to the overview;
 * Back on the overview calls [onExit] (the planner's return to the week). [onOpenTask] opens a task's editor over Lists
 * ("Open task"). The list states are hoisted by the caller, so scroll positions survive the editor opening over Lists.
 */
@Composable
fun ListsDestination(
    viewModel: ListsViewModel,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    overviewListState: LazyListState,
    detailListState: LazyListState,
    importListState: LazyListState,
    onExit: () -> Unit,
    onOpenTask: (TaskId) -> Unit,
) {
    val state = viewModel.uiState
    val onBack: () -> Unit = {
        if (state.screen == ListsScreen.Overview) onExit() else viewModel.back()
    }
    when (state.screen) {
        ListsScreen.Overview -> ListsOverviewScreen(
            state = state,
            listState = overviewListState,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onRetry = viewModel::retryLists,
            onOpenList = viewModel::openList,
            onNewList = viewModel::openNewList,
            onRename = viewModel::requestRename,
            onDelete = viewModel::requestDeleteList,
        )
        is ListsScreen.Detail -> {
            val detail = state.loadedDetail
            if (detail?.trip != null) {
                TripScreen(
                    state = state,
                    detail = detail,
                    trip = detail.trip,
                    listState = detailListState,
                    snackbarHostState = snackbarHostState,
                    backHandler = backHandler,
                    onBack = onBack,
                    onToggleSkipped = viewModel::toggleSkipped,
                    onToggleBought = viewModel::toggleBought,
                    onRemoveExtra = viewModel::removeExtra,
                    onExtraChange = viewModel::updateExtra,
                    onAddExtra = viewModel::submitExtra,
                    onStartShopping = viewModel::startShopping,
                    onChangeItems = viewModel::changeItems,
                    onFinish = viewModel::requestFinishTrip,
                )
            } else {
                ListDetailScreen(
                    state = state,
                    listState = detailListState,
                    snackbarHostState = snackbarHostState,
                    backHandler = backHandler,
                    onBack = onBack,
                    onRetry = viewModel::retryDetail,
                    onToggleChecked = viewModel::toggleChecked,
                    onToggleDone = viewModel::toggleDoneExpanded,
                    onEdit = viewModel::requestEditItem,
                    onDelete = viewModel::requestDeleteItem,
                    onMove = viewModel::moveItem,
                    onSchedule = viewModel::requestSchedule,
                    onOpenTask = onOpenTask,
                    onAddFromTasks = viewModel::openImport,
                    onQuickAddChange = viewModel::updateQuickAdd,
                    onQuickAdd = viewModel::submitQuickAdd,
                    onStartTrip = viewModel::startTrip,
                    onChooseCategory = viewModel::chooseScheduleCategory,
                    onSchedulePreviousWeek = viewModel::moveScheduleToPreviousWeek,
                    onScheduleNextWeek = viewModel::moveScheduleToNextWeek,
                    onScheduleSelectWeek = viewModel::selectScheduleWeek,
                    onConfirmSchedule = viewModel::confirmSchedule,
                    onDismissSchedule = viewModel::dismissSchedule,
                )
            }
        }
        is ListsScreen.Import -> ImportTasksScreen(
            state = state,
            listState = importListState,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = onBack,
            onRetry = viewModel::retryImportCandidates,
            onToggle = viewModel::toggleImportSelection,
            onConfirm = viewModel::confirmImport,
        )
    }

    state.newList?.let {
        CreateListDialog(
            dialog = it,
            onNameChange = viewModel::updateNewListName,
            onSelectKind = viewModel::selectNewListKind,
            onCreate = viewModel::createList,
            onDismiss = viewModel::dismissNewList,
        )
    }
    state.rename?.let {
        RenameListDialogView(
            dialog = it,
            onNameChange = viewModel::updateRenameName,
            onSave = viewModel::saveRename,
            onDismiss = viewModel::dismissRename,
        )
    }
    state.deleteListConfirm?.let {
        DeleteListDialog(it, onConfirm = viewModel::confirmDeleteList, onDismiss = viewModel::dismissDeleteList)
    }
    state.itemEdit?.let {
        EditItemDialog(
            dialog = it,
            onTitleChange = viewModel::updateItemEditTitle,
            onSave = viewModel::saveItemEdit,
            onDismiss = viewModel::dismissItemEdit,
        )
    }
    state.deleteItemConfirm?.let {
        DeleteItemDialog(it, onConfirm = viewModel::confirmDeleteItem, onDismiss = viewModel::dismissDeleteItem)
    }
    state.finishTripConfirm?.let {
        FinishTripDialog(it, onConfirm = viewModel::confirmFinishTrip, onDismiss = viewModel::dismissFinishTrip)
    }
}

/**
 * The overview, titled "Lists": one row per list, oldest first, with its name and "List · 5 items" (plus "· Trip in
 * progress"); a tap opens it and the row's menu offers Rename and Delete. The round plus button "New list" opens the
 * new-list dialog. Stateless.
 */
@Composable
internal fun ListsOverviewScreen(
    state: ListsUiState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenList: (ListId) -> Unit,
    onNewList: () -> Unit,
    onRename: (ListSummary) -> Unit,
    onDelete: (ListSummary) -> Unit,
) {
    ListScreen(
        title = ListsText.LISTS_TITLE,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNewList,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(PlannerIcons.Add, contentDescription = ListsText.NEW_LIST)
            }
        },
    ) {
        when (val lists = state.lists) {
            ListsOverviewState.Loading -> LoadingBody()
            ListsOverviewState.Failed -> FailedBody(ListsText.LISTS_LOAD_FAILED, onRetry)
            is ListsOverviewState.Loaded -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 8.dp, bottom = OverviewBottomPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (lists.lists.isEmpty()) {
                    item(key = "lists-empty") {
                        Text(
                            text = ListsText.LISTS_EMPTY,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .widthIn(max = ListMaxContentWidth)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                    }
                }
                itemsIndexed(lists.lists, key = { _, summary -> "list-${summary.list.id.value}" }) { index, summary ->
                    Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                        ListSummaryRow(
                            summary = summary,
                            enabled = !state.isPending(summary.list.id),
                            onOpen = { onOpenList(summary.list.id) },
                            onRename = { onRename(summary) },
                            onDelete = { onDelete(summary) },
                        )
                        if (index < lists.lists.lastIndex) RowDivider()
                    }
                }
            }
        }
    }
}

/**
 * An overview row, at least 56 dp high: the name and its detail line open the list; the trailing menu button offers
 * Rename and Delete. Off while the list's delete is in flight.
 */
@Composable
private fun ListSummaryRow(
    summary: ListSummary,
    enabled: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(enabled = enabled, onClick = onOpen)
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(summary.list.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = ListsText.summaryDetail(summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RowMenu(
            label = ListsText.listActionsLabel(summary.list.name),
            enabled = enabled,
            entries = listOf(ListsText.RENAME to onRename, PlannerText.DELETE to onDelete),
        )
    }
}

/**
 * A trailing 48 dp menu button named [label] that opens a dropdown of [entries] (text and action). Whether it is open
 * is local view state; choosing an entry closes it first.
 */
@Composable
internal fun RowMenu(label: String, enabled: Boolean, entries: List<Pair<String, () -> Unit>>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled) {
            Icon(PlannerIcons.MoreVert, contentDescription = label)
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            entries.forEach { (text, action) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        expanded = false
                        action()
                    },
                )
            }
        }
    }
}

/** The 1 dp inset rule between rows. */
@Composable
internal fun RowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
