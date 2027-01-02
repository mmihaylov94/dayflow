package app.dayflow.backup

import app.dayflow.data.BACKED_UP_PREFERENCE_KEYS
import app.dayflow.data.plannedTimeFromStorage
import app.dayflow.data.reminderFromStorage
import app.dayflow.data.scheduleFromStorage
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.goalDatesFit
import app.dayflow.lists.ListKind
import app.dayflow.task.CategoryPaint
import app.dayflow.task.MAX_REPEAT_COUNT
import app.dayflow.task.MIN_REPEAT_COUNT
import app.dayflow.task.categoryNameKey
import app.dayflow.task.ReminderTemplate
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskPriority
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** The result of [validateBackup]. */
sealed interface BackupValidation {
    data class Valid(val counts: BackupCounts) : BackupValidation

    data class Invalid(val problem: BackupProblem) : BackupValidation
}

/** The `editor_draft` row's only id. */
private const val DRAFT_ROW_ID = 1

/** The largest stored goal amount, in hundredths (9 integer digits and 2 decimals, `GOAL_AMOUNT_MAX_INTEGER_DIGITS`). */
private const val MAX_GOAL_HUNDREDTHS = 99_999_999_999L

/**
 * Checks a decoded (and, for version 1, upgraded) snapshot before anything is written, against the file's own catalog
 * and goals, never against this installation (D-149, owner answer Q1 "Reject"). It rejects what the app's read paths
 * would throw on and every broken hard link, and nothing more. It checks:
 * - ids non-blank and unique per section (delivery marks: task ids; collapsed rows: category ids; preferences: keys);
 * - the database's own uniqueness rules: (series id, occurrence date), `list_items.linked_task_id`,
 *   `checklist_trips.list_id`, the draft row id 1, and the category name key ([categoryNameKey]: "РАБОТА" and
 *   "работа" collide);
 * - the catalog: at least one category, each with a non-blank trimmed name (an unknown icon key reads as the default
 *   icon and is kept; a color key that is neither a name nor a custom color renders as Plum and is kept as well, Q1 and AC3.10,
 *   while a missing or non-string color never gets here: the codec refuses it). Since version 4 a key that starts with `#`
 *   is a custom color (D-220) and must be `#RRGGBB` in capitals;
 * - hard links ([BackupProblem.DanglingReference]): task → series (with an occurrence date), task subtask → task,
 *   series subtask → series, list item → list, task and series → category, collapsed row → category, task → goal;
 * - preferences: only [BACKED_UP_PREFERENCE_KEYS] (the internal restore marker is refused), with `true` or `false`;
 * - goals: a known kind, a non-blank name, a target of 1 to [MAX_GOAL_HUNDREDTHS] hundredths (whole units for a
 *   `linked_tasks` goal), a current value of 0 to [MAX_GOAL_HUNDREDTHS] and a unit that is null or non-blank, for both
 *   kinds (a goal switched to linked tasks keeps its old current value and unit); an outcome has a target of 0, no unit,
 *   a known status and readable dates with the start not after the target, and no other kind has any of these details;
 * - draft items and removed items need a draft row;
 * - task values `TaskMapping` reads: content mode and priority ids, `week_start`, `due_date` and (in a series)
 *   `occurrence_date` dates, `reminder_at` ([reminderFromStorage]) and `planned_time` ([plannedTimeFromStorage]);
 * - series values the task read and occurrence generation read: the repeat rule with its weekdays
 *   ([scheduleFromStorage]), the anchor, start, until and generated-through dates, the reminder template (both parts
 *   or neither, offset within range, a whole-minute time), the planned time, and the content mode and priority ids
 *   generation copies into tasks;
 * - a list's kind (legacy `shopping` included).
 *
 * Everything the read path tolerates or normalizes restores unchanged: a non-Monday `week_start`, an `occurrence_date`
 * on a task without a series, an unreadable draft (`toDraftOrNull` loads it as no draft), soft links (the draft's
 * category, initial category, goal, task, list and conversion ids, `linked_task_id`, template provenance ids, orphan
 * trip rows), delivery marks for tasks not in the file or with unreadable values (the device record skips them) and
 * text lengths.
 */
fun validateBackup(snapshot: BackupSnapshot, formatVersion: Int = BackupFormat.VERSION): BackupValidation {
    val problem = firstProblem(snapshot) ?: customColorProblem(snapshot).takeIf { formatVersion >= CUSTOM_COLORS_SINCE }
    return if (problem == null) BackupValidation.Valid(snapshot.counts()) else BackupValidation.Invalid(problem)
}

/** The first format version with custom colors. In an older file such a text was only an unknown key. */
private const val CUSTOM_COLORS_SINCE = 4

private fun customColorProblem(s: BackupSnapshot): BackupProblem? =
    s.categories.firstOrNull { it.hasBrokenCustomColor }?.let { invalid("categories", "category ${it.id} has a malformed custom color") }

/** Whether the color starts like a custom one and is none. */
internal val CategoryRecord.hasBrokenCustomColor: Boolean get() = color.startsWith('#') && CategoryPaint.knownOrNull(color) == null

private fun firstProblem(s: BackupSnapshot): BackupProblem? {
    uniqueIds("tasks", s.tasks.map { it.id })?.let { return it }
    uniqueIds("taskSeries", s.taskSeries.map { it.id })?.let { return it }
    uniqueIds("taskChecklistItems", s.taskChecklistItems.map { it.id })?.let { return it }
    uniqueIds("seriesChecklistItems", s.seriesChecklistItems.map { it.id })?.let { return it }
    uniqueIds("lists", s.lists.map { it.id })?.let { return it }
    uniqueIds("listItems", s.listItems.map { it.id })?.let { return it }
    uniqueIds("legacyChecklistTrips", s.legacyChecklistTrips.map { it.id })?.let { return it }
    uniqueIds("legacyChecklistTripItems", s.legacyChecklistTripItems.map { it.id })?.let { return it }
    uniqueIds("editorDraft", s.editorDraft.items.map { it.itemId }, "item id")?.let { return it }
    uniqueIds("editorDraft", s.editorDraft.removedItems.map { it.itemId }, "removed item id")?.let { return it }
    uniqueIds("reminderDelivery", s.reminderDelivery.map { it.taskId }, "task id")?.let { return it }
    uniqueIds("categories", s.categories.map { it.id })?.let { return it }
    uniqueIds("collapsedCategories", s.collapsedCategories.map { it.categoryId }, "category id")?.let { return it }
    uniqueIds("appPreferences", s.appPreferences.map { it.key }, "key")?.let { return it }
    uniqueIds("goals", s.goals.map { it.id })?.let { return it }

    catalogProblem(s)?.let { return it }
    preferencesProblem(s)?.let { return it }
    s.goals.forEach { goal -> goalProblem(goal)?.let { return invalid("goals", it) } }
    val categoryIds = s.categories.mapTo(HashSet()) { it.id }
    val goalIds = s.goals.mapTo(HashSet()) { it.id }
    s.collapsedCategories.firstOrNull { it.categoryId !in categoryIds }?.let {
        return BackupProblem.DanglingReference("collapsedCategories", it.categoryId, "categories ${it.categoryId}")
    }

    s.editorDraft.draft?.let { draft ->
        if (draft.id != DRAFT_ROW_ID) return invalid("editorDraft", "draft id must be $DRAFT_ROW_ID, found ${draft.id}")
    }
    if (s.editorDraft.draft == null && (s.editorDraft.items.isNotEmpty() || s.editorDraft.removedItems.isNotEmpty())) {
        return invalid("editorDraft", "draft items without a draft")
    }

    val seriesIds = s.taskSeries.mapTo(HashSet()) { it.id }
    val occurrences = HashSet<Pair<String, String>>()
    for (task in s.tasks) {
        if (task.categoryId !in categoryIds) {
            return BackupProblem.DanglingReference("tasks", task.id, "categories ${task.categoryId}")
        }
        task.goalId?.let { goal ->
            if (goal !in goalIds) return BackupProblem.DanglingReference("tasks", task.id, "goals $goal")
        }
        if (TaskContentMode.fromId(task.contentMode) == null) {
            return invalid("tasks", "task ${task.id} has unknown content mode '${task.contentMode}'")
        }
        if (TaskPriority.fromId(task.priority) == null) {
            return invalid("tasks", "task ${task.id} has unknown priority '${task.priority}'")
        }
        unreadable {
            task.weekStart?.let(LocalDate::parse)
            task.dueDate?.let(LocalDate::parse)
            task.reminderAt?.let(::reminderFromStorage)
            task.plannedTime?.let(::plannedTimeFromStorage)
            if (task.seriesId != null) task.occurrenceDate?.let(LocalDate::parse)
        }?.let { return invalid("tasks", "task ${task.id} has an unreadable value: $it") }
        val seriesId = task.seriesId ?: continue
        if (seriesId !in seriesIds) return BackupProblem.DanglingReference("tasks", task.id, "taskSeries $seriesId")
        val date = task.occurrenceDate ?: return invalid("tasks", "task ${task.id} in a series has no occurrence date")
        if (!occurrences.add(seriesId to date)) {
            return invalid("tasks", "series $seriesId has two tasks on $date")
        }
    }
    s.taskSeries.forEach { series ->
        if (series.categoryId !in categoryIds) {
            return BackupProblem.DanglingReference("taskSeries", series.id, "categories ${series.categoryId}")
        }
        seriesProblem(series)?.let { return invalid("taskSeries", it) }
    }

    val taskIds = s.tasks.mapTo(HashSet()) { it.id }
    s.taskChecklistItems.firstOrNull { it.taskId !in taskIds }?.let {
        return BackupProblem.DanglingReference("taskChecklistItems", it.id, "tasks ${it.taskId}")
    }
    s.seriesChecklistItems.firstOrNull { it.seriesId !in seriesIds }?.let {
        return BackupProblem.DanglingReference("seriesChecklistItems", it.id, "taskSeries ${it.seriesId}")
    }

    s.lists.firstOrNull { ListKind.fromId(it.kind) == null }?.let {
        return invalid("lists", "list ${it.id} has unknown kind '${it.kind}'")
    }
    val listIds = s.lists.mapTo(HashSet()) { it.id }
    s.listItems.firstOrNull { it.listId !in listIds }?.let {
        return BackupProblem.DanglingReference("listItems", it.id, "lists ${it.listId}")
    }
    val linked = s.listItems.mapNotNull { it.linkedTaskId }
    linked.firstDuplicate()?.let { return invalid("listItems", "two items are linked to task $it") }

    s.legacyChecklistTrips.map { it.listId }.firstDuplicate()?.let {
        return invalid("legacyChecklistTrips", "list $it has two trips")
    }
    return null
}

/** Why the task read or occurrence generation would throw on [series], or null. */
private fun seriesProblem(series: SeriesRecord): String? {
    val id = series.id
    if (TaskContentMode.fromId(series.contentMode) == null) {
        return "series $id has unknown content mode '${series.contentMode}'"
    }
    if (TaskPriority.fromId(series.priority) == null) return "series $id has unknown priority '${series.priority}'"
    if ((series.reminderOffsetDays == null) != (series.reminderTime == null)) {
        return "series $id has only one part of its reminder template"
    }
    return unreadable {
        scheduleFromStorage(series.repeatRule, series.weekdays, "Series $id")
        LocalDate.parse(series.anchorDate)
        LocalDate.parse(series.startDate)
        LocalDate.parse(series.generatedThrough)
        series.untilDate?.let(LocalDate::parse)
        series.reminderTime?.let { ReminderTemplate(checkNotNull(series.reminderOffsetDays), LocalTime.parse(it)) }
        series.plannedTime?.let(::plannedTimeFromStorage)
    }?.let { "series $id has an unreadable value: $it" } ?: countEndProblem(series)
}

/**
 * The "After N" count rules (F001-3): a count is [MIN_REPEAT_COUNT]..[MAX_REPEAT_COUNT], its anchor is on the
 * schedule's grid so the Nth date exists, and a stored until is that Nth date. A count without an until is recovered
 * before validation ([withRecoveredCountEnds]); a series without a count (no end, a date end or a cut-back piece) is
 * not checked here.
 */
private fun countEndProblem(series: SeriesRecord): String? {
    val count = series.endCount ?: return null
    val id = series.id
    if (count !in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT) {
        return "series $id has repeat count $count outside $MIN_REPEAT_COUNT..$MAX_REPEAT_COUNT"
    }
    val end = countEndDate(series, count)
        ?: return "series $id has repeat count $count, but its anchor ${series.anchorDate} is not on its schedule"
    if (series.untilDate != null && series.untilDate != end.toString()) {
        return "series $id has repeat count $count, which ends on $end, but its until date is ${series.untilDate}"
    }
    return null
}

/** The catalog rules: at least one category, non-blank trimmed names, unique name keys. */
private fun catalogProblem(s: BackupSnapshot): BackupProblem? {
    if (s.categories.isEmpty()) return invalid("categories", "at least one category is required")
    s.categories.firstOrNull { it.name.isBlank() }?.let { return invalid("categories", "category ${it.id} has no name") }
    s.categories.map { categoryNameKey(it.name) }.firstDuplicate()?.let {
        return invalid("categories", "two categories are named '$it'")
    }
    return null
}

/** Only the backed-up keys, with the values the app writes. */
private fun preferencesProblem(s: BackupSnapshot): BackupProblem? {
    s.appPreferences.firstOrNull { it.key !in BACKED_UP_PREFERENCE_KEYS }?.let {
        return invalid("appPreferences", "unknown preference '${it.key}'")
    }
    s.appPreferences.firstOrNull { it.value != "true" && it.value != "false" }?.let {
        return invalid("appPreferences", "preference '${it.key}' must be true or false")
    }
    return null
}

/**
 * Why [goal] cannot be stored or read, or null. A blank or overlong description or plan is kept as it is, like a task's
 * notes: it can be shown and edited, and the server takes it from a restored backup too.
 */
private fun goalProblem(goal: GoalRecord): String? {
    val id = goal.id
    val kind = GoalKind.fromId(goal.kind) ?: return "goal $id has unknown kind '${goal.kind}'"
    if (goal.name.isBlank()) return "goal $id has no name"
    val status = GoalStatus.fromId(goal.status) ?: return "goal $id has unknown status '${goal.status}'"
    if (kind == GoalKind.OUTCOME) {
        if (goal.targetHundredths != 0L || goal.unit != null) return "goal $id is an outcome but has a target"
    } else if (status != GoalStatus.ACTIVE || listOf(goal.description, goal.plan, goal.startDate, goal.targetDate).any { it != null }) {
        return "goal $id is no outcome but has the details of one"
    } else if (goal.targetHundredths !in 1..MAX_GOAL_HUNDREDTHS) {
        return "goal $id has a target out of range"
    }
    unreadable {
        if (!goalDatesFit(goal.startDate?.let(LocalDate::parse), goal.targetDate?.let(LocalDate::parse))) return "goal $id starts after its target date"
    }?.let { return "goal $id has an unreadable date: $it" }
    if (kind == GoalKind.LINKED_TASKS && goal.targetHundredths % 100 != 0L) {
        return "goal $id counts tasks but its target is not whole"
    }
    if (goal.currentHundredths !in 0..MAX_GOAL_HUNDREDTHS) return "goal $id has a current value out of range"
    if (goal.unit != null && goal.unit.isBlank()) return "goal $id has a blank unit"
    return null
}

/**
 * Runs [reads] (the app's own parse and mapping functions) and returns the failure message they throw with, or null.
 * kotlinx-datetime parse failures are [IllegalArgumentException]s; the mappers' own checks throw
 * [IllegalStateException]s.
 */
private inline fun unreadable(reads: () -> Unit): String? = try {
    reads()
    null
} catch (e: IllegalArgumentException) {
    e.message ?: "unreadable"
} catch (e: IllegalStateException) {
    e.message ?: "unreadable"
}

private fun uniqueIds(section: String, ids: List<String>, what: String = "id"): BackupProblem? {
    ids.firstOrNull { it.isBlank() }?.let { return invalid(section, "a blank $what") }
    ids.firstDuplicate()?.let { return invalid(section, "$what $it appears twice") }
    return null
}

private fun <T> List<T>.firstDuplicate(): T? {
    val seen = HashSet<T>(size)
    return firstOrNull { !seen.add(it) }
}

private fun invalid(section: String, detail: String) = BackupProblem.InvalidContent(section, detail)
