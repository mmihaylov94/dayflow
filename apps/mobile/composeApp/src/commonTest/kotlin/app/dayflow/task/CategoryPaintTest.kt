package app.dayflow.task

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The two kinds of category color (D-220): how each is stored and read, what a user may type, and the mixer's numbers. */
class CategoryPaintTest {

    @Test
    fun aNamedColorIsStoredByItsNameAndACustomOneAsItsCode() {
        CategoryColor.entries.forEach { color ->
            assertEquals(color.key, color.paint.key)
            assertEquals(CategoryPaint.Named(color), CategoryPaint.knownOrNull(color.key))
        }
        mapOf(0x000000 to "#000000", 0x00000A to "#00000A", 0x3A7BD5 to "#3A7BD5", 0xFFFFFF to "#FFFFFF").forEach { (rgb, key) ->
            assertEquals(key, CategoryPaint.Custom(rgb).key)
            assertEquals(CategoryPaint.Custom(rgb), CategoryPaint.parse(key))
        }
        listOf(-1, 0x1000000).forEach { assertFailsWith<IllegalArgumentException> { CategoryPaint.Custom(it) } }
    }

    @Test
    fun anyOtherKeyIsUnknownAndReadsAsPlum() {
        listOf("", "magenta", "Plum", "#3a7bd5", "#3AB", "#3A7BD5FF", "3A7BD5", " #3A7BD5", "#3A7BG5", "#\u0661\u0662\u0663\u0664\u0665\u0666").forEach { key ->
            assertNull(CategoryPaint.knownOrNull(key), key)
            assertEquals(CategoryColor.PLUM.paint, CategoryPaint.parse(key), key)
        }
    }

    @Test
    fun aTypedCodeMayBeLowerCaseAndNeedsNoSign() {
        listOf("#2f5ea8", "2F5EA8", "#2F5eA8", " 2f5ea8 ").forEach { assertEquals(CategoryPaint.Custom(0x2F5EA8), CategoryPaint.fromTypedCode(it), it) }
        listOf("", "#", "#2F5", "2F5EA", "2F5EA89", "##2F5EA8", "2F5EG8", "red").forEach { assertNull(CategoryPaint.fromTypedCode(it), it) }
    }

    @Test
    fun theTenPresetsAreNamedColorsInTheirOrder() {
        assertEquals(
            listOf("plum", "red", "orange", "amber", "green", "teal", "blue", "indigo", "violet", "pink"),
            CategoryPaint.PRESETS.map { it.paint.key },
        )
    }

    @Test
    fun everyColorSurvivesTheMixer() {
        for (red in 0..255 step 5) for (green in 0..255 step 5) for (blue in 0..255 step 3) {
            val rgb = (red shl 16) or (green shl 8) or blue
            val hsv = rgbToHsv(rgb)
            if (hsvToRgb(hsv) != rgb) error("${CategoryPaint.Custom(rgb).key} came back as ${CategoryPaint.Custom(hsvToRgb(hsv)).key}")
            if (hsv.hue !in 0.0..<360.0 || hsv.saturation !in 0.0..1.0 || hsv.value !in 0.0..1.0) error("$hsv")
        }
    }

    @Test
    fun theMixersNumbersAreTheUsualOnes() {
        mapOf(
            0xFF0000 to Hsv(0.0, 1.0, 1.0), 0xFFFF00 to Hsv(60.0, 1.0, 1.0), 0x00FF00 to Hsv(120.0, 1.0, 1.0),
            0x00FFFF to Hsv(180.0, 1.0, 1.0), 0x0000FF to Hsv(240.0, 1.0, 1.0), 0xFF00FF to Hsv(300.0, 1.0, 1.0),
            0xFFFFFF to Hsv(0.0, 0.0, 1.0), 0x000000 to Hsv(0.0, 0.0, 0.0),
        ).forEach { (rgb, hsv) ->
            val actual = rgbToHsv(rgb)
            assertTrue(abs(actual.hue - hsv.hue) < 1e-9 && actual.saturation == hsv.saturation && actual.value == hsv.value, "$actual, not $hsv")
            assertEquals(rgb, hsvToRgb(hsv))
        }
        assertEquals(0xFF0000, hsvToRgb(Hsv(360.0, 1.0, 1.0)), "the end of the hue control is its start")
        assertEquals(0xFF0000, hsvToRgb(Hsv(0.0, 1.2, 1.2)))
        assertEquals(0x000000, hsvToRgb(Hsv(200.0, 1.0, -0.1)))
    }

    @Test
    fun aGrayKeepsTheHueTheUserHad() {
        listOf(0x000000, 0x808080, 0xFFFFFF).forEach { assertEquals(210.0, rgbToHsv(it, grayHue = 210.0).hue) }
        assertEquals(0.0, rgbToHsv(0xFF0000, grayHue = 210.0).hue)
    }
}
