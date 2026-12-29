package app.dayflow

import app.dayflow.data.DayflowStorage
import app.dayflow.sync.SyncConnection
import app.dayflow.sync.conflict.ConflictResolver

/** The everyday app does not synchronize before the activation gate V3-19 (D-166). */
@Suppress("UNUSED_PARAMETER")
internal fun createSync(application: DayflowApplication, storage: () -> DayflowStorage): SyncConnection? = null

/** Without synchronization there are no conflicts. */
@Suppress("UNUSED_PARAMETER")
internal fun createConflicts(application: DayflowApplication, storage: () -> DayflowStorage): ConflictResolver? = null
