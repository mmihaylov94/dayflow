package app.dayflow.sync.migration

import app.dayflow.account.AccountStatus
import app.dayflow.account.AuthProblem
import app.dayflow.account.AuthResult
import app.dayflow.account.LeaveOutcome
import app.dayflow.account.PlannerAccess
import app.dayflow.account.PlannerWipe
import app.dayflow.account.SetupFailure
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.ExportOutcome
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.awaitMatching
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncBlock
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.BindingStep
import app.dayflow.sync.bootstrap.everything
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.engine.problem
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.wire.SyncReply
import java.io.File
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val PLANNED = task("a-planned")
private val RUN = RowKey(SyncEntity.GOAL, "a-run")
private const val SESSION_TOKEN = "token"

/** The two files that a stored migration names, and the counts beside them, exactly as version 3.0.0 wrote them. */
private const val FILES = """"backup":{"path":"@id/backup.json","seal":{"sha256":"@backup","size":@backupBytes}},""" +
    """"upload":{"path":"@id/upload.json","seal":{"sha256":"@upload","size":@uploadBytes}}"""
private const val COUNTS_300 = """"counts":{"tasks":12,"completedTasks":2,"repeatingSeries":1,"subtasks":3,"lists":2,"listItems":9,"tasksWithReminders":1,""" +
    """"hasDraft":true,"categories":7,"goals":4}"""

/**
 * How this device's data gets into its account without being asked for: every row of the initialization table, also from each
 * state that version 3.0.0 can have stored, and what happens when it fails. `FirstRunTest` has a device without data.
 */
@RunWith(RobolectricTestRunner::class)
class InitializationTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    // The device.

    /** The user signed in after reading that the data joins [account]. */
    private suspend fun MigrationScene.own(account: String = ACCOUNT) =
        PlannerWriter(database, process.epoch).write(WriteOrigin.REMOTE) { process.setups.putOwner(account) }

    private suspend fun MigrationScene.setup(): SetupRecord = process.setups.find(ACCOUNT)

    private suspend fun MigrationScene.access(): PlannerAccess = process.sync.state.first().access

    private suspend fun MigrationScene.failure(): SetupFailure? = process.sync.state.first().setupFailure

    private suspend fun MigrationScene.different(): Map<RowKey, JsonObject> =
        rows().let { it + (PLANNED to JsonObject(it.getValue(PLANNED) + ("title" to JsonPrimitive("Theirs")))) }

    private suspend fun MigrationScene.keys(): List<String?> =
        database.rawRows("SELECT `key` FROM app_preferences WHERE `key` LIKE 'account.%' OR `key` = 'sync_migration' ORDER BY `key`").map { it.single() }

    /**
     * Makes the stored state that of version 3.0.0: [record] is its text, with the names and seals of files that exist. That
     * version knew no owner and nothing else about the account.
     */
    private suspend fun MigrationScene.leftBy300(record: String, mode: String?, uploadId: String? = null) {
        if (process.store.active() == null) process.prepare()
        val files = checkNotNull(process.store.find()?.record)
        val upload = checkNotNull(files.upload)
        val text = record.replace("@id", files.id)
            .replace("@backupBytes", "${files.backup.seal.size}").replace("@backup", files.backup.seal.sha256)
            .replace("@uploadBytes", "${upload.seal.size}").replace("@upload", upload.seal.sha256)
        assertFalse('@' in text)
        process.edit(
            "DELETE FROM app_preferences WHERE `key` LIKE 'account.%'",
            "UPDATE app_preferences SET value = '$text' WHERE `key` = 'sync_migration'",
            "UPDATE sync_state SET upload_mode = ${mode?.let { "'$it'" }}, upload_id = ${uploadId?.let { "'$it'" }}",
        )
        restart()
    }

    private fun MigrationScene.connect() {
        uploads.before = { null }
        uploads.after = { null }
        server.onSnapshot = { null }
        account.intercept = { null }
    }

    private fun MigrationScene.disconnect() {
        uploads.before = { SyncReply.NoAnswer }
        server.onSnapshot = { SyncReply.NoAnswer }
        account.intercept = { SyncReply.NoAnswer }
    }

    private fun MigrationScene.requests(): Int = uploads.calls.size + server.snapshots.size

    /**
     * Runs while the process ends at the [n]th new kind of moment around a request. Every step is stored between two of them.
     * False when the run got to its end before.
     */
    private suspend fun MigrationScene.endsAt(n: Int): Boolean = coroutineScope {
        val isReached = CompletableDeferred<Unit>()
        val seen = HashSet<String>()
        suspend fun at(moment: String): SyncReply<Nothing>? {
            if (seen.add(moment) && seen.size == n) {
                isReached.complete(Unit)
                awaitCancellation()
            }
            return null
        }
        uploads.before = { at("before $it") }
        uploads.after = { at("after $it") }
        server.onSnapshot = { at("snapshot ${it.limit} ${it.after == null}") }
        val run = async(Dispatchers.Default) { process.run() }
        val hasEnded = withTimeout(60.seconds) {
            select {
                isReached.onAwait { true }
                run.onAwait { false }
            }
        }
        if (hasEnded) {
            restart()
            run.join()
        }
        connect()
        hasEnded
    }

    /**
     * After [prepare] on a new device, the next run ends at each moment in turn, and then another one goes on to the end ([check]). A change that is made in
     * between arrives too, and nothing is uploaded twice.
     */
    private fun afterEveryEnd(uploaded: Int, prepare: suspend MigrationScene.() -> Unit, check: suspend MigrationScene.() -> Unit) {
        var n = 0
        do {
            var isEnded = false
            databases.migration {
                prepare()
                isEnded = ++n > 1 && endsAt(n - 1)
                if (isEnded) {
                    process.edit(
                        "INSERT INTO goals (id, name, kind, target_hundredths, current_hundredths, unit, created_at, updated_at) SELECT 'meanwhile', 'New', kind, target_hundredths, current_hundredths, unit, created_at, updated_at FROM goals WHERE id = 'a-run'",
                    )
                }
                assertEquals(RunOutcome.COMPLETED, process.run(), "moment $n")
                assertConverged()
                if (isEnded && RowKey(SyncEntity.GOAL, "meanwhile") !in live()) {
                    // Only what this device had before its data was given up for the account's, and then the backup has it.
                    assertEquals(0, uploaded, "moment $n")
                    assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("replaced")))
                    assertTrue(backupIn("replaced").goals.any { it.id == "meanwhile" }, "moment $n")
                }
                assertEquals(uploaded, uploads.documents.size, "moment $n")
                assertEquals(SetupRecord(ACCOUNT), setup(), "nothing about the set-up is left")
                check()
            }
        } while (n == 1 || isEnded)
        assertTrue(n > 2, "the run has a moment to end at")
    }

    // The data is the account's.

    @Test
    fun theOwnersDataGoesIntoAnEmptyAccount() {
        afterEveryEnd(uploaded = 1, prepare = { own() }) {
            assertEquals(listOf<String?>("account.data_owner", "sync_migration"), keys())
            assertEquals(emptyList(), entries())
            assertTrue("start" in process.scheduler.calls)
        }
    }

    @Test
    fun theOwnersDataIsAddedToAUsedAccount() {
        afterEveryEnd(uploaded = 1, prepare = { own(); fill(different()) }) {
            assertEquals(JsonPrimitive("Theirs"), rows().getValue(PLANNED)["title"])
            assertEquals(listOf(ConflictKind.FIELD), entries().map { it.kind })
        }
    }

    /** What a run begins with is stored at once or not at all. */
    @Test
    fun theBindingTheOwnerAndTheRecordAreStoredTogether() {
        for (isUsed in listOf(false, true)) databases.migration {
            own()
            if (isUsed) fill(different())
            uploads.before = { SyncReply.NoAnswer }
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertEquals(listOf("migrating", ACCOUNT, "1", if (isUsed) "merge" else "initial", null), binding())
            assertEquals(MigrationStep.UPLOAD, process.step())
            assertEquals(SetupRecord(ACCOUNT, notEmpty = isUsed), setup())
            assertEquals(ACCOUNT, process.setups.owner())
            assertEquals(PlannerAccess.READY, access())
        }
    }

    /** F4: an account is empty only when it never held anything. */
    @Test
    fun anAccountWithOnlyTombstonesIsNotEmpty() {
        for (isAlone in listOf(true, false)) databases.migration {
            own()
            // The first key of the account is one that was deleted.
            val deleted = RowKey(SyncEntity.CATEGORY, "a-deleted")
            fill(if (isAlone) emptyMap() else different(), deleted)
            uploads.before = { SyncReply.NoAnswer }
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertEquals("merge", binding()[3])
            connect()
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertEquals("merge", uploads.modes.single())
        }
    }

    /** Another device was faster. From then on nothing is ever sent as for an empty account. */
    @Test
    fun anAccountThatWasFilledMeanwhileIsNeverEmptyAgain() = databases.migration {
        own()
        val theirs = RowKey(SyncEntity.GOAL, "theirs") to rows().getValue(RUN)
        uploads.before = { call -> null.also { if (call == "commit" && account.rows.isEmpty()) fill(mapOf(theirs)) } }
        uploads.after = { if (it == "abort") SyncReply.NoAnswer else null }
        server.onSnapshot = { if (it.limit == 1) null else SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals(listOf("initial", "merge"), uploads.modes.toList(), "in the same run, also when the old session could not be ended")
        assertTrue(setup().notEmpty)

        connect()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertTrue(theirs.first in rows() && PLANNED in live())
    }

    @Test
    fun aStoppedMergeDoesNotBecomeAnUploadForAnEmptyAccount() = databases.migration {
        own()
        fill(different())
        uploads.before = { if (it == "chunk") SyncReply.NoAnswer else null }
        assertEquals(RunOutcome.OFFLINE, process.run())
        process.cancelAs300()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(SetupRecord(ACCOUNT, ask = true, notEmpty = true), setup())
        connect()
        // As if the account looked empty now.
        account.rows.clear()
        assertEquals(true, process.migrations.accountHasData())
        assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(setOf("merge"), uploads.modes.toSet())
        assertConverged()
    }

    /** A merge can succeed as a whole and still refuse a row. That row leaves the planner, and the entry has all of it. */
    @Test
    fun aRowThatTheMergeRefusesCanBeBroughtBack() = databases.migration {
        own()
        fill(different())
        account.rows.remove(task("a-backlog"))
        uploads.refused["a-backlog"] = "account_limit"
        val mine = rows().getValue(task("a-backlog"))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertTrue(task("a-backlog") !in rows())
        val entry = entries().single { it.key == task("a-backlog") }
        assertEquals(ConflictKind.DELETED to "account_limit", entry.kind to entry.code)
        assertEquals(mine, entry.snapshot?.rows?.get(task("a-backlog")))
        assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("copy")))
        assertTrue(backupIn("copy").tasks.any { it.id == "a-backlog" }, "and so does the automatic backup")
    }

    // The data is another account's.

    @Test
    fun theDataOfAnotherOwnerIsNotLookedUpSentOrReplaced() {
        for (isUsed in listOf(false, true)) for (isOnline in listOf(true, false)) databases.migration {
            own(OTHER_ACCOUNT)
            if (isUsed) fill(different())
            if (!isOnline) disconnect()
            val before = database.everything()
            for (trigger in SyncTrigger.entries) assertEquals(RunOutcome.BLOCKED, process.background { process.engine.run(trigger) })
            assertNull(process.migrations.accountHasData())
            for (answer in OwnerAnswer.entries) assertEquals(AnswerOutcome.CHANGED, process.migrations.answer(answer))
            process.migrations.tryAgain()
            process.run()
            assertEquals(false, process.sync.settle(ACCOUNT), "an agreement does not take it over either")
            assertEquals(PlannerAccess.FOREIGN, access())
            assertEquals(0, requests())
            assertEquals(emptyList(), process.scheduler.calls.toList())
            assertEquals(before, database.everything())
        }
    }

    /** The user removes it, stays signed in and gets the account's data. */
    @Test
    fun theDataOfAnotherOwnerCanBeRemoved() = databases.migration {
        own(OTHER_ACCOUNT)
        val theirs = different()
        fill(theirs)
        val wipe = PlannerWipe(database, process.epoch, clock)
        assertFalse(process.sync.removeForeignData { false })
        assertEquals(PlannerAccess.FOREIGN, access())
        assertTrue(process.sync.removeForeignData { wipe.clear() })
        assertEquals(PlannerAccess.DOWNLOADING, access())
        assertNull(process.setups.owner())
        assertIs<StoredCredential.Active>(credentials.credential)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(theirs, rows())
        assertConverged()
        assertEquals(emptyList(), uploads.calls.toList())
        assertFalse(process.sync.removeForeignData { error("It is this account's now") })
    }

    // Nobody has said whose the data is.

    /** Signed in on version 3.0.0 and never confirmed, and every new sign-in that was not about this data. */
    @Test
    fun unclaimedDataIsAskedAboutAlsoForAnEmptyAccount() {
        for (isUsed in listOf(false, true)) databases.migration {
            if (isUsed) fill(different())
            val before = database.everything()
            for (trigger in SyncTrigger.entries) assertEquals(RunOutcome.NOT_BOUND, process.background { process.engine.run(trigger) })
            assertEquals(false, process.sync.settle())
            assertEquals(0, requests(), "nothing is looked up before the page asks for it")
            assertEquals(emptyList(), process.scheduler.calls.toList())
            assertEquals(PlannerAccess.QUESTION to true, process.sync.state.first().let { it.access to it.hasUnclaimedData })
            assertEquals(before, database.everything())
            assertEquals(isUsed, process.migrations.accountHasData())
            assertEquals(before, database.everything())

            assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertEquals(1, uploads.documents.size)
            assertEquals(AnswerOutcome.CHANGED, process.migrations.answer(OwnerAnswer.ADD), "it is asked once")
        }
    }

    @Test
    fun theAnswerNeedsNoConnectionAndOutlivesTheProcess() = databases.migration {
        disconnect()
        assertNull(process.migrations.accountHasData())
        assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("none", binding().first())
        assertEquals(PlannerAccess.READY, access())
        restart()
        connect()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    @Test
    fun anAnswerThatCannotBeStoredChangesNothing() = databases.migration {
        val before = database.everything()
        credentials.credential = StoredCredential.None
        assertEquals(AnswerOutcome.CHANGED, process.migrations.answer(OwnerAnswer.ADD))
        assertEquals(before, database.everything())
    }

    /** The user wants only the account's data. This device's stays in the automatic backup. */
    @Test
    fun theAccountsDataTakesThePlaceOfUnclaimedData() {
        afterEveryEnd(
            uploaded = 0,
            prepare = {
                fill(different())
                // Stored without the run that follows it.
                assertTrue(process.coordinator.answer(SyncSession(SESSION_TOKEN, ACCOUNT, credentials.installationId()), OwnerAnswer.ACCOUNT_ONLY))
                assertEquals(PlannerAccess.DOWNLOADING, access())
                assertNull(process.setups.owner(), "nobody wants it in the account")
            },
        ) {
            assertEquals(JsonPrimitive("Theirs"), rows().getValue(PLANNED)["title"])
            assertEquals(emptyList(), uploads.calls.toList())
            assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("copy")))
            assertTrue(backupIn("copy").tasks.none { it.title == "Theirs" })
        }
    }

    /** The account is deleted elsewhere before anybody has said whose the data is. That says nothing about it. */
    @Test
    fun aDeletedAccountLeavesTheQuestionOpen() = databases.migration {
        leftBy300("""{"id":"@id","step":"choice","mode":null,$FILES,$COUNTS_300,"reason":"ACCOUNT_EMPTY"}""", mode = null)
        assertEquals(PlannerAccess.QUESTION, access())
        val before = rows()
        auth.account = AuthResult.Problem(AuthProblem.ACCOUNT_DELETED)
        process.ui { refresh() }
        process.await("deleted") { uiState.status is AccountStatus.Deleted }
        awaitMatching(process.store.observe()) { it?.isActive == false }
        // The files go after the transaction.
        process.migrations.sweep()
        assertReleased()
        assertEquals(before, rows())
        assertNull(process.setups.owner(), "nobody has said that it is this account's")
        assertEquals(SetupRecord(ACCOUNT, ask = true), setup())
        val session = SyncSession(SESSION_TOKEN, ACCOUNT, credentials.installationId())
        assertEquals(BindingStep.QUESTION, process.coordinator.standing(session).step, "the deletion can be cancelled")

        // "Use a different account".
        process.ui { signOut() }
        process.await("signed out") { uiState.status == AccountStatus.NotSignedIn && !uiState.isSigningOut }
        assertEquals(emptyList(), keys())
        assertEquals(before, rows())
        process.await("the first page says who gets it") { joinsDeviceData }
        assertEquals(BindingStep.QUESTION, process.coordinator.ensure(SyncSession("other", OTHER_ACCOUNT, credentials.installationId()), null))
    }

    /** A sign-in that says what happens to the data is the answer. */
    @Test
    fun anAgreedSignInNeedsNoAnswer() = databases.migration {
        assertEquals(false, process.sync.settle(OTHER_ACCOUNT), "the session is not of the account that was agreed to")
        assertEquals(PlannerAccess.QUESTION, access())
        assertEquals(true, process.sync.settle(ACCOUNT))
        assertEquals(PlannerAccess.READY, access())
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    // Already bound.

    /** The owner's own installation: version 3.0.0 had bound it, and some changes still wait. */
    @Test
    fun aBoundDeviceOnlySynchronizes() = databases.migration {
        process.prepare()
        assertEquals(RunOutcome.COMPLETED, process.run())
        leftBy300Done()
        process.edit("UPDATE goals SET name = 'Queued' WHERE id = 'a-run'")
        process.edit("DELETE FROM tasks WHERE id = 'a-backlog'")
        uploads.calls.clear()
        server.snapshots.clear()
        assertEquals(PlannerAccess.READY to true, process.sync.state.first().let { it.access to it.isBound })
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertEquals(JsonPrimitive("Queued"), live().getValue(RUN)["name"])
        assertTrue(task("a-backlog") !in live())
        assertEquals(0, requests(), "neither an upload nor a download begins")
        assertEquals(listOf<String?>("sync_migration"), keys(), "and nothing new is stored")
        assertEquals(0, process.epoch.value.value)
        assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("copy")))
    }

    private suspend fun MigrationScene.leftBy300Done() {
        val files = checkNotNull(process.store.find()?.record)
        val seal = files.backup.seal
        process.edit(
            "DELETE FROM app_preferences WHERE `key` LIKE 'account.%'",
            "UPDATE app_preferences SET value = '{\"id\":\"${files.id}\",\"step\":\"done\",\"mode\":\"initial\",\"backup\":{\"path\":\"${files.backup.path}\"," +
                "\"seal\":{\"sha256\":\"${seal.sha256}\",\"size\":${seal.size}}},$COUNTS_300,\"exported\":true,\"committed\":true}' WHERE `key` = 'sync_migration'",
        )
        restart()
    }

    // The states that version 3.0.0 left.

    @Test
    fun anExportThatWasWaitedForIsNotWaitedForAnyMore() {
        afterEveryEnd(uploaded = 1, prepare = { leftBy300("""{"id":"@id","step":"export","mode":"initial",$FILES,"next":"upload",$COUNTS_300}""", "initial") }) {
            assertEquals(emptyList(), entries())
        }
        // Without the step that follows, the one of the mode counts.
        afterEveryEnd(uploaded = 1, prepare = { fill(different()); leftBy300("""{"id":"@id","step":"export","mode":"merge",$FILES,$COUNTS_300}""", "merge") }) {
            assertEquals(listOf(ConflictKind.FIELD), entries().map { it.kind })
        }
        afterEveryEnd(
            uploaded = 0,
            prepare = { fill(different()); leftBy300("""{"id":"@id","step":"export","mode":"account",$FILES,"next":"download",$COUNTS_300}""", "account") },
        ) {
            assertEquals(JsonPrimitive("Theirs"), rows().getValue(PLANNED)["title"])
            assertEquals(emptyList(), uploads.calls.toList())
        }
    }

    /** The merge was in the account, and version 3.0.0 wanted a second export because the backup was damaged. */
    @Test
    fun aRenewedBackupThatWasWaitedForGoesOnWithTheDownload() {
        afterEveryEnd(
            uploaded = 1,
            prepare = {
                fill(different())
                process.prepare(MigrationMode.MERGE)
                server.onSnapshot = { SyncReply.NoAnswer }
                assertEquals(RunOutcome.OFFLINE, process.run())
                connect()
                val uploadId = binding().last()
                leftBy300("""{"id":"@id","step":"export","mode":"merge",$FILES,"next":"download",$COUNTS_300,"renewed":true,"committed":true}""", "merge", uploadId)
            },
        ) { assertEquals(listOf(ConflictKind.FIELD), entries().map { it.kind }) }
    }

    @Test
    fun anAccountThatWasNotEmptyAnyMoreIsMergedWith() {
        afterEveryEnd(
            uploaded = 1,
            prepare = { fill(different()); leftBy300("""{"id":"@id","step":"choice","mode":null,$FILES,$COUNTS_300,"reason":"ACCOUNT_NOT_EMPTY"}""", mode = null) },
        ) {
            assertEquals(listOf("merge"), uploads.modes.distinct())
            assertEquals(listOf(ConflictKind.FIELD), entries().map { it.kind })
        }
    }

    @Test
    fun everyOtherQuestionIsStillAsked() {
        for (reason in listOf(""","reason":"ACCOUNT_EMPTY"""", "")) for (answer in OwnerAnswer.entries) databases.migration {
            leftBy300("""{"id":"@id","step":"choice","mode":null,$FILES,$COUNTS_300$reason}""", mode = null)
            val before = database.everything()
            assertEquals(RunOutcome.NOT_BOUND, process.run())
            assertEquals(PlannerAccess.QUESTION, access())
            assertEquals(0, requests())
            assertEquals(before, database.everything())

            if (answer == OwnerAnswer.ACCOUNT_ONLY) fill(different())
            process.edit("UPDATE goals SET name = 'Meanwhile' WHERE id = 'a-run'")
            assertEquals(AnswerOutcome.STORED, process.migrations.answer(answer))
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertEquals(if (answer == OwnerAnswer.ADD) 1 else 0, uploads.documents.size)
            if (answer == OwnerAnswer.ADD) assertEquals(JsonPrimitive("Meanwhile"), live().getValue(RUN)["name"])
        }
    }

    @Test
    fun anUploadThatHadBegunGoesOn() {
        afterEveryEnd(uploaded = 1, prepare = { leftBy300("""{"id":"@id","step":"upload","mode":"initial",$FILES,$COUNTS_300,"exported":true}""", "initial") }) {}
        // The server does not know the session any more.
        afterEveryEnd(
            uploaded = 1,
            prepare = { leftBy300("""{"id":"@id","step":"commit","mode":"initial",$FILES,$COUNTS_300,"exported":true}""", "initial", "upload-long-gone") },
        ) {}
    }

    @Test
    fun aDownloadThatHadBegunGoesOn() {
        afterEveryEnd(
            uploaded = 0,
            prepare = { fill(different()); leftBy300("""{"id":"@id","step":"download","mode":"account",$FILES,$COUNTS_300}""", "account") },
        ) { assertEquals(JsonPrimitive("Theirs"), rows().getValue(PLANNED)["title"]) }
    }

    /** A commit without an answer, and then the user cancelled. [hasArrived]: the server had applied it. */
    private suspend fun MigrationScene.leaveCancelled(hasArrived: Boolean, record: String) {
        process.prepare()
        uploads.before = { if (it == "commit" && !hasArrived) SyncReply.NoAnswer else null }
        uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
        assertEquals(RunOutcome.OFFLINE, process.run())
        connect()
        leftBy300(record, "initial", binding().last())
        uploads.calls.clear()
    }

    private val cancelled = """{"id":"@id","step":"commit","mode":"initial",$FILES,$COUNTS_300,"exported":true,"cancel":"user"}"""

    @Test
    fun aCancellationInTimeIsFinishedAndThenAskedAbout() = databases.migration {
        val before = rows()
        leaveCancelled(hasArrived = false, cancelled)
        disconnect()
        assertEquals(RunOutcome.OFFLINE, process.run())
        assertEquals("migrating", binding().first(), "nobody knows yet")
        connect()
        uploads.calls.clear()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(listOf("abort"), uploads.calls.toList())
        assertReleased()
        assertEquals(before, rows())
        assertEquals(SetupRecord(ACCOUNT, ask = true), setup())
        assertEquals(ACCOUNT, process.setups.owner())
        assertEquals(PlannerAccess.QUESTION, access())
        assertEquals(emptyList(), notices())
        restart()
        assertEquals(RunOutcome.NOT_BOUND, process.run(), "it does not begin again by itself")

        assertEquals(AnswerOutcome.STORED, process.migrations.answer(OwnerAnswer.ADD))
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    @Test
    fun aCancellationThatCameTooLateEndsBound() = databases.migration {
        leaveCancelled(hasArrived = true, cancelled)
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertEquals(listOf("abort"), uploads.calls.toList())
        assertConverged()
        assertEquals(listOf(SyncNotice.Kind.TOO_LATE), notices())
        assertEquals(PlannerAccess.READY, access())
    }

    @Test
    fun aRecordThatCannotBeReadIsEndedAndThenAskedAbout() {
        for (hasArrived in listOf(false, true)) databases.migration {
            val before = rows()
            leaveCancelled(hasArrived, """{"id":1""")
            assertEquals(if (hasArrived) RunOutcome.COMPLETED else RunOutcome.NOT_BOUND, process.run())
            assertEquals(listOf("abort"), uploads.calls.toList())
            assertEquals(before, rows())
            if (hasArrived) assertConverged() else {
                assertReleased()
                assertEquals(SetupRecord(ACCOUNT, ask = true), setup())
                assertEquals(PlannerAccess.QUESTION, access())
            }
        }
    }

    /**
     * The merge is in the account, and nothing readable names the automatic backup. One is made before the account's data takes
     * the place of this device's, and without one nothing is replaced.
     */
    @Test
    fun anUnreadableRecordOfAMergeThatArrivedGoesOnWithANewBackup() {
        for (isRestorable in listOf(true, false)) databases.migration {
            fill(different())
            process.prepare(MigrationMode.MERGE)
            uploads.after = { if (it == "commit") SyncReply.NoAnswer else null }
            assertEquals(RunOutcome.OFFLINE, process.run())
            connect()
            leftBy300("""{"id":1""", "merge", binding().last())
            if (!isRestorable) {
                process.edit("UPDATE tasks SET due_date = 'broken' WHERE id = 'a-planned'")
                val before = rows()
                repeat(2) { assertEquals(RunOutcome.NOT_BOUND, process.run()) }
                assertEquals(before, rows())
                assertEquals(SetupFailure.UNRESTORABLE, failure())
                process.edit("UPDATE tasks SET due_date = NULL WHERE id = 'a-planned'")
                process.migrations.tryAgain()
            }
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertEquals(1, uploads.documents.size)
            assertEquals(JsonPrimitive("Theirs"), rows().getValue(PLANNED)["title"])
            assertIs<ExportOutcome.Exported>(process.migrations.exportSavedCopy(BackupFileHandle("copy")))
            assertTrue(backupIn("copy").tasks.none { it.title == "Theirs" })
        }
    }

    /** At the question no mode is stored beside the record. It must not look like a first download, which replaces everything. */
    @Test
    fun anUnreadableRecordOfAQuestionLosesNothing() = databases.migration {
        val before = rows()
        fill(different())
        leftBy300("""{"id":1""", mode = null)
        assertEquals(BindingStep.MIGRATE, process.coordinator.standing(SyncSession(SESSION_TOKEN, ACCOUNT, credentials.installationId())).step)
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(0, requests())
        assertReleased()
        assertEquals(before, rows())
        assertEquals(PlannerAccess.QUESTION, access())
    }

    // Failures.

    /** Row 15: the app may be closed when the account cannot be looked at, so the schedule starts before and a retry is planned. */
    @Test
    fun aFailedFirstLookIsTriedAgainByItself() {
        val replies = listOf(SyncReply.NoAnswer, SyncReply.Unreadable, problem(500, "internal"), problem(503, "sync_busy"), problem(502, null))
        for (reply in replies) databases.migration {
            own()
            val before = rows()
            server.onSnapshot = { reply }
            assertEquals(RunOutcome.OFFLINE, process.background { process.engine.run(SyncTrigger.START) })
            assertEquals(listOf("start", "retry"), process.scheduler.calls.toList())
            assertEquals("none", binding().first())
            assertEquals(before, rows())
            assertEquals(PlannerAccess.READY, access())
            assertNull(failure())
            clock.advanceBy(2.hours)
            connect()
            assertEquals(RunOutcome.COMPLETED, process.background { process.engine.run(SyncTrigger.RETRY) })
            assertConverged()
        }
    }

    @Test
    fun aRefusedSessionAndAnOldVersionStopTheLook() {
        for ((reply, block) in listOf(problem(401, "session_revoked") to SyncBlock.AUTH, problem(426, "unsupported_protocol") to SyncBlock.UPGRADE)) databases.migration {
            own()
            server.onSnapshot = { reply }
            assertEquals(RunOutcome.BLOCKED, process.run())
            assertEquals(block, SyncBlock.of(runtime().blocked))
            assertEquals("none", binding().first())
            assertEquals(block == SyncBlock.AUTH, process.sync.state.first().isSessionRefused)
        }
    }

    /** The storage is full, and then it is not. */
    @Test
    fun aFailureOfThisDeviceIsToldAfterTheThirdAndTriedWithoutAnEnd() = databases.migration {
        own()
        onWrite = { throw IOException("full") }
        repeat(4) { index ->
            assertEquals(RunOutcome.OFFLINE, process.run())
            assertEquals(index + 1, setup().localFailures)
            assertEquals(SetupFailure.STORAGE.takeIf { index >= 2 }, failure())
            assertEquals(index + 1, process.scheduler.retries.size)
            assertEquals("none", binding().first())
        }
        assertEquals(emptyList(), root.list().orEmpty().toList())
        restart()
        onWrite = {}
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
        assertNull(failure())
    }

    /** The same count goes on when the files fail later. */
    @Test
    fun aFailureDuringTheUploadCountsToo() = databases.migration {
        own()
        process.prepare()
        onSeal = { throw IOException("unreadable") }
        repeat(3) { assertEquals(RunOutcome.OFFLINE, process.run()) }
        assertEquals(SetupFailure.STORAGE, failure())
        assertEquals(List(3) { "IOException" }, process.failures)
        process.failures.clear()
        onSeal = {}
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    /** Damages every document just before it is looked at. */
    private fun MigrationScene.damageDocuments() {
        onSeal = { path -> if (path.endsWith("upload.json")) File(root, path).appendText(" ") }
    }

    @Test
    fun aDocumentThatIsDamagedThreeTimesIsGivenUpUntilAnUpdateOrTheUser() {
        for (isUpdated in listOf(true, false)) databases.migration {
            val before = rows()
            own()
            damageDocuments()
            for (count in 1..2) {
                assertEquals(RunOutcome.OFFLINE, process.run())
                assertEquals(count, setup().damaged)
                assertNull(failure())
                assertReleased()
            }
            assertEquals(2, process.scheduler.retries.size)
            assertEquals(RunOutcome.NOT_BOUND, process.run())
            assertReleased()
            assertEquals(SetupFailure.DAMAGED, failure(), "it survives the end of the binding")
            assertEquals(emptyList(), uploads.calls.toList())
            assertEquals(PlannerAccess.READY, access())

            onSeal = {}
            clock.advanceBy(48.hours)
            restart()
            val snapshots = server.snapshots.size
            for (trigger in SyncTrigger.entries) assertEquals(RunOutcome.BLOCKED, process.background { process.engine.run(trigger) })
            assertEquals(snapshots, server.snapshots.size, "the account is not even looked at")
            assertEquals(before, rows())
            if (isUpdated) {
                appVersion = 2
                restart()
            } else {
                process.migrations.tryAgain()
            }
            assertEquals(RunOutcome.COMPLETED, process.run())
            assertConverged()
            assertNull(failure())
        }
    }

    @Test
    fun aBackupThatWouldNotRestoreStopsIt() = databases.migration {
        database.exec("UPDATE tasks SET due_date = 'broken' WHERE id = 'a-planned'")
        own()
        assertEquals(RunOutcome.BLOCKED, process.run())
        assertEquals(SetupFailure.UNRESTORABLE, failure())
        assertEquals("none", binding().first())
        assertEquals(emptyList(), root.list().orEmpty().toList())
        assertEquals(RunOutcome.BLOCKED, process.run())
        database.exec("UPDATE tasks SET due_date = NULL WHERE id = 'a-planned'")
        process.migrations.tryAgain()
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    /** Version 3.0.0 said how a set-up had ended. Nobody is told any more, and what is still worth knowing stays. */
    @Test
    fun theNoticesOf300AboutASetUpAreRemovedSilently() = databases.migration {
        val retired = listOf("done", "account_data", "cancelled", "refused", "damaged")
        suspend fun store(kinds: List<String>) = process.edit(
            "INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES ('sync_notices', '" +
                kinds.joinToString(",", "[", "]") { """{"id":"$it","kind":"$it","count":3}""" } + "')",
        )
        suspend fun stored() = database.rawRows("SELECT value FROM app_preferences WHERE `key` = 'sync_notices'").map { it.single() }

        store(retired + "too_late" + "of_a_later_version")
        restart()
        assertEquals(listOf(SyncNotice.Kind.TOO_LATE), notices(), "not for a moment either")
        process.migrations.sweep()
        assertEquals(listOf(SyncNotice.Kind.TOO_LATE), notices())
        assertEquals(listOf("too_late", "of_a_later_version"), Regex("\"kind\":\"(\\w+)\"").findAll(stored().single().orEmpty()).map { it.groupValues[1] }.toList())
        store(retired)
        process.migrations.sweep()
        assertEquals(emptyList(), stored())
    }

    /** Only what would be the same the next time ends the tries. */
    @Test
    fun whatCannotBePreparedIsNamed() {
        assertEquals(
            mapOf(Preparation.TOO_LARGE to SetupFailure.TOO_LARGE, Preparation.UNRESTORABLE to SetupFailure.UNRESTORABLE),
            Preparation.entries.associateWith { it.failure }.filterValues { it != null },
        )
    }

    /** What the user has to know about the data of one account says nothing about another one. */
    @Test
    fun aLogoutKeepsTheOwnerAndForgetsTheFailure() = databases.migration {
        own()
        damageDocuments()
        repeat(3) { process.run() }
        assertEquals(SetupFailure.DAMAGED, failure())
        assertEquals(LeaveOutcome.LEFT, process.background { process.sync.leave(mayLeave = { true }) { credentials.credential = StoredCredential.None } })
        assertEquals(listOf<String?>("account.data_owner"), keys())
        assertEquals(PlannerAccess.FOREIGN, access())
        credentials.credential = StoredCredential.Active(StoredSession("again", ACCOUNT, EMAIL))
        onSeal = {}
        assertEquals(RunOutcome.COMPLETED, process.run())
        assertConverged()
    }

    /** A cancelled set-up, then a logout: signing in again must not begin what was stopped. */
    @Test
    fun aLogoutWithTheQuestionOpenReleasesTheData() = databases.migration {
        own()
        uploads.before = { SyncReply.NoAnswer }
        process.run()
        process.cancelAs300()
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(PlannerAccess.QUESTION, access())
        assertEquals(LeaveOutcome.LEFT, process.background { process.sync.leave(mayLeave = { true }) { credentials.credential = StoredCredential.None } })
        assertEquals(emptyList(), keys())
        connect()
        credentials.credential = StoredCredential.Active(StoredSession("again", ACCOUNT, EMAIL))
        assertEquals(RunOutcome.NOT_BOUND, process.run())
        assertEquals(PlannerAccess.QUESTION, access())
    }
}
