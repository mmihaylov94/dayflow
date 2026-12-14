package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import app.dayflow.task.CategoryId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The production [PlannerPreferences] on the `app_preferences` and `collapsed_categories` tables (schema v12). Room
 * tables rather than a key-value store: no new dependency, the same invalidation flows, portable shared code, and the
 * category delete removes the collapse row in its own transaction ([CategoryRepository.deleteCategory]).
 */
class RoomPlannerPreferences internal constructor(
    private val database: DayflowDatabase,
    private val epoch: DataEpochCounter = DataEpochCounter(),
) : PlannerPreferences {
    private val dao = database.preferencesDao()

    override fun observeShowCompleted(): Flow<Boolean> =
        database.invalidationTracker.createFlow("app_preferences")
            .map { read { dao.findValue(PREFERENCE_SHOW_COMPLETED) } != SHOW_COMPLETED_OFF }
            .distinctUntilChanged()

    override suspend fun setShowCompleted(show: Boolean) = write {
        dao.putValue(PREFERENCE_SHOW_COMPLETED, if (show) SHOW_COMPLETED_ON else SHOW_COMPLETED_OFF)
    }

    override fun observeCollapsedCategories(): Flow<Set<CategoryId>> =
        database.invalidationTracker.createFlow("collapsed_categories")
            .map { read { dao.findCollapsed() }.mapTo(linkedSetOf(), ::CategoryId) as Set<CategoryId> }
            .distinctUntilChanged()

    override suspend fun setCategoryCollapsed(id: CategoryId, collapsed: Boolean) = write {
        if (collapsed) dao.insertCollapsed(id.value) else dao.deleteCollapsed(id.value)
        Unit
    }

    private suspend fun <R> read(block: suspend () -> R): R =
        database.useReaderConnection { connection -> connection.deferredTransaction { block() } }

    private suspend fun <R> write(block: suspend () -> R): R =
        database.useWriterConnection { connection -> connection.immediateTransaction { epoch.requireCurrent(); block() } }

    private companion object {
        const val SHOW_COMPLETED_ON = "true"
        const val SHOW_COMPLETED_OFF = "false"
    }
}
