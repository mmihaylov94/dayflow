package app.dayflow.sync.migration

import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFileIo
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.ExportOutcome
import app.dayflow.backup.counts
import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.TestDatabases
import app.dayflow.data.awaitMatching
import app.dayflow.data.keepsDataSince
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.engine.problem
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val PLANNED = task("a-planned")
private val BACKLOG = task("a-backlog")

/** A migration from its confirmation to the bound device, with every interruption (AC-MG3, MG4, MG6, MG13; M2, M4 to M6). */
@RunWith(RobolectricTestRunner::class)
class MigrationRunnerTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Answers the next [call] with [reply] and lets every other one through. */
    private fun once(call: String, reply: SyncReply<Nothing>): suspend (String) -> SyncReply<Nothing>? {
        val isLeft = AtomicBoolean(true)
        return { if (it == call && isLeft.getAndSet(false)) reply else null }
    }

    private fun MigrationScene.reconnect() {
        uploads.before = { null }
        uploads.after = { null }
        server.onSnapshot = { null }
        account.intercept = { null }
        clock.advanceBy(2.hours)
    }

    private fun Map<RowKey, JsonObject>.with(key: RowKey, vararg columns: Pair<String, JsonPrimitive>) = this + (key to JsonObject(getValue(key) + columns))

    // The way through.

    @Test
    fun anEmptyAccountGetsEverythingAfterTheExport() = databases.migration {
        val before = rows()
        val look = assertIs<MigrationLook.Ready>(process.migrations.look())
        assertEquals(EMAIL, look.email)
        assertEquals(false, look.hasAccountData)
        assertEquals("none", binding().first())
        assertEquals(ConfirmOutcome.Started, process.migrations.confirm(MigrationChoice.UPLOAD))
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(emptyList(), uploads.calls.toList(), "nothing is sent before the export (AC-MG6)")
        assertEquals(MigrationState(MigrationPhase.EXPORT, MigrationChoice.UPLOAD, counts = look.counts, hasSavedCopy = true), awaitState { it.phase == MigrationPhase.EXPORT })

        val exported = process.export()
        assertContentEquals(file("backup").readBytes(), documents.files.getValue("exported"))
        assertEquals(look.counts, exported.summary.counts)
        assertEquals(marks, backupIn("exported").reminderDelivery)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(before, live(), "IDs, relations and values are the device's")
        assertEquals(before, rows())
        assertConverged()
        assertEquals(1, uploads.calls.count { it == "commit" })
        assertEquals(0L, process.epoch.value.value, "no row was replaced, so no screen starts again")
        assertEquals(listOf(SyncNotice.Kind.DONE), notices())
        assertNull(root.walk().firstOrNull { it.name == "upload.json" }, "the upload is not kept")
        assertEquals(MigrationState(hasSavedCopy = true), awaitState { it.phase == MigrationPhase.NONE })
        assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("later")))
        assertContentEquals(documents.files.getValue("exported"), documents.files.getValue("later"))
        process.migrations.sweep()
        assertTrue(file("backup").exists(), "until the user logs out")
    }

    /** A link to a task that is long gone is stored by no server, so this device gives it up too. */
    @Test
    fun aLinkToNothingIsGivenUpByBoth() {
        for (isDuringTheUpload in listOf(false, true)) databases.migration {
            val item = linkToNothing()
            assertEquals(JsonPrimitive("a-gone"), rows().getValue(item)["linked_task_id"])
            val isFirst = AtomicBoolean(true)
            suspend fun checkOff() = process.edit("UPDATE list_items SET checked_at = 5000, linked_task_id = NULL WHERE id = 'a-dangling'")
            uploads.before = { call ->
                if (isDuringTheUpload && call == "chunk" && isFirst.getAndSet(false)) checkOff()
                null
            }
            process.confirm()
            process.migrations.skipExport()
            assertEquals(RunOutcome.COMPLETED, process.run())
            if (!isDuringTheUpload) {
                assertConverged()
                checkOff()
                assertEquals(RunOutcome.COMPLETED, process.run())
            }
            assertConverged()
            assertEquals(JsonNull, rows().getValue(item)["linked_task_id"])
            assertEquals(emptyList(), entries())
        }
    }

    /** The server's operator can allow smaller chunks than this app sends, also between two runs. */
    @Test
    fun aServerThatTakesOnlySmallChunksGetsSmallOnes() {
        for (isResumed in listOf(false, true)) databases.migration {
            process.confirm()
            process.migrations.skipExport()
            if (isResumed) {
                uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
                assertEquals(RunOutcome.OFFLINE, process.run())
                uploads.before = { null }
                restart()
                clock.advanceBy(2.hours)
            }
            uploads.maxChunkBytes = 1_000
            uploads.calls.clear()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(rows(), live())
            assertConverged()
            // The number of chunks is told when a session opens, so the first one is of no use.
            assertEquals(if (isResumed) listOf("chunk", "open", "abort", "open") else listOf("open", "abort", "open"), uploads.calls.takeWhile { it != "commit" }.dropLastWhile { it == "chunk" })
        }
    }

    private suspend fun MigrationScene.awaitState(matching: (MigrationState) -> Boolean) = awaitMatching(process.migrations.state, matching)

    /** AC-MG13: the editor is never closed, and each change arrives once. */
    @Test
    fun changesDuringTheUploadAreSentAfterIt() = databases.migration {
        process.confirm()
        process.edit("UPDATE tasks SET title = 'Before the export' WHERE id = 'a-planned'")
        val isFirst = AtomicBoolean(true)
        uploads.before = { call ->
            if (call == "chunk" && isFirst.getAndSet(false)) {
                process.edit("UPDATE goals SET name = 'During' WHERE id = 'a-run'")
                process.edit("DELETE FROM tasks WHERE id = 'a-backlog'")
            }
            null
        }
        uploads.after = { call ->
            if (call == "commit") {
                process.edit("INSERT INTO goals SELECT 'a-new', 'New', kind, target_hundredths, current_hundredths, unit, created_at, updated_at FROM goals WHERE id = 'a-run'")
            }
            null
        }
        process.export()
        assertEquals(RunOutcome.COMPLETED, process.run())
        val uploaded = uploads.documents.single().getValue("sections").jsonObject.getValue("task").jsonArray.map { it.jsonObject }
        assertTrue(uploaded.none { JsonPrimitive("Before the export") in it.getValue("values").jsonObject.values }, "the file is from the moment capture began")
        assertConverged()
        assertEquals(JsonPrimitive("Before the export"), live().getValue(PLANNED)["title"])
        assertEquals(JsonPrimitive("During"), live().getValue(RowKey(SyncEntity.GOAL, "a-run"))["name"])
        assertTrue(RowKey(SyncEntity.GOAL, "a-new") in live() && BACKLOG !in live())
        assertIs<ServerRow.Gone>(account.rows[BACKLOG], "the delete was sent with the row's revision and is no question")
        assertEquals(emptyList(), entries())
    }

    // Interruptions. After each one the process ends too.

    @Test
    fun anUploadGoesOnAfterAnyInterruption() {
        val cuts = listOf("open" to false, "open" to true, "chunk" to false, "chunk" to true, "commit" to false, "commit" to true)
        for ((call, hasArrived) in cuts) databases.migration {
            process.confirm()
            val expected = rows()
            val lost = once(call, SyncReply.NoAnswer)
            if (hasArrived) uploads.after = lost else uploads.before = lost
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run(), "$call $hasArrived")
            assertEquals("migrating", binding().first())
            restart()
            reconnect()
            assertEquals(RunOutcome.COMPLETED, process.run(), "$call $hasArrived")
            assertEquals(expected, live())
            assertConverged()
            assertEquals(1, uploads.documents.size, "applied once")
        }
    }

    /** Leaves a merge at [step]; from [MigrationStep.EXPORT] to [MigrationStep.DOWNLOAD]. */
    private suspend fun MigrationScene.stopAt(step: MigrationStep) {
        fill(different())
        process.confirm(if (step == MigrationStep.CHOICE) MigrationChoice.UPLOAD else MigrationChoice.MERGE)
        when (step) {
            MigrationStep.UPLOAD -> uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
            MigrationStep.COMMIT -> uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            MigrationStep.DOWNLOAD -> server.onSnapshot = { SyncReply.NoAnswer }
            else -> Unit
        }
        if (step != MigrationStep.EXPORT) process.migrations.skipExport()
        process.run()
        assertEquals(step, process.step())
    }

    private val steps = MigrationStep.entries - MigrationStep.DONE

    /** A21: with no connection the planner opens and takes changes, whatever the migration has reached. */
    @Test
    fun aRestartWithoutAConnectionLeavesThePlannerUsableInEveryStep() {
        for (step in steps) databases.migration {
            stopAt(step)
            restart()
            process.migrations.sweep()
            reconnect()
            uploads.before = { SyncReply.NoAnswer }
            server.onSnapshot = { SyncReply.NoAnswer }
            process.run()
            assertEquals(step, process.step())
            assertTrue(process.coordinator.isPlannerReady(), "$step")
            process.await("open at $step") { gate == PlannerGate.OPEN }
            process.edit("UPDATE goals SET name = 'Offline' WHERE id = 'a-run'")
            assertEquals(listOf<String?>("Offline"), database.rawRows("SELECT name FROM goals WHERE id = 'a-run'").single())

            reconnect()
            when (step) {
                MigrationStep.EXPORT -> process.migrations.skipExport()
                MigrationStep.CHOICE -> {
                    assertIs<MigrationLook.Ready>(process.migrations.look())
                    assertEquals(ConfirmOutcome.Started, process.migrations.confirm(MigrationChoice.MERGE))
                }
                else -> Unit
            }
            assertEquals(RunOutcome.COMPLETED, process.run(), "$step")
            assertConverged()
            assertEquals(JsonPrimitive("Offline"), live().getValue(RowKey(SyncEntity.GOAL, "a-run"))["name"], "$step")
        }
    }

    /** A21: a session of another account neither goes on with the migration nor ends it, and gets nothing of it. */
    @Test
    fun anotherAccountDoesNotTouchAMigration() {
        for (step in steps) databases.migration {
            stopAt(step)
            val own = credentials.credential
            credentials.credential = StoredCredential.Active(StoredSession("other", "other-account", "other@example.invalid"))
            restart()
            reconnect()
            uploads.calls.clear()
            assertTrue(process.run() in setOf(RunOutcome.BLOCKED, RunOutcome.NOT_BOUND), "$step")
            assertEquals(step, process.step())
            assertEquals(emptyList(), uploads.calls.toList(), "$step")
            assertEquals(listOf<String?>("migrating", ACCOUNT), binding().take(2))

            credentials.credential = own
            restart()
            if (step == MigrationStep.EXPORT) process.migrations.skipExport()
            if (step == MigrationStep.CHOICE) {
                assertIs<MigrationLook.Ready>(process.migrations.look())
                assertEquals(ConfirmOutcome.Started, process.migrations.confirm(MigrationChoice.MERGE))
            }
            assertEquals(RunOutcome.COMPLETED, process.run(), "$step")
            assertConverged()
        }
    }

    /** M6: without a cancellation, a session that ended means another session with the same file. */
    @Test
    fun anExpiredSessionIsOpenedAgain() {
        for (call in listOf("chunk", "commit")) databases.migration {
            process.confirm()
            val isFirst = AtomicBoolean(true)
            uploads.before = { if (it == call && isFirst.getAndSet(false)) uploads.expireAll(); null }
            process.migrations.skipExport()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(2, uploads.calls.count { it == "open" })
            assertConverged()
        }
    }

    /** M6: a proxy's page, an unknown body and an unknown code decide nothing, whatever their status is. */
    @Test
    fun onlyDayflowsOwnCodesDecide() {
        val answers = listOf(problem(409, null), problem(404, null), problem(400, null), problem(413, null), problem(502, null), problem(409, "strange"), SyncReply.Unreadable)
        for (answer in answers) for (call in listOf("chunk", "commit")) databases.migration {
            process.confirm()
            uploads.before = once(call, answer)
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run(), "$call $answer")
            assertEquals(if (call == "commit") MigrationStep.COMMIT else MigrationStep.UPLOAD, process.step())
            assertNull(SyncBlock.of(runtime().blocked))
            assertEquals(emptyList(), notices())
            reconnect()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(1, uploads.calls.count { it == "open" }, "the same session goes on")
            assertConverged()
        }
    }

    @Test
    fun aRefusedUploadChangesNothingHere() = databases.migration {
        val before = rows()
        process.confirm()
        process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
        uploads.before = once("commit", problem(400, "invalid"))
        process.migrations.skipExport()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertReleased()
        assertEquals(listOf(SyncNotice.Kind.REFUSED), notices())
        assertEquals(before.with(PLANNED, "title" to JsonPrimitive("Mine")), rows())
        assertEquals(emptyMap(), live())
        assertIs<MigrationLook.Ready>(process.migrations.look(), "it can be tried again")
    }

    /** What an earlier set-up came to is over. What the user still has to know is not. */
    @Test
    fun aNewSetupEndsTheResultsOfTheLastOne() {
        val kinds = SyncNotice.Kind.entries
        val over = setOf(
            SyncNotice.Kind.DONE, SyncNotice.Kind.ACCOUNT_DATA, SyncNotice.Kind.CANCELLED, SyncNotice.Kind.TOO_LATE, SyncNotice.Kind.REFUSED,
            SyncNotice.Kind.DAMAGED,
        )
        databases.migration {
            noteAll()
            // One that does not begin changes nothing.
            assertEquals(ConfirmOutcome.Changed, process.migrations.confirm(MigrationChoice.UPLOAD))
            assertEquals(kinds, notices())
            process.confirm()
            assertEquals(kinds - over, notices())
            process.migrations.skipExport()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(kinds - over + SyncNotice.Kind.DONE, notices())
        }
    }

    @Test
    fun anEndedSessionStopsUntilTheNextSignIn() = databases.migration {
        process.confirm()
        uploads.before = { problem(401, "session_revoked") }
        process.migrations.skipExport()
        assertEquals(RunOutcome.BLOCKED, process.run())
        assertEquals(SyncBlock.AUTH, SyncBlock.of(runtime().blocked))
        assertEquals("migrating", binding().first())
        val calls = uploads.calls.size
        assertEquals(RunOutcome.BLOCKED, process.engine.run(SyncTrigger.PERIODIC))
        assertEquals(calls, uploads.calls.size)
    }

    // The account is not what it was.

    @Test
    fun anAccountThatIsNotEmptyAnyMoreAsksAgain() = databases.migration {
        process.confirm()
        val other = RowKey(SyncEntity.GOAL, "other")
        fill(mapOf(other to rows().getValue(RowKey(SyncEntity.GOAL, "a-run"))))
        process.migrations.skipExport()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        val state = awaitState { it.phase == MigrationPhase.CHOICE }
        assertEquals(ChoiceReason.ACCOUNT_NOT_EMPTY, state.reason)
        assertEquals("abort", uploads.calls.last(), "the session of the refused upload is ended")
        assertEquals(setOf(other), live().keys, "nothing was added")
        process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")

        restart()
        assertEquals(true, assertIs<MigrationLook.Ready>(process.migrations.look()).hasAccountData)
        assertEquals(ConfirmOutcome.Started, process.migrations.confirm(MigrationChoice.MERGE))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertTrue(other in rows() && PLANNED in live())
        assertEquals(JsonPrimitive("Later"), live().getValue(RowKey(SyncEntity.GOAL, "a-run"))["name"])
    }

    @Test
    fun accountDataReplacesThisDevicesData() = databases.migration {
        val account = rows().filterKeys { it.entity == SyncEntity.CATEGORY || it == BACKLOG || it.entity == SyncEntity.GOAL }.with(BACKLOG, "title" to JsonPrimitive("Theirs"))
        fill(account)
        process.confirm(MigrationChoice.ACCOUNT)
        process.export()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(account, rows())
        assertConverged()
        assertEquals(emptyList(), uploads.calls.toList(), "nothing of this device is sent")
        assertTrue(!process.epoch.value.keepsDataSince(0), "every screen starts again")
        assertEquals(listOf(SyncNotice.Kind.ACCOUNT_DATA), notices())
        assertTrue(backupIn("exported").tasks.size > 3, "the backup has what was replaced")
        assertTrue(process.reconciled > 0)
        assertEquals(emptyList(), entries())
    }

    /** m2: a change that comes too late for the old data belongs to nothing any more, and the user is told. */
    @Test
    fun aWriteThatAccountDataRefusesIsReported() = databases.migration {
        fill(rows())
        process.confirm(MigrationChoice.ACCOUNT)
        val before = process.epoch.value.value
        process.migrations.skipExport()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(before)) { process.edit("UPDATE tasks SET title = 'Refused' WHERE id = 'a-planned'") }
        }
        process.notices.open.first { open -> open.map { it.kind }.toSet() == setOf(SyncNotice.Kind.ACCOUNT_DATA, SyncNotice.Kind.CHANGE_NOT_SAVED) }
        assertConverged()
    }

    @Test
    fun anAccountThatIsEmptyAfterAllDoesNotReplaceAnything() = databases.migration {
        val before = rows()
        fill(before)
        process.confirm(MigrationChoice.ACCOUNT)
        account.rows.clear()
        process.migrations.skipExport()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(ChoiceReason.ACCOUNT_EMPTY, awaitState { it.phase == MigrationPhase.CHOICE }.reason)
        assertEquals(before, rows())
        assertIs<MigrationLook.Ready>(process.migrations.look())
        assertEquals(ConfirmOutcome.Started, process.migrations.confirm(MigrationChoice.UPLOAD))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(before, live())
    }

    // Merge.

    private suspend fun MigrationScene.different(): Map<RowKey, JsonObject> = rows().with(PLANNED, "title" to JsonPrimitive("Theirs"))

    /** M2: the process ends between the server's commit and the end of the download. */
    @Test
    fun aMergeInterruptedDuringTheDownloadAsksOnce() = databases.migration {
        fill(different(), BACKLOG)
        process.confirm(MigrationChoice.MERGE)
        server.onSnapshot = { SyncReply.NoAnswer }
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals(MigrationStep.DOWNLOAD, process.step())
        assertEquals(emptyList(), entries(), "nothing is asked before the account's rows are here")
        assertTrue(BACKLOG in rows())

        restart()
        reconnect()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(1, uploads.documents.size)
        assertEquals(setOf(ConflictKind.FIELD, ConflictKind.DELETED), entries().map { it.kind }.toSet())
        assertEquals(2, entries().size)
        assertConverged()
        assertTrue(process.epoch.value.keepsDataSince(0), "the user goes on")
        assertEquals(listOf(SyncNotice.Kind.DONE), notices())
    }

    /** The server no longer has the answer of the merge. What differed is then unknown, which is said, and nothing is made up. */
    @Test
    fun aMergeWhoseAnswerIsForgottenAsksNothing() = databases.migration {
        fill(different(), BACKLOG)
        stopDuringTheDownload()
        uploads.forgetAll()
        restart()
        reconnect()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(1, uploads.documents.size, "the merge is not sent again")
        assertEquals(listOf(SyncNotice.Kind.ANSWER_LOST), notices())
        assertEquals(emptyList(), entries())
        assertEquals(JsonPrimitive("Theirs"), rows().getValue(PLANNED)["title"])
        assertTrue(BACKLOG !in rows(), "the account's version was kept")
        assertConverged()
    }

    private suspend fun MigrationScene.stopDuringTheDownload() {
        process.confirm(MigrationChoice.MERGE)
        server.onSnapshot = { SyncReply.NoAnswer }
        process.migrations.skipExport()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals(MigrationStep.DOWNLOAD, process.step())
    }

    // An upload answer that names another account, as for pull and push.

    @Test
    fun aCommitAnsweredForAnotherAccountIsNotTaken() {
        for (choice in listOf(MigrationChoice.UPLOAD, MigrationChoice.MERGE)) databases.migration {
            if (choice == MigrationChoice.MERGE) fill(different(), BACKLOG)
            val before = rows()
            uploads.answersFor = OTHER_ACCOUNT
            process.confirm(choice)
            process.migrations.skipExport()
            assertBlockedByAnotherAccount()
            assertNothingTaken(before, MigrationStep.COMMIT)
        }
    }

    @Test
    fun aMergeAskedAboutAgainIsNotTakenForAnotherAccount() = databases.migration {
        fill(different(), BACKLOG)
        val before = rows()
        stopDuringTheDownload()
        restart()
        reconnect()
        uploads.answersFor = OTHER_ACCOUNT
        assertBlockedByAnotherAccount()
        assertNothingTaken(before, MigrationStep.DOWNLOAD)
        assertEquals(emptyList(), database.rawRows("SELECT 1 FROM sync_stage_rows"))
    }

    private suspend fun MigrationScene.assertNothingTaken(before: Map<RowKey, JsonObject>, step: MigrationStep) {
        assertEquals(before, rows())
        assertEquals(listOf<String?>("migrating", ACCOUNT), binding().take(2))
        assertEquals(step, process.step())
        assertEquals(step == MigrationStep.DOWNLOAD, process.store.find()?.record?.committed)
        assertEquals(emptyList(), notices())
        assertEquals(emptyList(), entries())
        assertEquals(emptyList(), database.rawRows("SELECT id FROM sync_row_state WHERE known_revision IS NOT NULL"))
    }

    /** M4: a reset while the rows arrive starts the download again and ends as the migration would have. */
    @Test
    fun aResetDuringTheDownloadKeepsTheReason() = databases.migration {
        fill(different())
        process.confirm(MigrationChoice.MERGE)
        val isFirst = AtomicBoolean(true)
        server.onSnapshot = { if (it.after != null && isFirst.getAndSet(false)) account.generation++; null }
        process.migrations.skipExport()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(false, isFirst.get(), "the snapshot has several pages")
        assertEquals("bound", binding().first())
        assertEquals(2, database.syncStateDao().findPosition()?.dataGeneration?.toInt())
        assertConverged()
        assertEquals(listOf(ConflictKind.FIELD), entries().map { it.kind })
        assertEquals(false, runtime().reset)
    }

    // Damaged files (M5).

    @Test
    fun aDamagedUploadIsNeverSent() = databases.migration {
        val before = rows()
        process.confirm()
        file("upload").appendText(" ")
        process.migrations.skipExport()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(emptyList(), uploads.calls.toList())
        assertReleased()
        assertEquals(before, rows())
        assertEquals(listOf(SyncNotice.Kind.DAMAGED), notices())
    }

    @Test
    fun aDamagedUploadWithAnOpenCommitSendsOnlyTheAbort() {
        for (hasArrived in listOf(false, true)) databases.migration {
            val before = rows()
            process.confirm()
            val lost = once("commit", SyncReply.NoAnswer)
            if (hasArrived) uploads.after = lost else uploads.before = lost
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run())
            file("upload").writeText("damaged")
            uploads.calls.clear()
            restart()
            reconnect()
            assertEquals(if (hasArrived) RunOutcome.COMPLETED else RunOutcome.NOT_BOUND, process.run())
            assertEquals(listOf("abort"), uploads.calls.toList())
            assertEquals(before, rows())
            if (hasArrived) assertConverged() else assertReleased()
            assertEquals(listOf(if (hasArrived) SyncNotice.Kind.DONE else SyncNotice.Kind.DAMAGED), notices())
        }
    }

    /** Nothing is replaced while its only copy is damaged. */
    @Test
    fun aDamagedBackupAsksForANewExport() {
        for (choice in listOf(MigrationChoice.ACCOUNT, MigrationChoice.MERGE)) databases.migration {
            val before = rows()
            fill(different())
            process.confirm(choice)
            process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")
            server.onSnapshot = { file("backup").writeText("damaged"); null }
            process.migrations.skipExport()
            assertEquals(RunOutcome.NOT_BOUND, process.run())
            server.onSnapshot = { null }
            val state = awaitState { it.phase == MigrationPhase.EXPORT }
            assertTrue(state.isBackupRenewed && !state.isExported)
            val current = before.with(RowKey(SyncEntity.GOAL, "a-run"), "name" to JsonPrimitive("Later"))
            assertEquals(current, rows(), "$choice")

            restart()
            process.export()
            assertEquals("Later", backupIn("exported").goals.single { it.id == "a-run" }.name)
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals("Theirs", database.rawRows("SELECT title FROM tasks WHERE id = 'a-planned'").single().single())
            assertConverged()
        }
    }

    @Test
    fun aBackupDamagedBeforeItsExportIsMadeAgain() = databases.migration {
        process.confirm()
        file("backup").writeText("damaged")
        val exported = process.export()
        assertEquals(backupIn("exported").counts(), exported.summary.counts)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    @Test
    fun aFailedExportWaits() = databases.migration {
        val refusing = object : BackupFileIo by documents {
            override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) = documents.write(handle, bytes.copyOf(bytes.size - 1))
        }
        process.confirm()
        exports = refusing
        assertEquals(ExportOutcome.Failed(ExportFailure.WriteFailed), process.migrations.export(BackupFileHandle("short")))
        assertEquals(MigrationStep.EXPORT, process.step())
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(emptyList(), uploads.calls.toList())
    }

    // Cancelling.

    @Test
    fun cancellingBeforeTheCommitIsImmediate() {
        for (isUploading in listOf(false, true)) databases.migration {
            val before = rows()
            process.confirm()
            process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
            if (isUploading) {
                uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
                process.migrations.skipExport()
                assertEquals(RunOutcome.OFFLINE, process.run())
            }
            assertEquals(CancelOutcome.CANCELLED, process.migrations.cancel())
            assertReleased()
            assertEquals(before.with(PLANNED, "title" to JsonPrimitive("Mine")), rows())
            assertEquals(emptyMap(), live())
            assertEquals(CancelOutcome.NOTHING, process.migrations.cancel())
            assertEquals(RunOutcome.NOT_BOUND, process.run())
        }
    }

    /** Offline, the request outlives the process, and from then on nothing but the abort is sent. */
    @Test
    fun cancellingAnOpenCommitAsksTheServer() {
        for (hasArrived in listOf(false, true)) databases.migration {
            process.confirm()
            uploads.before = { if (hasArrived && it == "commit" || it == "open" || it == "chunk") null else SyncReply.NoAnswer }
            if (hasArrived) uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run())
            uploads.before = { SyncReply.NoAnswer }
            uploads.calls.clear()
            assertEquals(CancelOutcome.REQUESTED, process.migrations.cancel())
            process.run()
            assertEquals(MigrationPhase.CANCELLING, awaitState { it.phase == MigrationPhase.CANCELLING }.phase)
            restart()
            reconnect()
            assertEquals(if (hasArrived) RunOutcome.COMPLETED else RunOutcome.NOT_BOUND, process.run())
            assertEquals(setOf("abort"), uploads.calls.toSet())
            if (hasArrived) assertConverged() else assertReleased()
            assertEquals(listOf(if (hasArrived) SyncNotice.Kind.TOO_LATE else SyncNotice.Kind.CANCELLED), notices())
        }
    }

    /** What is stored was written by a later version, or is damaged. */
    @Test
    fun anUnreadableStateIsWorkedOffWithTheAbortAlone() {
        for (hasArrived in listOf(false, true)) databases.migration {
            val before = rows()
            process.confirm()
            val lost = once("commit", SyncReply.NoAnswer)
            if (hasArrived) uploads.after = lost else uploads.before = lost
            process.migrations.skipExport()
            assertEquals(RunOutcome.OFFLINE, process.run())
            process.edit("UPDATE app_preferences SET value = '{\"id\":1' WHERE `key` = 'sync_migration'")
            uploads.calls.clear()
            restart()
            process.migrations.sweep()
            reconnect()
            assertEquals(if (hasArrived) RunOutcome.COMPLETED else RunOutcome.NOT_BOUND, process.run())
            assertEquals(listOf("abort"), uploads.calls.toList())
            assertEquals(before, rows())
            if (hasArrived) assertConverged() else assertReleased()
            assertNotEquals(emptyList(), notices())
        }
    }
}
