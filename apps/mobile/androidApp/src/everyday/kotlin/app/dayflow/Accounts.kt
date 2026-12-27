package app.dayflow

import app.dayflow.account.AccountController

/** The everyday app has no accounts before the activation gate V3-19 (D-166). */
@Suppress("UNUSED_PARAMETER")
internal fun createAccounts(host: AccountsHost): AccountController? = null
