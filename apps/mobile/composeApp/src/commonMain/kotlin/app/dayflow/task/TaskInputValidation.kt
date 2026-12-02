package app.dayflow.task

/** Inclusive title limit, in Unicode code points, measured after trimming outer whitespace. */
const val TASK_TITLE_MAX_CODE_POINTS: Int = 200

/** Inclusive notes limit, in Unicode code points, measured as stored (nonblank notes only). */
const val TASK_NOTES_MAX_CODE_POINTS: Int = 10_000

enum class TaskInputField { TITLE, CATEGORY, NOTES }

/** A typed validation error tied to its [field]. Message wording belongs to the UI, not shared code. */
sealed interface TaskInputError {
    val field: TaskInputField

    data object TitleBlank : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.TITLE
    }

    data class TitleTooLong(val codePoints: Int, val maxCodePoints: Int) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.TITLE
    }

    data object CategoryMissing : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.CATEGORY
    }

    data class CategoryUnknown(val categoryId: String) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.CATEGORY
    }

    data class NotesTooLong(val codePoints: Int, val maxCodePoints: Int) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.NOTES
    }
}

sealed interface TaskInputValidationResult {
    /** Normalized values ready to persist: trimmed title, catalog category, notes or null. */
    data class Valid(val title: String, val category: Category, val notes: String?) : TaskInputValidationResult

    /** Non-empty; at most one error per field; ordered TITLE, CATEGORY, NOTES. */
    data class Invalid(val errors: List<TaskInputError>) : TaskInputValidationResult
}

/**
 * Validates task-editor input. Pure and total: never throws, never mutates; same input gives the same result.
 *
 * - Title: outer whitespace is trimmed; internal whitespace and line breaks are kept. Blank is rejected;
 *   the trimmed title may have at most [TASK_TITLE_MAX_CODE_POINTS] code points.
 * - Category: an exact catalog [Category.id]; null is missing, any other string is unknown.
 * - Notes: null or blank is absent. Nonblank notes are kept exactly as given and may have at most
 *   [TASK_NOTES_MAX_CODE_POINTS] code points, counted as stored.
 *
 * Every field is checked, so all field errors are reported together.
 */
fun validateTaskInput(title: String, categoryId: String?, notes: String?): TaskInputValidationResult {
    val errors = mutableListOf<TaskInputError>()

    val trimmedTitle = title.trim()
    val titleCodePoints = countCodePoints(trimmedTitle)
    when {
        trimmedTitle.isEmpty() -> errors += TaskInputError.TitleBlank
        titleCodePoints > TASK_TITLE_MAX_CODE_POINTS ->
            errors += TaskInputError.TitleTooLong(titleCodePoints, TASK_TITLE_MAX_CODE_POINTS)
    }

    val category = categoryId?.let(Category::fromId)
    when {
        categoryId == null -> errors += TaskInputError.CategoryMissing
        category == null -> errors += TaskInputError.CategoryUnknown(categoryId)
    }

    val presentNotes = notes?.takeUnless { it.isBlank() }
    if (presentNotes != null) {
        val notesCodePoints = countCodePoints(presentNotes)
        if (notesCodePoints > TASK_NOTES_MAX_CODE_POINTS) {
            errors += TaskInputError.NotesTooLong(notesCodePoints, TASK_NOTES_MAX_CODE_POINTS)
        }
    }

    return if (errors.isEmpty() && category != null) {
        TaskInputValidationResult.Valid(trimmedTitle, category, presentNotes)
    } else {
        TaskInputValidationResult.Invalid(errors)
    }
}

/** Unicode code points in [text]: a high+low surrogate pair counts 1; any other UTF-16 unit counts 1. */
internal fun countCodePoints(text: String): Int {
    var count = 0
    var i = 0
    while (i < text.length) {
        val isPair = text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
        i += if (isPair) 2 else 1
        count++
    }
    return count
}
