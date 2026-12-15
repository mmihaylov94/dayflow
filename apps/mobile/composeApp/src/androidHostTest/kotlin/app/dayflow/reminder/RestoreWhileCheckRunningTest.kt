package app.dayflow.reminder

import app.dayflow.backup.ReminderSync
import app.dayflow.backup.populatedSnapshot
import app.dayflow.backup.realTime
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A reminder check that is suspended inside its work (posting a due reminder, it waits in the category-name read) when
 * a restore starts: the restore waits for the reconciler's mutex, and both finish, in mutex order, within the timeout.
 */
@RunWith(RobolectricTestRunner::class)
class RestoreWhileCheckRunningTest {
    private val h = ReminderHarness(Instant.parse("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    @Test
    fun theRestoreWaitsForTheRunningCheckAndBothFinish() = runTest(timeout = 30.seconds) {
        realTime {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val reconciler = ReminderReconciler(
                h.repository,
                { id ->
                    entered.complete(Unit)
                    release.await()
                    h.categories.getCategory(id)?.name
                },
                h.store, ReminderAlarms(h.context), h.notifications, h.clock, { h.zone },
                pending = h.backupStore, journal = h.journal, notice = h.notice,
            )
            val due = h.create("Due now", reminder = "2026-12-07T08:30")
            h.clock.advanceBy(31.minutes)
            val events = Collections.synchronizedList(mutableListOf<String>())

            val check = async {
                reconciler.deliverFromAlarm(due.id, LocalDateTime.parse("2026-12-07T08:30"))
                events += "check"
            }
            entered.await()
            val restore = async {
                reconciler.replaceData(2L, emptyMap()) {
                    events += "commit"
                    h.backupStore.replaceAll(populatedSnapshot(), 2L)
                }.also { events += "restore" }
            }
            delay(200.milliseconds)
            assertFalse("commit" in events, "the restore waits for the check's mutex")
            assertFalse(check.isCompleted)

            release.complete(Unit)
            check.await()

            assertEquals(ReminderSync.Done, restore.await())
            assertEquals(listOf("check", "commit", "restore"), events.toList())
            assertEquals(1, h.posts.get(), "the check posted its reminder before the restore")
            assertNull(h.notificationOf(due.id), "the restore then cancelled the vanished task's notification")
            assertNull(h.backupStore.pendingRestoreId())
        }
    }
}
