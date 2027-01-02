package app.dayflow.data

import app.dayflow.account.AccountBinding
import app.dayflow.account.AccountBindingStore
import app.dayflow.account.BindingState
import app.dayflow.task.SortKeys
import app.dayflow.task.categoryNameKey

/** [AccountBindingStore] on `sync_state`. It never changes the binding itself; `RoomBindingCoordinator` does. */
internal class RoomAccountBinding(database: DayflowDatabase, epoch: DataEpochCounter = DataEpochCounter()) : AccountBindingStore {
    private val dao = database.syncDao()
    private val preferences = database.preferencesDao()
    private val writer = PlannerWriter(database, epoch)

    override suspend fun read(): AccountBinding =
        preferences.findValue(PREFERENCE_DATA_OWNER).let { owner ->
            dao.findBinding()?.let { AccountBinding(BindingState.of(it.bindingState), it.accountId, it.email, it.installationId, owner) }
                ?: AccountBinding(BindingState.NONE, accountId = null, email = null, installationId = null, dataOwner = owner)
        }

    override suspend fun recordInstallation(installationId: String) {
        writer.write { dao.recordInstallation(installationId) }
    }
}

/**
 * Whether this device holds anything the user made (AC-MG11). Only the default categories, exactly as they were seeded and
 * all six of them, are not user data. Inside a write transaction the answer holds until its end.
 */
internal suspend fun DayflowDatabase.hasUserData(): Boolean =
    bindingDao().hasRowsBesidesCategories() || !areUntouchedDefaults(categoryDao().findAll())

/** [categories] are in their stored order. */
private fun areUntouchedDefaults(categories: List<CategoryEntity>): Boolean {
    val sortKeys = SortKeys.initial(CategorySeed.defaults.size)
    val seeded = CategorySeed.defaults.mapIndexed { position, (id, name, icon) ->
        listOf(id, name, categoryNameKey(name), icon.key, CategorySeed.defaultColor.key, sortKeys[position])
    }
    return categories.map { listOf(it.id, it.name, it.nameKey, it.icon, it.color, it.sortKey) } == seeded
}
