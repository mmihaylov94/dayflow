package app.dayflow.task

import kotlin.math.roundToInt

/**
 * What a category is colored with (D-220): one of the 32 named colors, or a color the user mixed. It is stored as [key] in the
 * one color field of the category, so a named color keeps its name and a custom one is `#RRGGBB` in capitals. How it looks is
 * in `theme/CategoryPalette.kt`.
 */
sealed interface CategoryPaint {
    /** The stored text. */
    val key: String

    data class Named(val color: CategoryColor) : CategoryPaint {
        override val key: String get() = color.key
    }

    /** The color [rgb], `0xRRGGBB`. */
    data class Custom(val rgb: Int) : CategoryPaint {
        init {
            require(rgb in 0..0xFFFFFF) { "not a 24-bit color" }
        }

        override val key: String get() = "#" + rgb.toString(16).uppercase().padStart(6, '0')
    }

    companion object {
        /** The color of a new category, and of one whose stored key is unknown: Plum. */
        val DEFAULT: CategoryPaint = Named(CategoryColor.DEFAULT)

        /** The ten colors the color dialog offers, in its order. Each is stored by its name. */
        val PRESETS: List<CategoryColor> = listOf(
            CategoryColor.PLUM, CategoryColor.RED, CategoryColor.ORANGE, CategoryColor.AMBER, CategoryColor.GREEN,
            CategoryColor.TEAL, CategoryColor.BLUE, CategoryColor.INDIGO, CategoryColor.VIOLET, CategoryColor.PINK,
        )

        private val CUSTOM_KEY = Regex("#[0-9A-F]{6}")
        private val TYPED_CODE = Regex("#?[0-9A-Fa-f]{6}")

        /** The paint stored as [key]. An unknown key shows as [DEFAULT]; the caller keeps the key itself. */
        fun parse(key: String): CategoryPaint = knownOrNull(key) ?: DEFAULT

        /** The paint stored as exactly [key], or null for a key that is neither a name nor `#RRGGBB` in capitals. */
        fun knownOrNull(key: String): CategoryPaint? =
            CategoryColor.knownOrNull(key)?.let(::Named) ?: if (CUSTOM_KEY.matches(key)) Custom(rgbOf(key)) else null

        /** The color code a user typed: six hexadecimal digits of either case, with or without `#`. Null while it is unfinished. */
        fun fromTypedCode(text: String): Custom? = text.trim().takeIf(TYPED_CODE::matches)?.let { Custom(rgbOf(it)) }

        private fun rgbOf(code: String) = code.removePrefix("#").toInt(16)
    }
}

/** This color as the paint of a category. */
val CategoryColor.paint: CategoryPaint get() = CategoryPaint.Named(this)

/** A color as the color dialog mixes it: [hue] in degrees from 0 until 360, [saturation] and [value] from 0 to 1. */
data class Hsv(val hue: Double, val saturation: Double, val value: Double)

/**
 * [rgb] (`0xRRGGBB`) as hue, saturation and value; [hsvToRgb] gives exactly [rgb] back. A gray has no hue of its own and takes
 * [grayHue], so the hue control does not jump while the user passes through gray.
 */
fun rgbToHsv(rgb: Int, grayHue: Double = 0.0): Hsv {
    val red = (rgb shr 16 and 0xFF) / 255.0
    val green = (rgb shr 8 and 0xFF) / 255.0
    val blue = (rgb and 0xFF) / 255.0
    val value = maxOf(red, green, blue)
    val range = value - minOf(red, green, blue)
    val hue = when {
        range == 0.0 -> grayHue
        value == red -> 60 * ((green - blue) / range).mod(6.0)
        value == green -> 60 * ((blue - red) / range + 2)
        else -> 60 * ((red - green) / range + 4)
    }
    return Hsv(hue, if (value == 0.0) 0.0 else range / value, value)
}

/** The nearest 24-bit color, `0xRRGGBB`. Any hue is taken around the circle; saturation and value are held within 0 to 1. */
fun hsvToRgb(hsv: Hsv): Int {
    val value = hsv.value.coerceIn(0.0, 1.0)
    val saturation = hsv.saturation.coerceIn(0.0, 1.0)
    fun channel(offset: Int): Int {
        val position = (offset + hsv.hue / 60).mod(6.0)
        return ((value - value * saturation * minOf(position, 4 - position, 1.0).coerceAtLeast(0.0)) * 255).roundToInt()
    }
    return (channel(5) shl 16) or (channel(3) shl 8) or channel(1)
}
