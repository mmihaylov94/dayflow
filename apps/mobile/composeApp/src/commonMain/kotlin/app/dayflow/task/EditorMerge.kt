package app.dayflow.task

import app.dayflow.goals.GoalId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * The parts of an editor that are saved, compared and asked about whole (P-95). A task has TITLE to SUBTASK_ORDER (a
 * [SUBTASK] per item), a goal [NAME], [MEASURE] and [CURRENT] and, as an outcome, [STATUS], [DESCRIPTION], [DATES] and
 * [PLAN], a category [NAME], [ICON] and [COLOR], a list [NAME] and a list item [TITLE].
 */
enum class EditUnit {
    TITLE, CATEGORY, PRIORITY, GOAL, SCHEDULE, REMINDER, CONTENT, REPEAT, SUBTASK, SUBTASK_ORDER,
    NAME, ICON, COLOR, MEASURE, CURRENT, STATUS, DESCRIPTION, DATES, PLAN,
}

/** One unit of an editor; [itemId] names the subtask of a [EditUnit.SUBTASK]. */
data class UnitRef(val unit: EditUnit, val itemId: String? = null)

/**
 * A unit the user must decide: [mine] is the editor's value and [stored] the one storage holds now, both as canonical
 * text that is only compared, never shown. Null is an absent value (a removed subtask).
 */
data class UnitConflict(val ref: UnitRef, val mine: String?, val stored: String?)

enum class Keep { MINE, STORED }

/** The user's answer for one unit. It applies only while both values are still the ones it was given for. */
data class Resolution(val ref: UnitRef, val mineSeen: String?, val storedSeen: String?, val keep: Keep) {
    /** This answer as one that fits no values (canonical text is never empty), so [UnitMerger] asks its unit again. */
    fun voided(): Resolution = copy(mineSeen = "", storedSeen = "")

    val isVoided: Boolean get() = mineSeen == "" && storedSeen == ""
}

/** What the editor started from ([baseline]) and the answers given so far. */
data class EditContext<out B>(val baseline: B, val resolutions: List<Resolution> = emptyList())

sealed interface MergeOutcome<out T> {
    data class Merged<T>(val value: T) : MergeOutcome<T>
    data class Conflicts(val units: List<UnitConflict>) : MergeOutcome<Nothing>
}

/** The editable fields of a task as stored when its editor opened. A null [categoryId] is one that no longer exists. */
data class TaskBaselineFields(
    val title: String,
    val categoryId: CategoryId?,
    val priority: TaskPriority,
    val goalId: GoalId?,
    val weekStart: WeekStart?,
    val dueDate: LocalDate?,
    val plannedTime: LocalTime?,
    val reminderAt: LocalDateTime?,
    val contentMode: TaskContentMode,
    val notes: String?,
    val repeat: RepeatSchedule?,
    val repeatEnd: RepeatEnd,
)

/** A subtask of a [TaskBaseline]; its place in the list is its order. */
data class BaselineItem(val id: ChecklistItemId, val title: String)

/** A task as its editor opened with it. Null [items] are not loaded yet: unknown, never empty. */
data class TaskBaseline(val fields: TaskBaselineFields, val items: List<BaselineItem>?)

/** [task] as a baseline. A notes task is known to have no subtasks; a checklist's are unknown until [items] are given. */
fun taskBaseline(task: Task, items: List<ChecklistItem>?): TaskBaseline {
    val repeating = task.occurrence?.takeIf { it.repeatsAfter }
    return TaskBaseline(
        TaskBaselineFields(
            title = task.title,
            categoryId = task.categoryId,
            priority = task.priority,
            goalId = task.goalId,
            weekStart = task.weekStart,
            dueDate = task.dueDate,
            plannedTime = task.plannedTime.takeIf { task.dueDate != null },
            reminderAt = task.reminderAt,
            contentMode = task.contentMode,
            notes = task.notes,
            repeat = repeating?.schedule,
            repeatEnd = repeating?.end ?: RepeatEnd.Never,
        ),
        items = items?.sortedBy { it.position }?.map { BaselineItem(it.id, it.title) }
            ?: emptyList<BaselineItem>().takeIf { task.contentMode == TaskContentMode.NOTES },
    )
}

/** [draft]'s values in the same shape, so both sides of a conflict can be shown the same way. */
fun taskBaseline(draft: TaskDraft): TaskBaseline = TaskBaseline(
    TaskBaselineFields(
        title = draft.title.trim(),
        categoryId = draft.categoryId,
        priority = draft.priority,
        goalId = draft.goalId,
        weekStart = draft.weekStart,
        dueDate = draft.dueDate,
        plannedTime = draft.plannedTime?.let { LocalTime(it.hour, it.minute) },
        reminderAt = draft.reminderAt?.let(::reminderMinute),
        contentMode = draft.contentMode,
        notes = draft.notes?.takeIf { draft.contentMode == TaskContentMode.NOTES },
        repeat = draft.repeat,
        repeatEnd = draft.repeatEnd,
    ),
    if (draft.contentMode == TaskContentMode.CHECKLIST) draft.checklist.map { BaselineItem(it.id, it.title.trim()) } else emptyList(),
)

/**
 * Decides each unit of one editor from its three values and collects the ones only the user can decide. A matching
 * answer decides first. Otherwise the side that changed since the baseline wins, and two different changes ask; an
 * answer given for other values asks again. The editor's own value is returned whenever it equals the chosen one, so a
 * save nobody else touched writes exactly the draft.
 */
class UnitMerger(resolutions: List<Resolution>) {
    private val answers = resolutions.associateBy { it.ref }
    private val found = mutableListOf<UnitConflict>()
    val conflicts: List<UnitConflict> get() = found

    fun <V> pick(ref: UnitRef, base: V, mine: V, stored: V, text: (V) -> String?): V {
        val mineText = text(mine)
        val storedText = text(stored)
        val answer = answers[ref]
        return when {
            mineText == storedText -> mine
            answer != null && answer.mineSeen == mineText && answer.storedSeen == storedText ->
                if (answer.keep == Keep.MINE) mine else stored
            answer == null && mineText == text(base) -> stored
            answer == null && storedText == text(base) -> mine
            else -> mine.also { found += UnitConflict(ref, mineText, storedText) }
        }
    }
}

/** The canonical text of [ref] in [side]: equal texts are equal values. Null is an absent subtask. */
fun canonicalUnit(ref: UnitRef, side: TaskBaseline): String? = side.fields.run {
    when (ref.unit) {
        EditUnit.TITLE -> title.trim()
        EditUnit.CATEGORY -> categoryId?.value
        EditUnit.PRIORITY -> priority.id
        EditUnit.GOAL -> goalId?.value
        EditUnit.SCHEDULE -> "${weekStart?.date}|$dueDate|${plannedTime.takeIf { dueDate != null }}"
        EditUnit.REMINDER -> reminderAt?.toString()
        EditUnit.REPEAT -> repeat?.let { "${it.rule.id}|${it.weekdays.map { day -> day.ordinal }.sorted()}|$repeatEnd" }
        EditUnit.CONTENT -> when (contentMode) {
            TaskContentMode.NOTES -> notes?.takeUnless { it.isBlank() }?.let { "notes|$it" } ?: "notes"
            // Each value carries its length, so no title can imitate a separator.
            TaskContentMode.CHECKLIST ->
                side.items.orEmpty().joinToString("", "checklist|") { "${it.id.value.length}:${it.id.value}${it.title.trim().length}:${it.title.trim()}" }
        }
        EditUnit.SUBTASK -> side.items?.firstOrNull { it.id.value == ref.itemId }?.title?.trim()
        EditUnit.SUBTASK_ORDER -> side.items.orEmpty().joinToString("|") { it.id.value }
        else -> error("${ref.unit} is not a unit of a task")
    }
}

/**
 * Merges [draft], opened on [edit]'s baseline, with the task as [stored] now and its [storedItems]. Every unit is taken
 * whole from one side ([UnitMerger]). While all three sides hold subtasks, each subtask title is a unit of its own and so
 * is the order of the subtasks all three know; a subtask only one side added stays after its nearest earlier neighbor
 * that the user did not move. [TaskDraft.movedItems] stay only with the editor's own order.
 * Otherwise the notes or subtasks are one unit. With a baseline whose subtasks never loaded, the stored content stays.
 */
fun mergeTaskEdit(
    edit: EditContext<TaskBaseline>,
    draft: TaskDraft,
    stored: Task,
    storedItems: List<ChecklistItem>,
): MergeOutcome<TaskDraft> {
    val merger = UnitMerger(edit.resolutions)
    val mine = taskBaseline(draft)
    val current = taskBaseline(stored, storedItems)
    // Null where the stored category is gone: the choice the editor then asked for is the user's only value.
    val base = if (edit.baseline.fields.categoryId != null) edit.baseline else edit.baseline.withCategory(current.fields.categoryId)

    /** Whether the merged draft takes [unit] from storage. */
    fun takesStored(unit: EditUnit): Boolean {
        val ref = UnitRef(unit)
        return merger.pick(ref, base, mine, current) { canonicalUnit(ref, it) } === current
    }
    val s = current.fields
    var merged = draft
    if (takesStored(EditUnit.TITLE)) merged = merged.copy(title = s.title)
    if (takesStored(EditUnit.CATEGORY)) merged = merged.copy(categoryId = s.categoryId)
    if (takesStored(EditUnit.PRIORITY)) merged = merged.copy(priority = s.priority)
    if (takesStored(EditUnit.GOAL)) merged = merged.copy(goalId = s.goalId)
    if (takesStored(EditUnit.SCHEDULE)) merged = merged.copy(weekStart = s.weekStart, dueDate = s.dueDate, plannedTime = s.plannedTime)
    if (takesStored(EditUnit.REMINDER)) merged = merged.copy(reminderAt = s.reminderAt)
    if (takesStored(EditUnit.REPEAT)) merged = merged.copy(repeat = s.repeat, repeatEnd = s.repeatEnd)

    val storedDrafts = storedItems.sortedBy { it.position }.map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) }
    val baseItems = base.items
    val itemwise = listOf(base, mine, current).all { it.fields.contentMode == TaskContentMode.CHECKLIST }
    merged = when {
        baseItems == null -> merged.withContent(s, storedDrafts)
        itemwise -> mergeItems(merger, baseItems.map { it.id }, base, mine, current, draft, storedDrafts).let { (items, moved) ->
            merged.copy(notes = null, checklist = items, movedItems = moved)
        }
        takesStored(EditUnit.CONTENT) -> merged.withContent(s, storedDrafts)
        else -> merged
    }
    return if (merger.conflicts.isEmpty()) MergeOutcome.Merged(merged) else MergeOutcome.Conflicts(merger.conflicts)
}

private fun TaskBaseline.withCategory(id: CategoryId?) = copy(fields = fields.copy(categoryId = id))

private fun TaskDraft.withContent(from: TaskBaselineFields, items: List<ChecklistDraftItem>) = copy(
    contentMode = from.contentMode,
    notes = from.notes,
    checklist = if (from.contentMode == TaskContentMode.CHECKLIST) items else emptyList(),
    movedItems = emptyList(),
)

/** The merged subtasks, and which of them the user moved: none when the stored order stays. */
private fun mergeItems(
    merger: UnitMerger,
    baseIds: List<ChecklistItemId>,
    base: TaskBaseline,
    mine: TaskBaseline,
    stored: TaskBaseline,
    draft: TaskDraft,
    storedItems: List<ChecklistDraftItem>,
): Pair<List<ChecklistDraftItem>, List<ChecklistItemId>> {
    val myItems = draft.checklist
    val myIds = myItems.map { it.id }
    val storedIds = storedItems.map { it.id }
    val mineById = myItems.associateBy { it.id }
    val storedById = storedItems.associateBy { it.id }
    val items = (baseIds + myIds + storedIds).distinct().mapNotNull { id ->
        val ref = UnitRef(EditUnit.SUBTASK, id.value)
        val chosen = merger.pick(ref, base, mine, stored) { canonicalUnit(ref, it) }
        (if (chosen === stored) storedById[id] else mineById[id])?.let { id to it }
    }.toMap()
    val shared = baseIds.toSet() intersect myIds.toSet() intersect storedIds.toSet()
    fun List<ChecklistItemId>.shared() = filter { it in shared }
    val order = UnitRef(EditUnit.SUBTASK_ORDER)
    val chosen = merger.pick(order, baseIds.shared(), myIds.shared(), storedIds.shared()) { ids -> ids.joinToString("|") { it.value } }
    // On a tie the stored order leads, so a subtask added elsewhere keeps its place.
    val myOrderLeads = chosen == myIds.shared() && chosen != storedIds.shared()
    val (lead, other) = if (myOrderLeads) myIds to storedIds else storedIds to myIds
    val moved = if (myOrderLeads) draft.movedItems else emptyList()
    val result = lead.toMutableList()
    other.forEachIndexed { index, id ->
        if (id in result) return@forEachIndexed
        // Following a moved row would take the added one, or an unmoved neighbor, out of the stored order.
        val previous = other.subList(0, index).lastOrNull { it in result && it !in moved }
        result.add(if (previous == null) 0 else result.indexOf(previous) + 1, id)
    }
    return result.mapNotNull { items[it] } to moved
}

/**
 * This editor's context when some of its subtasks have another ID by now ([ids]). The answers hold canonical text, in which
 * a subtask's random ID stands for nothing else.
 */
fun EditContext<TaskBaseline>.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>): EditContext<TaskBaseline> =
    if (ids.isEmpty()) this
    else EditContext(baseline.withItemIds(ids), resolutions.map { it.copy(ref = it.ref.withItemIds(ids), mineSeen = it.mineSeen.withItemIds(ids), storedSeen = it.storedSeen.withItemIds(ids)) })

fun TaskDraft.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>): TaskDraft = if (ids.isEmpty()) this else copy(
    checklist = checklist.map { it.copy(id = ids[it.id] ?: it.id) }.distinctBy { it.id },
    movedItems = movedItems.map { ids[it] ?: it }.distinct(),
)

fun TaskBaseline.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>): TaskBaseline =
    if (ids.isEmpty()) this else copy(items = items?.map { it.copy(id = ids[it.id] ?: it.id) }?.distinctBy { it.id })

/** The question in the IDs of the editor that gets it. */
fun TaskEditConflicts.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>): TaskEditConflicts = if (ids.isEmpty()) this else copy(
    units = units.map { UnitConflict(it.ref.withItemIds(ids), it.mine.withItemIds(ids), it.stored.withItemIds(ids)) },
    mine = mine.withItemIds(ids),
    stored = stored.withItemIds(ids),
)

private fun UnitRef.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>) = itemId?.let { copy(itemId = (ids[ChecklistItemId(it)] ?: ChecklistItemId(it)).value) } ?: this

private fun String?.withItemIds(ids: Map<ChecklistItemId, ChecklistItemId>): String? =
    this?.let { ids.entries.fold(it) { text, (from, to) -> text.replace(from.value, to.value) } }

/** Why values that are each valid cannot be saved together ([TaskEditConflicts.rule]). */
sealed interface MergeRule {
    data object RepeatNeedsWeek : MergeRule
    data object ReminderOutsideWindow : MergeRule

    /** The repeat would end before its [first] day. */
    data class EndBeforeFirst(val first: LocalDate) : MergeRule
}

/** The units that together break [rule]. */
val MergeRule.units: List<EditUnit>
    get() = when (this) {
        MergeRule.RepeatNeedsWeek, is MergeRule.EndBeforeFirst -> listOf(EditUnit.SCHEDULE, EditUnit.REPEAT)
        MergeRule.ReminderOutsideWindow -> listOf(EditUnit.SCHEDULE, EditUnit.REMINDER)
    }

/**
 * The question for a [merged] draft that breaks [rule]: the units of the rule whose two sides differ. Null when there is
 * nothing to choose, or when the user's own values break an end date, which validation explains better.
 */
fun ruleConflicts(rule: MergeRule, draft: TaskDraft, merged: TaskDraft, stored: Task, storedItems: List<ChecklistItem>): TaskEditConflicts? {
    val mine = taskBaseline(draft)
    val current = taskBaseline(stored, storedItems)
    val result = taskBaseline(merged)
    fun differs(unit: EditUnit, a: TaskBaseline, b: TaskBaseline) = UnitRef(unit).let { canonicalUnit(it, a) != canonicalUnit(it, b) }
    if (rule is MergeRule.EndBeforeFirst && rule.units.none { differs(it, mine, result) }) return null
    val units = rule.units.filter { differs(it, mine, current) }
        .map { UnitRef(it) }.map { UnitConflict(it, canonicalUnit(it, mine), canonicalUnit(it, current)) }
    return if (units.isEmpty()) null else TaskEditConflicts(units, mine, current, stored.isRecurring, rule)
}

/**
 * Whether the user already answered that their own day stays, and [merged] holds their own schedule and repeat. A broken
 * [MergeRule.RepeatNeedsWeek] is then theirs to correct: the task belongs to a series, so asking again changes nothing.
 */
fun keepsOwnScheduleAndRepeat(
    resolutions: List<Resolution>,
    draft: TaskDraft,
    merged: TaskDraft,
    stored: Task,
    storedItems: List<ChecklistItem>,
): Boolean {
    val mine = taskBaseline(draft)
    val result = taskBaseline(merged)
    val schedule = UnitRef(EditUnit.SCHEDULE)
    val answer = Resolution(schedule, canonicalUnit(schedule, mine), canonicalUnit(schedule, taskBaseline(stored, storedItems)), Keep.MINE)
    return answer in resolutions &&
        MergeRule.RepeatNeedsWeek.units.map { UnitRef(it) }.all { canonicalUnit(it, mine) == canonicalUnit(it, result) }
}

/**
 * The scope a merged save uses. Another writer may have made the task repeat, or changed its repeat, after the user
 * answered the scope question; keeping one's own repeat over that can only apply to this and the following ones.
 */
fun mergedScope(baseline: TaskBaseline, merged: TaskDraft, stored: Task, scope: ChangeScope): ChangeScope {
    val occurrence = stored.occurrence?.takeIf { it.repeatsAfter } ?: return scope
    val changedElsewhere = baseline.fields.repeat != occurrence.schedule || baseline.fields.repeatEnd != occurrence.end
    val replaces = merged.repeat != occurrence.schedule || merged.repeatEnd != occurrence.end
    return if (changedElsewhere && replaces) ChangeScope.THIS_AND_FOLLOWING else scope
}

/**
 * Whether [draft]'s reminder fits the template window measured from the base date storage will use; true without a
 * reminder or when the save takes no template from the draft.
 * - A "This and following" split uses [splitPlacement] and [splitReminder] (F001 FU1, R3). Its time is the one entered;
 *   a newly picked date is kept as entered, never moved by the split's k weeks, while the stored date with only the time
 *   changed moves with the row. It is measured from the row's deadline moved k weeks or, undated, its new occurrence date
 *   S, and this is the split's only window check: the draft's unmoved deadline is not checked (F002 G1).
 * - Otherwise a due date is the base: a dated reminder moves with the deadline, so its offset is the one
 *   [draftReminderFitsTemplate] checks. An undated Daily or Choose-days series starts at [seriesStart]'s slot (a restart
 *   from the row's chain [position]), and Once per week stays on the row's date, or the week's Monday for a new series;
 *   the reminder is placed there by [startReminder].
 */
fun reminderFitsSeriesBase(
    stored: Task?,
    draft: TaskDraft,
    scope: ChangeScope,
    today: LocalDate,
    position: LocalDate? = stored?.occurrence?.occurrenceDate,
): Boolean {
    val reminder = draft.reminderAt ?: return true
    val schedule = draft.repeat ?: return true
    val week = draft.weekStart ?: return true
    if (!takesReminderTemplateFromDraft(stored, draft, scope)) return true
    val occurrence = stored?.occurrence
    if (splitsRecurringSeries(stored, draft, scope) && stored != null && occurrence != null) {
        val placement = splitPlacement(
            occurrenceDate = occurrence.occurrenceDate,
            storedSchedule = occurrence.schedule,
            storedWeek = stored.weekStart,
            storedDeadline = stored.dueDate,
            schedule = schedule,
            week = week,
            deadline = draft.dueDate,
        )
        val placed = splitReminder(placement, occurrence.occurrenceDate, draft.dueDate, reminder, stored.reminderAt)
        return placed == null || reminderTemplateFor(placement.reminderBase, placed) != null
    }
    if (draft.dueDate != null) return draftReminderFitsTemplate(draft)
    val (slot, weekShift) = when (schedule.rule) {
        RepeatRule.WEEKLY -> (occurrence?.occurrenceDate ?: week.date) to 0
        else -> seriesStart(schedule, week, today, null, position).let { it.slot to it.weekShift }
    }
    val placed = startReminder(weekShift, deadline = null, reminder, stored?.reminderAt) ?: return true
    return reminderTemplateFor(slot, placed) != null
}

/** Merges the one text a list or list item has; [mine] is already valid. */
fun mergeText(unit: EditUnit, edit: EditContext<String>, mine: String, stored: String): MergeOutcome<String> {
    val merger = UnitMerger(edit.resolutions)
    val value = merger.pick(UnitRef(unit), edit.baseline, mine, stored) { it }
    return if (merger.conflicts.isEmpty()) MergeOutcome.Merged(value) else MergeOutcome.Conflicts(merger.conflicts)
}

/**
 * The open conflict question of one editor, kept in its state so a rotation keeps the answers. [answers] also holds
 * the confirmed ones of the questions this one followed, for the units no longer asked. An answer counts only for the
 * values it was given for.
 */
data class EditorConflict(
    val units: List<UnitConflict>,
    val answers: Map<UnitRef, Resolution> = emptyMap(),
    /** Units whose stored value changed after the user had answered. */
    val changedAgain: Set<UnitRef> = emptySet(),
    val rule: MergeRule? = null,
    val isOpen: Boolean = true,
    /** The user tapped Save in the question; only then do the answers apply. */
    val isConfirmed: Boolean = false,
) {
    fun keepOf(ref: UnitRef): Keep? {
        val unit = units.firstOrNull { it.ref == ref }
        return answers[ref]?.takeIf { unit != null && it.mineSeen == unit.mine && it.storedSeen == unit.stored }?.keep
    }

    val answered: Int get() = units.count { keepOf(it.ref) != null }
    val isComplete: Boolean get() = answered == units.size

    fun answer(ref: UnitRef, keep: Keep): EditorConflict {
        val unit = units.firstOrNull { it.ref == ref } ?: return this
        return copy(answers = answers + (ref to Resolution(ref, unit.mine, unit.stored, keep)))
    }

    /** The answers a save sends: none until the user confirmed them. */
    val resolutions: List<Resolution> get() = if (isConfirmed) answers.values.toList() else emptyList()
}

/**
 * The question after a save found [units]. Answers from [previous] to these units stay while both values are the same; a
 * question about a [rule] starts unanswered, since the last answers led to it. An answer to a unit not asked now stays
 * only if [previous] was confirmed: this save sent it and the next one needs it too. A save without answers settled that
 * unit by itself, so the old answer would only ask about it again once its values differ.
 */
fun nextConflict(previous: EditorConflict?, units: List<UnitConflict>, rule: MergeRule? = null): EditorConflict {
    val before = previous?.answers.orEmpty()
    val asked = units.associateBy { it.ref }
    val kept = before.filter { (ref, answer) ->
        val unit = asked[ref] ?: return@filter previous?.isConfirmed == true
        rule == null && answer.mineSeen == unit.mine && answer.storedSeen == unit.stored
    }
    val changedAgain = units.filter { unit -> before[unit.ref]?.let { it.mineSeen == unit.mine && it.storedSeen != unit.stored } == true }
    return EditorConflict(units, kept, changedAgain.mapTo(mutableSetOf()) { it.ref }, rule)
}
