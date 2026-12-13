package app.dayflow.data

import app.dayflow.task.CategoryId
import kotlinx.coroutines.flow.Flow

/**
 * The planner's persisted preferences (V2 section 3): the shared Show completed choice and the per-category collapse
 * state, stored by category id and shared across weeks. [RoomPlannerPreferences] is the production implementation.
 *
 * Every implementation, test fakes included, honours this contract:
 * - Each `observe` call emits on collection and after every committed change that alters its value, and delivers
 *   storage errors through the Flow.
 * - Storage failures of a write are thrown.
 * - A preference write never touches a task, series, List or checklist row.
 */
interface PlannerPreferences {
    /** Whether completed tasks show in Weekly and the Backlog; true when nothing is stored (new and upgraded installs). */
    fun observeShowCompleted(): Flow<Boolean>

    suspend fun setShowCompleted(show: Boolean)

    /** The collapsed categories' ids; every other category is expanded. */
    fun observeCollapsedCategories(): Flow<Set<CategoryId>>

    /** Collapses or expands [id] on every week; ignored for an id not in the catalog. */
    suspend fun setCategoryCollapsed(id: CategoryId, collapsed: Boolean)
}
