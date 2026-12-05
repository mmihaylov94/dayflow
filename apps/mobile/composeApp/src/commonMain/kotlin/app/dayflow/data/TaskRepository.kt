package app.dayflow.data

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import app.dayflow.task.ChangeScope
import app.dayflow.task.CreateTaskResult
import app.dayflow.task.DeleteTaskResult
import app.dayflow.task.EditTaskResult
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
import app.dayflow.task.TaskChangeResult
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskDisplayOrder
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskDueOrder
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskInputValidationResult
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.task.catchUpFloor
import app.dayflow.task.isOccurrenceDate
import app.dayflow.task.occurrenceDates
import app.dayflow.task.validateTaskInput
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * The only entry point to stored tasks. Screens use it through [TaskOperations] and never query database tables.
 *
 * - The API takes IDs and drafts, never [Task] snapshots, and every write either is one focused SQL statement or runs
 *   in one immediate write transaction that reads the row first, so a stale snapshot cannot overwrite newer fields.
 * - Preconditions ([IllegalArgumentException]) are checked before any not-found or validation result and before any
 *   write (C-8). Draft input is otherwise validated by [validateTaskInput] before anything is written.
 * - A change that matches the stored task writes nothing and returns [TaskUnchanged].
 * - Storage exceptions propagate unchanged; they are never reported as an outcome.
 * - It never reads a time zone: "today" is always passed in.
 *
 * Recurrence: a series row (`task_series`) holds the template, rule, anchor, optional last date and a high-water mark
 * (`generated_through`). Each occurrence is an ordinary task row keyed by (series, occurrence date), which is unique.
 * Only [prepareOccurrences] generates dates past the high-water mark; create and edit write only the current row
 * (F-3), except that a split regenerates the new series up to the old mark (F-2). The pieces a recurring task is split
 * into share a chain (C-13): "This and following" (split, stop, delete) from an occurrence also ends every later piece,
 * so pieces never overlap and a stop is never undone.
 */
class TaskRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    private val newTaskId: () -> TaskId = { TaskId.random() },
) : TaskOperations {
    private val dao = database.taskDao()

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
        val series = dao.findSeriesToGenerate(through.toStorage())
        if (series.isNotEmpty()) {
            val now = clock.nowForStorage().toStorage()
            val floor = catchUpFloor(today)
            series.forEach { row ->
                val until = row.untilDate?.let(LocalDate::parse)
                val upper = if (until == null) through else minOf(through, until)
                val lower = maxOf(LocalDate.parse(row.generatedThrough), floor)
                occurrenceDates(row.rule(), LocalDate.parse(row.anchorDate), lower, upper).forEach { date ->
                    dao.insertOrIgnore(row.occurrenceRow(date, now))
                }
                dao.updateGeneratedThrough(row.id, upper.toStorage())
            }
        }
    }

    /** The stored task, or null when no task has [id]. */
    suspend fun getTask(id: TaskId): Task? = dao.findWithSeriesById(id.value)?.toTask()

    /**
     * Validates [draft] and stores it as a new incomplete task with a new ID. Every call creates a new task;
     * preventing duplicate submissions is the UI's job. Invalid input generates no ID and stores nothing.
     *
     * With a repeat, one transaction also creates the series, anchored at the due date with its high-water mark there,
     * and the task becomes its first occurrence. Nothing further is generated (F-3).
     */
    override suspend fun createTask(draft: TaskDraft): CreateTaskResult {
        requireRepeatHasDueDate(draft)
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> return TaskInputRejected(result.errors)
            is TaskInputValidationResult.Valid -> result
        }
        val now = clock.nowForStorage().toStorage()
        val series = draft.repeat?.let { rule ->
            val anchor = requireNotNull(draft.dueDate)
            newSeries(Details(input, draft), rule, anchor, generatedThrough = anchor, now = now)
        }
        val entity = TaskEntity(
            id = newTaskId().value,
            title = input.title,
            categoryId = input.category.id,
            notes = input.notes,
            weekStart = draft.weekStart.toStorage(),
            createdAt = now,
            updatedAt = now,
            completedAt = null,
            dueDate = draft.dueDate?.toStorage(),
            seriesId = series?.id,
            occurrenceDate = series?.anchorDate,
        )
        if (series == null) {
            dao.insert(entity)
        } else {
            writeTransaction {
                dao.insertSeries(series)
                dao.insert(entity)
            }
        }
        return TaskCreated(entity.toTask(series?.repeatRule, series?.untilDate))
    }

    /**
     * Saves title, category, notes, week and due date together. Keeps the ID, creation time and completion.
     * Invalid input is rejected before anything is written, even when no task has [id].
     *
     * [scope] applies only when the stored task [Task.isRecurring]:
     * - [ChangeScope.THIS_OCCURRENCE] updates this row only; its occurrence date and series stay.
     * - [ChangeScope.THIS_AND_FOLLOWING] without a repeat stops the series at this occurrence and deletes its later
     *   unfinished occurrences; with a repeat it splits the series (see [split]). When nothing series-wide changed
     *   (title, category, notes, due date and repeat), it only updates this row, so a week-only change saves and no
     *   change returns [TaskUnchanged].
     *
     * A task that does not repeat (no series, or its series stopped at or before it) is updated in place, keeping any
     * stopped-series link as history; adding a repeat makes it the first occurrence of a new series, which joins the
     * old series' chain, takes over that chain's completed rows on its grid after its anchor (R-9) and generates nothing
     * before the old occurrence date (R-11).
     */
    override suspend fun editTask(id: TaskId, draft: TaskDraft, scope: ChangeScope): EditTaskResult {
        requireRepeatHasDueDate(draft)
        val input = when (val result = validateTaskInput(draft.title, draft.categoryId, draft.notes)) {
            is TaskInputValidationResult.Invalid -> {
                // C-8: a scope precondition violation is reported ahead of the rejection. Reads only.
                dao.findWithSeriesById(id.value)?.let { requireScopeKeepsRepeat(it.toTask(), draft, scope) }
                return TaskInputRejected(result.errors)
            }
            is TaskInputValidationResult.Valid -> result
        }
        return writeTransaction<EditTaskResult> {
            val stored = dao.findWithSeriesById(id.value)?.toTask()
            if (stored == null) {
                TaskNotFound(id)
            } else {
                requireScopeKeepsRepeat(stored, draft, scope)
                editStored(stored, Details(input, draft), draft.repeat, scope)
            }
        }
    }

    /** Assigns the task to [weekStart], keeping every other field. The same week is a no-op. */
    suspend fun moveTask(id: TaskId, weekStart: WeekStart): TaskChangeResult =
        updateAndReadBack(id) { dao.updateWeek(id.value, weekStart.toStorage(), clock.nowForStorage().toStorage()) }

    /** Records the current instant as the completion time. An already completed task is left untouched. */
    override suspend fun completeTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { dao.markCompleted(id.value, clock.nowForStorage().toStorage()) }

    /** Clears the completion time. An incomplete task is left untouched. */
    override suspend fun reopenTask(id: TaskId): TaskChangeResult =
        updateAndReadBack(id) { dao.markIncomplete(id.value, clock.nowForStorage().toStorage()) }

    /**
     * Physically removes the task. Confirmation belongs to the UI. The high-water mark keeps a deleted occurrence from
     * being generated again.
     *
     * For a task that [Task.isRecurring], [ChangeScope.THIS_AND_FOLLOWING] also ends the series the day before this
     * occurrence, ends every later piece of its chain (C-13) and deletes their later unfinished occurrences; completed
     * ones stay. Otherwise [scope] is ignored.
     */
    override suspend fun deleteTask(id: TaskId, scope: ChangeScope): DeleteTaskResult =
        writeTransaction<DeleteTaskResult> {
            val stored = dao.findWithSeriesById(id.value)?.toTask()
            val occurrence = stored?.occurrence?.takeIf { it.repeatsAfter }
            when {
                stored == null -> TaskNotFound(id)
                occurrence == null || scope == ChangeScope.THIS_OCCURRENCE -> {
                    dao.deleteById(id.value)
                    TaskDeleted(id)
                }
                else -> {
                    val now = clock.nowForStorage().toStorage()
                    val series = seriesOf(id, occurrence)
                    val date = occurrence.occurrenceDate
                    dao.updateUntil(series.id, date.dayBefore().toStorage(), now)
                    dao.deleteById(id.value)
                    dao.deleteUnfinishedAfter(series.id, date.toStorage())
                    endLaterPieces(series, date, now)
                    TaskDeleted(id)
                }
            }
        }

    /** Closes the database. Only tests call this; the process-wide repository stays open. */
    internal fun close() = database.close()

    /** The validated fields a create or edit writes to the row (and to a new series' template). */
    private class Details(input: TaskInputValidationResult.Valid, draft: TaskDraft) {
        val title = input.title
        val category = input.category
        val notes = input.notes
        val weekStart = draft.weekStart
        val dueDate = draft.dueDate
    }

    /** Applies an edit to [stored] inside the caller's write transaction. */
    private suspend fun editStored(
        stored: Task,
        details: Details,
        repeat: RepeatRule?,
        scope: ChangeScope,
    ): EditTaskResult {
        val now = clock.nowForStorage().toStorage()
        val occurrence = stored.occurrence?.takeIf { it.repeatsAfter }
        return when {
            occurrence == null && repeat == null -> readBack(stored.id, updateDetails(stored.id, details, now))
            occurrence == null -> {
                // Adding a repeat; a task that already had a series (now ended) keeps its chain (C-13) and the new
                // series takes over that chain's completed rows on its grid after the anchor (R-9). Like a split, it
                // starts at the old occurrence's chain position P and never generates before P: its high-water mark is
                // max(A, P − 1 day) (R-3, R-11, R-12). Without an old series both are the anchor.
                val anchor = requireNotNull(details.dueDate)
                val previous = stored.occurrence?.let { seriesOf(stored.id, it) to it.occurrenceDate }
                val old = previous?.first
                val position = previous?.let { (oldSeries, date) -> oldSeries.positionOf(date) }
                val series = newSeries(
                    details = details,
                    rule = requireNotNull(repeat),
                    anchor = anchor,
                    generatedThrough = position?.let { maxOf(anchor, it.dayBefore()) } ?: anchor,
                    now = now,
                    chainId = old?.chainId,
                    startDate = position ?: anchor,
                )
                dao.insertSeries(series)
                moveToSeries(stored.id, details, series.id, anchor, now)
                if (old != null) adoptCompleted(series, dao.findCompletedInChainAfter(old.chainId, anchor.toStorage()))
                readBack(stored.id, changedRows = 1)
            }
            scope == ChangeScope.THIS_OCCURRENCE || !changesSeries(stored, details, repeat, occurrence) ->
                readBack(stored.id, updateDetails(stored.id, details, now))
            repeat == null -> {
                // Stop: this occurrence stays as the recurring task's last; completed later ones stay too.
                val series = seriesOf(stored.id, occurrence)
                val date = occurrence.occurrenceDate
                dao.updateUntil(series.id, date.toStorage(), now)
                dao.deleteUnfinishedAfter(series.id, date.toStorage())
                endLaterPieces(series, date, now)
                updateDetails(stored.id, details, now)
                readBack(stored.id, changedRows = 1)
            }
            else -> {
                split(stored, details, repeat, occurrence, now)
                readBack(stored.id, changedRows = 1)
            }
        }
    }

    /**
     * "This and following" with a repeat (F-1, F-2, U-2, C-13), inside the caller's transaction. X is this occurrence:
     * series S, occurrence date D, chain position P = max(D, S's start date) (R-7).
     * 1. The chain's end E is read first (the last date of its active piece with the greatest start; null while open).
     * 2. S ends the day before D and its unfinished occurrences after D are deleted, individually edited ones included.
     *    Every piece of the chain starting after P is ended and its unfinished occurrences deleted. G* is the greatest
     *    high-water mark among S and those pieces.
     * 3. A new series N in the same chain, starting at P, is anchored at A, with the draft as template and E as its
     *    last date, so a stop is never undone. A is the occurrence date D when the due date is unchanged (R-4; this row
     *    keeps its own due date), else the new due date.
     * 4. This row moves to (N, A) with the draft's fields.
     * 5. Completed occurrences of S after D and of the later pieces move to N (see [adoptCompleted]).
     * 6. Every N grid date in (max(A, P − 1 day), min(max(A, G*), E)] is inserted unless present (R-3, R-12: never
     *    before P);
     *    N's high-water mark is the larger of A and that upper bound. No catch-up floor applies, so stored missed
     *    history is regenerated rather than dropped.
     */
    private suspend fun split(stored: Task, details: Details, repeat: RepeatRule, occurrence: Occurrence, now: Long) {
        val old = seriesOf(stored.id, occurrence)
        val date = occurrence.occurrenceDate
        val chainEnd = dao.findChainEnd(old.chainId)?.let(LocalDate::parse)
        dao.updateUntil(old.id, date.dayBefore().toStorage(), now)
        dao.deleteUnfinishedAfter(old.id, date.toStorage())
        val later = endLaterPieces(old, date, now)
        val highWater = (later + old).maxOf { LocalDate.parse(it.generatedThrough) }

        val anchor = if (details.dueDate == stored.dueDate) date else requireNotNull(details.dueDate)
        val upper = maxOf(anchor, highWater).let { if (chainEnd == null) it else minOf(it, chainEnd) }
        val position = old.positionOf(date)
        val lower = maxOf(anchor, position.dayBefore())
        val series = newSeries(
            details = details,
            rule = repeat,
            anchor = anchor,
            generatedThrough = maxOf(anchor, upper),
            now = now,
            chainId = old.chainId,
            until = chainEnd,
            startDate = position,
        )
        dao.insertSeries(series)
        moveToSeries(stored.id, details, series.id, anchor, now)

        adoptCompleted(
            series,
            dao.findCompletedAfter(old.id, date.toStorage()) + later.flatMap { dao.findCompletedInSeries(it.id) },
        )
        occurrenceDates(repeat, anchor, lower, upper).forEach { dao.insertOrIgnore(series.occurrenceRow(it, now)) }
    }

    /**
     * Moves the completed occurrences in [rows] to the newly inserted [series] unchanged when they fall on its grid
     * after its anchor and on or before its last date, one per date (the earliest row of a date wins), so generation
     * never adds a second row for that date. The others stay as history. Used by a split (step 5) and by adding a
     * repeat to an occurrence of an ended chain (R-9).
     */
    private suspend fun adoptCompleted(series: TaskSeriesEntity, rows: List<TaskEntity>) {
        val rule = series.rule()
        val anchor = LocalDate.parse(series.anchorDate)
        val until = series.untilDate?.let(LocalDate::parse)
        val taken = mutableSetOf(anchor)
        rows.sortedBy { it.occurrenceDate }.forEach { row ->
            val rowDate = LocalDate.parse(checkNotNull(row.occurrenceDate))
            val fits = rowDate > anchor && (until == null || rowDate <= until) &&
                isOccurrenceDate(rule, anchor, rowDate)
            if (fits && taken.add(rowDate)) dao.updateSeriesLink(row.id, series.id)
        }
    }

    /** The chain position of this series' occurrence on [date]: the later of [date] and the series' start (R-7). */
    private fun TaskSeriesEntity.positionOf(date: LocalDate): LocalDate = maxOf(date, LocalDate.parse(startDate))

    /** The series [occurrence] belongs to; a row's series link is kept by this repository, so it must exist. */
    private suspend fun seriesOf(id: TaskId, occurrence: Occurrence): TaskSeriesEntity {
        val seriesId = occurrence.seriesId.value
        return dao.findSeries(seriesId) ?: throw IllegalStateException("Task $id has missing series $seriesId")
    }

    /**
     * Ends every piece of [series]' chain starting after the chain position of its occurrence on [date] (C-13, R-7):
     * each piece's last date becomes the day before its anchor, so it generates nothing, and its unfinished occurrences
     * are deleted; completed ones stay. Returns the pieces as they were before.
     */
    private suspend fun endLaterPieces(series: TaskSeriesEntity, date: LocalDate, now: Long): List<TaskSeriesEntity> {
        val later = dao.findLaterPieces(series.chainId, series.id, series.positionOf(date).toStorage())
        later.forEach { piece ->
            dao.updateUntil(piece.id, LocalDate.parse(piece.anchorDate).dayBefore().toStorage(), now)
            dao.deleteUnfinishedInSeries(piece.id)
        }
        return later
    }

    /** Whether an edit changes anything the series shares: title, category, notes, due date or repeat. */
    private fun changesSeries(stored: Task, details: Details, repeat: RepeatRule?, occurrence: Occurrence): Boolean =
        details.title != stored.title || details.category != stored.category || details.notes != stored.notes ||
            details.dueDate != stored.dueDate || repeat != occurrence.rule

    private suspend fun updateDetails(id: TaskId, details: Details, now: Long): Int = dao.updateDetails(
        id = id.value,
        title = details.title,
        categoryId = details.category.id,
        notes = details.notes,
        weekStart = details.weekStart.toStorage(),
        dueDate = details.dueDate?.toStorage(),
        updatedAt = now,
    )

    private suspend fun moveToSeries(id: TaskId, details: Details, seriesId: String, date: LocalDate, now: Long) {
        dao.updateDetailsInSeries(
            id = id.value,
            title = details.title,
            categoryId = details.category.id,
            notes = details.notes,
            weekStart = details.weekStart.toStorage(),
            dueDate = details.dueDate?.toStorage(),
            seriesId = seriesId,
            occurrenceDate = date.toStorage(),
            updatedAt = now,
        )
    }

    /** A new series; without [chainId] it starts its own chain. Its chain position [startDate] defaults to [anchor]. */
    private fun newSeries(
        details: Details,
        rule: RepeatRule,
        anchor: LocalDate,
        generatedThrough: LocalDate,
        now: Long,
        chainId: String? = null,
        until: LocalDate? = null,
        startDate: LocalDate = anchor,
    ): TaskSeriesEntity {
        val id = SeriesId.random().value
        return TaskSeriesEntity(
            id = id,
            chainId = chainId ?: id,
            title = details.title,
            categoryId = details.category.id,
            notes = details.notes,
            repeatRule = rule.id,
            anchorDate = anchor.toStorage(),
            startDate = startDate.toStorage(),
            untilDate = until?.toStorage(),
            generatedThrough = generatedThrough.toStorage(),
            createdAt = now,
            updatedAt = now,
        )
    }

    /** A new incomplete occurrence of this series on [date], in the week containing it and due that day. */
    private fun TaskSeriesEntity.occurrenceRow(date: LocalDate, now: Long) = TaskEntity(
        id = newTaskId().value,
        title = title,
        categoryId = categoryId,
        notes = notes,
        weekStart = WeekStart.containing(date).toStorage(),
        createdAt = now,
        updatedAt = now,
        completedAt = null,
        dueDate = date.toStorage(),
        seriesId = id,
        occurrenceDate = date.toStorage(),
    )

    private fun TaskSeriesEntity.rule(): RepeatRule =
        RepeatRule.fromId(repeatRule) ?: throw IllegalStateException("Series $id has unknown rule '$repeatRule'")

    /** Reads the row back inside the caller's transaction; it exists because the caller found it there. */
    private suspend fun readBack(id: TaskId, changedRows: Int): EditTaskResult {
        val stored = checkNotNull(dao.findWithSeriesById(id.value)).toTask()
        return if (changedRows > 0) TaskUpdated(stored) else TaskUnchanged(stored)
    }

    private fun requireRepeatHasDueDate(draft: TaskDraft) {
        require(draft.repeat == null || draft.dueDate != null) { "A repeat needs a due date" }
    }

    private fun requireScopeKeepsRepeat(stored: Task, draft: TaskDraft, scope: ChangeScope) {
        require(!stored.isRecurring || scope != ChangeScope.THIS_OCCURRENCE || draft.repeat == stored.occurrence?.rule) {
            "This occurrence cannot change the repeat"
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
}
