package app.dayflow.backup

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.EditorDraftEntity
import app.dayflow.data.GoalRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.reminder.NotificationAccess
import app.dayflow.planner.PlannerDestination
import app.dayflow.planner.PlannerMessage
import app.dayflow.planner.PlannerTab
import app.dayflow.planner.WeekContent
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The planner against a real Room database, the real [RoomBackupStore], the [RestoreCoordinator] and the
 * [BackupController] (plan revision 002 sections 6.5 and 6.6, AC-BR14 to AC-BR17, AC-BR19 to AC-BR21). The restore is
 * held inside its transaction by a [RestoreGate]; the planner's ViewModel runs on a real single-thread dispatcher
 * standing in for the main thread.
 */
@RunWith(RobolectricTestRunner::class)
class PlannerRestoreRaceTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()
    private val coordinator = RestoreCoordinator(epoch.value, clock)
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val io = InMemoryBackupFileIo()
    private val file = BackupFileHandle("content://test/backup.json")
    private val gates = mutableListOf<RestoreGate>()

    @AfterTest
    fun tearDown() {
        gates.forEach { it.release.complete(Unit) }
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    private class Platform : BackupPlatform {
        override val appVersion = BackupAppVersion("test", 1)
        override suspend fun deliveredMarks(): List<DeliveredMark> = emptyList()
        override suspend fun replaceData(
            restoreId: Long,
            restoredDelivered: List<DeliveredMark>,
            commit: suspend () -> Unit,
        ): ReminderSync {
            commit()
            return ReminderSync.Done
        }
        override suspend fun remindersExpected(): Boolean = false
        override fun log(message: String, error: Throwable?) = Unit
    }

    private fun controller(database: DayflowDatabase, gate: RestoreGate): BackupController {
        gates += gate
        return BackupController(
            RoomBackupStore(database, epoch, gate.injector), io, Sha256BackupDigest, Platform(), coordinator, clock,
            Dispatchers.Default,
        )
    }

    private suspend fun loaded(controller: BackupController, snapshot: BackupSnapshot = populatedSnapshot()): LoadOutcome.Loaded {
        io.files[file.value] = BackupCodec.encode(snapshot, testMetadata, Sha256BackupDigest)
        return assertIs<LoadOutcome.Loaded>(controller.load(file))
    }

    private fun withoutDraft() = populatedSnapshot().copy(editorDraft = EditorDraftSection(null, emptyList(), emptyList()))

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T {
        var value = onMain(read)
        while (!predicate(value)) {
            delay(10.milliseconds)
            value = onMain(read)
        }
        return value
    }

    private suspend fun newPlanner(database: DayflowDatabase): WeeklyPlannerViewModel = onMain {
        WeeklyPlannerViewModel(
            TaskRepository(database, clock, epoch = epoch), clock, { TimeZone.UTC },
            RoomEditorDraftStore(database, epoch), CategoryRepository(database, clock, epoch),
            RoomPlannerPreferences(database, epoch), scope,
            goals = GoalRepository(database, clock, epoch), restore = coordinator,
        )
    }

    private suspend fun loadedPlanner(database: DayflowDatabase): WeeklyPlannerViewModel {
        val vm = newPlanner(database)
        awaitOn<WeekContent>({ vm.uiState.content }) { it is WeekContent.Loaded }
        return vm
    }

    /** Creates the pre-restore task "t1" (also in the backup, unfinished) and the planner's original data. */
    private suspend fun seedOriginal(database: DayflowDatabase) {
        assertIs<TaskCreated>(
            TaskRepository(database, clock).createTask(
                TaskDraft(title = "Original", categoryId = TestCategories.WORK_TASKS.id, notes = null, weekStart = thisWeek),
                LocalDate.parse("2026-12-07"),
                TaskId("t1"),
            ),
        )
    }

    private suspend fun storedDraftTitles(database: DayflowDatabase) = database.backupDao().drafts().map { it.title }

    // A start-up draft read that is still running when a restore commits (F001-1)

    /** The backup without the original task "t1" (nor checklist rows that could point at it). */
    private fun withoutT1() = populatedSnapshot().let { snapshot ->
        snapshot.copy(tasks = snapshot.tasks.filterNot { it.id == "t1" }, taskChecklistItems = emptyList())
    }

    private fun staleDraft(id: String, title: String, isNew: Boolean) = EditorDraftEntity(
        targetTaskId = id.takeUnless { isNew }, newTaskId = id.takeIf { isNew }, editorReturn = "week", detailReturn = "week", listId = null,
        tab = "week", viewedWeek = "2026-12-07", title = title, categoryId = "work_tasks", notes = "",
        contentMode = "notes", weekStart = "2026-12-07", dueDate = null, repeatRule = null, weekdays = null,
        reminderAt = null, moreExpanded = false, initialCategoryId = "work_tasks", initialWeekStart = "2026-12-07",
        updatedAt = 4_000,
    )

    /**
     * Stores a draft of [target] on the original data (an edit, or with [isNew] a new task's), starts a planner whose start-up read of it is held after
     * reading ([PausingDraftStore]) and opens the Backup screen.
     */
    private suspend fun plannerHoldingItsStartupRead(
        database: DayflowDatabase,
        target: String,
        title: String,
        heldLoads: Int = 1,
        isNew: Boolean = false,
    ): Pair<WeeklyPlannerViewModel, PausingDraftStore> {
        database.backupDao().insertDrafts(listOf(staleDraft(target, title, isNew)))
        val store = PausingDraftStore(RoomEditorDraftStore(database, epoch), heldLoads)
        val vm = onMain {
            WeeklyPlannerViewModel(
                TaskRepository(database, clock, epoch = epoch), clock, { TimeZone.UTC }, store,
                CategoryRepository(database, clock, epoch), RoomPlannerPreferences(database, epoch), scope,
                goals = GoalRepository(database, clock, epoch), restore = coordinator,
            )
        }
        assertEquals(TaskId(target), store.firstRead.await()?.let { if (isNew) it.newTaskId else it.targetTaskId }, "the start-up read holds the old draft")
        onMain {
            vm.selectTab(PlannerTab.Profile)
            vm.openBackup()
        }
        assertEquals(PlannerDestination.Backup, onMain { vm.uiState.destination })
        return vm to store
    }

    /** Restores [snapshot] at once, or rolls it back, while the planner's read is held. */
    private suspend fun restoreNow(database: DayflowDatabase, snapshot: BackupSnapshot, rollBack: Boolean = false): RestoreOutcome {
        val gate = RestoreGate(rollBack).also { it.release.complete(Unit) }
        val controller = controller(database, gate)
        return controller.restore(loaded(controller, snapshot), { NotificationAccess.Allowed })
    }

    /**
     * Waits for the planner's current draft decision ([WeeklyPlannerViewModel.draftDecision]), then for a clear it
     * launched: queued on the main dispatcher before the decision completed, so it has entered the store after one more
     * main-thread turn. Bounded by [realTime].
     */
    private suspend fun awaitDecision(store: PausingDraftStore, decision: kotlinx.coroutines.Deferred<Unit>) {
        decision.await()
        onMain { }
        if (store.clearEpochs.isNotEmpty()) store.clearFinished.await()
    }

    /** Lets the held start-up read go on and waits until it has decided. */
    private suspend fun resumeTheHeldRead(vm: WeeklyPlannerViewModel, store: PausingDraftStore) {
        val decision = onMain { vm.draftDecision }
        store.resume.complete(Unit)
        awaitDecision(store, decision)
    }

    /** Done, Cancel or Back on the restore's result; waits for the reload it starts. */
    private suspend fun acknowledge(vm: WeeklyPlannerViewModel, store: PausingDraftStore, id: Long) {
        val decision = onMain {
            vm.onRestoreFinished(id)
            vm.draftDecision
        }
        awaitDecision(store, decision)
    }

    // A queued reminder tap and the draft decision (F002, AC-BR17, AC-TF23c)

    /** Taps [id]'s reminder; returns the tap's job, found on the serial main dispatcher (no delay, no polling). */
    private suspend fun queueTap(vm: WeeklyPlannerViewModel, id: TaskId): Job = onMain {
        val running = scope.coroutineContext.job.children.toSet()
        vm.openTaskFromReminder(id)
        scope.coroutineContext.job.children.single { it !in running }
    }

    private suspend fun createTask(database: DayflowDatabase, id: String, title: String) {
        assertIs<TaskCreated>(
            TaskRepository(database, clock).createTask(
                TaskDraft(title = title, categoryId = TestCategories.WORK_TASKS.id, notes = null, weekStart = thisWeek),
                LocalDate.parse("2026-12-07"),
                TaskId(id),
            ),
        )
    }

    @Test
    fun aQueuedTapWaitsForTheRestoredDraftEvenIfStartupFinishesAfterDone() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            // Load 0 is the start-up read, load 1 Done's reload; both are held.
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Original unsaved edit", heldLoads = 2)
            val startupJob = store.jobOf(0).await()
            assertIs<RestoreOutcome.Restored>(restoreNow(database, populatedSnapshot()))
            val saved = storedDraftTitles(database)
            assertEquals(1, saved.size)
            val finished = assertIs<RestoreState.Finished>(coordinator.state.value)

            val tap = queueTap(vm, TaskId("t1"))
            onMain { vm.onRestoreFinished(finished.id) }
            val reloadJob = store.jobOf(1).await()
            val decision = onMain { vm.draftDecision }
            // The start-up read finishes after Done, before the reload has read.
            store.resume.complete(Unit)
            startupJob.join()
            val premature = onMain { decision.isCompleted }
            assertFalse(premature, "the superseded start-up read does not complete the decision")
            val openedEarly = onMain { vm.uiState.detail != null }
            assertFalse(openedEarly, "the queued tap still waits")

            store.resumeOf(1).complete(Unit)
            reloadJob.join()
            decision.await()
            tap.join()
            val state = onMain { vm.uiState }
            val editor = assertNotNull(state.editor)
            assertEquals(saved, storedDraftTitles(database), "the restored draft is retained")
            assertEquals(saved.single(), editor.fields.title)
            assertTrue(editor.isRestored)
            assertTrue(
                !openedEarly && editor.isConfirmingDiscard && state.detail == null,
                "The reminder must wait, then ask before leaving the restored draft (AC-BR17, AC-TF23c)",
            )
            assertEquals(2, store.loads.get(), "the restored draft appeared once: the start-up read and Done's reload")

            val discarded = onMain {
                vm.confirmDiscard()
                vm.uiState
            }
            assertNull(discarded.editor)
            assertEquals(TaskId("t1"), discarded.detail?.taskId, "Discard opens the tapped task")
            assertEquals("Café ☕ meeting — naïve façade", discarded.detail?.task?.title, "the restored task")
        }
    }

    @Test
    fun aQueuedTapWaitsForAStartupReadThatOutlivesACancelledRollback() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            createTask(database, "other", "Another task")
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Original unsaved edit")
            val startupJob = store.jobOf(0).await()
            assertEquals(RestoreOutcome.Failed, restoreNow(database, populatedSnapshot(), rollBack = true))
            val finished = assertIs<RestoreState.Finished>(coordinator.state.value)

            val tap = queueTap(vm, TaskId("other"))
            // Cancel on the failure while the start-up read is still running.
            val decision = onMain {
                vm.onRestoreFinished(finished.id)
                vm.draftDecision
            }
            assertEquals(RestoreState.Idle, coordinator.state.value)
            assertFalse(onMain { decision.isCompleted }, "the running start-up read still owns the decision")
            assertNull(onMain { vm.uiState.detail }, "the tap waits for the draft")

            store.resume.complete(Unit)
            startupJob.join()
            decision.await()
            tap.join()
            val state = onMain { vm.uiState }
            val editor = assertNotNull(state.editor, "the unchanged data still has t1: the draft applies")
            assertEquals("Original unsaved edit", editor.fields.title)
            assertTrue(editor.isConfirmingDiscard, "the tap for another task asks first")
            assertNull(state.detail)
            assertEquals(1, store.loads.get(), "no second read: nothing changed")

            val discarded = onMain {
                vm.confirmDiscard()
                vm.uiState
            }
            assertNull(discarded.editor)
            assertEquals(TaskId("other"), discarded.detail?.taskId, "Discard opens the tapped task")
        }
    }

    @Test
    fun aSecondRestoreAfterTheFirstHoldsItsQueuedTapUntilItsDraftOpened() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val vm = loadedPlanner(database)
            onMain { vm.draftDecision }.await()

            assertIs<RestoreOutcome.Restored>(restoreNow(database, populatedSnapshot()))
            val first = assertIs<RestoreState.Finished>(coordinator.state.value).id
            onMain {
                vm.onRestoreFinished(first)
                vm.draftDecision
            }.await()
            assertEquals("Draft ✏️", onMain { vm.uiState.editor?.fields?.title })
            onMain { vm.confirmDiscard() }

            assertIs<RestoreOutcome.Restored>(restoreNow(database, populatedSnapshot()))
            val second = assertIs<RestoreState.Finished>(coordinator.state.value).id
            assertTrue(second > first)
            val tap = queueTap(vm, TaskId("t1"))
            val decision = onMain {
                vm.onRestoreFinished(second)
                vm.draftDecision
            }
            decision.await()
            tap.join()
            val state = onMain { vm.uiState }
            val editor = assertNotNull(state.editor, "the second restore's draft opened")
            assertEquals("Draft ✏️", editor.fields.title)
            assertTrue(editor.isRestored)
            assertTrue(editor.isConfirmingDiscard, "then the queued tap asks first")
            assertNull(state.detail)

            val discarded = onMain {
                vm.confirmDiscard()
                vm.uiState
            }
            assertEquals(TaskId("t1"), discarded.detail?.taskId, "Discard opens the tapped task")
        }
    }

    @Test
    fun delayedStartupReadMustNotClearTheNewDraft() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Original unsaved edit")
            // The read found "t1"; the backup has no "t1", so finishing the read on the restored data would drop.
            assertIs<RestoreOutcome.Restored>(restoreNow(database, withoutT1()))
            val saved = storedDraftTitles(database)
            assertEquals(listOf("Draft ✏️"), saved)
            assertIs<RestoreState.Finished>(coordinator.state.value)

            resumeTheHeldRead(vm, store)
            val after = storedDraftTitles(database)
            assertEquals(saved, after, "Prior read discarded the new draft")
            assertEquals(emptyList(), store.clearEpochs.toList(), "the read was abandoned before it decided anything")
            assertNull(onMain { vm.uiState.editor })
            assertEquals(PlannerDestination.Backup, onMain { vm.uiState.destination }, "the result shows until Done")
        }
    }

    @Test
    fun aStaleStartupReadOfAReusedTaskIdAppliesNothingAndTheRestoredDraftSurvives() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Original unsaved edit")
            // The backup has its own "t1" with other content: the id exists again after the commit.
            assertIs<RestoreOutcome.Restored>(restoreNow(database, populatedSnapshot()))
            assertEquals("Café ☕ meeting — naïve façade", database.backupDao().tasks().single { it.id == "t1" }.title)

            resumeTheHeldRead(vm, store)
            assertNull(onMain { vm.uiState.editor }, "the old draft is not applied over the restored task")
            assertEquals(listOf("Draft ✏️"), storedDraftTitles(database))
            assertEquals(emptyList(), store.clearEpochs.toList())

            acknowledge(vm, store, assertIs<RestoreState.Finished>(coordinator.state.value).id)
            val editor = assertNotNull(onMain { vm.uiState.editor })
            assertEquals("Draft ✏️", editor.fields.title, "Done opens the restored draft, never the old edit")
        }
    }

    @Test
    fun afterDoneTheRestoredDraftOpensOnceAndAFreshDraftIsKept() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Original unsaved edit")
            assertIs<RestoreOutcome.Restored>(restoreNow(database, withoutT1()))
            resumeTheHeldRead(vm, store)

            acknowledge(vm, store, assertIs<RestoreState.Finished>(coordinator.state.value).id)
            val restored = assertNotNull(onMain { vm.uiState.editor })
            assertEquals("Draft ✏️", restored.fields.title)
            assertTrue(restored.isRestored)
            assertEquals(PlannerDestination.Week, onMain { vm.uiState.destination })

            onMain { vm.confirmDiscard() }
            awaitOn({ vm.uiState.editor }) { it == null }
            // Discard's clear is the store's first: its end is signalled.
            withTimeout(10.seconds) { store.clearFinished.await() }
            assertEquals(emptyList(), storedDraftTitles(database), "Discard cleared the restored draft")
            onMain {
                vm.startNewTask(TestCategories.FITNESS.id)
                vm.updateTitle("Fresh after Done")
                vm.flushDraft()
            }
            withTimeout(10.seconds) { store.savedTitles.first { "Fresh after Done" in it } }
            onMain { }

            assertEquals(2, store.loads.get(), "the start-up read and Done's reload only: the restored draft opened once")
            assertEquals(listOf<Long?>(1L), store.clearEpochs.toList(), "only Discard cleared, on the restored data")
            assertEquals(listOf("Fresh after Done"), storedDraftTitles(database), "no later drop or old write removed it")
            assertEquals("Fresh after Done", onMain { vm.uiState.editor?.fields?.title })
        }
    }

    @Test
    fun aStartupReadAcrossARolledBackRestoreAppliesTheUnchangedDraftAfterCancel() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Original unsaved edit")
            assertEquals(RestoreOutcome.Failed, restoreNow(database, populatedSnapshot(), rollBack = true))
            assertEquals(0, epoch.value.value, "a rollback never advances the epoch")

            resumeTheHeldRead(vm, store)
            // The failure shows: the read is deferred to its acknowledgement, not applied over the Backup screen.
            assertNull(onMain { vm.uiState.editor })
            assertEquals(listOf("Original unsaved edit"), storedDraftTitles(database))

            acknowledge(vm, store, assertIs<RestoreState.Finished>(coordinator.state.value).id)
            assertEquals(RestoreState.Idle, coordinator.state.value)
            val editor = assertNotNull(onMain { vm.uiState.editor }, "the unchanged data still has t1: the draft applies")
            assertEquals("Original unsaved edit", editor.fields.title)
            assertEquals(emptyList(), store.clearEpochs.toList())
        }
    }

    @Test
    fun aStartupReadAcrossARolledBackRestoreDropsAStaleDraftAfterCancel() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val (vm, store) = plannerHoldingItsStartupRead(database, "t1", "Already created", isNew = true)
            assertEquals(RestoreOutcome.Failed, restoreNow(database, populatedSnapshot(), rollBack = true))

            resumeTheHeldRead(vm, store)
            assertEquals(listOf("Already created"), storedDraftTitles(database), "nothing dropped while it shows")

            acknowledge(vm, store, assertIs<RestoreState.Finished>(coordinator.state.value).id)
            assertNull(onMain { vm.uiState.editor })
            assertEquals(listOf<Long?>(0L), store.clearEpochs.toList(), "dropped under the unchanged epoch")
            assertEquals(emptyList(), storedDraftTitles(database), "the unchanged data already has the task: dropped")
        }
    }

    @Test
    fun anOldPlannersPendingDraftWriteIsRejectedAndTheRestoredDraftIsIntact() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val old = loadedPlanner(database)
            onMain {
                old.startNewTask(TestCategories.FITNESS.id)
                old.updateTitle("Typed before the restore")
            }
            val restore = async { controller.restore(loaded(controller), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            // The debounce (400 ms) fires while the restore holds the writer: the draft write waits for it.
            delay(700.milliseconds)
            gate.release.complete(Unit)
            assertIs<RestoreOutcome.Restored>(restore.await())

            awaitOn({ old.uiState.editor }) { it == null }
            delay(500.milliseconds)
            assertEquals(listOf("Draft ✏️"), storedDraftTitles(database), "the restored draft, not the old planner's")
            assertEquals(1, epoch.value.value)
        }
    }

    @Test
    fun aBackupWithoutADraftStaysDraftFreeAfterTheOldPlannersFlush() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val old = loadedPlanner(database)
            onMain {
                old.startNewTask(TestCategories.FITNESS.id)
                old.updateTitle("Typed before the restore")
            }
            val restore = async { controller.restore(loaded(controller, withoutDraft()), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            gate.release.complete(Unit)
            assertIs<RestoreOutcome.Restored>(restore.await())

            onMain { old.flushDraft() }
            awaitOn({ old.uiState.editor }) { it == null }
            delay(500.milliseconds)
            assertEquals(emptyList(), storedDraftTitles(database), "no draft came back from the old planner")
        }
    }

    @Test
    fun anEditOrCompletionLaunchedFromAnOldPlannerAfterTheCommitWritesNothing() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val old = loadedPlanner(database)
            val staleTask = assertNotNull(TaskRepository(database, clock).getTask(TaskId("t1")))
            val restore = async { controller.restore(loaded(controller), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            gate.release.complete(Unit)

            // Holds the main dispatcher until the epoch advanced, so the planner has not adopted it yet when the
            // old planner launches its writes: they carry the old epoch and reach storage after the commit.
            onMain {
                val deadline = System.nanoTime() + 15_000_000_000L
                while (epoch.value.value < 1 && System.nanoTime() < deadline) Thread.sleep(2)
                assertEquals(1, epoch.value.value, "the restore committed")
                old.setCompleted(staleTask, true)
                old.requestDelete(staleTask)
                old.confirmDelete()
            }
            assertIs<RestoreOutcome.Restored>(restore.await())
            delay(700.milliseconds)

            val t1 = database.backupDao().tasks().filter { it.id == "t1" }
            assertEquals(1, t1.size, "the restored task is not deleted by the old planner")
            assertEquals("Café ☕ meeting — naïve façade", t1.single().title)
            assertNull(t1.single().completedAt, "the old planner's completion was not written")
            assertNull(awaitOn({ old.uiState.message }) { true }, "a superseded write shows no error")
        }
    }

    @Test
    fun aPlannerCreatedDuringTheRestoreDoesNotLoadTheOldDraftAndSkipsTheLoadInFinished() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            database.backupDao().insertDrafts(
                listOf(
                    EditorDraftEntity(
                        targetTaskId = null, newTaskId = "old-new", editorReturn = "week", detailReturn = "week",
                        listId = null, tab = "week", viewedWeek = "2026-12-07", title = "Pre-restore draft",
                        categoryId = "work_tasks", notes = "", contentMode = "notes", weekStart = "2026-12-07",
                        dueDate = null, repeatRule = null, weekdays = null, reminderAt = null, moreExpanded = false,
                        initialCategoryId = "work_tasks", initialWeekStart = "2026-12-07", updatedAt = 4_000,
                    ),
                ),
            )
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val restore = async { controller.restore(loaded(controller), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            val during = newPlanner(database)
            delay(400.milliseconds)
            assertNull(onMain { during.uiState.editor }, "the old draft is not loaded while restoring")

            gate.release.complete(Unit)
            val outcome = assertIs<RestoreOutcome.Restored>(restore.await())
            val finished = assertIs<RestoreState.Finished>(coordinator.state.value)
            delay(400.milliseconds)
            assertNull(onMain { during.uiState.editor }, "with the result showing nothing is loaded before Done")
            assertEquals(outcome, finished.outcome)

            onMain { during.onRestoreFinished(finished.id) }
            val editor = assertNotNull(awaitOn({ during.uiState.editor }) { it != null })
            assertEquals("Draft ✏️", editor.fields.title, "Done reopens the restored draft, not the old one")
            assertTrue(editor.isRestored)
            assertEquals(PlannerDestination.Week, onMain { during.uiState.destination })
        }
    }

    @Test
    fun afterDoneTheRestoredDraftReopensExactlyOnceAcrossRecreatedPlanners() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val restore = async { controller.restore(loaded(controller), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            val first = newPlanner(database)
            gate.release.complete(Unit)
            restore.await()
            // The activity is recreated while the result shows: a second planner exists, only it receives Done.
            val second = newPlanner(database)
            delay(400.milliseconds)
            val id = assertIs<RestoreState.Finished>(coordinator.state.value).id

            onMain { second.onRestoreFinished(id) }
            val editor = assertNotNull(awaitOn({ second.uiState.editor }) { it != null })
            assertEquals("Draft ✏️", editor.fields.title)
            assertNull(onMain { first.uiState.editor }, "the planner that did not receive Done opens nothing")

            // Done again (a repeated tap) acknowledges nothing and loads nothing, even with the draft still stored.
            val storedRows = database.backupDao().drafts()
            onMain { second.confirmDiscard() }
            awaitOn({ second.uiState.editor }) { it == null }
            delay(300.milliseconds)
            database.backupDao().insertDrafts(storedRows)
            onMain { second.onRestoreFinished(id) }
            delay(500.milliseconds)
            assertNull(onMain { second.uiState.editor }, "the restored draft reopened once")
            assertEquals(RestoreState.Idle, coordinator.state.value)
        }
    }

    @Test
    fun aFailedRestoreReleasesEverythingKeepsTheOriginalDataAndLetsLaterWritesThrough() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val before = database.tableDump()
            val gate = RestoreGate(rollBack = true)
            val controller = controller(database, gate)
            val vm = loadedPlanner(database)
            onMain {
                vm.startNewTask(TestCategories.FITNESS.id)
                vm.updateTitle("Typed during the failed restore")
            }
            val restore = async { controller.restore(loaded(controller), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            delay(700.milliseconds)
            gate.release.complete(Unit)
            assertEquals(RestoreOutcome.Failed, restore.await())

            assertEquals(0, epoch.value.value, "a rollback never advances the epoch")
            // The pending draft write was never superseded: it lands after the rollback.
            val titles = run {
                var current = storedDraftTitles(database)
                var waited = 0
                while (current.isEmpty() && waited++ < 200) {
                    delay(25.milliseconds)
                    current = storedDraftTitles(database)
                }
                current
            }
            assertEquals(listOf("Typed during the failed restore"), titles)
            assertNotNull(onMain { vm.uiState.editor }, "the open editor is not reset by a failed restore")
            assertEquals(before - "editor_draft" - "editor_draft_items", database.tableDump() - "editor_draft" - "editor_draft_items")

            val finished = assertIs<RestoreState.Finished>(coordinator.state.value)
            onMain { vm.onRestoreFinished(finished.id) }
            assertEquals(RestoreState.Idle, coordinator.state.value)

            val task = assertNotNull(TaskRepository(database, clock).getTask(TaskId("t1")))
            onMain { vm.setCompleted(task, true) }
            var completed = false
            repeat(200) {
                if (!completed) {
                    completed = database.backupDao().tasks().single { it.id == "t1" }.completedAt != null
                    if (!completed) delay(25.milliseconds)
                }
            }
            assertTrue(completed, "a later write goes through")
        }
    }

    @Test
    fun aQueuedReminderTapOpensAfterDoneAndAfterTheRestoredDraftWhichAsksFirst() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val vm = newPlanner(database)
            val restore = async { controller.restore(loaded(controller), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            onMain { vm.openTaskFromReminder(TaskId("t1")) }
            delay(300.milliseconds)
            assertNull(onMain { vm.uiState.detail }, "the tap waits while restoring")
            gate.release.complete(Unit)
            restore.await()
            delay(300.milliseconds)
            assertNull(onMain { vm.uiState.detail }, "the tap waits for Done")

            onMain { vm.onRestoreFinished(assertIs<RestoreState.Finished>(coordinator.state.value).id) }
            val editor = assertNotNull(awaitOn({ vm.uiState.editor }) { it?.isConfirmingDiscard == true })
            assertEquals("Draft ✏️", editor.fields.title, "the restored draft opened first")
            assertNull(onMain { vm.uiState.detail })
        }
    }

    @Test
    fun aQueuedReminderTapOpensTheTaskAfterDoneWhenTheBackupHasNoDraft() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val vm = newPlanner(database)
            val restore = async { controller.restore(loaded(controller, withoutDraft()), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            onMain { vm.openTaskFromReminder(TaskId("t1")) }
            gate.release.complete(Unit)
            restore.await()
            delay(300.milliseconds)
            assertNull(onMain { vm.uiState.detail }, "the tap waits for Done")

            onMain { vm.onRestoreFinished(assertIs<RestoreState.Finished>(coordinator.state.value).id) }
            val detail = assertNotNull(awaitOn({ vm.uiState.detail }) { it != null })
            assertEquals(TaskId("t1"), detail.taskId)
            assertEquals("Café ☕ meeting — naïve façade", detail.task?.title, "the restored task, not the original")
            assertNull(onMain { vm.uiState.editor })
        }
    }

    @Test
    fun aQueuedReminderTapForATaskTheRestoreRemovedShowsTheMissingTaskMessage() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            seedOriginal(database)
            assertIs<TaskCreated>(
                TaskRepository(database, clock).createTask(
                    TaskDraft(title = "Only here", categoryId = TestCategories.WORK_TASKS.id, notes = null, weekStart = thisWeek),
                    LocalDate.parse("2026-12-07"),
                    TaskId("only-before"),
                ),
            )
            val gate = RestoreGate()
            val controller = controller(database, gate)
            val vm = newPlanner(database)
            val restore = async { controller.restore(loaded(controller, withoutDraft()), { app.dayflow.reminder.NotificationAccess.Allowed }) }
            gate.holding.await()
            onMain { vm.openTaskFromReminder(TaskId("only-before")) }
            gate.release.complete(Unit)
            restore.await()
            onMain { vm.onRestoreFinished(assertIs<RestoreState.Finished>(coordinator.state.value).id) }

            val message = awaitOn({ vm.uiState.message }) { it != null }
            assertIs<PlannerMessage.OpenedTaskMissing>(message)
            assertNull(onMain { vm.uiState.detail })
            assertFalse(onMain { vm.uiState.editor != null })
        }
    }
}
