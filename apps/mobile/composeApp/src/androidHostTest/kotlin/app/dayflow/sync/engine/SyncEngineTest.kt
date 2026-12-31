package app.dayflow.sync.engine

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.GroupKind
import app.dayflow.data.PlannerWriter
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteIntent
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RunOutcome
import app.dayflow.sync.SyncRuntime
import app.dayflow.sync.SyncSession
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.BootstrapOutcome
import app.dayflow.sync.bootstrap.BootstrapReason
import app.dayflow.sync.pull.ACCOUNT
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.sync.push.ApplyReport
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.wire.SyncReply
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What one run does and in which order, and how runs share the process. The retry policy is in [SyncRetryTest]. */
@RunWith(RobolectricTestRunner::class)
class SyncEngineTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private suspend fun EngineScene.lastSyncedAt() = database.syncStateDao().findPosition()?.lastSyncedAt

    @Test
    fun aRunSendsWhatWaitsAndBringsWhatIsNew() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        scene.account.edit(GOAL, "name" to "Theirs")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals("Theirs", planner.value(GOAL, "name"))
        scene.assertConverged()
        assertEquals(clock.now().toEpochMilliseconds(), lastSyncedAt())
        assertEquals(0, awaitStatus(SyncStatus.Synced(clock.now())).pending)
        assertEquals(1, api.pushes.size)
    }

    // ---- Binding and session ----

    @Test
    fun anInstallationThatIsNotBoundDoesNothing() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        unbind()
        SyncTrigger.entries.forEach { assertSilent(RunOutcome.NOT_BOUND, it) }
        assertEquals(emptyList(), scheduler.calls.filter { it != "edit" }, "no work is planned")
        assertEquals(emptyList(), database.rawRows("SELECT * FROM app_preferences WHERE `key` = 'sync_runtime'"))
        assertNull(lastSyncedAt())
        awaitStatus(SyncStatus.NotSignedIn)
    }

    @Test
    fun withoutASessionEverythingWaits() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        // The count comes from the database a moment later, and the missing session from the run itself, so it could be first.
        awaitStatus(SyncStatus.Pending(1))
        session = null
        assertSilent(RunOutcome.NOT_BOUND, SyncTrigger.START, SyncTrigger.MANUAL)
        assertEquals(1, awaitStatus(SyncStatus.AuthRequired(accountDeleted = false)).pending)
        session = SyncSession("another-token", ACCOUNT, "device-a")
        assertEquals(RunOutcome.COMPLETED, run())
        scene.assertConverged()
    }

    @Test
    fun aSessionOfAnotherAccountSendsNothing() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        session = SyncSession(TOKEN, OTHER_ACCOUNT, "device-a")
        assertSilent(RunOutcome.BLOCKED, SyncTrigger.START, SyncTrigger.MANUAL)
        awaitStatus(SyncStatus.Error)
    }

    @Test
    fun aBindingInProgressBootstrapsFirst() = databases.engine {
        database.exec("UPDATE sync_state SET binding_state = 'migrating' WHERE id = 1")
        onBootstrap = {
            database.exec("UPDATE sync_state SET binding_state = 'bound' WHERE id = 1")
            BootstrapOutcome.Done(ApplyReport(remindersChanged = false, newEntries = 0, resyncRequested = false))
        }
        planner.edit(NOTES_TASK, "title" to "Mine")
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.START))
        assertEquals(listOf(BootstrapReason.FIRST), bootstraps)
        scene.assertConverged()
    }

    // ---- Wrong account ----

    @Test
    fun anAnswerForAnotherAccountStopsWithNothingWritten() {
        val answers = listOf<EngineScene.() -> Unit>(
            { api.onPushed = { SyncReply.Ok(it.copy(accountId = OTHER_ACCOUNT)) } },
            { api.onPush = { problem(500, "internal").copy(accountId = OTHER_ACCOUNT) } },
            { api.onPull = { SyncReply.Ok((scene.account.answer(it) as SyncReply.Ok).value.copy(accountId = OTHER_ACCOUNT)) } },
        )
        answers.forEachIndexed { index, set ->
            databases.engine {
                val isPull = index == 2
                if (isPull) scene.account.edit(GOAL, "name" to "Theirs") else planner.edit(NOTES_TASK, "title" to "Mine")
                // Frozen before the comparison, because the freeze itself writes.
                if (!isPull) scene.device.freeze()
                val before = planner.everything()
                set()
                assertEquals(RunOutcome.BLOCKED, run())
                assertEquals(before, planner.everything())
                assertEquals(1, scene.device.database.syncStateDao().findPosition()?.cursor)
                assertNull(lastSyncedAt())
                awaitStatus(SyncStatus.Error)
                api.onPushed = { null }
                api.onPush = { null }
                api.onPull = { null }
                restart(appVersion = 2)
                advance(100_000.seconds)
                assertSilent(RunOutcome.BLOCKED, *SyncTrigger.entries.toTypedArray())
            }
        }
    }

    // ---- The order of a run ----

    @Test
    fun aLostAnswerIsAskedForAgainWithTheSameBytes() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "First")
        api.onPushed = { SyncReply.NoAnswer }
        assertEquals(RunOutcome.OFFLINE, run())
        val revision = scene.account.lastRevision
        // Later edits do not get into the batch, and neither does a restart change it.
        planner.edit(NOTES_TASK, "title" to "Second")
        restart()
        api.onPushed = { null }
        advance(30.seconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
        val (lost, resent, later) = api.pushes
        assertEquals(lost.batchId, resent.batchId)
        assertEquals(lost.body, resent.body)
        assertNotEquals(lost.batchId, later.batchId)
        assertEquals(revision + 1, scene.account.lastRevision, "the lost batch was committed once")
        assertEquals(emptyList(), scene.entries())
        scene.assertConverged()
        assertEquals("Second", planner.value(NOTES_TASK, "title"))
    }

    @Test
    fun whatArrivesAfterTheLastPageIsPulledAtOnce() = databases.engine {
        var last = "Theirs"
        scene.account.edit(NOTES_TASK, "title" to last)
        api.onPull = { request ->
            val page = (scene.account.answer(request) as SyncReply.Ok).value
            if (api.pulls.size > 2) null
            else {
                last = "Theirs ${api.pulls.size}"
                scene.account.edit(NOTES_TASK, "title" to last)
                SyncReply.Ok(page.copy(lastRevision = scene.account.lastRevision))
            }
        }
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(3, api.pulls.size)
        assertEquals("Theirs 2", planner.value(NOTES_TASK, "title"))
        scene.assertConverged()
    }

    @Test
    fun aServerThatAlwaysHasMoreDoesNotMakeALoop() = databases.engine {
        api.onPull = { request -> SyncReply.Ok((scene.account.answer(request) as SyncReply.Ok).value.copy(lastRevision = 99)) }
        assertEquals(RunOutcome.OFFLINE, run())
        assertEquals(2, api.pulls.size)
        assertEquals(30, waitSeconds())
    }

    @Test
    fun editsDuringARunGoWithIt() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Before")
        var edits = 0
        api.onPush = { if (edits++ == 0) planner.edit(CHECKLIST_TASK, "title" to "During the push"); null }
        api.onPull = { if (edits++ < 3) planner.edit(ERRANDS, "name" to "During the pull"); null }
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf(1, 1, 1), api.pushes.map { it.changeCount })
        assertEquals(0, pendingRows())
        scene.assertConverged()
        assertEquals("During the pull", planner.value(ERRANDS, "name"))
    }

    /** The group knows its series at the revision of this device's own change, which no pull has reached yet. */
    @Test
    fun aGroupThatNeedsAPullGetsOneFirst() = databases.engine {
        planner.edit(SERIES, "title" to "Renamed")
        api.onPush = {
            if (api.pushes.size == 1) {
                planner.write(intent = WriteIntent(GroupKind.SERIES, "series_stop", chainOf = SERIES.id)) { edit(SERIES, "until_date" to "2027-02-01") }
            }
            null
        }
        var pullsBeforeGroup = -1
        api.onPushed = { if (api.pushes.size == 2) pullsBeforeGroup = api.pulls.size; null }
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(1, pullsBeforeGroup)
        val group = Json.parseToJsonElement(api.pushes[1].body).jsonObject.getValue("changes").jsonArray.single().jsonObject
        assertEquals("2", group.getValue("intent").jsonObject.getValue("chainRevision").toString())
        assertEquals(emptyList(), scene.entries())
        scene.assertConverged()
    }

    /** The reconciler's own changes, such as new occurrences, go with the same run. */
    @Test
    fun remindersAreCheckedAfterACommitThatTouchedThem() = databases.engine {
        val checks = CopyOnWriteArrayList<String?>()
        onReminders = {
            checks += planner.value(CHECKLIST_TASK, "reminder_at")
            planner.edit(GOAL, "name" to "From the check")
        }
        scene.account.edit(NOTES_TASK, "title" to "No reminder")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(emptyList(), checks)
        scene.account.edit(CHECKLIST_TASK, "reminder_at" to "2027-01-06T09:00")
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf<String?>("2027-01-06T09:00"), checks)
        assertEquals(0, pendingRows())
        scene.assertConverged()
    }

    // ---- Resynchronization ----

    @Test
    fun aRequestedResynchronizationComesAfterTheFrozenBatchAndBeforeTheNext() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Frozen")
        scene.device.freeze()
        planner.edit(GOAL, "name" to "Waiting")
        parts.runtime.update { it.copy(resync = true) }
        val order = CopyOnWriteArrayList<String>()
        api.onPush = { order += "push"; null }
        val bootstrap = onBootstrap
        onBootstrap = { order += it.name; assertNull(parts.batches.frozen()); bootstrap(it) }
        awaitStatus(SyncStatus.ResetRequired(isRunning = false))
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(listOf("push", "REPAIR", "push"), order.toList())
        scene.assertConverged()
    }

    @Test
    fun aResetIsDoneInTheSameRunAndRememberedUntilItIs() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        api.onPush = { if (bootstraps.isEmpty()) problem(409, "resetRequired") else null }
        val bootstrap = onBootstrap
        onBootstrap = { BootstrapOutcome.Failed(SyncReply.NoAnswer) }
        assertEquals(RunOutcome.OFFLINE, run())
        assertEquals(listOf(BootstrapReason.RESET), bootstraps)
        awaitStatus(SyncStatus.ResetRequired(isRunning = false))

        restart()
        onBootstrap = bootstrap
        advance(30.seconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
        assertEquals(listOf(BootstrapReason.RESET, BootstrapReason.RESET), bootstraps)
        assertEquals(2, api.pushes.size, "the refused batch was not sent again before the reset")
        assertEquals(false, runtime().reset)
        scene.assertConverged()
    }

    @Test
    fun resetsWithoutEndAreALaterRetry() = databases.engine {
        api.onPull = { problem(409, "resetRequired") }
        assertEquals(RunOutcome.OFFLINE, run())
        assertEquals(3, bootstraps.size)
        assertEquals(30, waitSeconds())
        awaitStatus(SyncStatus.ResetRequired(isRunning = false))
    }

    /** Nobody asked for these runs, so only the engine can tell. */
    @Test
    fun aFullUpdateIsRunningOnlyWhileTheEngineWorksOnIt() {
        for (ask in listOf<(SyncRuntime) -> SyncRuntime>({ it.copy(reset = true) }, { it.copy(resync = true) })) {
            databases.engine {
                val running = SyncStatus.ResetRequired(isRunning = true)
                val waiting = SyncStatus.ResetRequired(isRunning = false)
                parts.runtime.update(ask)
                awaitStatus(waiting)
                val bootstrap = onBootstrap
                onBootstrap = { awaitStatus(running); BootstrapOutcome.Failed(SyncReply.NoAnswer) }
                assertEquals(RunOutcome.OFFLINE, run(SyncTrigger.PERIODIC))
                awaitStatus(waiting)

                restart()
                awaitStatus(waiting)
                onBootstrap = { awaitStatus(running); bootstrap(it) }
                advance(30.seconds)
                assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
                awaitStatus(SyncStatus.Synced(clock.now()))
                assertEquals(2, bootstraps.size)
                assertEquals(emptyList(), failures.toList(), "every status came in time")
            }
        }
    }

    @Test
    fun dataReplacedDuringARunRestartsIt() = databases.engine {
        scene.account.edit(NOTES_TASK, "title" to "Theirs")
        api.onPull = { if (api.pulls.size == 1) PlannerWriter(database, epoch).replace { }; null }
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(2, api.pulls.size)
        assertEquals(emptyList(), failures)
        scene.assertConverged()
    }

    // ---- Failures ----

    @Test
    fun anAnswerThatDoesNotFitChangesNothing() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        scene.device.freeze()
        val before = planner.everything()
        api.onPushed = { SyncReply.Ok(it.copy(results = emptyList())) }
        assertEquals(RunOutcome.OFFLINE, run())
        assertEquals(1, api.pushes.size, "it is not asked again at once")
        assertEquals(before, planner.everything())
        advance(30.seconds)
        api.onPushed = { null }
        assertEquals(RunOutcome.COMPLETED, run())
        assertEquals(1, api.pushes.map { it.body }.toSet().size)
        scene.assertConverged()
    }

    @Test
    fun anUnexpectedFailureIsShownWithoutItsTextAndTriedAgain() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Secret title")
        api.onPull = { error("Secret title") }
        assertEquals(RunOutcome.OFFLINE, run())
        assertEquals(listOf("IllegalStateException"), failures.toList())
        awaitStatus(SyncStatus.Error)
        assertEquals(1, scheduler.retries.size)
        api.onPull = { null }
        advance(30.seconds)
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.RETRY))
        awaitStatus(SyncStatus.Synced(clock.now()))
    }

    // ---- Runs in one process ----

    @Test
    fun twoTriggersAtOnceMakeOneRun() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        api.onPush = { sent.complete(Unit); answer.await(); null }
        coroutineScope {
            val first = async(Dispatchers.Default) { run(SyncTrigger.EDIT) }
            sent.await()
            awaitStatus(SyncStatus.Syncing)
            val others = listOf(SyncTrigger.EDIT, SyncTrigger.FOREGROUND, SyncTrigger.PERIODIC, SyncTrigger.START)
                .map { trigger -> async(Dispatchers.Unconfined) { engine.run(trigger) } }
            answer.complete(Unit)
            assertEquals(List(5) { RunOutcome.COMPLETED }, (others + first).map { it.await() })
        }
        assertEquals(1, api.pushes.size)
        assertEquals(1, api.pulls.size)
    }

    /** Sync now also tries what other runs leave, so an automatic run does not stand in for it. They never overlap. */
    @Test
    fun syncNowFollowsAnAutomaticRun() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        api.onPush = { sent.complete(Unit); answer.await(); null }
        coroutineScope {
            val first = async(Dispatchers.Default) { run(SyncTrigger.EDIT) }
            sent.await()
            val asked = List(2) { async(Dispatchers.Unconfined) { engine.run(SyncTrigger.MANUAL) } }
            assertEquals(0, api.pulls.size)
            answer.complete(Unit)
            assertEquals(List(3) { RunOutcome.COMPLETED }, (asked + first).map { it.await() })
        }
        assertEquals(1, api.pushes.size)
        assertEquals(2, api.pulls.size, "one run for the edit and one for both requests")
    }

    @Test
    fun aCallerThatStopsWaitingCancelsNothing() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        api.onPush = { sent.complete(Unit); answer.await(); null }
        coroutineScope {
            val worker = launch(Dispatchers.Default) { engine.run(SyncTrigger.EDIT) }
            sent.await()
            worker.cancelAndJoin()
            answer.complete(Unit)
            awaitStatus(SyncStatus.Synced(clock.now()))
        }
        assertEquals(1, api.pushes.size)
        scene.assertConverged()
    }

    @Test
    fun shutDownEndsARequestThatIsNeverAnswered() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Mine")
        for (isPush in listOf(true, false)) {
            val sent = CompletableDeferred<Unit>()
            val ended = CompletableDeferred<Unit>()
            suspend fun hang(): Nothing = try {
                sent.complete(Unit)
                awaitCancellation()
            } finally {
                ended.complete(Unit)
            }
            api.onPush = { if (isPush) hang() else null }
            api.onPull = { if (!isPush) hang() else null }
            coroutineScope {
                val active = async(Dispatchers.Default) { engine.run(SyncTrigger.EDIT) }
                sent.await()
                val queued = async(Dispatchers.Unconfined) { engine.run(SyncTrigger.MANUAL) }
                val result = engine.shutDown {
                    assertTrue(ended.isCompleted, "the request is over before the block runs")
                    assertEquals(RunOutcome.CANCELLED, engine.run(SyncTrigger.MANUAL), "a new run is refused")
                    "done"
                }
                assertEquals("done", result)
                assertEquals(RunOutcome.CANCELLED, active.await())
                assertEquals(RunOutcome.CANCELLED, queued.await())
            }
            assertEquals(0, runtime().attempt, "it was no failure")
        }
        api.onPush = { null }
        api.onPull = { null }
        assertEquals(RunOutcome.COMPLETED, run(), "runs are accepted again")
        assertEquals(1, api.pushes.map { it.batchId }.toSet().size)
        scene.assertConverged()
    }

    @Test
    fun runsAreAcceptedAgainAfterAShutDownThatFailed() = databases.engine {
        assertEquals("stop", runCatching { engine.shutDown { error("stop") } }.exceptionOrNull()?.message)
        assertEquals(RunOutcome.COMPLETED, run())
    }

    // ---- Status and schedule ----

    @Test
    fun theCountsAreRowsAndOpenEntries() = databases.engine {
        assertEquals(RunOutcome.COMPLETED, run())
        awaitStatus(SyncStatus.Synced(clock.now()))
        planner.write { edit(NOTES_TASK, "title" to "A", "priority" to "high") }
        planner.edit(NOTES_TASK, "title" to "B")
        planner.edit(GOAL, "name" to "C")
        assertTrue(planner.pending(NOTES_TASK).size >= 3)
        awaitStatus(SyncStatus.Pending(2))
        database.exec("INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at) VALUES ('one', 'notice', 'task', 'a', 1)")
        assertEquals(1, awaitOverview { it.conflicts > 0 }.conflicts)
        // Not a change of the planner, though it moves the transaction counter.
        PlannerWriter(database, DataEpochCounter()).write { database.preferencesDao().putValue("show_completed", "false") }
        assertEquals(2, awaitOverview { true }.pending)
    }

    @Test
    fun onlyACapturedChangePlansARun() = databases.engine {
        planner.edit(NOTES_TASK, "title" to "Before the start")
        restart()
        assertEquals(RunOutcome.COMPLETED, run(SyncTrigger.START))
        assertEquals(1, scheduler.calls.count { it == "start" })
        // The watch has started when it reports an edit.
        var edits = 0
        while ("edit" !in scheduler.calls) {
            planner.edit(NOTES_TASK, "title" to "Edit ${edits++}")
            delay(50)
        }
        scheduler.calls.clear()
        assertEquals(RunOutcome.COMPLETED, run())
        scene.account.edit(GOAL, "name" to "Theirs")
        assertEquals(RunOutcome.COMPLETED, run())
        delay(300)
        assertEquals(emptyList(), scheduler.calls.toList(), "neither a pull nor an acknowledgment is an edit, and the hourly run is planned once")
        assertNotNull(lastSyncedAt())
    }
}
