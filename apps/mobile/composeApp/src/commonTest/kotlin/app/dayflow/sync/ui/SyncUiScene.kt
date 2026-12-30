package app.dayflow.sync.ui

import app.dayflow.account.AccountScene
import app.dayflow.account.WaitingChanges
import app.dayflow.account.ui.PageAction
import app.dayflow.sync.SyncOverview
import app.dayflow.sync.SyncStatus
import app.dayflow.testing.EnglishTaskDateFormat
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

internal val SYNCED_AT = Instant.parse("2026-12-28T14:05:00Z")
internal val TIMES = SyncTimes(EnglishTaskDateFormat, is24Hour = true, TimeZone.UTC, LocalDate(2026, 12, 28))

/** The engine says [status], with [pending] changes waiting. */
internal fun AccountScene.engine(test: TestScope, status: SyncStatus, pending: Int = 0, at: Instant? = SYNCED_AT) {
    sync.states.value = ready.copy(overview = SyncOverview(status, at, pending, conflicts = 0))
    sync.waiting = WaitingChanges(pending = pending)
    test.runCurrent()
}

/** Taps the button with [label], which has to be there and enabled. */
internal fun List<PageAction>.tap(label: String) {
    val action = single { it.label == label }
    check(action.isEnabled) { "$label is disabled" }
    action.onClick()
}

internal val List<PageAction>.labels get() = map { it.label }
