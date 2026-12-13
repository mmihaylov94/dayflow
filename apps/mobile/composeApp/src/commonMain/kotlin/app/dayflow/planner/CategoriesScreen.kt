package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.dayflow.PlatformBackHandler
import app.dayflow.task.Category
import app.dayflow.task.CategoryId

/** Within this distance of the list's top or bottom edge a dragged category scrolls the list. */
private val CategoryScrollEdge = 56.dp

/** The fastest auto-scroll step per frame, reached at the list's edge. */
private val CategoryScrollStep = 12.dp

/** A category drag in progress: [id] lifted from [startIndex], now at [index] of [order], drawn [offset] px from its slot. */
private class CategoryDrag(val id: CategoryId, val startIndex: Int, val order: MutableList<CategoryId>, var fingerY: Float) {
    var index: Int = startIndex
    var offset: Float by mutableFloatStateOf(0f)
}

/**
 * Categories (V2 section 3, AC-CS1 to AC-CS13), opened from Profile: the compact top bar with Back, then the ordered
 * catalog. Each row has its reorder handle ("Reorder {name}", 48 dp; a drag moves the row, scrolling at the list's edges,
 * and writes once on drop), the icon, the name (up to two lines) and the "Actions for {name}" menu with Rename, Move up,
 * Move down and Delete, which are also the row's accessibility actions. The round plus adds a category. Dialogs and
 * snackbars come from [state]; moves and adds are announced politely.
 */
@Composable
fun CategoriesScreen(
    state: CategoriesUiState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAdd: () -> Unit,
    onRename: (CategoryId) -> Unit,
    onMove: (CategoryId, Int) -> Unit,
    onDelete: (CategoryId) -> Unit,
    onNameChange: (String) -> Unit,
    onSave: () -> Unit,
    onSelectReplacement: (CategoryId) -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDialog: () -> Unit,
    onMessageShown: (Long) -> Unit,
    onAnnouncementMade: (Long) -> Unit,
) {
    state.message?.let { message ->
        LaunchedEffect(message.id) {
            onMessageShown(message.id)
            snackbarHostState.showSnackbar(message.text)
        }
    }
    ListScreen(
        title = PlannerText.CATEGORIES,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAdd,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) {
                Icon(PlannerIcons.Add, contentDescription = PlannerText.ADD_CATEGORY)
            }
        },
    ) {
        val categories = state.categories
        when {
            state.loadFailed -> FailedBody(PlannerText.CATEGORIES_LOAD_FAILED, onRetry)
            categories == null -> LoadingBody()
            else -> CategoryList(categories, state.moveFailures, enabled = !state.isMoving, onRename, onMove, onDelete)
        }
        PoliteAnnouncement(state.announcement?.text)
        state.announcement?.let { announcement ->
            LaunchedEffect(announcement.id) {
                kotlinx.coroutines.delay(1500)
                onAnnouncementMade(announcement.id)
            }
        }
    }

    when (val dialog = state.dialog) {
        null -> Unit
        is CategoryDialog.Edit -> CategoryEditDialog(dialog, onNameChange, onSave, onDismissDialog)
        CategoryDialog.LastCategory -> LastCategoryDialog(onDismissDialog)
        is CategoryDialog.Delete -> CategoryDeleteDialog(
            dialog = dialog,
            categories = state.categories.orEmpty(),
            onSelectReplacement = onSelectReplacement,
            onConfirm = onConfirmDelete,
            onDismiss = onDismissDialog,
        )
    }
}

@Composable
private fun CategoryList(
    categories: List<Category>,
    moveFailures: Int,
    enabled: Boolean,
    onRename: (CategoryId) -> Unit,
    onMove: (CategoryId, Int) -> Unit,
    onDelete: (CategoryId) -> Unit,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val heights = remember { mutableStateMapOf<CategoryId, Int>() }
    var drag by remember { mutableStateOf<CategoryDrag?>(null) }
    var viewport by remember { mutableStateOf<Rect?>(null) }
    // The order the last drop made, shown until the catalog reflects it (one write per drop).
    var dropped by remember { mutableStateOf<List<CategoryId>?>(null) }
    // Cleared when the catalog reflects the drop, or when the move failed and the stored order stays (Minor 3).
    LaunchedEffect(categories, moveFailures) { dropped = null }
    val byId = categories.associateBy { it.id }
    val order: List<Category> = (drag?.order ?: dropped)
        ?.mapNotNull { byId[it] }
        ?.takeIf { it.size == categories.size }
        ?: categories
    val currentOnMove by rememberUpdatedState(onMove)

    fun settle(d: CategoryDrag) {
        while (true) {
            val next = d.order.getOrNull(d.index + 1)
            val previous = d.order.getOrNull(d.index - 1)
            val nextHeight = next?.let { heights[it] } ?: 0
            val previousHeight = previous?.let { heights[it] } ?: 0
            when {
                next != null && d.offset > nextHeight / 2f -> {
                    d.order[d.index] = next
                    d.order[d.index + 1] = d.id
                    d.index += 1
                    d.offset -= nextHeight
                }
                previous != null && d.offset < -previousHeight / 2f -> {
                    d.order[d.index] = previous
                    d.order[d.index - 1] = d.id
                    d.index -= 1
                    d.offset += previousHeight
                }
                else -> return
            }
        }
    }

    LaunchedEffect(drag) {
        val d = drag ?: return@LaunchedEffect
        val edge = with(density) { CategoryScrollEdge.toPx() }
        val maxStep = with(density) { CategoryScrollStep.toPx() }
        while (true) {
            withFrameNanos { }
            val bounds = viewport ?: continue
            val y = d.fingerY
            val step = when {
                y < bounds.top + edge -> -maxStep * ((bounds.top + edge - y) / edge).coerceIn(0f, 1f)
                y > bounds.bottom - edge -> maxStep * ((y - bounds.bottom + edge) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (step != 0f) {
                val scrolled = listState.scrollBy(step)
                if (scrolled != 0f) {
                    d.offset += scrolled
                    settle(d)
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .testTag(PlannerTestTags.CATEGORY_LIST)
            .onGloballyPositioned { viewport = it.boundsInRoot() },
    ) {
        itemsIndexed(order, key = { _, category -> category.id.value }) { index, category ->
            val dragged = drag?.takeIf { it.id == category.id }
            val moves = buildList<Pair<String, () -> Unit>> {
                if (index > 0) add(PlannerText.MOVE_UP to { currentOnMove(category.id, index - 1) })
                if (index < order.lastIndex) add(PlannerText.MOVE_DOWN to { currentOnMove(category.id, index + 1) })
            }
            Column(
                Modifier
                    .widthIn(max = ListMaxContentWidth)
                    .fillMaxWidth()
                    .onSizeChanged { heights[category.id] = it.height }
                    .then(
                        if (dragged != null) {
                            Modifier
                                .zIndex(1f)
                                .graphicsLayer {
                                    translationY = dragged.offset
                                    shadowElevation = 6.dp.toPx()
                                }
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                CategoryRow(
                    category = category,
                    enabled = enabled && (drag == null || dragged != null),
                    moves = moves,
                    onRename = { onRename(category.id) },
                    onDelete = { onDelete(category.id) },
                    onDragStart = { y ->
                        drag = CategoryDrag(category.id, index, order.map { it.id }.toMutableList(), y)
                    },
                    onDrag = { y ->
                        val d = drag
                        if (d != null && d.id == category.id) {
                            d.offset += y - d.fingerY
                            d.fingerY = y
                            settle(d)
                        }
                    },
                    onDrop = {
                        val d = drag
                        drag = null
                        if (d != null && d.index != d.startIndex) {
                            dropped = d.order.toList()
                            currentOnMove(d.id, d.index)
                        }
                    },
                    onDragCancel = { drag = null },
                )
                if (index < order.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(
    category: Category,
    enabled: Boolean,
    moves: List<Pair<String, () -> Unit>>,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDrop: () -> Unit,
    onDragCancel: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val actions = buildList {
        add(CustomAccessibilityAction(PlannerText.RENAME) { onRename(); true })
        moves.forEach { (label, action) -> add(CustomAccessibilityAction(label) { action(); true }) }
        add(CustomAccessibilityAction(PlannerText.DELETE) { onDelete(); true })
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(PlannerTestTags.categoryRow(category.id))
            .semantics { customActions = actions }
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .testTag(PlannerTestTags.categoryHandle(category.id))
                .reorderHandle(enabled = enabled, onStart = onDragStart, onDrag = onDrag, onDrop = onDrop, onCancel = onDragCancel)
                .semantics {
                    contentDescription = PlannerText.reorderCategory(category.name)
                    customActions = moves.map { (label, action) -> CustomAccessibilityAction(label) { action(); true } }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PlannerIcons.DragIndicator,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Icon(
            imageVector = PlannerIcons.forCategory(category.icon),
            contentDescription = null,
            modifier = Modifier.padding(start = 4.dp),
        )
        Text(
            text = category.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        )
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                Icon(PlannerIcons.MoreVert, contentDescription = PlannerText.categoryActions(category.name))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text(PlannerText.RENAME) }, onClick = { menuOpen = false; onRename() })
                moves.forEach { (label, action) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { menuOpen = false; action() })
                }
                DropdownMenuItem(
                    text = { Text(PlannerText.DELETE, color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}
