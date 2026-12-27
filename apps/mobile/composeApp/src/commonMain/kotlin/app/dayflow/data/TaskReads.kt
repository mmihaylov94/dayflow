package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.task.Task

/**
 * Every table a task row, its repeat end and its category order read (`TASK_WITH_SERIES`, [TaskDao.findActivePieces]
 * and [CategoryDao.findAll]): what an observed task read re-runs on, in [TaskRepository] and [ListRepository]. A
 * category reorder or delete re-sorts and re-reads every observed list (V2 section 3).
 */
internal val TASK_READ_TABLES = arrayOf("tasks", "task_series", "task_checklist_items", "categories")

/**
 * Each category id's catalog position, read inside the caller's transaction so it matches the task rows read with it;
 * an id not in the catalog sorts last ([Int.MAX_VALUE]).
 */
internal suspend fun CategoryDao.readPositions(): (CategoryId) -> Int {
    val positions = findAll().withIndex().associate { (position, row) -> row.id to position }
    return { id -> positions[id.value] ?: Int.MAX_VALUE }
}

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
