package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.goals.GoalId
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.TemplateItem
import app.dayflow.sync.SyncEntity
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemResult
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ConversionAlreadySaved
import app.dayflow.task.ConversionSource
import app.dayflow.task.ConvertSubtaskResult
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.DeleteChecklistItemResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditContext
import app.dayflow.task.EditTaskResult
import app.dayflow.task.MergeOutcome
import app.dayflow.task.MergeRule
import app.dayflow.task.MoveTasksResult
import app.dayflow.task.Occurrence
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskEditConflicts
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.keepsOwnScheduleAndRepeat
import app.dayflow.task.mergeTaskEdit
import app.dayflow.task.mergedScope
import app.dayflow.task.openSubtaskCount
import app.dayflow.task.Keyed
import app.dayflow.task.MAX_REPEAT_COUNT
import app.dayflow.task.MIN_REPEAT_COUNT
import app.dayflow.task.ReminderTemplate
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SplitPlacement
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCompletedOrder
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInboxOrder
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskPlanOrder
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.TaskSearchResult
import app.dayflow.task.TASK_SEARCH_LIMIT
import app.dayflow.task.CompletionFilter
import app.dayflow.task.SchedulingFilter
import app.dayflow.task.SortKeys
import app.dayflow.task.reminderFitsSeriesBase
import app.dayflow.task.ruleConflicts
import app.dayflow.task.searchKey
import app.dayflow.task.taskBaseline
import app.dayflow.task.taskDisplayOrder
import app.dayflow.task.taskReviewOrder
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
import app.dayflow.task.generatedDueDate
import app.dayflow.task.isOccurrenceDate
import app.dayflow.task.occurrenceDates
import app.dayflow.task.planTick
import app.dayflow.task.reminderMinute
import app.dayflow.task.reminderTemplateFor
import app.dayflow.task.repeatEndUntil
import app.dayflow.task.seriesStart
import app.dayflow.task.splitPlacement
import app.dayflow.task.splitReminder
import app.dayflow.task.splitsRecurringSeries
import app.dayflow.task.startReminder
import app.dayflow.task.shiftedReminder
import app.dayflow.task.takesReminderTemplateFromDraft
import app.dayflow.task.validateTaskDraft
import app.dayflow.task.validateTaskInput
import app.dayflow.task.withItemIds
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The only entry point to stored tasks. Screens use it through [TaskOperations] and never query database tables.
 *
 * - The API takes IDs and drafts, never [Task] snapshots, and every write either is one focused SQL statement or runs
 *   in one immediate write transaction that reads the row first, so a stale snapshot cannot overwrite newer fields.
 * - A transaction outside a group changes at most as many rows as [TransactionBudget] allows. Generation and a move of more
 *   tasks run in several transactions, each complete on its own; any other larger write is one `edit` group.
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
 * lies in two active pieces (I-1): a date is never generated twice in a chain, and a stop is never undone except by an
 * explicit repeat end edit on "This and following" (V2, revising P-22).
 *
 * Repeat end (V2): a series piece may end after a count (`end_count`, its Nth grid date stored as `until_date`) or on a
 * date; generation never passes `until_date`. A piece with an end starts at the saved row's own slot (owner decision
 * U2), so nothing before it is generated. Each occurrence's [Occurrence.end] is read from its chain's end piece, a count
 * as the slots left from that occurrence ([toTasksWithEnds]).
 *
 * Order: week lists in [taskDisplayOrder], the review in [taskReviewOrder] (both with the catalog positions read in the
 * same read transaction as the rows), the Backlog in [TaskInboxOrder], the planned-day overview in [TaskPlanOrder].
 *
 * Categories (V2 section 3): a row stores its category's stable id. Create, edit and conversion check, inside their write
 * transaction, that the category exists ([TaskInputError.CategoryUnknown] otherwise, nothing written); a category
 * delete reassigns rows and series ([CategoryRepository]), so generation always uses an existing category.
 *
 * Search keys: every statement that writes a title or notes also writes its [searchKey] (`title_key`, `notes_key`, and
 * `task_checklist_items.title_key`), so [observeSearch] matches case-insensitively in SQL.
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
 * of the items. Generated ids are derived from the series and the date ([OccurrenceIds]); every other id is random. A new
 * series takes the draft's unit, except a split piece when the save left the content unchanged ([split]). Every transaction that deletes task rows ends with the orphan sweep
 * ([TaskChecklistDao.deleteOrphans]).
 *
 * Completion: every complete and reopen goes through [TaskCompletionWriter] inside this repository's transaction
 * (U-1, I1 to I4, D-91): a manual completion with open items needs the user's [OpenSubtaskChoice] (Complete all ticks
 * and flags the outstanding items, Keep subtasks open ticks none), reopening unticks the flagged ones. Subtask clone,
 * delete, restore and conversion never write a completion, and a save that adds items no longer reopens (I5 withdrawn).
 *
 * Goals (V2 section 4): a create or edit writes [TaskDraft.goalId] to `tasks.goal_id` of the created or edited row only,
 * in the same transaction, and only when that goal still exists (otherwise no goal). An edit writes it only after the
 * edit is accepted, so a rejected save writes no goal and a goal-only change reports Updated. Series rows hold no goal, so
 * no link spreads from the edited row or a template to generated occurrences or split pieces (P-43), and adopted rows
 * keep their own. The one way a generated row gets a link is the same-date carry-over (D-114): when a "This and
 * following" split or a restart deletes an unfinished linked occurrence of the chain and, in the same transaction, the
 * new piece inserts a row on that same date, the new row gets that goal ([goalCarry]; a date whose deleted rows had two
 * different goals, and the edited row's own date, carry none). Stop, delete-following and rolling generation carry
 * nothing, so their deleted rows' links are removed. Deleting a row removes its link. Goal rows themselves belong to
 * [GoalRepository].
 */
class TaskRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    private val ids: OccurrenceIds,
    epoch: DataEpochCounter = DataEpochCounter(),
    private val budget: TransactionBudget = TransactionBudget(),
) : TaskOperations, TaskSearchOperations {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.taskDao()
    private val syncDao = database.syncDao()
    private val conflictDao = database.conflictDao()

    /** The new IDs that Undo gave restored subtasks since the app started. Such a subtask can lose that ID again while its Undo record lives. */
    private val usedUndos = MutableStateFlow(emptySet<String>())
    private val categoryDao = database.categoryDao()
    private val listDao = database.listDao()
    private val checklistDao = database.taskChecklistDao()
    private val goalDao = database.goalDao()
    private val draftDao = database.editorDraftDao()
    private val completion = TaskCompletionWriter(database)

    /**
     * The week's tasks in [taskDisplayOrder] with the catalog positions read with them: emitted on collection, then after
     * every committed change that alters the list (a category reorder included). Collecting never writes. Storage and
     * mapping errors are delivered through the Flow.
     */
    override fun observeWeek(weekStart: WeekStart): Flow<List<Task>> =
        observeCategoryOrdered(::taskDisplayOrder) { dao.findByWeek(weekStart.toStorage()) }

    /**
     * Unfinished tasks planned on or before [date], whatever week they are assigned to, in [TaskPlanOrder]. Emitted like
     * [observeWeek].
     */
    override fun observeUnfinishedDueThrough(date: LocalDate): Flow<List<Task>> =
        observeTasks(TaskPlanOrder) { dao.findUnfinishedDueThrough(date.toStorage()) }

    /** Tasks with no week (the Backlog), finished or not, in [TaskInboxOrder]. Emitted like [observeWeek]. */
    override fun observeInbox(): Flow<List<Task>> = observeTasks(TaskInboxOrder) { dao.findInbox() }

    /**
     * Unfinished tasks assigned to a week before [week], never Inbox tasks, in [taskReviewOrder] with the catalog
     * positions. Emitted like [observeWeek]; it never generates occurrences.
     */
    override fun observeUnfinishedBefore(week: WeekStart): Flow<List<Task>> =
        observeCategoryOrdered(::taskReviewOrder) { dao.findUnfinishedBefore(week.toStorage()) }

    /** Every completed task, any week or the Inbox, in [TaskCompletedOrder]. Emitted like [observeWeek]. */
    override fun observeCompleted(): Flow<List<Task>> = observeTasks(TaskCompletedOrder) { dao.findCompleted() }

    /**
     * The tasks [query] finds, sorted by [order]: read on collection and again whenever a table a task row reads
     * ([TASK_READ_TABLES]) changes, each time in one read transaction ([readTasks]). Equal lists are not re-emitted.
     */
    private fun observeTasks(order: Comparator<Task>, query: suspend () -> List<TaskWithSeries>): Flow<List<Task>> =
        database.invalidationTracker.createFlow(*TASK_READ_TABLES)
            .map { readTasks(query).sortedWith(order) }
            .distinctUntilChanged()

    /**
     * The tasks [query] finds, sorted by the comparator [order] builds from the catalog positions: the rows, their chain
     * pieces and the positions are read in one read transaction, so the order matches the rows (V2 section 3). Re-read
     * like [observeTasks]; equal lists are not re-emitted.
     */
    private fun observeCategoryOrdered(
        order: ((CategoryId) -> Int) -> Comparator<Task>,
        query: suspend () -> List<TaskWithSeries>,
    ): Flow<List<Task>> =
        database.invalidationTracker.createFlow(*TASK_READ_TABLES)
            .map {
                database.useReaderConnection { connection ->
                    connection.deferredTransaction {
                        val positions = categoryDao.readPositions()
                        dao.toTasksWithEnds(query()).sortedWith(order(positions))
                    }
                }
            }
            .distinctUntilChanged()

    /**
     * The search (V2 section 3, AC-CS19 to AC-CS27): every stored task [query] matches, in SQL ([TaskDao.search]) with
     * its order and a cap of [TASK_SEARCH_LIMIT] (one more row is read to set [TaskSearchResult.truncated]). Re-read in
     * one read transaction whenever a task, series, subtask or category changes; equal results are not re-emitted.
     * Reads only: it never generates occurrences, so the row count is unchanged.
     */
    override fun observeSearch(query: TaskSearchQuery): Flow<TaskSearchResult> =
        database.invalidationTracker.createFlow(*TASK_READ_TABLES)
            .map { database.useReaderConnection { connection -> connection.deferredTransaction { search(query) } } }
            .distinctUntilChanged()

    private suspend fun search(query: TaskSearchQuery): TaskSearchResult {
        val range = query.plannedDay.range
        val scheduling = query.scheduling
        val rows = dao.search(
            textKey = query.textKey,
            categoryCount = query.categories.size,
            categoryIds = query.categories.map { it.value }.ifEmpty { listOf("") },
            priorityCount = query.priorities.size,
            priorities = query.priorities.map { it.id }.ifEmpty { listOf("") },
            status = when (query.status) {
                CompletionFilter.ALL -> 0
                CompletionFilter.INCOMPLETE -> 1
                CompletionFilter.COMPLETED -> 2
            },
            scheduling = when (scheduling) {
                SchedulingFilter.All -> 0
                is SchedulingFilter.Week -> 1
                SchedulingFilter.Backlog -> 2
            },
            week = (scheduling as? SchedulingFilter.Week)?.week?.toStorage(),
            hasRange = range != null,
            from = range?.start?.toStorage(),
            to = range?.endInclusive?.toStorage(),
            undated = query.plannedDay.undated,
            limit = TASK_SEARCH_LIMIT + 1,
        )
        val tasks = dao.toTasksWithEnds(rows)
        return TaskSearchResult(tasks.take(TASK_SEARCH_LIMIT), truncated = tasks.size > TASK_SEARCH_LIMIT)
    }

    /**
     * The tasks [query] finds with their repeat ends ([toTasksWithEnds]), the query and the chain pieces read in one read
     * transaction, so a row's count end is computed from the pieces stored with it (code review D014 m1).
     */
    private suspend fun readTasks(query: suspend () -> List<TaskWithSeries>): List<Task> =
        database.useReaderConnection { connection -> connection.deferredTransaction { dao.toTasksWithEnds(query()) } }

    /** The stored task [id] with its repeat end, or null; inside a transaction, a consistent read. */
    private suspend fun find(id: String): Task? = dao.findTaskWithEnd(id)

    /**
     * Unfinished tasks with a reminder, any week or the Inbox, ordered by reminder then id: what the platform reminder
     * check plans from. Not part of [TaskOperations]; reads only. Their [Task.checklistProgress] is always null, so a
     * checklist tick that neither completes nor reopens a task leaves the list equal.
     */
    suspend fun reminderCandidates(): List<Task> =
        toReminderCandidates(readTasks { dao.findReminderCandidates() }).sortedWith(ReminderOrder)

    /**
     * [reminderCandidates], emitted on collection and after every committed change that alters the list. A tick alone
     * re-runs the query but emits nothing, so the reminder reconciliation does not re-run.
     */
    fun observeReminderCandidates(): Flow<List<Task>> =
        observeTasks(ReminderOrder) { dao.findReminderCandidates() }
            .map { tasks -> toReminderCandidates(tasks) }
            .distinctUntilChanged()

    /** Reminder candidates without checklist progress, which the reminder check never reads. */
    private fun toReminderCandidates(tasks: List<Task>): List<Task> = tasks.map { it.copy(checklistProgress = null) }

    /**
     * Whether any series with a reminder template can still generate occurrences on or after [today] (it repeats
     * indefinitely or its last date is on or after [today], and it was not ended before its anchor), so the platform
     * keeps a daily check that generates its coming reminders (C-1). Reads only.
     */
    suspend fun hasActiveReminderTemplate(today: LocalDate): Boolean = dao.hasActiveReminderTemplate(today.toStorage())

    /**
     * Generates the occurrences of every series that has dates left through [through] (F-9). For each such series, every
     * grid date after `max(generated_through, today − 7 days)` and up to `min(through, until_date)` is inserted unless its
     * slot is taken ([planOccurrence]); the high-water mark then moves to that upper bound. Missed dates older than the
     * catch-up window are never stored (U-1).
     *
     * It runs in as many write transactions as the change limit needs ([generateStep]). Each leaves whole occurrences and
     * the mark that covers them, so after a failure or a stop between two of them the next call continues there.
     *
     * Idempotent. When no series qualifies, including when [through] is at or before every high-water mark (C-9), no write
     * transaction is opened, so observed queries do not re-run.
     */
    override suspend fun prepareOccurrences(today: LocalDate, through: LocalDate) =
        generateInSteps(today, through, remindersOnly = false)

    /**
     * [prepareOccurrences] restricted to series with a reminder template: what the platform reminder check runs, so
     * reminders keep coming while the app is not opened (C-1). Series without a template are left to [prepareOccurrences]
     * when the planner is browsed, so their absence rule (D-36, U-1: only the last 7 days are caught up) holds (R1-1).
     * Same catch-up floor, idempotence and steps. Not part of [TaskOperations].
     */
    suspend fun prepareReminderOccurrences(today: LocalDate, through: LocalDate) =
        generateInSteps(today, through, remindersOnly = true)

    /** Runs [generateStep] until no series has dates left. Each step moves at least one high-water mark, so this ends. */
    private suspend fun generateInSteps(today: LocalDate, through: LocalDate, remindersOnly: Boolean) {
        while (seriesToGenerate(through, remindersOnly).isNotEmpty()) {
            writeTransaction(WriteOrigin.GENERATED) {
                generateStep(seriesToGenerate(through, remindersOnly), today, through)
            }
        }
    }

    private suspend fun seriesToGenerate(through: LocalDate, remindersOnly: Boolean): List<TaskSeriesEntity> =
        if (remindersOnly) dao.findReminderSeriesToGenerate(through.toStorage()) else dao.findSeriesToGenerate(through.toStorage())

    /**
     * Generates [series] through [through] with the catch-up floor of [today], inside the caller's transaction, and stops
     * before the first occurrence that would exceed the change limit. A series it stops in gets the date of its last
     * handled occurrence as its high-water mark. An occurrence too large for a transaction of its own is one `edit` group
     * with the advance to its date, and nothing else.
     */
    private suspend fun WriteScope.generateStep(series: List<TaskSeriesEntity>, today: LocalDate, through: LocalDate) {
        val now = clock.nowForStorage().toStorage()
        val floor = catchUpFloor(today)
        var changes = 0
        series.forEach { row ->
            // The advance of its high-water mark changes the series row, whatever is generated.
            if (++changes > budget.limit) return
            val until = row.untilDate?.let(LocalDate::parse)
            val upper = if (until == null) through else minOf(through, until)
            val lower = maxOf(LocalDate.parse(row.generatedThrough), floor)
            val items = checklistDao.findSeriesItems(row.id)
            var handled: LocalDate? = null
            occurrenceDates(row.schedule(), LocalDate.parse(row.anchorDate), lower, upper).forEach { date ->
                val occurrence = planOccurrence(row, date, items, now)
                if (occurrence != null) {
                    if (changes + occurrence.changes > budget.limit) {
                        if (changes > 1) {
                            // The next step starts with this occurrence.
                            handled?.let { dao.updateGeneratedThrough(row.id, it.toStorage()) }
                            return
                        }
                        // Nothing is written yet, so not even a transaction of its own would hold it.
                        budget.groupIfOver(
                            this,
                            taskChanges(occurrence.row.id, occurrence.items.map { it.id }).add(SyncEntity.TASK_SERIES, listOf(row.id)),
                            "occurrence_generate",
                        ) {
                            put("taskId", occurrence.row.id)
                            put("seriesId", row.id)
                            put("occurrenceDate", date.toStorage())
                        }
                        insertOccurrence(occurrence)
                        dao.updateGeneratedThrough(row.id, date.toStorage())
                        return
                    }
                    changes += occurrence.changes
                    insertOccurrence(occurrence)
                }
                handled = date
            }
            dao.updateGeneratedThrough(row.id, upper.toStorage())
        }
    }

    /** The changes of a write to task [id] and its [items]. */
    private fun taskChanges(id: String, items: List<String>): WireChanges =
        WireChanges().add(SyncEntity.TASK, listOf(id)).add(SyncEntity.TASK_ITEM, items)

    /** The stored task, or null when no task has [id]. */
    override suspend fun getTask(id: TaskId): Task? = database.useReaderConnection { connection ->
        connection.deferredTransaction { find(id.value) }
    }

    /**
     * Validates [draft] and stores it as a new incomplete task with the caller's [id]. Every call creates a new task;
     * an [id] that already exists fails on the primary key and stores nothing. Invalid input stores nothing.
     *
     * One write transaction stores the task row and, in checklist mode, its items unchecked in draft order (their ids
     * are the draft's). With a repeat it also creates the series ([planNewSeries], which uses [today] for the series
     * start of a Daily or Choose-days repeat), with the draft's reminder as its template and the draft's content mode
     * and checklist structure as its template items, and the task becomes an occurrence of it, possibly moved forward
     * whole weeks with its deadline. A dated reminder moves with the deadline; an undated one is kept as entered, since
     * on create every reminder is picked in this save ([startReminder], F001 FU1). A Daily or Choose-days series also generates the rest of its first
     * week in the same transaction; a Once-per-week series generates nothing further (F-3). A null week stores the task
     * in the Inbox. Any failure, including a reused item id (inserts never replace), stores nothing. Without a repeat,
     * more items than the change limit allows make the create one `edit` group; with one it always is a group.
     *
     * Repeat end (V2): with Never the above holds unchanged. With an end date or a count (owner decision U2) the series
     * starts at the saved row's own slot S instead: its anchor and start are S, nothing before S is generated, a count
     * is counted from S (its Nth grid date becomes the series' last date, with `end_count` N) and the first generation is
     * capped at that last date. An end date before S is refused ([TaskInputError.RepeatEndBeforeFirst]) and a count
     * outside 1..999 too ([TaskInputError.RepeatCountOutOfRange]), with nothing written.
     */
    override suspend fun createTask(draft: TaskDraft, today: LocalDate, id: TaskId): CreateTaskResult {
        val prepared = when (val result = prepareNewTask(draft, today)) {
            is NewTaskRejected -> return result.rejection
            is NewTask -> result
        }
        return writeTransaction {
            unknownCategory(prepared.details.categoryId)?.let { return@writeTransaction it }
            if (prepared.plan != null) {
                group(seriesCreate(id, draft))
            } else {
                budget.groupIfOver(this, prepared.changes(id), "task_create") {
                    put("taskId", id.value)
                    putDraft(draft)
                }
            }
            insertNewTask(id, prepared, clock.nowForStorage().toStorage())
            TaskCreated(checkNotNull(find(id.value)))
        }
    }

    /** What [prepareNewTask] decided before any write: the task to insert, or its rejection. */
    private sealed interface NewTaskPlan

    /**
     * A valid new task: its validated, placed [details], its series [plan] (null without a repeat), [template] and the
     * draft's [goalId] (checked against the stored goals inside the transaction).
     */
    private class NewTask(
        val details: Details,
        val plan: NewSeriesPlan?,
        val template: ReminderTemplate?,
        val goalId: GoalId?,
    ) : NewTaskPlan

    /** The changes of storing this task as [id] without a repeat. */
    private fun NewTask.changes(id: TaskId): WireChanges = taskChanges(id.value, details.checklist.map { it.id.value })

    private class NewTaskRejected(val rejection: TaskInputRejected) : NewTaskPlan

    /**
     * The checks and planning of a create, run before any transaction ([createTask] and [convertSubtaskToTask], m7):
     * the draft preconditions and the template window throw first (C-8), then the series is planned with [today] and the
     * draft validated. Reads and writes nothing.
     */
    private fun prepareNewTask(draft: TaskDraft, today: LocalDate): NewTaskPlan {
        requireDraftPreconditions(draft)
        requireTemplateInWindow(stored = null, draft, ChangeScope.THIS_OCCURRENCE)
        // A count validation refuses is planned as no end: the row's slot is the same, so the reminder-window
        // precondition below still runs first (C-8), and validation then refuses the count before anything is written.
        val planEnd = if (draft.repeatEnd.isCountOutOfRange()) RepeatEnd.Never else draft.repeatEnd
        val plan = draft.repeat?.let {
            planNewSeries(it, draft.weekStart, draft.dueDate, today, position = null, current = null, end = planEnd)
        }
        val weekShift = plan?.weekShift ?: 0
        val placed = draft.shiftedByWeeks(weekShift, startReminder(weekShift, draft.dueDate, draft.reminderAt, null))
        val template = plan?.let { requireSeriesTemplate(placed.reminderAt, placed.dueDate ?: it.rowDate) }
        val input = when (val result = validateDraft(draft, stored = null, firstSlot = plan?.rowDate)) {
            is Rejected -> return NewTaskRejected(result.rejection)
            is Accepted -> result.input
        }
        return NewTask(Details(input, placed), plan, template, draft.goalId)
    }

    /**
     * Inserts the [prepared] task as [id] at [now] inside the caller's write transaction; opens none itself, so a caller
     * may combine it with other writes ([convertSubtaskToTask], m7). Stores the series and its template items when it
     * repeats, the row, its items unchecked, and a Daily or Choose-days series' first week. A reused id throws.
     */
    private suspend fun WriteScope.insertNewTask(id: TaskId, prepared: NewTask, now: Long) {
        val details = prepared.details
        val plan = prepared.plan
        val series = plan?.let {
            newSeries(details, it, generatedThrough = it.initialRange.upper, now = now, template = prepared.template)
        }
        if (series != null) {
            dao.insertSeries(series)
            insertSeriesItems(series.id, details.checklist, now)
        }
        dao.insert(newTaskRow(id, details, series?.id, plan?.rowDate, now).copy(goalId = existingGoal(prepared.goalId)))
        insertItems(id, details.checklist, SortKeys.initial(details.checklist.size), now)
        if (series != null && plan != null && plan.generatesFirstWeek) generate(series, plan.initialRange, now)
    }

    /**
     * Creates [draft] as [createTask] does and deletes [source]'s item from its parent in the same immediate write
     * transaction (AC-TA23, m7): the preconditions and validation are decided first ([prepareNewTask]); inside the
     * transaction a task [id] that already exists returns [ConversionAlreadySaved] (AC-TA25), a rejection returns
     * [TaskInputRejected], and otherwise the task is inserted ([insertNewTask]) and the item, when it still exists with
     * task [ConversionSource.parentTaskId], is deleted, which writes no other item. No completion is written,
     * so the parent never completes (AC-TA18). A failure anywhere rolls everything back.
     */
    override suspend fun convertSubtaskToTask(
        source: ConversionSource,
        draft: TaskDraft,
        today: LocalDate,
        id: TaskId,
    ): ConvertSubtaskResult {
        val prepared = prepareNewTask(draft, today)
        return writeTransaction {
            find(id.value)?.let { return@writeTransaction ConversionAlreadySaved(it) }
            val itemId = currentItem(source.itemId).value
            val task = when (prepared) {
                is NewTaskRejected -> return@writeTransaction prepared.rejection
                is NewTask -> prepared
            }
            unknownCategory(task.details.categoryId)?.let { return@writeTransaction it }
            val now = clock.nowForStorage().toStorage()
            val row = checklistDao.findItem(itemId)
            val removes = row != null && row.taskId == source.parentTaskId.value
            // The server takes a conversion only together with the source's delete; without one this is a create.
            if (removes) {
                group(
                    WriteIntent(GroupKind.CONVERT, "subtask_convert", source.parentTaskId.value) {
                        put("itemId", itemId)
                        put("taskId", id.value)
                        putDraft(draft)
                    },
                )
            } else if (task.plan != null) {
                group(seriesCreate(id, draft))
            } else {
                budget.groupIfOver(this, task.changes(id), "subtask_convert") {
                    put("parentTaskId", source.parentTaskId.value)
                    put("itemId", itemId)
                    put("taskId", id.value)
                    putDraft(draft)
                }
            }
            insertNewTask(id, task, now)
            if (removes) {
                checklistDao.deleteItems(listOf(itemId))
            }
            SubtaskConverted(checkNotNull(find(id.value)), sourceRemoved = removes)
        }
    }

    /** The new row [createTask] stores; with [seriesId], its occurrence on [occurrenceDate]. */
    private fun newTaskRow(id: TaskId, details: Details, seriesId: String?, occurrenceDate: LocalDate?, now: Long) =
        TaskEntity(
            id = id.value,
            title = details.title,
            titleKey = searchKey(details.title),
            categoryId = details.categoryId.value,
            notes = details.notes,
            notesKey = details.notes?.let(::searchKey),
            weekStart = details.weekStart.toStorage(),
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            dueDate = details.dueDate?.toStorage(),
            seriesId = seriesId,
            occurrenceDate = occurrenceDate?.toStorage(),
            reminderAt = details.reminderAt?.toReminderStorage(),
            contentMode = details.contentMode.id,
            priority = details.priority.id,
            plannedTime = details.plannedTime?.toStorage(),
        )

    /**
     * How a new series starts and where the edited row goes (plan revision 003 section A), computed before any write.
     * [rowDate] is the row's occurrence date and [weekShift] the whole weeks its week and deadline move forward (its
     * reminder: [startReminder]). [anchor] fixes the grid; [dueOffset] is the series' `due_offset_days` (null: undated). [initialRange] is
     * what a create or a repeat added to a task that never had a series generates at once, and its high-water mark;
     * [generatesFirstWeek] is false for Once per week, which keeps the v6 rule of generating nothing beyond the row.
     * [until] and [endCount] are the series' last date and "After N" count from the draft's repeat end ([limitOf]).
     */
    private class NewSeriesPlan(
        val schedule: RepeatSchedule,
        val anchor: LocalDate,
        val rowDate: LocalDate,
        val weekShift: Int,
        val dueOffset: Int?,
        val initialRange: GenerationRange,
        val generatesFirstWeek: Boolean,
        val until: LocalDate?,
        val endCount: Int?,
    )

    /**
     * Plans a series created, added to a task that never had a series ([position] null) or restarted at chain position
     * [position], for a draft assigned to [week] and due on [deadline] (null: undated), ending as [end] says.
     * - Once per week: dated, anchored at the deadline (v6, offset 0). Undated, anchored at [current] (the row's
     *   occurrence date on a restart), else at the week's Monday. The row is never moved and nothing further is
     *   generated. The anchor is the first slot S, so an end is counted from it.
     * - Daily and Choose days: [seriesStart] with [today]. The row goes to the slot S, moved k weeks. With
     *   [RepeatEnd.Never] the anchor is the floor F and F through the end of F's week is generated at once (D-67). With
     *   an end (owner decision U2) the anchor is S, nothing before S is generated, and S through the end of S's week,
     *   capped at the last date, is generated at once.
     */
    private fun planNewSeries(
        schedule: RepeatSchedule,
        week: WeekStart?,
        deadline: LocalDate?,
        today: LocalDate,
        position: LocalDate?,
        current: LocalDate?,
        end: RepeatEnd,
    ): NewSeriesPlan {
        val assigned = checkNotNull(week) { "A repeating task needs a week" }
        if (schedule.rule == RepeatRule.WEEKLY) {
            val anchor = deadline ?: current ?: assigned.date
            val limit = limitOf(schedule, anchor, end)
            return NewSeriesPlan(
                schedule = schedule,
                anchor = anchor,
                rowDate = anchor,
                weekShift = 0,
                dueOffset = if (deadline != null) 0 else null,
                initialRange = GenerationRange(anchor, anchor),
                generatesFirstWeek = false,
                until = limit.until,
                endCount = limit.count,
            )
        }
        val start = seriesStart(schedule, assigned, today, deadline, position)
        val limit = limitOf(schedule, start.slot, end)
        val anchor = if (end == RepeatEnd.Never) start.floor else start.slot
        val lower = anchor.dayBefore()
        val weekEnd = WeekStart.containing(anchor).endDate
        return NewSeriesPlan(
            schedule = schedule,
            anchor = anchor,
            rowDate = start.slot,
            weekShift = start.weekShift,
            dueOffset = start.dueOffset,
            initialRange = GenerationRange(lower, limit.until?.let { maxOf(lower, minOf(weekEnd, it)) } ?: weekEnd),
            generatesFirstWeek = true,
            until = limit.until,
            endCount = limit.count,
        )
    }

    /** A new piece's last date ([until], null: none) and "After N" ([count], null: not a count end). */
    private class Limit(val until: LocalDate?, val count: Int?)

    /**
     * The [Limit] a new piece of [schedule] gets for [end], counted from its first slot [first] ([repeatEndUntil]). A
     * count outside 1..999 fails with [IllegalStateException]: validation refuses it before any series is planned
     * ([TaskInputError.RepeatCountOutOfRange]), so reaching here with one is a bug, never an endless series.
     */
    private fun limitOf(schedule: RepeatSchedule, first: LocalDate, end: RepeatEnd): Limit = when (end) {
        RepeatEnd.Never -> Limit(null, null)
        is RepeatEnd.OnDate -> Limit(end.date, null)
        is RepeatEnd.AfterCount -> {
            // Validation refuses such a count before any series is planned (code review D014 m2); never store it endless.
            check(end.count in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT) { "Repeat count ${end.count} reached planning unvalidated" }
            Limit(repeatEndUntil(schedule, first, end), end.count)
        }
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
     * are deleted, and existing ids get only their title and sort key, never their tick, so a tick made while editing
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
     *
     * V2: priority and planned time are saved with the row and, like the title, are part of the series template, so a
     * change to them on a recurring occurrence is a series change. The repeat end ([TaskDraft.repeatEnd]) is a series
     * change too; [ChangeScope.THIS_OCCURRENCE] cannot change it (precondition). A new piece with an end date or a count
     * starts at the edited row's slot S (owner decision U2; see [split] and [restart]); an end date before S is refused
     * ([TaskInputError.RepeatEndBeforeFirst]) with nothing written. That check needs a valid title, category and notes,
     * so a draft whose input is also invalid reports only the input errors.
     *
     * With [edit] the draft is merged with the row as this transaction reads it, and every check above runs on the
     * merged draft ([editMerged]).
     */
    override suspend fun editTask(
        id: TaskId,
        draft: TaskDraft,
        scope: ChangeScope,
        today: LocalDate,
        edit: EditContext<TaskBaseline>?,
    ): EditTaskResult {
        requireDraftPreconditions(draft)
        if (edit != null) return editMerged(id, draft, scope, today, edit)
        if (validateInput(draft) is TaskInputValidationResult.Invalid) {
            // C-8: a precondition violation is reported ahead of the rejection. Reads only.
            val stored = getTask(id)
            stored?.let { requireEditPreconditions(it, draft, scope) }
            return (validateDraft(draft, stored, firstSlot = null) as Rejected).rejection
        }
        return writeTransaction<EditTaskResult> {
            // A row deleted while its editor was open is not found; the week rule needs the stored row (C-1).
            val stored = find(id.value) ?: return@writeTransaction TaskNotFound(id)
            checkAndEdit(stored, draft.withItemIds(movedItems(draft.checklist.map { it.id })), scope, today)
        }
    }

    /** Checks the valid-input [draft] against [stored] and writes it, inside the caller's transaction. */
    private suspend fun WriteScope.checkAndEdit(stored: Task, draft: TaskDraft, scope: ChangeScope, today: LocalDate): EditTaskResult {
        requireEditPreconditions(stored, draft, scope)
        val input = validateInput(draft) as TaskInputValidationResult.Valid
        val firstSlot = newPieceFirstSlot(stored, Details(input, draft), draft, scope, today)
        return when (val result = validateDraft(draft, stored, firstSlot)) {
            is Rejected -> result.rejection
            // The category check returns its rejection first; V2 section 4: the goal is written to this row only,
            // and only after the edit is accepted, so a rejected save leaves no goal link behind (R2).
            is Accepted -> unknownCategory(result.input.categoryId)
                ?: applyGoal(
                    editStored(stored, Details(result.input, draft), draft, scope, today),
                    stored.id,
                    draft.goalId,
                )
        }
    }

    /**
     * [editTask] for an editor that knows what it opened with. The stored row and its subtasks are read, merged with
     * [opened] and written in one transaction. Units changed on both sides, and merged values that break a rule neither
     * side breaks alone, return [TaskEditConflicts] with nothing written. A task of a series that the user, once asked,
     * still keeps without a week is rejected instead ([TaskInputError.RepeatNeedsWeek]). A question names every subtask as
     * the editor does, also one that has another ID by now ([MovedSubtasks]).
     */
    private suspend fun editMerged(
        id: TaskId,
        opened: TaskDraft,
        scope: ChangeScope,
        today: LocalDate,
        context: EditContext<TaskBaseline>,
    ): EditTaskResult {
        if (validateInput(opened) is TaskInputValidationResult.Invalid) {
            return (validateDraft(opened, getTask(id), firstSlot = null) as Rejected).rejection
        }
        return writeTransaction<EditTaskResult> {
            val stored = find(id.value) ?: return@writeTransaction TaskNotFound(id)
            val items = checklistDao.findItems(id.value).toChecklistItems()
            val moved = movedItems(opened.checklist.map { it.id } + context.baseline.items.orEmpty().map { it.id })
            val known = moved.entries.associate { (from, to) -> to to from }
            val draft = opened.withItemIds(moved)
            val edit = context.withItemIds(moved)
            // A deleted goal is stored as none, so it is compared as none on every side.
            val mine = draft.copy(goalId = existingGoal(draft.goalId)?.let(::GoalId))
            val fields = edit.baseline.fields
            val base = edit.baseline.copy(fields = fields.copy(goalId = existingGoal(fields.goalId)?.let(::GoalId)))
            when (val outcome = mergeTaskEdit(edit.copy(baseline = base), mine, stored, items)) {
                is MergeOutcome.Conflicts ->
                    TaskEditConflicts(outcome.units, taskBaseline(mine), taskBaseline(stored, items), stored.isRecurring).withItemIds(known)
                is MergeOutcome.Merged -> {
                    val merged = outcome.value
                    val mergedScope = mergedScope(base, merged, stored, scope)
                    val rule = brokenRule(stored, merged, mergedScope, today)
                    if (rule == MergeRule.RepeatNeedsWeek && keepsOwnScheduleAndRepeat(edit.resolutions, mine, merged, stored, items)) {
                        TaskInputRejected(listOf(TaskInputError.RepeatNeedsWeek))
                    } else {
                        rule?.let { ruleConflicts(it, mine, merged, stored, items)?.withItemIds(known) } ?: checkAndEdit(stored, merged, mergedScope, today)
                    }
                }
            }
        }
    }

    override fun findMovedSubtask(id: ChecklistItemId): ChecklistItemId? = database.movedSubtasks.find(id)

    /** Those of [ids] that an earlier Undo or an open editor knows and that are another subtask now; in a transaction. */
    private suspend fun movedItems(ids: Collection<ChecklistItemId>): Map<ChecklistItemId, ChecklistItemId> = database.movedSubtasks.of(ids, checklistDao)

    private suspend fun currentItem(id: ChecklistItemId): ChecklistItemId = movedItems(listOf(id))[id] ?: id

    /** The rule the [merged] draft breaks, measured as the write would place the row; null when it can be saved. Reads only. */
    private suspend fun brokenRule(stored: Task, merged: TaskDraft, scope: ChangeScope, today: LocalDate): MergeRule? {
        if (merged.weekStart == null && (merged.repeat != null || stored.occurrence != null)) return MergeRule.RepeatNeedsWeek
        val position = stored.occurrence?.let { seriesOf(stored.id, it).positionOf(it.occurrenceDate) }
        if (!reminderFitsSeriesBase(stored, merged, scope, today, position)) return MergeRule.ReminderOutsideWindow
        val end = merged.repeatEnd as? RepeatEnd.OnDate ?: return null
        val input = validateInput(merged) as? TaskInputValidationResult.Valid ?: return null
        val first = newPieceFirstSlot(stored, Details(input, merged), merged, scope, today)
        return if (first != null && end.date < first) MergeRule.EndBeforeFirst(first) else null
    }

    /**
     * The first slot S of the piece this edit would start with an end date, or null when it starts none or the end is
     * not a date (only a date can fall before S): the draft has no repeat or no end date, or the save keeps the series (an occurrence-only save, or one that changes nothing
     * the series shares). Mirrors [editStored]: [planNewSeries] for an added or restarted repeat, [planSplit] for a
     * split. Reads only.
     */
    private suspend fun newPieceFirstSlot(
        stored: Task,
        details: Details,
        draft: TaskDraft,
        scope: ChangeScope,
        today: LocalDate,
    ): LocalDate? {
        val repeat = draft.repeat ?: return null
        // Only an end date can fall before the first slot; a count, valid or not, needs no slot (and none is planned).
        if (draft.repeatEnd !is RepeatEnd.OnDate) return null
        val occurrence = stored.occurrence?.takeIf { it.repeatsAfter }
        return when {
            occurrence == null -> {
                val previous = stored.occurrence
                val position = previous?.let { seriesOf(stored.id, it).positionOf(it.occurrenceDate) }
                planNewSeries(
                    repeat,
                    details.weekStart,
                    details.dueDate,
                    today,
                    position,
                    previous?.occurrenceDate,
                    draft.repeatEnd,
                ).rowDate
            }
            scope == ChangeScope.THIS_OCCURRENCE -> null
            !changesSeries(stored, details, repeat, draft.repeatEnd, occurrence, contentChanged(stored, details)) -> null
            else -> planSplit(repeat, details, stored, occurrence.occurrenceDate).slot
        }
    }

    /**
     * The rejection of a save into [categoryId] when it is not in the catalog (deleted while the editor was open,
     * AC-CS14), or null when it exists. Runs inside the caller's write transaction, so a concurrent delete cannot slip
     * between the check and the write.
     */
    private suspend fun unknownCategory(categoryId: CategoryId): TaskInputRejected? =
        if (categoryDao.exists(categoryId.value)) null else TaskInputRejected(listOf(TaskInputError.CategoryUnknown(categoryId)))

    /** [validateTaskInput] for [draft]; a checklist-mode draft stores no notes, so its notes are not checked. */
    private fun validateInput(draft: TaskDraft): TaskInputValidationResult = validateTaskInput(
        title = draft.title,
        categoryId = draft.categoryId,
        notes = draft.notes.takeIf { draft.contentMode == TaskContentMode.NOTES },
    )

    /**
     * Every input and draft error ([validateTaskDraft] against [stored]) together, in field order. [firstSlot] is the
     * first slot of the new piece the save starts with a limited end, if any: an end date before it is refused
     * ([TaskInputError.RepeatEndBeforeFirst]).
     */
    private fun validateDraft(draft: TaskDraft, stored: Task?, firstSlot: LocalDate?): DraftValidation {
        val input = validateInput(draft)
        val end = draft.repeatEnd
        val endBeforeFirst = if (firstSlot != null && end is RepeatEnd.OnDate && end.date < firstSlot) {
            listOf(TaskInputError.RepeatEndBeforeFirst(firstSlot))
        } else {
            emptyList()
        }
        val errors = (input as? TaskInputValidationResult.Invalid)?.errors.orEmpty() + validateTaskDraft(draft, stored) +
            endBeforeFirst
        return if (errors.isEmpty()) {
            Accepted(input as TaskInputValidationResult.Valid)
        } else {
            Rejected(TaskInputRejected(errors.sortedBy { it.field.ordinal }))
        }
    }

    /** A count [validateDraft] refuses ([TaskInputError.RepeatCountOutOfRange]), checked before planning a series. */
    private fun RepeatEnd.isCountOutOfRange(): Boolean = this is RepeatEnd.AfterCount && count !in MIN_REPEAT_COUNT..MAX_REPEAT_COUNT

    private sealed interface DraftValidation
    private class Accepted(val input: TaskInputValidationResult.Valid) : DraftValidation
    private class Rejected(val rejection: TaskInputRejected) : DraftValidation

    /**
     * Assigns every task in [ids] to [week], or to the Inbox when null. One immediate write transaction reads every row
     * first. Only rows not already there change (D-17); the series link and occurrence date stay, so a moved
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
     * written in one statement. The planned time stays with its day: [DeadlineChoice.SetTo] keeps it and
     * [DeadlineChoice.Clear] clears it with the day (V2).
     *
     * That transaction also moves the rows, up to the change limit. The rest follow in transactions of at most that many,
     * which read their rows again: a row that no longer fits stays where it is and is in neither list of [TasksMoved], and
     * a row deleted meanwhile is missing. After a failure between them the moved rows stay moved, and the same call moves
     * the others.
     */
    override suspend fun moveTasks(
        ids: Set<TaskId>,
        week: WeekStart?,
        deadlines: Map<TaskId, DeadlineChoice>,
    ): MoveTasksResult {
        val choices = if (week == null) emptyMap() else deadlines
        val first = writeTransaction<FirstMove> {
            val found = ids.sortedBy { it.value }.mapNotNull { id -> find(id.value) }
            if (week == null) found.forEach(::requireMayLeaveWeek)
            val missing = ids - found.mapTo(mutableSetOf()) { it.id }
            val (there, toMove) = found.partition { it.weekStart == week }
            val conflicts = toMove.filterNot { mayMove(it, week, choices[it.id]) }
            if (conflicts.isNotEmpty()) return@writeTransaction FirstMove(DeadlineConflicts(conflicts = conflicts, missing = missing))
            val moved = there + moveRows(toMove.take(budget.limit), week, choices)
            FirstMove(TasksMoved(moved.sortedBy { it.id.value }, missing), toMove.drop(budget.limit).map { it.id })
        }
        val result = first.result
        if (result !is TasksMoved || first.waiting.isEmpty()) return result
        val moved = result.moved.toMutableList()
        val missing = result.missing.toMutableSet()
        first.waiting.chunked(budget.limit).forEach { step ->
            writeTransaction {
                val found = step.mapNotNull { id -> find(id.value) }
                missing += step - found.mapTo(mutableSetOf()) { it.id }
                val (there, toMove) = found.partition { it.weekStart == week }
                moved += there + moveRows(toMove.filter { mayMove(it, week, choices[it.id]) }, week, choices)
            }
        }
        return TasksMoved(moved.sortedBy { it.id.value }, missing)
    }

    /** What the first transaction of a move did, and the tasks it checked but left [waiting] for the next ones. */
    private class FirstMove(val result: MoveTasksResult, val waiting: List<TaskId> = emptyList())

    /** Moves [rows] to [week] with their [choices], inside the caller's transaction; returns them as stored after it. */
    private suspend fun moveRows(rows: List<Task>, week: WeekStart?, choices: Map<TaskId, DeadlineChoice>): List<Task> {
        if (rows.isEmpty()) return emptyList()
        val now = clock.nowForStorage().toStorage()
        return rows.map { task ->
            when (val choice = choices[task.id]) {
                null -> dao.updateWeek(task.id.value, week.toStorage(), now)
                DeadlineChoice.Clear -> dao.updateWeekAndDeadline(
                    id = task.id.value,
                    weekStart = week.toStorage(),
                    dueDate = null,
                    plannedTime = null,
                    reminderAt = task.reminderAt?.toReminderStorage(),
                    updatedAt = now,
                )
                is DeadlineChoice.SetTo -> dao.updateWeekAndDeadline(
                    id = task.id.value,
                    weekStart = week.toStorage(),
                    dueDate = choice.date.toStorage(),
                    plannedTime = task.plannedTime?.toStorage(),
                    reminderAt = shiftedReminder(task.reminderAt, task.dueDate, choice.date)?.toReminderStorage(),
                    updatedAt = now,
                )
            }
            checkNotNull(find(task.id.value))
        }
    }

    /** Whether [task] may move to [week]: into the Inbox without a series, or into a week that then holds its deadline. */
    private fun mayMove(task: Task, week: WeekStart?, choice: DeadlineChoice?): Boolean = when {
        week == null -> task.occurrence == null
        choice == null -> deadlineFitsWeek(week, task.dueDate)
        else -> when (choice) {
            DeadlineChoice.Clear -> task.occurrence == null
            is DeadlineChoice.SetTo -> week.contains(choice.date)
        }
    }

    /**
     * Records the current instant as the completion time (D-91). A missing task is [TaskNotFound] and a completed one
     * [TaskUnchanged], untouched. With [choice] null and open checklist items nothing is written and the result is
     * [TaskNeedsSubtaskChoice] (AC-TA42); otherwise [TaskCompletionWriter] completes it with [choice] (Complete all ticks
     * and flags the open items, U-1; Keep subtasks open changes none), in one immediate write transaction that reads
     * the items first.
     */
    override suspend fun completeTask(id: TaskId, choice: OpenSubtaskChoice?): TaskChangeResult = writeTransaction {
        val stored = find(id.value) ?: return@writeTransaction TaskNotFound(id)
        if (stored.isCompleted) return@writeTransaction TaskUnchanged(stored)
        val items = checklistDao.findItems(id.value).toChecklistItems()
        val open = openSubtaskCount(items)
        if (choice == null && open > 0) return@writeTransaction TaskNeedsSubtaskChoice(stored, open, items.size)
        val changed = completion.complete(this, id.value, clock.nowForStorage().toStorage(), choice ?: OpenSubtaskChoice.COMPLETE_ALL)
        val after = checkNotNull(find(id.value))
        if (changed > 0) TaskUpdated(after) else TaskUnchanged(after)
    }

    /**
     * Clears the completion time and records the same instant as [Task.reopenedAt], in one statement, and unticks the
     * checklist items the completion flagged (U-1). An incomplete task is left untouched. Only [TaskCompletionWriter]
     * changes `reopened_at`.
     */
    override suspend fun reopenTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { completion.reopen(this, id.value, clock.nowForStorage().toStorage()) }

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
     *
     * An unsaved draft of a task this deletes goes in the same transaction, so the next start never says that another
     * device deleted it (C-10).
     */
    override suspend fun deleteTask(id: TaskId, scope: ChangeScope): DeleteTaskResult =
        writeTransaction<DeleteTaskResult> {
            val stored = find(id.value)
            val occurrence = stored?.occurrence?.takeIf { it.repeatsAfter }
            val draftTarget = draftDao.findDraftTarget()?.takeIf { dao.findById(it) != null }
            val result = when {
                stored == null -> TaskNotFound(id)
                occurrence == null || scope == ChangeScope.THIS_OCCURRENCE -> {
                    group(
                        WriteIntent(GroupKind.DELETE, "task_delete") {
                            put("taskId", id.value)
                            put("seriesId", stored.occurrence?.seriesId?.value)
                            put("occurrenceDate", stored.occurrence?.occurrenceDate?.toStorage())
                        },
                    )
                    detachListItems(stored, clock.nowForStorage().toStorage())
                    dao.deleteById(id.value)
                    checklistDao.deleteOrphans()
                    TaskDeleted(id)
                }
                else -> {
                    val now = clock.nowForStorage().toStorage()
                    val series = seriesOf(id, occurrence)
                    val date = occurrence.occurrenceDate
                    group(
                        WriteIntent(GroupKind.SERIES, "series_delete_following", chainOf = series.id) {
                            put("taskId", id.value)
                            put("seriesId", series.id)
                            put("occurrenceDate", date.toStorage())
                            put("scope", scope.intentName())
                        },
                    )
                    dao.updateUntil(series.id, date.dayBefore().toStorage(), now)
                    detachListItems(stored, now)
                    dao.deleteById(id.value)
                    dao.deleteUnfinishedAfter(series.id, date.toStorage())
                    // Nothing is generated, so the deleted rows' goal links go with them (D-114).
                    clearChainFrom(series.chainId, series.positionOf(date), series.id, id.value, now)
                    checklistDao.deleteOrphans()
                    TaskDeleted(id)
                }
            }
            if (draftTarget != null && dao.findById(draftTarget) == null) draftDao.clearAll()
            result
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
                            TaskChecklist(id, checklistDao.findItems(id.value).toChecklistItems())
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
     *
     * An untick on an unfinished task can still clear flags (left by a merge of two devices); more than the change limit
     * allows are one `edit` group.
     */
    override suspend fun setChecklistItemChecked(id: ChecklistItemId, checked: Boolean): ChecklistItemResult =
        writeTransaction { setChecked(currentItem(id), checked) }

    private suspend fun WriteScope.setChecked(id: ChecklistItemId, checked: Boolean): ChecklistItemResult {
        val row = checklistDao.findItem(id.value) ?: return ChecklistItemNotFound(id)
        val taskId = row.taskId
        val stored = checkNotNull(find(taskId)) { "Checklist item $id has no task" }
        val now = clock.nowForStorage().toStorage()
        val before = checklistDao.findItems(taskId).toChecklistItems()
        val plan = planTick(before, id, checked, Instant.fromEpochMilliseconds(now))
        val completes = plan.completes && !stored.isCompleted
        val after = if (plan.completes && !completes) plan.items.map { it.unflagged(id) } else plan.items
        if (after != before && (completes || plan.reopens && stored.isCompleted)) {
            completion.declareGroup(this, taskId, completed = completes)
        } else {
            val changed = before.zip(after).filter { (old, new) -> old != new }.map { (_, new) -> new.id.value }
            budget.groupIfOver(this, WireChanges().add(SyncEntity.TASK_ITEM, changed), "items_untick") {
                put("taskId", taskId)
                put("itemId", id.value)
            }
        }
        completion.writeTicks(before, after, now)
        when {
            // The last open item was just ticked, so the choice has no item to act on (D-53 I1, unchanged by D-91).
            completes -> completion.complete(this, taskId, now, OpenSubtaskChoice.COMPLETE_ALL)
            plan.reopens -> completion.reopen(this, taskId, now)
        }
        val task = checkNotNull(find(taskId))
        val item = checkNotNull(readChecklistItem(id.value))
        return if (after != before) ChecklistItemUpdated(task, item) else ChecklistItemUnchanged(task, item)
    }

    /** The stored item with its visible position, read inside the caller's transaction; null when it is gone. */
    private suspend fun readChecklistItem(id: String): ChecklistItem? =
        checklistDao.findItem(id)?.toChecklistItem(checklistDao.itemRank(id))

    private fun ChecklistItem.unflagged(id: ChecklistItemId): ChecklistItem =
        if (this.id == id) copy(checkedByCompletion = false) else this

    /**
     * Inserts an unchecked, unflagged copy of item [id] (same title, no template source) as [newId] right after it, in one
     * immediate write transaction that writes no other item (AC-TA15; [insertItemAt]). Writes only
     * `task_checklist_items`; the task row, its completion and every series template are untouched (AC-TA19, AC-TA20).
     */
    override suspend fun cloneChecklistItem(id: ChecklistItemId, newId: ChecklistItemId): ChecklistItemResult =
        writeTransaction {
            checklistDao.findItem(newId.value)?.let { existing ->
                val owner = checkNotNull(find(existing.taskId)) { "Checklist item $newId has no task" }
                return@writeTransaction ChecklistItemUnchanged(owner, checkNotNull(readChecklistItem(existing.id)))
            }
            val source = checklistDao.findItem(currentItem(id).value) ?: return@writeTransaction ChecklistItemNotFound(id)
            val taskId = source.taskId
            val now = clock.nowForStorage().toStorage()
            val items = checklistDao.findItems(taskId)
            val index = items.indexOfFirst { it.id == source.id } + 1
            val copy = source.copy(
                id = newId.value,
                checkedAt = null,
                checkedByCompletion = false,
                sourceListId = null,
                sourceItemId = null,
                createdAt = now,
                updatedAt = now,
            )
            insertItemAt(index, copy, items, now)
            ChecklistItemUpdated(
                checkNotNull(find(taskId)),
                checkNotNull(readChecklistItem(newId.value)),
            )
        }

    /**
     * Deletes item [id], in one immediate write transaction that writes no other item (AC-TA16). The Undo record keeps
     * the item as stored, with its visible position, and the task's `completed_at` then (M3). No completion is written, so
     * a task whose remaining items are all checked stays open (AC-TA18). Writes only `task_checklist_items` (AC-TA20).
     * While changes are captured, the record names a new id for the restored item ([DeletedSubtask.restoredId]), and for an
     * item that is itself a restored one the subtask it stands for ([DeletedSubtask.originalId]).
     */
    override suspend fun deleteChecklistItem(id: ChecklistItemId): DeleteChecklistItemResult = writeTransaction {
        val row = checklistDao.findItem(currentItem(id).value) ?: return@writeTransaction ChecklistItemNotFound(id)
        val taskId = row.taskId
        val task = checkNotNull(find(taskId)) { "Checklist item $id has no task" }
        val shown = row.toChecklistItem(checklistDao.itemRank(row.id))
        val original = syncDao.findItemLife(row.id).firstOrNull { it.kind == "create" }?.intent?.let(::restoredItem)
        checklistDao.deleteItems(listOf(row.id))
        val restoredId = if (syncDao.captureEnabled() == true) ChecklistItemId.random() else shown.id
        ChecklistItemDeleted(
            task = checkNotNull(find(taskId)),
            deleted = DeletedSubtask(task.id, shown, task.completedAt, restoredId, original?.let(::ChecklistItemId)),
        )
    }

    /**
     * Puts [deleted]'s item back as [DeletedSubtask.restoredId], in one immediate write transaction (AC-TA17): same title,
     * tick and template source, at its old position limited to the current count, as one inserted row ([insertItemAt]).
     * The completion flag comes back only while the task is completed with the very completion the delete saw (M3); otherwise the item returns
     * unflagged. No completion is written, so an open item restored into a completed task leaves it completed (AC-TA19).
     * A repeated Undo finds the restored item and changes nothing; once that item was deleted too, it is not found.
     *
     * An item that is still here under its own id, or the one it stood for, was not deleted after all: the server refused it, or
     * synchronization made one of it and the restored one. Nothing is added then, and a notice that says so is answered. Until the server has answered the delete, the restored item is
     * noted as standing for the deleted one ([WriteScope.restores]).
     */
    override suspend fun restoreChecklistItem(deleted: DeletedSubtask): ChecklistItemResult {
        val result = writeTransaction { restoreItem(deleted) }
        if (result !is ChecklistItemNotFound) usedUndos.update { it + deleted.restoredId.value }
        return result
    }

    private suspend fun WriteScope.restoreItem(deleted: DeletedSubtask): ChecklistItemResult {
        val item = deleted.item
        val id = deleted.restoredId
        val names = listOfNotNull(id, currentItem(id), item.id, currentItem(item.id), deleted.originalId).distinct()
        names.firstNotNullOfOrNull { checklistDao.findItem(it.value) }?.let { existing ->
            val owner = checkNotNull(find(existing.taskId)) { "Checklist item $id has no task" }
            if (existing.id != id.value) conflictDao.deleteSubtaskNotices(existing.id)
            return ChecklistItemUnchanged(owner, checkNotNull(readChecklistItem(existing.id)))
        }
        if (id != item.id && id.value in usedUndos.value) return ChecklistItemNotFound(item.id)
        val task = find(deleted.taskId.value) ?: return ChecklistItemNotFound(item.id)
        if (findTakenItemIds(listOf(id.value)).isNotEmpty()) return ChecklistItemNotFound(item.id)
        val now = clock.nowForStorage().toStorage()
        val items = checklistDao.findItems(task.id.value)
        val index = item.position.coerceIn(0, items.size)
        val flagged = item.checkedByCompletion && task.completedAt != null && task.completedAt == deleted.parentCompletedAt
        val restored = TaskChecklistItemEntity(
            id = id.value,
            taskId = task.id.value,
            title = item.title,
            titleKey = searchKey(item.title),
            sortKey = "", // set by insertItemAt
            checkedAt = item.checkedAt?.toStorage(),
            checkedByCompletion = flagged,
            sourceListId = item.sourceListId,
            sourceItemId = item.sourceItemId,
            createdAt = now,
            updatedAt = now,
        )
        // The delete that has no answer yet: of the subtask that the item stood for, or of the item itself.
        if (id != item.id) listOfNotNull(deleted.originalId, item.id).firstOrNull { isBeingDeleted(it) }?.let { restores(it.value) }
        insertItemAt(index, restored, items, now)
        return ChecklistItemUpdated(
            checkNotNull(find(task.id.value)),
            checkNotNull(readChecklistItem(id.value)),
        )
    }

    private suspend fun isBeingDeleted(id: ChecklistItemId): Boolean = syncDao.findItemLife(id.value).any { it.kind == "delete" }

    /**
     * Inserts [row] at [index] of its task's stored [items] (in display order) with a new sort key. No other item is
     * written unless the neighbors share a key ([SortKeys.assign]), which only a merge of two devices can cause. When that
     * writes more rows than the change limit allows, the insert and the new keys are one `edit` group.
     */
    private suspend fun WriteScope.insertItemAt(
        index: Int,
        row: TaskChecklistItemEntity,
        items: List<TaskChecklistItemEntity>,
        now: Long,
    ) {
        val order = items.map { Keyed(it.id, it.sortKey) }.toMutableList().apply { add(index, Keyed(row.id, null)) }
        val keys = SortKeys.assign(order)
        budget.groupIfOver(this, WireChanges().add(SyncEntity.TASK_ITEM, keys.keys), "reorder") {
            put("taskId", row.taskId)
            put("itemId", row.id)
            put("toIndex", index)
        }
        items.forEach { item ->
            keys[item.id]?.let { checklistDao.updateStructure(item.id, item.title, item.titleKey, it, now) }
        }
        checklistDao.insertItems(listOf(row.copy(sortKey = keys.getValue(row.id))))
    }

    /** Unlinks the list items linked to [task], leaving them checked at its completion time or unchecked. */
    private suspend fun detachListItems(task: Task, now: Long) {
        listDao.detachTask(task.id.value, task.completedAt?.toStorage(), now)
    }

    /** Closes the database. Only tests call this; the process-wide repository stays open. */
    internal fun close() = database.close()

    /** [goalId]'s stored id while that goal exists, else null (a goal deleted while the editor was open); in a transaction. */
    private suspend fun existingGoal(goalId: GoalId?): String? = goalId?.value?.takeIf { goalDao.exists(it) }

    /**
     * Writes the editor's goal choice to row [id] after [edited] was accepted (V2 section 4, R2), inside the caller's
     * transaction. Only a success ([TaskUpdated], [TaskUnchanged]) writes the goal; any other result is returned as it is
     * with no goal write, since a returned rejection does not roll the transaction back. A changed link re-reads the row,
     * so the result includes the goal and a goal-only change reports [TaskUpdated]. `split` and `restart` keep the edited
     * row's id, so [id] is still the edited row.
     */
    private suspend fun applyGoal(edited: EditTaskResult, id: TaskId, goalId: GoalId?): EditTaskResult = when (edited) {
        is TaskUpdated, is TaskUnchanged -> {
            val changed = dao.updateGoal(id.value, existingGoal(goalId), clock.nowForStorage().toStorage())
            if (changed > 0) TaskUpdated(checkNotNull(find(id.value))) else edited
        }
        is TaskInputRejected, is TaskNotFound, is TaskEditConflicts -> edited
    }

    /**
     * The validated fields a create or edit writes to the row (and to a new series' template). Only the selected
     * content mode is kept (U-2): a checklist-mode draft has null [notes], and a notes-mode draft an empty [checklist].
     * Checklist titles are trimmed. [priority] and [plannedTime] (minute precision) are the V2 fields; the planned time
     * belongs to the planned day [dueDate], so it moves with it.
     */
    private class Details private constructor(
        val title: String,
        val categoryId: CategoryId,
        val notes: String?,
        val contentMode: TaskContentMode,
        val checklist: List<ChecklistDraftItem>,
        val movedItems: Set<String>,
        val weekStart: WeekStart?,
        val dueDate: LocalDate?,
        val reminderAt: LocalDateTime?,
        val priority: TaskPriority,
        val plannedTime: LocalTime?,
    ) {
        constructor(input: TaskInputValidationResult.Valid, draft: TaskDraft) : this(
            title = input.title,
            categoryId = input.categoryId,
            notes = input.notes,
            contentMode = draft.contentMode,
            checklist = if (draft.contentMode == TaskContentMode.CHECKLIST) {
                draft.checklist.map { it.copy(title = it.title.trim()) }
            } else {
                emptyList()
            },
            movedItems = draft.movedItems.mapTo(mutableSetOf()) { it.value },
            weekStart = draft.weekStart,
            dueDate = draft.dueDate,
            reminderAt = draft.reminderAt?.let(::reminderMinute),
            priority = draft.priority,
            plannedTime = draft.plannedTime?.let { LocalTime(it.hour, it.minute) },
        )

        /**
         * These fields with the week and deadline moved forward [weeks] whole weeks (series start or split, k > 0) and
         * the row's [reminder] as placed by [startReminder] or [splitReminder]. The planned time is kept.
         */
        fun placed(weeks: Int, reminder: LocalDateTime?): Details = Details(
            title = title,
            categoryId = categoryId,
            notes = notes,
            contentMode = contentMode,
            checklist = checklist,
            movedItems = movedItems,
            weekStart = weekStart?.let { WeekStart.containing(it.date.plusWeeks(weeks)) },
            dueDate = dueDate?.plusWeeks(weeks),
            reminderAt = reminder,
            priority = priority,
            plannedTime = plannedTime,
        )
    }

    /**
     * Whether the content unit (S-F1-1) changes: mode, notes (null in checklist mode, as in [Details]) and checklist
     * structure against [stored]'s items. Reads only.
     */
    private suspend fun contentChanged(stored: Task, details: Details): Boolean {
        val storedStructure = checklistStructure(checklistDao.findItems(stored.id.value).toChecklistItems())
        return details.contentMode != stored.contentMode || details.notes != stored.notes ||
            checklistStructure(details.checklist) != storedStructure
    }

    /**
     * Applies an edit to [stored] inside the caller's write transaction: [details] are [draft]'s validated fields. A change
     * of the series, and a save that switches between notes and a checklist, is one all-or-nothing group for the server. So
     * is any other save that changes more subtasks than the change limit allows.
     */
    private suspend fun WriteScope.editStored(
        stored: Task,
        details: Details,
        draft: TaskDraft,
        scope: ChangeScope,
        today: LocalDate,
    ): EditTaskResult {
        val repeat = draft.repeat
        val end = draft.repeatEnd
        suspend fun seriesGroup(type: String) = group(
            WriteIntent(GroupKind.SERIES, type, chainOf = stored.occurrence?.seriesId?.value) {
                put("taskId", stored.id.value)
                put("seriesId", stored.occurrence?.seriesId?.value)
                put("occurrenceDate", stored.occurrence?.occurrenceDate?.toStorage())
                put("scope", scope.intentName())
                putDraft(draft)
            },
        )
        suspend fun saveInPlace(now: Long): EditTaskResult {
            val checklist = planChecklist(stored.id, details)
            if (details.contentMode != stored.contentMode) {
                group(
                    WriteIntent(GroupKind.CONTENT, "content_switch") {
                        put("taskId", stored.id.value)
                        putDraft(draft)
                    },
                )
            } else {
                // The goal is written after the save ([applyGoal]), in the same transaction and to the same row.
                val rowChanges = changesRow(stored, details) || existingGoal(draft.goalId) != stored.goalId?.value
                val changes = WireChanges().add(SyncEntity.TASK_ITEM, checklist.changedIds)
                if (rowChanges) changes.add(SyncEntity.TASK, listOf(stored.id.value))
                budget.groupIfOver(this, changes, "task_save") {
                    put("taskId", stored.id.value)
                    putDraft(draft)
                }
            }
            return readBack(stored.id, saveRow(stored.id, details, checklist, now))
        }
        val now = clock.nowForStorage().toStorage()
        val occurrence = stored.occurrence?.takeIf { it.repeatsAfter }
        val contentChanged = contentChanged(stored, details)
        return when {
            occurrence == null && repeat == null -> saveInPlace(now)
            occurrence == null -> {
                val schedule = requireNotNull(repeat)
                val previous = stored.occurrence
                seriesGroup("series_enable")
                if (previous == null) {
                    // Adding a repeat to a task that never had a series: a new chain started where the series-start rule
                    // puts it, with the draft's reminder as its template; the row may move forward whole weeks, and
                    // its reminder with it unless it is undated with a date picked in this save ([startReminder]).
                    // With an end it starts at the row's slot (U2).
                    val plan = planNewSeries(schedule, details.weekStart, details.dueDate, today, null, null, end)
                    val placed = details.placed(
                        plan.weekShift,
                        startReminder(plan.weekShift, details.dueDate, details.reminderAt, stored.reminderAt),
                    )
                    val template = requireSeriesTemplate(placed.reminderAt, placed.dueDate ?: plan.rowDate)
                    val series = newSeries(placed, plan, plan.initialRange.upper, now, template = template)
                    dao.insertSeries(series)
                    insertSeriesItems(series.id, placed.checklist, now)
                    moveToSeries(stored.id, placed, series.id, plan.rowDate, now)
                    saveChecklist(stored.id, placed, now)
                    if (plan.generatesFirstWeek) generate(series, plan.initialRange, now)
                } else {
                    restart(stored, details, schedule, end, previous, today, now)
                    checklistDao.deleteOrphans()
                }
                readBack(stored.id, changedRows = 1)
            }
            scope == ChangeScope.THIS_OCCURRENCE ||
                !changesSeries(stored, details, repeat, end, occurrence, contentChanged) -> saveInPlace(now)
            repeat == null -> {
                // Stop: this occurrence stays as the recurring task's last; completed later ones stay too.
                val series = seriesOf(stored.id, occurrence)
                val date = occurrence.occurrenceDate
                seriesGroup("series_stop")
                dao.updateUntil(series.id, date.toStorage(), now)
                dao.deleteUnfinishedAfter(series.id, date.toStorage())
                // Nothing is generated, so the deleted rows' goal links go with them (D-114).
                clearChainFrom(series.chainId, series.positionOf(date), series.id, stored.id.value, now)
                saveRow(stored.id, details, planChecklist(stored.id, details), now)
                checklistDao.deleteOrphans()
                readBack(stored.id, changedRows = 1)
            }
            else -> {
                seriesGroup("series_split")
                split(stored, details, repeat, end, occurrence, contentChanged, now)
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
     *    new due date. Daily and Choose days: A is the first slot F on or after D when this save keeps the row's week,
     *    so no unfinished slot after D is lost (decision 004 M1); when the save changes the week, on or after
     *    max(D, the draft week's Monday), or that week's Monday when it is earlier than D's. The row goes to its slot S.
     *    When no slot is left in the row's week, S falls k whole weeks later and the row's week and deadline move by k
     *    weeks, as on create ([planNewSeries]); rows before D are untouched ([splitPlacement]). The today floor never
     *    applies. The row's reminder follows [splitReminder] (F001 FU1, R3): its time is the one entered; a date picked
     *    in this save (it differs from the stored reminder's date) is kept exactly as entered, never moved by k weeks;
     *    the stored date (unchanged, or with only the time changed) keeps its offset from its base, so it moves k weeks
     *    with a deadline or, undated, by the days from D to S. N's reminder template is the
     *    draft's when the reminder changed in this save (the entered reminder measured from the deadline moved k weeks,
     *    or S when undated, and refused with nothing written outside that window), else S's (C-2). N's content (mode, notes and checklist template items, one unit, S-F1-1) is the
     *    draft's when the mode, notes or checklist structure changed in this save ([contentChanged]), else a copy of
     *    S's (finding 3), so the generated occurrences' mode, notes and items always agree.
     * 4. This row moves to (N, S) with the draft's fields (S = A for Once per week).
     * 5. Completed occurrences of the chain dated on or after P, and stray unfinished ones past their own series' end,
     *    move to N ([adoptFromChain]).
     * 6. N regenerates up to G*, capped at E, never before P ([GenerationRange]; R-3, R-12); a Daily or Choose-days
     *    piece generates from F (never before P) through at least F.
     *
     * Repeat end (V2, B13): [end] is the draft's. Unchanged from the occurrence's [Occurrence.end], a date end or Never
     * keeps E as N's last date (as above), and a count keeps the slots left from this occurrence through the chain's
     * end, R ([Occurrence.end] read in this transaction), counted again from S on N's schedule: N's last date is its Rth
     * grid date from S and its `end_count` R. A changed end is counted from S ([limitOf]); a later end, or Never, may
     * extend a chain a stop or limit had ended. With any end other than Never, N starts at S (U2): A is S, so nothing
     * from F to the day before S is generated or adopted. The generation and adoption are capped at N's last date.
     */
    private suspend fun WriteScope.split(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule,
        end: RepeatEnd,
        occurrence: Occurrence,
        contentChanged: Boolean,
        now: Long,
    ) {
        val old = seriesOf(stored.id, occurrence)
        val date = occurrence.occurrenceDate
        val position = old.positionOf(date)
        val chainEnd = dao.findChainEnd(old.chainId)?.let(LocalDate::parse)
        val split = planSplit(repeat, details, stored, date)
        val anchor = if (end == RepeatEnd.Never) split.anchor else split.slot
        // An unchanged count is R itself: Occurrence.end counts the slots left from this occurrence.
        val keepsChainEnd = end == occurrence.end && end !is RepeatEnd.AfterCount
        val limit = if (keepsChainEnd) Limit(chainEnd, null) else limitOf(repeat, split.slot, end)
        val placed = details.placed(
            split.weekShift,
            splitReminder(split, date, details.dueDate, details.reminderAt, stored.reminderAt),
        )
        // Measured before any write, so a reminder outside its window fails with nothing written.
        val template = pieceTemplate(stored, details, old, placed.reminderAt, base = split.reminderBase)
        dao.updateUntil(old.id, date.dayBefore().toStorage(), now)
        // D-114: the goal links of exactly the rows the next two steps delete, read just before each delete.
        val afterLinks = dao.findUnfinishedGoalLinksAfter(old.id, date.toStorage())
        dao.deleteUnfinishedAfter(old.id, date.toStorage())
        val cleared = clearChainFrom(old.chainId, position, old.id, stored.id.value, now)

        val highWater = (cleared.pieces + old).maxOf { it.highWaterMark() }
        val range = if (repeat.rule == RepeatRule.WEEKLY) {
            GenerationRange.replacing(anchor, position, highWater, limit.until)
        } else {
            GenerationRange.fromFloor(anchor, position, listOf(anchor, highWater), limit.until)
        }
        val series = newSeries(
            details = placed,
            schedule = repeat,
            anchor = anchor,
            dueOffset = placed.dueDate?.let { if (repeat.rule == RepeatRule.WEEKLY) 0 else dueOffsetDays(repeat, it) },
            generatedThrough = range.upper,
            now = now,
            chainId = old.chainId,
            until = limit.until,
            endCount = limit.count,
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
        moveToSeries(stored.id, placed, series.id, split.slot, now)
        saveChecklist(stored.id, placed, now)
        adoptFromChain(series, position, split.slot)
        generate(series, range, now, goalCarry(afterLinks + cleared.goalLinks, split.slot))
    }

    /** [splitPlacement] for the stored row and the validated draft fields. */
    private fun planSplit(schedule: RepeatSchedule, details: Details, stored: Task, date: LocalDate): SplitPlacement =
        splitPlacement(
            occurrenceDate = date,
            storedSchedule = checkNotNull(stored.occurrence) { "Task ${stored.id} has no series" }.schedule,
            storedWeek = stored.weekStart,
            storedDeadline = stored.dueDate,
            schedule = schedule,
            week = checkNotNull(details.weekStart) { "A repeating task needs a week" },
            deadline = details.dueDate,
        )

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
     *    move forward whole weeks, its reminder placed by [startReminder]. N's reminder template is
     *    the draft's, within the window, as for a task that never had a series (R1-3): the row may have been edited
     *    since S stopped, so S's template may be stale. For the same reason its content mode and checklist template
     *    items are the draft's.
     * 3. Completed occurrences of the chain dated on or after P, and stray unfinished ones past their own series' end,
     *    move to N ([adoptFromChain]); earlier history keeps its series, rule and fields.
     * 4. N regenerates the range step 1 deleted, never before P and with no catch-up floor, so missed occurrences stay
     *    (K-2, [GenerationRange]). With nothing cleared it generates nothing and its high-water mark is
     *    max(A, P − 1 day). A Daily or Choose-days piece instead generates from F (on or after today and P) through
     *    the later of the end of F's week and the cleared high-water mark.
     *
     * Repeat end (V2, B14): N takes the draft's [end], counted from the row's slot S. With an end other than Never, N is
     * anchored at S (U2), and its generation and adoption are capped at its last date.
     */
    private suspend fun WriteScope.restart(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule,
        end: RepeatEnd,
        previous: Occurrence,
        today: LocalDate,
        now: Long,
    ) {
        val old = seriesOf(stored.id, previous)
        val position = old.positionOf(previous.occurrenceDate)
        val plan =
            planNewSeries(repeat, details.weekStart, details.dueDate, today, position, previous.occurrenceDate, end)
        val placed = details.placed(
            plan.weekShift,
            startReminder(plan.weekShift, details.dueDate, details.reminderAt, stored.reminderAt),
        )
        val template = requireSeriesTemplate(placed.reminderAt, placed.dueDate ?: plan.rowDate)
        val cleared = clearChainFrom(old.chainId, position, old.id, stored.id.value, now)

        val highWater = cleared.pieces.maxOfOrNull { it.highWaterMark() }
        val range = if (plan.generatesFirstWeek) {
            GenerationRange.fromFloor(plan.anchor, position, listOfNotNull(plan.initialRange.upper, highWater), plan.until)
        } else {
            GenerationRange.replacing(plan.anchor, position, highWater, plan.until)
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
        // D-114: only the links of the rows clearChainFrom deleted; the stopped series S itself loses no row here.
        generate(series, range, now, goalCarry(cleared.goalLinks, plan.rowDate))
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
     * Completed occurrences and the row [keepRowId] are never deleted. Returns the pieces as they were before, with the
     * goal links of the rows it deleted, each read by a query with its delete's exact WHERE immediately before that
     * delete (D-114). Stop and delete-following ignore the links; split and restart carry them ([goalCarry]).
     */
    private suspend fun clearChainFrom(
        chainId: String,
        position: LocalDate,
        keepSeriesId: String,
        keepRowId: String,
        now: Long,
    ): ClearedChain {
        val pieces = dao.findActivePiecesFrom(chainId, keepSeriesId, position.toStorage())
        val links = mutableListOf<OccurrenceGoalLink>()
        pieces.forEach { piece ->
            if (LocalDate.parse(piece.startDate) >= position) {
                dao.updateUntil(piece.id, LocalDate.parse(piece.anchorDate).dayBefore().toStorage(), now)
                links += dao.findUnfinishedGoalLinksInSeries(piece.id, keepRowId)
                dao.deleteUnfinishedInSeries(piece.id, keepRowId)
            } else {
                dao.updateUntil(piece.id, position.dayBefore().toStorage(), now)
                links += dao.findUnfinishedGoalLinksFrom(piece.id, position.toStorage(), keepRowId)
                dao.deleteUnfinishedFrom(piece.id, position.toStorage(), keepRowId)
            }
        }
        return ClearedChain(pieces, links)
    }

    /** What [clearChainFrom] did: the [pieces] as they were before, and the goal links of the rows it deleted. */
    private class ClearedChain(val pieces: List<TaskSeriesEntity>, val goalLinks: List<OccurrenceGoalLink>)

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
     * missed occurrences deleted from the pieces it replaced are regenerated rather than dropped. A date in [goalCarry]
     * (the same-date carry-over of the split or restart that created [series], D-114) gives its newly inserted row that
     * goal; no other generated row gets one.
     */
    private suspend fun WriteScope.generate(
        series: TaskSeriesEntity,
        range: GenerationRange,
        now: Long,
        goalCarry: Map<LocalDate, String> = emptyMap(),
    ) {
        val items = checklistDao.findSeriesItems(series.id)
        occurrenceDates(series.schedule(), LocalDate.parse(series.anchorDate), range.lower, range.upper)
            .forEach { date -> planOccurrence(series, date, items, now, goalCarry[date])?.let { insertOccurrence(it) } }
    }

    /** An occurrence that generation inserts: its [row] and its own copies of the template [items]. */
    private class NewOccurrence(val row: TaskEntity, val items: List<TaskChecklistItemEntity>) {
        val changes: Int get() = 1 + items.size
    }

    /**
     * The occurrence of [series] on [date], with the ids every device derives for it ([OccurrenceIds], P-77), or null when
     * its slot is taken: its row or its (series, date) exists, the server deleted it, or its delete waits to be sent
     * ([SyncDao.isOccurrenceTaken]). It gets its own unchecked, unflagged copy of the series' template [items], with the
     * same sort keys. [goalId] links only a new row (D-114): when an adopted or edited row already holds the date, that row
     * keeps its own goal. Reads only.
     */
    private suspend fun planOccurrence(
        series: TaskSeriesEntity,
        date: LocalDate,
        items: List<SeriesChecklistItemEntity>,
        now: Long,
        goalId: String? = null,
    ): NewOccurrence? {
        val row = series.occurrenceRow(date, now).copy(goalId = goalId)
        if (syncDao.isOccurrenceTaken(row.id, series.id, date.toStorage())) return null
        val copies = items.map { item ->
            TaskChecklistItemEntity(
                id = ids.item(row.id, item.id),
                taskId = row.id,
                title = item.title,
                titleKey = searchKey(item.title),
                sortKey = item.sortKey,
                checkedAt = null,
                checkedByCompletion = false,
                sourceListId = item.sourceListId,
                sourceItemId = item.sourceItemId,
                createdAt = now,
                updatedAt = now,
            )
        }
        val taken = findTakenItemIds(copies.map { it.id })
        return NewOccurrence(row, copies.filterNot { it.id in taken })
    }

    /** The [ids] that no new subtask may get ([SyncDao.findTakenItemIds]). */
    private suspend fun findTakenItemIds(ids: List<String>): Set<String> =
        ids.chunked(ITEM_ID_CHUNK).flatMapTo(mutableSetOf()) { syncDao.findTakenItemIds(it) }

    /**
     * Inserts [occurrence] as a generated change, except one that takes over the user's goal, which therefore never counts
     * as untouched.
     */
    private suspend fun WriteScope.insertOccurrence(occurrence: NewOccurrence) =
        asOrigin(if (occurrence.row.goalId == null) WriteOrigin.GENERATED else WriteOrigin.USER) {
            dao.insert(occurrence.row)
            if (occurrence.items.isNotEmpty()) checklistDao.insertItems(occurrence.items)
        }

    /** The intent of a new repeating task. */
    private fun seriesCreate(id: TaskId, draft: TaskDraft) = WriteIntent(GroupKind.SERIES, "series_create") {
        put("taskId", id.value)
        putDraft(draft)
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
     * date) for the row's [reminder] ([splitReminder]: as entered, never moved); otherwise [old]'s.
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
     * ([contentChanged]), due date (the planned day), its planned time, priority, reminder, repeat (rule and weekdays) or
     * repeat [end]. Ticks are not part of it.
     */
    private fun changesSeries(
        stored: Task,
        details: Details,
        repeat: RepeatSchedule?,
        end: RepeatEnd,
        occurrence: Occurrence,
        contentChanged: Boolean,
    ): Boolean =
        details.title != stored.title || details.categoryId != stored.categoryId || details.notes != stored.notes ||
            contentChanged || details.dueDate != stored.dueDate || details.reminderAt != stored.reminderAt ||
            details.priority != stored.priority || details.plannedTime != stored.plannedTime ||
            repeat != occurrence.schedule || end != occurrence.end

    /** Whether [updateDetails] changes the stored row: the comparison of [TaskDao.updateDetails]. */
    private fun changesRow(stored: Task, details: Details): Boolean =
        details.title != stored.title || details.categoryId != stored.categoryId || details.notes != stored.notes ||
            details.weekStart != stored.weekStart || details.dueDate != stored.dueDate || details.reminderAt != stored.reminderAt ||
            details.contentMode != stored.contentMode || details.priority != stored.priority || details.plannedTime != stored.plannedTime

    private suspend fun updateDetails(id: TaskId, details: Details, now: Long): Int = dao.updateDetails(
        id = id.value,
        title = details.title,
        titleKey = searchKey(details.title),
        categoryId = details.categoryId.value,
        notes = details.notes,
        notesKey = details.notes?.let(::searchKey),
        weekStart = details.weekStart.toStorage(),
        dueDate = details.dueDate?.toStorage(),
        reminderAt = details.reminderAt?.toReminderStorage(),
        contentMode = details.contentMode.id,
        priority = details.priority.id,
        plannedTime = details.plannedTime?.toStorage(),
        updatedAt = now,
    )

    /**
     * Writes the row's fields and applies its [checklist]; returns the rows changed. A change to the items alone still
     * records `updated_at` on the row.
     */
    private suspend fun saveRow(id: TaskId, details: Details, checklist: ChecklistPlan, now: Long): Int {
        val rowChanged = updateDetails(id, details, now)
        writeChecklist(id, checklist, now)
        return if (rowChanged == 0 && checklist.changedIds.isNotEmpty()) dao.touch(id.value, now) else rowChanged
    }

    /** What a save changes in the stored subtasks: the [removed] ids, and each [rewritten] or [added] item with its sort key. */
    private class ChecklistPlan(
        val removed: List<String>,
        val rewritten: List<Pair<ChecklistDraftItem, String>>,
        val added: List<Pair<ChecklistDraftItem, String>>,
    ) {
        val changedIds: List<String> = removed + (rewritten + added).map { (item, _) -> item.id.value }
    }

    /**
     * Compares the draft's checklist with the row's stored items by id (finding 8): ids no longer in it are deleted, new
     * ids are inserted unchecked and unflagged, and existing ids get only their title and sort key. The keys that change
     * are those of the items the user moved and of as few others as possible ([SortKeys.assign]), so a moved item is one
     * row and an item moved back to its place is none. A notes-mode save has no items, so it deletes every stored one
     * (U-2). An id to insert that is taken, as after a delete the editor did not see ("Keep mine"), is replaced by a new
     * one everywhere in the plan. Reads only.
     */
    private suspend fun planChecklist(id: TaskId, details: Details): ChecklistPlan {
        val stored = checklistDao.findItems(id.value).associateBy { it.id }
        val newIds = findTakenItemIds(details.checklist.map { it.id.value }.filterNot { it in stored })
            .associateWith { ChecklistItemId.random() }
        val items = details.checklist.map { item -> newIds[item.id.value]?.let { item.copy(id = it) } ?: item }
        val movedItems = details.movedItems.mapTo(mutableSetOf()) { newIds[it]?.value ?: it }
        val draftIds = items.mapTo(mutableSetOf()) { it.id.value }
        val newKeys = SortKeys.assign(items.map { Keyed(it.id.value, stored[it.id.value]?.sortKey) }, movedItems)
        val (existing, added) = items.partition { it.id.value in stored }
        return ChecklistPlan(
            removed = stored.keys.filterNot { it in draftIds },
            rewritten = existing.mapNotNull { item ->
                val before = stored.getValue(item.id.value)
                val key = newKeys[before.id] ?: before.sortKey
                (item to key).takeIf { item.title != before.title || key != before.sortKey }
            },
            added = added.map { it to newKeys.getValue(it.id.value) },
        )
    }

    /**
     * Applies [plan] to the row's items. Never writes a tick or completion flag of an existing item. It never completes a
     * task (I3) and, since D-91 (Q1 agent default, withdrawing I5), never reopens one: an item added to a completed task
     * stays open and the task stays completed (AC-TA19).
     */
    private suspend fun writeChecklist(id: TaskId, plan: ChecklistPlan, now: Long) {
        plan.removed.chunked(MAX_BOUND_IDS).forEach { checklistDao.deleteItems(it) }
        plan.rewritten.forEach { (item, key) ->
            checklistDao.updateStructure(item.id.value, item.title, searchKey(item.title), key, now)
        }
        insertItems(id, plan.added.map { it.first }, plan.added.map { it.second }, now)
    }

    /** [planChecklist] and [writeChecklist] in one, for a save that is a group whatever its size. */
    private suspend fun saveChecklist(id: TaskId, details: Details, now: Long) =
        writeChecklist(id, planChecklist(id, details), now)

    /** Inserts [items] with their sort [keys] as unchecked, unflagged items of [taskId]; a reused id throws. */
    private suspend fun insertItems(taskId: TaskId, items: List<ChecklistDraftItem>, keys: List<String>, now: Long) {
        val rows = items.zip(keys) { item, key ->
            TaskChecklistItemEntity(
                id = item.id.value,
                taskId = taskId.value,
                title = item.title,
                titleKey = searchKey(item.title),
                sortKey = key,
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
        val rows = items.zip(SortKeys.initial(items.size)) { item, key ->
            SeriesChecklistItemEntity(
                id = ChecklistItemId.random().value,
                seriesId = seriesId,
                title = item.title,
                sortKey = key,
                sourceListId = item.sourceListId,
                sourceItemId = item.sourceItemId,
                createdAt = now,
                updatedAt = now,
            )
        }
        if (rows.isNotEmpty()) checklistDao.insertSeriesItems(rows)
    }

    /** Copies the template items of series [from] to the new series [to], with new ids and the same sort keys. */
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
            titleKey = searchKey(details.title),
            categoryId = details.categoryId.value,
            notes = details.notes,
            notesKey = details.notes?.let(::searchKey),
            weekStart = checkNotNull(details.weekStart) { "A task in a series needs a week" }.toStorage(),
            dueDate = details.dueDate?.toStorage(),
            reminderAt = details.reminderAt?.toReminderStorage(),
            contentMode = details.contentMode.id,
            priority = details.priority.id,
            plannedTime = details.plannedTime?.toStorage(),
            seriesId = seriesId,
            occurrenceDate = date.toStorage(),
            updatedAt = now,
        )
    }

    /** [newSeries] with the schedule, anchor, deadline offset, last date and count of [plan]. */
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
        until = plan.until,
        endCount = plan.endCount,
        startDate = startDate,
        template = template,
    )

    /**
     * A new series; without [chainId] it starts its own chain. Its chain position [startDate] defaults to [anchor].
     * [dueOffset] is its `due_offset_days` (null: undated). [template] is its reminder template, null for none.
     * [contentMode] and [notes] default to the draft's; the caller writes its template items right after inserting it.
     * [until] is its last date and [endCount] its "After N" count (both null: no end). Its priority and planned time
     * are the draft's.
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
        endCount: Int? = null,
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
            categoryId = details.categoryId.value,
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
            priority = details.priority.id,
            plannedTime = details.plannedTime?.toStorage(),
            endCount = endCount,
        )
    }

    /**
     * A new incomplete occurrence of this series on [date], in the week containing it, due on [generatedDueDate] (none
     * for an undated series) and with the reminder the series' template gives its deadline, or its date when undated,
     * if any. A catch-up row's reminder may already be past; it is stored anyway and never fires, because it was never
     * scheduled. It takes the series' priority, and its planned time when it has a planned day.
     */
    private fun TaskSeriesEntity.occurrenceRow(date: LocalDate, now: Long): TaskEntity {
        val due = generatedDueDate(date, dueOffsetDays)
        return occurrenceRow(date, due, reminderTemplate()?.reminderFor(due ?: date), now)
    }

    private fun TaskSeriesEntity.occurrenceRow(date: LocalDate, due: LocalDate?, reminder: LocalDateTime?, now: Long) = TaskEntity(
        id = ids.occurrence(id, date),
        title = title,
        titleKey = searchKey(title),
        categoryId = categoryId,
        notes = notes,
        notesKey = notes?.let(::searchKey),
        weekStart = WeekStart.containing(date).toStorage(),
        createdAt = now,
        updatedAt = now,
        completedAt = null,
        dueDate = due?.toStorage(),
        seriesId = id,
        occurrenceDate = date.toStorage(),
        reminderAt = reminder?.toReminderStorage(),
        contentMode = contentMode,
        priority = priority,
        plannedTime = plannedTime.takeIf { due != null },
    )

    /** The stored reminder template; both columns are written together, so exactly one being set fails loudly. */
    private fun TaskSeriesEntity.reminderTemplate(): ReminderTemplate? {
        if (reminderOffsetDays == null && reminderTime == null) return null
        val offset = checkNotNull(reminderOffsetDays) { "Series $id has a reminder time but no offset" }
        val time = checkNotNull(reminderTime) { "Series $id has a reminder offset but no time" }
        return ReminderTemplate(offset, LocalTime.parse(time))
    }

    /** The stored rule and weekdays; an unknown rule or weekdays that do not match the rule fail loudly. */
    private fun TaskSeriesEntity.schedule(): RepeatSchedule = scheduleFromStorage(repeatRule, weekdays, "Series $id")

    /** Reads the row back inside the caller's transaction; it exists because the caller found it there. */
    private suspend fun readBack(id: TaskId, changedRows: Int): EditTaskResult {
        val stored = checkNotNull(find(id.value))
        return if (changedRows > 0) TaskUpdated(stored) else TaskUnchanged(stored)
    }

    /**
     * The draft-only preconditions: a repeat needs a week (its deadline is optional); a draft without a repeat has no
     * repeat end; a planned time needs a planned day.
     */
    private fun requireDraftPreconditions(draft: TaskDraft) {
        require(draft.repeat == null || draft.weekStart != null) { "A repeating task needs a week" }
        require(draft.repeat != null || draft.repeatEnd == RepeatEnd.Never) { "A task without a repeat has no repeat end" }
        require(draft.plannedTime == null || draft.dueDate != null) { "A planned time needs a planned day" }
    }

    /** The preconditions that depend on the stored task; reads nothing itself. */
    private fun requireEditPreconditions(stored: Task, draft: TaskDraft, scope: ChangeScope) {
        require(!stored.isRecurring || scope != ChangeScope.THIS_OCCURRENCE || draft.repeat == stored.occurrence?.schedule) {
            "This occurrence cannot change the repeat"
        }
        require(!stored.isRecurring || scope != ChangeScope.THIS_OCCURRENCE || draft.repeatEnd == stored.occurrence?.end) {
            "This occurrence cannot change the repeat end"
        }
        if (draft.weekStart == null) requireMayLeaveWeek(stored)
        requireTemplateInWindow(stored, draft, scope)
    }

    /** A task linked to a series, even a stopped one, can never be in the Inbox. */
    private fun requireMayLeaveWeek(task: Task) {
        require(task.occurrence == null) { "Task ${task.id} belongs to a series and needs a week" }
    }

    /**
     * When the save takes the series reminder template from [draft], its reminder must be within ±6 days of the draft's
     * deadline. A split ([splitsRecurringSeries]) is exempt (F002 G1): its row's deadline may move k weeks, so [split]
     * measures the placed reminder from [SplitPlacement.reminderBase] instead ([pieceTemplate]), before any write.
     */
    private fun requireTemplateInWindow(stored: Task?, draft: TaskDraft, scope: ChangeScope) {
        require(
            !takesReminderTemplateFromDraft(stored, draft, scope) || splitsRecurringSeries(stored, draft, scope) ||
                draftReminderFitsTemplate(draft),
        ) {
            "A repeating task's reminder must be within 6 days of its due date"
        }
    }

    private suspend fun <R> writeTransaction(origin: WriteOrigin = WriteOrigin.USER, block: suspend WriteScope.() -> R): R =
        writer.write(origin, block)

    /**
     * Runs [update] and reads the row back inside one immediate write transaction. [update] reads the clock itself,
     * after the writer lock is held, so writes to one row commit in timestamp order.
     */
    private suspend fun updateAndReadBack(id: TaskId, update: suspend WriteScope.() -> Int): TaskChangeResult =
        writeTransaction {
            val changedRows = update()
            val stored = find(id.value)
            when {
                stored == null -> TaskNotFound(id)
                changedRows > 0 -> TaskUpdated(stored)
                else -> TaskUnchanged(stored)
            }
        }

    private fun LocalDate.dayBefore(): LocalDate = minus(1, DateTimeUnit.DAY)

    /**
     * This draft with its week and deadline moved forward [weeks] whole weeks (series start, k > 0) and the row's
     * [reminder] as placed by [startReminder].
     */
    private fun TaskDraft.shiftedByWeeks(weeks: Int, reminder: LocalDateTime?): TaskDraft = copy(
        weekStart = weekStart?.let { WeekStart.containing(it.date.plusWeeks(weeks)) },
        dueDate = dueDate?.plusWeeks(weeks),
        reminderAt = reminder,
    )

    private companion object {
        /** [SyncDao.findTakenItemIds] binds each id three times and SQLite 3.18 binds at most 999 values. */
        const val ITEM_ID_CHUNK = 300

        /** [reminderCandidates] order: earliest reminder first, then id. */
        val ReminderOrder: Comparator<Task> = compareBy<Task>({ it.reminderAt }, { it.id.value })
    }
}

/** The scope as an intent stores it: a fixed text, whatever the enum is called later. */
private fun ChangeScope.intentName(): String = when (this) {
    ChangeScope.THIS_OCCURRENCE -> "this_occurrence"
    ChangeScope.THIS_AND_FOLLOWING -> "this_and_following"
}

/**
 * The fields the user entered in [draft], in their stored form (validation bounds only the trimmed title and notes that
 * are not blank), without the checklist: its items are entries of their own and would make the intent unbounded (the
 * server takes 64 KiB). The notes are left out when the draft is a checklist.
 */
internal fun JsonObjectBuilder.putDraft(draft: TaskDraft) {
    putJsonObject("draft") {
        put("title", draft.title.trim())
        put("categoryId", draft.categoryId?.value)
        put("contentMode", draft.contentMode.id)
        put("notes", draft.notes?.takeIf { draft.contentMode == TaskContentMode.NOTES && it.isNotBlank() })
        put("weekStart", draft.weekStart.toStorage())
        put("dueDate", draft.dueDate?.toStorage())
        put("plannedTime", draft.plannedTime?.toStorage())
        put("reminderAt", draft.reminderAt?.toReminderStorage())
        put("priority", draft.priority.id)
        put("goalId", draft.goalId?.value)
        draft.repeat?.let { repeat ->
            putJsonObject("repeat") {
                put("rule", repeat.rule.id)
                putJsonArray("weekdays") { repeat.weekdays.map { it.isoDayNumber }.sorted().forEach { add(it) } }
            }
            putJsonObject("repeatEnd") {
                when (val end = draft.repeatEnd) {
                    RepeatEnd.Never -> put("kind", RepeatEndKind.NEVER.id)
                    is RepeatEnd.OnDate -> {
                        put("kind", RepeatEndKind.UNTIL.id)
                        put("until", end.date.toStorage())
                    }
                    is RepeatEnd.AfterCount -> {
                        put("kind", RepeatEndKind.COUNT.id)
                        put("count", end.count)
                    }
                }
            }
        }
    }
}

/** [weeks] whole weeks later. */
private fun LocalDate.plusWeeks(weeks: Int): LocalDate = plus(weeks * 7, DateTimeUnit.DAY)

/**
 * The same-date goal carry-over of a split or restart (D-114): from the goal links of the unfinished rows the edit
 * deleted ([deleted], same chain, same transaction), each date maps to its goal when exactly one distinct goal was
 * deleted on it; a date with two different goals carries none. [editedDate], where the edited row now stands, is left
 * out: the edited row keeps its own goal. Pure.
 */
internal fun goalCarry(deleted: List<OccurrenceGoalLink>, editedDate: LocalDate): Map<LocalDate, String> =
    deleted.groupBy { LocalDate.parse(it.occurrenceDate) }
        .filterKeys { it != editedDate }
        .mapNotNull { (date, links) -> links.map { it.goalId }.distinct().singleOrNull()?.let { date to it } }
        .toMap()
