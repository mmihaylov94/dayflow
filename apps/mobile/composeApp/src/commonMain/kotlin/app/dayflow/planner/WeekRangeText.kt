package app.dayflow.planner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The [WeekRangeFormat] every composable reads week ranges from. The shared root (`App`) provides the platform's locale
 * formatter ([rememberWeekRangeFormat]); there is deliberately no fallback, so a screen composed without it fails loudly
 * instead of showing a fixed-language range.
 */
val LocalWeekRangeFormat: ProvidableCompositionLocal<WeekRangeFormat> =
    staticCompositionLocalOf { error("WeekRangeFormat not provided") }

/** The platform's week range formatter for the current locale, recreated when the locale changes. */
@Composable
internal expect fun rememberWeekRangeFormat(): WeekRangeFormat

// Pure text rules shared by the platform formatter (and the test double), applied to an already formatted range.

private const val NO_BREAK_SPACE = '\u00A0'
private const val NARROW_NO_BREAK_SPACE = '\u202F'
private const val THIN_SPACE = '\u2009'
private const val ZERO_WIDTH_SPACE = '\u200B'

/** Spaces after the dash that already let a line break there. */
private val BREAKABLE_SPACES = setOf(' ', THIN_SPACE)

/** The spaces a formatter may put around the interval dash (owner decision Q3 names the first three). */
private val SEPARATOR_SPACES = setOf(' ', THIN_SPACE, NARROW_NO_BREAK_SPACE, NO_BREAK_SPACE)

/** Interval dashes in order of preference: en dash (English and most locales), em dash, then wave and tilde forms. */
private val INTERVAL_DASHES = listOf('\u2013', '\u2014', '\u301C', '\uFF5E', '~')

/**
 * The interval separator of a formatted range: the dash with any spaces around it, as a half-open index range of
 * [text], or null when no dash is found. A plain hyphen counts only when spaces surround it, because some locales use
 * hyphens inside a single date.
 */
internal fun findRangeSeparator(text: String): IntRange? {
    val dash = INTERVAL_DASHES.firstNotNullOfOrNull { c -> text.indexOf(c).takeIf { it >= 0 } }
        ?: text.indexOf(" - ").takeIf { it >= 0 }?.let { it + 1 }
        ?: return null
    var start = dash
    while (start > 0 && text[start - 1] in SEPARATOR_SPACES) start--
    var end = dash + 1
    while (end < text.length && text[end] in SEPARATOR_SPACES) end++
    return start until end
}

/** [text] with the spaces around its interval dash removed: "Dec 7 – 13, 2026" becomes "Dec 7–13, 2026" (Q3). */
internal fun joinRangeDash(text: String): String {
    val separator = findRangeSeparator(text) ?: return text
    val dash = text.substring(separator).first { it !in SEPARATOR_SPACES }
    return text.substring(0, separator.first) + dash + text.substring(separator.last + 1)
}

/** [text] with its interval separator spoken as " to ": "December 7 – 13, 2026" becomes "December 7 to 13, 2026". */
internal fun speakRangeDash(text: String): String {
    val separator = findRangeSeparator(text) ?: return text
    return text.substring(0, separator.first) + " to " + text.substring(separator.last + 1)
}

/**
 * [text] for on-screen use where it may wrap: every space becomes non-breaking except those after the interval dash, so
 * a line can break only after the dash ("28 Dec 2026 –" / "3 Jan 2027"; same-month "7–" / "13 Dec 2026"). A thin space
 * becomes a narrow no-break space, keeping its width. When no breakable space follows the dash, as in a same-month range
 * after [joinRangeDash], a zero-width space is added after it: line breakers keep a dash between digits together, so
 * without it a narrow line breaks inside the year (F1). Only this display form gains the character; [joinRangeDash],
 * [speakRangeDash] and the formatter's plain and spoken text do not. Without a dash, the text is returned unchanged.
 */
internal fun rangeForDisplay(text: String): String {
    val separator = findRangeSeparator(text) ?: return text
    val dash = (separator.first..separator.last).first { text[it] !in SEPARATOR_SPACES }
    return buildString(text.length) {
        text.forEachIndexed { index, c ->
            val breakable = index > dash && index <= separator.last
            append(
                when {
                    breakable -> c
                    c == ' ' -> NO_BREAK_SPACE
                    c == THIN_SPACE -> NARROW_NO_BREAK_SPACE
                    else -> c
                },
            )
            if (index == dash && text.getOrNull(dash + 1) !in BREAKABLE_SPACES) append(ZERO_WIDTH_SPACE)
        }
    }
}
