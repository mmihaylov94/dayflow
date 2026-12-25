package app.dayflow.planner

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** How far, as a share of the row width, a drag must be when released to trigger its action. */
internal const val SWIPE_THRESHOLD = 0.4f

/** Below this share of the row width the threshold haptic and pulse re-arm (hysteresis against finger jitter). */
internal const val SWIPE_REARM = 0.35f

/** How long the activated colour takes to cross-fade in or out. */
private const val SwipeColorMillis = 150

/** Each half of the activation pulse (1 to 1.15 and back). */
private const val SwipePulseHalfMillis = 75

/** The activation pulse's peak icon scale. */
private const val SwipePulseScale = 1.15f

/** The colour of the activated reveal over the surface-variant reveal. */
private const val SwipeActivatedAlpha = 0.12f

/** A swipe action a release triggers. */
internal enum class SwipeAction { LEFT, RIGHT }

/**
 * The action a release at [position] (px, negative to the left) of a row [width] px wide triggers: past 40% of the
 * width to the left [SwipeAction.LEFT], to the right [SwipeAction.RIGHT], otherwise none. Only the position counts, not
 * the fling speed. Pure.
 */
internal fun swipeReleaseAction(position: Float, width: Float): SwipeAction? {
    if (width <= 0f) return null
    val threshold = width * SWIPE_THRESHOLD
    return when {
        position <= -threshold -> SwipeAction.LEFT
        position >= threshold -> SwipeAction.RIGHT
        else -> null
    }
}

/** Whether a row [width] px wide at [offset] px is past the release threshold: exactly the release rule. Pure. */
internal fun isPastSwipeThreshold(offset: Float, width: Float): Boolean = swipeReleaseAction(offset, width) != null

/**
 * The haptic latch after a drag moves the row to [offset] px of [width] px, from [armed] (already activated): it turns
 * on at 40% of the width either way and off only below 35%, so small finger movements around the threshold do not
 * repeat the haptic and the pulse. Entering the on state (false to true) is the one moment they fire. Pure.
 */
internal fun nextSwipeActivation(offset: Float, width: Float, armed: Boolean): Boolean {
    if (width <= 0f) return false
    val share = abs(offset) / width
    return when {
        share >= SWIPE_THRESHOLD -> true
        share < SWIPE_REARM -> false
        else -> armed
    }
}

/**
 * Whether the haptic latch [armed] carries over a move from [previous] to [next] px: not when the row crosses to the
 * other side of rest (the sign changes), so each side's threshold is entered on its own. Pure.
 */
internal fun swipeLatchCarried(previous: Float, next: Float, armed: Boolean): Boolean =
    armed && (previous == 0f || next == 0f || previous.sign == next.sign)

/**
 * A row that can be dragged sideways to trigger an action. Only the position at release counts: past 40% of the row
 * width to the left calls [onSwipeLeft], past 40% to the right calls [onSwipeRight], and fling speed is ignored. The
 * action runs at release, then the row springs back to rest; it never settles off-screen. A cancelled drag only springs
 * back. Each gesture triggers at most one action.
 *
 * Feedback (V2.1 swipe feedback, AC4.2): the reveal behind the row grows with the finger, in the surface-variant colour,
 * cross-fading to a light error (left, delete) or primary (right) tint while the row is past the threshold, which is
 * exactly when a release would act. The decorative trash icon (left drag, at the end) or [swipeRightIcon] (right drag,
 * at the start) fades and grows in with the drag's progress to the threshold. Entering the activated state pulses the
 * icon once and gives one [HapticFeedbackType.GestureThresholdActivate] haptic (the platform's, so it follows the
 * system touch-feedback setting); they re-arm only once the row is back below 35%, and the return never fires them.
 *
 * Directions are physical in every layout direction. The drag starts only after horizontal touch slop, so taps reach
 * the content and vertical drags reach the enclosing list. While [enabled] is false the drag is off and the row returns
 * to rest. The offset is read only in layout, placement and draw lambdas, so dragging does not recompose the row.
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
    val pulse = remember { Animatable(1f) }
    var width by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    // Only the reveal's direction and whether it is past the threshold are read during composition.
    val direction by remember { derivedStateOf { offset.value.sign } }
    val pastThreshold by remember { derivedStateOf { isPastSwipeThreshold(offset.value, width) } }
    // The gesture outlives recompositions (it restarts only when [enabled] changes), so it calls the latest actions.
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)
    val currentHaptic by rememberUpdatedState(haptic)

    fun springBack() {
        scope.launch { offset.animateTo(0f, SwipeReturnSpec) }
    }

    LaunchedEffect(enabled) {
        // The return runs in [scope], not in this effect: a swipe's action can disable the row (cancelling the
        // release's own return through the Animatable's mutex) and re-enable it moments later, which restarts the
        // effect and would cancel a return still running, leaving the row off rest. Only a new drag may cancel it.
        if (!enabled) springBack()
    }

    val colors = MaterialTheme.colorScheme
    val activated = if (direction < 0f) colors.error else colors.primary
    // Kept as a State and read only when drawing, so the cross-fade redraws the reveal without recomposing the row.
    val revealColor = animateColorAsState(
        targetValue = if (pastThreshold) {
            activated.copy(alpha = SwipeActivatedAlpha).compositeOver(colors.surfaceVariant)
        } else {
            colors.surfaceVariant
        },
        animationSpec = tween(SwipeColorMillis),
        label = "swipeReveal",
    )

    Box(
        modifier = modifier
            .onSizeChanged {
                width = it.width.toFloat()
                offset.updateBounds(-width, width)
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                // Per gesture: whether its action ran, and the haptic latch.
                var fired = false
                var armed = false
                // Release decides by position; a cancelled gesture (another handler or the system took the pointer)
                // only returns the row, so an abandoned drag never triggers an action.
                detectHorizontalDragGestures(
                    onDragStart = {
                        fired = false
                        armed = false
                    },
                    onDragEnd = {
                        armed = false
                        if (!fired) {
                            fired = true
                            when (swipeReleaseAction(offset.value, width)) {
                                SwipeAction.LEFT -> currentOnSwipeLeft()
                                SwipeAction.RIGHT -> currentOnSwipeRight()
                                null -> Unit
                            }
                        }
                        springBack()
                    },
                    onDragCancel = {
                        armed = false
                        fired = true
                        springBack()
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val previous = offset.value
                        val next = (previous + dragAmount).coerceIn(-width, width)
                        // Undispatched, so each delta is applied before the next event and before the release is
                        // decided; a delta applied after release would cancel the return animation and leave the row
                        // off rest. A new drag's first delta cancels a running return animation.
                        scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(next) }
                        // Crossing to the other side ends the latch, so the other side's threshold gives its own
                        // haptic even when one event jumps from past one threshold to past the other.
                        val carried = swipeLatchCarried(previous, next, armed)
                        val nowArmed = nextSwipeActivation(next, width, carried)
                        if (nowArmed && !carried) {
                            currentHaptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            scope.launch {
                                pulse.animateTo(SwipePulseScale, tween(SwipePulseHalfMillis))
                                pulse.animateTo(1f, tween(SwipePulseHalfMillis))
                            }
                        }
                        armed = nowArmed
                    },
                )
            },
    ) {
        if (direction != 0f) {
            // The reveal: as wide as the drag, on the revealed side (its width is set in the layout phase).
            Box(
                Modifier
                    .matchParentSize()
                    .layout { measurable, constraints ->
                        val full = constraints.maxWidth
                        val revealed = abs(offset.value).roundToInt().coerceIn(0, full)
                        val placeable = measurable.measure(Constraints.fixed(revealed, constraints.maxHeight))
                        layout(full, constraints.maxHeight) {
                            placeable.place(if (offset.value < 0f) full - revealed else 0, 0)
                        }
                    }
                    .drawBehind { drawRect(revealColor.value) },
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .padding(horizontal = 16.dp),
            ) {
                val iconFeedback = Modifier.graphicsLayer {
                    val threshold = width * SWIPE_THRESHOLD
                    val progress = if (threshold > 0f) (abs(offset.value) / threshold).coerceIn(0f, 1f) else 0f
                    val scale = (0.8f + 0.2f * progress) * pulse.value
                    alpha = progress
                    scaleX = scale
                    scaleY = scale
                }
                if (direction < 0f) {
                    Icon(
                        imageVector = PlannerIcons.Delete,
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.align(Alignment.CenterEnd).then(iconFeedback),
                    )
                } else {
                    Icon(
                        imageVector = swipeRightIcon,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.align(Alignment.CenterStart).then(iconFeedback),
                    )
                }
            }
        }
        // Opaque in the list panel's surface colour, so the reveal shows only beside the sliding content. The offset is
        // absolute (never mirrored), matching the physical drag amounts.
        Box(
            Modifier
                .absoluteOffset { IntOffset(offset.value.roundToInt(), 0) }
                .background(colors.surface),
        ) {
            content()
        }
    }
}

/** The row's return to rest: a short spring without bounce. */
private val SwipeReturnSpec = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
