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
import app.dayflow.planner.PlannerDestination
import app.dayflow.planner.PlannerMessage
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
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
