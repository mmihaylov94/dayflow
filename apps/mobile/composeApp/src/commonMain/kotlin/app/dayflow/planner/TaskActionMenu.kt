package app.dayflow.planner

import androidx.compose.ui.composed
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

// The task and subtask long-press menus (V2 section 2, AC-TA1 to AC-TA7, AC-TA14, AC-TA21; prototype `rowMenu`).

/** One menu entry: its [label], leading [icon], whether it is [destructive] (error colour) and its [action]. */
internal class MenuEntry(val label: String, val icon: ImageVector, val destructive: Boolean = false, val action: () -> Unit)

/**
 * The open state and anchor of a row's long-press menu. Kept with `remember`, never saved, so a menu never survives
 * recreation (AC-TA7, m6). [open] anchors it at the press point (a touch long press) or at the row's start (an
 * accessibility or keyboard long click).
 */
internal class RowMenuState {
    var isOpen by mutableStateOf(false)
        private set

    /** The press point in the anchor's coordinates, or null to open below the anchor's start. */
    var anchor by mutableStateOf<Offset?>(null)
        private set

    /** The anchor's height in px, so a press point can be turned into the menu's offset from its bottom. */
    var anchorHeight by mutableIntStateOf(0)

    fun open(at: Offset?) {
        anchor = at
        isOpen = true
    }

    fun close() {
        isOpen = false
    }
}

/**
 * Makes this node a row body that a tap opens and a long press (or the "Show …" long-click action) opens a menu on:
 * `combinedClickable` with [onClickLabel] and [onLongClickLabel] plus the [longPressArbiter] (plan section 6, M4). The
 * long click asks the [latch] whether the gesture may open the menu (no movement past the slop, no second pointer),
 * then gives the long-press haptic for a touch and opens [menu] at the press point. With [actions] null (the row is
 * pending, or has no menu) only the click remains. [customActions] are the row's accessibility alternatives (AC-TA5,
 * AC-TA21); [role] keeps a checkbox row's role (M4).
 */
internal fun Modifier.longPressMenuTarget(
    menu: RowMenuState,
    enabled: Boolean,
    onClickLabel: String?,
    onLongClickLabel: String,
    hasMenu: Boolean,
    customActions: List<Pair<String, () -> Unit>>,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val latch = remember { LongPressLatch() }
    val haptic = LocalHapticFeedback.current
    val withMenu = hasMenu && enabled
    Modifier
        .onSizeChanged { menu.anchorHeight = it.height }
        .then(if (withMenu) Modifier.longPressArbiter(latch) else Modifier)
        .combinedClickable(
            enabled = enabled,
            onClickLabel = onClickLabel,
            role = role,
            onLongClickLabel = if (withMenu) onLongClickLabel else null,
            onLongClick = if (withMenu) {
                {
                    if (latch.tryFire()) {
                        val touch = latch.isTouch
                        if (touch) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu.open(if (touch) latch.downPosition else null)
                    }
                }
            } else {
                null
            },
            hapticFeedbackEnabled = false,
            onClick = onClick,
        )
        .semantics {
            if (withMenu) {
                this.customActions = customActions.map { (label, action) ->
                    CustomAccessibilityAction(label) {
                        action()
                        true
                    }
                }
            }
        }
}

/**
 * The anchored long-press menu of a row (a Material3 `DropdownMenu`, styled like the Lists row menu, P-31): each item at
 * least 48 dp with a leading icon, the destructive one in the error colour. Tapping outside or Back closes it and does
 * nothing else (AC-TA4). Place it inside the row body that [state] measures. Choosing an item closes the menu first.
 * [label] names the menu for accessibility ("Task actions for …").
 */
@Composable
internal fun RowActionMenu(state: RowMenuState, label: String, testTag: String, entries: List<MenuEntry>) {
    val density = LocalDensity.current
    val anchor = state.anchor
    val offset = if (anchor == null) {
        DpOffset(16.dp, 0.dp)
    } else {
        with(density) { DpOffset(anchor.x.toDp(), (anchor.y - state.anchorHeight).toDp()) }
    }
    DropdownMenu(
        expanded = state.isOpen,
        onDismissRequest = state::close,
        offset = offset,
        modifier = Modifier.testTag(testTag).semantics { paneTitle = label },
    ) {
        entries.forEach { entry ->
            val color = if (entry.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            DropdownMenuItem(
                text = { Text(entry.label) },
                leadingIcon = { Icon(entry.icon, contentDescription = null) },
                colors = MenuDefaults.itemColors(
                    textColor = color,
                    leadingIconColor = if (entry.destructive) color else MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                onClick = {
                    state.close()
                    entry.action()
                },
            )
        }
    }
}

/** The task menu's entries (AC-TA1): Clone and Delete. */
internal fun taskMenuEntries(onClone: () -> Unit, onDelete: () -> Unit): List<MenuEntry> = listOf(
    MenuEntry(PlannerText.CLONE, PlannerIcons.ContentCopy, action = onClone),
    MenuEntry(PlannerText.DELETE, PlannerIcons.Delete, destructive = true, action = onDelete),
)

/** The details subtask menu's entries (AC-TA14): Clone, Convert to task and Delete. */
internal fun subtaskMenuEntries(onClone: () -> Unit, onConvert: () -> Unit, onDelete: () -> Unit): List<MenuEntry> = listOf(
    MenuEntry(PlannerText.CLONE, PlannerIcons.ContentCopy, action = onClone),
    MenuEntry(PlannerText.CONVERT_TO_TASK, PlannerIcons.NorthEast, action = onConvert),
    MenuEntry(PlannerText.DELETE, PlannerIcons.Delete, destructive = true, action = onDelete),
)

/** A task row's menu callbacks (Weekly, the overview and the Backlog). */
internal class TaskRowActions(val onClone: (app.dayflow.task.Task) -> Unit, val onDelete: (app.dayflow.task.Task) -> Unit)
