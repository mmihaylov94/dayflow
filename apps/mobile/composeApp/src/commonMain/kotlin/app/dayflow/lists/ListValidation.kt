package app.dayflow.lists

import app.dayflow.task.TASK_TITLE_MAX_CODE_POINTS
import app.dayflow.task.countCodePoints

/** Inclusive limit for list names, item titles and trip extras, in Unicode code points after trimming (D-11). */
const val LIST_TEXT_MAX_CODE_POINTS: Int = TASK_TITLE_MAX_CODE_POINTS

/** A typed validation error for list text. Message wording belongs to the UI, not shared code. */
sealed interface ListTextError {
    data object Blank : ListTextError

    data class TooLong(val codePoints: Int, val maxCodePoints: Int) : ListTextError
}

sealed interface ListTextValidationResult {
    /** The trimmed text, ready to persist. */
    data class Valid(val text: String) : ListTextValidationResult

    data class Invalid(val error: ListTextError) : ListTextValidationResult
}

/**
 * Validates a list name, item title or trip extra. Pure and total. Outer whitespace is trimmed; internal whitespace and
 * line breaks are kept (D-12). Blank is rejected; the trimmed text may have at most [LIST_TEXT_MAX_CODE_POINTS] code
 * points, counted like task titles (D-11).
 */
fun validateListText(text: String): ListTextValidationResult {
    val trimmed = text.trim()
    val codePoints = countCodePoints(trimmed)
    return when {
        trimmed.isEmpty() -> ListTextValidationResult.Invalid(ListTextError.Blank)
        codePoints > LIST_TEXT_MAX_CODE_POINTS ->
            ListTextValidationResult.Invalid(ListTextError.TooLong(codePoints, LIST_TEXT_MAX_CODE_POINTS))
        else -> ListTextValidationResult.Valid(trimmed)
    }
}
