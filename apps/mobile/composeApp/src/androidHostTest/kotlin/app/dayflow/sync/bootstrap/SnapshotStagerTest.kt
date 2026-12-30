package app.dayflow.sync.bootstrap

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.StageDao
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncSession
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.ChangesRequest
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.live
import app.dayflow.sync.wire.SnapshotPage
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The download of an account into the staging tables, which goes on after an interruption. */
@RunWith(RobolectricTestRunner::class)
class SnapshotStagerTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun BootstrapScene.stage(pageRows: Int = 4) = SnapshotStager(database, scene.epoch, api, pageRows).stage(SESSION)

    private suspend fun BootstrapScene.download() = database.stageDao().findStageMeta()?.let(StagedSnapshot::from)

    private fun problem(outcome: StageOutcome) = assertIs<SyncReply.Problem>(assertIs<StageOutcome.Failed>(outcome).reply)

    @Test
    fun theFirstRequestNamesNoGenerationAndTheNextOnesThatOfTheFirstPage() = databases.reset {
        account.generation = 3
        assertEquals(StageOutcome.Complete(moreWaiting = false), stage())
        assertEquals(listOf(null, 3L, 3L), api.snapshots.map { it.generation })
        assertNull(api.snapshots.first().after)
        assertEquals(listOf(ChangesRequest(3, 1, null, 500)), account.requests)
        assertEquals(account.rows.keys, staged())
        assertTrue(checkNotNull(download()).isComplete)
    }

    @Test
    fun aNewSnapshotClearsAnOldPullAndTheRowsItHeldBack() = databases.reset {
        database.exec("INSERT INTO sync_stage_rows (entity, id, revision, deleted, row_values) VALUES ('task', 'old', 9, 0, '{}')")
        database.exec("INSERT INTO sync_stage_meta (id, kind, data_generation, up_to, next_cursor) VALUES (1, 'pull', 1, 9, 5)")
        stage()
        assertEquals(account.rows.keys, staged())
        assertEquals("snapshot", database.stageDao().findStageMeta()?.kind)
    }

    @Test
    fun aProcessThatEndsAfterAnyPageGoesOnFromThere() = databases.reset {
        val asked = ArrayList<String?>()
        var answered = true
        api.onSnapshot = { request -> if (answered) null.also { answered = false; asked += request.after } else SyncReply.NoAnswer }
        while (true) {
            answered = true
            if (stage(pageRows = 1) is StageOutcome.Complete) break
            assertEquals(asked.size, staged().size, "one row per page")
        }
        assertEquals(account.rows.size, asked.size)
        assertEquals(asked.distinct(), asked, "no page is read twice")
        assertEquals(account.rows.keys, staged())
    }

    /** Three changes by other devices while the snapshot is read, which the catch-up then gets one by one. */
    private fun BootstrapScene.editDuringTheSnapshot() {
        api.onSnapshot = { request ->
            if (request.after != null && account.lastRevision == 1L) listOf(NOTES_TASK, CHECKLIST_TASK, BUY).forEach { account.edit(it, "title" to "Late") }
            null
        }
    }

    @Test
    fun theCatchUpGoesOnFromItsOwnPage() = databases.reset {
        editDuringTheSnapshot()
        account.intercept = { request -> if (request.cursor < 2) account.answer(request.copy(limit = 1)) else SyncReply.NoAnswer }
        assertIs<StageOutcome.Failed>(stage())
        assertEquals(StagedSnapshot(1, startRevision = 1, nextKey = null, nextCursor = 2, upTo = 4), download())
        val snapshots = api.snapshots.size

        account.intercept = { null }
        assertEquals(StageOutcome.Complete(moreWaiting = false), stage())
        assertEquals(snapshots, api.snapshots.size, "the snapshot was already complete")
        assertEquals(ChangesRequest(1, 2, 4, 500), account.requests.last())
        assertEquals(listOf(2, 3, 4), listOf(NOTES_TASK, CHECKLIST_TASK, BUY).map { database.stageDao().revisionOf(it) })
    }

    /** What this device sent before an interrupted bootstrap goes on must not look like rows that the account lacks. */
    @Test
    fun aCompleteDownloadAsksAgainForWhatCameSince() = databases.reset {
        stage()
        val task = newKey(SyncEntity.TASK, 1)
        commit(live(task, 0, "title" to "New"))
        assertEquals(StageOutcome.Complete(moreWaiting = false), stage())
        assertTrue(task in staged())
        assertEquals(2L, download()?.nextCursor)
    }

    @Test
    fun changesDuringTheCatchUpAreFetchedToo() = databases.reset {
        editDuringTheSnapshot()
        account.intercept = { request ->
            account.answer(request.copy(limit = 2)).also { if (account.lastRevision == 4L) account.edit(SEND, "title" to "Later") }
        }
        assertEquals(StageOutcome.Complete(moreWaiting = false), stage())
        assertEquals(5, database.stageDao().revisionOf(SEND))
        assertEquals(5L, download()?.nextCursor)
    }

    @Test
    fun devicesThatWriteWithoutAPauseDoNotKeepItFromEnding() = databases.reset {
        editDuringTheSnapshot()
        account.intercept = { request ->
            account.answer(request.copy(limit = 1)).also { listOf(NOTES_TASK, SEND).forEach { row -> account.edit(row, "title" to "Again") } }
        }
        assertEquals(StageOutcome.Complete(moreWaiting = true), stage())
        assertTrue(checkNotNull(download()).isComplete)
    }

    @Test
    fun aGenerationThatChangesBetweenPagesStartsAgain() = databases.reset {
        api.onSnapshot = { null.also { _ -> if (it.after != null && account.generation == 1L) replaceAccount(BUY, SEND) } }
        val reply = problem(stage())
        assertEquals(Triple(409, "resetRequired", 2L), Triple(reply.status, reply.code, reply.dataGeneration))
        assertEquals(emptySet(), staged())
        assertNull(database.stageDao().findStageMeta())

        assertEquals(StageOutcome.Complete(moreWaiting = false), stage())
        assertEquals(account.rows.keys, staged())
        assertEquals(2L, download()?.dataGeneration)
    }

    @Test
    fun aGenerationThatChangesBeforeTheCatchUpStartsAgain() = databases.reset {
        account.intercept = { null.also { if (account.generation == 1L) replaceAccount(BUY) } }
        assertEquals(409, problem(stage()).status)
        assertNull(download())
        assertIs<StageOutcome.Complete>(stage())
        assertTrue(BUY !in staged())
    }

    /** The server would say 409; a page that says it differently is not believed either. */
    @Test
    fun aPageOfAnotherGenerationIsNotStored() = databases.reset {
        api.onSnapshot = { request ->
            if (request.after == null) null
            else (api.answer(request) as SyncReply.Ok).let { SyncReply.Ok(it.value.copy(dataGeneration = 7)) }
        }
        assertEquals(7L, problem(stage()).dataGeneration)
        assertEquals(emptySet(), staged())
    }

    @Test
    fun aStartThatFellOutOfTheHistoryStartsAgain() = databases.reset {
        account.intercept = { null.also { account.lastRevision = 9; account.prunedThrough = 8 } }
        assertEquals(409, problem(stage()).status)
        assertNull(download())
    }

    @Test
    fun anotherAccountsAnswerIsNotStored() = databases.reset {
        api.onSnapshot = { (api.answer(it) as SyncReply.Ok).let { page -> SyncReply.Ok(page.value.copy(accountId = OTHER_ACCOUNT)) } }
        assertEquals(StageOutcome.WrongAccount, stage())
        api.onSnapshot = { SyncReply.Problem(409, "resetRequired", accountId = OTHER_ACCOUNT) }
        assertEquals(StageOutcome.WrongAccount, stage())
        assertEquals(emptySet(), staged())

        api.onSnapshot = { null }
        account.intercept = { (account.answer(it) as SyncReply.Ok).let { page -> SyncReply.Ok(page.value.copy(accountId = OTHER_ACCOUNT)) } }
        assertEquals(StageOutcome.WrongAccount, stage())
        assertEquals(1L, download()?.nextCursor)
        assertNull(download()?.upTo)
    }

    @Test
    fun aPageThatDoesNotMoveOnIsUnreadable() = databases.reset {
        val page = SnapshotPage(ACCOUNT, 1, 1, listOf(account.rows.getValue(CHECKLIST_TASK)), "task:${CHECKLIST_TASK.id}", hasMore = true)
        api.onSnapshot = { SyncReply.Ok(page) }
        assertEquals<StageOutcome>(StageOutcome.Failed(SyncReply.Unreadable), stage(), "the second page ends where the first one did")
        api.onSnapshot = { SyncReply.Ok(page.copy(next = "goal:${CHECKLIST_TASK.id}")) }
        assertEquals<StageOutcome>(StageOutcome.Failed(SyncReply.Unreadable), stage(), "goals come before tasks")
        api.onSnapshot = { SyncReply.Ok(page.copy(next = "widget:1")) }
        assertEquals<StageOutcome>(StageOutcome.Failed(SyncReply.Unreadable), stage())
        assertEquals("task:${CHECKLIST_TASK.id}", download()?.nextKey)
    }

    @Test
    fun aStaleEpochStoresNothing() = databases.reset {
        val before = scene.epoch.value.value
        api.onSnapshot = { null.also { scene.epoch.advance() } }
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(before)) { bootstrapper().run(SESSION, BootstrapReason.RESET) }
        }
        assertEquals(emptySet(), staged())
    }

    @Test
    fun aSessionOfAnotherAccountAsksForNothing() = databases.reset {
        assertEquals(BootstrapOutcome.WrongAccount, bootstrapper().run(SyncSession("synthetic-token", OTHER_ACCOUNT, "x"), BootstrapReason.RESET))
        assertEquals(emptyList(), api.snapshots)
    }

    private suspend fun StageDao.revisionOf(key: RowKey): Int =
        findStagedRows().single { it.id == key.id }.revision.toInt()
}
