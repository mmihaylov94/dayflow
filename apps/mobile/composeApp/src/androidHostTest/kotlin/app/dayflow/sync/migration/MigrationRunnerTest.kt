package app.dayflow.sync.migration

import app.dayflow.account.PlannerAccess
import app.dayflow.account.SetupFailure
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
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.bootstrap.isPlannerReady
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.engine.problem
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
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

/** A migration from its first step to the bound device, with every interruption (AC-MG3, MG4, MG6, MG13; M2, M4 to M6). */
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
    fun anEmptyAccountGetsEverything() = databases.migration {
        val before = rows()
        process.prepare()
        val backup = file("backup").readBytes()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(before, live(), "IDs, relations and values are the device's")
        assertEquals(before, rows())
        assertConverged()
        assertEquals(1, uploads.calls.count { it == "commit" })
        assertEquals(0L, process.epoch.value.value, "no row was replaced, so no screen starts again")
        assertEquals(emptyList(), notices(), "nobody is told of what went as it should")
        assertNull(root.walk().firstOrNull { it.name == "upload.json" }, "the upload is not kept")
        awaitMatching(process.migrations.hasSavedCopy) { it }
        assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("later")))
        assertContentEquals(backup, documents.files.getValue("later"))
        assertEquals(marks, backupIn("later").reminderDelivery)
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
            process.prepare()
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
            process.prepare()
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

    /** AC-MG13: the editor is never closed, and each change arrives once. */
    @Test
    fun changesDuringTheUploadAreSentAfterIt() = databases.migration {
        process.prepare()
        process.edit("UPDATE tasks SET title = 'Before the upload' WHERE id = 'a-planned'")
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
                process.edit("INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at) SELECT 'a-new', 'New', kind, target_hundredths, current_hundredths, unit, created_at, updated_at FROM goals WHERE id = 'a-run'")
            }
            null
        }
        assertEquals(RunOutcome.COMPLETED, process.run())
        val uploaded = uploads.documents.single().getValue("sections").jsonObject.getValue("task").jsonArray.map { it.jsonObject }
        assertTrue(uploaded.none { JsonPrimitive("Before the upload") in it.getValue("values").jsonObject.values }, "the file is from the moment capture began")
        assertConverged()
        assertEquals(JsonPrimitive("Before the upload"), live().getValue(PLANNED)["title"])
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
            process.prepare()
            val expected = rows()
            val lost = once(call, SyncReply.NoAnswer)
            if (hasArrived) uploads.after = lost else uploads.before = lost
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

    /** Leaves a merge at [step], or the account's data that is not there at the question. */
    private suspend fun MigrationScene.stopAt(step: MigrationStep) {
        if (step != MigrationStep.CHOICE) fill(different())
        process.prepare(if (step == MigrationStep.CHOICE) MigrationMode.ACCOUNT else MigrationMode.MERGE)
        when (step) {
            MigrationStep.UPLOAD -> uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
            MigrationStep.COMMIT -> uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            MigrationStep.DOWNLOAD -> server.onSnapshot = { SyncReply.NoAnswer }
            else -> Unit
        }
        process.run()
        assertEquals(step, process.step())
    }

    /** Where a run can leave a migration. [InitializationTest] has the steps that only version 3.0.0 stopped at. */
    private val steps = MigrationStep.entries - MigrationStep.EXPORT - MigrationStep.DONE

    /** A21: with no connection the planner opens and takes changes, whatever the migration has reached. Only the question comes first. */
    @Test
    fun aRestartWithoutAConnectionClosesThePlannerOnlyForTheQuestion() {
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
            process.await("$step") { gate == if (step == MigrationStep.CHOICE) PlannerGate.QUESTION else PlannerGate.OPEN }
            process.edit("UPDATE goals SET name = 'Offline' WHERE id = 'a-run'")
            assertEquals(listOf<String?>("Offline"), database.rawRows("SELECT name FROM goals WHERE id = 'a-run'").single())

            reconnect()
            if (step == MigrationStep.CHOICE) assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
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
            if (step == MigrationStep.CHOICE) assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
            assertEquals(RunOutcome.COMPLETED, process.run(), "$step")
            assertConverged()
        }
    }

    /** M6: without a cancellation, a session that ended means another session with the same file. */
    @Test
    fun anExpiredSessionIsOpenedAgain() {
        for (call in listOf("chunk", "commit")) databases.migration {
            process.prepare()
            val isFirst = AtomicBoolean(true)
            uploads.before = { if (it == call && isFirst.getAndSet(false)) uploads.expireAll(); null }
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
            process.prepare()
            uploads.before = once(call, answer)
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
        process.prepare()
        process.edit("UPDATE tasks SET title = 'Mine' WHERE id = 'a-planned'")
        uploads.before = once("commit", problem(400, "invalid"))
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertReleased()
        assertEquals(emptyList(), notices(), "the failure is shown as long as it lasts")
        assertEquals(SetupFailure.REFUSED, process.sync.state.first { it.setupFailure != null }.setupFailure)
        assertEquals(before.with(PLANNED, "title" to JsonPrimitive("Mine")), rows())
        assertEquals(emptyMap(), live())
        uploads.calls.clear()
        clock.advanceBy(48.hours)
        assertEquals(RunOutcome.BLOCKED, process.run(), "nothing is sent again by itself")
        assertEquals(emptyList(), uploads.calls.toList())
        process.migrations.tryAgain()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertEquals(JsonPrimitive("Mine"), live().getValue(PLANNED)["title"])
    }

    /** What an earlier set-up came to is over. What the user still has to know is not. */
    @Test
    fun aNewSetupEndsTheResultsOfTheLastOne() {
        val kinds = SyncNotice.Kind.entries
        val over = setOf(SyncNotice.Kind.TOO_LATE)
        databases.migration {
            noteAll()
            // One that does not begin changes nothing.
            onWrite = { throw IOException("full") }
            val session = SyncSession("token", ACCOUNT, credentials.installationId())
            assertEquals(Initialization.LocalFailure, process.engine.exclusively { process.initializer.begin(session, EMAIL) })
            assertEquals(kinds, notices())
            onWrite = {}
            process.prepare()
            assertEquals(kinds - over, notices())
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals(kinds - over, notices())
        }
    }

    @Test
    fun anEndedSessionStopsUntilTheNextSignIn() = databases.migration {
        process.prepare()
        uploads.before = { problem(401, "session_revoked") }
        assertEquals(RunOutcome.BLOCKED, process.run())
        assertEquals(SyncBlock.AUTH, SyncBlock.of(runtime().blocked))
        assertEquals("migrating", binding().first())
        val calls = uploads.calls.size
        assertEquals(RunOutcome.BLOCKED, process.engine.run(SyncTrigger.PERIODIC))
        assertEquals(calls, uploads.calls.size)
    }

    // The account is not what it was.

    @Test
    fun anAccountThatIsNotEmptyAnyMoreIsMergedWith() = databases.migration {
        process.prepare()
        val other = RowKey(SyncEntity.GOAL, "other")
        fill(mapOf(other to rows().getValue(RowKey(SyncEntity.GOAL, "a-run"))))
        process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(1, uploads.calls.count { it == "abort" }, "the session of the refused upload is ended")
        assertEquals("open", uploads.calls[uploads.calls.indexOf("abort") + 1], "and the same run goes on")
        assertConverged()
        assertTrue(other in rows() && PLANNED in live())
        assertEquals(JsonPrimitive("Later"), live().getValue(RowKey(SyncEntity.GOAL, "a-run"))["name"])
    }

    @Test
    fun accountDataReplacesThisDevicesData() = databases.migration {
        val account = rows().filterKeys { it.entity == SyncEntity.CATEGORY || it == BACKLOG || it.entity == SyncEntity.GOAL }.with(BACKLOG, "title" to JsonPrimitive("Theirs"))
        fill(account)
        process.prepare(MigrationMode.ACCOUNT)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(account, rows())
        assertConverged()
        assertEquals(emptyList(), uploads.calls.toList(), "nothing of this device is sent")
        assertTrue(!process.epoch.value.keepsDataSince(0), "every screen starts again")
        assertEquals(emptyList(), notices(), "it is what the user chose")
        assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("later")))
        assertTrue(backupIn("later").tasks.size > 3, "the backup has what was replaced")
        assertTrue(process.reconciled > 0)
        assertEquals(emptyList(), entries())
    }

    /** m2: a change that comes too late for the old data belongs to nothing any more, and the user is told. */
    @Test
    fun aWriteThatAccountDataRefusesIsReported() = databases.migration {
        fill(rows())
        process.prepare(MigrationMode.ACCOUNT)
        val before = process.epoch.value.value
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(before)) { process.edit("UPDATE tasks SET title = 'Refused' WHERE id = 'a-planned'") }
        }
        process.notices.open.first { open -> open.map { it.kind } == listOf(SyncNotice.Kind.CHANGE_NOT_SAVED) }
        assertConverged()
    }

    @Test
    fun anAccountThatIsEmptyAfterAllDoesNotReplaceAnything() = databases.migration {
        val before = rows()
        fill(before)
        process.prepare(MigrationMode.ACCOUNT)
        account.rows.clear()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(MigrationStep.CHOICE to ChoiceReason.ACCOUNT_EMPTY, process.store.find()?.record?.let { it.step to it.reason })
        assertEquals(PlannerAccess.QUESTION, process.sync.state.first().access)
        assertEquals(before, rows())
        assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(before, live())
    }

    // Merge.

    private suspend fun MigrationScene.different(): Map<RowKey, JsonObject> = rows().with(PLANNED, "title" to JsonPrimitive("Theirs"))

    /** M2: the process ends between the server's commit and the end of the download. */
    @Test
    fun aMergeInterruptedDuringTheDownloadAsksOnce() = databases.migration {
        fill(different(), BACKLOG)
        process.prepare(MigrationMode.MERGE)
        server.onSnapshot = { SyncReply.NoAnswer }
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
        assertEquals(emptyList(), notices())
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
        process.prepare(MigrationMode.MERGE)
        server.onSnapshot = { SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals(MigrationStep.DOWNLOAD, process.step())
    }

    // An upload answer that names another account, as for pull and push.

    @Test
    fun aCommitAnsweredForAnotherAccountIsNotTaken() {
        for (choice in listOf(MigrationMode.INITIAL, MigrationMode.MERGE)) databases.migration {
            if (choice == MigrationMode.MERGE) fill(different(), BACKLOG)
            val before = rows()
            uploads.answersFor = OTHER_ACCOUNT
            process.prepare(choice)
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
        process.prepare(MigrationMode.MERGE)
        val isFirst = AtomicBoolean(true)
        server.onSnapshot = { if (it.after != null && isFirst.getAndSet(false)) account.generation++; null }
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
        process.prepare()
        file("upload").appendText(" ")
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals(emptyList(), uploads.calls.toList())
        assertReleased()
        assertEquals(before, rows())
        assertEquals(emptyList(), notices())
        assertEquals(1, process.scheduler.retries.size)
        assertEquals(RunOutcome.COMPLETED, process.run(), "a new one is prepared")
        assertEquals(before, live())
        assertConverged()
    }

    @Test
    fun aDamagedUploadWithAnOpenCommitSendsOnlyTheAbort() {
        for (hasArrived in listOf(false, true)) databases.migration {
            val before = rows()
            process.prepare()
            val lost = once("commit", SyncReply.NoAnswer)
            if (hasArrived) uploads.after = lost else uploads.before = lost
            assertEquals(RunOutcome.OFFLINE, process.run())
            file("upload").writeText("damaged")
            uploads.calls.clear()
            restart()
            reconnect()
            assertEquals(if (hasArrived) RunOutcome.COMPLETED else RunOutcome.OFFLINE, process.run())
            assertEquals(listOf("abort"), uploads.calls.toList())
            assertEquals(before, rows())
            if (hasArrived) assertConverged() else assertReleased()
            assertEquals(emptyList(), notices())
        }
    }

    /** Nothing is replaced while its only copy is damaged. */
    @Test
    fun aDamagedBackupIsMadeAgainBeforeAnythingIsReplaced() {
        for (choice in listOf(MigrationMode.ACCOUNT, MigrationMode.MERGE)) databases.migration {
            fill(different())
            process.prepare(choice)
            process.edit("UPDATE goals SET name = 'Later' WHERE id = 'a-run'")
            val isFirst = AtomicBoolean(true)
            server.onSnapshot = { if (isFirst.getAndSet(false)) file("backup").writeText("damaged"); null }
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertEquals("Theirs", database.rawRows("SELECT title FROM tasks WHERE id = 'a-planned'").single().single())
            assertConverged()
            assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("later")))
            val copy = backupIn("later")
            assertEquals("Later", copy.goals.single { it.id == "a-run" }.name, "$choice")
            assertTrue(copy.tasks.none { it.title == "Theirs" }, "it has what was replaced")
        }
    }

    /** The storage damages whatever is written. Three new backups in a run are enough, and the planner stays. */
    @Test
    fun aBackupThatNeverStaysIntactReplacesNothing() {
        for (choice in listOf(MigrationMode.ACCOUNT, MigrationMode.MERGE)) databases.migration {
            fill(different())
            process.prepare(choice)
            val before = rows()
            var looks = 0
            onSeal = { path ->
                if ("backup" in path) {
                    looks++
                    file("backup").writeText("damaged")
                }
            }
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertEquals(4, looks)
            assertEquals(before, rows(), "$choice")
            assertEquals(MigrationStep.DOWNLOAD, process.step())
            assertEquals(listOf("IllegalStateException"), process.failures)
            process.failures.clear()
            onSeal = {}
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertEquals(if (choice == MigrationMode.MERGE) 1 else 0, uploads.documents.size, "the merge is not sent again")
        }
    }

    // The export of the automatic backup.

    @Test
    fun aDamagedSavedCopyIsNotExported() = databases.migration {
        process.prepare()
        val exported = process.export()
        assertEquals(backupIn("exported").counts(), exported.summary.counts)
        file("backup").writeText("damaged")
        assertEquals(ExportOutcome.Failed(ExportFailure.ReadFailed), process.migrations.exportSavedCopy(BackupFileHandle("damaged")))
        assertNull(documents.files["damaged"], "nothing is written that is no backup")
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    @Test
    fun aFailedExportChangesNothing() = databases.migration {
        val refusing = object : BackupFileIo by documents {
            override suspend fun write(handle: BackupFileHandle, bytes: ByteArray) = documents.write(handle, bytes.copyOf(bytes.size - 1))
        }
        process.prepare()
        exports = refusing
        assertEquals(ExportOutcome.Failed(ExportFailure.WriteFailed), process.migrations.exportSavedCopy(BackupFileHandle("short")))
        assertEquals(MigrationStep.UPLOAD, process.step())
        assertEquals(emptyList(), uploads.calls.toList())
    }

    // What the user of version 3.0.0 had cancelled.

    /** Offline, the request outlives the process, and from then on nothing but the abort is sent. */
    @Test
    fun aCancelledOpenCommitAsksTheServer() {
        for (hasArrived in listOf(false, true)) databases.migration {
            process.prepare()
            uploads.before = { if (hasArrived && it == "commit" || it == "open" || it == "chunk") null else SyncReply.NoAnswer }
            if (hasArrived) uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            assertEquals(RunOutcome.OFFLINE, process.run())
            uploads.before = { SyncReply.NoAnswer }
            uploads.calls.clear()
            process.cancelAs300()
            process.run()
            assertEquals(CancelCause.USER, process.store.find()?.record?.cancel)
            restart()
            reconnect()
            assertEquals(if (hasArrived) RunOutcome.COMPLETED else RunOutcome.NOT_BOUND, process.run())
            assertEquals(setOf("abort"), uploads.calls.toSet())
            if (hasArrived) assertConverged() else assertReleased()
            assertEquals(listOfNotNull(SyncNotice.Kind.TOO_LATE.takeIf { hasArrived }), notices())
            if (!hasArrived) assertEquals(PlannerAccess.QUESTION, process.sync.state.first().access, "it does not begin again by itself")
        }
    }

    /** What is stored was written by a later version, or is damaged. */
    @Test
    fun anUnreadableStateIsWorkedOffWithTheAbortAlone() {
        for (hasArrived in listOf(false, true)) databases.migration {
            val before = rows()
            process.prepare()
            val lost = once("commit", SyncReply.NoAnswer)
            if (hasArrived) uploads.after = lost else uploads.before = lost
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
            assertEquals(emptyList(), notices())
            if (!hasArrived) assertEquals(PlannerAccess.QUESTION, process.sync.state.first().access)
        }
    }
}
