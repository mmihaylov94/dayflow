package app.dayflow.reminder

import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupCodec
import app.dayflow.backup.BackupController
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.InMemoryBackupFileIo
import app.dayflow.backup.LoadOutcome
import app.dayflow.backup.ReminderBackupPlatform
import app.dayflow.backup.RestoreFaultInjector
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestorePhase
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.tableDump
import app.dayflow.backup.testMetadata
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.task.ReconcileReason
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import app.dayflow.testing.TestCategories
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import android.os.Looper
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreCoordinator
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Reminder reconciliation around a backup restore (AC-BR10, AC-BR11; dispositions M3, minor 4, 5, 11 and 15), with the
 * real reconciler, store, Robolectric alarms and notifications and temp-file databases.
 */
@RunWith(RobolectricTestRunner::class)
class ReminderRestoreTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))
    private val databases = TestDatabases()
    private val source = databases.open(databases.newName())
    private val sourceTasks = TaskRepository(source, h.clock)
    private val io = InMemoryBackupFileIo()
    private val file = BackupFileHandle("content://test/backup.json")
    private val platform = ReminderBackupPlatform(h.reconciler, BackupAppVersion("test", 1))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
        h.close()
    }

    private fun controller(faults: RestoreFaultInjector = RestoreFaultInjector.None) = BackupController(
        RoomBackupStore(h.database, h.epoch, faults), io, Sha256BackupDigest, platform,
        RestoreCoordinator(h.epoch.value, h.clock), h.clock, Dispatchers.Unconfined,
    )

    private suspend fun createInSource(title: String, reminder: String?, due: String? = null, repeat: RepeatRule? = null): Task =
        assertIs<TaskCreated>(
            sourceTasks.createTask(
                TaskDraft(
                    title = title,
                    categoryId = TestCategories.WORK_TASKS.id,
                    notes = null,
                    weekStart = WeekStart.containing(LocalDate.parse(due ?: "2026-12-07")),
                    dueDate = due?.let(LocalDate::parse),
                    repeat = repeat?.let(::RepeatSchedule),
                    reminderAt = reminder?.let(LocalDateTime::parse),
                ),
                h.clock.today(),
                TaskId.random(),
            ),
        ).task

    /** The source database's snapshot with [delivered] marks, written as the backup file. */
    private suspend fun writeBackup(delivered: List<DeliveredMark> = emptyList(), edit: (BackupSnapshot) -> BackupSnapshot = { it }) {
        val snapshot = edit(RoomBackupStore(source).readSnapshot().copy(reminderDelivery = delivered))
        io.files[file.value] = BackupCodec.encode(snapshot, testMetadata, Sha256BackupDigest)
    }

    private suspend fun restore(
        faults: RestoreFaultInjector = RestoreFaultInjector.None,
        access: NotificationAccess = NotificationAccess.Allowed,
    ): RestoreOutcome {
        val controller = controller(faults)
        val loaded = assertIs<LoadOutcome.Loaded>(controller.load(file))
        return controller.restore(loaded, { access })
    }

    private fun alarmState() = h.reminderAlarms().map { h.intentOf(it).data to it.triggerAtTime }.toSet() to
        h.dailyAlarm()?.triggerAtTime

    @Test
    fun restoreCancelsOldAlarmsAndSchedulesOnlyFutureOnes() = runBlocking<Unit> {
        val deviceTask = h.create("Device task", reminder = "2026-12-08T10:00")
        h.create("Device daily", reminder = "2026-12-07T20:00", due = "2026-12-07", repeat = RepeatRule.DAILY)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(h.alarmFor(deviceTask.id))
        assertNotNull(h.dailyAlarm(), "the device's template sets the daily wake")

        val future = createInSource("Future", reminder = "2026-12-08T09:30")
        val passed = createInSource("Passed", reminder = "2026-12-07T07:30")
        writeBackup()

        assertIs<RestoreOutcome.Restored>(restore())

        assertNull(h.alarmFor(deviceTask.id), "the old task's alarm is cancelled")
        assertNotNull(h.alarmFor(future.id))
        assertEquals(1, h.reminderAlarms().size, "only the restored future reminder is scheduled")
        assertEquals(setOf(future.id), h.store.scheduled().keys)
        assertEquals(0, h.posts.get(), "a restored passed reminder is not posted")
        assertNull(h.notificationOf(passed.id))
        assertNull(h.dailyAlarm(), "no restored template, so no daily wake")

        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(1, h.reminderAlarms().size)
        assertEquals(0, h.posts.get())
    }

    @Test
    fun aRestoredTemplateSetsTheDailyWake() = runBlocking<Unit> {
        createInSource("Daily", reminder = "2026-12-07T20:00", due = "2026-12-07", repeat = RepeatRule.DAILY)
        writeBackup()
        assertIs<RestoreOutcome.Restored>(restore())
        assertNotNull(h.dailyAlarm())
    }

    @Test
    fun backupDeliveredMarksAreHonouredAndAnUnchangedPendingAlarmDeliversOnce() = runBlocking<Unit> {
        val early = h.create("Early", reminder = "2026-12-07T08:30")
        val later = h.create("Later", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.advanceBy(31.minutes)
        h.fire(assertNotNull(h.alarmFor(early.id)))
        assertEquals(1, h.posts.get())

        // A same-device backup, then this device's delivered record is lost: the backup's mark must stop a repeat.
        assertIs<ExportOutcome.Exported>(controller().export(file))
        h.store.replaceDelivered(emptyMap())

        assertIs<RestoreOutcome.Restored>(restore())

        assertEquals(LocalDateTime.parse("2026-12-07T08:30"), h.store.delivered()[early.id])
        h.reconciler.deliverFromAlarm(early.id, LocalDateTime.parse("2026-12-07T08:30"))
        assertEquals(1, h.posts.get(), "the delivered mark from the backup is honoured")

        assertEquals(1, h.reminderAlarms().size, "the unchanged pending alarm is kept once")
        h.clock.advanceBy(29.minutes)
        h.fire(assertNotNull(h.alarmFor(later.id)))
        assertEquals(2, h.posts.get())
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.reconciler.deliverFromAlarm(later.id, LocalDateTime.parse("2026-12-07T09:00"))
        assertEquals(2, h.posts.get(), "delivered once")
    }

    @Test
    fun aFailedReplacementLeavesTheDataRecordsAndAlarmsUnchanged() = runBlocking<Unit> {
        val deviceTask = h.create("Device task", reminder = "2026-12-08T10:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.store.markDelivered(deviceTask.id, LocalDateTime.parse("2026-12-06T09:00"))
        createInSource("Future", reminder = "2026-12-08T09:30")
        writeBackup(listOf(DeliveredMark("x", "2026-12-07T07:00")))
        val dump = h.database.tableDump()
        val scheduled = h.store.scheduled()
        val delivered = h.store.delivered()
        val alarms = alarmState()

        val outcome = restore(faults = { phase, inserted ->
            if (phase == RestorePhase.INSERTING && inserted > 0) error("disk full")
        })

        assertEquals(RestoreOutcome.Failed, outcome)
        assertEquals(dump, h.database.tableDump())
        assertEquals(scheduled, h.store.scheduled())
        assertEquals(delivered, h.store.delivered())
        assertEquals(alarms, alarmState())
    }

    @Test
    fun aCancellationInsideTheCommitRollsBackAndTouchesNoReminderState() = runBlocking<Unit> {
        val deviceTask = h.create("Device task", reminder = "2026-12-08T10:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        createInSource("Future", reminder = "2026-12-08T09:30")
        val snapshot = RoomBackupStore(source).readSnapshot()
        val dump = h.database.tableDump()
        val scheduled = h.store.scheduled()
        val alarms = alarmState()

        val store = RoomBackupStore(h.database) { phase, inserted ->
            if (phase == RestorePhase.INSERTING && inserted > 0) throw CancellationException("cancelled mid-insert")
        }
        assertFailsWith<CancellationException> {
            withTimeout(10.seconds) {
                platform.replaceData(1L, listOf(DeliveredMark("y", "2026-12-07T07:00"))) { store.replaceAll(snapshot, 1L) }
            }
        }

        assertEquals(dump, h.database.tableDump())
        assertEquals(scheduled, h.store.scheduled())
        assertEquals(emptyMap(), h.store.delivered())
        assertEquals(alarms, alarmState())
        assertNotNull(h.alarmFor(deviceTask.id))
        assertNull(h.backupStore.pendingRestoreId(), "the marker rolled back with the data")
        assertNull(h.journal.read(1L), "the journal of a rolled-back restore is cleared")
    }

    @Test
    fun aReminderTheAppCannotReadIsRejectedBeforeAnyWrite() = runBlocking<Unit> {
        val deviceTask = h.create("Device task", reminder = "2026-12-08T10:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        createInSource("Future", reminder = "2026-12-08T09:30")
        writeBackup { snapshot -> snapshot.copy(tasks = snapshot.tasks.map { it.copy(reminderAt = "2026-12-08T25:99") }) }
        val dump = h.database.tableDump()
        val scheduled = h.store.scheduled()
        val delivered = h.store.delivered()
        val alarms = alarmState()

        val problem = assertIs<LoadOutcome.Invalid>(controller().load(file)).problem

        assertEquals("tasks", assertIs<BackupProblem.InvalidContent>(problem).section)
        assertEquals(dump, h.database.tableDump())
        assertEquals(scheduled, h.store.scheduled())
        assertEquals(delivered, h.store.delivered())
        assertEquals(alarms, alarmState())
        assertNotNull(h.alarmFor(deviceTask.id))
    }

    /**
     * Disposition minor 15: a reminder check that throws after the commit does not undo or fail the restore. The
     * validator now rejects every value the reads throw on, so this commits an unvalidated row directly through
     * [ReminderBackupPlatform.replaceData] (the store does not validate) to make the check throw.
     */
    @Test
    fun aReminderCheckThatThrowsAfterTheCommitDoesNotFailTheReplacement() = runBlocking<Unit> {
        createInSource("Future", reminder = "2026-12-08T09:30")
        val snapshot = RoomBackupStore(source).readSnapshot()
        val unreadable = snapshot.copy(tasks = snapshot.tasks.map { it.copy(reminderAt = "2026-12-08T25:99") })

        val sync = withTimeout(10.seconds) {
            platform.replaceData(1L, emptyList()) { RoomBackupStore(h.database).replaceAll(unreadable, 1L) }
        }

        assertEquals(ReminderSync.Pending, sync, "the data is committed; the reminder work is retried later")
        assertEquals(1L, h.backupStore.pendingRestoreId(), "the marker stays for the retry")

        assertTrue(h.database.tableDump().getValue("tasks").single().contains("reminder_at=2026-12-08T25:99"))
    }

    /** Review NM-2: called from the main thread, the restore's reminder work (and so its commit) runs off it. */
    @Test
    fun replaceDataRunsTheReminderWorkOffTheMainThread() = runBlocking<Unit> {
        createInSource("Future", reminder = "2026-12-08T09:30")
        val snapshot = RoomBackupStore(source).readSnapshot()
        assertEquals(Looper.getMainLooper(), Looper.myLooper(), "the test calls from the main thread")
        var commitOnMain: Boolean? = null

        val sync = withTimeout(10.seconds) {
            platform.replaceData(1L, emptyList()) {
                commitOnMain = Looper.myLooper() == Looper.getMainLooper()
                RoomBackupStore(h.database).replaceAll(snapshot, 1L)
            }
        }

        assertEquals(ReminderSync.Done, sync)
        assertEquals(false, commitOnMain, "the commit ran off the main thread")
    }

    @Test
    fun notificationsAreUnavailableWhenRestoredRemindersNeedThemAndTheyAreOff() = runBlocking<Unit> {
        createInSource("Future", reminder = "2026-12-08T09:30")
        writeBackup()
        assertTrue(assertIs<RestoreOutcome.Restored>(restore(access = NotificationAccess.Denied)).notificationsUnavailable)
        assertFalse(assertIs<RestoreOutcome.Restored>(restore(access = NotificationAccess.Allowed)).notificationsUnavailable)
    }

    @Test
    fun noRestoredReminderMeansNotificationsAreNotNeeded() = runBlocking<Unit> {
        createInSource("Passed", reminder = "2026-12-07T07:00")
        createInSource("No reminder", reminder = null)
        writeBackup()
        assertFalse(assertIs<RestoreOutcome.Restored>(restore(access = NotificationAccess.Denied)).notificationsUnavailable)
    }

    @Test
    fun deliveredMarksKeepTheValueMatchingTheRestoredTaskThenTheDevicesThenTheBackups() {
        val a = TaskId("a")
        val b = TaskId("b")
        val c = TaskId("c")
        val d = TaskId("d")
        val v1 = LocalDateTime.parse("2026-12-07T09:00")
        val v2 = LocalDateTime.parse("2026-12-07T10:00")
        val merged = mergeDeliveredMarks(
            device = mapOf(a to v1, b to v1, c to v1),
            backup = mapOf(a to v2, b to v2, d to v2),
            restoredReminders = mapOf(a to v2, b to v1),
        )
        assertEquals(mapOf(a to v2, b to v1, c to v1, d to v2), merged)
    }
}
