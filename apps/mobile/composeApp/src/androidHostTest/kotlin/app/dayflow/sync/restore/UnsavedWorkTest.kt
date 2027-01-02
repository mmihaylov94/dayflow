package app.dayflow.sync.restore

import app.dayflow.account.Account
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.LogoutStep
import app.dayflow.account.PlannerWipe
import app.dayflow.account.SignInOutcome
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WRITES_LIMIT
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupSnapshot
import app.dayflow.backup.DraftFlush
import app.dayflow.backup.EditorDraftSection
import app.dayflow.backup.OpenEditor
import app.dayflow.backup.ReminderSync
import app.dayflow.backup.RestoreState
import app.dayflow.backup.UnsavedWork
import app.dayflow.data.PlannerWriter
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.exec
import app.dayflow.data.keepsDataSince
import app.dayflow.data.launchWrite
import app.dayflow.data.rawRows
import app.dayflow.planner.PlannerDestination
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.migration.EMAIL
import app.dayflow.sync.migration.MigrationMode
import app.dayflow.sync.migration.MigrationStep
import app.dayflow.sync.migration.MigrationScene
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.migration.migration
import app.dayflow.sync.migration.task
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import app.dayflow.testing.FakeAuthApi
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

    // A closed gate takes the planner down

    /** Each editor in turn: what can be a draft is stored, and for the others the planner has to stay. */
    @Test
    fun aClosedGateKeepsWhatWasTyped() = databases.restoring {
        val unsaved = UnsavedWork(process.epoch, process.restores) { writesLimit }
        assertEquals(DraftFlush.NOTHING, unsaved.settleForGate(), "nothing is open")
        val planner = openPlanner()
        planner.type("Typed")
        assertTrue(unsaved.settleForGate().isStored)
        assertEquals("Typed", storedTitle())

        planner.drafts.failure = IOException("refused")
        planner.type("Typed on")
        assertEquals(DraftFlush.FAILED, unsaved.settleForGate())
        assertEquals("Typed on", planner.title())
        planner.drafts.failure = null
        assertTrue(unsaved.settleForGate().isStored)
        assertEquals("Typed on", storedTitle())

        for (form in openForms()) {
            form.open()
            assertTrue(unsaved.settleForGate().isStored, form.name)
            form.type("Typed")
            assertEquals(DraftFlush.FAILED, unsaved.settleForGate(), form.name)
            assertEquals("Typed", form.text())
            form.discard()
            assertTrue(unsaved.settleForGate().isStored, form.name)
        }
    }

    @Test
    fun aClosedGateWaitsForAWriteOnlyForALimitedTime() = databases.restoring {
        val unsaved = UnsavedWork(process.epoch, process.restores) { writesLimit }
        val gate = CompletableDeferred<Unit>()
        val write = process.screenScope().launchWrite(process.epoch.value, process.epoch.value.value) {
            gate.await()
            process.edit("UPDATE tasks SET notes = 'Late' WHERE id = 'a-planned'")
        }
        writesLimit = 20.milliseconds
        assertEquals(DraftFlush.TIMED_OUT, unsaved.settleForGate())
        writesLimit = WRITES_LIMIT
        gate.complete(Unit)
        assertTrue(unsaved.settleForGate().isStored)
        write.join()
        assertEquals("Late", value("tasks", "a-planned", "notes"))
    }

    /** An editor can keep for the closed gate what it does not store before a replacement. */
    @Test
    fun whatAnEditorKeepsOnlyForTheGateIsEnoughThere() = databases.restoring {
        val unsaved = UnsavedWork(process.epoch, process.restores) { writesLimit }
        process.restores.addEditor(
            object : OpenEditor {
                override val hasUnstoredText = true
                override suspend fun store() = DraftFlush.FAILED
                override suspend fun keep() = DraftFlush.STORED
            },
        )
        assertEquals(DraftFlush.STORED, unsaved.settleForGate())
        assertEquals(DraftFlush.FAILED, unsaved.settle())
    }

    // The account's data in place of this device's

    private suspend fun MigrationScene.chooseAccountData() {
        process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
        val key = task("a-planned")
        fill(rows().let { it + (key to JsonObject(it.getValue(key) + ("title" to JsonPrimitive("Theirs")))) })
        process.prepare(MigrationMode.ACCOUNT)
    }

    private suspend fun MigrationScene.assertAccountData(planner: OpenPlanner, title: String) {
        assertEquals("bound", binding().first())
        assertEquals("Theirs", value("tasks", "a-planned", "title"))
        assertEquals(title, storedTitle())
        planner.await("the editor is open again") { process.epoch.value.value == 1L && it.editor?.isRestored == true && it.editor.fields.title == title }
        assertEquals(emptyList(), notices())
    }

    @Test
    fun accountDataDoesNotReplaceADraftThatCannotBeStored() = databases.migration {
        chooseAccountData()
        val planner = openPlanner()
        planner.drafts.failure = IOException("refused")
        planner.type("Typed")
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("migrating", binding().first())
        assertEquals("Mine", value("tasks", "a-planned", "title"))
        assertEquals("Typed", planner.title())
        assertEquals(MigrationStep.DOWNLOAD, process.step())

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
            assertEquals(RunOutcome.OFFLINE, process.run(), form.name)
            assertEquals("migrating", binding().first())
            assertEquals("Mine", value("tasks", "a-planned", "title"))
            assertEquals("Typed", form.text())
            form.discard()
            assertEquals(RunOutcome.COMPLETED, process.run(), form.name)
            assertEquals("bound", binding().first())
            assertEquals("Theirs", value("tasks", "a-planned", "title"))
            assertEquals(emptyList(), notices())
        }
    }

    /** The screens start again on the account's data, and the text of the open editor is still there. */
    @Test
    fun theOpenEditorComesBackOnTheAccountsData() = databases.migration {
        chooseAccountData()
        val planner = openPlanner()
        planner.type("Typed")
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertAccountData(planner, "Typed")
    }

    /** Both keep the screens: after an upload into an empty account nothing is replaced, and a merge is a reset to the planner. */
    @Test
    fun theOtherWaysToTheEndKeepTheEditorAlsoWhenItsDraftCannotBeStored() {
        for (choice in listOf(MigrationMode.INITIAL, MigrationMode.MERGE)) databases.migration {
            val other = RowKey(SyncEntity.GOAL, "other")
            if (choice == MigrationMode.MERGE) fill(mapOf(other to rows().getValue(RowKey(SyncEntity.GOAL, "a-run"))))
            process.prepare(choice)
            val planner = openPlanner()
            planner.drafts.failure = IOException("refused")
            planner.type("Typed")
            val editor = process.onMain { planner.model.uiState.editor?.newTaskId }
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals("bound", binding().first())
            assertEquals(if (choice == MigrationMode.MERGE) 1 else 0, process.epoch.value.value)
            assertEquals("Typed", planner.title())
            assertEquals(editor, process.onMain { planner.model.uiState.editor?.newTaskId }, "the same editor, never opened again")
            planner.drafts.failure = null
            assertTrue(process.restores.flushDraft().isStored)
            assertEquals("Typed", storedTitle())
        }
    }

    // The first download, after the owner has emptied the planner

    /**
     * The download has begun without a connection, and the planner is open and empty. The account has what this device had. The
     * app's own first run may still be on its way, so the connection comes only with [downloadable] or [endSession].
     */
    private suspend fun MigrationScene.emptied(owner: String = ACCOUNT) {
        fill(rows())
        PlannerWipe(database, process.epoch, clock).clear()
        database.exec("INSERT INTO app_preferences (`key`, value) VALUES ('account.data_owner', '$owner')")
        credentials.credential = StoredCredential.Active(StoredSession("token", owner, EMAIL))
        auth.account = AuthResult.Ok(Account(owner, EMAIL))
        restart()
        process.wipe = removal()
        server.onSnapshot = { SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("migrating", binding().first())
        process.await("the empty planner") { gate == PlannerGate.OPEN }
    }

    /** From now on the next run, whoever starts it, downloads the account. */
    private fun MigrationScene.downloadable() {
        server.onSnapshot = { null }
    }

    private suspend fun MigrationScene.assertDownloaded() {
        assertEquals("bound", binding().first())
        assertEquals(1, process.epoch.value.value)
        assertTrue(database.rawRows("SELECT id FROM tasks").isNotEmpty())
        assertEquals(PlannerGate.OPEN, process.ui { gate })
        assertEquals(emptyList(), notices())
    }

    /** The account comes at once, and the forms stay open over it. */
    @Test
    fun formsWithChangesStayOverTheFirstDownload() = databases.migration {
        emptied()
        val forms = openForms()
        for (form in forms) {
            form.open()
            form.type("Typed")
        }
        downloadable()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertDownloaded()
        for (form in forms) {
            assertEquals("Typed", form.text(), form.name)
            form.save()
            process.background { while (form.text() != null) delay(5.milliseconds) }
            assertTrue("Typed" in form.stored(), form.name)
        }
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertEquals(0, process.epoch.refusedWrites.value)
    }

    /** The screens start again only where everything is stored; an editor that cannot store its text goes on like a form. */
    @Test
    fun theOpenEditorKeepsItsTextAtTheFirstDownload() {
        for (isStorable in listOf(true, false)) databases.migration {
            val draft = checkNotNull(RoomEditorDraftStore(database, process.epoch).load())
            emptied()
            RoomEditorDraftStore(database, process.epoch).save(draft)
            val planner = openPlanner()
            if (!isStorable) planner.drafts.failure = IOException("refused")
            planner.type("Typed")
            downloadable()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertDownloaded()
            assertEquals(!isStorable, process.epoch.value.keepsDataSince(0))
            planner.await("the editor") { it.editor?.fields?.title == "Typed" }
            planner.drafts.failure = null
            assertTrue(process.restores.flushDraft().isStored)
            assertEquals("Typed", storedTitle())
        }
    }

    /** The server ends the session, as after a sign-out from another device, while the first download still waits. */
    private suspend fun MigrationScene.endSession() {
        server.onSnapshot = { SyncReply.Problem(401, "session_revoked") }
        auth.account = AuthResult.Problem(AuthProblem.SESSION_REVOKED)
        // The app's own run may have ended it already.
        assertTrue(process.run() in listOf(RunOutcome.BLOCKED, RunOutcome.NOT_BOUND))
        process.await("the ended session") { gate == PlannerGate.SIGN_IN && uiState.status == AccountStatus.Ended(EMAIL) }
        downloadable()
    }

    /** "Log out" on the page that the ended session leads to. Nothing is removed, because the device never belonged to the account. */
    private suspend fun MigrationScene.logOut() {
        process.ui { logOut() }
        process.await("the question") { uiState.logout?.step == LogoutStep.ASKING }
        process.ui { confirmLogout() }
        process.await("signed out") { gate == PlannerGate.SIGN_IN && uiState.status == AccountStatus.NotSignedIn && !uiState.isSigningOut }
        assertEquals("none", binding().first())
        assertEquals(0, process.epoch.value.value, "the screens of before have not noticed")
    }

    /** In the same process, to [ACCOUNT], and its first download arrives. */
    private suspend fun MigrationScene.signIn() {
        enter()
        process.await("the planner") { gate == PlannerGate.OPEN && isBound }
        assertDownloaded()
    }

    private suspend fun MigrationScene.enter() {
        auth.signIn = AuthResult.Ok(SignInOutcome.Verified(FakeAuthApi.session(ACCOUNT, "next token")))
        auth.account = AuthResult.Ok(Account(ACCOUNT, EMAIL))
        process.ui {
            if (uiState.form == null) open()
            goTo(AccountPage.SIGN_IN)
            setEmail(EMAIL)
            setPassword("twelve letters")
            submit()
        }
    }

    /** Nothing of the account before is in this one: not on the device, not on the server, and nobody is told about it. [draft] is the title in the stored one. */
    private suspend fun MigrationScene.assertNothingReached(draft: String? = null) {
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertFalse(live().values.any { "Typed" in it.toString() })
        assertEquals(draft, storedTitle())
        assertEquals(0, process.epoch.refusedWrites.value)
        assertEquals(emptyList(), notices())
    }

    /** R3-1: the forms cannot be stored, so they are still in memory when the next account signs in. */
    @Test
    fun formsOfAnAccountThatHasLoggedOutNeverReachTheNextOne() = databases.migration {
        emptied(owner = OTHER_ACCOUNT)
        val before = account.rows.toMap()
        val forms = openForms()
        for (form in forms) {
            form.open()
            form.type("Typed")
        }
        endSession()
        assertFalse(unsavedForGate().isStored)
        logOut()
        assertTrue(forms.all { it.text() == "Typed" }, "they are still there")
        signIn()
        for (form in forms) {
            process.background { while (form.text() != null) delay(5.milliseconds) }
            form.save()
            assertFalse("Typed" in form.stored(), form.name)
        }
        assertNothingReached()
        assertEquals(before, account.rows.toMap())
    }

    /** The text of an open task could not be stored for its own account, and must not be for the next one. */
    @Test
    fun theOpenEditorOfAnAccountThatHasLoggedOutIsNotStoredForTheNextOne() = databases.migration {
        val draft = checkNotNull(RoomEditorDraftStore(database, process.epoch).load())
        emptied(owner = OTHER_ACCOUNT)
        RoomEditorDraftStore(database, process.epoch).save(draft)
        val planner = openPlanner()
        planner.drafts.failure = IOException("refused")
        RoomEditorDraftStore(database, process.epoch).clear()
        planner.type("Typed")
        endSession()
        assertFalse(unsavedForGate().isStored)
        logOut()
        assertEquals("Typed", planner.title())
        planner.drafts.failure = null
        signIn()
        planner.await("no editor") { it.editor == null }
        // The open planner goes on with the account's repeating tasks, so its rows are not the same as before.
        assertNothingReached()
    }

    /** Without a log-out the planner is still its owner's. */
    @Test
    fun theSameAccountFindsItsFormsAfterItsSessionEnded() = databases.migration {
        emptied()
        val forms = openForms()
        for (form in forms) {
            form.open()
            form.type("Typed")
        }
        endSession()
        assertFalse(unsavedForGate().isStored)
        signIn()
        for (form in forms) {
            assertEquals("Typed", form.text(), form.name)
            form.save()
            process.background { while (form.text() != null) delay(5.milliseconds) }
            assertTrue("Typed" in form.stored(), form.name)
        }
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    /** As [openForms], behind the app's own gate, with something typed in each. */
    private suspend fun MigrationScene.typeInGatedForms(): GatedForms = GatedForms(this).also { planner ->
        planner.start()
        for (form in planner.awaitShown()) {
            form.open()
            form.type("Typed")
        }
    }

    /** The gate has closed, and what was typed is still in memory. */
    private suspend fun MigrationScene.assertKeptInMemory(planner: GatedForms) {
        planner.awaitClosed()
        assertFalse(unsavedForGate().isStored)
        assertEquals(3, planner.models())
    }

    /** The gate closed when the session ended, and the log-out comes only then. */
    @Test
    fun aLogoutTakesTheFormsOutOfMemory() = databases.migration {
        emptied(owner = OTHER_ACCOUNT)
        val planner = typeInGatedForms()
        endSession()
        assertKeptInMemory(planner)
        logOut()
        planner.awaitNoModels()
        assertFalse(process.restores.hasUnstoredText, "before anybody signs in")
        signIn()
        for (form in planner.awaitShown()) assertEquals(null, form.text(), form.name)
        assertNothingReached()
    }

    /** Nothing is downloaded here that would start the screens again: the next account takes over the tasks of this device. */
    @Test
    fun whoeverTakesOverTasksWithoutAnOwnerFindsNoFormOfTheAccountBefore() = databases.migration {
        credentials.credential = StoredCredential.Active(StoredSession("token", OTHER_ACCOUNT, EMAIL))
        auth.account = AuthResult.Ok(Account(OTHER_ACCOUNT, EMAIL))
        process.wipe = removal()
        uploads.before = { SyncReply.NoAnswer }
        val draft = storedTitle()
        process.prepare()
        process.await("the planner") { gate == PlannerGate.OPEN }
        val planner = typeInGatedForms()
        process.cancelAs300()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        process.await("whose the tasks are") { gate == PlannerGate.QUESTION }
        assertKeptInMemory(planner)

        // "Use a different account"
        process.ui { signOut() }
        process.await("nobody's tasks") { gate == PlannerGate.SIGN_IN && joinsDeviceData }
        uploads.before = { null }
        enter()
        for (form in planner.awaitShown()) assertEquals(null, form.text(), form.name)
        process.await("the upload") { isBound }
        assertEquals(0, process.epoch.value.value, "nothing was replaced")
        // The stored draft belongs to the tasks that were taken over.
        assertNothingReached(draft)
    }

    @Test
    fun theFormsComeBackWithTheirAccount() = databases.migration {
        emptied()
        val planner = typeInGatedForms()
        endSession()
        assertKeptInMemory(planner)
        signIn()
        for (form in planner.awaitShown()) assertEquals("Typed", form.text(), form.name)
    }

    /** What a closed gate does with the planner. */
    private suspend fun MigrationScene.unsavedForGate() = UnsavedWork(process.epoch, process.restores) { writesLimit }.settleForGate()

    /** The look at the end of the transaction finds what nobody had typed a moment before. */
    @Test
    fun whatIsTypedWhileTheFirstDownloadIsWrittenStays() = databases.migration {
        emptied()
        var looks = 0
        process.restores.addEditor(
            object : OpenEditor {
                override val hasUnstoredText get() = ++looks > 1
                override suspend fun store() = DraftFlush.NOTHING
            },
        )
        downloadable()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(2, looks)
        assertDownloaded()
        assertTrue(process.epoch.value.keepsDataSince(0), "the screens go on")
    }
}
