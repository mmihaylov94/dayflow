package app.dayflow.sync.rules

import app.dayflow.data.scheduleFromStorage
import app.dayflow.data.toWeekdaysStorage
import app.dayflow.goals.GOAL_TEXT_MAX_CODE_POINTS
import app.dayflow.goals.GOAL_UNIT_MAX_CODE_POINTS
import app.dayflow.goals.GoalAmount
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.goalDatesFit
import app.dayflow.lists.ListKind
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.TombstoneReason
import app.dayflow.sync.WireValues
import app.dayflow.task.CategoryNameValidation
import app.dayflow.task.CategoryPaint
import app.dayflow.task.MAX_REMINDER_OFFSET_DAYS
import app.dayflow.task.MAX_REPEAT_COUNT
import app.dayflow.task.MIN_REPEAT_COUNT
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskContentMode
import app.dayflow.task.WeekStart
import app.dayflow.task.categoryNameKey
import app.dayflow.task.countCodePoints
import app.dayflow.task.deadlineFitsWeek
import app.dayflow.task.isOccurrenceDate
import app.dayflow.task.nthOccurrenceDate
import app.dayflow.task.validateCategoryName
import kotlinx.datetime.LocalDate

/**
 * The catalog of `docs/SYNC_PROTOCOL.md` section 10 with the meaning of the server's planner module,
 * built on the app's own domain functions. Rules are tried in the server's order, so a state that breaks several gives the
 * same one.
 *
 * C4, C5 and the names of C6 are normally met by [resolveReferences] and [freeCategoryName] before a check; here they
 * report what those could not mend. C2 also stands for a parent that was already deleted, where the server answers `deleted`.
 */
internal object ServerInvariants : InvariantCatalog {
    override fun check(before: PlannerState, after: PlannerState, touched: Set<TouchedUnit>): Violation? =
        Check(before, after, touched).violations().firstOrNull()
}

/** Goal amounts have nine integer digits and two decimals. */
private const val MAX_HUNDREDTHS = 99_999_999_999L

/** The columns that only an outcome goal may set (D-218). */
private val OUTCOME_COLUMNS = arrayOf("status", "description", "plan", "start_date", "target_date")

/** The columns of one row that a rule reads. Without columns, only whether the row exists. */
private class Reads(val key: RowKey, vararg val columns: String)

private class Check(private val before: PlannerState, private val after: PlannerState, touched: Set<TouchedUnit>) {
    private val touchedUnits: Map<RowKey, Set<String>> =
        touched.groupBy({ it.key }, { it.unit }).mapValues { (_, units) -> units.toSet() }

    private fun rows(entity: SyncEntity): List<Row> =
        after.rows.filterKeys { it.entity == entity }.map { (key, values) -> Row(key, values, before.rows[key]) }

    private val categories = rows(SyncEntity.CATEGORY)
    private val series = rows(SyncEntity.TASK_SERIES)
    private val tasks = rows(SyncEntity.TASK)
    private val listItems = rows(SyncEntity.LIST_ITEM)

    /** A row of the resulting state. [old] is null for a new one. */
    private inner class Row(val key: RowKey, val values: WireValues, val old: WireValues?) {
        fun changed(vararg columns: String) = differs(Reads(key, *columns))

        /** Whether a rule that reads only these columns of the row has to hold. */
        fun judged(vararg columns: String) = judged(Reads(key, *columns))
    }

    private fun differs(reads: Reads): Boolean {
        val old = before.rows[reads.key]
        val new = after.rows[reads.key]
        return (old == null) != (new == null) || reads.columns.any { old?.get(it) != new?.get(it) }
    }

    private fun touches(reads: Reads): Boolean {
        val units = touchedUnits[reads.key] ?: return false
        val exists = reads.key in after.rows
        return exists != reads.key in before.rows ||
            reads.columns.any { MergeUnits.holding(reads.key.entity, it)?.name in units }
    }

    /** The legacy exception: a rule holds only for a change that touches what it reads, when that really differs. */
    private fun judged(vararg reads: Reads): Boolean = reads.any(::touches) && reads.any(::differs)

    fun violations(): Sequence<Violation> = sequence {
        categories.forEach { categoryName(it); categoryColor(it) }
        series.forEach { content(it); seriesRow(it) }
        tasks.forEach { content(it); taskRow(it) }
        rows(SyncEntity.GOAL).forEach { goal(it) }
        overlaps()
        occurrences()
        children(SyncEntity.TASK_ITEM, "task_id", SyncEntity.TASK)
        children(SyncEntity.SERIES_ITEM, "series_id", SyncEntity.TASK_SERIES)
        children(SyncEntity.LIST_ITEM, "list_id", SyncEntity.LIST)
        catalog()
        (tasks + series).forEach { categoryReference(it) }
        tasks.forEach { goalReference(it) }
        links()
    }

    private suspend fun SequenceScope<Violation>.broken(rule: String, vararg keys: RowKey) = yield(Violation(rule, setOf(*keys)))

    /** T5, for a task and a series. */
    private suspend fun SequenceScope<Violation>.content(row: Row) {
        if (row.judged("content_mode", "notes") && row.values.isChecklist && row.values.isSet("notes")) broken("T5", row.key)
    }

    private suspend fun SequenceScope<Violation>.taskRow(row: Row) {
        val task = row.values
        if (row.judged("planned_time", "due_date") && task.isSet("planned_time") && !task.isSet("due_date")) broken("T1", row.key)
        if (row.judged("week_start", "due_date") && !task.dayFitsWeek()) broken("T2", row.key)
        if (row.judged("series_id", "week_start") && task.isSet("series_id") && !task.isSet("week_start")) broken("T3", row.key)
        if (row.judged("series_id", "occurrence_date")) {
            val dated = if (task.isSet("series_id")) task.date("occurrence_date") != null else !task.isSet("occurrence_date")
            if (!dated) broken("T4", row.key)
        }
    }

    private suspend fun SequenceScope<Violation>.seriesRow(row: Row) {
        val piece = row.values
        val schedule = piece.schedule()
        if (row.judged("repeat_rule", "weekdays") && schedule == null) broken("S1", row.key)
        if (row.judged("reminder_offset_days", "reminder_time")) {
            val none = !piece.isSet("reminder_offset_days") && !piece.isSet("reminder_time")
            val both = piece.number("reminder_offset_days") in -MAX_REMINDER_OFFSET_DAYS..MAX_REMINDER_OFFSET_DAYS.toLong() &&
                piece.time("reminder_time") != null
            if (!none && !both) broken("S2", row.key)
        }
        if (row.judged("until_date", "anchor_date", "repeat_rule", "weekdays", "end_count")) seriesEnd(row, schedule)
    }

    private suspend fun SequenceScope<Violation>.seriesEnd(row: Row, schedule: RepeatSchedule?) {
        val piece = row.values
        val anchor = piece.date("anchor_date")
        val until = piece.date("until_date")
        val count = piece.number("end_count")
        if (anchor == null || (until == null && piece.isSet("until_date"))) return broken("S3", row.key)
        if (row.old != null && row.changed("until_date")) {
            // A stop or a split may end a piece even before its anchor, never later than before, and clears the count.
            val previous = row.old.date("until_date")
            if (until == null || (previous != null && until >= previous)) return broken("S4", row.key)
            if (piece.isSet("end_count")) return broken("S3", row.key)
        }
        val onGrid = schedule != null && isOccurrenceDate(schedule, anchor, anchor)
        if (piece.isSet("end_count")) {
            val fits = schedule != null && onGrid && count != null && count in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT &&
                until == nthOccurrenceDate(schedule, anchor, count.toInt())
            if (!fits) broken("S3", row.key)
        } else if (!onGrid && row.changed("anchor_date", "repeat_rule", "weekdays")) {
            broken("S1", row.key)
        }
    }

    private suspend fun SequenceScope<Violation>.goal(row: Row) {
        val goal = row.values
        val kind = goal.text("kind")?.let(GoalKind::fromId)
        val isOutcome = kind == GoalKind.OUTCOME
        if (row.judged("kind", "target_hundredths") || isOutcome && row.judged("unit")) {
            val target = goal.number("target_hundredths")
            val fits = when (kind) {
                null -> false
                GoalKind.OUTCOME -> target == 0L && !goal.isSet("unit")
                GoalKind.NUMERIC -> target in 1..MAX_HUNDREDTHS
                GoalKind.LINKED_TASKS -> target in 1..MAX_HUNDREDTHS && target?.let(::GoalAmount)?.isWhole == true
            }
            if (!fits) broken("G1", row.key)
        }
        if (row.judged("kind", "current_hundredths") && goal.number("current_hundredths") !in 0..MAX_HUNDREDTHS) broken("G2", row.key)
        if (row.judged("unit") && goal.isSet("unit")) {
            val unit = goal.text("unit")
            if (unit.isNullOrBlank() || unit != unit.trim() || countCodePoints(unit) > GOAL_UNIT_MAX_CODE_POINTS) broken("G3", row.key)
        }
        if (row.judged("kind", *OUTCOME_COLUMNS)) {
            val wasOutcome = row.old?.let { it.text("kind") == GoalKind.OUTCOME.id }
            val plain = (goal.text("status") ?: GoalStatus.ACTIVE.id) == GoalStatus.ACTIVE.id && OUTCOME_COLUMNS.none { it != "status" && goal.isSet(it) }
            if (wasOutcome != null && wasOutcome != isOutcome || !isOutcome && !plain) broken("G4", row.key)
        }
        if (isOutcome) outcome(row)
    }

    private suspend fun SequenceScope<Violation>.outcome(row: Row) {
        val goal = row.values
        if (row.judged("status") && goal.text("status")?.let(GoalStatus::fromId) == null) broken("G5", row.key)
        if (row.judged("start_date", "target_date")) {
            val start = goal.date("start_date")
            val target = goal.date("target_date")
            val real = (start != null || !goal.isSet("start_date")) && (target != null || !goal.isSet("target_date"))
            if (!real || !goalDatesFit(start, target)) broken("G5", row.key)
        }
        for (column in arrayOf("description", "plan")) {
            if (!row.judged(column) || !goal.isSet(column)) continue
            val text = goal.text(column)
            // No rule of the catalog has a name for this one.
            if (text.isNullOrBlank() || countCodePoints(text) > GOAL_TEXT_MAX_CODE_POINTS) broken(UNNAMED_RULE, row.key)
        }
    }

    /** S5: two pieces of a chain may share only positions that both have already generated. */
    private suspend fun SequenceScope<Violation>.overlaps() {
        val columns = arrayOf("anchor_date", "start_date", "until_date", "generated_through")
        series.groupBy { it.values.text("chain_id") }.values.forEach { pieces ->
            pieces.forEachPair { one, other ->
                if (judged(Reads(one.key, *columns), Reads(other.key, *columns)) && one.values.overlaps(other.values)) {
                    broken("S5", one.key, other.key)
                }
            }
        }
    }

    /** T7 and T6. */
    private suspend fun SequenceScope<Violation>.occurrences() {
        val linked = tasks.filter { it.values.isSet("series_id") }
        linked.forEach { task ->
            val owner = RowKey(SyncEntity.TASK_SERIES, task.values.text("series_id").orEmpty())
            if (owner !in after.rows && judged(Reads(task.key, "series_id"), Reads(owner))) broken("T7", task.key)
        }
        linked.groupBy { it.values["series_id"] to it.values["occurrence_date"] }.values.forEach { same ->
            same.forEachPair { one, other ->
                if (one.judged("series_id", "occurrence_date") || other.judged("series_id", "occurrence_date")) {
                    broken("T6", one.key, other.key)
                }
            }
        }
    }

    /** C2 and C1, and the pairing of a subtask that its task's completion ticked with that completion. */
    private suspend fun SequenceScope<Violation>.children(entity: SyncEntity, parentColumn: String, parentEntity: SyncEntity) {
        rows(entity).forEach { item ->
            val parentKey = RowKey(parentEntity, item.values.text(parentColumn).orEmpty())
            val parent = after.rows[parentKey]
            if (parent == null) {
                if (judged(Reads(item.key, parentColumn), Reads(parentKey))) broken("C2", item.key, parentKey)
                return@forEach
            }
            if (entity == SyncEntity.LIST_ITEM) return@forEach
            if (!parent.isChecklist && judged(Reads(item.key, parentColumn), Reads(parentKey, "content_mode"))) {
                broken("C1", item.key, parentKey)
            }
            if (!item.values.isTrue("checked_by_completion")) return@forEach
            if (item.judged("checked_at", "checked_by_completion") && !item.values.isSet("checked_at")) broken(UNNAMED_RULE, item.key)
            val tick = Reads(item.key, parentColumn, "checked_at", "checked_by_completion")
            if (!parent.isSet("completed_at") && judged(tick, Reads(parentKey, "completed_at"))) {
                broken(UNNAMED_RULE, item.key, parentKey)
            }
        }
    }

    /** C6: the name of a category as the app stores it. */
    private suspend fun SequenceScope<Violation>.categoryName(row: Row) {
        if (!row.judged("name")) return
        val name = row.values.text("name")
        val valid = name?.let(::validateCategoryName) as? CategoryNameValidation.Valid
        if (valid == null || valid.name != name) broken("C6", row.key)
    }

    /** A name or a custom color (D-220). An unknown one stays until the color itself is changed. */
    private suspend fun SequenceScope<Violation>.categoryColor(row: Row) {
        if (row.judged("color") && row.values.text("color")?.let(CategoryPaint::knownOrNull) == null) broken(UNNAMED_RULE, row.key)
    }

    /** C6: a category is left, names are unique, and a deleted category names a replacement that leads somewhere. */
    private suspend fun SequenceScope<Violation>.catalog() {
        val deleted = touchedUnits.keys.filter { it.entity == SyncEntity.CATEGORY && it !in after.rows }
        if (categories.isEmpty() && deleted.isNotEmpty()) broken("C6", *deleted.toTypedArray())
        categories.groupBy { categoryNameKey(it.values.text("name").orEmpty()) }.values.forEach { same ->
            same.forEachPair { one, other -> if (one.judged("name") || other.judged("name")) broken("C6", one.key, other.key) }
        }
        deleted.filter { before.tombstones[it]?.reason != TombstoneReason.DELETED }.forEach { key ->
            val next = after.tombstones[key]?.replacedBy?.let { RowKey(SyncEntity.CATEGORY, it) }
            val known = next != null && (next in after.rows || next in after.tombstones)
            if (!known || after.replacementOf(key.id) == null) broken("C6", key)
        }
    }

    /** C4, or C6 when the replacements of the category form a circle, which has no end to move to. */
    private suspend fun SequenceScope<Violation>.categoryReference(row: Row) {
        val category = RowKey(SyncEntity.CATEGORY, row.values.text("category_id").orEmpty())
        if (category in after.rows || !judged(Reads(row.key, "category_id"), Reads(category))) return
        broken(if (after.replacementOf(category.id) == null) "C6" else "C4", row.key)
    }

    private suspend fun SequenceScope<Violation>.goalReference(row: Row) {
        if (!row.values.isSet("goal_id")) return
        val goal = RowKey(SyncEntity.GOAL, row.values.text("goal_id").orEmpty())
        if (goal !in after.rows && judged(Reads(row.key, "goal_id"), Reads(goal))) broken("C5", row.key)
    }

    /** C3. A link whose task was deleted later reads as unlinked, so only a changed link must name a task that exists. */
    private suspend fun SequenceScope<Violation>.links() {
        listItems.forEach { item ->
            if (!item.judged("list_id", "linked_task_id", "checked_at")) return@forEach
            val list = after.rows[RowKey(SyncEntity.LIST, item.values.text("list_id").orEmpty())]
            val linked = item.values.isSet("linked_task_id")
            val checked = item.values.isSet("checked_at")
            val checksOff = list?.text("kind")?.let(ListKind::fromId)?.supportsCheckOff == true
            val task = RowKey(SyncEntity.TASK, item.values.text("linked_task_id").orEmpty())
            if ((!checksOff && (linked || checked)) || (linked && (checked || task !in after.rows))) broken("C3", item.key)
        }
        listItems.filter { it.values.isSet("linked_task_id") }.groupBy { it.values["linked_task_id"] }.values.forEach { same ->
            same.forEachPair { one, other ->
                if (one.judged("linked_task_id") || other.judged("linked_task_id")) broken("C3", one.key, other.key)
            }
        }
    }
}

private val WireValues.isChecklist: Boolean get() = text("content_mode") == TaskContentMode.CHECKLIST.id

/** The week starts on a Monday, and the planned day is in it when both are set. */
private fun WireValues.dayFitsWeek(): Boolean {
    val monday = date("week_start")
    val due = date("due_date")
    if ((monday == null && isSet("week_start")) || (due == null && isSet("due_date"))) return false
    val week = monday?.let(WeekStart::containing)
    return week?.date == monday && deadlineFitsWeek(week, due)
}

/** The rule and its weekdays, or null when they do not form a schedule. */
private fun WireValues.schedule(): RepeatSchedule? {
    val weekdays = text("weekdays")
    if (weekdays == null && isSet("weekdays")) return null
    return try {
        scheduleFromStorage(text("repeat_rule"), weekdays, "A series").takeIf { it.weekdays.toWeekdaysStorage() == weekdays }
    } catch (e: IllegalStateException) {
        null
    }
}

/** Whether both pieces are active on a date that one of them has not generated yet. An unreadable date counts as one. */
private fun WireValues.overlaps(other: WireValues): Boolean {
    val pieces = listOf(this, other)
    val start = pieces.maxOf { maxOf(it.date("start_date") ?: return true, it.date("anchor_date") ?: return true) }
    val last: LocalDate? = pieces.mapNotNull { it.date("until_date") }.minOrNull()
    if (last != null && last < start) return false
    return last == null || pieces.any { last > (it.date("generated_through") ?: return true) }
}

private inline fun <T> List<T>.forEachPair(action: (T, T) -> Unit) {
    for (i in indices) for (j in i + 1 until size) action(this[i], this[j])
}
