package app.dayflow.backup

import app.dayflow.data.plannedTimeFromStorage
import app.dayflow.data.reminderFromStorage
import app.dayflow.data.scheduleFromStorage
import app.dayflow.lists.ListKind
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

/**
 * Checks a decoded snapshot before anything is written. It rejects exactly the stored values the app's read paths would
 * throw on, and nothing more (critique M1 as refined by review M-1), so any database the app can read restores and
 * nothing restores that the app cannot read. It checks:
 * - ids non-blank and unique per table (delivery marks: task ids);
 * - the database's own uniqueness rules: (series id, occurrence date), `list_items.linked_task_id`,
 *   `checklist_trips.list_id`, and the draft row id 1;
 * - hard links: task → series (with an occurrence date), task subtask → task, series subtask → series, list item →
 *   list ([BackupProblem.DanglingReference]);
 * - task values `TaskMapping` reads: a non-blank category id, content mode and priority ids, `week_start`,
 *   `due_date` and (in a series) `occurrence_date` dates, `reminder_at` ([reminderFromStorage]) and `planned_time`
 *   ([plannedTimeFromStorage]);
 * - series values the task read and occurrence generation read: the repeat rule with its weekdays
 *   ([scheduleFromStorage]), the anchor, start, until and generated-through dates, the reminder template (both parts
 *   or neither, offset within range, a whole-minute time), the planned time, and the (non-blank) category, content
 *   mode and priority ids generation copies into tasks;
 * - a list's kind (legacy `shopping` included).
 *
 * Everything the read path tolerates or normalizes restores unchanged: a non-Monday `week_start`, an `occurrence_date`
 * on a task without a series, an unreadable draft (`toDraftOrNull` loads it as no draft), dangling soft links
 * (`linked_task_id`, template provenance ids, the draft's task and conversion ids, orphan trip rows), delivery marks
 * for tasks not in the file or with unreadable values (the device record skips them) and text lengths.
 */
fun validateBackup(snapshot: BackupSnapshot): BackupValidation {
    val problem = firstProblem(snapshot)
    return if (problem == null) BackupValidation.Valid(snapshot.counts()) else BackupValidation.Invalid(problem)
}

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

    s.editorDraft.draft?.let { draft ->
        if (draft.id != DRAFT_ROW_ID) return invalid("editorDraft", "draft id must be $DRAFT_ROW_ID, found ${draft.id}")
    }

    val seriesIds = s.taskSeries.mapTo(HashSet()) { it.id }
    val occurrences = HashSet<Pair<String, String>>()
    for (task in s.tasks) {
        // Provisional (integration step): categories are a stored catalog now (V2 section 3) that this format does not
        // carry yet, so only a blank id is refused; the catalog checks come with the categories section.
        if (task.categoryId.isBlank()) return invalid("tasks", "task ${task.id} has a blank category")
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
    s.taskSeries.forEach { series -> seriesProblem(series)?.let { return invalid("taskSeries", it) } }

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
    if (series.categoryId.isBlank()) return "series $id has a blank category"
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
    }?.let { "series $id has an unreadable value: $it" }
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
