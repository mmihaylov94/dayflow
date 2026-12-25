package app.dayflow.planner

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hintText
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.TaskContentMode
import app.dayflow.theme.isDayflowDark
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val ItemFieldShape = RoundedCornerShape(8.dp)

/**
 * The Notes | Checklist segmented choice that takes the Notes slot (section 8); switching keeps both drafts (U-2). The
 * caller disables it while an existing task's checklist is loading or failed to load (F001 FU2).
 */
@Composable
internal fun ContentModeChoice(mode: TaskContentMode, enabled: Boolean, onSelect: (TaskContentMode) -> Unit) {
    val modes = listOf(
        TaskContentMode.NOTES to PlannerText.NOTES_MODE,
        TaskContentMode.CHECKLIST to PlannerText.CHECKLIST_MODE,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        modes.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = mode == value,
                onClick = { onSelect(value) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(label) }
        }
    }
}

/**
 * The stored checklist's load failure, under Notes | Checklist in both modes: "Couldn't load the checklist." and Try
 * again. Save stays blocked until the checklist loads (a save without it could drop its items), so Notes mode shows it
 * too. After a blocked Save ([saveBlocked]) it adds "Try again before saving." as the error, and [target] moves focus
 * to Try again.
 */
@Composable
internal fun ChecklistLoadFailedRow(saveBlocked: Boolean, enabled: Boolean, target: FieldTarget, onRetry: () -> Unit) {
    Column(Modifier.bringIntoViewRequester(target.view), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(PlannerText.CHECKLIST_LOAD_FAILED, style = MaterialTheme.typography.bodyMedium)
        if (saveBlocked) {
            Text(
                text = PlannerText.CHECKLIST_SAVE_BLOCKED,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .bringIntoViewRequester(target.error)
                    .semantics {
                        liveRegion = LiveRegionMode.Polite
                        error(PlannerText.CHECKLIST_SAVE_BLOCKED)
                    },
            )
        }
        TextButton(
            onClick = onRetry,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).touchFocusTarget(target),
        ) { Text(PlannerText.TRY_AGAIN) }
    }
}

/**
 * The editor's Subtasks mode (AC-TF18): one inline text field per subtask in order, then exactly one trailing empty
 * "Add subtask" row; typing into it turns it into a subtask (keeping its id, so the field and its IME composition stay)
 * and a new empty row follows. There is no plus button; Enter or Next moves to the next row. Clearing a row leaves it
 * blank, and Save drops blank rows. A new task with templates available shows "Use a checklist template" first. The I3
 * notice shows below. [target] focuses the first row with an error, otherwise the trailing row. While an existing
 * task's checklist is loading only "Loading the checklist…" shows, and after a failure nothing (Try again is above), so
 * no row can be edited while the rows are unknown (F001 FU2).
 *
 * Every row, the trailing one included, is emitted from one keyed loop, so a row that becomes a subtask moves within the
 * same group instead of being recreated.
 *
 * Every subtask row except the trailing one has a small trash button (48 dp target, "Remove subtask {title}" or
 * "Remove subtask {n}", AC-TF56) that calls [onRemoveSubtask]; it edits only the draft. Next on a subtask row moves to
 * the next row's text field (the last one's to the trailing field), never to a trash button; the trailing field keeps
 * the default Next (AC-TF60). Each row registers its field and trash focus targets in [focusRegistry], which the screen
 * uses to move focus after a removal or Undo.
 *
 * Reordering (V2 section 2, AC-TA30 to AC-TA36; post-v2 smoke fixes AC5): every subtask row except the trailing one has
 * a drag handle between its field and its trash button, away from the left-edge back gesture. The handle is held
 * ([heldReorderHandle]): a quick swipe on it scrolls the editor like anywhere else, and only a press held for the platform
 * long-press timeout within the touch slop lifts the row (haptic feedback, a short scale pulse, the handle turns primary
 * on a tinted circle, and "{title} lifted. Drag up or down to move it." is announced through [onAnnounce]). The lifted
 * row (elevation and the surface-variant background) stays under the finger.
 *
 * The drag uses the category reorder model (V2.1 subtask reorder, AC5.1 to AC5.3, [ReorderPreview]): while it lasts the
 * rows show a temporary preview order keyed by subtask id, which moves the row once its centre crosses a measured
 * neighbour's midpoint, judged on the rows' measured heights stacked in the preview order (so it never moves twice
 * on a layout that has not caught up yet);
 * the neighbours slide aside over 150 ms ([animateSlotPlacement]) and a dashed landing slot with a primary insertion line
 * ([PlannerTestTags.SUBTASK_DROP_SLOT]) marks where it will land. The editor's draft is not touched during the drag: a
 * drop that changed the order calls [onMoveSubtask] exactly once, and a no-op drop or a cancel (a second pointer, a
 * cancelled pointer, the row leaving the composition) writes nothing. Either way the row eases into its slot over
 * 150 ms. Slots are measured in the rows column's own layout space, which the editor's scrolling does not change, and
 * the finger is taken into that space from the editor's scroll position, so near the top or bottom of the editor's
 * viewport ([viewportInRoot]) the form scrolls ([scrollState]), also with the keyboard open, and the row stays under the
 * finger. The trailing row is outside the reorderable set and always last. Rows stay keyed by id, so a field being
 * edited keeps its focus, caret and IME. The handle and the field carry "Move up" and "Move down" accessibility actions
 * (none past the ends). Each finished move is announced through [onAnnounce] ("Milk moved to position 2 of 4").
 */
@Composable
internal fun SubtaskRows(
    editor: TaskEditorState,
    offersTemplates: Boolean,
    enabled: Boolean,
    target: FieldTarget,
    focusRegistry: SubtaskFocusRegistry,
    scrollState: ScrollState,
    viewportInRoot: () -> Rect?,
    onOpenTemplates: () -> Unit,
    onSubtaskChange: (ChecklistItemId, String) -> Unit,
    onRemoveSubtask: (ChecklistItemId) -> Unit,
    onMoveSubtask: (ChecklistItemId, Int) -> Unit,
    onAnnounce: (String) -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val currentSubtasks by rememberUpdatedState(editor.fields.subtasks)
    val currentOnMove by rememberUpdatedState(onMoveSubtask)
    val currentOnAnnounce by rememberUpdatedState(onAnnounce)
    val currentViewport by rememberUpdatedState(viewportInRoot)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    // Each row's live layout coordinates in the rows column, taken outermost (before any slide, lift or settle offset).
    // The preview's slots are the rows' measured heights stacked in the preview order from the first row's laid-out top
    // ([measuredRows]), not ranks of laid-out tops: they are right even before the layout catches up with a move, so
    // ReorderPreview.matches() is trivially true here (it is the categories' stale-layout gate). This relies on the rows
    // column invariant written at that column (no gap between rows, heights stable during a drag). Not observable.
    val rowCoordinates = remember { mutableMapOf<ChecklistItemId, LayoutCoordinates>() }
    // The rows' last placed tops, written when a placement moves a row: an observable signal only, so the lifted and
    // settling rows' draw-phase translation is recomputed after their slot moves. Never read in composition.
    val placedTops = remember { mutableStateMapOf<ChecklistItemId, Int>() }

    /** Row [id]'s laid-out slot now (its index is not used), or null when it is not laid out. */
    fun slotOf(id: ChecklistItemId): MeasuredSlot<ChecklistItemId>? {
        placedTops[id] // Subscribes a draw-phase reader to the row's placement.
        val coordinates = rowCoordinates[id]?.takeIf { it.isAttached } ?: return null
        return MeasuredSlot(id, -1, coordinates.positionInParent().y.roundToInt(), coordinates.size.height)
    }
    // The rows column's top in the editor's scroll content (px), from its last placement. Scrolling does not change it.
    var columnInContent by remember { mutableFloatStateOf(0f) }
    val columnCoordinates = remember { CoordinatesHolder() }

    /**
     * Measures [columnInContent] from the rows column's last placement. Called at placement (when the scroll position
     * matches the layout) and at a drag's start (no scroll pending), never right after a programmatic scroll.
     */
    fun measureColumnInContent() {
        val viewport = currentViewport() ?: return
        val coordinates = columnCoordinates.value?.takeIf { it.isAttached } ?: return
        val inContent = coordinates.positionInRoot().y - viewport.top + scrollState.value
        if (inContent != columnInContent) columnInContent = inContent
    }
    var preview by remember { mutableStateOf<ReorderPreview<ChecklistItemId>?>(null) }
    // The finger's last y in the root, read fresh on every move and every auto-scroll step.
    var fingerRootY by remember { mutableFloatStateOf(0f) }
    // Where the finger lifted the row (root y), and whether it has since moved by [ReorderScrollArm]: the edge
    // auto-scroll waits for that, so a row lifted inside an edge zone does not scroll the editor while it is only held.
    var liftRootY by remember { mutableFloatStateOf(0f) }
    var autoScrollArmed by remember { mutableStateOf(false) }
    // The order the last drop wrote, shown until the draft reflects it (one write per drop, no flash of the old order).
    var dropped by remember { mutableStateOf<List<ChecklistItemId>?>(null) }
    // A dropped or cancelled row settles from where the finger left it ([settleTop], rows column space) into its slot,
    // [settleProgress] running from 1 to 0.
    var settlingId by remember { mutableStateOf<ChecklistItemId?>(null) }
    var settleTop by remember { mutableFloatStateOf(0f) }
    val settleProgress = remember { Animatable(0f) }
    val subtaskIds = editor.fields.subtasks.map { it.id }
    val currentSubtaskIds by rememberUpdatedState(subtaskIds)
    LaunchedEffect(subtaskIds) {
        // The draft now reflects the drop (or changed otherwise): show it.
        dropped = null
        // Any draft change of the subtask list under a drag (a row added or removed, or a Move up / Move down action)
        // ends it, so a drop never applies its move to an order other than the one it previewed; the drag itself never
        // touched the draft.
        val p = preview ?: return@LaunchedEffect
        if (p.startOrder != subtaskIds) preview = null
    }

    /** The editor's viewport in the rows column's space (its top and bottom), or null before it is measured. */
    fun viewportInColumn(): Pair<Int, Int>? {
        val viewport = currentViewport() ?: return null
        val top = scrollState.value - columnInContent
        return top.roundToInt() to (top + viewport.height).roundToInt()
    }

    /** The finger at root y [rootY] in the rows column's space: scroll-content space minus the column's place in it. */
    fun fingerInColumn(rootY: Float): Float? {
        val viewport = currentViewport() ?: return null
        return rootY - viewport.top + scrollState.value - columnInContent
    }

    /**
     * The rows in [p]'s order as the column stacks them (the trailing row excluded): each row's measured height, stacked
     * with no gap from the first row's laid-out top in [p.order][ReorderPreview.order]. The rows column places its rows
     * exactly so, so these are the slots of the preview's layout even before the layout has caught up with the last
     * move; several moves in one frame (fast fingers, injected events) are judged on the right slots, and no visual
     * offset is ever measured (M4). Empty while a row is not measured yet.
     */
    fun measuredRows(p: ReorderPreview<ChecklistItemId>): List<MeasuredSlot<ChecklistItemId>> {
        val laidOut = p.order.map { id -> rowCoordinates[id]?.takeIf { it.isAttached } ?: return emptyList() }
        var top = laidOut.minOf { it.positionInParent().y.roundToInt() }
        return p.order.mapIndexed { index, id ->
            val size = laidOut[index].size.height
            MeasuredSlot(id, index, top, size).also { top += size }
        }
    }

    /** Moves the preview when the dragged row's centre crossed a measured neighbour's midpoint. */
    fun updatePreview(p: ReorderPreview<ChecklistItemId>) {
        p.fingerY = fingerInColumn(fingerRootY) ?: return
        // Until stable: previewTargetIndex passes every crossed row at once, so this runs at most twice in practice.
        repeat(p.order.size) { if (!p.update(measuredRows(p))) return }
    }

    /**
     * The lifted row's translation from its laid-out slot (draw phase). The finger is re-taken from its root position and
     * the live scroll position, so the row stays under a still finger while the editor scrolls for any reason.
     */
    fun liftTranslation(p: ReorderPreview<ChecklistItemId>): Float {
        val slot = slotOf(p.id) ?: return 0f
        val bounds = viewportInColumn() ?: return 0f
        val finger = fingerInColumn(fingerRootY) ?: p.fingerY
        return p.translation(slot.top, bounds.first, bounds.second, finger)
    }

    /** Ends [p]'s drag, keeping its row where the finger left it and easing it into its slot. */
    fun settle(p: ReorderPreview<ChecklistItemId>) {
        val slot = slotOf(p.id)
        val top = slot?.let { it.top + liftTranslation(p) }
        preview = null
        if (top == null) return
        settleTop = top
        settlingId = p.id
        scope.launch {
            settleProgress.snapTo(1f)
            settleProgress.animateTo(0f, tween(ReorderSlideMillis))
            if (settlingId == p.id) {
                settlingId = null
                dropped = null
            }
        }
    }

    fun announceMove(id: ChecklistItemId, position: Int) {
        val title = currentSubtasks.firstOrNull { it.id == id }?.title.orEmpty()
        currentOnAnnounce(PlannerText.subtaskMoved(title, position, currentSubtasks.size))
    }

    // The editor may scroll under a still finger for other reasons (the keyboard opening or closing, a bring-into-view):
    // the finger is then re-taken into the rows column's space, so the lifted row stays under it and the preview follows.
    LaunchedEffect(preview) {
        val p = preview ?: return@LaunchedEffect
        snapshotFlow { Triple(scrollState.value, columnInContent, currentViewport()?.top) }
            .drop(1)
            .collect { updatePreview(p) }
    }

    // Auto-scroll while a dragged row is near the viewport's top or bottom edge; the row stays under the finger and the
    // preview follows the rows that scroll under it (their slots do not move in the column's space, only the finger).
    // It runs a frame loop only while the finger is in an edge zone (repair DF2), so a still lifted row leaves Compose idle.
    LaunchedEffect(preview) {
        val p = preview ?: return@LaunchedEffect
        val edge = with(density) { ReorderScrollEdge.toPx() }
        val maxStep = with(density) { ReorderScrollStep.toPx() }
        runEdgeAutoScroll(
            step = {
                val viewport = currentViewport()
                if (viewport == null || !autoScrollArmed) {
                    0f
                } else {
                    edgeScrollStep(fingerRootY, viewport.top, viewport.bottom, edge, maxStep)
                }
            },
            // Scrolls only once every row is measured.
            ready = { p.matches(measuredRows(p)) },
        ) { step ->
            scrollState.scrollBy(step).also { if (it != 0f) updatePreview(p) }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A load failure shows above the Notes slot in both modes (ChecklistLoadFailedRow).
        if (editor.checklistLoadFailed) return@Column
        if (!editor.isChecklistLoaded) {
            Text(PlannerText.CHECKLIST_LOADING, style = MaterialTheme.typography.bodyMedium, color = secondary)
            return@Column
        }
        if (offersTemplates) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onOpenTemplates),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = PlannerText.USE_CHECKLIST_TEMPLATE,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        val subtasks = editor.fields.subtasks
        val active = preview
        val byId = subtasks.associateBy { it.id }
        // The preview order while a drag lasts, then the dropped order until the draft reflects it, else the draft.
        val shown = (active?.order ?: dropped)
            ?.mapNotNull { byId[it] }
            ?.takeIf { it.size == subtasks.size }
            ?: subtasks
        // The trailing row is outside the reorderable set and always last.
        val rows = shown + ChecklistDraftItem(editor.trailingSubtaskId, editor.trailingSubtaskText)
        val canReorder = enabled
        val firstError = subtasks.firstOrNull { editor.subtaskError(it.id) != null }?.id
        val focusId = firstError ?: editor.trailingSubtaskId
        val sliding = active != null || settlingId != null
        val dark = isDayflowDark()
        val slotTint = if (dark) MaterialTheme.colorScheme.surfaceVariant else SubtaskDropSlotTint
        val slotBorder = if (dark) MaterialTheme.colorScheme.outline else SubtaskDropSlotBorder
        val insertionLine = MaterialTheme.colorScheme.primary
        // Stacked with no gap: each row draws its own divider (prototype `.subinput`).
        // Invariant the reorder relies on ([measuredRows]): this column places its rows one after another with no
        // spacing or padding between them, and a row's height does not change during a drag. Adding a gap or animating
        // row heights here needs measuredRows to add it too.
        Column(
            Modifier.onPlaced { coordinates ->
                columnCoordinates.value = coordinates
                measureColumnInContent()
            },
        ) {
            rows.forEachIndexed { index, item ->
                key(item.id) {
                    val fieldFocus = remember { FocusRequester() }
                    val removeFocus = remember { FocusRequester() }
                    DisposableEffect(focusRegistry) {
                        focusRegistry.fields[item.id] = fieldFocus
                        focusRegistry.removeButtons[item.id] = removeFocus
                        onDispose {
                            // A later registration under the same id (a recreated row) is left in place.
                            focusRegistry.fields.removeIfSame(item.id, fieldFocus)
                            focusRegistry.removeButtons.removeIfSame(item.id, removeFocus)
                        }
                    }
                    val isTrailing = item.id == editor.trailingSubtaskId
                    // Every row, the trailing one included (it is recorded too).
                    DisposableEffect(Unit) {
                        onDispose {
                            rowCoordinates.remove(item.id)
                            placedTops.remove(item.id)
                        }
                    }
                    val nextId = rows.getOrNull(index + 1)?.id
                    val dragged = active?.takeIf { it.id == item.id }
                    val isDragged = dragged != null
                    val isSettling = settlingId == item.id
                    // Move up and Move down use the draft order, the one the ViewModel moves in.
                    val storedIndex = subtasks.indexOfFirst { it.id == item.id }
                    val moves = if (isTrailing || !canReorder) {
                        emptyList()
                    } else {
                        buildList<Pair<String, () -> Unit>> {
                            if (storedIndex > 0) {
                                add(PlannerText.MOVE_UP to {
                                    onMoveSubtask(item.id, storedIndex - 1)
                                    announceMove(item.id, storedIndex)
                                })
                            }
                            if (storedIndex in 0 until subtasks.lastIndex) {
                                add(PlannerText.MOVE_DOWN to {
                                    onMoveSubtask(item.id, storedIndex + 1)
                                    announceMove(item.id, storedIndex + 2)
                                })
                            }
                        }
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            // Outermost: the pure layout position, never a visual offset (M4). Recorded for the trailing
                            // row too (it may become a subtask without moving); reads exclude it by id.
                            .onPlaced { coordinates ->
                                rowCoordinates[item.id] = coordinates
                                val top = coordinates.positionInParent().y.roundToInt()
                                if (placedTops[item.id] != top) placedTops[item.id] = top
                            }
                            // The chain after onPlaced never changes shape (a row turning from trailing to subtask,
                            // or being lifted, keeps the same nodes), so the recorded coordinates stay the live ones.
                            // The neighbours slide aside; the dragged, settling and trailing rows do not.
                            .animateSlotPlacement(active = sliding && !isTrailing && !isDragged && !isSettling)
                            .zIndex(if (isDragged || isSettling) 1f else 0f),
                    ) {
                        if (isDragged) {
                            // The landing slot's tint, under the lifted row, in the row's laid-out slot (where it lands).
                            Box(
                                Modifier.matchParentSize().drawBehind {
                                    drawRoundRect(slotTint, cornerRadius = CornerRadius(8.dp.toPx()))
                                },
                            )
                        }
                        SubtaskRow(
                            item = item,
                            number = index + 1,
                            isTrailing = isTrailing,
                            isChecked = editor.isItemChecked(item.id),
                            errorText = editor.subtaskError(item.id)?.let {
                                PlannerText.inputErrorMessage(it, LocalWeekRangeFormat.current, LocalTaskDateFormat.current)
                            },
                            enabled = enabled,
                            target = target.takeIf { item.id == focusId },
                            fieldFocus = fieldFocus,
                            removeFocus = removeFocus,
                            removeTouchFocusable = focusRegistry.touchFocusableRemove == item.id,
                            onRemoveFocusChanged = { focused -> focusRegistry.onRemoveFocusChanged(item.id, focused) },
                            onNext = if (isTrailing || nextId == null) {
                                null
                            } else {
                                { focusRegistry.fields[nextId]?.requestFocusSafely() }
                            },
                            onChange = { onSubtaskChange(item.id, it) },
                            onRemove = { onRemoveSubtask(item.id) },
                            moves = moves,
                            reorderEnabled = canReorder && !isTrailing,
                            isLifted = isDragged,
                            isRaised = isDragged || isSettling,
                            liftTranslation = {
                                val p = preview
                                when {
                                    p != null && p.id == item.id -> liftTranslation(p)
                                    settlingId == item.id -> slotOf(item.id)
                                        ?.let { (settleTop - it.top) * settleProgress.value }
                                        ?: 0f
                                    else -> 0f
                                }
                            },
                            onDragStart = { rootY ->
                                val ids = currentSubtaskIds
                                val start = ids.indexOf(item.id)
                                val slot = slotOf(item.id)
                                measureColumnInContent()
                                val finger = fingerInColumn(rootY)
                                // Not while a drop is still waiting for the draft (its moves are relative to the draft).
                                if (preview == null && dropped == null && start >= 0 && slot != null && finger != null) {
                                    settlingId = null
                                    fingerRootY = rootY
                                    liftRootY = rootY
                                    autoScrollArmed = false
                                    preview = ReorderPreview(
                                        id = item.id,
                                        startOrder = ids,
                                        grabOffset = finger - slot.top,
                                        fingerY = finger,
                                        size = slot.size,
                                    )
                                    currentOnAnnounce(PlannerText.subtaskLifted(currentSubtasks[start].title, start + 1))
                                }
                            },
                            onDrag = { rootY ->
                                preview?.takeIf { it.id == item.id }?.let { p ->
                                    fingerRootY = rootY
                                    if (!autoScrollArmed && abs(rootY - liftRootY) >= with(density) { ReorderScrollArm.toPx() }) {
                                        autoScrollArmed = true
                                    }
                                    updatePreview(p)
                                }
                            },
                            onDrop = {
                                preview?.takeIf { it.id == item.id }?.let { p ->
                                    val target = p.dropTarget()
                                    if (target != null) dropped = p.order
                                    settle(p)
                                    // Exactly one draft write, and only for a changed order (AC5.2).
                                    if (target != null) {
                                        currentOnMove(p.id, target)
                                        announceMove(p.id, target + 1)
                                    }
                                }
                            },
                            // A second pointer, a cancelled pointer or disposal: the draft was never touched, so the start
                            // order shows again and the row eases back into its slot (AC-TA36).
                            onDragCancel = {
                                preview?.takeIf { it.id == item.id }?.let { p -> settle(p) }
                            },
                        )
                        if (isDragged) {
                            // The landing slot's dashed border (2 dp, 8 dp corners) and its 3 dp primary insertion line
                            // along the top edge, drawn above the lifted row so they stay visible however it covers them.
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .testTag(PlannerTestTags.SUBTASK_DROP_SLOT)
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
        if (editor.showsAllCheckedNotice) ChecklistNotice(PlannerText.ALL_CHECKED_NOTICE)
    }
}

/** How close to the editor viewport's top or bottom a dragged row's finger starts the auto-scroll. */
private val ReorderScrollEdge = 56.dp

/** The fastest auto-scroll step per frame, reached at the viewport's edge. */
private val ReorderScrollStep = 12.dp

/** How far the finger must move after the lift before the edge auto-scroll may start (about the touch slop). */
private val ReorderScrollArm = 8.dp

/** The lifted handle's circle in the light theme (prototype flow 5, `#E0CDD8`). */
private val HandleLiftedCircle = Color(0xFFE0CDD8)

/** The peak scale of the lift pulse. */
private const val LiftPulseScale = 1.03f

/** The lift pulse's length (prototype flow 5: 180 ms). */
private const val LiftPulseMillis = 180

/** The rows column's last layout coordinates (not observable: read in callbacks only). */
private class CoordinatesHolder {
    var value: LayoutCoordinates? = null
}

/** The landing slot's tint and dashed border in the light theme (prototype `.dropslot`, as for categories). */
private val SubtaskDropSlotTint = Color(0xFFF5EEF2)
private val SubtaskDropSlotBorder = Color(0xFFB99AAB)

/**
 * One compact inline subtask row (prototype `.subinput`, F2): a borderless single-line field at least 48 dp high with a
 * leading marker (a small ring, or a check mark for a checked stored subtask, whose ticks are made on the details
 * page). A subtask row has a hairline divider under it (red with an error, focused or not) and a light tint while
 * focused; the trailing row is a filled, rounded "Add subtask" field. The field carries "Subtask N" as its accessible
 * hint and Next moves on: [onNext] (a subtask row) or the default (the trailing row, [onNext] null). [target] is set on
 * the row Save focuses. A subtask row ends with its trash button ([onRemove]). It takes focus in touch mode only while
 * [removeTouchFocusable] (focus is being moved to it after a removal or Undo, [removeFocus]) and until focus leaves it
 * ([onRemoveFocusChanged]), so the trailing field's default Next never lands on it; keyboard, D-pad and TalkBack reach
 * it as any button. [fieldFocus] is the field's own focus target.
 */
@Composable
private fun SubtaskRow(
    item: ChecklistDraftItem,
    number: Int,
    isTrailing: Boolean,
    isChecked: Boolean,
    errorText: String?,
    enabled: Boolean,
    target: FieldTarget?,
    fieldFocus: FocusRequester,
    removeFocus: FocusRequester,
    removeTouchFocusable: Boolean,
    onRemoveFocusChanged: (Boolean) -> Unit,
    onNext: (() -> Unit)?,
    onChange: (String) -> Unit,
    onRemove: () -> Unit,
    moves: List<Pair<String, () -> Unit>>,
    reorderEnabled: Boolean,
    isLifted: Boolean,
    isRaised: Boolean,
    liftTranslation: () -> Float,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDrop: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val label = PlannerText.subtaskLabel(number)
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val isFocused by interaction.collectIsFocusedAsState()
    val divider = if (errorText != null) colors.error else colors.outlineVariant
    // A subtask row always keeps its divider, so an error's red line stays while the row is focused (R5); the focus
    // tint is drawn under it.
    val rowStyle = if (isTrailing) {
        Modifier.padding(top = 4.dp).background(colors.surfaceVariant.copy(alpha = 0.6f), ItemFieldShape)
    } else {
        Modifier
            .then(if (isFocused) Modifier.background(colors.primary.copy(alpha = 0.06f), ItemFieldShape) else Modifier)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawLine(divider, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), stroke)
            }
    }
    val moveActions = moves.map { (text, action) ->
        CustomAccessibilityAction(text) {
            action()
            true
        }
    }
    // The lift's scale pulse (post-v2 smoke fixes AC5.3, prototype flow 5): 1 to 1.03 and back over 180 ms.
    val pulse = remember { Animatable(1f) }
    LaunchedEffect(isLifted) {
        if (isLifted) {
            pulse.animateTo(LiftPulseScale, tween(LiftPulseMillis / 2))
            pulse.animateTo(1f, tween(LiftPulseMillis / 2))
        } else {
            pulse.snapTo(1f)
        }
    }
    // The lifted and the settling row (AC-TA30): raised, on the surface-variant colour, under the finger or easing into
    // its slot ([liftTranslation], read in the draw phase only). The caller draws it above its neighbours.
    val lift = if (isRaised) {
        Modifier
            .graphicsLayer {
                translationY = liftTranslation()
                scaleX = pulse.value
                scaleY = pulse.value
                shadowElevation = 6.dp.toPx()
                shape = ItemFieldShape
                clip = false
            }
            .background(colors.surfaceVariant, ItemFieldShape)
    } else {
        Modifier
    }
    Column(
        Modifier
            .fillMaxWidth()
            .then(lift),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(rowStyle)
                .padding(start = 12.dp, end = if (isTrailing) 12.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isChecked) {
                Icon(
                    imageVector = PlannerIcons.Check,
                    contentDescription = PlannerText.CHECKED,
                    tint = colors.primary,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Box(
                    Modifier
                        .padding(horizontal = 5.dp)
                        .size(8.dp)
                        .border(1.5.dp, if (isTrailing) colors.outlineVariant else colors.outline, CircleShape),
                )
            }
            // The value overload, as the OutlinedTextField it replaces uses: the shared ViewModel owns each title as a
            // String, and a TextFieldState mirror would need a two-way sync that could race the IME (Compose 1.13
            // deprecates this overload in favour of TextFieldState).
            @Suppress("DEPRECATION")
            BasicTextField(
                value = item.title,
                onValueChange = onChange,
                readOnly = !enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = sentenceKeyboard(ImeAction.Next),
                keyboardActions = if (onNext != null) KeyboardActions(onNext = { onNext() }) else KeyboardActions.Default,
                interactionSource = interaction,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
                    .focusRequester(fieldFocus)
                    .then(
                        if (target != null) {
                            Modifier.focusRequester(target.focus).bringIntoViewRequester(target.view)
                        } else {
                            Modifier
                        },
                    )
                    .semantics {
                        hintText = label
                        if (errorText != null) error(errorText)
                        if (moveActions.isNotEmpty()) customActions = moveActions
                    },
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                        if (isTrailing && item.title.isEmpty()) {
                            Text(PlannerText.ADD_SUBTASK, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                        }
                        field()
                    }
                },
            )
            if (!isTrailing) {
                // The reorder handle (AC-TA30, AC-TA35): a dedicated, held drag target named "Reorder {title}", with
                // Move up and Move down as its accessibility actions. Lifted, it turns primary on a tinted circle and
                // carries [ReorderLifted] (post-v2 smoke fixes AC5.3).
                val liftedCircle = if (isDayflowDark()) colors.primary.copy(alpha = 0.24f) else HandleLiftedCircle
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .testTag(PlannerTestTags.subtaskHandle(item.id))
                        .heldReorderHandle(
                            enabled = reorderEnabled,
                            onStart = onDragStart,
                            onDrag = onDrag,
                            onDrop = onDrop,
                            onCancel = onDragCancel,
                        )
                        .semantics {
                            contentDescription = PlannerText.reorderSubtaskLabel(item.title, number)
                            reorderLifted = isLifted
                            if (moveActions.isNotEmpty()) customActions = moveActions
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isLifted) Box(Modifier.size(36.dp).background(liftedCircle, CircleShape))
                    Icon(
                        imageVector = PlannerIcons.DragIndicator,
                        contentDescription = null,
                        tint = when {
                            isLifted -> colors.primary
                            reorderEnabled -> colors.onSurfaceVariant
                            else -> colors.onSurface.copy(alpha = 0.38f)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onRemove,
                    enabled = enabled,
                    modifier = Modifier
                        .size(48.dp)
                        .focusRequester(removeFocus)
                        .then(if (removeTouchFocusable) Modifier.focusProperties { canFocus = true } else Modifier)
                        .onFocusChanged { onRemoveFocusChanged(it.isFocused) }
                        .testTag(PlannerTestTags.subtaskRemove(item.id)),
                ) {
                    Icon(
                        imageVector = PlannerIcons.Delete,
                        contentDescription = PlannerText.removeSubtaskLabel(item.title, number),
                        tint = if (enabled) colors.error else colors.onSurface.copy(alpha = 0.38f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier
                    .padding(start = 12.dp, top = 4.dp, bottom = 4.dp)
                    .then(if (target != null) Modifier.bringIntoViewRequester(target.error) else Modifier),
            )
        }
    }
}

/**
 * The focus targets of the editor's subtask rows, by row id: each row's text field and trash button. Rows register
 * while composed; the screen reads them to move focus after a removal or Undo (AC-TF57, AC-TF58), and a row's Next
 * reads the next row's field.
 */
internal class SubtaskFocusRegistry {
    val fields: MutableMap<ChecklistItemId, FocusRequester> = mutableMapOf()
    val removeButtons: MutableMap<ChecklistItemId, FocusRequester> = mutableMapOf()

    /**
     * The one trash button that may take focus in touch mode: set while focus is moved to it and kept until focus
     * leaves it, so IME Next (which only reaches touch-focusable targets) never lands on a trash button otherwise.
     */
    var touchFocusableRemove: ChecklistItemId? by mutableStateOf(null)

    /** Like [touchFocusableRemove], for the "Subtask removed" bar's Undo. */
    var undoTouchFocusable: Boolean by mutableStateOf(false)

    /** The trash button that has focus now, or null. */
    var focusedRemove: ChecklistItemId? = null
        private set

    /** Whether Undo has focus now. */
    var undoFocused: Boolean = false
        private set

    /** Records trash button [id]'s focus; leaving it ends its touch focusability. */
    fun onRemoveFocusChanged(id: ChecklistItemId, focused: Boolean) {
        if (focused) {
            focusedRemove = id
        } else if (focusedRemove == id) {
            focusedRemove = null
            if (touchFocusableRemove == id) touchFocusableRemove = null
        }
    }

    /** Records Undo's focus; leaving it ends its touch focusability. */
    fun onUndoFocusChanged(focused: Boolean) {
        if (undoFocused && !focused) undoTouchFocusable = false
        undoFocused = focused
    }
}

/** Removes [key] only while it still maps to [value]. */
private fun MutableMap<ChecklistItemId, FocusRequester>.removeIfSame(key: ChecklistItemId, value: FocusRequester) {
    if (this[key] === value) remove(key)
}

/** Requests focus, ignoring a target that is no longer attached (its row left the composition meanwhile). */
internal fun FocusRequester.requestFocusSafely() {
    try {
        requestFocus()
    } catch (e: IllegalStateException) {
        // Not attached: nothing to focus.
    }
}

/** An editor notice (I3) on the neutral surface, announced politely. */
@Composable
private fun ChecklistNotice(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
    }
}

@Composable
internal fun checkboxColors() = CheckboxDefaults.colors(
    checkedColor = MaterialTheme.colorScheme.primary,
    uncheckedColor = MaterialTheme.colorScheme.outline,
    checkmarkColor = MaterialTheme.colorScheme.onPrimary,
)
