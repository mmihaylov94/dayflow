package app.dayflow

import android.app.Application
import app.dayflow.account.AccountBindingStore
import app.dayflow.data.DayflowStorage
import app.dayflow.sync.SyncConnection

/**
 * What a channel needs to build its accounts. Each channel's source set has its own
 * `createAccounts(host: AccountsHost): AccountController?`: everyday returns null, so it holds no account client, engine
 * or Google code (D-166), and dev wires the real ones.
 */
class AccountsHost(
    val application: Application,
    val config: BuildChannelConfig,
    val storage: DayflowStorage,
    /** The channel's synchronization, which is there before its accounts. */
    val sync: SyncConnection?,
) {
    val bindings: AccountBindingStore get() = storage.accountBinding
}
