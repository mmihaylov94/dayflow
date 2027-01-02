package app.dayflow.planner

import androidx.compose.runtime.Composable
import app.dayflow.goals.Goal
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalKind
import app.dayflow.goals.ui.GoalConflict
import app.dayflow.goals.ui.GoalsText
import app.dayflow.task.Category
import app.dayflow.task.CategoryPaint
import app.dayflow.task.EditUnit
import app.dayflow.task.EditorConflict
import app.dayflow.task.MergeRule
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskInputError
import app.dayflow.task.UnitRef
import app.dayflow.task.categoryName
import app.dayflow.theme.CategoryGlyph
import kotlinx.datetime.LocalDate

/** The editors that can find another device's change; [noun] names what they edit. */
enum class EditorKind(val noun: String) {
    TASK("task"),
    GOAL("goal"),
    CATEGORY("category"),
    LIST("list"),
    LIST_ITEM("item"),
}

/** The words of the conflict question and of an editor whose subject was deleted (approved copy, V3-13). */
object ConflictText {
    const val BODY = "You changed the same details here. Choose what to keep. Nothing is saved until you tap Save."
    const val KEEP_MINE = "Keep mine"
    const val USE_OTHER = "Use the other device's"
    const val CHANGED_AGAIN = "Changed again on the other device. Choose again."
    const val SHOW_FULL_TEXT = "Show full text"
    const val REMINDER_RULE = "Choose a reminder within six days of the planned day."

    const val DELETED_TITLE = "This task was deleted on another device"
    const val DELETED_BODY = "Your version is still here. Save it as a new task, or discard it."
    const val DELETED_NO_REPEAT = "It will be a single task, without the repeat."
    const val DELETED_UNCHECKED = "Its subtasks will start unchecked."
    const val SAVE_AS_NEW = "Save as a new task"
    const val DISCARD_DELETED = "This task was deleted on another device, so your changes will be lost."

    const val NONE = "None"
    const val REMOVED = "Removed"
    const val NO_DAY = "No planned day"
    const val NO_TIME = "No time"
    const val NO_NOTES = "No notes"
    const val NO_SUBTASKS = "No subtasks"

    /** Values longer than this start cut off, with [SHOW_FULL_TEXT]. */
    const val LONG_VALUE = 160

    fun title(kind: EditorKind) = "This ${kind.noun} changed on another device"

    fun chosen(answered: Int, total: Int) = "$answered of $total chosen"

    fun goneWhileEditing(kind: EditorKind) = "This ${kind.noun} was deleted on another device. Your changes weren't saved."

    fun body(rule: MergeRule?, ranges: WeekRangeFormat, dates: TaskDateFormat): String {
        val words = when (rule) {
            null -> return BODY
            MergeRule.RepeatNeedsWeek -> PlannerText.inputErrorMessage(TaskInputError.RepeatNeedsWeek, ranges, dates)
            MergeRule.ReminderOutsideWindow -> REMINDER_RULE
            is MergeRule.EndBeforeFirst ->
                PlannerText.inputErrorMessage(TaskInputError.RepeatEndBeforeFirst(rule.first), ranges, dates)
        }
        return "These changes don't fit together. $words Nothing is saved until you tap Save."
    }

    fun unit(unit: EditUnit, kind: EditorKind): String = when (unit) {
        EditUnit.TITLE -> "Title"
        EditUnit.CATEGORY -> "Category"
        EditUnit.PRIORITY -> "Priority"
        EditUnit.GOAL -> "Goal"
        EditUnit.SCHEDULE -> "Planned day and time"
        EditUnit.REMINDER -> "Reminder"
        EditUnit.CONTENT -> "Notes or subtasks"
        EditUnit.REPEAT -> "Repeat"
        EditUnit.SUBTASK -> "Subtask"
        EditUnit.SUBTASK_ORDER -> "Subtask order"
        EditUnit.NAME -> if (kind == EditorKind.LIST_ITEM) "Title" else "Name"
        EditUnit.ICON -> "Icon"
        EditUnit.COLOR -> "Color"
        EditUnit.MEASURE -> "Type and target"
        EditUnit.CURRENT -> "Current value"
        EditUnit.STATUS -> "Status"
        EditUnit.DESCRIPTION -> "Description"
        EditUnit.DATES -> "Dates"
        EditUnit.PLAN -> "Plan"
    }

    fun subtask(title: String) = "Subtask “$title”"
}

/** One side of a unit as shown; [glyph] is drawn before the words. */
class ConflictValue(val text: String, val glyph: (@Composable () -> Unit)? = null)

/** One unit of the question. */
class ConflictRow(val ref: UnitRef, val label: String, val mine: ConflictValue, val stored: ConflictValue)

/** What a task's values need to be put into words. */
class ConflictFormat(
    private val ranges: WeekRangeFormat,
    private val dates: TaskDateFormat,
    private val weekdays: WeekdayNames,
    private val is24Hour: Boolean,
    private val today: LocalDate,
    private val categories: List<Category>,
    private val goals: List<GoalChoice>,
) {
    fun rows(conflict: TaskConflict, baseline: TaskBaseline?): List<ConflictRow> {
        val mine = conflict.mine
        val stored = conflict.stored
        fun itemTitle(side: TaskBaseline?, id: String?) = side?.items?.firstOrNull { it.id.value == id }?.title
        return conflict.question.units.map { unit ->
            val ref = unit.ref
            val label = if (ref.unit == EditUnit.SUBTASK) {
                ConflictText.subtask(listOf(baseline, mine, stored).firstNotNullOfOrNull { itemTitle(it, ref.itemId) }.orEmpty())
            } else {
                ConflictText.unit(ref.unit, EditorKind.TASK)
            }
            ConflictRow(ref, label, ConflictValue(value(ref, mine, stored)), ConflictValue(value(ref, stored, mine)))
        }
    }

    /** [side]'s value of [ref]; [other] decides whether a planned day needs its week. */
    fun value(ref: UnitRef, side: TaskBaseline, other: TaskBaseline): String {
        val fields = side.fields
        val items = side.items.orEmpty()
        return when (ref.unit) {
            EditUnit.TITLE -> fields.title
            EditUnit.CATEGORY -> fields.categoryId?.let { categories.categoryName(it) } ?: ConflictText.NONE
            EditUnit.PRIORITY -> PlannerText.priorityName(fields.priority)
            EditUnit.GOAL -> goals.firstOrNull { it.id == fields.goalId }?.name ?: ConflictText.NONE
            EditUnit.SCHEDULE -> schedule(side, other)
            EditUnit.REMINDER -> fields.reminderAt?.let { formatReminder(it, dates, is24Hour) } ?: ConflictText.NONE
            EditUnit.REPEAT -> repeat(side)
            EditUnit.CONTENT -> when (fields.contentMode) {
                TaskContentMode.NOTES -> fields.notes?.takeUnless { it.isBlank() }?.let { "Notes: $it" } ?: ConflictText.NO_NOTES
                TaskContentMode.CHECKLIST ->
                    if (items.isEmpty()) ConflictText.NO_SUBTASKS else "Subtasks: ${items.joinToString(", ") { it.title }}"
            }
            EditUnit.SUBTASK -> items.firstOrNull { it.id.value == ref.itemId }?.title ?: ConflictText.REMOVED
            EditUnit.SUBTASK_ORDER -> items.mapIndexed { index, item -> "${index + 1}. ${item.title}" }.joinToString("\n")
            else -> ""
        }
    }

    private fun schedule(side: TaskBaseline, other: TaskBaseline): String {
        val fields = side.fields
        val week = fields.weekStart
        val due = fields.dueDate
        val showsWeek = week == null || due == null || week != other.fields.weekStart
        return listOfNotNull(
            if (showsWeek) week?.let(ranges::format) ?: PlannerText.INBOX else null,
            due?.let { dates.weekdayDayMonth(it, withYear = it.year != today.year) } ?: ConflictText.NO_DAY,
            if (due == null) null else fields.plannedTime?.let { dates.time(it, is24Hour) } ?: ConflictText.NO_TIME,
        ).joinToString(" · ")
    }

    private fun repeat(side: TaskBaseline): String {
        val repeat = side.fields.repeat ?: return ConflictText.NONE
        val rule = when (repeat.rule) {
            RepeatRule.WEEKLY -> PlannerText.ONCE_PER_WEEK
            RepeatRule.DAILY -> PlannerText.EVERY_DAY
            RepeatRule.WEEKDAYS -> "Weekly · ${repeat.weekdays.sorted().joinToString(", ") { weekdays.short(it) }}"
        }
        return when (val end = side.fields.repeatEnd) {
            RepeatEnd.Never -> rule
            is RepeatEnd.OnDate -> "$rule · ends ${dates.weekdayDayMonth(end.date, withYear = end.date.year != today.year)}"
            is RepeatEnd.AfterCount -> "$rule · ends after ${end.count} ${if (end.count == 1) "occurrence" else "occurrences"}"
        }
    }
}

internal fun goalConflictRows(conflict: GoalConflict, dates: TaskDateFormat): List<ConflictRow> {
    fun day(date: LocalDate?) = date?.let { dates.weekdayDayMonth(it, withYear = true) } ?: GoalsText.NOT_SET
    fun value(ref: UnitRef, goal: Goal): ConflictValue = ConflictValue(
        when (ref.unit) {
            EditUnit.NAME -> goal.name
            EditUnit.MEASURE -> when (goal.kind) {
                GoalKind.LINKED_TASKS -> "Completed tasks · ${goal.target.format()}"
                GoalKind.NUMERIC -> listOfNotNull("${GoalsText.KIND_NUMERIC_LINE} · ${goal.target.format()}", goal.unit).joinToString(" ")
                GoalKind.OUTCOME -> GoalsText.OUTCOME
            }
            EditUnit.STATUS -> GoalsText.statusName(goal.status)
            EditUnit.DESCRIPTION -> goal.description ?: ConflictText.NONE
            EditUnit.PLAN -> goal.plan ?: ConflictText.NONE
            EditUnit.DATES -> "${GoalsText.START_DATE}: ${day(goal.startDate)}\n${GoalsText.TARGET_DATE}: ${day(goal.targetDate)}"
            else -> goal.current.format()
        },
    )
    return conflict.question.units.map {
        ConflictRow(it.ref, ConflictText.unit(it.ref.unit, EditorKind.GOAL), value(it.ref, conflict.mine), value(it.ref, conflict.stored))
    }
}

internal fun categoryConflictRows(conflict: CategoryConflict): List<ConflictRow> {
    fun value(ref: UnitRef, category: Category): ConflictValue = when (ref.unit) {
        EditUnit.NAME -> ConflictValue(category.name)
        // Each shows as this side would have it, so an icon has its color and a color its icon.
        EditUnit.ICON -> ConflictValue(CategoryText.iconName(category.icon)) { CategoryGlyph(category.icon, category.paint) }
        else -> ConflictValue(CategoryPaint.knownOrNull(category.colorKey)?.let(CategoryText::colorName) ?: "Saved color") {
            CategoryGlyph(category.icon, category.paint)
        }
    }
    return conflict.question.units.map {
        ConflictRow(it.ref, ConflictText.unit(it.ref.unit, EditorKind.CATEGORY), value(it.ref, conflict.mine), value(it.ref, conflict.stored))
    }
}

/** The one name or title of a list or list item: its compared text is the value itself. */
internal fun textConflictRows(kind: EditorKind, conflict: EditorConflict): List<ConflictRow> = conflict.units.map {
    ConflictRow(it.ref, ConflictText.unit(it.ref.unit, kind), ConflictValue(it.mine.orEmpty()), ConflictValue(it.stored.orEmpty()))
}
