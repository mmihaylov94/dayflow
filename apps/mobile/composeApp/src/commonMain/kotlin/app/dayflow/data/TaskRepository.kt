package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.TemplateItem
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemResult
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ChecklistItem
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.MoveTasksResult
import app.dayflow.task.Occurrence
import app.dayflow.task.ReminderTemplate
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCompletedOrder
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskDueOrder
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskReviewOrder
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.WeekStart
import app.dayflow.task.catchUpFloor
import app.dayflow.task.checklistStructure
import app.dayflow.task.contains
import app.dayflow.task.deadlineFitsWeek
import app.dayflow.task.draftReminderFitsTemplate
import app.dayflow.task.dueOffsetDays
import app.dayflow.task.firstSlotOnOrAfter
import app.dayflow.task.generatedDueDate
import app.dayflow.task.isOccurrenceDate
import app.dayflow.task.isSlot
import app.dayflow.task.occurrenceDates
import app.dayflow.task.planTick
import app.dayflow.task.reminderMinute
import app.dayflow.task.reminderTemplateFor
import app.dayflow.task.seriesStart
import app.dayflow.task.shiftedReminder
import app.dayflow.task.takesReminderTemplateFromDraft
import app.dayflow.task.validateTaskDraft
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * The only entry point to stored tasks. Screens use it through [TaskOperations] and never query database tables.
 *
 * - The API takes IDs and drafts, never [Task] snapshots, and every write either is one focused SQL statement or runs
 *   in one immediate write transaction that reads the row first, so a stale snapshot cannot overwrite newer fields.
 * - Preconditions ([IllegalArgumentException]) are checked before any not-found or validation result and before any
 *   write (C-8). Draft input is otherwise validated by [validateTaskInput] and [validateTaskDraft] before anything is
 *   written, every error reported together in field order.
 * - A change that matches the stored task writes nothing and returns [TaskUnchanged].
 * - Storage exceptions propagate unchanged; they are never reported as an outcome.
 * - It never reads a time zone: "today" is always passed in.
 *
 * Recurrence: a series row (`task_series`) holds the template, rule, anchor, optional last date and a high-water mark
 * (`generated_through`). Each occurrence is an ordinary task row keyed by (series, occurrence date), which is unique.
 * Only [prepareOccurrences] generates dates past the high-water mark; create and edit write only the current row
 * (F-3), except that a split, or adding a repeat that replaces other pieces, regenerates the new series up to the
 * replaced pieces' mark (F-2, K-2). The pieces a recurring task is split into share a chain (C-13). A change at an
 * occurrence's chain position (a split, stop or delete of "This and following", or adding a repeat) ends or cuts back
 * every other active piece still running there ([clearChainFrom]), so no chain position past a piece's high-water mark
 * lies in two active pieces (I-1): a date is never generated twice in a chain, and a stop is never undone.
 *
 * Inbox: a task with no week (`week_start` NULL). A task linked to a series always has a week, so occurrences are never
 * week-less; the preconditions in [TaskOperations] reject anything else before writing.
 *
 * Reminders: a row's `reminder_at` is a local wall-clock time at minute precision, never resolved here. A series may
 * hold a reminder template ([ReminderTemplate]); every occurrence it generates gets the reminder its template gives
 * that occurrence's due date. A new series takes its template from the saved draft when creating a repeating task,
 * adding a repeat to a task that never had a series, or adding a repeat again after its series stopped (a restart,
 * R1-3); a split piece keeps the old series' template unless the reminder itself changed in that save (C-2), and the
 * edited row keeps the draft's (so, unchanged, its stored) reminder. Rows adopted into a new piece keep their own
 * reminder (C-8). Moving a task changes its reminder only when the move also sets a new deadline ([moveTasks], C-4).
 *
 * Content (U-2): a task stores either notes or its own checklist (`task_checklist_items`), as its `content_mode` says;
 * a checklist task's notes are null and a notes task has no items. A save writes only the selected mode, removing the
 * other mode's content in the same transaction. A series stores its content as one unit: a content mode, notes and
 * template items (`series_checklist_items`); each occurrence it generates gets that unit, with its own unchecked copy
 * of the items under new ids. A new series takes the draft's unit, except a split piece when the save left the content
 * unchanged ([split]). Every transaction that deletes task rows ends with the orphan sweep
 * ([TaskChecklistDao.deleteOrphans]).
 *
 * Completion: every complete and reopen goes through [TaskCompletionWriter] inside this repository's transaction
 * (U-1, I1 to I5): completing ticks and flags the outstanding items, reopening unticks the flagged ones.
 */
class TaskRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    private val newTaskId: () -> TaskId = { TaskId.random() },
) : TaskOperations {
    private val dao = database.taskDao()
    private val listDao = database.listDao()
    private val checklistDao = database.taskChecklistDao()
    private val completion = TaskCompletionWriter(database)

    /**
     * The week's tasks in [TaskDisplayOrder]: emitted on collection, then after every committed change that alters
     * the list. Collecting never writes. Storage and mapping errors are delivered through the Flow.
     */
    override fun observeWeek(weekStart: WeekStart): Flow<List<Task>> =
        dao.observeByWeek(weekStart.toStorage())
            .map { rows -> rows.map { it.toTask() }.sortedWith(TaskDisplayOrder) }
            .distinctUntilChanged()

    /**
     * Unfinished tasks due on or before [date], whatever week they are assigned to, in [TaskDueOrder]. Emitted like
     * [observeWeek].
     */
    override fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>> =
        dao.observeUnfinishedDueThrough(date.toStorage())
            .map { rows -> rows.map { it.toTask() }.sortedWith(TaskDueOrder) }
            .distinctUntilChanged()

    /** Tasks with no week (the Inbox), finished or not, in [TaskInboxOrder]. Emitted like [observeWeek]. */
    override fun observeInbox(): Flow<List<Task>> =
        dao.observeInbox()
            .map { rows -> rows.map { it.toTask() }.sortedWith(TaskInboxOrder) }
            .distinctUntilChanged()

    /**
     * Unfinished tasks assigned to a week before [week], never Inbox tasks, in [TaskReviewOrder]. Emitted like
     * [observeWeek]; it never generates occurrences.
     */
    override fun observeUnfinishedBefore(week: WeekStart): Flow<List<Task>> =
        dao.observeUnfinishedBefore(week.toStorage())
            .map { rows -> rows.map { it.toTask() }.sortedWith(TaskReviewOrder) }
            .distinctUntilChanged()

    /** Every completed task, any week or the Inbox, in [TaskCompletedOrder]. Emitted like [observeWeek]. */
    override fun observeCompleted(): Flow<List<Task>> =
        dao.observeCompleted()
            .map { rows -> rows.map { it.toTask() }.sortedWith(TaskCompletedOrder) }
            .distinctUntilChanged()

    /**
     * Unfinished tasks with a reminder, any week or the Inbox, ordered by reminder then id: what the platform reminder
     * check plans from. Not part of [TaskOperations]; reads only. Their [Task.checklistProgress] is always null, so a
     * checklist tick that neither completes nor reopens a task leaves the list equal.
     */
    suspend fun reminderCandidates(): List<Task> =
        dao.findReminderCandidates().map { it.toReminderCandidate() }.sortedWith(ReminderOrder)

    /**
     * [reminderCandidates], emitted on collection and after every committed change that alters the list. A tick alone
     * re-runs the query but emits nothing, so the reminder reconciliation does not re-run.
     */
    fun observeReminderCandidates(): Flow<List<Task>> =
        dao.observeReminderCandidates()
            .map { rows -> rows.map { it.toReminderCandidate() }.sortedWith(ReminderOrder) }
            .distinctUntilChanged()

    /** A reminder candidate without checklist progress, which the reminder check never reads. */
    private fun TaskWithSeries.toReminderCandidate(): Task = toTask().copy(checklistProgress = null)

    /**
     * Whether any series with a reminder template can still generate occurrences on or after [today] (it repeats
     * indefinitely or its last date is on or after [today], and it was not ended before its anchor), so the platform
     * keeps a daily check that generates its coming reminders (C-1). Reads only.
     */
    suspend fun hasActiveReminderTemplate(today: LocalDate): Boolean = dao.hasActiveReminderTemplate(today.toStorage())

    /**
     * Generates the occurrences of every series that has dates left through [through], in one immediate write
     * transaction (F-9). For each such series, every grid date after `max(generated_through, today − 7 days)` and up
     * to `min(through, until_date)` is inserted unless its (series, date) row exists; the high-water mark then moves
     * to that upper bound. Missed dates older than the catch-up window are never stored (U-1).
     *
     * Idempotent. When no series qualifies, including when [through] is at or before every high-water mark (C-9),
     * nothing is written, so observed queries do not re-run.
     */
    override suspend fun prepareOccurrences(today: LocalDate, through: LocalDate) = writeTransaction {
        generateThrough(dao.findSeriesToGenerate(through.toStorage()), today, through)
    }

    /**
     * [prepareOccurrences] restricted to series with a reminder template: what the platform reminder check runs, so
     * reminders keep coming while the app is not opened (C-1). Series without a template are left to [prepareOccurrences]
     * when the planner is browsed, so their absence rule (D-36, U-1: only the last 7 days are caught up) holds (R1-1).
     * Same catch-up floor, idempotence and single transaction. Not part of [TaskOperations].
     */
    suspend fun prepareReminderOccurrences(today: LocalDate, through: LocalDate) = writeTransaction {
        generateThrough(dao.findReminderSeriesToGenerate(through.toStorage()), today, through)
    }

    /** Generates [series] through [through] with the catch-up floor of [today], inside the caller's transaction. */
    private suspend fun generateThrough(series: List<TaskSeriesEntity>, today: LocalDate, through: LocalDate) {
        if (series.isNotEmpty()) {
            val now = clock.nowForStorage().toStorage()
            val floor = catchUpFloor(today)
            series.forEach { row ->
                val until = row.untilDate?.let(LocalDate::parse)
                val upper = if (until == null) through else minOf(through, until)
                val lower = maxOf(LocalDate.parse(row.generatedThrough), floor)
                val items = checklistDao.findSeriesItems(row.id)
                occurrenceDates(row.schedule(), LocalDate.parse(row.anchorDate), lower, upper).forEach { date ->
                    insertOccurrence(row, date, items, now)
                }
                dao.updateGeneratedThrough(row.id, upper.toStorage())
            }
        }
    }

    /** The stored task, or null when no task has [id]. */
    override suspend fun getTask(id: TaskId): Task? = dao.findWithSeriesById(id.value)?.toTask()

    /**
     * Validates [draft] and stores it as a new incomplete task with the caller's [id]. Every call creates a new task;
     * an [id] that already exists fails on the primary key and stores nothing. Invalid input stores nothing.
     *
     * One write transaction stores the task row and, in checklist mode, its items unchecked in draft order (their ids
     * are the draft's). With a repeat it also creates the series ([planNewSeries], which uses [today] for the series
     * start of a Daily or Choose-days repeat), with the draft's reminder as its template and the draft's content mode
     * and checklist structure as its template items, and the task becomes an occurrence of it, possibly moved forward
     * whole weeks with its deadline and reminder. A Daily or Choose-days series also generates the rest of its first
     * week in the same transaction; a Once-per-week series generates nothing further (F-3). A null week stores the task
     * in the Inbox. Any failure, including a reused item id (inserts never replace), stores nothing.
     */
    override suspend fun createTask(draft: TaskDraft, today: LocalDate, id: TaskId): CreateTaskResult {
        requireDraftPreconditions(draft)
        requireTemplateInWindow(stored = null, draft, ChangeScope.THIS_OCCURRENCE)
        val plan = draft.repeat?.let { planNewSeries(it, draft.weekStart, draft.dueDate, today, position = null, current = null) }
        val placed = draft.shiftedByWeeks(plan?.weekShift ?: 0)
        val template = plan?.let { requireSeriesTemplate(placed.reminderAt, placed.dueDate ?: it.rowDate) }
        val input = when (val result = validateDraft(draft, stored = null)) {
            is Rejected -> return result.rejection
            is Accepted -> result.input
        }
        val details = Details(input, placed)
        return writeTransaction {
            val now = clock.nowForStorage().toStorage()
            val series = plan?.let {
                newSeries(details, it, generatedThrough = it.initialRange.upper, now = now, template = template)
            }
            if (series != null) {
                dao.insertSeries(series)
                insertSeriesItems(series.id, details.checklist, now)
            }
            dao.insert(newTaskRow(id, details, series?.id, plan?.rowDate, now))
            insertItems(id, details.checklist.withIndex(), now)
            if (series != null && plan != null && plan.generatesFirstWeek) generate(series, plan.initialRange, now)
            TaskCreated(checkNotNull(dao.findWithSeriesById(id.value)).toTask())
        }
    }

    /** The new row [createTask] stores; with [seriesId], its occurrence on [occurrenceDate]. */
    private fun newTaskRow(id: TaskId, details: Details, seriesId: String?, occurrenceDate: LocalDate?, now: Long) =
        TaskEntity(
            id = id.value,
            title = details.title,
            categoryId = details.category.id,
            notes = details.notes,
            weekStart = details.weekStart.toStorage(),
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            dueDate = details.dueDate?.toStorage(),
            seriesId = seriesId,
            occurrenceDate = occurrenceDate?.toStorage(),
            reminderAt = details.reminderAt?.toReminderStorage(),
            contentMode = details.contentMode.id,
        )

    /**
     * How a new series starts and where the edited row goes (plan revision 003 section A), computed before any write.
     * [rowDate] is the row's occurrence date and [weekShift] the whole weeks its week, deadline and reminder move
     * forward. [anchor] fixes the grid; [dueOffset] is the series' `due_offset_days` (null: undated). [initialRange] is
     * what a create or a repeat added to a task that never had a series generates at once, and its high-water mark;
     * [generatesFirstWeek] is false for Once per week, which keeps the v6 rule of generating nothing beyond the row.
     */
    private class NewSeriesPlan(
        val schedule: RepeatSchedule,
        val anchor: LocalDate,
        val rowDate: LocalDate,
        val weekShift: Int,
        val dueOffset: Int?,
        val initialRange: GenerationRange,
        val generatesFirstWeek: Boolean,
    )

    /**
     * Plans a series created, added to a task that never had a series ([position] null) or restarted at chain position
     * [position], for a draft assigned to [week] and due on [deadline] (null: undated).
     * - Once per week: dated, anchored at the deadline (v6, offset 0). Undated, anchored at [current] (the row's
     *   occurrence date on a restart), else at the week's Monday. The row is never moved and nothing further is
     *   generated.
     * - Daily and Choose days: [seriesStart] with [today]. The anchor is the floor F and the row goes to the slot S,
     *   moved k weeks; F through the end of F's week is generated at once.
     */
    private fun planNewSeries(
        schedule: RepeatSchedule,
        week: WeekStart?,
        deadline: LocalDate?,
        today: LocalDate,
        position: LocalDate?,
        current: LocalDate?,
    ): NewSeriesPlan {
        val assigned = checkNotNull(week) { "A repeating task needs a week" }
        if (schedule.rule == RepeatRule.WEEKLY) {
            val anchor = deadline ?: current ?: assigned.date
            return NewSeriesPlan(
                schedule = schedule,
                anchor = anchor,
                rowDate = anchor,
                weekShift = 0,
                dueOffset = if (deadline != null) 0 else null,
                initialRange = GenerationRange(anchor, anchor),
                generatesFirstWeek = false,
            )
        }
        val start = seriesStart(schedule, assigned, today, deadline, position)
        return NewSeriesPlan(
            schedule = schedule,
            anchor = start.floor,
            rowDate = start.slot,
            weekShift = start.weekShift,
            dueOffset = start.dueOffset,
            initialRange = GenerationRange(start.floor.dayBefore(), WeekStart.containing(start.floor).endDate),
            generatesFirstWeek = true,
        )
    }

    /**
     * The template a new series takes from the draft's [reminder], measured from [base] (the row's deadline, or its
     * occurrence date when undated); null without a reminder. A reminder more than 6 days from [base] fails the
     * precondition before anything is written.
     */
    private fun requireSeriesTemplate(reminder: LocalDateTime?, base: LocalDate): ReminderTemplate? =
        reminder?.let {
            requireNotNull(reminderTemplateFor(base, reminderMinute(it))) {
                "A repeating task's reminder must be within 6 days of its due date or, without one, its occurrence date"
            }
        }

    /**
     * Saves title, category, notes or checklist, week (or the Inbox), due date and reminder together. Keeps the ID,
     * creation time and completion. Invalid input is rejected before anything is written, even when no task has [id].
     * The week rule needs the stored row: when no task has [id] (and the input is valid) the result is [TaskNotFound];
     * otherwise a due date outside the week is rejected only when the save changes the week or the due date (C-1).
     *
     * Checklist (U-2): the save applies the draft's checklist by item id. New ids are inserted unchecked, missing ids
     * are deleted, and existing ids get only their title and position, never their tick, so a tick made while editing
     * survives. A notes-mode save deletes every item; a checklist-mode save clears the notes.
     *
     * [scope] applies only when the stored task [Task.isRecurring]:
     * - [ChangeScope.THIS_OCCURRENCE] updates this row only; its occurrence date and series stay.
     * - [ChangeScope.THIS_AND_FOLLOWING] without a repeat stops the series at this occurrence and deletes its later
     *   unfinished occurrences; with a repeat it splits the series (see [split]). When nothing series-wide changed
     *   (title, category, notes, content mode, checklist structure, due date, reminder and repeat), it only updates this
     *   row, so a week-only change saves and no change returns [TaskUnchanged].
     *
     * A task that does not repeat (no series, or its series stopped at or before it) is updated in place, keeping any
     * stopped-series link as history; adding a repeat makes it the first occurrence of a new series (see [restart] when
     * it already had one). Adding or restarting a Daily or Choose-days repeat uses [today] for its series start
     * ([planNewSeries]), so the row may move forward whole weeks with its deadline and reminder.
     */
    override suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope, today: LocalDate): EditTaskResult {
        requireDraftPreconditions(draft)
        if (validateInput(draft) is TaskInputValidationResult.Invalid) {
            // C-8: a precondition violation is reported ahead of the rejection. Reads only.
            val stored = dao.findWithSeriesById(id.value)?.toTask()
            stored?.let { requireEditPreconditions(it, draft, scope) }
            return (validateDraft(draft, stored) as Rejected).rejection
        }
        return writeTransaction<EditTaskResult> {
            // A row deleted while its editor was open is not found; the week rule needs the stored row (C-1).
            val stored = dao.findWithSeriesById(id.value)?.toTask() ?: return@writeTransaction TaskNotFound(id)
            requireEditPreconditions(stored, draft, scope)
            when (val result = validateDraft(draft, stored)) {
                is Rejected -> result.rejection
                is Accepted -> editStored(stored, Details(result.input, draft), draft.repeat, scope, today)
            }
        }
    }

    /** [validateTaskInput] for [draft]; a checklist-mode draft stores no notes, so its notes are not checked. */
    private fun validateInput(draft: TaskDraft): TaskInputValidationResult = validateTaskInput(
        title = draft.title,
        categoryId = draft.categoryId,
        notes = draft.notes.takeIf { draft.contentMode == TaskContentMode.NOTES },
    )

    /** Every input and draft error ([validateTaskDraft] against [stored]) together, in field order. */
    private fun validateDraft(draft: TaskDraft, stored: Task?): DraftValidation {
        val input = validateInput(draft)
        val errors = (input as? TaskInputValidationResult.Invalid)?.errors.orEmpty() + validateTaskDraft(draft, stored)
        return if (errors.isEmpty()) {
            Accepted(input as TaskInputValidationResult.Valid)
        } else {
            Rejected(TaskInputRejected(errors.sortedBy { it.field.ordinal }))
        }
    }

    private sealed interface DraftValidation
    private class Accepted(val input: TaskInputValidationResult.Valid) : DraftValidation
    private class Rejected(val rejection: TaskInputRejected) : DraftValidation

    /**
     * Assigns every task in [ids] to [week], or to the Inbox when null, in one immediate write transaction that reads
     * every row first. Only rows not already there change (D-17); the series link and occurrence date stay, so a moved
     * occurrence is never generated again (its (series, date) row still exists below the high-water mark). Missing IDs
     * are skipped. With [week] null, a row linked to a series throws [IllegalArgumentException] before anything is
     * written.
     *
     * Deadlines (week-bounded rule): every row that moves to a week must end with a due date in it. [deadlines] resolves
     * a row: [DeadlineChoice.SetTo] a date in [week], which also shifts its reminder by the same number of days at the
     * same time ([shiftedReminder], C-4), or [DeadlineChoice.Clear], which keeps the reminder and is not allowed for a
     * row in a series. A row without a choice keeps its due date and reminder. When any moving row's due date would
     * fall outside [week], or its choice is invalid, nothing is written and [DeadlineConflicts] lists those rows. A move
     * to the Inbox never conflicts and ignores [deadlines]. A moved row's week, due date, reminder and `updated_at` are
     * written in one statement.
     */
    override suspend fun moveTasks(
        ids: Set<TaskId>,
        week: WeekStart?,
        deadlines: Map<TaskId, DeadlineChoice>,
    ): MoveTasksResult = writeTransaction {
        val found = ids.sortedBy { it.value }.mapNotNull { id -> dao.findWithSeriesById(id.value)?.toTask() }
        if (week == null) found.forEach(::requireMayLeaveWeek)
        val missing = ids - found.mapTo(mutableSetOf()) { it.id }
        val toMove = found.filter { it.weekStart != week }
        val choices = if (week == null) emptyMap() else deadlines
        val conflicts = if (week == null) emptyList() else toMove.filter { conflictsWith(week, it, choices[it.id]) }
        if (conflicts.isNotEmpty()) return@writeTransaction DeadlineConflicts(conflicts = conflicts, missing = missing)
        if (toMove.isNotEmpty()) {
            val now = clock.nowForStorage().toStorage()
            toMove.forEach { task ->
                when (val choice = choices[task.id]) {
                    null -> dao.updateWeek(task.id.value, week.toStorage(), now)
                    DeadlineChoice.Clear -> dao.updateWeekAndDeadline(
                        id = task.id.value,
                        weekStart = week.toStorage(),
                        dueDate = null,
                        reminderAt = task.reminderAt?.toReminderStorage(),
                        updatedAt = now,
                    )
                    is DeadlineChoice.SetTo -> dao.updateWeekAndDeadline(
                        id = task.id.value,
                        weekStart = week.toStorage(),
                        dueDate = choice.date.toStorage(),
                        reminderAt = shiftedReminder(task.reminderAt, task.dueDate, choice.date)?.toReminderStorage(),
                        updatedAt = now,
                    )
                }
            }
        }
        val moved = found.map { task ->
            if (task.weekStart == week) task else checkNotNull(dao.findWithSeriesById(task.id.value)).toTask()
        }
        TasksMoved(moved = moved, missing = missing)
    }

    /** Whether moving [task] to [week] with [choice] leaves its deadline outside the week or uses an invalid choice. */
    private fun conflictsWith(week: WeekStart, task: Task, choice: DeadlineChoice?): Boolean = when (choice) {
        null -> !deadlineFitsWeek(week, task.dueDate)
        DeadlineChoice.Clear -> task.occurrence != null
        is DeadlineChoice.SetTo -> !week.contains(choice.date)
    }

    /**
     * Records the current instant as the completion time and ticks every outstanding checklist item, flagged as ticked
     * by the completion (U-1). An already completed task is left untouched.
     */
    override suspend fun completeTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { completion.complete(id.value, clock.nowForStorage().toStorage()) }

    /**
     * Clears the completion time and records the same instant as [Task.reopenedAt], in one statement, and unticks the
     * checklist items the completion flagged (U-1). An incomplete task is left untouched. Only [TaskCompletionWriter]
     * changes `reopened_at`.
     */
    override suspend fun reopenTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { completion.reopen(id.value, clock.nowForStorage().toStorage()) }

    /**
     * Physically removes the task. Confirmation belongs to the UI. The high-water mark keeps a deleted occurrence from
     * being generated again.
     *
     * For a task that [Task.isRecurring], [ChangeScope.THIS_AND_FOLLOWING] also ends the series the day before this
     * occurrence and deletes its later unfinished occurrences, and ends or cuts back every other active piece of its
     * chain from this occurrence's position ([clearChainFrom]); completed ones stay. Otherwise [scope] is ignored.
     *
     * List items linked to the task stay on their lists, unlinked and showing the task's last completion state (U-4),
     * in the same transaction. Rows removed by series operations leave dangling links, which list reads treat as
     * unlinked and unchecked.
     */
    override suspend fun deleteTask(id: TaskId, scope: ChangeScope): DeleteTaskResult =
        writeTransaction<DeleteTaskResult> {
            val stored = dao.findWithSeriesById(id.value)?.toTask()
            val occurrence = stored?.occurrence?.takeIf { it.repeatsAfter }
            when {
                stored == null -> TaskNotFound(id)
                occurrence == null || scope == ChangeScope.THIS_OCCURRENCE -> {
                    detachListItems(stored, clock.nowForStorage().toStorage())
                    dao.deleteById(id.value)
                    checklistDao.deleteOrphans()
                    TaskDeleted(id)
                }
                else -> {
                    val now = clock.nowForStorage().toStorage()
                    val series = seriesOf(id, occurrence)
                    val date = occurrence.occurrenceDate
                    dao.updateUntil(series.id, date.dayBefore().toStorage(), now)
                    detachListItems(stored, now)
                    dao.deleteById(id.value)
                    dao.deleteUnfinishedAfter(series.id, date.toStorage())
                    clearChainFrom(series.chainId, series.positionOf(date), series.id, id.value, now)
                    checklistDao.deleteOrphans()
                    TaskDeleted(id)
                }
            }
        }

    /**
     * The task's checklist items in position order, re-read in one read transaction whenever a task or checklist item
     * changes; null when no task has [id]. A notes task's checklist is empty.
     */
    override fun observeTaskChecklist(id: TaskId): Flow<TaskChecklist?> =
        database.invalidationTracker.createFlow("tasks", "task_checklist_items")
            .map {
                database.useReaderConnection { connection ->
                    connection.deferredTransaction {
                        dao.findById(id.value)?.let {
                            TaskChecklist(id, checklistDao.findItems(id.value).map { item -> item.toChecklistItem() })
                        }
                    }
                }
            }
            .distinctUntilChanged()

    /**
     * Every Checklist-kind list (including a stored `shopping` kind, which reads as Checklist) with its items, re-read
     * in one read transaction whenever a list or item changes. Oldest list first; items in position order.
     */
    override fun observeChecklistTemplates(): Flow<List<ChecklistTemplate>> =
        database.invalidationTracker.createFlow("lists", "list_items")
            .map { database.useReaderConnection { connection -> connection.deferredTransaction { readTemplates() } } }
            .distinctUntilChanged()

    private suspend fun readTemplates(): List<ChecklistTemplate> =
        listDao.findLists().map { it.toItemList() }.filter { it.kind == ListKind.CHECKLIST }.map { list ->
            ChecklistTemplate(
                listId = list.id,
                name = list.name,
                items = listDao.findItems(list.id.value).map { TemplateItem(ListItemId(it.item.id), it.item.title) },
            )
        }

    /**
     * Ticks the item at the current instant, or unticks it, in one immediate write transaction ([planTick]). A request
     * that matches its tick writes nothing.
     * - I1: a tick that leaves the checklist fully checked completes an unfinished task through [TaskCompletionWriter],
     *   and that item is flagged as ticked by the completion. On a task that is already completed it is not flagged.
     * - I2: an untick clears every flag and reopens a completed task through [TaskCompletionWriter].
     * - I3: only a tick completes; an empty checklist has no item to tick.
     */
    override suspend fun setChecklistItemChecked(id: ChecklistItemId, checked: Boolean): ChecklistItemResult =
        writeTransaction {
            val row = checklistDao.findItem(id.value) ?: return@writeTransaction ChecklistItemNotFound(id)
            val taskId = row.taskId
            val stored = checkNotNull(dao.findWithSeriesById(taskId)) { "Checklist item $id has no task" }.toTask()
            val now = clock.nowForStorage().toStorage()
            val before = checklistDao.findItems(taskId).map { it.toChecklistItem() }
            val plan = planTick(before, id, checked, Instant.fromEpochMilliseconds(now))
            val completes = plan.completes && !stored.isCompleted
            val after = if (plan.completes && !completes) plan.items.map { it.unflagged(id) } else plan.items
            completion.writeTicks(before, after, now)
            when {
                completes -> completion.complete(taskId, now)
                plan.reopens -> completion.reopen(taskId, now)
            }
            val task = checkNotNull(dao.findWithSeriesById(taskId)).toTask()
            val item = checkNotNull(checklistDao.findItem(id.value)).toChecklistItem()
            if (after != before) ChecklistItemUpdated(task, item) else ChecklistItemUnchanged(task, item)
        }

    private fun ChecklistItem.unflagged(id: ChecklistItemId): ChecklistItem =
        if (this.id == id) copy(checkedByCompletion = false) else this

    /** Unlinks the list items linked to [task], leaving them checked at its completion time or unchecked. */
    private suspend fun detachListItems(task: Task, now: Long) {
        listDao.detachTask(task.id.value, task.completedAt?.toStorage(), now)
    }

    /** Closes the database. Only tests call this; the process-wide repository stays open. */
    internal fun close() = database.close()

    /**
     * The validated fields a create or edit writes to the row (and to a new series' template). Only the selected
     * content mode is kept (U-2): a checklist-mode draft has null [notes], and a notes-mode draft an empty [checklist].
     * Checklist titles are trimmed.
     */
    private class Details private constructor(
        val title: String,
        val category: Category,
        val notes: String?,
        val contentMode: TaskContentMode,
        val checklist: List<ChecklistDraftItem>,
        val weekStart: WeekStart?,
        val dueDate: LocalDate?,
        val reminderAt: LocalDateTime?,
    ) {
        constructor(input: TaskInputValidationResult.Valid, draft: TaskDraft) : this(
            title = input.title,
            category = input.category,
            notes = input.notes,
            contentMode = draft.contentMode,
            checklist = if (draft.contentMode == TaskContentMode.CHECKLIST) {
                draft.checklist.map { it.copy(title = it.title.trim()) }
            } else {
                emptyList()
            },
            weekStart = draft.weekStart,
            dueDate = draft.dueDate,
            reminderAt = draft.reminderAt?.let(::reminderMinute),
        )

        /** These fields with the week, deadline and reminder moved forward [weeks] whole weeks (series start or split, k > 0). */
        fun shiftedByWeeks(weeks: Int): Details = if (weeks == 0) {
            this
        } else {
            Details(
                title = title,
                category = category,
                notes = notes,
                contentMode = contentMode,
                checklist = checklist,
                weekStart = weekStart?.let { WeekStart.containing(it.date.plusWeeks(weeks)) },
                dueDate = dueDate?.plusWeeks(weeks),
                reminderAt = reminderAt?.let { LocalDateTime(it.date.plusWeeks(weeks), it.time) },
            )
        }
    }

    /** Applies an edit to [stored] inside the caller's write transaction. */
    private suspend fun editStored(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule?,
        scope: ChangeScope,
        today: LocalDate,
    ): EditTaskResult {
        val now = clock.nowForStorage().toStorage()
        val occurrence = stored.occurrence?.takeIf { it.repeatsAfter }
        val storedStructure = checklistStructure(checklistDao.findItems(stored.id.value).map { it.toChecklistItem() })
        // Content is one unit (S-F1-1): mode, notes (null in checklist mode, as in Details) and checklist structure.
        val contentChanged = details.contentMode != stored.contentMode || details.notes != stored.notes ||
            checklistStructure(details.checklist) != storedStructure
        return when {
            occurrence == null && repeat == null -> readBack(stored.id, saveRow(stored.id, details, now))
            occurrence == null -> {
                val schedule = requireNotNull(repeat)
                val previous = stored.occurrence
                if (previous == null) {
                    // Adding a repeat to a task that never had a series: a new chain started where the series-start rule
                    // puts it, with the draft's reminder as its template; the row may move forward whole weeks.
                    val plan = planNewSeries(schedule, details.weekStart, details.dueDate, today, null, null)
                    val placed = details.shiftedByWeeks(plan.weekShift)
                    val template = requireSeriesTemplate(placed.reminderAt, placed.dueDate ?: plan.rowDate)
                    val series = newSeries(placed, plan, plan.initialRange.upper, now, template = template)
                    dao.insertSeries(series)
                    insertSeriesItems(series.id, placed.checklist, now)
                    moveToSeries(stored.id, placed, series.id, plan.rowDate, now)
                    saveChecklist(stored.id, placed, now)
                    if (plan.generatesFirstWeek) generate(series, plan.initialRange, now)
                } else {
                    restart(stored, details, schedule, previous, today, now)
                    checklistDao.deleteOrphans()
                }
                readBack(stored.id, changedRows = 1)
            }
            scope == ChangeScope.THIS_OCCURRENCE || !changesSeries(stored, details, repeat, occurrence, contentChanged) ->
                readBack(stored.id, saveRow(stored.id, details, now))
            repeat == null -> {
                // Stop: this occurrence stays as the recurring task's last; completed later ones stay too.
                val series = seriesOf(stored.id, occurrence)
                val date = occurrence.occurrenceDate
                dao.updateUntil(series.id, date.toStorage(), now)
                dao.deleteUnfinishedAfter(series.id, date.toStorage())
                clearChainFrom(series.chainId, series.positionOf(date), series.id, stored.id.value, now)
                saveRow(stored.id, details, now)
                checklistDao.deleteOrphans()
                readBack(stored.id, changedRows = 1)
            }
            else -> {
                split(stored, details, repeat, occurrence, contentChanged, now)
                checklistDao.deleteOrphans()
                readBack(stored.id, changedRows = 1)
            }
        }
    }

    /**
     * "This and following" with a repeat (F-1, F-2, U-2, C-13), inside the caller's transaction. X is this occurrence:
     * series S, occurrence date D, chain position P = max(D, S's start date) (R-7).
     * 1. The chain's end E is read first (the last date of its active piece with the greatest start; null while open).
     * 2. S ends the day before D and its unfinished occurrences after D are deleted, individually edited ones included.
     *    Every other active piece of the chain still running at P is ended or cut back from P ([clearChainFrom]). G* is
     *    the greatest high-water mark among S and those pieces.
     * 3. A new series N in the same chain, starting at P, is anchored at A, with the draft as template and E as its
     *    last date, so a stop is never undone ([planSplit], plan revision 003 section B). Once per week: A is the
     *    occurrence date D when the due date is unchanged or removed (R-4; this row keeps its own due date), else the
     *    new due date. Daily and Choose days: A is the first slot F on or after max(D, the draft week's Monday), or
     *    after that week's Monday when the draft week is earlier than D's, and the row goes to its slot S. When no slot
     *    is left in the draft's week, S falls k whole weeks later and the row's week, deadline and reminder move by k
     *    weeks, as on create ([planNewSeries]); rows before D are untouched. The today floor never applies. N's reminder
     *    template is the draft's when the reminder changed in this save (measured from the row's deadline, or S when
     *    undated), else S's (C-2). N's content (mode, notes and checklist template items, one unit, S-F1-1) is the
     *    draft's when the mode, notes or checklist structure changed in this save ([contentChanged]), else a copy of
     *    S's (finding 3), so the generated occurrences' mode, notes and items always agree.
     * 4. This row moves to (N, S) with the draft's fields (S = A for Once per week).
     * 5. Completed occurrences of the chain dated on or after P, and stray unfinished ones past their own series' end,
     *    move to N ([adoptFromChain]).
     * 6. N regenerates up to G*, capped at E, never before P ([GenerationRange]; R-3, R-12); a Daily or Choose-days
     *    piece generates from F (never before P) through at least F.
     */
    private suspend fun split(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule,
        occurrence: Occurrence,
        contentChanged: Boolean,
        now: Long,
    ) {
        val old = seriesOf(stored.id, occurrence)
        val date = occurrence.occurrenceDate
        val position = old.positionOf(date)
        val chainEnd = dao.findChainEnd(old.chainId)?.let(LocalDate::parse)
        val split = planSplit(repeat, details, stored, date)
        val placed = details.shiftedByWeeks(split.weekShift)
        // Measured before any write, so an undated reminder outside its window fails with nothing written.
        val template = pieceTemplate(stored, details, old, placed.reminderAt, base = placed.dueDate ?: split.rowDate)
        dao.updateUntil(old.id, date.dayBefore().toStorage(), now)
        dao.deleteUnfinishedAfter(old.id, date.toStorage())
        val cleared = clearChainFrom(old.chainId, position, old.id, stored.id.value, now)

        val highWater = (cleared + old).maxOf { it.highWaterMark() }
        val range = if (repeat.rule == RepeatRule.WEEKLY) {
            GenerationRange.replacing(split.anchor, position, highWater, chainEnd)
        } else {
            GenerationRange.fromFloor(split.anchor, position, listOf(split.anchor, highWater), chainEnd)
        }
        val series = newSeries(
            details = placed,
            schedule = repeat,
            anchor = split.anchor,
            dueOffset = placed.dueDate?.let { if (repeat.rule == RepeatRule.WEEKLY) 0 else dueOffsetDays(repeat, it) },
            generatedThrough = range.upper,
            now = now,
            chainId = old.chainId,
            until = chainEnd,
            startDate = position,
            template = template,
            contentMode = if (contentChanged) placed.contentMode.id else old.contentMode,
            notes = if (contentChanged) placed.notes else old.notes,
        )
        dao.insertSeries(series)
        if (contentChanged) {
            insertSeriesItems(series.id, placed.checklist, now)
        } else {
            copySeriesItems(from = old.id, to = series.id, now)
        }
        moveToSeries(stored.id, placed, series.id, split.rowDate, now)
        saveChecklist(stored.id, placed, now)
        adoptFromChain(series, position, split.rowDate)
        generate(series, range, now)
    }

    /**
     * A split piece's anchor, the edited row's occurrence date and the whole weeks its week, deadline and reminder move
     * forward ([weekShift], decision 003 item 5).
     */
    private class SplitPlan(val anchor: LocalDate, val rowDate: LocalDate, val weekShift: Int = 0)

    /**
     * Plan revision 003 section B for a split of the occurrence on [date] to [schedule]. No today floor.
     * - Once per week: the v6 rule, A = S = [date] when the deadline is unchanged or removed, else the new deadline.
     * - Daily and Choose days, W' the draft's week: A is F, the first slot on or after max([date], W'.monday). When W'
     *   is [date]'s week, S = [date] if it is a slot, else F (both are F); otherwise S is the deadline when it is a slot
     *   on or after F, else F.
     * - When W' is earlier than [date]'s week, F is the first slot on or after W'.monday instead, so the row may sit
     *   before P as the section allows ("the edited row may sit before P"); nothing is generated before P.
     * - When the save changes neither the schedule, the week nor the deadline (a rename, say, of a row moved to another
     *   week by "This occurrence"), S = [date]: the row keeps its slot (R-4) and generation still starts at F.
     * - Otherwise, when S falls after W' (no new slot is left in it, say Fri changed to Tue/Thu on a Friday), the row
     *   moves forward the k whole weeks from W' to S's week with its deadline and reminder, as on create (decision 003
     *   item 5).
     */
    private fun planSplit(schedule: RepeatSchedule, details: Details, stored: Task, date: LocalDate): SplitPlan {
        val due = details.dueDate
        if (schedule.rule == RepeatRule.WEEKLY) {
            val anchor = if (due == null || due == stored.dueDate) date else due
            return SplitPlan(anchor, anchor)
        }
        val week = checkNotNull(details.weekStart) { "A repeating task needs a week" }
        val occurrenceWeek = WeekStart.containing(date)
        val floor = firstSlotOnOrAfter(schedule, if (week < occurrenceWeek) week.date else maxOf(date, week.date))
        val placementUnchanged = schedule == stored.occurrence?.schedule && week == stored.weekStart && due == stored.dueDate
        val slot = when {
            placementUnchanged -> date
            week == occurrenceWeek -> floor
            due != null && due >= floor && isSlot(schedule, due) -> due
            else -> floor
        }
        val weekShift = if (!placementUnchanged && slot > week.endDate) {
            week.date.daysUntil(WeekStart.containing(slot).date) / 7
        } else {
            0
        }
        return SplitPlan(floor, slot, weekShift)
    }

    /**
     * Adding a repeat to an occurrence X that already has a series S, which no longer repeats after it (C-13, I-1, R-9,
     * R-11, R-12), inside the caller's transaction. D is X's occurrence date, P = max(D, S's start date) its chain
     * position and A the new due date.
     * 1. Every other active piece of the chain still running at P is ended or cut back from P ([clearChainFrom]), so
     *    the repeat set last wins from this occurrence on (U-2). S stays (K-1): it has no grid date left at or after P
     *    within its end, and its high-water mark is at or past that end, so it never generates there. G* is the
     *    greatest high-water mark of the pieces cleared.
     * 2. A new series N in the same chain, starting at P, is anchored at A with no end; this row moves to (N, S).
     *    A and S come from [planNewSeries] with P: Once per week dated A = S = the new due date (v6), undated the row's
     *    occurrence date D; Daily and Choose days use the series-start rule with [today] raised to P, so the row may
     *    move forward whole weeks. N's reminder template is
     *    the draft's, within the window, as for a task that never had a series (R1-3): the row may have been edited
     *    since S stopped, so S's template may be stale. For the same reason its content mode and checklist template
     *    items are the draft's.
     * 3. Completed occurrences of the chain dated on or after P, and stray unfinished ones past their own series' end,
     *    move to N ([adoptFromChain]); earlier history keeps its series, rule and fields.
     * 4. N regenerates the range step 1 deleted, never before P and with no catch-up floor, so missed occurrences stay
     *    (K-2, [GenerationRange]). With nothing cleared it generates nothing and its high-water mark is
     *    max(A, P − 1 day). A Daily or Choose-days piece instead generates from F (on or after today and P) through
     *    the later of the end of F's week and the cleared high-water mark.
     */
    private suspend fun restart(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule,
        previous: Occurrence,
        today: LocalDate,
        now: Long,
    ) {
        val old = seriesOf(stored.id, previous)
        val position = old.positionOf(previous.occurrenceDate)
        val plan = planNewSeries(repeat, details.weekStart, details.dueDate, today, position, previous.occurrenceDate)
        val placed = details.shiftedByWeeks(plan.weekShift)
        val template = requireSeriesTemplate(placed.reminderAt, placed.dueDate ?: plan.rowDate)
        val cleared = clearChainFrom(old.chainId, position, old.id, stored.id.value, now)

        val highWater = cleared.maxOfOrNull { it.highWaterMark() }
        val range = if (plan.generatesFirstWeek) {
            GenerationRange.fromFloor(plan.anchor, position, listOfNotNull(plan.initialRange.upper, highWater), until = null)
        } else {
            GenerationRange.replacing(plan.anchor, position, highWater, until = null)
        }
        val series = newSeries(
            details = placed,
            plan = plan,
            generatedThrough = range.upper,
            now = now,
            chainId = old.chainId,
            startDate = position,
            template = template,
        )
        dao.insertSeries(series)
        insertSeriesItems(series.id, placed.checklist, now)
        moveToSeries(stored.id, placed, series.id, plan.rowDate, now)
        saveChecklist(stored.id, placed, now)
        adoptFromChain(series, position, plan.rowDate)
        generate(series, range, now)
    }

    /**
     * Keeps the active pieces of [chainId] from overlapping at chain position [position] and after (I-1, C-13), inside
     * the caller's transaction. Each active piece other than [keepSeriesId] that has no end or ends on or after
     * [position]:
     *
     * | Piece | Its last date becomes | Unfinished occurrences deleted |
     * | --- | --- | --- |
     * | Starts on or after [position] | the day before its anchor, so it generates nothing | all |
     * | Starts before [position] | the day before [position] | those dated on or after [position] |
     *
     * Completed occurrences and the row [keepRowId] are never deleted. Returns the pieces as they were before.
     */
    private suspend fun clearChainFrom(
        chainId: String,
        position: LocalDate,
        keepSeriesId: String,
        keepRowId: String,
        now: Long,
    ): List<TaskSeriesEntity> {
        val pieces = dao.findActivePiecesFrom(chainId, keepSeriesId, position.toStorage())
        pieces.forEach { piece ->
            if (LocalDate.parse(piece.startDate) >= position) {
                dao.updateUntil(piece.id, LocalDate.parse(piece.anchorDate).dayBefore().toStorage(), now)
                dao.deleteUnfinishedInSeries(piece.id, keepRowId)
            } else {
                dao.updateUntil(piece.id, position.dayBefore().toStorage(), now)
                dao.deleteUnfinishedFrom(piece.id, position.toStorage(), keepRowId)
            }
        }
        return pieces
    }

    /**
     * What a new piece generates when it is created: grid dates in ([lower], [upper]]; [upper] is also its high-water
     * mark.
     */
    private class GenerationRange(val lower: LocalDate, val upper: LocalDate) {
        companion object {
            /**
             * A piece anchored at [anchor] at chain position [position] that replaced other pieces (split step 6, K-2):
             * [lower] is max(A, P − 1 day), so never before P and never the anchor row itself, and [upper] is
             * max(A, [highWater]) capped at [until] and never below [lower]. [highWater] is the greatest high-water mark
             * of the pieces it replaced; without one, nothing is generated.
             */
            fun replacing(anchor: LocalDate, position: LocalDate, highWater: LocalDate?, until: LocalDate?): GenerationRange {
                val lower = maxOf(anchor, position.minus(1, DateTimeUnit.DAY))
                return GenerationRange(lower, cap(maxOf(anchor, highWater ?: anchor), until, lower))
            }

            /**
             * A Daily or Choose-days piece whose floor F ([floor], its anchor) may come before the edited row (plan
             * revision 003 sections A and B): [lower] is max(F, P) − 1 day, so F itself is generated and nothing before
             * P; [upper] is the latest of [reach] capped at [until] and never below [lower].
             */
            fun fromFloor(floor: LocalDate, position: LocalDate, reach: List<LocalDate>, until: LocalDate?): GenerationRange {
                val lower = maxOf(floor, position).minus(1, DateTimeUnit.DAY)
                return GenerationRange(lower, cap(reach.maxOrNull() ?: floor, until, lower))
            }

            private fun cap(upper: LocalDate, until: LocalDate?, lower: LocalDate): LocalDate =
                maxOf(lower, if (until == null) upper else minOf(upper, until))
        }
    }

    /**
     * Inserts every grid date of the new [series] in [range] unless present. No catch-up floor applies, so stored
     * missed occurrences deleted from the pieces it replaced are regenerated rather than dropped.
     */
    private suspend fun generate(series: TaskSeriesEntity, range: GenerationRange, now: Long) {
        val items = checklistDao.findSeriesItems(series.id)
        occurrenceDates(series.schedule(), LocalDate.parse(series.anchorDate), range.lower, range.upper)
            .forEach { insertOccurrence(series, it, items, now) }
    }

    /**
     * Inserts the occurrence of [series] on [date] unless its (series, date) row exists. Only an inserted row gets its
     * own unchecked, unflagged copy of the series' template [items], with new ids.
     */
    private suspend fun insertOccurrence(
        series: TaskSeriesEntity,
        date: LocalDate,
        items: List<SeriesChecklistItemEntity>,
        now: Long,
    ) {
        val row = series.occurrenceRow(date, now)
        if (dao.insertOrIgnore(row) != -1L && items.isNotEmpty()) {
            checklistDao.insertItems(
                items.map { item ->
                    TaskChecklistItemEntity(
                        id = ChecklistItemId.random().value,
                        taskId = row.id,
                        title = item.title,
                        position = item.position,
                        checkedAt = null,
                        checkedByCompletion = false,
                        sourceListId = item.sourceListId,
                        sourceItemId = item.sourceItemId,
                        createdAt = now,
                        updatedAt = now,
                    )
                },
            )
        }
    }

    /**
     * Moves the chain's completed occurrences, and its unfinished ones dated after their own series' last date (stray
     * rows a reopen leaves outside a stopped or split series, V-1), to the newly inserted [series] unchanged, keeping
     * their id, completion and edits, when they are dated on or after [position] (R-14), fall on its grid (its anchor
     * included) on or before its last date, and are not on [editedDate], where the edited row already is. One row per
     * date moves, a completed one first, so generation never adds a second row for that date (R-9). The others, including all history before [position] and off-grid stray rows,
     * keep their series, rule and fields; the new piece never generates on an off-grid date. Unfinished rows within
     * their own series' range are not candidates: the caller has already deleted those from [position] on.
     */
    private suspend fun adoptFromChain(series: TaskSeriesEntity, position: LocalDate, editedDate: LocalDate) {
        val schedule = series.schedule()
        val anchor = LocalDate.parse(series.anchorDate)
        val until = series.untilDate?.let(LocalDate::parse)
        val taken = mutableSetOf(editedDate)
        val candidates = dao.findAdoptableInChainFrom(series.chainId, position.toStorage())
        candidates.sortedWith(compareBy({ it.occurrenceDate }, { it.completedAt == null })).forEach { row ->
            val rowDate = LocalDate.parse(checkNotNull(row.occurrenceDate))
            val fits = (until == null || rowDate <= until) && isOccurrenceDate(schedule, anchor, rowDate)
            if (fits && taken.add(rowDate)) dao.updateSeriesLink(row.id, series.id)
        }
    }

    /**
     * The reminder template of a new piece split from [old] (C-2): the draft's when the reminder changed in this save
     * ([details] as entered), measured from [base] (the row's possibly moved deadline or, undated, its new occurrence
     * date) for the row's possibly moved [reminder]; otherwise [old]'s.
     */
    private fun pieceTemplate(
        stored: Task,
        details: Details,
        old: TaskSeriesEntity,
        reminder: LocalDateTime?,
        base: LocalDate,
    ): ReminderTemplate? =
        if (details.reminderAt != stored.reminderAt) requireSeriesTemplate(reminder, base) else old.reminderTemplate()

    /** The chain position of this series' occurrence on [date]: the later of [date] and the series' start (R-7). */
    private fun TaskSeriesEntity.positionOf(date: LocalDate): LocalDate = maxOf(date, LocalDate.parse(startDate))

    private fun TaskSeriesEntity.highWaterMark(): LocalDate = LocalDate.parse(generatedThrough)

    /** The series [occurrence] belongs to; a row's series link is kept by this repository, so it must exist. */
    private suspend fun seriesOf(id: TaskId, occurrence: Occurrence): TaskSeriesEntity {
        val seriesId = occurrence.seriesId.value
        return dao.findSeries(seriesId) ?: throw IllegalStateException("Task $id has missing series $seriesId")
    }

    /**
     * Whether an edit changes anything the series shares: title, category, notes, content mode or checklist structure
     * ([contentChanged]), due date, reminder or repeat (rule and weekdays). Ticks are not part of it.
     */
    private fun changesSeries(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule?,
        occurrence: Occurrence,
        contentChanged: Boolean,
    ): Boolean =
        details.title != stored.title || details.category != stored.category || details.notes != stored.notes ||
            contentChanged || details.dueDate != stored.dueDate || details.reminderAt != stored.reminderAt ||
            repeat != occurrence.schedule

    private suspend fun updateDetails(id: TaskId, details: Details, now: Long): Int = dao.updateDetails(
        id = id.value,
        title = details.title,
        categoryId = details.category.id,
        notes = details.notes,
        weekStart = details.weekStart.toStorage(),
        dueDate = details.dueDate?.toStorage(),
        reminderAt = details.reminderAt?.toReminderStorage(),
        contentMode = details.contentMode.id,
        updatedAt = now,
    )

    /**
     * Writes the row's fields and applies its checklist ([saveChecklist]); returns the rows changed. A change to the
     * items alone still records `updated_at` on the row.
     */
    private suspend fun saveRow(id: TaskId, details: Details, now: Long): Int {
        val rowChanged = updateDetails(id, details, now)
        val itemsChanged = saveChecklist(id, details, now)
        return if (rowChanged == 0 && itemsChanged) dao.touch(id.value, now) else rowChanged
    }

    /**
     * Applies the draft's checklist to the row's stored items by id (finding 8): ids no longer in it are deleted, new
     * ids are inserted unchecked and unflagged, and existing ids get only their title and position. Never writes a tick
     * or completion flag of an existing item. A notes-mode save has no items, so it deletes every stored one (U-2).
     * I5: when it inserts an item into a completed task, it then reopens the task through [TaskCompletionWriter], which
     * unticks the flagged items. It never completes a task (I3). Returns whether any item changed.
     */
    private suspend fun saveChecklist(id: TaskId, details: Details, now: Long): Boolean {
        val storedIds = checklistDao.findItems(id.value).mapTo(mutableSetOf()) { it.id }
        val draftIds = details.checklist.mapTo(mutableSetOf()) { it.id.value }
        val removed = storedIds.filterNot { it in draftIds }
        val deleted = if (removed.isEmpty()) 0 else checklistDao.deleteItems(removed)
        val (existing, added) = details.checklist.withIndex().partition { it.value.id.value in storedIds }
        val renamed = existing.sumOf { (position, item) ->
            checklistDao.updateStructure(item.id.value, item.title, position, now)
        }
        insertItems(id, added, now)
        if (added.isNotEmpty()) completion.reopen(id.value, now)
        return deleted > 0 || renamed > 0 || added.isNotEmpty()
    }

    /** Inserts [items] (with their positions) as unchecked, unflagged items of [taskId]; a reused id throws. */
    private suspend fun insertItems(taskId: TaskId, items: Iterable<IndexedValue<ChecklistDraftItem>>, now: Long) {
        val rows = items.map { (position, item) ->
            TaskChecklistItemEntity(
                id = item.id.value,
                taskId = taskId.value,
                title = item.title,
                position = position,
                checkedAt = null,
                checkedByCompletion = false,
                sourceListId = item.sourceListId,
                sourceItemId = item.sourceItemId,
                createdAt = now,
                updatedAt = now,
            )
        }
        if (rows.isNotEmpty()) checklistDao.insertItems(rows)
    }

    /** Stores [items] as the template items of [seriesId], with new ids, in order. */
    private suspend fun insertSeriesItems(seriesId: String, items: List<ChecklistDraftItem>, now: Long) {
        val rows = items.mapIndexed { position, item ->
            SeriesChecklistItemEntity(
                id = ChecklistItemId.random().value,
                seriesId = seriesId,
                title = item.title,
                position = position,
                sourceListId = item.sourceListId,
                sourceItemId = item.sourceItemId,
                createdAt = now,
                updatedAt = now,
            )
        }
        if (rows.isNotEmpty()) checklistDao.insertSeriesItems(rows)
    }

    /** Copies the template items of series [from] to the new series [to], with new ids, in order. */
    private suspend fun copySeriesItems(from: String, to: String, now: Long) {
        val rows = checklistDao.findSeriesItems(from).map {
            it.copy(id = ChecklistItemId.random().value, seriesId = to, createdAt = now, updatedAt = now)
        }
        if (rows.isNotEmpty()) checklistDao.insertSeriesItems(rows)
    }

    /** Links the row to ([seriesId], [date]) with the draft's fields; a repeat always has a week (precondition). */
    private suspend fun moveToSeries(id: TaskId, details: Details, seriesId: String, date: LocalDate, now: Long) {
        dao.updateDetailsInSeries(
            id = id.value,
            title = details.title,
            categoryId = details.category.id,
            notes = details.notes,
            weekStart = checkNotNull(details.weekStart) { "A task in a series needs a week" }.toStorage(),
            dueDate = details.dueDate?.toStorage(),
            reminderAt = details.reminderAt?.toReminderStorage(),
            contentMode = details.contentMode.id,
            seriesId = seriesId,
            occurrenceDate = date.toStorage(),
            updatedAt = now,
        )
    }

    /** [newSeries] with the schedule, anchor and deadline offset of [plan]. */
    private fun newSeries(
        details: Details,
        plan: NewSeriesPlan,
        generatedThrough: LocalDate,
        now: Long,
        chainId: String? = null,
        startDate: LocalDate = plan.anchor,
        template: ReminderTemplate?,
    ): TaskSeriesEntity = newSeries(
        details = details,
        schedule = plan.schedule,
        anchor = plan.anchor,
        dueOffset = plan.dueOffset,
        generatedThrough = generatedThrough,
        now = now,
        chainId = chainId,
        startDate = startDate,
        template = template,
    )

    /**
     * A new series; without [chainId] it starts its own chain. Its chain position [startDate] defaults to [anchor].
     * [dueOffset] is its `due_offset_days` (null: undated). [template] is its reminder template, null for none.
     * [contentMode] and [notes] default to the draft's; the caller writes its template items right after inserting it.
     */
    private fun newSeries(
        details: Details,
        schedule: RepeatSchedule,
        anchor: LocalDate,
        dueOffset: Int?,
        generatedThrough: LocalDate,
        now: Long,
        chainId: String? = null,
        until: LocalDate? = null,
        startDate: LocalDate = anchor,
        template: ReminderTemplate?,
        contentMode: String = details.contentMode.id,
        notes: String? = details.notes,
    ): TaskSeriesEntity {
        val id = SeriesId.random().value
        return TaskSeriesEntity(
            id = id,
            chainId = chainId ?: id,
            title = details.title,
            categoryId = details.category.id,
            notes = notes,
            repeatRule = schedule.rule.id,
            weekdays = schedule.weekdays.toWeekdaysStorage(),
            dueOffsetDays = dueOffset,
            anchorDate = anchor.toStorage(),
            startDate = startDate.toStorage(),
            untilDate = until?.toStorage(),
            generatedThrough = generatedThrough.toStorage(),
            createdAt = now,
            updatedAt = now,
            reminderOffsetDays = template?.offsetDays,
            reminderTime = template?.time?.toStorage(),
            contentMode = contentMode,
        )
    }

    /**
     * A new incomplete occurrence of this series on [date], in the week containing it, due on [generatedDueDate] (none
     * for an undated series) and with the reminder the series' template gives its deadline, or its date when undated,
     * if any. A catch-up row's reminder may already be past; it is stored anyway and never fires, because it was never
     * scheduled.
     */
    private fun TaskSeriesEntity.occurrenceRow(date: LocalDate, now: Long): TaskEntity {
        val due = generatedDueDate(date, dueOffsetDays)
        return occurrenceRow(date, due, reminderTemplate()?.reminderFor(due ?: date), now)
    }

    private fun TaskSeriesEntity.occurrenceRow(date: LocalDate, due: LocalDate?, reminder: LocalDateTime?, now: Long) = TaskEntity(
        id = newTaskId().value,
        title = title,
        categoryId = categoryId,
        notes = notes,
        weekStart = WeekStart.containing(date).toStorage(),
        createdAt = now,
        updatedAt = now,
        completedAt = null,
        dueDate = due?.toStorage(),
        seriesId = id,
        occurrenceDate = date.toStorage(),
        reminderAt = reminder?.toReminderStorage(),
        contentMode = contentMode,
    )

    /** The stored reminder template; both columns are written together, so exactly one being set fails loudly. */
    private fun TaskSeriesEntity.reminderTemplate(): ReminderTemplate? {
        if (reminderOffsetDays == null && reminderTime == null) return null
        val offset = checkNotNull(reminderOffsetDays) { "Series $id has a reminder time but no offset" }
        val time = checkNotNull(reminderTime) { "Series $id has a reminder offset but no time" }
        return ReminderTemplate(offset, LocalTime.parse(time))
    }

    private fun TaskSeriesEntity.rule(): RepeatRule =
        RepeatRule.fromId(repeatRule) ?: throw IllegalStateException("Series $id has unknown rule '$repeatRule'")

    /** The stored rule and weekdays; weekdays that do not match the rule fail loudly. */
    private fun TaskSeriesEntity.schedule(): RepeatSchedule {
        val days = weekdaysFromStorage(weekdays, "Series $id")
        val rule = rule()
        check((rule == RepeatRule.WEEKDAYS) == days.isNotEmpty()) {
            "Series $id has rule '$repeatRule' with weekdays '$weekdays'"
        }
        return RepeatSchedule(rule, days)
    }

    /** Reads the row back inside the caller's transaction; it exists because the caller found it there. */
    private suspend fun readBack(id: TaskId, changedRows: Int): EditTaskResult {
        val stored = checkNotNull(dao.findWithSeriesById(id.value)).toTask()
        return if (changedRows > 0) TaskUpdated(stored) else TaskUnchanged(stored)
    }

    /** The draft-only precondition: a repeat needs a week (its deadline is optional). */
    private fun requireDraftPreconditions(draft: TaskDraft) {
        require(draft.repeat == null || draft.weekStart != null) { "A repeating task needs a week" }
    }

    /** The preconditions that depend on the stored task; reads nothing itself. */
    private fun requireEditPreconditions(stored: Task, draft: TaskDraft, scope: ChangeScope) {
        require(!stored.isRecurring || scope != ChangeScope.THIS_OCCURRENCE || draft.repeat == stored.occurrence?.schedule) {
            "This occurrence cannot change the repeat"
        }
        if (draft.weekStart == null) requireMayLeaveWeek(stored)
        requireTemplateInWindow(stored, draft, scope)
    }

    /** A task linked to a series, even a stopped one, can never be in the Inbox. */
    private fun requireMayLeaveWeek(task: Task) {
        require(task.occurrence == null) { "Task ${task.id} belongs to a series and needs a week" }
    }

    /** When the save takes the series reminder template from [draft], its reminder must be within the window. */
    private fun requireTemplateInWindow(stored: Task?, draft: TaskDraft, scope: ChangeScope) {
        require(!takesReminderTemplateFromDraft(stored, draft, scope) || draftReminderFitsTemplate(draft)) {
            "A repeating task's reminder must be within 6 days of its due date"
        }
    }

    private suspend fun <R> writeTransaction(block: suspend () -> R): R =
        database.useWriterConnection { connection -> connection.immediateTransaction { block() } }

    /**
     * Runs [update] and reads the row back inside one immediate write transaction. [update] reads the clock itself,
     * after the writer lock is held, so writes to one row commit in timestamp order.
     */
    private suspend fun updateAndReadBack(id: TaskId, update: suspend () -> Int): TaskChangeResult =
        writeTransaction {
            val changedRows = update()
            val stored = dao.findWithSeriesById(id.value)?.toTask()
            when {
                stored == null -> TaskNotFound(id)
                changedRows > 0 -> TaskUpdated(stored)
                else -> TaskUnchanged(stored)
            }
        }

    private fun LocalDate.dayBefore(): LocalDate = minus(1, DateTimeUnit.DAY)

    /** This draft with its week, deadline and reminder moved forward [weeks] whole weeks (series start, k > 0). */
    private fun TaskDraft.shiftedByWeeks(weeks: Int): TaskDraft = if (weeks == 0) {
        this
    } else {
        copy(
            weekStart = weekStart?.let { WeekStart.containing(it.date.plusWeeks(weeks)) },
            dueDate = dueDate?.plusWeeks(weeks),
            reminderAt = reminderAt?.let { LocalDateTime(it.date.plusWeeks(weeks), it.time) },
        )
    }

    private companion object {
        /** [reminderCandidates] order: earliest reminder first, then id. */
        val ReminderOrder: Comparator<Task> = compareBy<Task>({ it.reminderAt }, { it.id.value })
    }
}

/** [weeks] whole weeks later. */
private fun LocalDate.plusWeeks(weeks: Int): LocalDate = plus(weeks * 7, DateTimeUnit.DAY)
