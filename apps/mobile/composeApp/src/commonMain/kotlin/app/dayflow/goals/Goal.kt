package app.dayflow.goals

import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.UnitConflict
import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Stable goal identifier: a canonical lowercase UUID string, generated once and never changed (V2 section 4). */
@JvmInline
value class GoalId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun random(): GoalId = GoalId(Uuid.random().toString())
    }
}

/**
 * How a goal measures progress (V2 section 4). Persist [id] only; never the enum name or ordinal.
 *
 * - [NUMERIC]: a target with an optional unit and a current value the user updates by hand. Linked tasks may be shown
 *   but never change it (agent default, P-43).
 * - [LINKED_TASKS]: a whole-number target of completed linked tasks; the current value is the number of distinct
 *   completed tasks linked to the goal.
 */
enum class GoalKind(val id: String) {
    NUMERIC("numeric"),
    LINKED_TASKS("linked_tasks"),
    ;

    companion object {
        /** Exact, case-sensitive match on [id]; null when unknown. */
        fun fromId(id: String): GoalKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A nonnegative-or-negative decimal with at most two fraction digits, held exactly as hundredths (agent default, P-43):
 * `GoalAmount(450)` is 4.5. Goals store and compare amounts in hundredths, so 0.1 + 0.2 never drifts.
 */
@JvmInline
value class GoalAmount(val hundredths: Long) : Comparable<GoalAmount> {
    override fun compareTo(other: GoalAmount): Int = hundredths.compareTo(other.hundredths)

    /** Whether the amount has no fraction (a whole number of tasks). */
    val isWhole: Boolean get() = hundredths % 100 == 0L

    /** The amount as typed back: "4.5", "12.25", "10" ("." separator, trailing zeros dropped; agent default, P-43). */
    fun format(): String {
        val sign = if (hundredths < 0) "-" else ""
        val abs = if (hundredths < 0) -hundredths else hundredths
        val whole = abs / 100
        val fraction = abs % 100
        return when {
            fraction == 0L -> "$sign$whole"
            fraction % 10 == 0L -> "$sign$whole.${fraction / 10}"
            else -> "$sign$whole.${fraction.toString().padStart(2, '0')}"
        }
    }

    override fun toString(): String = format()

    companion object {
        val ZERO = GoalAmount(0)

        /** [count] whole units. */
        fun whole(count: Long): GoalAmount = GoalAmount(count * 100)
    }
}

/** The most integer digits a goal amount accepts (999 999 999.99), so every amount fits comfortably in a Long. */
const val GOAL_AMOUNT_MAX_INTEGER_DIGITS: Int = 9

/** Inclusive goal name limit, in Unicode code points after trimming (as a task title). */
const val GOAL_NAME_MAX_CODE_POINTS: Int = 200

/** Inclusive unit limit, in Unicode code points after trimming. */
const val GOAL_UNIT_MAX_CODE_POINTS: Int = 20

/**
 * [text] as an amount, or null when it is not one: optional surrounding whitespace, an optional leading `-`, 1 to
 * [GOAL_AMOUNT_MAX_INTEGER_DIGITS] digits and optionally `.` or `,` followed by 1 or 2 digits. Signs are parsed so the
 * validation can say "0 or more" instead of "not a number" for a negative value. Pure.
 */
fun parseGoalAmount(text: String): GoalAmount? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val negative = trimmed.startsWith('-')
    val body = if (negative) trimmed.substring(1) else trimmed
    val separator = body.indexOfFirst { it == '.' || it == ',' }
    val whole = if (separator < 0) body else body.substring(0, separator)
    val fraction = if (separator < 0) "" else body.substring(separator + 1)
    if (whole.isEmpty() || whole.length > GOAL_AMOUNT_MAX_INTEGER_DIGITS || whole.any { it !in '0'..'9' }) return null
    if (separator >= 0 && (fraction.isEmpty() || fraction.length > 2 || fraction.any { it !in '0'..'9' })) return null
    val hundredths = whole.toLong() * 100 + fraction.padEnd(2, '0').ifEmpty { "0" }.toLong()
    return GoalAmount(if (negative) -hundredths else hundredths)
}

/**
 * A stored goal. [target] is always positive. [current] is the manual value of a [GoalKind.NUMERIC] goal (nonnegative);
 * a [GoalKind.LINKED_TASKS] goal keeps whatever it last held there, unused, so switching the kind back restores it.
 * [unit] is the optional unit of a numeric goal ("km"), null when blank. Instants are UTC milliseconds.
 */
data class Goal(
    val id: GoalId,
    val name: String,
    val kind: GoalKind,
    val target: GoalAmount,
    val current: GoalAmount,
    val unit: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/**
 * A goal's progress (V2 section 4): [current] and [target] are the actual totals shown as text ("4 / 3"), while
 * [fraction] is the bar's fill, capped to 0..1, so the bar stops at 100% while the text keeps the real numbers.
 */
data class GoalProgress(val current: GoalAmount, val target: GoalAmount) {
    val fraction: Float
        get() = if (target.hundredths <= 0) 0f else (current.hundredths.toDouble() / target.hundredths).coerceIn(0.0, 1.0).toFloat()

    /** The capped percentage, 0 to 100, for the accessibility value. */
    val percent: Int get() = (fraction * 100).toInt()

    val isReached: Boolean get() = target.hundredths > 0 && current >= target
}

/**
 * A goal as the Goals screen lists it: [linkedCount] tasks link to it and [completedCount] of them are completed.
 * [progress] follows [Goal.kind]: the manual value for a numeric goal, the completed count for a linked-tasks goal.
 */
data class GoalSummary(val goal: Goal, val linkedCount: Int, val completedCount: Int) {
    val progress: GoalProgress
        get() = GoalProgress(
            current = when (goal.kind) {
                GoalKind.NUMERIC -> goal.current
                GoalKind.LINKED_TASKS -> GoalAmount.whole(completedCount.toLong())
            },
            target = goal.target,
        )
}

/** A goal's details: its summary and its linked tasks, unfinished first, in Backlog order. */
data class GoalDetail(val summary: GoalSummary, val linkedTasks: List<Task>)

/** Raw goal-form input; validated by [validateGoalDraft] before anything is stored. */
data class GoalDraft(
    val name: String,
    val kind: GoalKind,
    val targetText: String,
    val unit: String = "",
    val currentText: String = "",
)

/** The goal-form fields an error can belong to, in form order (errors are reported in this order). */
enum class GoalInputField { NAME, TARGET, UNIT, CURRENT }

/** A typed goal validation error tied to its [field]. Wording belongs to the UI. */
sealed interface GoalInputError {
    val field: GoalInputField

    data object NameBlank : GoalInputError {
        override val field get() = GoalInputField.NAME
    }

    data class NameTooLong(val maxCodePoints: Int) : GoalInputError {
        override val field get() = GoalInputField.NAME
    }

    /** The target is blank, zero or negative. */
    data object TargetNotPositive : GoalInputError {
        override val field get() = GoalInputField.TARGET
    }

    /** A linked-tasks target has a fraction. */
    data object TargetNotWhole : GoalInputError {
        override val field get() = GoalInputField.TARGET
    }

    data class UnitTooLong(val maxCodePoints: Int) : GoalInputError {
        override val field get() = GoalInputField.UNIT
    }

    data object CurrentNegative : GoalInputError {
        override val field get() = GoalInputField.CURRENT
    }

    /** [field]'s text is not a number with at most two decimal places and nine integer digits. */
    data class NotANumber(override val field: GoalInputField) : GoalInputError
}

/** The outcome of [validateGoalDraft]. */
sealed interface GoalValidation {
    /** Trimmed [name], positive [target], nonnegative [current] (zero for a linked-tasks goal), [unit] or null. */
    data class Valid(
        val name: String,
        val kind: GoalKind,
        val target: GoalAmount,
        val unit: String?,
        val current: GoalAmount,
    ) : GoalValidation

    data class Invalid(val errors: List<GoalInputError>) : GoalValidation
}

/**
 * Validates [draft] (V2 section 4): a nonblank name of at most [GOAL_NAME_MAX_CODE_POINTS]; a positive target with at
 * most two decimal places, whole for a linked-tasks goal; and for a numeric goal a unit of at most
 * [GOAL_UNIT_MAX_CODE_POINTS] and a nonnegative current value, blank meaning 0. A linked-tasks goal ignores the unit
 * and current text. Errors come in [GoalInputField] order. Pure.
 */
fun validateGoalDraft(draft: GoalDraft): GoalValidation {
    val errors = mutableListOf<GoalInputError>()
    val name = draft.name.trim()
    when {
        name.isEmpty() -> errors += GoalInputError.NameBlank
        codePoints(name) > GOAL_NAME_MAX_CODE_POINTS -> errors += GoalInputError.NameTooLong(GOAL_NAME_MAX_CODE_POINTS)
    }
    val target = parseGoalAmount(draft.targetText)
    when {
        draft.targetText.isBlank() || (target != null && target.hundredths <= 0) -> errors += GoalInputError.TargetNotPositive
        target == null -> errors += GoalInputError.NotANumber(GoalInputField.TARGET)
        draft.kind == GoalKind.LINKED_TASKS && !target.isWhole -> errors += GoalInputError.TargetNotWhole
    }
    val numeric = draft.kind == GoalKind.NUMERIC
    val unit = draft.unit.trim().takeIf { numeric && it.isNotEmpty() }
    if (unit != null && codePoints(unit) > GOAL_UNIT_MAX_CODE_POINTS) {
        errors += GoalInputError.UnitTooLong(GOAL_UNIT_MAX_CODE_POINTS)
    }
    val current = if (numeric && draft.currentText.isNotBlank()) parseGoalAmount(draft.currentText) else GoalAmount.ZERO
    when {
        current == null -> errors += GoalInputError.NotANumber(GoalInputField.CURRENT)
        current.hundredths < 0 -> errors += GoalInputError.CurrentNegative
    }
    if (errors.isNotEmpty()) return GoalValidation.Invalid(errors.sortedBy { it.field.ordinal })
    return GoalValidation.Valid(name, draft.kind, checkNotNull(target), unit, checkNotNull(current))
}

private fun codePoints(text: String): Int {
    var count = 0
    var i = 0
    while (i < text.length) {
        i += if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
        count++
    }
    return count
}

/** The outcome of a goal create or edit. */
sealed interface GoalWriteResult

data class GoalSaved(val goal: Goal) : GoalWriteResult

/** An edit that matches the stored goal; nothing was written. */
data class GoalUnchanged(val goal: Goal) : GoalWriteResult

data class GoalRejected(val errors: List<GoalInputError>) : GoalWriteResult

data class GoalNotFound(val id: GoalId) : GoalWriteResult

/** Another writer changed the same [units] as this edit; nothing was written. [mine] and [stored] show both values. */
data class GoalEditConflicts(val units: List<UnitConflict>, val mine: Goal, val stored: Goal) : GoalWriteResult

/** The outcome of linking or unlinking a task. */
sealed interface GoalLinkResult

/** [task] is now linked to [Task.goalId] (null after an unlink). */
data class GoalLinkChanged(val task: Task) : GoalLinkResult

/** The task was already in that state; nothing was written. */
data class GoalLinkUnchanged(val task: Task) : GoalLinkResult

data class GoalLinkTaskMissing(val taskId: TaskId) : GoalLinkResult

data class GoalLinkGoalMissing(val goalId: GoalId) : GoalLinkResult

/** A goal as the task editor offers it (V2 section 4): its id and name, oldest goal first. */
data class GoalChoice(val id: GoalId, val name: String)
