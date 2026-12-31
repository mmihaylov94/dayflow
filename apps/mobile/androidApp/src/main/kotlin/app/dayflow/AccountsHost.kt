package app.dayflow

import android.app.Application
import app.dayflow.account.AccountBindingStore
import app.dayflow.data.DayflowStorage
import app.dayflow.sync.SyncConnection

/** Account and sync dependencies shared by both channels. */
class AccountsHost(
    val application: Application,
    val config: BuildChannelConfig,
    val storage: DayflowStorage,
    /** The channel's synchronization, which is there before its accounts. */
    val sync: SyncConnection?,
) {
    val bindings: AccountBindingStore get() = storage.accountBinding
}
