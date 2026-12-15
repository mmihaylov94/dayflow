package app.dayflow.planner

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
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
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.isDayflowDark
import kotlinx.coroutines.launch

/** Within this distance of the list's top or bottom edge a dragged category scrolls the list. */
private val CategoryScrollEdge = 56.dp

/** The fastest auto-scroll step per frame, reached at the list's edge. */
private val CategoryScrollStep = 12.dp

/** How long other rows take to slide aside, and the dropped row to settle into its slot (prototype flow 4: 150 ms). */
private const val CategorySlideMillis = 150

/** The landing slot's tint and dashed border in the light theme (prototype `.dropslot`). */
private val DropSlotTint = Color(0xFFF5EEF2)
private val DropSlotBorder = Color(0xFFB99AAB)

/**
 * One visible Categories row as the list measured it: category [id] at list [index], [top] its measured offset
 * (`LazyListItemInfo.offset`) and [size] its height, in px.
 */
internal data class MeasuredRow(val id: CategoryId, val index: Int, val top: Int, val size: Int)

/**
 * A category drag in progress (post-v2 smoke fixes AC4.1 to AC4.4), independent of Compose layout so its rules are
 * testable. Positions are in the list's measured offset space (the space of `LazyListItemInfo.offset`, which stays put
 * while the list scrolls under a still finger).
 * - [order] is the observable preview order, keyed by id; the list shows it while the drag lasts. It starts as
 *   [startOrder].
 * - [fingerY] is the finger's position; [grabOffset] is where the finger held the row (its distance from the row's top)
 *   and [size] the row's height at the lift, so the row's centre is `fingerY - grabOffset + size / 2`.
 * - [update] moves [id] in [order] by [previewTargetIndex] over the measured rows, but only when they show the current
 *   [order] (a move waits for the list to lay out the previous one, so it never moves twice on stale positions).
 * - [translation] keeps the lifted row under the finger, within the viewport.
 * - [dropTarget] is the one move a drop writes, or null when the order is unchanged.
 */
internal class CategoryReorder(
    val id: CategoryId,
    val startOrder: List<CategoryId>,
    val grabOffset: Float,
    fingerY: Float,
    val size: Int,
) {
    /** The preview order (observable). */
    var order: List<CategoryId> by mutableStateOf(startOrder)
        private set

    /** The finger's position (observable). */
    var fingerY: Float by mutableFloatStateOf(fingerY)

    /** The dragged row's place in [order]. */
    val index: Int get() = order.indexOf(id)

    /** The dragged row's centre now. */
    val centerY: Float get() = fingerY - grabOffset + size / 2f

    /** Whether [rows] were measured with the current [order] (each visible row's index matches its id). */
    fun matches(rows: List<MeasuredRow>): Boolean =
        rows.isNotEmpty() && rows.all { order.getOrNull(it.index) == it.id }

    /** Updates the preview from [rows]; true when [order] changed. */
    fun update(rows: List<MeasuredRow>): Boolean {
        if (!matches(rows)) return false
        val from = index
        if (from < 0) return false
        val to = previewTargetIndex(from, centerY, rows.map { SlotBounds(it.index, it.top, it.size) })
        if (to == from) return false
        order = order.toMutableList().apply {
            removeAt(from)
            add(to, id)
        }
        return true
    }

    /**
     * The lifted row's translation from its laid-out slot at [slotTop]: the finger's travel keeps it under the finger
     * (`fingerY - grabOffset - slotTop`), its top kept within [viewportStart] to [viewportEnd] minus its height so it
     * stays visible.
     */
    fun translation(slotTop: Int, viewportStart: Int, viewportEnd: Int): Float {
        val top = fingerY - grabOffset
        val clamped = if (viewportEnd - viewportStart >= size) {
            top.coerceIn(viewportStart.toFloat(), (viewportEnd - size).toFloat())
        } else {
            top
        }
        return clamped - slotTop
    }

    /** The index a drop moves [id] to, or null when the preview equals [startOrder] (no write). */
    fun dropTarget(): Int? = if (order != startOrder) index else null
}

/**
 * Categories (V2 section 3, AC-CS1 to AC-CS13), opened from Profile: the compact top bar with Back, then the ordered
 * catalog. Each row has its reorder handle ("Reorder {name}", 48 dp), the icon in the category's color, the name (up to
 * two lines) and the "Actions for {name}" menu with Edit, Move up, Move down and Delete, which are also the row's
 * accessibility actions. The round plus adds a category. Dialogs and snackbars come from [state]; moves and adds are
 * announced politely.
 *
 * Dragging a handle (post-v2 smoke fixes AC4) lifts the row right after the touch slop. It stays under the finger, the
 * other rows slide aside as its centre crosses their midpoints, a dashed landing slot with an insertion line
 * ([PlannerTestTags.CATEGORY_DROP_SLOT]) marks where it will land, the list scrolls near its edges, and the drop writes
 * once ([onMove]) when the order changed. Cancel, a second pointer or the row leaving the composition restores the
 * order; a failed write puts the stored order back and shows a message.
 */
@Composable
fun CategoriesScreen(
    state: CategoriesUiState,
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (CategoryId) -> Unit,
    onMove: (CategoryId, Int) -> Unit,
    onDelete: (CategoryId) -> Unit,
    onNameChange: (String) -> Unit,
    onSelectIcon: (CategoryIcon) -> Unit,
    onSelectColor: (CategoryColor) -> Unit,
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
            else -> CategoryList(categories, state.moveFailures, enabled = !state.isMoving, onEdit, onMove, onDelete)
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
        is CategoryDialog.Edit -> CategoryEditDialog(
            dialog = dialog,
            onNameChange = onNameChange,
            onSave = onSave,
            onDismiss = onDismissDialog,
            onSelectIcon = onSelectIcon,
            onSelectColor = onSelectColor,
        )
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

/** The list's visible rows as measured now (each key is a category id's value). */
private fun LazyListState.measuredRows(): List<MeasuredRow> =
    layoutInfo.visibleItemsInfo.mapNotNull { info ->
        (info.key as? String)?.let { MeasuredRow(CategoryId(it), info.index, info.offset, info.size) }
    }

/**
 * The reorderable catalog. While a drag lasts the list shows its [CategoryReorder.order]; after a drop, the dropped
 * order until the catalog reflects it or the write fails ([moveFailures] changes), then [categories].
 */
@Composable
private fun CategoryList(
    categories: List<Category>,
    moveFailures: Int,
    enabled: Boolean,
    onEdit: (CategoryId) -> Unit,
    onMove: (CategoryId, Int) -> Unit,
    onDelete: (CategoryId) -> Unit,
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var reorder by remember { mutableStateOf<CategoryReorder?>(null) }
    // The finger's last y in the root, for the edge auto-scroll.
    var fingerRootY by remember { mutableFloatStateOf(0f) }
    // The list's top and bottom in the root.
    var listTop by remember { mutableFloatStateOf(0f) }
    var listBottom by remember { mutableFloatStateOf(0f) }
    // The order the last drop made, shown until the catalog reflects it (one write per drop).
    var dropped by remember { mutableStateOf<List<CategoryId>?>(null) }
    // Cleared when the catalog reflects the drop, or when the move failed and the stored order returns (AC4.5).
    LaunchedEffect(categories, moveFailures) { dropped = null }
    // A catalog that changes under a drag (another add or delete) ends the drag with the stored order.
    LaunchedEffect(categories) {
        val r = reorder ?: return@LaunchedEffect
        if (r.startOrder.toSet() != categories.map { it.id }.toSet()) reorder = null
    }
    // A dropped or cancelled row settles from where the finger left it into its slot (R2 m2): [settleTop] is its top at
    // release (list space), [settleProgress] runs from 1 to 0 against its laid-out slot.
    var settlingId by remember { mutableStateOf<CategoryId?>(null) }
    var settleTop by remember { mutableFloatStateOf(0f) }
    val settleProgress = remember { Animatable(0f) }

    /**
     * Ends [r]'s drag, keeping its row where the finger left it and easing it into its slot: the preview's slot after a
     * drop, its starting slot after a cancel ([restoring]).
     */
    fun settle(r: CategoryReorder, restoring: Boolean) {
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.key == r.id.value }
        // Restoring the order keeps the scroll position by index, as a preview move does.
        if (restoring && r.order != r.startOrder) {
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
        reorder = null
        if (item == null) return
        settleTop = item.offset + r.translation(item.offset, info.viewportStartOffset, info.viewportEndOffset)
        settlingId = r.id
        scope.launch {
            settleProgress.snapTo(1f)
            settleProgress.animateTo(0f, tween(CategorySlideMillis))
            if (settlingId == r.id) settlingId = null
        }
    }

    val byId = categories.associateBy { it.id }
    val order: List<Category> = (reorder?.order ?: dropped)
        ?.mapNotNull { byId[it] }
        ?.takeIf { it.size == categories.size }
        ?: categories
    val currentOnMove by rememberUpdatedState(onMove)

    /** The finger's root y in the list's measured offset space. */
    fun fingerInList(rootY: Float): Float = rootY - listTop + listState.layoutInfo.viewportStartOffset

    /** Moves the preview when the dragged row's centre crossed a measured neighbour's midpoint. */
    fun updatePreview(r: CategoryReorder) {
        val firstIndex = listState.firstVisibleItemIndex
        val firstOffset = listState.firstVisibleItemScrollOffset
        if (r.update(listState.measuredRows())) {
            // Keeps the scroll position by index: a reordered first visible row would otherwise drag the list along.
            listState.requestScrollToItem(firstIndex, firstOffset)
        }
    }

    // Edge auto-scroll (AC4.3, AC4.7): programmatic, both ways, as long as the finger stays near an edge; the row stays
    // under the finger and the preview follows the rows that scroll under it.
    // It runs a frame loop only while the finger is in an edge zone (repair DF1), so a still lifted row leaves Compose
    // idle.
    LaunchedEffect(reorder) {
        val r = reorder ?: return@LaunchedEffect
        val edge = with(density) { CategoryScrollEdge.toPx() }
        val maxStep = with(density) { CategoryScrollStep.toPx() }
        runEdgeAutoScroll(
            step = { edgeScrollStep(fingerRootY, listTop, listBottom, edge, maxStep) },
            // Scrolls only once the list shows the current preview, so a pending reorder lays out first.
            ready = { r.matches(listState.measuredRows()) },
        ) { step ->
            listState.scrollBy(step).also { if (it != 0f) updatePreview(r) }
        }
    }

    val dark = isDayflowDark()
    val slotTint = if (dark) MaterialTheme.colorScheme.surfaceVariant else DropSlotTint
    val slotBorder = if (dark) MaterialTheme.colorScheme.outline else DropSlotBorder
    val insertionLine = MaterialTheme.colorScheme.primary
    val divider = MaterialTheme.colorScheme.outlineVariant

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .testTag(PlannerTestTags.CATEGORY_LIST)
            .onGloballyPositioned {
                val bounds = it.boundsInRoot()
                listTop = bounds.top
                listBottom = bounds.bottom
            },
    ) {
        itemsIndexed(order, key = { _, category -> category.id.value }) { index, category ->
            val active = reorder
            val dragged = active?.takeIf { it.id == category.id }
            val isDragged = dragged != null
            val isSettling = settlingId == category.id
            // Keeps the dragged row composed while it is off screen (AC4.1), so the gesture is never cancelled by it.
            val pinnable = LocalPinnableContainer.current
            DisposableEffect(isDragged, pinnable) {
                val handle = if (isDragged) pinnable?.pin() else null
                onDispose { handle?.release() }
            }
            // Move up and Move down use the stored order, the one the ViewModel moves in (AC4.6).
            val storedIndex = categories.indexOfFirst { it.id == category.id }
            val moves = buildList<Pair<String, () -> Unit>> {
                if (storedIndex > 0) add(PlannerText.MOVE_UP to { currentOnMove(category.id, storedIndex - 1) })
                if (storedIndex in 0 until categories.lastIndex) {
                    add(PlannerText.MOVE_DOWN to { currentOnMove(category.id, storedIndex + 1) })
                }
            }
            val isLast = index == order.lastIndex
            Box(
                Modifier
                    .widthIn(max = ListMaxContentWidth)
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = null,
                        // The dragged and settling rows follow their own translation; the others slide aside.
                        placementSpec = if (isDragged || isSettling) null else tween(CategorySlideMillis),
                        fadeOutSpec = null,
                    )
                    .then(if (isDragged || isSettling) Modifier.zIndex(1f) else Modifier),
            ) {
                if (isDragged) {
                    // The landing slot's tint (prototype `.dropslot`), under the lifted row, in the row's laid-out slot,
                    // which is where the drop lands. Its dashed border and insertion line are drawn above the row below.
                    Box(
                        Modifier.matchParentSize().drawBehind {
                            drawRoundRect(slotTint, cornerRadius = CornerRadius(8.dp.toPx()))
                        },
                    )
                }
                val lifted = when {
                    dragged != null -> Modifier
                        .graphicsLayer {
                            val info = listState.layoutInfo
                            val item = info.visibleItemsInfo.firstOrNull { it.key == category.id.value }
                            if (item != null) {
                                translationY = dragged.translation(item.offset, info.viewportStartOffset, info.viewportEndOffset)
                            }
                            shadowElevation = 6.dp.toPx()
                        }
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                    isSettling -> Modifier
                        .graphicsLayer {
                            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == category.id.value }
                            translationY = if (item == null) 0f else (settleTop - item.offset) * settleProgress.value
                            shadowElevation = 6.dp.toPx()
                        }
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                    else -> Modifier
                }
                Box(
                    lifted.drawBehind {
                        if (!isLast && !isDragged) {
                            val stroke = 1.dp.toPx()
                            val inset = 16.dp.toPx()
                            val y = size.height - stroke / 2
                            drawLine(divider, Offset(inset, y), Offset(size.width - inset, y), stroke)
                        }
                    },
                ) {
                    CategoryRow(
                        category = category,
                        enabled = enabled && dropped == null && (active == null || isDragged),
                        isLifted = isDragged,
                        moves = moves,
                        onEdit = { onEdit(category.id) },
                        onDelete = { onDelete(category.id) },
                        onDragStart = { rootY ->
                            val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == category.id.value }
                            if (item != null && reorder == null) {
                                settlingId = null
                                fingerRootY = rootY
                                val finger = fingerInList(rootY)
                                reorder = CategoryReorder(
                                    id = category.id,
                                    startOrder = order.map { it.id },
                                    grabOffset = finger - item.offset,
                                    fingerY = finger,
                                    size = item.size,
                                )
                            }
                        },
                        onDrag = { rootY ->
                            val r = reorder
                            if (r != null && r.id == category.id) {
                                fingerRootY = rootY
                                r.fingerY = fingerInList(rootY)
                                updatePreview(r)
                            }
                        },
                        onDrop = {
                            val r = reorder
                            if (r != null && r.id == category.id) {
                                val target = r.dropTarget()
                                if (target != null) dropped = r.order
                                settle(r, restoring = false)
                                // Exactly one write, and only for a changed order (AC4.2, AC4.4).
                                if (target != null) currentOnMove(r.id, target)
                            }
                        },
                        // Cancel, a second pointer or disposal: the stored (or last dropped) order shows again, and the
                        // row eases back into its slot (R2 m2).
                        onDragCancel = {
                            val r = reorder
                            if (r != null && r.id == category.id) settle(r, restoring = true)
                        },
                    )
                }
                if (isDragged) {
                    // The landing slot's dashed border (2 dp, 8 dp corners) and its 3 dp primary insertion line along
                    // the top edge, drawn above the lifted row so they stay visible however it covers the slot (R2 m1).
                    Box(
                        Modifier
                            .matchParentSize()
                            .testTag(PlannerTestTags.CATEGORY_DROP_SLOT)
                            .drawBehind {
                                val stroke = 2.dp.toPx()
                                drawRoundRect(
                                    color = slotBorder,
                                    topLeft = Offset(stroke / 2, stroke / 2),
                                    size = size.copy(width = size.width - stroke, height = size.height - stroke),
                                    cornerRadius = CornerRadius(8.dp.toPx()),
                                    style = Stroke(
                                        width = stroke,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                                    ),
                                )
                                drawRect(insertionLine, size = size.copy(height = 3.dp.toPx()))
                            },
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
    isLifted: Boolean,
    moves: List<Pair<String, () -> Unit>>,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDrop: () -> Unit,
    onDragCancel: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val actions = buildList {
        add(CustomAccessibilityAction(CategoryText.EDIT) { onEdit(); true })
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
                    reorderLifted = isLifted
                    customActions = moves.map { (label, action) -> CustomAccessibilityAction(label) { action(); true } }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PlannerIcons.DragIndicator,
                contentDescription = null,
                tint = if (isLifted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        // The icon in the category's color (post-v2 smoke fixes AC3.4); decorative, the name is read.
        CategoryGlyph(
            icon = category.icon,
            color = category.color,
            modifier = Modifier
                .padding(start = 4.dp)
                .testTag(PlannerTestTags.categoryRowIcon(category.id))
                .semantics {
                    categoryIconKey = category.icon.key
                    categoryColorKey = category.color.key
                },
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
                DropdownMenuItem(text = { Text(CategoryText.EDIT) }, onClick = { menuOpen = false; onEdit() })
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
