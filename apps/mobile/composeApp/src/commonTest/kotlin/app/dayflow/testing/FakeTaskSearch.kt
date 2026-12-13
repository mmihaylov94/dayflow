package app.dayflow.testing

import app.dayflow.data.TaskSearchOperations
import app.dayflow.task.TASK_SEARCH_LIMIT
import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.TaskSearchResult
import app.dayflow.task.categoryPositions
import app.dayflow.task.matchesSearch
import app.dayflow.task.taskSearchOrder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * In-memory [TaskSearchOperations] over [tasks]: the pure [matchesSearch] predicate and [taskSearchOrder] (by
 * [tasks]' category catalog), capped at [TASK_SEARCH_LIMIT] with the truncated flag, as the repository's SQL does.
 * Re-emits after every change to the tasks or their subtasks. Tests can make collections throw and inspect queries.
 */
class FakeTaskSearch(private val tasks: FakeTaskOperations) : TaskSearchOperations {
    /** Every query passed to [observeSearch], in call order. */
    val queries = mutableListOf<TaskSearchQuery>()

    /** Thrown by collections of [observeSearch] before their first emission, while set. */
    var failObserve: Throwable? = null

    override fun observeSearch(query: TaskSearchQuery): Flow<TaskSearchResult> = flow {
        queries += query
        failObserve?.let { throw it }
        emitAll(
            tasks.observeAllWithSubtaskTitles().map { all ->
                val matches = all.filter { (task, titles) -> matchesSearch(task, titles, query) }
                    .map { it.first }
                    .sortedWith(taskSearchOrder(tasks.categories().categoryPositions()))
                TaskSearchResult(matches.take(TASK_SEARCH_LIMIT), truncated = matches.size > TASK_SEARCH_LIMIT)
            }.distinctUntilChanged(),
        )
    }
}
