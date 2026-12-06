package app.dayflow.lists.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.lists.ListDetail
import app.dayflow.lists.ListKind
import app.dayflow.lists.Trip
import app.dayflow.lists.TripItem
import app.dayflow.lists.TripPhase
import app.dayflow.planner.ListMaxContentWidth
import app.dayflow.planner.ListScreen
import app.dayflow.planner.PlannerIcons

/**
 * A Shopping list's or Checklist's active trip, titled with the list's name; a list with a trip opens straight on it.
 * The reusable items cannot be edited meanwhile (U-6); only one-off extras can be added ("Add extra", pinned above the
 * keyboard). While the keyboard is open the pinned buttons hide and only the field stays, so the list keeps its room.
 *
 * - Preparing: every row with a selected checkbox; tapping anywhere on a row skips it for this trip (or includes it
 *   again). Extras show "Just this trip" and a remove button. The pinned "Start shopping" (Checklist: "Start").
 * - In progress: only the chosen rows, at least 56 dp; tapping anywhere on a row marks it bought (Checklist: done).
 *   Bought rows sink under "Bought (N)" (Checklist: "Done (N)"). "Change items" returns to preparation and keeps the
 *   bought marks; "Finish trip" (Checklist: "Finish") asks first only while chosen items are not bought.
 *
 * Stateless.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripScreen(
    state: ListsUiState,
    detail: ListDetail,
    trip: Trip,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onToggleSkipped: (TripItem) -> Unit,
    onToggleBought: (TripItem) -> Unit,
    onRemoveExtra: (TripItem) -> Unit,
    onExtraChange: (String) -> Unit,
    onAddExtra: () -> Unit,
    onStartShopping: () -> Unit,
    onChangeItems: () -> Unit,
    onFinish: () -> Unit,
) {
    val kind = detail.list.kind
    val isPhasePending = state.isPending(trip.id)
    ListScreen(
        title = detail.list.name,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = {
            PinnedBottom {
                EntryField(
                    entry = state.extra,
                    label = ListsText.ADD_EXTRA,
                    onValueChange = onExtraChange,
                    onSubmit = onAddExtra,
                )
                // With the keyboard open only the field shows, so the list keeps its room (landscape, large text).
                if (!WindowInsets.isImeVisible) when (trip.phase) {
                    TripPhase.PREPARING -> Button(
                        onClick = onStartShopping,
                        enabled = !isPhasePending,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
                    ) { Text(ListsText.startShopping(kind), textAlign = TextAlign.Center) }
                    TripPhase.IN_PROGRESS -> Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onChangeItems,
                            enabled = !isPhasePending,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text(ListsText.CHANGE_ITEMS, textAlign = TextAlign.Center) }
                        Button(
                            onClick = onFinish,
                            enabled = !isPhasePending,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text(ListsText.finishTrip(kind), textAlign = TextAlign.Center) }
                    }
                }
            }
        },
    ) {
        val rows = tripRows(trip)
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize(),
        ) {
            if (trip.phase == TripPhase.PREPARING) {
                item(key = "trip-hint") {
                    Text(
                        text = ListsText.PREPARING_HINT,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .widthIn(max = ListMaxContentWidth)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                Column(Modifier.widthIn(max = ListMaxContentWidth).fillMaxWidth()) {
                    when (row) {
                        TripRow.Empty -> Text(
                            text = ListsText.TRIP_EMPTY,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        )
                        is TripRow.BoughtHeader -> SectionHeading(
                            text = ListsText.boughtHeader(kind, row.count),
                            label = ListsText.boughtHeaderLabel(kind, row.count),
                        )
                        is TripRow.Item -> when (trip.phase) {
                            TripPhase.PREPARING -> PreparingRow(
                                item = row.item,
                                kind = kind,
                                isPending = state.isPending(row.item.id),
                                onToggle = onToggleSkipped,
                                onRemove = onRemoveExtra,
                            )
                            TripPhase.IN_PROGRESS -> ShoppingRow(
                                item = row.item,
                                kind = kind,
                                isPending = state.isPending(row.item.id),
                                onToggle = onToggleBought,
                            )
                        }
                    }
                    if (index < rows.lastIndex) RowDivider()
                }
            }
        }
    }
}

/**
 * A preparing row, at least 56 dp: the whole row (checkbox, title, labels) is one target that skips or includes the
 * item, spoken "Bread, selected for this trip" with the action "Skip “Bread” for this trip". A skipped row has an
 * empty box and secondary text. An extra adds "Just this trip" and a separate remove button; a row bought before
 * "Change items" says "Bought" (Checklist: "Done").
 */
@Composable
private fun PreparingRow(
    item: TripItem,
    kind: ListKind,
    isPending: Boolean,
    onToggle: (TripItem) -> Unit,
    onRemove: (TripItem) -> Unit,
) {
    val selected = !item.skipped
    val action = ListsText.skipAction(item.title, item.skipped)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .clickable(enabled = !isPending, onClickLabel = action, role = Role.Checkbox) { onToggle(item) }
                .clearAndSetSemantics {
                    contentDescription =
                        ListsText.preparingRowLabel(item.title, item.skipped, item.isExtra, item.isBought, kind)
                    toggleableState = ToggleableState(selected)
                    role = Role.Checkbox
                    if (!isPending) {
                        onClick(label = action) {
                            onToggle(item)
                            true
                        }
                    }
                }
                .padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TripCheckbox(checked = selected, enabled = !isPending)
            Column(Modifier.weight(1f).padding(start = 4.dp, top = 8.dp, bottom = 8.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                val secondary = listOfNotNull(
                    ListsText.JUST_THIS_TRIP.takeIf { item.isExtra },
                    ListsText.boughtMark(kind).takeIf { item.isBought },
                )
                if (secondary.isNotEmpty()) {
                    Text(
                        text = secondary.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (item.isExtra) {
            IconButton(onClick = { onRemove(item) }, enabled = !isPending, modifier = Modifier.padding(end = 4.dp)) {
                Icon(PlannerIcons.Close, contentDescription = ListsText.removeExtraLabel(item.title))
            }
        }
    }
}

/**
 * An in-progress row, at least 56 dp: the whole row is one target that marks the item bought or not (Checklist: done),
 * spoken with the title and the action "Mark “Bread” bought". A bought row has a checked box and struck-through
 * secondary text. An extra adds "Just this trip".
 */
@Composable
private fun ShoppingRow(item: TripItem, kind: ListKind, isPending: Boolean, onToggle: (TripItem) -> Unit) {
    val bought = item.isBought
    val action = ListsText.boughtAction(kind, item.title, bought)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = !isPending, onClickLabel = action, role = Role.Checkbox) { onToggle(item) }
            .clearAndSetSemantics {
                contentDescription = if (item.isExtra) "${item.title}, ${ListsText.JUST_THIS_TRIP}" else item.title
                toggleableState = ToggleableState(bought)
                role = Role.Checkbox
                if (!isPending) {
                    onClick(label = action) {
                        onToggle(item)
                        true
                    }
                }
            }
            .padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TripCheckbox(checked = bought, enabled = !isPending)
        Column(Modifier.weight(1f).padding(start = 4.dp, top = 8.dp, bottom = 8.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (bought) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (bought) TextDecoration.LineThrough else null,
            )
            if (item.isExtra) {
                Text(
                    text = ListsText.JUST_THIS_TRIP,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A decorative square checkbox inside a whole-row target; the row carries the action and the spoken state. */
@Composable
private fun TripCheckbox(checked: Boolean, enabled: Boolean) {
    Checkbox(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        colors = CheckboxDefaults.colors(
            checkedColor = MaterialTheme.colorScheme.primary,
            uncheckedColor = MaterialTheme.colorScheme.outline,
            checkmarkColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = Modifier.padding(12.dp),
    )
}
