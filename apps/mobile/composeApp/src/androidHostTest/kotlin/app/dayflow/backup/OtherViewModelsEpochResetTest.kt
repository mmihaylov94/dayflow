package app.dayflow.backup

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListEntity
import app.dayflow.data.ListRepository
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.ui.GoalDetailState
import app.dayflow.goals.ui.GoalListState
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.lists.ListId
import app.dayflow.lists.ui.ListsScreen
import app.dayflow.lists.ui.ImportCandidatesState
import app.dayflow.lists.ui.ListDetailState
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.planner.CategoriesViewModel
import app.dayflow.planner.CategoryDialog
import app.dayflow.planner.selectColor
import app.dayflow.planner.selectIcon
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.task.paint
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
 * Lists, Goals and Categories on a real database across a restore (plan revision 002 section 6.6, AC-BR20): their
 * transient state (open list, import selection, link sheet, form, dialogs, a delete impact confirmed against the old
 * data) is reset when the data epoch changes, and a write they launched under the old epoch that reaches storage after
 * the commit writes nothing.
 */
@RunWith(RobolectricTestRunner::class)
class OtherViewModelsEpochResetTest {
    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    private val epoch = DataEpochCounter()
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val gates = mutableListOf<RestoreGate>()

    @AfterTest
    fun tearDown() {
        gates.forEach { it.release.complete(Unit) }
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        databases.closeAndDeleteAll()
    }

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T {
        var value = onMain(read)
        while (!predicate(value)) {
            delay(10.milliseconds)
            value = onMain(read)
        }
        return value
    }

    private fun gate(rollBack: Boolean = false) = RestoreGate(rollBack).also { gates += it }

    private suspend fun restoreNow(database: DayflowDatabase) {
        RoomBackupStore(database, epoch).replaceAll(populatedSnapshot(), 1L)
    }

    private suspend fun createTask(database: DayflowDatabase, id: String, category: app.dayflow.task.CategoryId = TestCategories.WORK_TASKS.id): Task =
        assertIs<TaskCreated>(
            TaskRepository(database, clock, epoch = epoch).createTask(
                TaskDraft(title = "Original $id", categoryId = category, notes = null, weekStart = thisWeek),
                LocalDate.parse("2026-12-07"),
                TaskId(id),
            ),
        ).task

    private fun lists(database: DayflowDatabase) = ListRepository(database, clock, epoch = epoch)

    private suspend fun newLists(database: DayflowDatabase) = onMain {
        ListsViewModel(
            lists(database), clock, { TimeZone.UTC }, CategoryRepository(database, clock, epoch), scope, epoch.value,
        )
    }

    private suspend fun openOriginalListWithImport(database: DayflowDatabase, task: Task): ListsViewModel {
        database.backupDao().insertLists(listOf(ListEntity("l1", "Original list", "list", 1_000, 2_000)))
        val vm = newLists(database)
        awaitOn({ vm.uiState.lists }) { it !is app.dayflow.lists.ui.ListsOverviewState.Loading }
        onMain { vm.openList(ListId("l1")) }
        awaitOn({ vm.uiState.detail }) { it is ListDetailState.Loaded }
        onMain { vm.openImport() }
        awaitOn({ vm.uiState.importCandidates }) { it is ImportCandidatesState.Loaded }
        onMain { vm.toggleImportSelection(task) }
        assertEquals(setOf(task.id), onMain { vm.uiState.importSelection })
        return vm
    }

    @Test
    fun listsResetsTheOpenListAndImportSelectionOnAnEpochChange() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val task = createTask(database, "t1")
            val vm = openOriginalListWithImport(database, task)
            assertTrue(onMain { vm.uiState.screen } is ListsScreen.Import, "the import of the old list is open")

            restoreNow(database)

            val state = awaitOn({ vm.uiState }) { it.screen == ListsScreen.Overview }
            assertTrue(state.importSelection.isEmpty(), "the import selection pointed at the old data")
            assertNull(state.newList)
            assertNull(state.message)
            assertEquals(false, state.isImporting)
                        val overview = awaitOn({ vm.uiState.lists }) { lists ->
                lists is app.dayflow.lists.ui.ListsOverviewState.Loaded && lists.lists.any { it.list.name == "List l1" }
            }
            assertEquals(
                setOf("l1", "l2"),
                (overview as app.dayflow.lists.ui.ListsOverviewState.Loaded).lists.map { it.list.id.value }.toSet(),
                "the overview shows the restored lists",
            )
        }
    }

    @Test
    fun aStaleListsImportWritesNothing() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val task = createTask(database, "t1")
            val vm = openOriginalListWithImport(database, task)
            val restoreGate = gate()
            val restore = async { RoomBackupStore(database, epoch, restoreGate.injector).replaceAll(populatedSnapshot(), 1L) }
            restoreGate.holding.await()
            onMain { vm.confirmImport() }
            delay(200.milliseconds)
            restoreGate.release.complete(Unit)
            restore.await()

            val state = awaitOn({ vm.uiState }) { it.screen == ListsScreen.Overview && !it.isImporting }
            assertNull(state.message, "a superseded write shows no error")
            delay(300.milliseconds)
            assertEquals(
                setOf("li1", "li2"),
                database.backupDao().listItems().map { it.id }.toSet(),
                "the old import added nothing to the restored list",
            )
        }
    }

    private suspend fun newGoals(database: DayflowDatabase) = onMain { GoalsViewModel(GoalRepository(database, clock, epoch), scope, epoch.value) }

    @Test
    fun goalsResetsTheOpenGoalLinkSheetAndFormOnAnEpochChange() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            GoalRepository(database, clock, epoch).createGoal(GoalDraft("Original goal", GoalKind.LINKED_TASKS, "3"), GoalId("orig"))
            val vm = newGoals(database)
            awaitOn({ vm.uiState.goals }) { it is GoalListState.Loaded }
            onMain { vm.openGoal(GoalId("orig")) }
            awaitOn({ vm.uiState.detail }) { it is GoalDetailState.Loaded }
            onMain {
                vm.openPicker()
                vm.startNewGoal()
                vm.updateName("Typed before the restore")
            }
            assertNotNull(onMain { vm.uiState.picker })
            assertNotNull(onMain { vm.uiState.form })

            restoreNow(database)

            val state = awaitOn({ vm.uiState }) { it.openGoalId == null }
            assertNull(state.picker)
            assertNull(state.form)
            assertNull(state.deleteConfirmation)
            assertNull(state.message)
            assertTrue(state.pendingLinks.isEmpty())
            val loaded = awaitOn({ vm.uiState.goals }) { list ->
                list is GoalListState.Loaded && list.goals.map { it.goal.id.value }.toSet() == setOf("g1", "g2")
            }
            assertIs<GoalListState.Loaded>(loaded)
        }
    }

    @Test
    fun aStaleGoalLinkWritesNothing() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            GoalRepository(database, clock, epoch).createGoal(GoalDraft("Original goal", GoalKind.LINKED_TASKS, "3"), GoalId("g1"))
            val task = createTask(database, "t3")
            val vm = newGoals(database)
            awaitOn({ vm.uiState.goals }) { it is GoalListState.Loaded }
            onMain { vm.openGoal(GoalId("g1")) }
            awaitOn({ vm.uiState.detail }) { it is GoalDetailState.Loaded }
            onMain { vm.openPicker() }
            val restoreGate = gate()
            val restore = async { RoomBackupStore(database, epoch, restoreGate.injector).replaceAll(populatedSnapshot(), 1L) }
            restoreGate.holding.await()
            onMain { vm.requestLink(task) }
            delay(200.milliseconds)
            restoreGate.release.complete(Unit)
            restore.await()

            val state = awaitOn({ vm.uiState }) { it.openGoalId == null && it.pendingLinks.isEmpty() }
            assertNull(state.message, "a superseded write shows no error")
            delay(300.milliseconds)
            val t3 = database.backupDao().tasks().single { it.id == "t3" }
            assertNull(t3.goalId, "the old link was not written to the restored task")
            assertEquals(listOf("t1"), database.backupDao().tasks().filter { it.goalId != null }.map { it.id })
        }
    }

    private suspend fun newCategories(database: DayflowDatabase) =
        onMain { CategoriesViewModel(CategoryRepository(database, clock, epoch), scope, epoch.value) }

    @Test
    fun categoriesResetsDialogsAndAConfirmedDeleteImpactOnAnEpochChange() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            createTask(database, "orig-fit", TestCategories.FITNESS.id)
            val vm = newCategories(database)
            awaitOn({ vm.uiState.categories }) { it != null }
            onMain { vm.requestDelete(TestCategories.FITNESS.id) }
            val dialog = awaitOn({ vm.uiState.dialog }) { it is CategoryDialog.Delete }
            assertTrue((dialog as CategoryDialog.Delete).usage.isUsed, "confirmed against the old data: one task uses it")
            onMain { vm.selectReplacement(TestCategories.RANDOM.id) }

            restoreNow(database)

            val state = awaitOn({ vm.uiState }) { it.dialog == null }
            assertNull(state.message)
            assertNull(state.announcement)
            val names = awaitOn({ vm.uiState.categories }) { list -> list?.any { it.name == "Работа" } == true }
            assertTrue(names!!.any { it.id == TestCategories.FITNESS.id }, "the restored catalog shows")
        }
    }

    /** V2.1 (D-187): an open category editor belongs to the old data, so a committed restore closes it. */
    @Test
    fun categoriesResetsAnOpenEditorOnAnEpochChange() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val vm = newCategories(database)
            awaitOn({ vm.uiState.categories }) { it != null }
            onMain {
                vm.startRename(TestCategories.FITNESS.id)
                vm.updateName("Gym")
            }
            awaitOn({ vm.uiState.editor }) { it?.name == "Gym" }

            restoreNow(database)

            val state = awaitOn({ vm.uiState }) { it.editor == null }
            assertNull(state.dialog)
            assertNull(state.message)
        }
    }

    @Test
    fun aStaleCategoryDeleteWritesNothing() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val vm = newCategories(database)
            awaitOn({ vm.uiState.categories }) { it != null }
            onMain { vm.requestDelete(TestCategories.FITNESS.id) }
            val dialog = awaitOn({ vm.uiState.dialog }) { it is CategoryDialog.Delete }
            assertEquals(false, (dialog as CategoryDialog.Delete).usage.isUsed, "an unused category deletes without a replacement")
            val restoreGate = gate()
            val restore = async { RoomBackupStore(database, epoch, restoreGate.injector).replaceAll(populatedSnapshot(), 1L) }
            restoreGate.holding.await()
            onMain { vm.confirmDelete() }
            delay(200.milliseconds)
            restoreGate.release.complete(Unit)
            restore.await()

            val state = awaitOn({ vm.uiState }) { it.dialog == null }
            assertNull(state.message, "a superseded write shows no error")
            delay(300.milliseconds)
            assertTrue(
                database.backupDao().categories().any { it.id == TestCategories.FITNESS.id.value },
                "the old delete did not remove the restored category",
            )
        }
    }

    /** AC3.8: an Edit (name, icon and color) saved while a restore commits is superseded and writes nothing. */
    @Test
    fun aStaleCategoryEditWritesNothing() = runTest(timeout = 30.seconds) {
        realTime {
            val database = databases.open(databases.newName())
            val vm = newCategories(database)
            awaitOn({ vm.uiState.categories }) { it != null }
            onMain {
                vm.startRename(TestCategories.FITNESS.id)
                vm.updateName("Gym")
                vm.selectIcon(app.dayflow.task.CategoryIcon.LABEL)
                vm.selectColor(app.dayflow.task.CategoryColor.CORAL.paint)
            }
            val restoreGate = gate()
            val restore = async { RoomBackupStore(database, epoch, restoreGate.injector).replaceAll(populatedSnapshot(), 1L) }
            restoreGate.holding.await()
            onMain { vm.save() }
            delay(200.milliseconds)
            restoreGate.release.complete(Unit)
            restore.await()

            // The restore's data-epoch reset closes the editor (V2.1: it is no longer a dialog).
            val state = awaitOn({ vm.uiState }) { it.editor == null && it.dialog == null }
            assertNull(state.message, "a superseded write shows no error")
            delay(300.milliseconds)
            val fitness = database.backupDao().categories().single { it.id == TestCategories.FITNESS.id.value }
            assertEquals(Triple("Fitness", "fitness_center", "plum"), Triple(fitness.name, fitness.icon, fitness.color), "the restored row stays")
        }
    }
}
