package app.dayflow.planner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.task.WeekStart

/**
 * The week chooser: [title] ("Move to week", or Lists' "Schedule in week"), "This week" and "Next week" chips,
 * previous/next arrows around the chosen [week] (any week can be chosen) and a full-width button reading [confirmText].
 * A horizontal swipe on the week row moves [week] by one week like the arrows (AC-TF53).
 * Used by a Backlog task's Schedule, the review's "Move N to…" and a list item's "Schedule as task". Dismissing it by
 * scrim, swipe or Back calls [onDismiss]; while [isBusy] it stays open and ignores input. Stateless.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekChooserSheet(
    week: WeekStart,
    isBusy: Boolean,
    title: String,
    confirmText: String,
    currentWeek: WeekStart,
    onPreviousWeek: () -> Unit,
    onNextWeek: () -> Unit,
    onSelectWeek: (WeekStart) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ranges = LocalWeekRangeFormat.current
    val isMoving by rememberUpdatedState(isBusy)
    val enabled = !isBusy
    // The claimed week drag's direction (+1 next, -1 previous, 0 none) tints the matching arrow.
    var turn by remember { mutableIntStateOf(0) }
    // The sheet's window has its own second-pointer guard (F001 G2), provided into the sheet (CompositionLocals reach
    // it). The window hook covers real input in the whole sheet window, backdrop, strip and insets included (F002).
    // The Compose guard nodes on the drag handle and on the content (which also takes the bottom inset padding) remain
    // for Compose test injection and as a fallback; see ShortcutGestureGuard for why not on the sheet's `modifier`.
    val gestureGuard = rememberShortcutGestureGuard()
    CompositionLocalProvider(LocalShortcutGestureGuard provides gestureGuard) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(
                skipPartiallyExpanded = true,
                confirmValueChange = { it != SheetValue.Hidden || !isMoving },
            ),
            dragHandle = { GuardedDragHandle(gestureGuard) },
            contentWindowInsets = { sheetTopInsets() },
        ) {
            InstallWindowGestureGuard(gestureGuard)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shortcutGestureGuard(gestureGuard)
                    .windowInsetsPadding(sheetBottomInsets())
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
                )
                FlowRow(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = week == currentWeek,
                        onClick = { onSelectWeek(currentWeek) },
                        label = { Text(PlannerText.THIS_WEEK) },
                        enabled = enabled,
                    )
                    FilterChip(
                        selected = week == currentWeek.next(),
                        onClick = { onSelectWeek(currentWeek.next()) },
                        label = { Text(PlannerText.NEXT_WEEK) },
                        enabled = enabled,
                    )
                }
                // The week row: a horizontal swipe moves the chosen week by one (left: next), applied only by the
                // confirm button; ignored while a move runs (AC-TF53).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PlannerTestTags.CHOOSER_WEEK_AREA)
                        .periodSwipe(enabled = enabled, onTurn = { turn = it }) { step ->
                            if (step > 0) onNextWeek() else onPreviousWeek()
                        }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SwipeArrowButton(
                        icon = PlannerIcons.ChevronLeft,
                        contentDescription = PlannerText.PREVIOUS_WEEK_LABEL,
                        highlighted = turn < 0,
                        highlightColor = MaterialTheme.colorScheme.surfaceVariant,
                        onClick = onPreviousWeek,
                        enabled = enabled,
                    )
                    Text(
                        text = ranges.formatForDisplay(week),
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = ranges.describe(week) },
                    )
                    SwipeArrowButton(
                        icon = PlannerIcons.ChevronRight,
                        contentDescription = PlannerText.NEXT_WEEK_LABEL,
                        highlighted = turn > 0,
                        highlightColor = MaterialTheme.colorScheme.surfaceVariant,
                        onClick = onNextWeek,
                        enabled = enabled,
                    )
                }
                Button(
                    onClick = onConfirm,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 48.dp),
                ) { Text(confirmText) }
            }
        }
    }
}
