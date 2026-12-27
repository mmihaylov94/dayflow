package app.dayflow.data

import app.dayflow.account.AccountBinding
import app.dayflow.account.AccountBindingStore
import app.dayflow.account.BindingState

/** [AccountBindingStore] on `sync_state`. It never changes the binding itself. */
internal class RoomAccountBinding(database: DayflowDatabase, epoch: DataEpochCounter = DataEpochCounter()) : AccountBindingStore {
    private val dao = database.syncDao()
    private val writer = PlannerWriter(database, epoch)

    override suspend fun read(): AccountBinding =
        dao.findBinding()?.let { AccountBinding(BindingState.of(it.bindingState), it.accountId, it.email, it.installationId) }
            ?: AccountBinding(BindingState.NONE, accountId = null, email = null, installationId = null)

    override suspend fun recordInstallation(installationId: String) {
        writer.write { dao.recordInstallation(installationId) }
    }
}
