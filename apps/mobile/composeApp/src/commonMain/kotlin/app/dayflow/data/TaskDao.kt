package app.dayflow.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Columns every task read selects: the row plus its series' rule and last date, and whether an active later piece of
 * its chain exists ([TaskWithSeries]): one starting after the row's chain position, the later of its occurrence date
 * and its series' start date (R-7; scalar `MAX`), and whether another active piece covers that position: it starts on
 * or before it and has no end or ends on or after it. Without a series every comparison is NULL, so both flags are 0.
 * The checklist counts (ticked, all) are subqueries on `task_checklist_items`, so every observed read also re-runs
 * after a tick that changes no task row.
 *
 * Schema v10 adds the series' anchor, start and chain, and the chain's end piece (the active piece with the greatest
 * start, equal starts going to the one created last, exactly as [TaskDao.findChainEnd] picks it): its `until_date` and
 * `end_count`, and whether any piece of the chain is active. The repository turns them into `Occurrence.end`.
 */
private const val TASK_WITH_SERIES =
    """
    SELECT tasks.*, task_series.repeat_rule AS series_repeat_rule, task_series.weekdays AS series_weekdays,
        task_series.until_date AS series_until_date, task_series.anchor_date AS series_anchor_date,
        task_series.start_date AS series_start_date, task_series.chain_id AS series_chain_id,
        (
            SELECT ending.until_date FROM task_series AS ending
            WHERE ending.chain_id = task_series.chain_id AND (ending.until_date IS NULL OR ending.until_date >= ending.anchor_date)
            ORDER BY ending.start_date DESC, ending.created_at DESC, ending.rowid DESC LIMIT 1
        ) AS series_chain_end,
        (
            SELECT ending.end_count FROM task_series AS ending
            WHERE ending.chain_id = task_series.chain_id AND (ending.until_date IS NULL OR ending.until_date >= ending.anchor_date)
            ORDER BY ending.start_date DESC, ending.created_at DESC, ending.rowid DESC LIMIT 1
        ) AS series_chain_end_count,
        EXISTS (
            SELECT 1 FROM task_series AS active
            WHERE active.chain_id = task_series.chain_id
                AND (active.until_date IS NULL OR active.until_date >= active.anchor_date)
        ) AS series_chain_active,
        EXISTS (
            SELECT 1 FROM task_series AS later
            WHERE later.chain_id = task_series.chain_id AND later.id != task_series.id
                AND later.start_date > MAX(tasks.occurrence_date, task_series.start_date)
                AND (later.until_date IS NULL OR later.until_date >= later.anchor_date)
        ) AS series_chain_continues,
        EXISTS (
            SELECT 1 FROM task_series AS other
            WHERE other.chain_id = task_series.chain_id AND other.id != task_series.id
                AND other.start_date <= MAX(tasks.occurrence_date, task_series.start_date)
                AND (other.until_date IS NULL OR (other.until_date >= other.anchor_date
                    AND other.until_date >= MAX(tasks.occurrence_date, task_series.start_date)))
        ) AS series_chain_active_after,
        (
            SELECT COUNT(*) FROM task_checklist_items AS ticked
            WHERE ticked.task_id = tasks.id AND ticked.checked_at IS NOT NULL
        ) AS checklist_done,
        (SELECT COUNT(*) FROM task_checklist_items AS item WHERE item.task_id = tasks.id) AS checklist_total
    FROM tasks LEFT JOIN task_series ON task_series.id = tasks.series_id
    """

/**
 * Focused statements on `tasks` and `task_series`. Each task update writes only its own columns and only when
 * something actually changes (`IS NOT` is null-safe and case-sensitive), returning the number of rows changed (0 or 1).
 * `id` and `created_at` are never updated. Ordering is applied in Kotlin by `taskDisplayOrder`, `TaskInboxOrder` and
 * `TaskPlanOrder`, except the search ([search]), which orders and caps in SQL.
 * Every statement that writes `title` or `notes` also writes its search key (`title_key`, `notes_key`, schema v12).
 * Dates are ISO-8601 strings, so SQL compares them in calendar order.
 */
@Dao
interface TaskDao {

    /** Never replaces: a duplicate primary key or (series, occurrence date) throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(task: TaskEntity)

    /** Skips the row when its (series, occurrence date) already exists; returns -1 when skipped. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOrIgnore(task: TaskEntity): Long

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun findById(id: String): TaskEntity?

    @Query("$TASK_WITH_SERIES WHERE tasks.id = :id")
    suspend fun findWithSeriesById(id: String): TaskWithSeries?

    // The repository's observed task lists re-run these in one read transaction with [findActivePieces] whenever a
    // table they read changes (TASK_READ_TABLES in TaskReads.kt), so a row's count end always matches its pieces.

    @Query("$TASK_WITH_SERIES WHERE tasks.week_start = :weekStart")
    suspend fun findByWeek(weekStart: String): List<TaskWithSeries>

    @Query("$TASK_WITH_SERIES WHERE tasks.completed_at IS NULL AND tasks.due_date <= :date")
    suspend fun findUnfinishedDueThrough(date: String): List<TaskWithSeries>

    /** Inbox rows: no assigned week, finished or not. */
    @Query("$TASK_WITH_SERIES WHERE tasks.week_start IS NULL")
    suspend fun findInbox(): List<TaskWithSeries>

    /** Unfinished rows assigned to a week before [weekStart]; Inbox rows (NULL week) never match. */
    @Query("$TASK_WITH_SERIES WHERE tasks.completed_at IS NULL AND tasks.week_start < :weekStart")
    suspend fun findUnfinishedBefore(weekStart: String): List<TaskWithSeries>

    @Query("$TASK_WITH_SERIES WHERE tasks.completed_at IS NOT NULL")
    suspend fun findCompleted(): List<TaskWithSeries>

    /**
     * The task search (V2 section 3, AC-CS19 to AC-CS31), bound parameters only:
     * - text: [textKey] empty, or contained (`instr`, so `%`, `_`, `'` and `\` are literal) in `title_key`, `notes_key` or
     *   a subtask's `title_key`; one row per task;
     * - category and priority: `IN` the lists when their count is above 0 (empty lists carry one unused placeholder);
     * - [status]: 0 all, 1 unfinished, 2 completed; [scheduling]: 0 all, 1 the week [week], 2 the Backlog;
     * - planned day: within [from]..[to] (inclusive) when [hasRange], or no planned day when [undated], or any when
     *   neither.
     * Ordered as `taskSearchOrder` (the Backlog first in `TaskInboxOrder`, then weeks newest first in `taskDisplayOrder`
     * with unknown categories last) and limited to [limit] rows. Reads only; never generates.
     */
    @Query(
        """
        $TASK_WITH_SERIES
        LEFT JOIN categories AS search_category ON search_category.id = tasks.category_id
        WHERE (
                :textKey = ''
                OR instr(tasks.title_key, :textKey) > 0
                OR instr(ifnull(tasks.notes_key, ''), :textKey) > 0
                OR EXISTS (
                    SELECT 1 FROM task_checklist_items AS search_item
                    WHERE search_item.task_id = tasks.id AND instr(search_item.title_key, :textKey) > 0
                )
            )
            AND (:categoryCount = 0 OR tasks.category_id IN (:categoryIds))
            AND (:priorityCount = 0 OR tasks.priority IN (:priorities))
            AND (
                :status = 0
                OR (:status = 1 AND tasks.completed_at IS NULL)
                OR (:status = 2 AND tasks.completed_at IS NOT NULL)
            )
            AND (
                :scheduling = 0
                OR (:scheduling = 1 AND tasks.week_start = :week)
                OR (:scheduling = 2 AND tasks.week_start IS NULL)
            )
            AND (
                (:hasRange = 0 AND :undated = 0)
                OR (:hasRange = 1 AND tasks.due_date BETWEEN :from AND :to)
                OR (:undated = 1 AND tasks.due_date IS NULL)
            )
        ORDER BY (tasks.week_start IS NOT NULL), tasks.week_start DESC,
            CASE WHEN tasks.week_start IS NULL THEN 0 ELSE search_category.id IS NULL END,
            CASE WHEN tasks.week_start IS NULL THEN NULL ELSE search_category.sort_key END,
            CASE WHEN tasks.week_start IS NULL THEN NULL ELSE search_category.id END,
            (tasks.completed_at IS NOT NULL),
            (tasks.due_date IS NULL), tasks.due_date,
            CASE tasks.priority WHEN 'high' THEN 0 WHEN 'medium' THEN 1 WHEN 'low' THEN 2 ELSE 1 END,
            (tasks.planned_time IS NULL), tasks.planned_time,
            (tasks.occurrence_date IS NULL), tasks.occurrence_date,
            tasks.id
        LIMIT :limit
        """,
    )
    suspend fun search(
        textKey: String,
        categoryCount: Int,
        categoryIds: List<String>,
        priorityCount: Int,
        priorities: List<String>,
        status: Int,
        scheduling: Int,
        week: String?,
        hasRange: Boolean,
        from: String?,
        to: String?,
        undated: Boolean,
        limit: Int,
    ): List<TaskWithSeries>

    /** Every row, finished or not, any week or the Inbox: the Lists import candidates. */
    @Query(TASK_WITH_SERIES)
    suspend fun findAll(): List<TaskWithSeries>

    /** The rows linked to goal [goalId] (V2 section 4), finished or not, any week or the Backlog. */
    @Query("$TASK_WITH_SERIES WHERE tasks.goal_id = :goalId")
    suspend fun findByGoal(goalId: String): List<TaskWithSeries>

    /**
     * Links row [id] to [goalId], or unlinks it when null, and records [updatedAt]; only when the link changes. Touches
     * no other row and no other column, so a link never spreads to the row's series or other occurrences.
     */
    @Query("UPDATE tasks SET goal_id = :goalId, updated_at = :updatedAt WHERE id = :id AND goal_id IS NOT :goalId")
    suspend fun updateGoal(id: String, goalId: String?, updatedAt: Long): Int

    /** Unlinks every row from [goalId] (the goal is being deleted); the rows' other fields and `updated_at` stay. */
    @Query("UPDATE tasks SET goal_id = NULL WHERE goal_id = :goalId")
    suspend fun clearGoal(goalId: String): Int

    /** Unfinished rows with a reminder, any week or the Inbox. */
    @Query("$TASK_WITH_SERIES WHERE tasks.completed_at IS NULL AND tasks.reminder_at IS NOT NULL")
    suspend fun findReminderCandidates(): List<TaskWithSeries>

    @Query(
        """
        UPDATE tasks
        SET title = :title, title_key = :titleKey, category_id = :categoryId, notes = :notes, notes_key = :notesKey,
            week_start = :weekStart, due_date = :dueDate, reminder_at = :reminderAt, content_mode = :contentMode,
            priority = :priority, planned_time = :plannedTime, updated_at = :updatedAt
        WHERE id = :id AND (
            title IS NOT :title OR category_id IS NOT :categoryId OR notes IS NOT :notes OR week_start IS NOT :weekStart
            OR due_date IS NOT :dueDate OR reminder_at IS NOT :reminderAt OR content_mode IS NOT :contentMode
            OR priority IS NOT :priority OR planned_time IS NOT :plannedTime
        )
        """,
    )
    suspend fun updateDetails(
        id: String,
        title: String,
        titleKey: String,
        categoryId: String,
        notes: String?,
        notesKey: String?,
        weekStart: String?,
        dueDate: String?,
        reminderAt: String?,
        contentMode: String,
        priority: String,
        plannedTime: String?,
        updatedAt: Long,
    ): Int

    /** Records a change to the row's checklist items alone; always counts as a change. */
    @Query("UPDATE tasks SET updated_at = :updatedAt WHERE id = :id")
    suspend fun touch(id: String, updatedAt: Long): Int

    /** Writes the row's details and moves it to ([seriesId], [occurrenceDate]); always counts as a change. */
    @Query(
        """
        UPDATE tasks
        SET title = :title, title_key = :titleKey, category_id = :categoryId, notes = :notes, notes_key = :notesKey,
            week_start = :weekStart, due_date = :dueDate, reminder_at = :reminderAt, content_mode = :contentMode,
            priority = :priority, planned_time = :plannedTime, series_id = :seriesId, occurrence_date = :occurrenceDate,
            updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun updateDetailsInSeries(
        id: String,
        title: String,
        titleKey: String,
        categoryId: String,
        notes: String?,
        notesKey: String?,
        weekStart: String,
        dueDate: String?,
        reminderAt: String?,
        contentMode: String,
        priority: String,
        plannedTime: String?,
        seriesId: String,
        occurrenceDate: String,
        updatedAt: Long,
    ): Int

    /** Assigns [weekStart], or the Inbox when null; the same week writes nothing. */
    @Query("UPDATE tasks SET week_start = :weekStart, updated_at = :updatedAt WHERE id = :id AND week_start IS NOT :weekStart")
    suspend fun updateWeek(id: String, weekStart: String?, updatedAt: Long): Int

    /**
     * A move that also resolves the deadline: week, due date (the planned day), its planned time and reminder in one
     * statement; always a change. Clearing the day passes a null [plannedTime] too.
     */
    @Query(
        """
        UPDATE tasks SET week_start = :weekStart, due_date = :dueDate, planned_time = :plannedTime,
            reminder_at = :reminderAt, updated_at = :updatedAt
        WHERE id = :id
        """,
    )
    suspend fun updateWeekAndDeadline(
        id: String,
        weekStart: String?,
        dueDate: String?,
        plannedTime: String?,
        reminderAt: String?,
        updatedAt: Long,
    ): Int

    @Query(
        "UPDATE tasks SET completed_at = :completedAt, updated_at = :completedAt WHERE id = :id AND completed_at IS NULL",
    )
    suspend fun markCompleted(id: String, completedAt: Long): Int

    @Query(
        """
        UPDATE tasks SET completed_at = NULL, updated_at = :updatedAt, reopened_at = :updatedAt
        WHERE id = :id AND completed_at IS NOT NULL
        """,
    )
    suspend fun markIncomplete(id: String, updatedAt: Long): Int

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteById(id: String): Int

    /**
     * The goal links of exactly the rows [deleteUnfinishedInSeries] deletes (same WHERE, plus `goal_id IS NOT NULL`);
     * read immediately before that delete, in the same transaction, for the same-date carry-over (D-114).
     */
    @Query(
        """
        SELECT occurrence_date AS occurrenceDate, goal_id AS goalId FROM tasks
        WHERE series_id = :seriesId AND completed_at IS NULL AND id != :keepRowId AND goal_id IS NOT NULL
        """,
    )
    suspend fun findUnfinishedGoalLinksInSeries(seriesId: String, keepRowId: String): List<OccurrenceGoalLink>

    /** The goal links of exactly the rows [deleteUnfinishedFrom] deletes; read immediately before it (D-114). */
    @Query(
        """
        SELECT occurrence_date AS occurrenceDate, goal_id AS goalId FROM tasks
        WHERE series_id = :seriesId AND occurrence_date >= :date AND completed_at IS NULL AND id != :keepRowId
            AND goal_id IS NOT NULL
        """,
    )
    suspend fun findUnfinishedGoalLinksFrom(seriesId: String, date: String, keepRowId: String): List<OccurrenceGoalLink>

    /** The goal links of exactly the rows [deleteUnfinishedAfter] deletes; read immediately before it (D-114). */
    @Query(
        """
        SELECT occurrence_date AS occurrenceDate, goal_id AS goalId FROM tasks
        WHERE series_id = :seriesId AND occurrence_date > :occurrenceDate AND completed_at IS NULL AND goal_id IS NOT NULL
        """,
    )
    suspend fun findUnfinishedGoalLinksAfter(seriesId: String, occurrenceDate: String): List<OccurrenceGoalLink>

    /** Deletes every unfinished occurrence of [seriesId] except [keepRowId]; completed ones stay. */
    @Query("DELETE FROM tasks WHERE series_id = :seriesId AND completed_at IS NULL AND id != :keepRowId")
    suspend fun deleteUnfinishedInSeries(seriesId: String, keepRowId: String): Int

    /** Deletes the unfinished occurrences of [seriesId] dated on or after [date] except [keepRowId]; completed stay. */
    @Query(
        """
        DELETE FROM tasks
        WHERE series_id = :seriesId AND occurrence_date >= :date AND completed_at IS NULL AND id != :keepRowId
        """,
    )
    suspend fun deleteUnfinishedFrom(seriesId: String, date: String, keepRowId: String): Int

    /** Deletes the unfinished occurrences of [seriesId] after [occurrenceDate]; completed ones stay. */
    @Query(
        "DELETE FROM tasks WHERE series_id = :seriesId AND occurrence_date > :occurrenceDate AND completed_at IS NULL",
    )
    suspend fun deleteUnfinishedAfter(seriesId: String, occurrenceDate: String): Int

    /** Moves the row to [seriesId] at its current occurrence date; its fields, completion and timestamps stay. */
    @Query("UPDATE tasks SET series_id = :seriesId WHERE id = :id")
    suspend fun updateSeriesLink(id: String, seriesId: String): Int

    /** Never replaces: a duplicate id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSeries(series: TaskSeriesEntity)

    @Query("SELECT * FROM task_series WHERE id = :id")
    suspend fun findSeries(id: String): TaskSeriesEntity?

    /**
     * Whether a series with a reminder template can still generate occurrences on or after [today]: it repeats
     * indefinitely or its last date is on or after [today], and it was not ended before its anchor.
     */
    @Query(
        """
        SELECT EXISTS (
            SELECT 1 FROM task_series
            WHERE reminder_offset_days IS NOT NULL AND reminder_time IS NOT NULL
                AND (until_date IS NULL OR (until_date >= anchor_date AND until_date >= :today))
        )
        """,
    )
    suspend fun hasActiveReminderTemplate(today: String): Boolean

    /** Series with dates left to generate through [through]: their high-water mark is before it and their end. */
    @Query("SELECT * FROM task_series WHERE generated_through < MIN(:through, COALESCE(until_date, :through))")
    suspend fun findSeriesToGenerate(through: String): List<TaskSeriesEntity>

    /** [findSeriesToGenerate] restricted to series with a reminder template (both template columns are set together). */
    @Query(
        """
        SELECT * FROM task_series
        WHERE generated_through < MIN(:through, COALESCE(until_date, :through)) AND reminder_offset_days IS NOT NULL
        """,
    )
    suspend fun findReminderSeriesToGenerate(through: String): List<TaskSeriesEntity>

    @Query("UPDATE task_series SET generated_through = :generatedThrough WHERE id = :id")
    suspend fun updateGeneratedThrough(id: String, generatedThrough: String): Int

    /**
     * Moves the series' last date back to [untilDate]; never later, so a stop is never undone. A piece cut back loses its
     * "After N" count (`end_count`), so it reads as a date end from then on.
     */
    @Query(
        """
        UPDATE task_series SET until_date = :untilDate, end_count = NULL, updated_at = :updatedAt
        WHERE id = :id AND (until_date IS NULL OR until_date > :untilDate)
        """,
    )
    suspend fun updateUntil(id: String, untilDate: String, updatedAt: Long): Int

    /** The active pieces (not ended before their anchor) of the chains [chainIds], for the remaining-count rule. */
    @Query(
        """
        SELECT * FROM task_series
        WHERE chain_id IN (:chainIds) AND (until_date IS NULL OR until_date >= anchor_date)
        """,
    )
    suspend fun findActivePieces(chainIds: List<String>): List<TaskSeriesEntity>

    /**
     * The active pieces of [chainId] other than [keepSeriesId] (not ended before their anchor) that have no end or end
     * on or after [position]: the pieces a change at that chain position must end or cut back (I-1).
     */
    @Query(
        """
        SELECT * FROM task_series
        WHERE chain_id = :chainId AND id != :keepSeriesId
            AND (until_date IS NULL OR (until_date >= anchor_date AND until_date >= :position))
        """,
    )
    suspend fun findActivePiecesFrom(chainId: String, keepSeriesId: String, position: String): List<TaskSeriesEntity>

    /**
     * The chain's end: the last date of its active piece (not ended before its anchor, R-8) with the greatest start
     * date (R-7); null while that piece repeats indefinitely or when no piece is active. Equal starts go to the piece
     * created last.
     */
    @Query(
        """
        SELECT until_date FROM task_series
        WHERE chain_id = :chainId AND (until_date IS NULL OR until_date >= anchor_date)
        ORDER BY start_date DESC, created_at DESC, rowid DESC LIMIT 1
        """,
    )
    suspend fun findChainEnd(chainId: String): String?

    /**
     * The candidates for adoption: occurrences in any piece of [chainId] dated on or after [date] that are completed,
     * or unfinished but dated after their own series' last date (stray rows a reopen leaves outside a stopped or split
     * series, V-1).
     */
    @Query(
        """
        SELECT tasks.* FROM tasks JOIN task_series ON task_series.id = tasks.series_id
        WHERE task_series.chain_id = :chainId AND tasks.occurrence_date >= :date AND (
            tasks.completed_at IS NOT NULL
            OR (task_series.until_date IS NOT NULL AND tasks.occurrence_date > task_series.until_date)
        )
        """,
    )
    suspend fun findAdoptableInChainFrom(chainId: String, date: String): List<TaskEntity>
}

/**
 * A goal link of an unfinished occurrence about to be deleted by a series edit: its `occurrence_date` and `goal_id`
 * (D-114). Read only by the `find…GoalLinks…` queries, each mirroring one delete.
 */
data class OccurrenceGoalLink(val occurrenceDate: String, val goalId: String)
