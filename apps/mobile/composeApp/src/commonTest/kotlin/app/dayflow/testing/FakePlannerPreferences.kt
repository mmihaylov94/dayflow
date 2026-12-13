package app.dayflow.testing

import app.dayflow.data.PlannerPreferences
import app.dayflow.task.CategoryId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * In-memory [PlannerPreferences] that honours the interface contract: Show completed starts on (nothing stored), each
 * flow emits on collection and after a change that alters its value. [knownCategories] stands in for the catalog that
 * [setCategoryCollapsed] checks; null (the default) accepts every id. Tests can make writes throw and inspect calls.
 */
class FakePlannerPreferences(
    showCompleted: Boolean = true,
    collapsed: Set<CategoryId> = emptySet(),
    var knownCategories: (() -> Set<CategoryId>)? = null,
) : PlannerPreferences {
    private val show = MutableStateFlow(showCompleted)
    private val collapsedIds = MutableStateFlow(collapsed)

    /** The stored Show completed choice. */
    val showCompleted: Boolean get() = show.value

    /** The stored collapsed category ids. */
    val collapsedCategories: Set<CategoryId> get() = collapsedIds.value

    /** Every value passed to [setShowCompleted], in call order. */
    val showCompletedWrites = mutableListOf<Boolean>()

    /** Every (id, collapsed) passed to [setCategoryCollapsed], in call order. */
    val collapseWrites = mutableListOf<Pair<CategoryId, Boolean>>()

    /** Thrown, one per call, by the setters before writing; nothing is written. */
    val writeFailures = ArrayDeque<Throwable>()

    override fun observeShowCompleted(): Flow<Boolean> = show

    override suspend fun setShowCompleted(show: Boolean) {
        showCompletedWrites += show
        writeFailures.removeFirstOrNull()?.let { throw it }
        this.show.value = show
    }

    override fun observeCollapsedCategories(): Flow<Set<CategoryId>> = collapsedIds

    override suspend fun setCategoryCollapsed(id: CategoryId, collapsed: Boolean) {
        collapseWrites += id to collapsed
        writeFailures.removeFirstOrNull()?.let { throw it }
        if (collapsed) {
            if (knownCategories?.invoke()?.contains(id) == false) return
            collapsedIds.value = collapsedIds.value + id
        } else {
            collapsedIds.value = collapsedIds.value - id
        }
    }
}
