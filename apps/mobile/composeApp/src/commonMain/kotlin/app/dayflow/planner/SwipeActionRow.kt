package app.dayflow.planner

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** How far, as a share of the row width, a drag must be when released to trigger its action. */
private const val SWIPE_THRESHOLD = 0.4f

/**
 * A row that can be dragged sideways to trigger an action. Only the position at release counts: past 40% of the row
 * width to the left calls [onSwipeLeft], past 40% to the right calls [onSwipeRight], and fling speed is ignored. The
 * action runs at release, then the row always slides back to rest; it never settles off-screen. A cancelled drag only
 * slides back. While dragging, a decorative trash icon shows at the end for a left drag and [swipeRightIcon] at the
 * start for a right drag.
 *
 * Directions are physical in every layout direction. The drag starts only after horizontal touch slop, so taps reach
 * the content and vertical drags reach the enclosing list. While [enabled] is false the drag is off and the row returns
 * to rest.
 */
@Composable
internal fun SwipeActionRow(
    enabled: Boolean,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    swipeRightIcon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    // Only the reveal's direction is read during composition, so dragging does not recompose every frame.
    val direction by remember { derivedStateOf { offset.value.sign } }
    // The gesture outlives recompositions (it restarts only when [enabled] changes), so it calls the latest actions.
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)

    LaunchedEffect(enabled) {
        // The return runs in [scope], not in this effect: a swipe's action can disable the row (cancelling the
        // release's own return through the Animatable's mutex) and re-enable it moments later, which restarts the
        // effect and would cancel a return still running, leaving the row off rest. Only a new drag may cancel it.
        if (!enabled) scope.launch { offset.animateTo(0f) }
    }

    Box(
        modifier = modifier
            .onSizeChanged {
                width = it.width.toFloat()
                offset.updateBounds(-width, width)
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                // Release decides by position; a cancelled gesture (another handler or the system took the pointer)
                // only returns the row, so an abandoned drag never triggers an action.
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val position = offset.value
                        val threshold = width * SWIPE_THRESHOLD
                        if (width > 0f) {
                            when {
                                position <= -threshold -> currentOnSwipeLeft()
                                position >= threshold -> currentOnSwipeRight()
                            }
                        }
                        scope.launch { offset.animateTo(0f) }
                    },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        // Undispatched, so each delta is applied before the next event and before the release is
                        // decided; a delta applied after release would cancel the return animation and leave the row
                        // off rest. A new drag's first delta cancels a running return animation.
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(offset.value + dragAmount) }
                    },
                )
            },
    ) {
        if (direction != 0f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 16.dp),
            ) {
                if (direction < 0f) {
                    Icon(
                        imageVector = PlannerIcons.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                } else {
                    Icon(
                        imageVector = swipeRightIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                }
            }
        }
        // Opaque in the screen's background colour, so the reveal shows only beside the sliding content. The offset is
        // absolute (never mirrored), matching the physical drag amounts.
        Box(
            Modifier
                .absoluteOffset { IntOffset(offset.value.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.background),
        ) {
            content()
        }
    }
}
