package app.dayflow.sync.restore

import android.content.Intent
import android.net.Uri
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.UnfinishedWork
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.DeliveredMark
import app.dayflow.backup.InMemoryPostRestoreNotice
import app.dayflow.backup.ReminderBackupPlatform
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.backup.Sha256BackupDigest
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.reminder.InMemoryRestoreJournal
import app.dayflow.reminder.ReminderAlarms
import app.dayflow.reminder.ReminderNotifications
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.reminder.ScheduledReminderStore
import app.dayflow.reminder.openTaskUri
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncSession
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.isPlannerReady
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.migration
import app.dayflow.sync.migration.task
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import app.dayflow.sync.WireValues
import app.dayflow.task.TaskId
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A restore into the account from the confirmation to the end, with every way in which it can be interrupted. */
@RunWith(RobolectricTestRunner::class)
class RestoreRunnerTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** What the account and this device had is replaced; what the user did after the confirmation comes on top. */
    @Test
    fun aBackupReplacesTheAccountAndThisDevice() = databases.restoring {
        val before = rows()
        val file = backup()
        process.edit(
            "UPDATE tasks SET title = 'Given up' WHERE id = 'a-planned'", "DELETE FROM task_checklist_items WHERE task_id = 'a-planned'",
            "INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at) SELECT 'later-goal', name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at FROM goals WHERE id = 'a-run'",
        )
        assertEquals(RunOutcome.COMPLETED, process.run())
        process.edit("UPDATE tasks SET notes = 'Given up too' WHERE id = 'a-backlog'")

        startWaitingRestore()
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())

        assertRestored()
        val after = rows()
        // A backup has the order of its rows, not their keys.
        fun content(rows: Map<RowKey, WireValues>, key: RowKey) = rows[key]?.let { it - "sort_key" }
        assertEquals(emptyMap(), (before.keys + after.keys).associateWith { content(before, it) to content(after, it) }.filterValues { (old, new) -> old != new })
        // When a row was last written here is no part of it.
        fun shown(planner: BackupSnapshot) = planner.copy(reminderDelivery = emptyList(), categories = planner.categories.map { it.copy(updatedAt = 0) })
        assertEquals(shown(file), shown(snapshot()))
        assertEquals(emptyList(), notices())
        assertEquals(emptyList(), entries())
    }

    @Test
    fun changesAfterTheConfirmationComeOnTop() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET notes = 'Before' WHERE id = 'a-planned'", "UPDATE goals SET name = 'Before' WHERE id = 'a-run'")
        startWaitingRestore()
        val title = value("goals", "a-read", "name")
        process.edit("UPDATE tasks SET title = 'After' WHERE id = 'a-planned'")
        process.edit("DELETE FROM task_checklist_items WHERE task_id = 'a-backlog'", "DELETE FROM tasks WHERE id = 'a-backlog'")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals("After", value("tasks", "a-planned", "title"))
        assertNotEquals("Before", value("tasks", "a-planned", "notes"))
        assertNull(value("tasks", "a-backlog", "id"))
        assertNotEquals("Before", value("goals", "a-run", "name"))
        assertEquals(title, value("goals", "a-read", "name"))
        assertEquals(emptyList(), entries())
    }

    /** M34: a value that was typed over one that the restore gave up is asked about, because it was never meant for the backup's. */
    @Test
    fun aChangeOfAGivenUpValueIsAsked() = databases.restoring {
        backup()
        val title = value("tasks", "a-planned", "title")
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        startWaitingRestore()
        process.edit("UPDATE tasks SET title = 'After' WHERE id = 'a-planned'")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        val entry = entries().single()
        assertEquals(Triple(ConflictKind.FIELD, task("a-planned"), "title"), Triple(entry.kind, entry.key, entry.unit))
        assertEquals(listOf(JsonPrimitive("After"), JsonPrimitive(title)), listOf(entry.local, entry.server))
        assertEquals(title, value("tasks", "a-planned", "title"))
    }

    /** A21: with no connection the planner opens and takes changes, whatever the restore has reached. */
    @Test
    fun aRestartWithoutAConnectionLeavesThePlannerUsableInEveryPhase() {
        for (phase in RestorePhase.entries) databases.restoring {
            backup()
            process.edit("UPDATE tasks SET notes = 'Before' WHERE id = 'a-planned'")
            stopAt(phase)
            restart()
            process.restore.sweep()
            uploads.before = { SyncReply.NoAnswer }
            server.onSnapshot = { SyncReply.NoAnswer }
            assertEquals(RunOutcome.OFFLINE, process.run(), "$phase")
            assertEquals(phase.id, phase())
            assertTrue(process.coordinator.isPlannerReady())
            process.await("open") { gate == PlannerGate.OPEN }
            assertEquals(RestoreState.Idle, process.restores.state.value)
            process.edit("UPDATE tasks SET title = 'After' WHERE id = 'a-planned'")
            assertEquals("After", value("tasks", "a-planned", "title"))
            assertTrue(process.restore.state.value.isActive)

            goOnline()
            server.onSnapshot = { null }
            assertEquals(RunOutcome.COMPLETED, process.run(), "$phase")
            assertRestored()
            assertEquals("After", value("tasks", "a-planned", "title"))
        }
    }

    private suspend fun MigrationScene.stopAt(phase: RestorePhase) {
        when (phase) {
            RestorePhase.UPLOADING -> uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
            RestorePhase.COMMITTING -> uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            RestorePhase.SERVER_REPLACED -> uploads.after = {
                if (it == "commit") server.onSnapshot = { SyncReply.NoAnswer }
                null
            }
        }
        startRestore()
        process.run()
        assertEquals(phase.id, phase())
        server.onSnapshot = { null }
    }

    /** The server can have applied a commit whose answer was lost. Then it answers again, and nothing is applied twice. */
    @Test
    fun aLostAnswerToTheCommitIsAskedForAgain() {
        for (hasArrived in listOf(false, true)) databases.restoring {
            backup()
            if (hasArrived) uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            else uploads.before = { if (it == "commit") SyncReply.NoAnswer else null }
            startRestore()
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertEquals("committing", phase())
            goOnline()
            restart()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertRestored()
            assertEquals(2, uploads.documents.size, "the first sync and one restore")
        }
    }

    /** M6: a proxy's page decides nothing, and Dayflow's own answer does. */
    @Test
    fun onlyDayflowsOwnAnswerEndsARestore() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        uploads.before = { if (it == "commit") SyncReply.Problem(404, null) else null }
        startRestore()
        process.run()
        assertEquals("committing", phase())
        assertEquals(emptyList(), notices())
        assertTrue(process.restore.state.value.isActive)

        uploads.expireAll()
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertNull(phase())
        assertEquals(listOf(SyncNotice.Kind.RESTORE_CANCELLED), notices())
        assertConverged()
        assertEquals("Before", value("tasks", "a-planned", "title"), "nothing was given up")
        assertEquals(RestoreState.Idle, process.restores.state.value)
        assertEquals(emptyList(), copies.list().orEmpty().toList())
    }

    /** The device's reminders as the app has them. */
    private fun MigrationScene.reminders(): BackupPlatform {
        val context = databases.context
        val tasks = TaskRepository(database, clock, epoch = process.epoch)
        val notifications = ReminderNotifications(
            context, android.R.drawable.ic_dialog_info, "Reminders", "Reminders",
            openTaskIntent = { Intent(Intent.ACTION_VIEW, Uri.parse(openTaskUri(it))) },
            signInTitle = "Sign in to get reminders",
            openAppIntent = { Intent(Intent.ACTION_MAIN) },
        )
        val reconciler = ReminderReconciler(
            tasks, { null }, ScheduledReminderStore(context), ReminderAlarms(context), notifications, clock, { TimeZone.UTC },
            pending = RoomBackupStore(database, epoch = process.epoch), journal = InMemoryRestoreJournal(), notice = InMemoryPostRestoreNotice(),
        )
        return ReminderBackupPlatform(reconciler, BackupAppVersion("test", 1))
    }

    /**
     * The backup is from before today, so the check after the replacement has days to generate. That is work on the new data,
     * and nothing of it may be refused as if it had begun before.
     */
    @Test
    fun theReminderWorkAfterTheReplacementIsNotRefused() {
        for (isLoggingOut in listOf(false, true)) databases.restoring {
            backup { file -> file.copy(reminderDelivery = marks) }
            val reminders = reminders()
            replacing = reminders::replaceData
            if (isLoggingOut) {
                uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
                startRestore()
                assertEquals(RunOutcome.OFFLINE, process.run())
                goOnline()
                assertTrue(process.restore.endForLogout())
            } else {
                startRestore()
                assertEquals(RunOutcome.COMPLETED, process.run())
            }
            val outcome = assertIs<RestoreOutcome.AccountRestored>(assertIs<RestoreState.Finished>(process.restores.state.value).outcome)
            assertEquals(ReminderSync.Done, outcome.reminderSync)
            // Whoever counts the refused writes has had the time to.
            assertEquals(0, process.epoch.refusedWrites.value)
            assertEquals(if (isLoggingOut) listOf(SyncNotice.Kind.RESTORE_TOO_LATE) else emptyList(), notices())
            val next = database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '2027-01-04'").single().single()
            assertEquals("2027-01-04T18:00", ScheduledReminderStore(databases.context).scheduled()[TaskId(checkNotNull(next))].toString())
            assertEquals(marks, reminders.deliveredMarks(), "the backup's marks came with it")
        }
    }

    /** What the backup says was shown is passed on with it, so no reminder is shown twice. */
    @Test
    fun theDeliveryMarksOfTheBackupArePassedOn() = databases.restoring {
        val delivered = listOf(DeliveredMark("a-planned", "2026-12-09T14:00"), DeliveredMark("a-backlog", "2026-12-10T08:15"))
        backup { file -> file.copy(reminderDelivery = delivered) }
        var passed = emptyList<DeliveredMark>()
        replacing = { _, marks, commit ->
            passed = marks
            commit()
            ReminderSync.Done
        }
        startRestore()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals(delivered.toSet(), passed.toSet())
    }

    @Test
    fun aRefusedBackupChangesNothing() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        uploads.before = { if (it == "commit") SyncReply.Problem(422, "invalid_values") else null }
        startRestore()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(listOf(SyncNotice.Kind.RESTORE_REFUSED), notices())
        assertConverged()
        assertEquals("Before", value("tasks", "a-planned", "title"))
    }

    /** What an earlier restore came to is over. What the user still has to know is not. */
    @Test
    fun aNewRestoreEndsTheResultsOfTheLastOne() = databases.restoring {
        val kinds = SyncNotice.Kind.entries
        val left = kinds - setOf(
            SyncNotice.Kind.RESTORE_CANCELLED, SyncNotice.Kind.RESTORE_TOO_LATE, SyncNotice.Kind.RESTORE_REFUSED,
            SyncNotice.Kind.RESTORE_DAMAGED,
        )
        noteAll()
        backup()
        val ready = assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
        assertEquals(kinds, notices(), "nothing is replaced before the confirmation")
        assertEquals(ConfirmRestoreOutcome.STARTED, process.restore.confirm(ready.id))
        assertEquals(left, notices())
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals(left, notices())
    }

    @Test
    fun beforeTheCommitTheUserCancelsHere() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        startWaitingRestore()
        assertEquals(CancelOutcome.CANCELLED, process.restore.cancel())
        assertNull(phase())
        assertEquals(emptyList(), copies.list().orEmpty().toList())
        assertEquals(CancelOutcome.NOTHING, process.restore.cancel())
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertEquals("Before", value("tasks", "a-planned", "title"))
        assertEquals(1, uploads.documents.size)
    }

    @Test
    fun afterTheCommitTheAccountDecidesAboutACancel() {
        for (hasArrived in listOf(false, true)) databases.restoring {
            backup()
            process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
            if (hasArrived) uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            else uploads.before = { if (it == "commit") SyncReply.NoAnswer else null }
            startRestore()
            process.run()
            goOffline()
            assertEquals(CancelOutcome.REQUESTED, process.restore.cancel())
            process.run()
            assertEquals("committing", phase())
            assertEquals(AccountRestorePhase.CANCELLING, process.restore.state.first { it.phase == AccountRestorePhase.CANCELLING }.phase)

            uploads.calls.clear()
            goOnline()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertFalse("commit" in uploads.calls)
            assertNull(phase())
            assertConverged()
            assertEquals(listOf(if (hasArrived) SyncNotice.Kind.RESTORE_TOO_LATE else SyncNotice.Kind.RESTORE_CANCELLED), notices())
            assertEquals(hasArrived, value("tasks", "a-planned", "title") != "Before")
        }
    }

    /** M5: what is sent is what was confirmed, or nothing. */
    @Test
    fun aDamagedCopyIsNeverUploaded() = databases.restoring {
        backup()
        startWaitingRestore()
        copy("payload").appendText(" ")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertNull(phase())
        assertEquals(listOf(SyncNotice.Kind.RESTORE_DAMAGED), notices())
        assertEquals(1, uploads.documents.size)
        assertEquals(emptyList(), copies.list().orEmpty().toList())
        assertConverged()
    }

    @Test
    fun aDamagedUploadIsMadeAgainFromTheCopy() = databases.restoring {
        backup()
        uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
        startRestore()
        process.run()
        copy("upload").writeText("{}")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals(2, uploads.calls.count { it == "open" }, "the old session was for another document")
    }

    /** After a commit was sent nothing may be concluded from the damage: the account is only asked, never sent to again. */
    @Test
    fun aDamagedCopyDuringTheCommitIsSettledByTheAccount() {
        for (hasArrived in listOf(false, true)) databases.restoring {
            backup()
            process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
            if (hasArrived) uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            else uploads.before = { if (it == "commit") SyncReply.NoAnswer else null }
            startRestore()
            process.run()
            assertEquals("committing", phase())
            copy("payload").appendText(" ")
            uploads.calls.clear()
            goOnline()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertFalse("commit" in uploads.calls)
            assertNull(phase())
            assertConverged()
            assertEquals(listOf(if (hasArrived) SyncNotice.Kind.RESTORE_PARTIAL else SyncNotice.Kind.RESTORE_DAMAGED), notices())
            assertEquals(hasArrived, value("tasks", "a-planned", "title") != "Before")
        }
    }

    /** M4: pages from before the confirmation must not count as the restored account. */
    @Test
    fun anOldDownloadIsNotTakenForTheRestoredAccount() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        assertEquals(RunOutcome.COMPLETED, process.run())
        startWaitingRestore()
        val session = SyncSession("token", ACCOUNT, credentials.installationId())
        withContext(DataEpoch(process.epoch.value.value)) { process.bootstrapper.stage(session) }
        assertTrue(database.rawRows("SELECT 1 FROM sync_stage_rows").isNotEmpty())
        // Nothing but the restore may replace the rows now: it would send what the user gave up.
        for (reason in listOf(BootstrapReason.RESET, BootstrapReason.REPAIR)) {
            assertFailsWith<IllegalStateException> {
                withContext(DataEpoch(process.epoch.value.value)) { process.bootstrapper.commit(session, reason, moreWaiting = false) }
            }
        }
        // Half a download is one that the next would go on with.
        listOf("sync_stage_rows", "sync_stage_meta").forEach { database.exec("DELETE FROM $it") }
        var pages = 0
        server.onSnapshot = { if (++pages > 1) SyncReply.NoAnswer else null }
        withContext(DataEpoch(process.epoch.value.value)) { process.bootstrapper.stage(session) }
        assertEquals(2, pages)
        server.onSnapshot = { null }
        server.snapshots.clear()
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertNotEquals("Before", value("tasks", "a-planned", "title"))
        assertNull(server.snapshots.first().after, "from the first page")
    }

    /** M4: another device replaces the account while this one downloads it. */
    @Test
    fun aResetDuringTheDownloadStartsItAgain() = databases.restoring {
        backup()
        startWaitingRestore()
        process.edit("UPDATE tasks SET title = 'After' WHERE id = 'a-planned'")
        var isReplaced = false
        server.onSnapshot = {
            if (it.after != null && !isReplaced) {
                isReplaced = true
                account.generation++
            }
            null
        }
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertTrue(isReplaced)
        assertRestored()
        assertEquals("After", value("tasks", "a-planned", "title"))
    }

    /** A21: a session of another account neither goes on with the restore nor ends it. */
    @Test
    fun anotherAccountDoesNotTouchARestore() {
        for (phase in RestorePhase.entries) databases.restoring {
            backup()
            stopAt(phase)
            val own = credentials.credential
            credentials.credential = StoredCredential.Active(StoredSession("other", "other-account", "other@example.invalid"))
            restart()
            goOnline()
            uploads.calls.clear()
            assertEquals(RunOutcome.BLOCKED, process.run(), "$phase")
            assertEquals(phase.id, phase())
            assertEquals(emptyList(), uploads.calls.toList())
            assertEquals(PrepareOutcome.Unfinished(UnfinishedWork.RESTORE), process.restore.prepare(BackupFileHandle(BACKUP)))

            credentials.credential = own
            restart()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertRestored()
        }
    }

    /** The same for an upload answer that names another account, as for pull and push. A cancellation gets one, too. */
    @Test
    fun aCommitAnsweredForAnotherAccountIsNotTaken() {
        for (isCancelled in listOf(false, true)) databases.restoring {
            backup()
            process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
            if (isCancelled) {
                stopAt(RestorePhase.COMMITTING)
                goOffline()
                assertEquals(CancelOutcome.REQUESTED, process.restore.cancel())
                process.run()
                restart()
                goOnline()
                clock.advanceBy(2.hours)
            }
            val before = snapshot()
            uploads.answersFor = OTHER_ACCOUNT
            if (!isCancelled) startRestore()
            assertBlockedByAnotherAccount()
            assertEquals(before, snapshot())
            assertEquals("committing", phase())
            assertEquals(emptyList(), notices())
            assertEquals(RestoreState.Idle, process.restores.state.value)
            assertTrue(copies.list().orEmpty().isNotEmpty(), "the private copy is kept")
        }
    }

    /** m13: the result of the last restore is still on the screen. Nothing is lost by waiting, and the next run goes on. */
    @Test
    fun aRestoreWaitsForTheLastResultToBeRead() = databases.restoring {
        backup()
        startRestore()
        assertEquals(RunOutcome.COMPLETED, process.run())
        val first = assertIs<RestoreState.Finished>(process.restores.state.value)
        startRestore()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("server-replaced", phase())
        assertEquals(first, process.restores.state.value)
        assertTrue(process.restores.acknowledge(first.id))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
    }

    /** The local part failed: the planner is as it was, and the same restore ID is used again. */
    @Test
    fun aFailureOnThisDeviceIsRepeated() = databases.restoring {
        backup()
        process.edit("UPDATE tasks SET title = 'Before' WHERE id = 'a-planned'")
        val ids = ArrayList<Long>()
        replacing = { id, _, commit ->
            ids += id
            freeBytes = 1_000
            commit()
            throw IOException("Reminders")
        }
        startRestore()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        val finished = assertIs<RestoreState.Finished>(process.restores.state.value)
        assertEquals(ReminderSync.Pending, assertIs<RestoreOutcome.AccountRestored>(finished.outcome).reminderSync, "the data is there")
        process.restores.acknowledge(finished.id)

        freeBytes = null
        process.edit("UPDATE tasks SET title = 'Again' WHERE id = 'a-planned'")
        replacing = { id, _, _ ->
            ids += id
            freeBytes = 1_000
            throw IOException("Full")
        }
        startRestore()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals(1, process.failures.size)
        process.failures.clear()
        assertEquals("server-replaced", phase())
        assertEquals("Again", value("tasks", "a-planned", "title"))
        assertEquals(RestoreState.Idle, process.restores.state.value)
        assertEquals(AccountRestoreState(AccountRestorePhase.DEVICE, needsStorage = true), process.restore.state.first { it.needsStorage })

        replacing = { id, _, commit ->
            ids += id
            commit()
            ReminderSync.Done
        }
        freeBytes = null
        restart()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals(ids[1], ids[2])
        assertNotEquals(ids[0], ids[1])
    }

    /** What the user changed on this device after the confirmation is newer than the backup's part. */
    @Test
    fun partsOfThisDeviceThatChangedSinceStay() = databases.restoring {
        backup()
        process.edit("UPDATE editor_draft SET title = 'Before'", "DELETE FROM collapsed_categories", "UPDATE app_preferences SET value = 'true' WHERE `key` = 'show_completed'")
        startWaitingRestore()
        process.edit("UPDATE editor_draft SET title = 'After', updated_at = 5000")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals("After", database.rawRows("SELECT title FROM editor_draft").single().single())
        assertEquals(listOf(listOf<String?>("fitness")), database.rawRows("SELECT category_id FROM collapsed_categories"))
        assertEquals("false", database.rawRows("SELECT value FROM app_preferences WHERE `key` = 'show_completed'").single().single())
        val notice = process.notices.open.first().single()
        assertEquals(SyncNotice.Kind.RESTORE_KEPT to DeviceSection.DRAFT.flag, notice.kind to notice.count)
    }

    /** Saving the same draft again, as every pause of the app does, is no change. */
    @Test
    fun aDraftThatIsSavedAgainIsReplaced() = databases.restoring {
        backup()
        process.edit("UPDATE editor_draft SET title = 'Before'")
        startWaitingRestore()
        process.edit("UPDATE editor_draft SET updated_at = 5000")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertNotEquals("Before", database.rawRows("SELECT title FROM editor_draft").single().single())
        assertEquals(emptyList(), notices())
    }

    /** A21. */
    @Test
    fun filesOfEveryFormatCanBeRestored() {
        for (name in listOf("provisional-v1-populated", "backup-v2-populated", "backup-v3-populated", "backup-v4-populated")) databases.restoring {
            documents.files[BACKUP] = checkNotNull(javaClass.classLoader?.getResourceAsStream("backup/$name.json")).use { it.readBytes() }
            startRestore()
            assertEquals(RunOutcome.COMPLETED, process.run(), name)
            assertRestored()
            assertNull(value("tasks", "a-planned", "id"))
            assertTrue(database.rawRows("SELECT 1 FROM tasks").isNotEmpty())
        }
    }

    /**
     * What version 3.0.0 confirmed is finished by this one: its copy is a file of format 3, and its document, whose goals
     * have none of the later columns, is sent as 3.0.0 wrote it.
     */
    @Test
    fun aRestoreThatVersion300LeftIsFinished() = databases.restoring {
        documents.files[BACKUP] = checkNotNull(javaClass.classLoader?.getResourceAsStream("backup/backup-v3-populated.json")).use { it.readBytes() }
        startWaitingRestore()
        val later = setOf("status", "description", "plan", "start_date", "target_date")
        val written = Json.parseToJsonElement(copy("upload").readText()).jsonObject
        val sections = written.getValue("sections").jsonObject
        val goals = sections.getValue("goal").jsonArray.map { it.jsonObject }
        assertTrue(goals.isNotEmpty() && goals.all { it.getValue("values").jsonObject.keys.containsAll(later) })
        val old = JsonArray(goals.map { JsonObject(it + ("values" to JsonObject(it.getValue("values").jsonObject - later))) })
        val document = JsonObject(written + ("sections" to JsonObject(sections + ("goal" to old))))
        val bytes = document.toString().encodeToByteArray()
        copy("upload").writeBytes(bytes)
        database.exec("UPDATE sync_replace_journal SET upload_sha256 = '${Sha256BackupDigest.sha256Hex(bytes)}', upload_size = ${bytes.size}")

        restart()
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
        assertEquals(document, uploads.documents.last(), "not made again")
        assertEquals(
            listOf(listOf<String?>("active", null, null, null, null)),
            database.rawRows("SELECT DISTINCT status, description, plan, start_date, target_date FROM goals"),
        )
    }

    /** A21: the write waited while the data was replaced, and what it was about is gone. */
    @Test
    fun aWriteThatTheRestoreRefusesIsReported() = databases.restoring {
        backup()
        startRestore()
        val before = process.epoch.value.value
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(before)) { process.edit("UPDATE tasks SET title = 'Refused' WHERE id = 'a-planned'") }
        }
        process.notices.open.first { open -> open.map { it.kind } == listOf(SyncNotice.Kind.CHANGE_NOT_SAVED) }
        assertNotEquals("Refused", value("tasks", "a-planned", "title"))
    }

    @Test
    fun preparingChangesNothingAndNeedsAFreeAccount() = databases.restoring {
        val before = rows()
        assertEquals(PrepareOutcome.Failed, process.restore.prepare(BackupFileHandle("missing")))
        documents.files[BACKUP] = "{}".encodeToByteArray()
        assertIs<BackupProblem>(assertIs<PrepareOutcome.Invalid>(process.restore.prepare(BackupFileHandle(BACKUP))).problem)
        backup()
        freeBytes = RESTORE_MARGIN_BYTES
        assertTrue(assertIs<PrepareOutcome.NoSpace>(process.restore.prepare(BackupFileHandle(BACKUP))).missingBytes in 1..documents.files.getValue(BACKUP).size * 2L)
        assertEquals(emptyList(), copies.list().orEmpty().toList())
        freeBytes = null
        isLoggingOut = true
        assertEquals(PrepareOutcome.NotAvailable, process.restore.prepare(BackupFileHandle(BACKUP)), "m10: a removal may be under way")
        isLoggingOut = false

        val first = assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
        val second = assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
        assertEquals(listOf(second.id), copies.list().orEmpty().toList())
        assertEquals(ConfirmRestoreOutcome.CHANGED, process.restore.confirm(first.id))
        server.onSnapshot = { SyncReply.NoAnswer }
        assertEquals(ConfirmRestoreOutcome.OFFLINE, process.restore.confirm(second.id))
        server.onSnapshot = { null }
        copy("payload").appendText(" ")
        assertEquals(ConfirmRestoreOutcome.CHANGED, process.restore.confirm(second.id))
        assertNull(phase())
        process.restore.discard(second.id)
        assertEquals(emptyList(), copies.list().orEmpty().toList())
        assertEquals(before, rows())
        assertEquals(emptyList(), uploads.calls.toList())
    }

    /** The set-up is what stands in the way, and the user is told so also when the session has ended. */
    @Test
    fun anUnfinishedSetUpIsNamedWithoutASession() = databases.migration {
        backup()
        process.prepare()
        credentials.credential = StoredCredential.None
        assertEquals(PrepareOutcome.Unfinished(UnfinishedWork.SETUP), process.restore.prepare(BackupFileHandle(BACKUP)))
        assertEquals(emptyList(), copies.list().orEmpty().toList())
    }

    /** Too little space stopped the last restore. It ended with its account, and the next one is another matter. */
    @Test
    fun aNewRestoreIsNotShortOfSpaceBecauseOfAnEarlierOne() = databases.restoring {
        backup()
        startWaitingRestore()
        goOnline()
        replacing = { _, _, _ -> throw IOException("full") }
        freeBytes = 1
        assertEquals(RunOutcome.OFFLINE, process.run())
        process.failures.clear()
        awaitMatching(process.restore.state) { it.needsStorage }
        freeBytes = null
        // What a logout leaves of it.
        process.journals.remove(null)
        startWaitingRestore()
        goOnline()
        server.onSnapshot = { SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertFalse(awaitMatching(process.restore.state) { it.phase == AccountRestorePhase.DEVICE }.needsStorage)
    }

    /** m10: the sweep removes what nobody needs, and never the copy of a restore in progress. */
    @Test
    fun theSweepKeepsTheCopyOfARestore() = databases.restoring {
        backup()
        assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
        restart()
        process.restore.sweep()
        assertEquals(emptyList(), copies.list().orEmpty().toList())
        startWaitingRestore()
        restart()
        process.restore.sweep()
        assertEquals(listOf(process.journals.find()?.restoreId), copies.list().orEmpty().toList<String?>())
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertRestored()
    }

    private fun MigrationScene.copy(name: String) = checkNotNull(copies.walk().singleOrNull { it.isFile && it.name == name }) { "No single $name" }
}
