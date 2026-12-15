package app.dayflow.reminder

import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreGate
import app.dayflow.backup.populatedSnapshot
import app.dayflow.backup.realTime
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.RoomBackupStore
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestCategories
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The process's data-driven reminder checks ([runReminderChecks]) keep running across a restore, including one where a
 * write tagged with the old epoch was superseded: a later data change still runs a DataChanged check.
 */
@RunWith(RobolectricTestRunner::class)
class RunReminderChecksSurvivesRestoreTest {
    private val h = ReminderHarness(Instant.parse("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    @Test
    fun aDataChangeAfterARestoreStillRunsADataChangedCheck() = runTest(timeout = 30.seconds) {
        realTime {
            val reasons = Channel<ReconcileReason>(Channel.UNLIMITED)
            val runner = launch {
                runReminderChecks(
                    h.repository.observeReminderCandidates(),
                    { reason ->
                        h.reconciler.reconcile(reason)
                        reasons.send(reason)
                    },
                    debounceMillis = 20,
                    retryDelayMillis = 50,
                )
            }
            assertEquals(ReconcileReason.AppStart, reasons.receive())

            val gate = RestoreGate()
            val store = RoomBackupStore(h.database, h.epoch, gate.injector)
            val restore = async { h.reconciler.replaceData(1L, emptyMap()) { store.replaceAll(populatedSnapshot(), 1L) } }
            gate.holding.await()
            val stale = async {
                withContext(DataEpoch(0)) {
                    h.repository.createTask(
                        TaskDraft(
                            title = "Superseded",
                            categoryId = TestCategories.WORK_TASKS.id,
                            notes = null,
                            weekStart = WeekStart.containing(LocalDate.parse("2026-12-07")),
                        ),
                        LocalDate.parse("2026-12-07"),
                        TaskId.random(),
                    )
                }
            }
            gate.release.complete(Unit)
            assertEquals(ReminderSync.Done, restore.await())
            assertFailsWith<DataSupersededException> { stale.await() }

            val created = h.create("After the restore", reminder = "2026-12-09T10:00")
            while (true) {
                if (reasons.receive() == ReconcileReason.DataChanged && h.alarmFor(created.id) != null) break
            }
            runner.cancel()
        }
    }
}
