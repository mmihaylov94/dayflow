package app.dayflow.data

import app.dayflow.task.Task

/**
 * Every table a task row and its repeat end read (`TASK_WITH_SERIES` and [TaskDao.findActivePieces]): what an
 * observed task read re-runs on, in [TaskRepository] and [ListRepository].
 */
internal val TASK_READ_TABLES = arrayOf("tasks", "task_series", "task_checklist_items")

/** Chains per [TaskDao.findActivePieces] call, well under SQLite's bound-parameter limit. */
private const val CHAINS_PER_QUERY = 500

/**
 * [rows] as tasks, each occurrence with its repeat end ([TaskWithSeries.toTask]): the one place a stored row becomes
 * a [Task], for [TaskRepository] and [ListRepository] alike. Only when a row's chain ends after a count does it read
 * that chain's active pieces to count the slots left ([chainRemaining]).
 *
 * Callers run this in the transaction that read [rows] (a read transaction, or the write transaction that reads its
 * result back), so the pieces match the rows.
 */
internal suspend fun TaskDao.toTasksWithEnds(rows: List<TaskWithSeries>): List<Task> {
    val counted = rows.mapNotNullTo(linkedSetOf()) { row -> row.chainId.takeIf { row.chainEndCount != null } }
    val pieces = counted.chunked(CHAINS_PER_QUERY).flatMap { findActivePieces(it) }.groupBy { it.chainId }
    return rows.map { it.toTask(pieces) }
}

/** The stored task [id] with its repeat end ([toTasksWithEnds]), or null; run inside a transaction. */
internal suspend fun TaskDao.findTaskWithEnd(id: String): Task? =
    findWithSeriesById(id)?.let { toTasksWithEnds(listOf(it)).single() }
