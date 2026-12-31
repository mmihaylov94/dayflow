package app.dayflow.sync.restore

import app.dayflow.account.WRITES_LIMIT
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.DraftFlush
import app.dayflow.backup.EditorDraftSection
import app.dayflow.backup.OpenEditor
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreState
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.launchWrite
import app.dayflow.planner.PlannerDestination
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.migration.MigrationChoice
import app.dayflow.sync.migration.MigrationPhase
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.migration
import app.dayflow.sync.migration.task
import app.dayflow.sync.wire.SyncReply
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * F001-1: what was typed or changed on this device and is not stored is never replaced, neither by a restore into the account
 * nor by the account's data at a set-up. The planner and its editor are the app's own, on a store that a test breaks or holds.
 */
@RunWith(RobolectricTestRunner::class)
class UnsavedWorkTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** A backup with another draft than the one of this device, and one without any. */
    private val drafts: List<(BackupSnapshot) -> BackupSnapshot> = listOf(
        { it.copy(editorDraft = it.editorDraft.copy(draft = it.editorDraft.draft?.copy(title = "Older"))) },
        { it.copy(editorDraft = EditorDraftSection(null, emptyList(), emptyList())) },
    )

    private fun MigrationScene.commits() = uploads.calls.count { it == "commit" }

    /** The account has the backup, and this device is as it was, with the planner open and [title] in its editor. */
    private suspend fun MigrationScene.assertWaiting(planner: OpenPlanner, title: String) {
        assertEquals("server-replaced", phase())
        assertEquals(title, planner.title())
        assertEquals(RestoreState.Idle, process.restores.state.value, "nothing is in front of the planner")
        assertNotEquals(PlannerDestination.Backup, process.onMain { planner.model.uiState.destination })
        assertEquals("Mine", value("tasks", "a-planned", "title"))
        assertEquals(0, process.epoch.value.value)
        assertEquals(AccountRestoreState(AccountRestorePhase.DEVICE, isUnsaved = true), awaitMatching(process.restore.state) { it.isUnsaved })
        assertEquals(1, commits())
        assertEquals(emptyList(), notices())
    }

    /** The restore is over with one commit, its result was read, and the editor has [title] again. */
    private suspend fun MigrationScene.assertKept(planner: OpenPlanner, title: String, commits: Int = 1) {
        assertEquals(null, phase())
        assertEquals(commits, commits(), "the account was asked to take the backup once")
        assertEquals(2, uploads.documents.size, "the first sync and one restore")
        assertEquals("Mine from the backup", value("tasks", "a-planned", "title"))
        assertEquals(title, storedTitle())
        assertEquals(listOf(SyncNotice.Kind.RESTORE_KEPT), notices())
        assertEquals(AccountRestoreState(), awaitMatching(process.restore.state) { !it.isActive })
        val result = assertIs<RestoreState.Finished>(process.restores.state.value)
        process.onMain { planner.model.onRestoreFinished(result.id) }
        planner.await("the editor") { it.editor?.fields?.title == title && it.destination == PlannerDestination.Week }
    }

    /** A backup that differs from this device in a task and, by [change], in more. */
    private suspend fun MigrationScene.differingBackup(change: (BackupSnapshot) -> BackupSnapshot = drafts.first()) {
        process.edit("UPDATE tasks SET title = 'Mine from the backup' WHERE id = 'a-planned'")
        backup(change)
        process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
        assertEquals(RunOutcome.COMPLETED, process.run())
        uploads.calls.clear()
    }

    @Test
    fun whatWasTypedJustBeforeIsStoredAndStays() {
        for (change in drafts) databases.restoring {
            differingBackup(change)
            val planner = openPlanner()
            startWaitingRestore()
            goOnline()
            planner.type("Typed")
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertKept(planner, "Typed")
        }
    }

    /** What the confirmation said is still true: a draft that nobody has touched since is the backup's afterwards. */
    @Test
    fun aDraftThatNobodyTouchedSinceIsReplaced() {
        for ((change, title) in drafts.zip(listOf("Older", null))) databases.restoring {
            differingBackup(change)
            val planner = openPlanner()
            planner.type("Before the confirmation")
            startWaitingRestore()
            assertEquals("Before the confirmation", storedTitle(), "it was stored before the restore began")
            replacing = { _, _, commit ->
                // As the root does while a restore runs.
                process.onMain { planner.model.showRestoreInProgress() }
                process.restores.flushDraft()
                commit()
                ReminderSync.Done
            }
            goOnline()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(null, phase())
            assertEquals(title, storedTitle())
            assertEquals(emptyList(), notices())
            planner.await("the editor is closed") { it.editor == null }
        }
    }

    @Test
    fun aDraftThatCannotBeStoredIsNotReplaced() {
        for (change in drafts) databases.restoring {
            differingBackup(change)
            val planner = openPlanner()
            startWaitingRestore()
            val before = storedTitle()
            planner.drafts.failure = IOException("refused")
            planner.type("Typed")
            goOnline()
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertWaiting(planner, "Typed")
            assertEquals(before, storedTitle())
            // As often as it is tried, the account is never asked again.
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertWaiting(planner, "Typed")

            planner.drafts.failure = null
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertKept(planner, "Typed")
        }
    }

    /** The limit ends only the wait. The write goes on, and the next try finds what became of it. */
    @Test
    fun aDraftThatTakesTooLongIsNotReplaced() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        val gate = CompletableDeferred<Unit>()
        planner.drafts.gate = gate
        planner.type("Typed")
        writesLimit = 20.milliseconds
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, "Typed")

        planner.drafts.gate = null
        gate.complete(Unit)
        planner.awaitStored("Typed")
        assertWaiting(planner, "Typed")
        writesLimit = WRITES_LIMIT
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertKept(planner, "Typed")
    }

    /** Another screen's change that does not end. It is stored in the end, and sent like every change after the confirmation. */
    @Test
    fun aWriteThatTakesTooLongIsWaitedFor() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        val gate = CompletableDeferred<Unit>()
        val write = process.screenScope().launchWrite(process.epoch.value, process.epoch.value.value) {
            gate.await()
            process.edit("UPDATE tasks SET notes = 'Late' WHERE id = 'a-planned'")
        }
        writesLimit = 20.milliseconds
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, checkNotNull(planner.title()))

        gate.complete(Unit)
        write.join()
        writesLimit = WRITES_LIMIT
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals("Late", value("tasks", "a-planned", "notes"))
        assertEquals("Mine from the backup", value("tasks", "a-planned", "title"))
        assertEquals(1, commits())
    }

    /** A newer letter cancels the write that is on its way. That is no stored draft, and the newer one is stored instead. */
    @Test
    fun typingOnDuringTheFlushStoresTheNewest() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        val gate = CompletableDeferred<Unit>()
        planner.drafts.gate = gate
        planner.type("Typed")
        goOnline()
        process.background {
            coroutineScope {
                val run = async { process.engine.run(SyncTrigger.MANUAL) }
                planner.drafts.reached.await()
                planner.drafts.reached = CompletableDeferred()
                planner.type("Typed on")
                planner.drafts.reached.await()
                gate.complete(Unit)
                assertEquals(RunOutcome.COMPLETED, run.await())
            }
        }
        assertKept(planner, "Typed on")
    }

    /** The last look is inside the transaction, so nothing fits between it and the replacement. */
    @Test
    fun whatIsTypedJustBeforeTheTransactionStopsIt() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        val replaceData = replacing
        replacing = { id, marks, commit ->
            process.onMain { planner.model.showRestoreInProgress() }
            planner.type("Typed")
            replaceData(id, marks, commit)
        }
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, "Typed")
        replacing = replaceData
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertKept(planner, "Typed")
    }

    @Test
    fun aWriteThatBeginsJustBeforeTheTransactionStopsIt() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        val replaceData = replacing
        val gate = CompletableDeferred<Unit>()
        replacing = { id, marks, commit ->
            process.screenScope().launchWrite(process.epoch.value, process.epoch.value.value) {
                gate.await()
                process.edit("UPDATE tasks SET notes = 'Late' WHERE id = 'a-planned'")
            }
            replaceData(id, marks, commit)
        }
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, checkNotNull(planner.title()))
        replacing = replaceData
        gate.complete(Unit)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals("Late", value("tasks", "a-planned", "notes"))
    }

    /** After the last look only the refusal is left, and the user reads of it, also of text that was not even on its way. */
    @Test
    fun whatIsTypedAfterTheLastLookIsReported() = databases.restoring {
        val planner = openPlanner()
        planner.await("the draft is stored") { !process.epoch.hasOpenWrites }
        process.epoch.reportingRefused { PlannerWriter(database, process.epoch).replace { planner.type("Too late") } }
        planner.await("the planner has started again") { it.editor?.fields?.title != "Too late" }
        awaitMatching(process.notices.open) { open -> open.map { it.kind } == listOf(SyncNotice.Kind.CHANGE_NOT_SAVED) }
        assertEquals(1, process.epoch.refusedWrites.value)
    }

    /** With no editor in front, the planner is where it was when the restore came in between. */
    @Test
    fun aRestoreThatReplacedNothingLeavesThePlannerWhereItWas() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        process.onMain { planner.model.requestCloseEditor(); planner.model.confirmDiscard() }
        planner.await("closed") { it.editor == null && !process.epoch.hasOpenWrites }
        startWaitingRestore()
        replacing = { _, _, _ ->
            process.onMain { planner.model.showRestoreInProgress() }
            assertEquals(PlannerDestination.Backup, process.onMain { planner.model.uiState.destination })
            throw IOException("refused")
        }
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        process.failures.clear()
        planner.await("the week") { it.destination == PlannerDestination.Week }
    }

    /** What the last start stored is all there is after it, and the restore goes on from its journal with it. */
    @Test
    fun aRestartGoesOnWithWhatWasStored() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        planner.type("Stored")
        planner.awaitStored("Stored")
        planner.drafts.failure = IOException("refused")
        planner.type("Only on the screen")
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, "Only on the screen")

        restart()
        process.restore.sweep()
        val next = openPlanner()
        assertEquals("Stored", next.title())
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertKept(next, "Stored")
    }

    @Test
    fun aLostAnswerAndAFailingDraftNeverSendTheBackupTwice() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
        startRestore()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("committing", phase())
        planner.drafts.failure = IOException("refused")
        planner.type("Typed")
        goOnline()
        uploads.calls.clear()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, "Typed")
        assertFalse("chunk" in uploads.calls || "open" in uploads.calls)
        planner.drafts.failure = null
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertKept(planner, "Typed")
    }

    /** Why the draft cannot be stored is something the user can do something about. */
    @Test
    fun aFullStorageIsNamed() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        planner.drafts.failure = IOException("disk full")
        planner.type("Typed")
        freeBytes = 1_000
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertTrue(awaitMatching(process.restore.state) { it.isUnsaved }.needsStorage)
        freeBytes = null
        planner.drafts.failure = null
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertKept(planner, "Typed")
    }

    @Test
    fun aRestoreDoesNotBeginOverADraftThatCannotBeStored() = databases.restoring {
        backup()
        val planner = openPlanner()
        planner.drafts.failure = IOException("refused")
        planner.type("Typed")
        goOffline()
        val ready = assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
        assertEquals(ConfirmRestoreOutcome.UNSAVED, process.restore.confirm(ready.id))
        assertEquals(null, phase())
        assertEquals("Typed", planner.title())
        assertEquals(emptyList(), uploads.calls.toList())
        planner.drafts.failure = null
        assertEquals(ConfirmRestoreOutcome.STARTED, process.restore.confirm(ready.id), "the same copy can still be restored")
        assertEquals("Typed", storedTitle())
    }

    /** The answers of the first try belong to it. While the next one is on its way, the card asks for nothing. */
    @Test
    fun theNextRunDoesNotSayThatSomethingIsUnsaved() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        planner.drafts.failure = IOException("refused")
        planner.type("Typed")
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertWaiting(planner, "Typed")
        planner.drafts.failure = null
        whileTheDraftIsStored(planner) { awaitMatching(process.restore.state) { it.isActive && !it.isUnsaved } }
        assertKept(planner, "Typed")
    }

    /** A run that is held at the write of the draft, for [block], and then ends. */
    private suspend fun MigrationScene.whileTheDraftIsStored(planner: OpenPlanner, block: suspend () -> Unit) {
        val gate = CompletableDeferred<Unit>()
        planner.drafts.reached = CompletableDeferred()
        planner.drafts.gate = gate
        process.background {
            coroutineScope {
                val run = async { process.engine.run(SyncTrigger.MANUAL) }
                planner.drafts.reached.await()
                block()
                planner.drafts.gate = null
                gate.complete(Unit)
                assertEquals(RunOutcome.COMPLETED, run.await())
            }
        }
    }

    /** An editor of the test's own, next to the planner's. */
    private class OtherEditor(private val unstored: () -> Boolean, private val answer: () -> DraftFlush = { DraftFlush.NOTHING }) : OpenEditor {
        override val hasUnstoredText: Boolean get() = unstored()
        override suspend fun store() = answer()
    }

    /** The planner is still open during the first settling. What comes until it is closed is stored by the second. */
    @Test
    fun whatIsTypedWhileThePlannerClosesIsStoredToo() = databases.restoring {
        differingBackup()
        startWaitingRestore()
        var isStored = false
        val isRestoring = { process.restores.state.value is RestoreState.Restoring }
        process.restores.addEditor(OtherEditor({ isRestoring() && !isStored }) { if (isRestoring()) DraftFlush.STORED.also { isStored = true } else DraftFlush.NOTHING })
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(null, phase())
        assertTrue(isStored)
    }

    @Test
    fun whatCannotBeStoredWhileThePlannerClosesStopsTheReplacement() = databases.restoring {
        differingBackup()
        startWaitingRestore()
        var isTyped = true
        val isUnstored = { isTyped && process.restores.state.value is RestoreState.Restoring }
        process.restores.addEditor(OtherEditor(isUnstored) { if (isUnstored()) DraftFlush.FAILED else DraftFlush.NOTHING })
        val replaceData = replacing
        replacing = { _, _, _ -> throw AssertionError("The reminders were asked although nothing can be replaced") }
        goOnline()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("server-replaced", phase())
        assertEquals("Mine", value("tasks", "a-planned", "title"))
        assertEquals(RestoreState.Idle, process.restores.state.value)
        assertTrue(awaitMatching(process.restore.state) { it.isUnsaved }.isActive)
        isTyped = false
        replacing = replaceData
        assertEquals(RunOutcome.COMPLETED, process.run())
    }

    /** As [whatIsTypedAfterTheLastLookIsReported], in the restore itself: the last look has found nothing, and then something is typed. */
    @Test
    fun aRestoreReportsWhatIsTypedAfterItsLastLook() = databases.restoring {
        differingBackup()
        val planner = openPlanner()
        startWaitingRestore()
        var isCommitting = false
        // The planner was asked before this one, so its text comes after the look at it.
        process.restores.addEditor(
            OtherEditor({
                if (isCommitting) {
                    isCommitting = false
                    runBlocking { planner.type("Too late") }
                }
                false
            }),
        )
        val replaceData = replacing
        replacing = { id, marks, commit ->
            isCommitting = true
            replaceData(id, marks, commit)
        }
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(null, phase())
        assertFalse(isCommitting, "the last look was taken")
        assertEquals("Mine from the backup", value("tasks", "a-planned", "title"))
        planner.await("the editor is closed") { it.editor == null }
        awaitMatching(process.notices.open) { open -> SyncNotice.Kind.CHANGE_NOT_SAVED in open.map { it.kind } }
        assertEquals(1, process.epoch.refusedWrites.value)
        assertEquals("Older", storedTitle())
    }

    // Forms without a stored draft (F1-M1)

    /** What is in a form of its own waits for the user: discarded or saved, the restore then goes on without the account. */
    @Test
    fun aFormWithChangesHoldsTheRestoreBackUntilItIsClosed() = databases.restoring {
        for (index in 0..2) for (isSaved in listOf(false, true)) {
            differingBackup()
            startWaitingRestore()
            val form = openForms()[index]
            form.open()
            form.type("Typed")
            goOnline()
            repeat(2) {
                assertEquals(RunOutcome.OFFLINE, process.run(), form.name)
                assertEquals("server-replaced", phase())
                assertEquals("Typed", form.text(), "${form.name}: nothing has closed the form")
                assertEquals("Mine", value("tasks", "a-planned", "title"))
                assertEquals(RestoreState.Idle, process.restores.state.value)
                assertTrue(awaitMatching(process.restore.state) { it.isUnsaved }.isActive)
                assertEquals(1, commits())
            }
            if (isSaved) form.save() else form.discard()
            assertEquals(RunOutcome.COMPLETED, process.run(), form.name)
            assertEquals(null, phase())
            assertEquals(1, commits())
            assertEquals("Mine from the backup", value("tasks", "a-planned", "title"))
            assertEquals(null, form.text())
            assertEquals(isSaved, "Typed" in form.stored(), "${form.name}: what was saved after the confirmation stays")
            assertFalse(SyncNotice.Kind.CHANGE_NOT_SAVED in notices())
            val result = assertIs<RestoreState.Finished>(process.restores.state.value)
            process.restores.acknowledge(result.id)
            restart()
        }
    }

    @Test
    fun aFormWithoutChangesHoldsNothingBack() = databases.restoring {
        differingBackup()
        startWaitingRestore()
        val forms = openForms()
        forms.forEach { it.open() }
        forms.last().type("Typed")
        forms.last().type("")
        goOnline()
        assertEquals(RunOutcome.COMPLETED, process.run())
        process.background { while (forms.any { it.text() != null }) delay(5.milliseconds) }
        assertEquals(0, process.epoch.refusedWrites.value, "nothing was lost")
    }

    @Test
    fun aRestoreDoesNotBeginOverAFormWithChanges() = databases.restoring {
        backup()
        goOffline()
        val ready = assertIs<PrepareOutcome.Ready>(process.restore.prepare(BackupFileHandle(BACKUP)))
        for (form in openForms()) {
            form.open()
            form.type("Typed")
            assertEquals(ConfirmRestoreOutcome.UNSAVED, process.restore.confirm(ready.id), form.name)
            assertEquals("Typed", form.text())
            form.discard()
        }
        assertEquals(null, phase())
        assertEquals(ConfirmRestoreOutcome.STARTED, process.restore.confirm(ready.id))
    }

    /** A form that is changed after the last look is gone, and the user reads of it. */
    @Test
    fun whatIsTypedInAFormAfterTheLastLookIsReported() = databases.restoring {
        val forms = openForms()
        for ((index, form) in forms.withIndex()) {
            form.open()
            process.epoch.reportingRefused { PlannerWriter(database, process.epoch).replace { form.type("Too late") } }
            process.background { while (form.text() != null) delay(5.milliseconds) }
            assertEquals(index + 1L, process.epoch.refusedWrites.value.toLong(), form.name)
        }
        awaitMatching(process.notices.open) { open -> SyncNotice.Kind.CHANGE_NOT_SAVED in open.map { it.kind } }
    }

    // The account's data in place of this device's

    private suspend fun MigrationScene.chooseAccountData() {
        process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
        val key = task("a-planned")
        fill(rows().let { it + (key to JsonObject(it.getValue(key) + ("title" to JsonPrimitive("Theirs")))) })
        process.confirm(MigrationChoice.ACCOUNT)
    }

    private suspend fun MigrationScene.assertAccountData(planner: OpenPlanner, title: String) {
        assertEquals("bound", binding().first())
        assertEquals("Theirs", value("tasks", "a-planned", "title"))
        assertEquals(title, storedTitle())
        planner.await("the editor is open again") { process.epoch.value.value == 1L && it.editor?.isRestored == true && it.editor.fields.title == title }
        assertFalse(process.migrations.state.value.isUnsaved)
        assertEquals(listOf(SyncNotice.Kind.ACCOUNT_DATA), notices())
    }

    @Test
    fun accountDataDoesNotReplaceADraftThatCannotBeStored() = databases.migration {
        chooseAccountData()
        val planner = openPlanner()
        planner.drafts.failure = IOException("refused")
        planner.type("Typed")
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("migrating", binding().first())
        assertEquals("Mine", value("tasks", "a-planned", "title"))
        assertEquals("Typed", planner.title())
        assertEquals(MigrationPhase.DOWNLOAD, awaitMatching(process.migrations.state) { it.isUnsaved }.phase)

        planner.drafts.failure = null
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertAccountData(planner, "Typed")
        assertEquals(emptyList(), uploads.calls.toList(), "nothing of this device was sent")
    }

    @Test
    fun accountDataWaitsForAWriteThatTakesTooLong() = databases.migration {
        chooseAccountData()
        val gate = CompletableDeferred<Unit>()
        val write = process.screenScope().launchWrite(process.epoch.value, process.epoch.value.value) {
            gate.await()
            process.edit("UPDATE tasks SET notes = 'Late' WHERE id = 'a-planned'")
        }
        writesLimit = 20.milliseconds
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("migrating", binding().first())
        gate.complete(Unit)
        write.join()
        writesLimit = WRITES_LIMIT
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals("Theirs" to "Late", value("tasks", "a-planned", "title") to value("tasks", "a-planned", "notes"))
        assertConverged()
    }

    @Test
    fun whatIsTypedJustBeforeTheAccountsDataComesStopsIt() = databases.migration {
        chooseAccountData()
        val planner = openPlanner()
        // The backup is looked at once more after the wait, with the account's data staged.
        onSeal = {
            if (database.migrationDao().hasStagedRows()) {
                onSeal = {}
                planner.type("Typed")
            }
        }
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("migrating", binding().first())
        assertEquals("Mine", value("tasks", "a-planned", "title"))
        assertEquals("Typed", planner.title())
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertAccountData(planner, "Typed")
    }

    @Test
    fun aFormWithChangesHoldsTheAccountsDataBack() {
        for (index in 0..2) databases.migration {
            chooseAccountData()
            val form = openForms()[index]
            form.open()
            form.type("Typed")
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run(), form.name)
            assertEquals("migrating", binding().first())
            assertEquals("Mine", value("tasks", "a-planned", "title"))
            assertEquals("Typed", form.text())
            assertTrue(awaitMatching(process.migrations.state) { it.isUnsaved }.isUnsaved)
            form.discard()
            assertEquals(RunOutcome.COMPLETED, process.run(), form.name)
            assertEquals("bound", binding().first())
            assertEquals("Theirs", value("tasks", "a-planned", "title"))
            assertEquals(listOf(SyncNotice.Kind.ACCOUNT_DATA), notices())
        }
    }

    @Test
    fun theNextRunOfTheSetUpDoesNotSayThatSomethingIsUnsaved() = databases.migration {
        chooseAccountData()
        val planner = openPlanner()
        planner.drafts.failure = IOException("refused")
        planner.type("Typed")
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        awaitMatching(process.migrations.state) { it.isUnsaved }
        planner.drafts.failure = null
        whileTheDraftIsStored(planner) { awaitMatching(process.migrations.state) { it.phase == MigrationPhase.DOWNLOAD && !it.isUnsaved } }
        assertAccountData(planner, "Typed")
    }

    /** The screens start again on the account's data, and the text of the open editor is still there. */
    @Test
    fun theOpenEditorComesBackOnTheAccountsData() = databases.migration {
        chooseAccountData()
        val planner = openPlanner()
        planner.type("Typed")
        process.migrations.skipExport()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertAccountData(planner, "Typed")
    }

    /** Both keep the screens: after an upload into an empty account nothing is replaced, and a merge is a reset to the planner. */
    @Test
    fun theOtherWaysToTheEndKeepTheEditorAlsoWhenItsDraftCannotBeStored() {
        for (choice in listOf(MigrationChoice.UPLOAD, MigrationChoice.MERGE)) databases.migration {
            val other = RowKey(SyncEntity.GOAL, "other")
            if (choice == MigrationChoice.MERGE) fill(mapOf(other to rows().getValue(RowKey(SyncEntity.GOAL, "a-run"))))
            process.confirm(choice)
            val planner = openPlanner()
            planner.drafts.failure = IOException("refused")
            planner.type("Typed")
            val editor = process.onMain { planner.model.uiState.editor?.newTaskId }
            process.migrations.skipExport()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals("bound", binding().first())
            assertEquals(if (choice == MigrationChoice.MERGE) 1 else 0, process.epoch.value.value)
            assertEquals("Typed", planner.title())
            assertEquals(editor, process.onMain { planner.model.uiState.editor?.newTaskId }, "the same editor, never opened again")
            planner.drafts.failure = null
            assertTrue(process.restores.flushDraft().isStored)
            assertEquals("Typed", storedTitle())
        }
    }
}
