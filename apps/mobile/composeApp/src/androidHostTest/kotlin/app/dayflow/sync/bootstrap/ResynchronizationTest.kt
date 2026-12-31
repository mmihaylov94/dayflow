package app.dayflow.sync.bootstrap

import app.dayflow.data.DataEpoch
import app.dayflow.data.DataSupersededException
import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RoomSyncRuntimeStore
import app.dayflow.sync.RowKey
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncEntity.CATEGORY
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.engine.EngineScene
import app.dayflow.sync.engine.engine
import app.dayflow.sync.engine.problem
import app.dayflow.sync.pull.StageOutcome
import app.dayflow.sync.push.BatchLimits
import app.dayflow.sync.push.CHANGED
import app.dayflow.sync.push.THREE
import app.dayflow.sync.push.intent
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.live
import app.dayflow.sync.wire.SyncReply
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Whole resynchronizations: with batches on their way, after lost answers, after the process ended, and as a repair. */
@RunWith(RobolectricTestRunner::class)
class ResynchronizationTest {
    private val databases = TestDatabases()
    private val task = newKey(TASK, 1)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Whoever looks once more before the commit looks at the finished replacement, and can still stop all of it (F1-L1). */
    @Test
    fun theLastStepOfTheTransactionFindsEverythingWritten() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        account.generation++
        val runtime = RoomSyncRuntimeStore(database, scene.epoch)
        withContext(DataEpoch(scene.epoch.value.value)) { runtime.update { it.copy(reset = true) } }
        val before = position()
        val bootstrapper = bootstrapper(runtime = runtime)
        assertIs<StageOutcome.Complete>(bootstrapper.stage(SESSION))
        val rows = staged()
        assertTrue(rows.isNotEmpty())
        suspend fun commit(last: suspend () -> Unit) =
            withContext(DataEpoch(scene.epoch.value.value)) { bootstrapper.commit(SESSION, BootstrapReason.RESET, moreWaiting = false, last = last) }
        assertFailsWith<IllegalStateException> { commit { error("Something was typed") } }
        assertEquals(before to rows, position() to staged())
        assertTrue(runtime.read().reset)

        var looks = 0
        commit {
            looks++
            assertEquals(emptySet(), staged())
            assertEquals(emptyList(), database.rawRows("SELECT * FROM sync_stage_meta"))
            assertEquals(account.generation, position()?.second)
            assertFalse(runtime.read().reset)
        }
        assertEquals(1, looks)
        assertSettles()
    }

    // A reset with changes on their way.

    @Test
    fun severalWaitingBatchesAndAFrozenOneSurviveAReset() = databases.reset {
        val tasks = (1..7).map { newKey(TASK, it) }
        tasks.forEachIndexed { index, key -> planner.create(key, "title" to "Task $index") }
        planner.edit(NOTES_TASK, "title" to "Mine")
        planner.delete(BUY)
        device.freeze(THREE)
        planner.edit(tasks.first(), "title" to "Later")
        account.generation++

        replay()

        assertNull(device.builder.frozen())
        assertEquals(account.generation, position()?.second)
        assertEquals(listOf("Later") + (1..6).map { "Task $it" }, tasks.map { planner.value(it, "title") })
        while (device.pendingTransactions().isNotEmpty()) device.freeze(THREE).let { scene.apply(it, scene.answer(it)) }
        assertSettles()
        assertEquals(json("Later"), scene.onServer(tasks.first(), "title"))
        assertTrue(scene.isDeletedOnServer(BUY))
    }

    /** The server has the create, the device does not know; the edit after it must not be taken for the same create again. */
    @Test
    fun anEditAfterALostAnswerIsAppliedAfterTheReset() = databases.reset {
        planner.create(task, "title" to "Sent")
        scene.answer(device.freeze())
        planner.edit(task, "title" to "Later")
        account.edit(task, "priority" to "high")

        replay()

        assertEquals("Later", planner.value(task, "title"))
        assertSettles()
        assertEquals(json("Later") to json("high"), scene.onServer(task, "title") to scene.onServer(task, "priority"))
        assertEquals(emptyList(), scene.entries())
    }

    @Test
    fun aDeleteAfterALostAnswerIsAppliedAfterTheReset() = databases.reset {
        planner.create(task, "title" to "Sent")
        scene.answer(device.freeze())
        planner.delete(task)
        replay()
        assertNull(planner.row(task))
        assertSettles()
        assertTrue(scene.isDeletedOnServer(task))
    }

    @Test
    fun aDeleteHasTheSameBaseAfterTwoResets() = databases.reset {
        planner.delete(NOTES_TASK)
        val before = planner.pending(NOTES_TASK)
        account.edit(NOTES_TASK, "title" to "Theirs")
        replay()
        replay()
        assertEquals(before, planner.pending(NOTES_TASK))
    }

    // A lost answer to a batch that the server took: its values are this device's own.

    private suspend fun BootstrapScene.assertOwn(key: RowKey, column: String, value: Any?) {
        assertEquals(json(value), json(planner.value(key, column)))
        assertSettles()
        assertEquals(json(value), scene.onServer(key, column))
        assertEquals(emptyList(), scene.entries())
    }

    @Test
    fun aChangeTakenBackAfterALostAnswerIsTakenBack() = databases.reset {
        val before = checkNotNull(planner.value(NOTES_TASK, "title"))
        planner.edit(NOTES_TASK, "title" to "Sent")
        scene.answer(device.freeze())
        planner.edit(NOTES_TASK, "title" to before)
        account.generation++
        replay()
        assertOwn(NOTES_TASK, "title", before)
    }

    @Test
    fun aSecondChangeAfterALostAnswerIsNoConflict() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Sent")
        scene.answer(device.freeze())
        planner.edit(NOTES_TASK, "title" to "Later")
        account.edit(NOTES_TASK, "priority" to "high")
        account.generation++
        replay()
        replay()
        assertOwn(NOTES_TASK, "title", "Later")
        assertEquals("high", planner.value(NOTES_TASK, "priority"))
    }

    /** A unit of several columns: the day comes back, and with it the week. */
    @Test
    fun aDayMovedTwiceAroundALostAnswerIsNoConflict() = databases.reset {
        val (due, week) = planner.value(NOTES_TASK, "due_date") to planner.value(NOTES_TASK, "week_start")
        planner.edit(NOTES_TASK, "due_date" to "2027-01-13", "week_start" to "2027-01-11")
        scene.answer(device.freeze())
        planner.edit(NOTES_TASK, "due_date" to due, "week_start" to week)
        account.generation++
        replay()
        assertOwn(NOTES_TASK, "due_date", due)
    }

    @Test
    fun aTickTakenBackAfterALostAnswerIsTakenBack() = databases.reset {
        planner.edit(SUBTASK, "checked_at" to 1_799_046_000_000L)
        scene.answer(device.freeze())
        planner.edit(SUBTASK, "checked_at" to null)
        account.generation++
        replay()
        assertOwn(SUBTASK, "checked_at", null)
    }

    /** The other device answered to the sent value, and nobody here has seen that. */
    @Test
    fun anotherDevicesLaterValueIsStillAConflict() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Sent")
        scene.answer(device.freeze())
        planner.edit(NOTES_TASK, "title" to "Later")
        account.edit(NOTES_TASK, "title" to "Theirs")
        account.generation++
        replay()
        scene.pushAll()
        val entry = scene.entry()
        assertEquals(ConflictKind.FIELD to "title", entry.kind to entry.unit)
        assertEquals(json("Later") to json("Theirs"), entry.local to entry.server)
        scene.assertConverged()
    }

    private suspend fun BootstrapScene.assertAsked(key: RowKey, local: Any?, server: Any?) {
        account.generation++
        replay()
        scene.pushAll()
        val entry = scene.entry()
        assertEquals(Triple(ConflictKind.FIELD, key, "title"), Triple(entry.kind, entry.key, entry.unit))
        assertEquals(json(local) to json(server), entry.local to entry.server)
        scene.assertConverged()
        planner.assertExports()
    }

    /** What was sent may have been there in between, so the way back is a change of its own. */
    @Test
    fun anotherDevicesValueIsNotTakenSilentlyAfterAChangeWasTakenBack() = databases.reset {
        val before = checkNotNull(planner.value(NOTES_TASK, "title"))
        planner.edit(NOTES_TASK, "title" to "Sent")
        scene.answer(device.freeze())
        planner.edit(NOTES_TASK, "title" to before)
        account.edit(NOTES_TASK, "title" to "Theirs")
        assertAsked(NOTES_TASK, before, "Theirs")
    }

    /** The group between them keeps the two changes apart, so both were sent. */
    @Test
    fun theSameWhenTheWayBackWasSentToo() = databases.reset {
        val before = checkNotNull(planner.value(NOTES_TASK, "title"))
        planner.edit(NOTES_TASK, "title" to "Sent")
        planner.write(intent = intent(GroupKind.EDIT)) {
            edit(NOTES_TASK, "priority" to "high")
            edit(CHECKLIST_TASK, "priority" to "high")
        }
        planner.edit(NOTES_TASK, "title" to before)
        scene.answer(device.freeze())
        account.edit(NOTES_TASK, "title" to "Theirs")
        assertAsked(NOTES_TASK, before, "Theirs")
    }

    @Test
    fun theSameForAGeneratedRow() = databases.reset {
        val occurrence = generatedKey(TASK, 5)
        planner.write(WriteOrigin.GENERATED) { create(occurrence, *slot("2027-01-05"), "title" to "Stretch") }
        planner.edit(occurrence, "title" to "Sent")
        scene.answer(device.freeze())
        planner.edit(occurrence, "title" to "Stretch")
        account.edit(occurrence, "title" to "Theirs")
        assertAsked(occurrence, "Stretch", "Theirs")
    }

    /** The batch never arrived, and nobody else changed the value. */
    @Test
    fun aChangeTakenBackThatNeverArrivedAsksNothing() = databases.reset {
        val before = checkNotNull(planner.value(NOTES_TASK, "title"))
        planner.edit(NOTES_TASK, "title" to "Sent")
        device.freeze()
        planner.edit(NOTES_TASK, "title" to before)
        account.generation++
        replay()
        assertOwn(NOTES_TASK, "title", before)
    }

    /** Only what was sent can be this device's own on the server; a change that just waited cannot. */
    @Test
    fun anEqualValueFromAnotherDeviceDoesNotUndoAWaitingChange() = databases.reset {
        val before = checkNotNull(planner.value(NOTES_TASK, "title"))
        planner.edit(NOTES_TASK, "title" to "Same")
        planner.edit(NOTES_TASK, "title" to before)
        account.edit(NOTES_TASK, "title" to "Same")
        account.generation++
        replay()
        assertOwn(NOTES_TASK, "title", "Same")
    }

    /** A generated row has the values it was generated with as its base, not those it was sent with. */
    @Test
    fun aCreateWithABaseIsComparedWithWhatWasSent() = databases.reset {
        val occurrence = generatedKey(TASK, 5)
        planner.write(WriteOrigin.GENERATED) { create(occurrence, *slot("2027-01-05"), "title" to "Stretch") }
        planner.edit(occurrence, "title" to "Sent", "priority" to "high")
        scene.answer(device.freeze())
        assertEquals(json("Sent"), scene.onServer(occurrence, "title"))
        planner.edit(occurrence, "title" to "Stretch")
        planner.edit(occurrence, "priority" to "low")
        account.generation++
        replay()
        assertOwn(occurrence, "title", "Stretch")
        assertEquals(json("low"), scene.onServer(occurrence, "priority"))
    }

    /** The first change is sent alone and the second inside a group, so they are two operations of one batch. */
    @Test
    fun aGroupBetweenTwoChangesKeepsItsPlace() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "One")
        planner.write(intent = intent(GroupKind.EDIT)) {
            edit(NOTES_TASK, "title" to "Two")
            edit(CHECKLIST_TASK, "title" to "Two too")
        }
        scene.answer(device.freeze())
        planner.edit(NOTES_TASK, "title" to "Three")
        account.generation++
        replay()
        assertOwn(NOTES_TASK, "title", "Three")
        assertEquals(json("Two too"), scene.onServer(CHECKLIST_TASK, "title"))
    }

    // An account that went back to an older state.

    private suspend fun BootstrapScene.endSeries(vararg pieces: Pair<String, Long>) = planner.write(
        intent = intent(GroupKind.SERIES) {
            put("chain", JsonObject(mapOf("id" to json(SERIES.id), "pieces" to JsonObject(pieces.associate { (id, seen) -> id to json(seen) }))))
        },
    ) { edit(SERIES, "until_date" to "2027-02-01") }

    /** The revision that the group had seen never comes again, so the server has to say what became of the chain. */
    @Test
    fun aSeriesChangeDoesNotWaitForARevisionThatIsGone() = databases.reset {
        device.know(SERIES, 1200)
        device.pulledTo(1200)
        endSeries(SERIES.id to 1200L)
        planner.edit(NOTES_TASK, "title" to "Behind it")
        account.generation++

        replay()

        scene.pushAll()
        val entry = scene.entry()
        assertEquals(ConflictKind.SERIES to "chain_changed", entry.kind to entry.code)
        assertNull(planner.value(SERIES, "until_date"))
        assertEquals(json("Behind it"), scene.onServer(NOTES_TASK, "title"))
        scene.assertConverged()
    }

    @Test
    fun aSeriesChangeOnAnAccountThatWentOnIsSentAsItWas() = databases.reset {
        endSeries(SERIES.id to 1L)
        account.edit(NOTES_TASK, "title" to "Theirs")
        account.generation++
        replay()
        assertSettles()
        assertEquals(json("2027-02-01"), scene.onServer(SERIES, "until_date"))
        assertEquals(emptyList(), scene.entries())
    }

    /** This device had seen the row at a revision that the account has not reached again. */
    private suspend fun BootstrapScene.sawLater() {
        device.know(NOTES_TASK, 1200)
        device.pulledTo(1200)
    }

    @Test
    fun aDeleteFromBeforeTheRollbackDoesNotRemoveANewerChange() = databases.reset {
        sawLater()
        planner.delete(NOTES_TASK)
        account.edit(NOTES_TASK, "title" to "Theirs")
        account.generation++
        replay()
        scene.pushAll()
        assertEquals(ConflictKind.NOTICE to CHANGED, scene.entry().let { it.kind to it.code })
        assertEquals("Theirs", planner.value(NOTES_TASK, "title"))
        scene.assertConverged()
    }

    /** By value: the row is as this device knew it, before a change of its own that was never sent. */
    @Test
    fun aDeleteFromBeforeTheRollbackStillRemovesWhatItHadSeen() = databases.reset {
        sawLater()
        planner.edit(NOTES_TASK, "title" to "Mine")
        planner.delete(NOTES_TASK)
        account.generation++
        replay()
        assertSettles()
        assertTrue(scene.isDeletedOnServer(NOTES_TASK))
        assertEquals(emptyList(), scene.entries())
    }

    // Interruptions.

    @Test
    fun aProcessThatEndsAfterAnyPageChangesNothingAndGoesOn() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        account.edit(SEND, "title" to "Theirs")
        val before = planner.everything()
        val pages = account.rows.size
        repeat(pages) { page ->
            var isAnswered = false
            api.onSnapshot = { if (isAnswered) SyncReply.NoAnswer else null.also { isAnswered = true } }
            account.intercept = { SyncReply.NoAnswer }
            assertIs<BootstrapOutcome.Failed>(bootstrap(pageRows = 1), "page $page")
            assertEquals(before, planner.everything(), "page $page")
            assertEquals(page + 1, staged().size)
        }
        account.intercept = { null }
        val asked = api.snapshots.size
        replay()
        assertEquals(asked, api.snapshots.size, "every page was there")
        assertEquals("Mine" to "Theirs", planner.value(NOTES_TASK, "title") to planner.value(SEND, "title"))
        assertSettles()
    }

    @Test
    fun aProcessThatEndsBeforeTheCommitRepeatsOnlyTheCommit() = databases.reset {
        planner.create(task, "title" to "Mine")
        device.freeze()
        account.edit(SEND, "title" to "Theirs")
        val before = planner.everything()
        val epoch = scene.epoch.value.value
        val failing = object : SyncRuntimeStore {
            override suspend fun read() = SyncRuntime()
            override suspend fun update(change: (SyncRuntime) -> SyncRuntime) = error("The process ends here")
        }
        assertFailsWith<IllegalStateException> { bootstrapper(runtime = failing).run(SESSION, BootstrapReason.RESET) }
        assertEquals(before, planner.everything())
        assertNotNull(device.builder.frozen(), "the batch is as it was")
        assertEquals(1L to 1L, position())
        assertEquals(epoch, scene.epoch.value.value)
        val pages = api.snapshots.size

        device.reopen()
        assertIs<BootstrapOutcome.Done>(bootstrap())

        assertEquals(pages, api.snapshots.size)
        assertEquals(2L to 1L, position())
        assertEquals(epoch + 1, scene.epoch.value.value)
        assertEquals(listOf<List<String?>>(listOf("Mine")), database.rawRows("SELECT title FROM tasks WHERE id = '${task.id}'"))
        assertEquals(listOf<List<String?>>(listOf("Theirs")), database.rawRows("SELECT title FROM list_items WHERE id = '${SEND.id}'"))
    }

    @Test
    fun dataReplacedWhileItDownloadsIsNotOverwritten() = databases.reset {
        val epoch = scene.epoch.value.value
        account.intercept = { null.also { scene.epoch.advance() } }
        val before = planner.everything()
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(epoch)) { bootstrapper().run(SESSION, BootstrapReason.RESET) }
        }
        assertEquals(before, planner.everything())
        assertEquals(1L to 1L, position())
        account.intercept = { null }
        replay()
        assertSettles()
    }

    @Test
    fun aWriteThatStartedBeforeTheCommitWritesNothing() = databases.reset {
        val epoch = scene.epoch.value.value
        replay()
        assertFailsWith<DataSupersededException> {
            withContext(DataEpoch(epoch)) { RoomSyncRuntimeStore(database, scene.epoch).update { it.copy(reset = true) } }
        }
    }

    // The repair that this device asks for.

    @Test
    fun aRepairShowsWhatOnlyTheServerHas() = databases.reset {
        account.rows[NOTES_TASK] = live(NOTES_TASK, 1, "title" to "Never pulled")
        scene.runtime.update { it.copy(resync = true) }
        scene.pull()
        assertEquals("Prepare", planner.value(NOTES_TASK, "title"))
        replay(BootstrapReason.REPAIR)
        assertEquals("Never pulled", planner.value(NOTES_TASK, "title"))
        assertEquals(SyncRuntime(), scene.runtime.value)
    }

    @Test
    fun aRepairNeedsTheAnswerToTheFrozenBatchFirst() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Mine")
        device.freeze()
        val before = planner.everything()
        assertFailsWith<IllegalStateException> { bootstrapper().run(SESSION, BootstrapReason.REPAIR) }
        assertEquals(emptyList(), api.snapshots)
        assertEquals(before, planner.everything())
    }

    /** The reference is missing in the account itself. The row waits for a later pull, and no further snapshot is asked for. */
    @Test
    fun aRowWhoseReferenceIsMissingStaysStaged() = databases.reset {
        val lost = newKey(CATEGORY, 9)
        commit(live(task, 0, "title" to "Waits", "category_id" to lost.id))
        scene.runtime.update { it.copy(resync = true) }
        replay(BootstrapReason.REPAIR)
        assertNull(planner.row(task))
        assertEquals(setOf(task), staged())
        assertEquals(SyncRuntime(resyncTried = true), scene.runtime.value)

        commit(live(lost, 0, "name" to "Found", "sort_key" to "a1"))
        scene.pull()
        assertEquals("Waits", planner.value(task, "title"))
        assertEquals(emptySet(), staged())
        assertFalse(scene.runtime.value.resync)
    }

    @Test
    fun aHeldRowIsReleasedByARepair() = databases.reset {
        val step = newKey(TASK_ITEM, 2)
        account.rows[task] = live(task, 1, "content_mode" to "checklist")
        commit(live(step, 0, "task_id" to task.id, "title" to "Held"))
        scene.pull()
        assertEquals(setOf(step), staged(), "its task never came")
        assertTrue(scene.runtime.value.resync)
        replay(BootstrapReason.REPAIR)
        assertEquals("Held", planner.value(step, "title"))
        assertEquals(emptySet(), staged())
        assertEquals(SyncRuntime(), scene.runtime.value)
        assertSettles()
    }

    @Test
    fun aParkedChangeWaitsThroughARepair() = databases.reset {
        planner.edit(NOTES_TASK, "title" to "Refused")
        device.freeze(BatchLimits(maxChanges = 1))
        val id = device.builder.parkFrozen("too_large")
        account.edit(CHECKLIST_TASK, "title" to "Theirs")
        replay(BootstrapReason.REPAIR)
        assertEquals(ConflictKind.INVALID, device.conflicts.find(id)?.kind)
        assertEquals("Refused" to "Theirs", planner.value(NOTES_TASK, "title") to planner.value(CHECKLIST_TASK, "title"))
        assertEquals(1, device.pendingTransactions().size)
    }

    // The engine with the production bootstrap.

    private fun EngineScene.production(): BootstrapScene {
        val bootstrap = BootstrapScene(scene)
        onBootstrap = { bootstrap.bootstrapper(runtime = parts.runtime).run(checkNotNull(session), it) }
        api.onPush = { if (it.generation != scene.account.generation) problem(409, "resetRequired") else null }
        return bootstrap
    }

    @Test
    fun aRunResetsAndThenSendsWhatWaited() = databases.engine {
        val bootstrap = production()
        planner.edit(NOTES_TASK, "title" to "Mine")
        bootstrap.replaceAccount(BUY)

        assertEquals(RunOutcome.COMPLETED, run())

        assertEquals(listOf(BootstrapReason.RESET), bootstraps.toList())
        assertFalse(runtime().reset)
        assertNull(planner.row(BUY))
        assertEquals(2, api.pushes.size, "the refused batch, and a new one with a new ID")
        assertEquals(2, api.pushes.map { it.batchId }.toSet().size)
        assertEquals(json("Mine"), scene.onServer(NOTES_TASK, "title"))
        assertEquals(0, pendingRows())
    }

    @Test
    fun aGenerationThatChangesOnceMoreIsFollowedInTheSameRun() = databases.engine {
        val bootstrap = production()
        bootstrap.api.onSnapshot = { request -> null.also { if (request.after != null && scene.account.generation == 2L) bootstrap.replaceAccount(SEND) } }
        bootstrap.replaceAccount(BUY)
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf(BootstrapReason.RESET, BootstrapReason.RESET), bootstraps.toList())
        assertEquals(3L, bootstrap.position()?.second)
        assertEquals(listOf(null, null), listOf(planner.row(BUY), planner.row(SEND)))
    }

    @Test
    fun aRunRepairsBeforeItSends() = databases.engine {
        production()
        scene.account.rows[SEND] = live(SEND, 1, "title" to "Never pulled")
        parts.runtime.update { it.copy(resync = true) }
        planner.edit(NOTES_TASK, "title" to "Mine")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf(BootstrapReason.REPAIR), bootstraps.toList())
        assertEquals("Never pulled", planner.value(SEND, "title"))
        assertFalse(runtime().resync)
        assertEquals(json("Mine"), scene.onServer(NOTES_TASK, "title"))
    }

    @Test
    fun aRunBootstrapsANewInstallation() = databases.engine {
        val bootstrap = production()
        database.exec("UPDATE sync_state SET binding_state = 'migrating', cursor = NULL, data_generation = NULL")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf(BootstrapReason.FIRST), bootstraps.toList())
        assertEquals("bound", bootstrap.bindingState())
        scene.assertConverged()
    }
}
