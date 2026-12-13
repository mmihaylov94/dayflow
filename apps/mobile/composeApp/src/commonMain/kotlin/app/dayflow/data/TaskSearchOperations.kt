package app.dayflow.data

import app.dayflow.task.TaskSearchQuery
import app.dayflow.task.TaskSearchResult
import kotlinx.coroutines.flow.Flow

/**
 * The offline task search (V2 section 3). [TaskRepository] is the production implementation; the test fake applies the
 * same rules (`matchesSearch`, `taskSearchOrder`).
 *
 * Every implementation honours this contract:
 * - [observeSearch] emits on collection and after every committed change to tasks, series, subtasks or categories that
 *   alters the result, and delivers storage errors through the Flow.
 * - It searches every stored task, all weeks and the Backlog, whatever week the planner shows; it reads only and never
 *   generates occurrences.
 * - The result is in the search order (`taskSearchOrder`: the Backlog first in `TaskInboxOrder`, then weeks newest
 *   first in `taskDisplayOrder`, unknown categories last) and holds at most `TASK_SEARCH_LIMIT` tasks, the first ones in
 *   that order; `truncated` says whether more matched.
 */
interface TaskSearchOperations {
    fun observeSearch(query: TaskSearchQuery): Flow<TaskSearchResult>
}
