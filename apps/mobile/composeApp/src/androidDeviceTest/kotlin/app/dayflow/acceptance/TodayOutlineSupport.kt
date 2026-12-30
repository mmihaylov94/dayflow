package app.dayflow.acceptance

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * What the week picker draws for one week row, read from the screen: today's outline has no semantics (the row is one
 * node), so tests find it by its pixels. [screen] is the row's bounds on the screen; [pixels] is that part of it.
 */
class WeekRowImage(private val pixels: Bitmap, val screen: Rect) {
    val width get() = pixels.width
    val height get() = pixels.height

    /** The left and right edge of day column [day] (0 is Monday) in row pixels: the week number is 1.15 columns wide. */
    fun column(day: Int): ClosedFloatingPointRange<Float> {
        val unit = width / WEEK_COLUMNS
        val left = unit * (WEEK_COLUMNS - 7 + day)
        return left..left + unit
    }

    fun columnCentre(day: Int): Offset = column(day).let { Offset((it.start + it.endInclusive) / 2, height / 2f) }

    /** The share (0 to 1) of a [diameter] px circle's line, [lineWidth] px wide, around [day]'s number drawn in [color]. */
    fun outlineShare(day: Int, diameter: Float, lineWidth: Float, color: Color): Float {
        val centre = columnCentre(day)
        val radius = (diameter - lineWidth) / 2
        val hits = (0 until OUTLINE_SAMPLES).count { step ->
            val angle = 2 * PI * step / OUTLINE_SAMPLES
            val x = (centre.x + radius * cos(angle)).toInt().coerceIn(0, width - 1)
            val y = (centre.y + radius * sin(angle)).toInt().coerceIn(0, height - 1)
            isNear(pixels.getPixel(x, y), color.toArgb())
        }
        return hits / OUTLINE_SAMPLES.toFloat()
    }

    /** The pixels, as centre points in row pixels, that differ from [other]'s, which must have this image's size. */
    fun differencesFrom(other: WeekRowImage): List<Offset> {
        check(width == other.width && height == other.height) { "the rows differ in size: $screen and ${other.screen}" }
        return buildList {
            for (y in 0 until height) for (x in 0 until width) {
                if (!isNear(pixels.getPixel(x, y), other.pixels.getPixel(x, y))) add(Offset(x + 0.5f, y + 0.5f))
            }
        }
    }

    fun sameAs(other: WeekRowImage): Boolean = screen == other.screen && pixels.sameAs(other.pixels)

    private fun isNear(a: Int, b: Int): Boolean =
        listOf(16, 8, 0).all { shift -> abs((a shr shift and 0xFF) - (b shr shift and 0xFF)) <= COLOR_TOLERANCE }

    private companion object {
        const val WEEK_COLUMNS = 8.15f
        const val OUTLINE_SAMPLES = 72
        const val COLOR_TOLERANCE = 40
    }
}

/** The distance of this point from [centre] in pixels. */
fun Offset.distanceTo(centre: Offset): Float = hypot(x - centre.x, y - centre.y)

/** Photographs this week row once Compose is idle and two pictures in a row agree. The row must be on the screen. */
fun SemanticsNodeInteraction.weekRowImage(rule: ComposeTestRule, timeoutMs: Long = 5_000): WeekRowImage {
    rule.waitForIdle()
    val start = SystemClock.uptimeMillis()
    var last: WeekRowImage? = null
    while (true) {
        SystemClock.sleep(150)
        val image = photograph(screenBounds())
        if (last != null && image.sameAs(last)) return image
        if (SystemClock.uptimeMillis() - start > timeoutMs) throw AssertionError("the week row kept changing for $timeoutMs ms")
        last = image
    }
}

private fun photograph(bounds: Rect): WeekRowImage {
    val screen = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()) { "no screenshot" }
    val left = bounds.left.toInt()
    val top = bounds.top.toInt()
    val width = bounds.width.toInt()
    val height = bounds.height.toInt()
    if (left < 0 || top < 0 || left + width > screen.width || top + height > screen.height) {
        throw AssertionError("the week row $bounds is not on the ${screen.width} x ${screen.height} screen")
    }
    return WeekRowImage(Bitmap.createBitmap(screen.copy(Bitmap.Config.ARGB_8888, false), left, top, width, height), bounds)
}
