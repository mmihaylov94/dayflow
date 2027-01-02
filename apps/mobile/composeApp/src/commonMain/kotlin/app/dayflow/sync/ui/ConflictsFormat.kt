package app.dayflow.sync.ui

import app.dayflow.goals.GoalAmount
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.ui.GoalsText
import app.dayflow.planner.CategoryText
import app.dayflow.planner.PlannerText
import app.dayflow.planner.TaskDateFormat
import app.dayflow.planner.WeekRangeFormat
import app.dayflow.planner.WeekdayNames
import app.dayflow.planner.describeRepeat
import app.dayflow.planner.formatReminder
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictChange
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ConflictItem
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictRow
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RowChange
import app.dayflow.sync.conflict.ShownValue
import app.dayflow.sync.conflict.UNREADABLE_ENTRY
import app.dayflow.sync.ui.ConflictsText.isTooLarge
import app.dayflow.sync.ui.ConflictsText.taskCount
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryPaint
import app.dayflow.task.ChangeScope
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** One labelled value of a version. */
internal data class ShownDetail(val label: String, val value: String) {
    override fun toString() = "ShownDetail"
}

/** One version card. */
internal class ShownSide(val title: String, val note: String, val details: List<ShownDetail>)

internal class ShownAction(val action: ConflictAction, val label: String, val isPrimary: Boolean)

/** An entry's page in words. [limit] is what its Restore cannot do. */
internal class ShownEntry(
    val heading: String,
    val type: String,
    val why: String,
    val limit: String?,
    val sides: List<ShownSide>,
    val rule: String?,
    val ruleHelp: String?,
    val actions: List<ShownAction>,
    val offersExport: Boolean,
)

/** Puts the typed values of an entry into words, with the device's formats. It decides nothing and reads nothing else. */
internal class ConflictsFormat(
    private val ranges: WeekRangeFormat,
    private val dates: TaskDateFormat,
    private val weekdays: WeekdayNames,
    private val is24Hour: Boolean,
    private val today: LocalDate,
) {
    fun entry(details: ConflictDetails): ShownEntry {
        val sides = sides(details)
        val changed = sides.firstOrNull()?.details.orEmpty()
        val hasRule = details.kind == ConflictKind.INVARIANT && !details.isRowMissing
        return ShownEntry(
            heading = ConflictsText.heading(details),
            type = type(details, changed),
            why = ConflictsText.why(details, changed.size, endOf(details)),
            limit = ConflictsText.SHORTENED.takeIf { details.isShortened && details.actions.any { it in RESTORES } },
            sides = sides,
            rule = if (hasRule) ConflictsText.rule(details.rule) else null,
            ruleHelp = if (hasRule) ConflictsText.keepMineHelp(details) else null,
            actions = actions(details),
            offersExport = details.isTooLarge,
        )
    }

    /** The last day of the repeat that a task comes after, where the repeat still holds one. */
    private fun endOf(details: ConflictDetails): String? = details.takeIf { it.kind == ConflictKind.ENDED }
        ?.other?.firstNotNullOfOrNull { it.value("until_date") as? ShownValue.Day }?.let { day(it.date) }

    fun editorHint(editor: ResolveOutcome.OpenEditor): String =
        ConflictsText.editorHint(editor.rule, editor.draft.plannedTime?.let(::time))

    /** Discard first, so that the safe way out is always in the same place, and at most one filled button. */
    private fun actions(details: ConflictDetails): List<ShownAction> {
        val (discard, others) = details.actions.partition { it == ConflictAction.DISCARD }
        return (discard + others).map { action ->
            val isPrimary = when (action) {
                ConflictAction.RESTORE, ConflictAction.RESTORE_ONE_OFF, ConflictAction.APPLY_AGAIN, ConflictAction.KEEP_COPY,
                ConflictAction.KEEP_ONE_OFF,
                -> true
                else -> false
            }
            ShownAction(action, ConflictsText.action(action, details), isPrimary)
        }
    }

    private fun type(details: ConflictDetails, changed: List<ShownDetail>): String {
        val type = ConflictsText.type(details.item)
        val detail = when (details.kind) {
            ConflictKind.FIELD -> ConflictsText.unit(details.unit, details.item)
            ConflictKind.INVARIANT -> when (changed.size) {
                0 -> null
                1 -> changed.single().label.takeIf { it != type }
                else -> ConflictsText.count(changed.size, "detail")
            }
            ConflictKind.DELETED -> when (details.item) {
                ConflictItem.SERIES -> ConflictsText.count(details.taskCount, "task").takeIf { details.taskCount > 0 }
                ConflictItem.TASK -> details.main?.let(::dayOf)?.takeIf { ConflictAction.RESTORE_ONE_OFF in details.actions }
                else -> null
            }
            ConflictKind.COPY, ConflictKind.ENDED -> details.main?.let(::dayOf)
            ConflictKind.INVALID -> if (details.code == UNREADABLE_ENTRY) return "" else null
            ConflictKind.SERIES, ConflictKind.NOTICE -> null
        }
        return if (detail == null) type else "$type · $detail"
    }

    private fun dayOf(row: ConflictRow): String? = (row.value("due_date") as? ShownValue.Day)?.let { day(it.date) }

    // The versions

    private fun sides(details: ConflictDetails): List<ShownSide> = when (details.kind) {
        ConflictKind.FIELD -> listOf(
            ShownSide(ConflictsText.MINE, ConflictsText.CHANGED_HERE, listOf(unitDetail(details, details.mine, details.other))),
            ShownSide(ConflictsText.OTHER, ConflictsText.CHANGED_THERE, listOf(unitDetail(details, details.other, details.mine))),
        ).take(if (details.isRowMissing) 1 else 2)
        ConflictKind.INVARIANT -> listOf(
            ShownSide(ConflictsText.WHOLE_CHANGE, ConflictsText.CHANGED_HERE, change(details)),
            ShownSide(ConflictsText.NOW, ConflictsText.IN_ACCOUNT, now(details)),
        )
        ConflictKind.SERIES -> listOf(
            ShownSide(ConflictsText.YOUR_CHANGE, ConflictsText.CHANGED_HERE, change(details)),
            ShownSide(ConflictsText.NOW, ConflictsText.IN_ACCOUNT, now(details)),
        )
        ConflictKind.INVALID -> listOf(ShownSide(ConflictsText.YOUR_CHANGE, ConflictsText.CHANGED_HERE, change(details)))
        ConflictKind.DELETED -> listOf(ShownSide(ConflictsText.YOUR_VERSION, ConflictsText.FROM_HERE, version(details)))
        ConflictKind.ENDED -> listOf(ShownSide(ConflictsText.YOUR_VERSION, ConflictsText.FROM_HERE, version(details)))
        ConflictKind.COPY -> listOf(ShownSide(ConflictsText.YOUR_COPY, ConflictsText.FROM_HERE, version(details)))
        ConflictKind.NOTICE -> emptyList()
    }.filter { it.details.isNotEmpty() }

    /** One value of a two-version entry, whole, under the unit's name. [others] decides whether a planned day needs its week. */
    private fun unitDetail(details: ConflictDetails, rows: List<ConflictRow>, others: List<ConflictRow>): ShownDetail {
        val label = ConflictsText.unit(details.unit, details.item)
        val row = rows.firstOrNull() ?: return ShownDetail(label, NONE)
        if (row.has("due_date") && row.has("week_start")) return ShownDetail(label, schedule(row, others.firstOrNull()))
        if (row.item == ConflictItem.GOAL && row.has("start_date") && row.has("target_date")) {
            return ShownDetail(label, values(row).joinToString("\n") { "${it.label}: ${it.value}" })
        }
        val parts = values(row)
        // An empty part says nothing beside another one, such as a repeat without a time.
        val told = parts.filter { it.value != NONE }.ifEmpty { parts.take(1) }
        return ShownDetail(label, told.joinToString(" · ") { it.value }.ifEmpty { UNREADABLE })
    }

    private fun schedule(row: ConflictRow, other: ConflictRow?): String {
        val week = (row.value("week_start") as? ShownValue.Day)?.date
        val due = (row.value("due_date") as? ShownValue.Day)?.date
        val otherWeek = (other?.value("week_start") as? ShownValue.Day)?.date
        return listOfNotNull(
            if (week == null || due == null || week != otherWeek) week(week) else null,
            due?.let(::day) ?: "No planned day",
            if (due == null) null else (row.value("planned_time") as? ShownValue.Time)?.let { time(it.time) } ?: "No time",
        ).joinToString(" · ")
    }

    /** What a deleted, copied or ended item holds: only what it has, and for a repeat its tasks. */
    private fun version(details: ConflictDetails): List<ShownDetail> {
        if (details.item == ConflictItem.SERIES) {
            val tasks = details.mine.filter { it.item == ConflictItem.TASK }
            return tasks.take(MAX_LINES).mapIndexed { index, task ->
                ShownDetail("Task ${index + 1}", dayOf(task) ?: week((task.value("week_start") as? ShownValue.Day)?.date))
            } + listOfNotNull(ShownDetail("More", ConflictsText.count(tasks.size - MAX_LINES, "task")).takeIf { tasks.size > MAX_LINES })
        }
        val main = details.main
        val children = details.mine.filter { it !== main }
        return main?.let(::told).orEmpty() + childTitles(children) +
            if (main == null || told(main).isEmpty() && children.isEmpty()) listOf(ShownDetail(ConflictsText.type(details.item), "No other details")) else emptyList()
    }

    /** The user's whole change: what they asked for when it says so, and otherwise every value they changed. */
    private fun change(details: ConflictDetails): List<ShownDetail> {
        val change = details.change
        val main = details.main
        val changes = when {
            change?.draft != null && change.type.orEmpty().startsWith("series_") -> asked(change, change.draft, details)
            main == null -> emptyList()
            main.change == RowChange.DELETED -> listOf(ShownDetail(ConflictsText.type(main.item), "Deleted"))
            main.change == RowChange.CREATED -> listOf(ShownDetail(ConflictsText.type(main.item), "Added")) + told(main)
            else -> values(main)
        }
        if (change?.draft != null && change.type.orEmpty().startsWith("series_")) return changes
        return (changes + changedChildren(details.mine.filter { it !== main }, main)).ifEmpty {
            if (details.code == UNREADABLE_ENTRY) emptyList() else listOf(ShownDetail(ConflictsText.type(details.item), "Changed"))
        }
    }

    /** What the rows of the change hold now, for the same details. */
    private fun now(details: ConflictDetails): List<ShownDetail> {
        val changes = details.mine.associateBy { it.item to it.id }
        fun shown(row: ConflictRow) = if (changes[row.item to row.id]?.change == RowChange.UPDATED) values(row) else told(row)
        val main = details.other.firstOrNull { it.id == details.itemId && it.item == details.item }
        if (details.change?.draft != null && details.change.type.orEmpty().startsWith("series_")) {
            // The change is made of several pieces of one repeat; the first one is what the task repeats by now.
            val rows = listOfNotNull(details.other.firstOrNull { it.item == ConflictItem.SERIES }, details.other.firstOrNull { it.item == ConflictItem.TASK })
            val now = rows.flatMap(::shown).distinctBy { it.label }
            if (now.isNotEmpty()) return now
        }
        val missing = main == null && details.main.let { it != null && it.change != RowChange.CREATED }
        val children = details.other.filter { it !== main }
        val checks = children.filter { it.has("checked_at") && changes[it.item to it.id]?.change == RowChange.UPDATED }
        val renamed = children.filter { it !in checks && it.item in SUBTASKS && changes[it.item to it.id]?.change == RowChange.UPDATED }
        val removed = children.filter { it.item in SUBTASKS && changes[it.item to it.id]?.change == RowChange.DELETED }
        val shown = main?.let(::shown).orEmpty() +
            listOfNotNull(
                ShownDetail(ConflictsText.type(details.item), "Deleted").takeIf { missing },
                checks.takeIf { it.isNotEmpty() }?.let { rows -> ShownDetail(SUBTASKS_LABEL, "${rows.count(::isChecked)} of ${rows.size} checked") },
            ) + childTitles(renamed + removed)
        return shown.ifEmpty { listOf(ShownDetail(ConflictsText.type(details.item), if (details.other.isEmpty()) "Not in your account" else "Unchanged")) }
    }

    /** A change of the repeat, as the editor had it. The rows behind it are only how the app stores it. */
    private fun asked(change: ConflictChange, draft: TaskDraft, details: ConflictDetails): List<ShownDetail> {
        val category = details.mine.firstNotNullOfOrNull { row -> (row.value("category_id") as? ShownValue.Reference)?.takeIf { it.id == draft.categoryId?.value }?.name }
        val end = draft.repeatEnd
        val repeat = draft.repeat?.let { schedule ->
            repeat(schedule, (end as? RepeatEnd.OnDate)?.date, (end as? RepeatEnd.AfterCount)?.count?.toLong())
        } ?: NONE
        return listOfNotNull(
            when (change.scope) {
                ChangeScope.THIS_AND_FOLLOWING ->
                    PlannerText.THIS_AND_FOLLOWING + (change.occurrenceDate?.let { ", from ${day(it)}" } ?: "")
                ChangeScope.THIS_OCCURRENCE -> PlannerText.THIS_OCCURRENCE
                null -> null
            }?.let { ShownDetail("Applies to", it) },
            ShownDetail("Title", draft.title).takeIf { draft.title.isNotBlank() && draft.title != details.itemName },
            ShownDetail("Repeat", repeat),
            draft.weekStart?.takeIf { draft.dueDate == null }?.let { ShownDetail("Week", ranges.format(it)) },
            draft.dueDate?.let { ShownDetail("Planned day", day(it)) },
            draft.plannedTime?.let { ShownDetail("Planned time", time(it)) },
            category?.let { ShownDetail("Category", it) },
            ShownDetail("Priority", PlannerText.priorityName(draft.priority)).takeIf { draft.priority != TaskPriority.MEDIUM },
            draft.reminderAt?.let { ShownDetail("Reminder", formatReminder(it, dates, is24Hour)) },
            draft.notes?.takeIf { it.isNotBlank() && draft.contentMode == TaskContentMode.NOTES }?.let { ShownDetail("Notes", it) },
        )
    }

    // Subtasks and other rows of a change

    private fun childTitles(rows: List<ConflictRow>): List<ShownDetail> = rows.groupBy { it.item }.map { (item, all) ->
        ShownDetail(plural(item), lines(all.map { it.name.orEmpty().ifBlank { UNREADABLE } }))
    }

    private fun changedChildren(rows: List<ConflictRow>, main: ConflictRow?): List<ShownDetail> = rows.groupBy { it.item }.flatMap { (item, all) ->
        when {
            item !in SUBTASKS && item != ConflictItem.LIST_ITEM -> listOf(affected(item, all))
            main?.change == RowChange.CREATED -> childTitles(all)
            all.size > 1 && all.all { it.change == RowChange.UPDATED && it.has("checked_at") } ->
                listOf(ShownDetail(plural(item), "${all.count(::isChecked)} of ${all.size} checked"))
            else -> listOf(
                ShownDetail(
                    plural(item),
                    lines(
                        all.map { row ->
                            val name = "“${row.name.orEmpty().ifBlank { UNREADABLE }}”"
                            when (row.change) {
                                RowChange.CREATED -> "Added $name"
                                RowChange.DELETED -> "Removed $name"
                                RowChange.UPDATED, RowChange.NONE -> {
                                    val new = (row.value("title") as? ShownValue.Text)?.text
                                    when {
                                        new != null && new != row.name -> "Renamed $name to “$new”"
                                        row.has("checked_at") -> if (isChecked(row)) "Checked $name" else "Cleared the check mark of $name"
                                        row.has("sort_key") -> "Moved $name"
                                        else -> "Changed $name"
                                    }
                                }
                            }
                        },
                    ),
                ),
            )
        }
    }

    /** Rows that only follow from the change are counted. Those of a deleted category say where they went. */
    private fun affected(item: ConflictItem, rows: List<ConflictRow>): ShownDetail {
        val targets = rows.map { (it.value("category_id") as? ShownValue.Reference)?.name }
        val target = targets.firstOrNull()
        return if (target != null && targets.all { it == target }) ShownDetail("${plural(item)} moved to $target", rows.size.toString())
        else ShownDetail(plural(item), "${rows.size} changed")
    }

    private fun isChecked(row: ConflictRow) = row.value("checked_at").let { it != null && it != ShownValue.None }

    private fun lines(all: List<String>): String =
        (all.take(MAX_LINES) + listOfNotNull("and ${all.size - MAX_LINES} more".takeIf { all.size > MAX_LINES })).joinToString("\n")

    private fun plural(item: ConflictItem): String = when (item) {
        ConflictItem.SUBTASK, ConflictItem.SERIES_SUBTASK -> SUBTASKS_LABEL
        ConflictItem.LIST_ITEM -> "Items"
        ConflictItem.CATEGORY -> "Categories"
        else -> "${ConflictsText.type(item)}s"
    }

    // The values of one row

    /** What a whole row says: its values without those that are empty, usual, or shown elsewhere as its name. */
    private fun told(row: ConflictRow): List<ShownDetail> {
        val isTask = row.item == ConflictItem.TASK || row.item == ConflictItem.SERIES
        val hasDay = row.value("due_date") is ShownValue.Day
        return values(row).filter { detail ->
            detail.value != NONE && detail.value != NO_NOTES && detail.value != GoalsText.NOT_SET && when (detail.label) {
                "Title", "Name", "Order" -> false
                "Priority" -> !isTask || detail.value != PlannerText.priorityName(TaskPriority.MEDIUM)
                "Week" -> !hasDay
                CHECK, "Completion" -> detail.value != NOT_CHECKED && detail.value != NOT_COMPLETED
                "Status" -> detail.value != GoalsText.statusName(GoalStatus.ACTIVE)
                "Part of a repeat" -> false
                else -> true
            }
        }
    }

    /** Every value [row] holds, by columns that belong together. A column this version does not know is left out. */
    private fun values(row: ConflictRow): List<ShownDetail> = buildList {
        fun add(label: String, value: String) = add(ShownDetail(label, value))
        fun plain(column: String, label: String, format: (ShownValue) -> String = ::plain) {
            row.value(column)?.let { add(label, if (it == ShownValue.None) NONE else format(it)) }
        }
        plain("title", "Title")
        plain("name", "Name")
        plain("category_id", "Category", ::name)
        plain("icon", "Icon") { value -> (value as? ShownValue.Text)?.text?.let(CategoryIcon::knownOrNull)?.let(CategoryText::iconName) ?: UNREADABLE }
        plain("color", "Color") { value -> (value as? ShownValue.Text)?.text?.let(CategoryPaint::knownOrNull)?.let(CategoryText::colorName) ?: "Saved color" }
        row.value("week_start")?.let { value ->
            val hasDay = row.value("due_date") is ShownValue.Day
            if (!hasDay) add("Week", if (value == ShownValue.None) PlannerText.INBOX else (value as? ShownValue.Day)?.let { week(it.date) } ?: UNREADABLE)
        }
        plain("due_date", "Planned day")
        row.value("repeat_rule")?.let { add("Repeat", repeat(row)) }
        plain("planned_time", "Planned time")
        plain("priority", "Priority") { value -> (value as? ShownValue.Text)?.text?.let(TaskPriority::fromId)?.let(PlannerText::priorityName) ?: UNREADABLE }
        plain("reminder_at", "Reminder")
        plain("reminder_time", "Reminder")
        plain("goal_id", "Goal", ::name)
        // An outcome has neither a target nor a current value.
        val isOutcome = (row.value("kind") as? ShownValue.Text)?.text == GoalKind.OUTCOME.id
        if (row.has("kind") || row.has("target_hundredths")) goalMeasure(row)?.let { add(if (isOutcome) "Type" else "Target", it) }
        if (!isOutcome) plain("current_hundredths", "Current value") { value ->
            listOfNotNull(amount(value), (row.value("unit") as? ShownValue.Text)?.text).joinToString(" ")
        }
        plain("status", "Status") { value -> (value as? ShownValue.Text)?.text?.let(GoalStatus::fromId)?.let(GoalsText::statusName) ?: UNREADABLE }
        plain("description", "Description")
        if (row.item == ConflictItem.GOAL) {
            row.value("start_date")?.let { add(GoalsText.START_DATE, goalDate(it)) }
            row.value("target_date")?.let { add(GoalsText.TARGET_DATE, goalDate(it)) }
        }
        plain("plan", "Plan")
        plain("task_id", "Task", ::name)
        plain("list_id", "List", ::name)
        if (row.item == ConflictItem.TASK) row.value("series_id")?.let { add("Part of a repeat", if (it == ShownValue.None) "No" else "Yes") }
        row.value("completed_at")?.let { add("Completion", if (it == ShownValue.None) NOT_COMPLETED else "Completed") }
        if (row.item == ConflictItem.LIST_ITEM && (row.has("linked_task_id") || row.has("checked_at"))) {
            val task = row.value("linked_task_id")
            add(CHECK, if (task is ShownValue.Reference) "Planned as ${task.name?.let { "“$it”" } ?: "a task"}" else checked(row))
        } else if (row.has("checked_at")) {
            add(CHECK, checked(row))
        }
        row.value("sort_key")?.let { add("Order", "Moved to another place") }
        content(row)?.let { add(it) }
    }

    private fun checked(row: ConflictRow) = if (isChecked(row)) "Checked" else NOT_CHECKED

    private fun content(row: ConflictRow): ShownDetail? {
        val mode = (row.value("content_mode") as? ShownValue.Text)?.text?.let(TaskContentMode::fromId)
        if (mode == null && !row.has("notes")) return null
        val notes = (row.value("notes") as? ShownValue.Text)?.text?.takeIf { it.isNotBlank() }
        return if (mode == TaskContentMode.CHECKLIST && notes == null) ShownDetail("Shows", "Subtasks").takeIf { row.values.size <= CONTENT_COLUMNS }
        else ShownDetail("Notes", notes ?: NO_NOTES)
    }

    private fun repeat(row: ConflictRow): String {
        val rule = (row.value("repeat_rule") as? ShownValue.Text)?.text?.let(RepeatRule::fromId) ?: return UNREADABLE
        val days = (row.value("weekdays") as? ShownValue.Text)?.text.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..DAYS_OF_WEEK }.mapTo(LinkedHashSet()) { DayOfWeek(it) }
        if ((rule == RepeatRule.WEEKDAYS) != days.isNotEmpty()) return UNREADABLE
        return repeat(
            RepeatSchedule(rule, days), (row.value("until_date") as? ShownValue.Day)?.date, (row.value("end_count") as? ShownValue.Number)?.value,
        )
    }

    /** A count decides over the date the app derives from it. */
    private fun repeat(schedule: RepeatSchedule, until: LocalDate?, count: Long?): String {
        val rule = describeRepeat(schedule, seriesDay = null, weekdays)
        return when {
            count != null -> "$rule · ends after $count ${if (count == 1L) "occurrence" else "occurrences"}"
            until != null -> "$rule · ends ${day(until)}"
            else -> rule
        }
    }

    private fun goalDate(value: ShownValue) = if (value == ShownValue.None) GoalsText.NOT_SET else plain(value)

    private fun goalMeasure(row: ConflictRow): String? {
        val target = row.value("target_hundredths")?.let(::amount) ?: return null
        val kind = (row.value("kind") as? ShownValue.Text)?.text?.let(GoalKind::fromId)
        return when (kind) {
            GoalKind.OUTCOME -> GoalsText.OUTCOME
            GoalKind.LINKED_TASKS -> "${GoalsText.LINKED_TASKS} · $target"
            GoalKind.NUMERIC, null -> listOfNotNull(target, (row.value("unit") as? ShownValue.Text)?.text).joinToString(" ")
        }
    }

    private fun amount(value: ShownValue): String = (value as? ShownValue.Number)?.let { GoalAmount(it.value).format() } ?: UNREADABLE

    private fun name(value: ShownValue): String =
        (value as? ShownValue.Reference)?.let { it.name ?: "A deleted ${ConflictsText.noun(it.item)}" } ?: UNREADABLE

    /** Text the user wrote, or a date or time. A choice's stored ID, a reference and an instant have their own words. */
    private fun plain(value: ShownValue): String = when (value) {
        ShownValue.None -> NONE
        is ShownValue.Text -> value.text
        is ShownValue.Day -> day(value.date)
        is ShownValue.Time -> time(value.time)
        is ShownValue.DayTime -> formatReminder(value.at, dates, is24Hour)
        is ShownValue.Number, is ShownValue.Flag, is ShownValue.Moment, is ShownValue.Reference, ShownValue.Unreadable -> UNREADABLE
    }

    private fun day(date: LocalDate) = dates.weekdayDayMonth(date, withYear = date.year != today.year)

    private fun time(time: LocalTime) = dates.time(time, is24Hour)

    private fun week(monday: LocalDate?) = monday?.let { ranges.format(WeekStart.containing(it)) } ?: PlannerText.INBOX

    private fun ConflictRow.value(column: String): ShownValue? = values.firstOrNull { it.column == column }?.value

    private fun ConflictRow.has(column: String) = values.any { it.column == column }

    private companion object {
        val RESTORES = setOf(ConflictAction.RESTORE, ConflictAction.RESTORE_ONE_OFF)
        const val NONE = "None"
        const val NO_NOTES = "No notes"
        const val UNREADABLE = "Can't be shown"
        const val CHECK = "Check mark"
        const val NOT_CHECKED = "Not checked"
        const val NOT_COMPLETED = "Not completed"
        const val SUBTASKS_LABEL = "Subtasks"
        const val DAYS_OF_WEEK = 7

        /** A version of the notes unit has only its two columns; a whole task shows its subtasks instead. */
        const val CONTENT_COLUMNS = 2
        val SUBTASKS = setOf(ConflictItem.SUBTASK, ConflictItem.SERIES_SUBTASK)

        /** The most titles or tasks one card lists; the rest is counted. */
        const val MAX_LINES = 20
    }
}
