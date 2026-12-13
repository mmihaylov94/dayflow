package app.dayflow.task

import kotlinx.datetime.LocalDate

/** Inclusive title limit, in Unicode code points, measured after trimming outer whitespace. */
const val TASK_TITLE_MAX_CODE_POINTS: Int = 200

/** Inclusive notes limit, in Unicode code points, measured as stored (nonblank notes only). */
const val TASK_NOTES_MAX_CODE_POINTS: Int = 10_000

/**
 * The editor fields an input error can belong to, in validation order (AC-TF17): errors are reported sorted by ordinal.
 * [WEEK] is the Week field, [WEEKDAYS] the "Choose days" chips of the Repeat field, [DUE_DATE] the planned day, [TIME]
 * the planned time on it, [REPEAT_END] the repeat's end controls and [REMINDER] the Reminder field. Never persisted.
 */
enum class TaskInputField { TITLE, CATEGORY, NOTES, CHECKLIST, WEEK, WEEKDAYS, DUE_DATE, TIME, REPEAT_END, REMINDER }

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

    /** The category is not in the catalog (deleted meanwhile); found by the repository inside its write transaction. */
    data class CategoryUnknown(val categoryId: CategoryId) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.CATEGORY
    }

    data class NotesTooLong(val codePoints: Int, val maxCodePoints: Int) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.NOTES
    }

    /** The checklist item at [index] (draft order) is blank after trimming. */
    data class ChecklistItemBlank(val index: Int) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.CHECKLIST
    }

    /** The checklist item at [index] (draft order) has more than [maxCodePoints] code points after trimming. */
    data class ChecklistItemTooLong(val index: Int, val codePoints: Int, val maxCodePoints: Int) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.CHECKLIST
    }

    /** A repeat is set but the task has no week (it would be in the Inbox). */
    data object RepeatNeedsWeek : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.WEEK
    }

    /** Repeat is Weekly with "Choose days" but no weekday is selected. */
    data object NoWeekdays : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.WEEKDAYS
    }

    /** The deadline [due] falls outside the task's [week] ([deadlineFitsWeek]). */
    data class DueOutsideWeek(val week: WeekStart, val due: LocalDate) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.DUE_DATE
    }

    /** The repeat's end date falls before its first slot [first], so the repeat would have no occurrence. */
    data class RepeatEndBeforeFirst(val first: LocalDate) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.REPEAT_END
    }

    /** The repeat's "After N" [count] is outside [min]..[max]. */
    data class RepeatCountOutOfRange(
        val count: Int,
        val min: Int = MIN_REPEAT_COUNT,
        val max: Int = MAX_REPEAT_COUNT,
    ) : TaskInputError {
        override val field: TaskInputField get() = TaskInputField.REPEAT_END
    }
}

sealed interface TaskInputValidationResult {
    /** Normalized values ready to persist: trimmed title, the chosen category, notes or null. */
    data class Valid(val title: String, val categoryId: CategoryId, val notes: String?) : TaskInputValidationResult

    /** Non-empty; at most one error per field; ordered TITLE, CATEGORY, NOTES. */
    data class Invalid(val errors: List<TaskInputError>) : TaskInputValidationResult
}

/**
 * Validates task-editor input. Pure and total: never throws, never mutates; same input gives the same result.
 *
 * - Title: outer whitespace is trimmed; internal whitespace and line breaks are kept. Blank is rejected;
 *   the trimmed title may have at most [TASK_TITLE_MAX_CODE_POINTS] code points.
 * - Category: present ([TaskInputError.CategoryMissing] when null). Whether it is in the catalog needs storage, so the
 *   repository checks it inside its write transaction ([TaskInputError.CategoryUnknown]).
 * - Notes: null or blank is absent. Nonblank notes are kept exactly as given and may have at most
 *   [TASK_NOTES_MAX_CODE_POINTS] code points, counted as stored.
 *
 * Every field is checked, so all field errors are reported together.
 */
fun validateTaskInput(title: String, categoryId: CategoryId?, notes: String?): TaskInputValidationResult {
    val errors = mutableListOf<TaskInputError>()

    val trimmedTitle = title.trim()
    val titleCodePoints = countCodePoints(trimmedTitle)
    when {
        trimmedTitle.isEmpty() -> errors += TaskInputError.TitleBlank
        titleCodePoints > TASK_TITLE_MAX_CODE_POINTS ->
            errors += TaskInputError.TitleTooLong(titleCodePoints, TASK_TITLE_MAX_CODE_POINTS)
    }

    if (categoryId == null) errors += TaskInputError.CategoryMissing

    val presentNotes = notes?.takeUnless { it.isBlank() }
    if (presentNotes != null) {
        val notesCodePoints = countCodePoints(presentNotes)
        if (notesCodePoints > TASK_NOTES_MAX_CODE_POINTS) {
            errors += TaskInputError.NotesTooLong(notesCodePoints, TASK_NOTES_MAX_CODE_POINTS)
        }
    }

    return if (errors.isEmpty() && categoryId != null) {
        TaskInputValidationResult.Valid(trimmedTitle, categoryId, presentNotes)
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
