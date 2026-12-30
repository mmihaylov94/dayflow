package app.dayflow.sync.pull

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.sync.ServerRow
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.wire.ChangesPage
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How a pull is downloaded, interrupted and continued, and which answers end it. */
@RunWith(RobolectricTestRunner::class)
class PullStagerTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun PlannerServer.fourRevisions() {
        edit(NOTES_TASK, "title" to "One")
        edit(CHECKLIST_TASK, "title" to "Two")
        edit(GOAL, "name" to "Three")
        commit(gone(BUY, 0))
    }

    private fun PlannerServer.ok(change: (ChangesPage) -> ChangesPage): suspend (ChangesRequest) -> SyncReply<ChangesPage>? =
        { request -> SyncReply.Ok(change((answer(request) as SyncReply.Ok).value)) }

    private val noAnswer = StageOutcome.Failed(SyncReply.NoAnswer)

    @Test
    fun anInterruptionAfterEveryPageContinuesWithTheSameUpTo() = databases.scene {
        server.fourRevisions()
        val before = planner.everything()
        var pages = 0
        repeat(3) {
            server.intercept = { if (server.requests.size == pages + 1) null else SyncReply.NoAnswer }
            assertEquals(noAnswer, device.stage())
            pages = server.requests.size
            assertEquals(before, planner.everything(), "the planner sees nothing of a partial set")
            assertEquals(SEED, device.cursor())
            assertEquals(it + 1, device.staged().size)
        }
        server.intercept = { null }
        assertEquals(StageOutcome.Complete(moreWaiting = false), device.stage())
        assertEquals(before, planner.everything())

        val answered = server.requests.filterIndexed { index, _ -> index % 2 == 0 }
        assertEquals(listOf<Pair<Long, Long?>>(1L to null, 2L to 5L, 3L to 5L, 4L to 5L), answered.map { it.cursor to it.upTo })

        device.apply()
        assertConverged()
        assertEquals(5, device.cursor())
        assertEquals(listOf(emptyList(), emptyList()), device.staging())
    }

    @Test
    fun anInterruptionBeforeTheApplyOnlyAsksWhetherMoreIsWaiting() = databases.scene {
        server.fourRevisions()
        device.stage()
        server.requests.clear()
        assertEquals(StageOutcome.Complete(moreWaiting = false), device.stage())
        assertEquals(listOf(ChangesRequest(1, 5, 5, 1)), server.requests)
        device.apply()
        assertConverged()
    }

    /** The device pushed between the download and the apply. The older staged state must not come back over that change. */
    @Test
    fun aResumedRunAlsoTakesWhatWasCommittedSince() = databases.scene {
        server.edit(NOTES_TASK, "title" to "Theirs")
        device.stage()
        planner.edit(NOTES_TASK, "priority" to "high")
        server.edit(NOTES_TASK, "priority" to "high")
        planner.acknowledge(NOTES_TASK)

        assertEquals(StageOutcome.Complete(moreWaiting = false), device.stage())
        assertEquals(mapOf(NOTES_TASK to 3L), device.staged(), "the newer state replaced the staged one")
        assertEquals(0, device.apply().newEntries)
        assertEquals("Theirs" to "high", planner.value(NOTES_TASK, "title") to planner.value(NOTES_TASK, "priority"))
        assertConverged()
    }

    @Test
    fun aResumedRunGoesOnOnlyOnce() = databases.scene {
        server.edit(NOTES_TASK, "title" to "One")
        device.stage()
        server.edit(NOTES_TASK, "title" to "Two")
        server.edit(CHECKLIST_TASK, "title" to "Two")
        server.intercept = {
            // Another device does not stop.
            if (it.upTo == 4L) server.edit(GOAL, "name" to "Busy")
            null
        }
        assertEquals(StageOutcome.Complete(moreWaiting = true), device.stage())
        assertEquals(mapOf(NOTES_TASK to 3L, CHECKLIST_TASK to 4L), device.staged())
    }

    // Answers that end the run.

    @Test
    fun anAnswerForAnotherAccountIsNotStaged() = databases.scene {
        server.fourRevisions()
        val before = planner.everything()
        server.intercept = server.ok { it.copy(accountId = OTHER_ACCOUNT) }
        assertEquals(StageOutcome.WrongAccount, device.stage())
        server.intercept = { SyncReply.Problem(409, "resetRequired", dataGeneration = 1, accountId = OTHER_ACCOUNT) }
        assertEquals(StageOutcome.WrongAccount, device.stage())
        assertEquals(listOf(emptyList(), emptyList()), device.staging())
        assertEquals(before, planner.everything())
        assertEquals(SEED, device.cursor())
    }

    /** M30: the engine resets, and what is pending waits for the replay. */
    @Test
    fun aChangedGenerationIsReturnedToTheEngine() = databases.scene {
        planner.edit(NOTES_TASK, "title" to "Mine")
        val before = planner.everything()
        server.generation = 2
        val reset = SyncReply.Problem(409, "resetRequired", dataGeneration = 2, accountId = ACCOUNT)
        assertEquals(StageOutcome.Failed(reset), device.stage())
        server.intercept = { server.answer(it.copy(generation = 2)) }
        assertEquals(StageOutcome.Failed(reset), device.stage(), "an answer from another generation is as good as a reset")
        assertEquals(listOf(emptyList(), emptyList()), device.staging())
        assertEquals(before, planner.everything())
    }

    @Test
    fun aProblemKeepsWhatIsStaged() = databases.scene {
        server.fourRevisions()
        val busy = SyncReply.Problem(503, "sync_busy", retryAfterSeconds = 5, reason = "busy")
        server.intercept = { if (server.requests.size == 1) null else busy }
        assertEquals(StageOutcome.Failed(busy), device.stage())
        assertEquals(setOf(NOTES_TASK), device.staged().keys)
    }

    @Test
    fun aCursorThatDoesNotMoveForwardEndsTheRun() = databases.scene {
        server.fourRevisions()
        val wrong = listOf<(ChangesPage) -> ChangesPage>(
            { it.copy(nextCursor = it.nextCursor - 1) },
            { it.copy(nextCursor = 0) },
            { it.copy(nextCursor = it.upTo) },
            { it.copy(nextCursor = it.upTo + 1) },
            { it.copy(hasMore = false, lastRevision = it.upTo) },
            { it.copy(nextCursor = it.upTo, hasMore = false, lastRevision = null) },
        )
        wrong.forEachIndexed { index, change ->
            server.requests.clear()
            server.intercept = server.ok(change)
            assertEquals(StageOutcome.Failed(SyncReply.Unreadable), device.stage(), "answer $index")
            assertEquals(1, server.requests.size)
            assertEquals(listOf(emptyList(), emptyList()), device.staging())
        }
    }

    @Test
    fun aRunWhoseEndMovesIsRefusedInTheMiddle() = databases.scene {
        server.fourRevisions()
        server.intercept = { if (it.upTo == null) null else server.answer(it.copy(upTo = 4)) }
        assertEquals(StageOutcome.Failed(SyncReply.Unreadable), device.stage())
        assertEquals(setOf(NOTES_TASK), device.staged().keys)
    }

    /** Held rows and the snapshot share the staging table, so a pull must not write there. */
    @Test
    fun anUnfinishedSnapshotGoesFirst() = databases.scene {
        device.database.exec("INSERT INTO sync_stage_meta (id, kind, data_generation, start_revision, next_key) VALUES (1, 'snapshot', 3, 7, 'goal:a')")
        val staging = device.staging()
        assertEquals(StageOutcome.Failed(SyncReply.Problem(409, "resetRequired", dataGeneration = 3, accountId = ACCOUNT)), device.stage())
        assertEquals(emptyList(), server.requests)
        assertEquals(staging, device.staging())
    }

    @Test
    fun aRunFromBeforeAReplaceStagesNothing() = databases.scene {
        server.fourRevisions()
        val run = DataEpoch(device.epoch.value.value)
        server.intercept = { if (server.requests.size == 2) device.epoch.advance(); null }
        assertFailsWith<DataSupersededException> { withContext(run) { device.stage() } }
        assertEquals(setOf(NOTES_TASK), device.staged().keys, "only the page before the replace")
    }

    @Test
    fun aStagedRowReadsBackAsItCame() = databases.scene {
        server.edit(NOTES_TASK, "title" to "\"Quotes\" \\ and\nlines", "notes" to "Кирилица 🎉")
        server.commit(gone(ERRANDS, 0), gone(BUY, 0, replacedBy = "other"))
        device.stage()
        assertEquals(server.rows.values.filter { it.revision > SEED }.toSet(), device.database.stageDao().readRows().toSet())
        val row = device.database.stageDao().readRows().single { it.key == NOTES_TASK } as ServerRow.Live
        assertEquals(json("Кирилица 🎉"), row.values["notes"])
        assertNull(device.database.stageDao().findStageMeta()?.nextKey)
    }
}
