package app.dayflow.live

import app.dayflow.account.AccountInfo
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.LogoutProblem
import app.dayflow.account.LogoutStep
import app.dayflow.account.restoreFiles
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.data.hasUserData
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.migration.CancelOutcome
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.ConfirmRestoreOutcome
import app.dayflow.sync.restore.PrepareOutcome
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.KtorMigrationApi
import app.dayflow.sync.wire.SyncReply
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val FILE = BackupFileHandle("backup")

/** A backup that replaces the account from one device (V3-17), and what becomes of the work on that device and on another. */
@RunWith(RobolectricTestRunner::class)
class RestoreLiveTest : LiveTest() {
    private suspend fun LiveScene.start() {
        startWithoutAccount()
        join(a)
        join(b)
    }

    private suspend fun LiveScene.generation() = counts().string("dataGeneration").toInt()

    private suspend fun LiveDevice.delete(id: TaskId) {
        tick()
        assertIs<TaskDeleted>(tasks.deleteTask(id))
    }

    private suspend fun LiveDevice.day(date: String) =
        TaskId(checkNotNull(database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '$date'").single().single()))

    /** Confirms the restore of [file]. The document is gone right after that. */
    private suspend fun LiveDevice.beginRestore(file: ByteArray): PrepareOutcome.Ready {
        documents.files[FILE.value] = file
        val ready = assertIs<PrepareOutcome.Ready>(restores.prepare(FILE))
        documents.files.clear()
        assertEquals(ConfirmRestoreOutcome.STARTED, restores.confirm(ready.id))
        return ready
    }

    /** The restore has ended, nothing of it is left, and the user has read the result. */
    private suspend fun LiveDevice.assertRestored() {
        assertNull(journal())
        val finished = assertIs<RestoreState.Finished>(restoring.state.value, "$failures")
        assertIs<RestoreOutcome.AccountRestored>(finished.outcome)
        assertTrue(restoring.acknowledge(finished.id))
        assertEquals(emptyList(), restoreFiles(context).list().orEmpty().toList())
    }

    /** M22, M35, and the cutoff: each device keeps what it did after the restore, or offline, on top of the backup. */
    @Test
    fun twoDevicesKeepTheirWorkAroundARestore() = live("workspace", isJoined = false) {
        start()
        val edited = a.create(draft("Edited there"))
        val unwanted = a.create(draft("Unwanted later"))
        a.create(draft("Daily", items = arrayOf("Neck", "Back")).copy(repeat = RepeatSchedule(RepeatRule.DAILY)))
        a.sync()
        val backup = a.export()
        val old = a.rows()

        a.edit(edited) { copy(title = "A later title") }
        val late = a.create(draft("Late", items = arrayOf("One")))
        val later = a.create(draft("Later"))
        a.tasks.prepareOccurrences(a.today, MONDAY.plus(13, DateTimeUnit.DAY))
        converge()
        // Days that the backup does not have. Their IDs are the same after the next generation.
        val (days, theirs) = a.day("2027-01-13") to a.day("2027-01-14")

        b.network.isOnline = false
        b.edit(edited) { copy(notes = "From B") }
        b.edit(late) { copy(title = "Late, says B") }
        b.delete(later)
        val made = b.create(draft("Made by B", items = arrayOf("Two")))
        a.network.isOnline = false
        a.edit(unwanted) { copy(title = "Never sent") }
        assertEquals(RunOutcome.OFFLINE, a.run())
        a.network.isOnline = true

        val before = generation()
        lose(a, "commit", isApplied = true)
        assertEquals(1, a.beginRestore(backup).pending)
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        assertEquals("committing", a.journal()?.phase)
        assertEquals("Never sent", a.task(unwanted).title, "nothing here has changed yet")
        a.edit(edited) { copy(plannedTime = time("09:00")) }
        val after = a.create(draft("After the confirmation"))
        a.delete(unwanted)
        assertIs<TaskUpdated>(a.tasks.completeTask(days, OpenSubtaskChoice.COMPLETE_ALL))

        a.restart()
        a.clock.advanceBy(1.minutes)
        a.start()
        a.assertRestored()
        assertEquals(before + 1, generation(), "the second commit replaced nothing again")
        assertEquals("Edited there" to time("09:00"), a.task(edited).let { it.title to it.plannedTime })
        listOf(late, later, unwanted, theirs).forEach { assertNull(a.tasks.getTask(it)) }
        assertNotNull(a.task(days).completedAt)
        assertEquals(listOf("Neck", "Back"), a.titles(days))
        assertTrue(a.rows().keys.containsAll(old.keys - RowKey(SyncEntity.TASK, unwanted.value)))
        assertNoEntries(a)
        assertEquals(emptyList(), a.news())
        assertConverged(a)

        b.network.isOnline = true
        b.clock.advanceBy(10.minutes)
        b.sync(SyncTrigger.MANUAL)
        val entry = b.entries().single()
        assertEquals(Triple(ConflictKind.DELETED, "replaced", late.value), Triple(entry.kind, entry.code, entry.key.id))
        assertEquals(Triple("Edited there", "From B", time("09:00")), b.task(edited).let { Triple(it.title, it.notes, it.plannedTime) })
        converge()
        listOf(made, after, days).forEach { assertEquals(a.task(it).title, b.task(it).title) }
        assertNull(a.tasks.getTask(later))

        b.choose(ConflictAction.RESTORE)
        a.tasks.prepareOccurrences(a.today, MONDAY.plus(13, DateTimeUnit.DAY))
        b.tasks.prepareOccurrences(b.today, MONDAY.plus(13, DateTimeUnit.DAY))
        converge()
        val back = a.rows().filterValues { it.text("title") == "Late, says B" }.keys.single()
        assertEquals(listOf("One"), a.titles(TaskId(back.id)))
        assertEquals(theirs, a.day("2027-01-14"))
        assertEquals(1, a.database.rawRows("SELECT id FROM tasks WHERE occurrence_date = '2027-01-13'").size)
        assertNotNull(b.task(days).completedAt)
        assertNoEntries()
    }

    /** The process ends before each answer in turn, and the original file is gone. */
    @Test
    fun aRestartAnywhereInARestoreGoesOn() = live("workspace", isJoined = false) {
        start()
        val task = a.create(draft("As in the backup"))
        val list = a.create(draft("With a subtask", items = arrayOf("One")))
        converge()
        val backup = a.export()
        val cuts = listOf<Pair<String, (Sent) -> Boolean>>(
            "open" to { it.step == "open" },
            "chunk" to { it.step == "chunk" },
            "commit" to { it.step == "commit" },
            "snapshot" to { it.path.startsWith("/v1/sync/snapshot") && it.query("limit") != "1" },
            "push" to { it.isPush },
        )
        for ((cut, isIt) in cuts) {
            a.edit(task) { copy(title = "Before $cut") }
            a.sync()
            val before = generation()
            a.documents.files[FILE.value] = backup
            val ready = assertIs<PrepareOutcome.Ready>(a.restores.prepare(FILE), cut)
            a.documents.files.clear()
            if (cut == "push") a.network.onRequest = {
                // What is sent after the replacement was done after the confirmation.
                if (it.step == "commit") a.edit(task) { copy(notes = "During $cut") }
                null
            }
            a.dieBeforeAnswer({ a.restores.confirm(ready.id) }, isIt)
            val phase = mapOf("open" to "uploading", "chunk" to "uploading", "commit" to "committing", "snapshot" to "server-replaced")[cut]
            assertEquals(phase, a.journal()?.phase, cut)
            a.edit(task) { copy(notes = "After $cut") }
            a.start()
            a.sync(SyncTrigger.MANUAL)
            if (cut != "push") a.assertRestored()
            assertEquals(before + 1, generation(), cut)
            converge()
            listOf(a, b).forEach { device ->
                assertEquals("As in the backup" to "After $cut", device.task(task).let { it.title to it.notes }, "$cut on ${device.name}")
                assertEquals(listOf("One"), device.titles(list))
            }
            // The next backup's value again: one that was changed before a restore and after it would be asked about.
            a.edit(task) { copy(notes = null) }
            assertNoEntries()
        }
    }

    @Test
    fun theAccountDecidesAboutALateCancellation() = live("workspace", isJoined = false) {
        start()
        val task = a.create(draft("As in the backup"))
        val backup = a.export()
        for (isApplied in listOf(false, true)) {
            a.edit(task) { copy(title = "Now", notes = "$isApplied") }
            converge()
            val before = generation()
            lose(a, "commit", isApplied)
            a.beginRestore(backup)
            assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
            a.network.isOnline = false
            assertEquals(CancelOutcome.REQUESTED, a.restores.cancel())
            assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
            a.network.isOnline = true
            lose(a, "abort", isApplied = true)
            a.clock.advanceBy(10.minutes)
            assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
            a.clock.advanceBy(30.minutes)
            a.sync(SyncTrigger.MANUAL)
            assertNull(a.journal())
            assertEquals(listOf(if (isApplied) SyncNotice.Kind.RESTORE_TOO_LATE else SyncNotice.Kind.RESTORE_CANCELLED), a.news())
            assertEquals(before + if (isApplied) 1 else 0, generation())
            if (isApplied) a.assertRestored()
            converge()
            assertEquals(if (isApplied) "As in the backup" else "Now", b.task(task).title)
            if (!isApplied) {
                val upload = a.network.requests.last { it.step == "abort" }.path.removeSuffix("/abort").substringAfterLast('/')
                val again = KtorMigrationApi(a.network.engine, APP_ENDPOINT).commit(a.session().token, upload)
                assertEquals(409 to "aborted", assertIs<SyncReply.Problem>(again).let { it.status to it.code }, "it can never commit any more")
            }
        }
        assertNoEntries()
    }

    /** M5: the document to send is damaged. It is made again, and the session of the damaged one can never commit. */
    @Test
    fun aDamagedUploadIsSentAgainInAnotherSession() = live("workspace", isJoined = false) {
        start()
        val task = a.create(draft("As in the backup"))
        val backup = a.export()
        a.edit(task) { copy(title = "Now") }
        converge()
        val before = generation()
        lose(a, "chunk", isApplied = false)
        val ready = a.beginRestore(backup)
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        val first = checkNotNull(a.journal()?.uploadId)
        restoreFiles(a.context).resolve("${ready.id}/upload").writeText("damaged")
        val uploads = KtorMigrationApi(b.network.engine, APP_ENDPOINT)
        val token = a.session().token
        val refused = ArrayList<SyncReply<*>>()
        a.network.onAnswer = { if (it.step == "chunk") refused += uploads.commit(token, first) }
        a.clock.advanceBy(1.minutes)
        a.sync(SyncTrigger.MANUAL)
        a.assertRestored()
        assertEquals(409 to "aborted", assertIs<SyncReply.Problem>(refused.single()).let { it.status to it.code })
        val commit = a.network.requests.single { it.step == "commit" }
        assertFalse(first in commit.path)
        assertEquals(before + 1, generation())
        val revision = counts().string("lastRevision")
        assertIs<SyncReply.Ok<*>>(uploads.commit(token, first), "the restore ID has its result by now")
        assertEquals((before + 1).toString() to revision, counts().let { it.string("dataGeneration") to it.string("lastRevision") })
        converge()
        assertEquals("As in the backup", b.task(task).title)
    }

    /** M4: the account is replaced once more while this device downloads what it has just restored. */
    @Test
    fun anotherReplacementDuringTheDownloadStartsItAgain() = live("workspace", isJoined = false) {
        start()
        val small = join(device("S", pages = PageSizes(changes = 500, snapshot = 3)))
        val task = small.create(draft("Of the first backup", items = arrayOf("One", "Two")))
        converge(small, b)
        val first = small.export()
        b.edit(task) { copy(title = "Of the second backup") }
        converge(b, small)
        val second = b.export()
        small.edit(task) { copy(title = "Never sent") }

        var pages = 0
        small.network.onAnswer = { sent ->
            if (sent.path.startsWith("/v1/sync/snapshot") && sent.query("limit") == "3" && ++pages == 2) {
                b.beginRestore(second)
                b.sync(SyncTrigger.MANUAL)
                b.assertRestored()
            }
        }
        small.beginRestore(first)
        small.create(draft("After the confirmation"))
        small.sync(SyncTrigger.MANUAL)
        small.assertRestored()
        assertTrue(pages > 3)
        converge(small, b)
        listOf(small, b).forEach {
            assertEquals("Of the second backup", it.task(task).title)
            assertEquals(1, it.rows().values.count { row -> row.text("title") == "After the confirmation" })
            assertNoEntries(it)
        }
    }

    /** m8: the commit has no answer. With a connection the restore ends first; without one the user decides. */
    @Test
    fun aLogoutEndsTheRestoreFirst() = live("workspace", isJoined = false) {
        startWithoutAccount()
        a.enter(persona)
        join(b)
        val task = a.create(draft("As in the backup"))
        val backup = a.export()
        for (isOnline in listOf(true, false)) {
            a.edit(task) { copy(title = "Now", notes = null) }
            converge()
            lose(a, "commit", isApplied = true)
            a.beginRestore(backup)
            assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
            a.edit(task) { copy(notes = "After") }
            a.network.isOnline = isOnline
            a.ui { logOut() }
            a.await("the restore is named") { uiState.logout?.step == LogoutStep.UNFINISHED }
            a.ui { continueLogout() }
            a.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
            val asked = a.ui { checkNotNull(uiState.logout) }
            if (isOnline) assertTrue(asked.waiting.isEmpty) else {
                assertEquals(LogoutProblem.RESTORE_UNCLEAR, asked.problem)
                assertNotNull(asked.waiting.restoreId)
            }
            a.confirmLogout()
            assertFalse(a.database.hasUserData())
            assertNull(a.journal())
            assertFalse(restoreFiles(a.context).exists())

            a.network.isOnline = true
            b.clock.advanceBy(10.minutes)
            b.sync(SyncTrigger.MANUAL)
            assertEquals("As in the backup" to if (isOnline) "After" else null, b.task(task).let { it.title to it.notes })
            a.enter(persona)
            assertConverged(a, b)
        }
        assertNoEntries()
    }

    /** The account is being deleted while the restore waits for an answer. Taken back, it goes on. */
    @Test
    fun aDeletedAccountHoldsTheRestoreUntilItComesBack() = live("workspace", isJoined = false) {
        startWithoutAccount()
        a.enter(persona)
        val task = a.create(draft("As in the backup"))
        val backup = a.export()
        a.edit(task) { copy(title = "Now") }
        a.sync()
        lose(a, "commit", isApplied = true)
        a.beginRestore(backup)
        assertEquals(RunOutcome.OFFLINE, a.run(SyncTrigger.MANUAL))
        backend.post("/deletion/schedule", "email" to persona.email)
        a.clock.advanceBy(1.minutes)
        assertEquals(RunOutcome.BLOCKED, a.run(SyncTrigger.MANUAL))
        a.await("deleted") { uiState.status is AccountStatus.Deleted }
        assertEquals("committing", a.journal()?.phase)
        a.edit(task) { copy(notes = "While it is deleted") }
        assertEquals("Now", a.task(task).title)

        a.continueWithGoogle(persona)
        a.ui {
            assertEquals(AccountPage.DELETION, uiState.form?.page)
            cancelDeletion()
        }
        a.await("taken back") { uiState.form?.info == AccountInfo.DELETION_CANCELLED }
        a.continueWithGoogle(persona)
        a.await("signed in") { uiState.status is AccountStatus.SignedIn }
        a.sync(SyncTrigger.MANUAL)
        a.assertRestored()
        join(b)
        converge()
        assertEquals("As in the backup" to "While it is deleted", b.task(task).let { it.title to it.notes })
        assertNoEntries()
    }
}
