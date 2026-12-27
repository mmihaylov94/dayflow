package app.dayflow

import android.app.Application
import app.dayflow.account.AccountBindingStore

/**
 * What a channel needs to build its accounts. Each channel's source set has its own
 * `createAccounts(host: AccountsHost): AccountController?`: everyday returns null, so it holds no account client, engine
 * or Google code (D-166), and dev wires the real ones.
 */
class AccountsHost(
    val application: Application,
    val config: BuildChannelConfig,
    val bindings: AccountBindingStore,
)
