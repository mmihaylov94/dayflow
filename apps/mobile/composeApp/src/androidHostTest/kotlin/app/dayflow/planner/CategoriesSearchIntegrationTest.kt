package app.dayflow.planner

import app.dayflow.data.CategoryRepository
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.data.RoomEditorDraftStore
import app.dayflow.data.RoomPlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.rawRows
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.task.CompletionFilter
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
 * The V2 section 3 acceptance scenario on real storage with the real view models: a populated category with a repeating
 * series and an unsaved draft is renamed, reordered and then deleted with a replacement; after a restart (new storage on
 * the same file) the groups, counts, new occurrences, search results, collapse and Show completed are all as left.
 */
@RunWith(RobolectricTestRunner::class)
class CategoriesSearchIntegrationTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scopes = mutableListOf<CoroutineScope>()
    private val fitness = CategoryId("fitness")
    private val events = CategoryId("events")

    @AfterTest
    fun tearDown() {
        runBlocking { scopes.forEach { it.coroutineContext.job.cancelAndJoin() } }
        databases.closeAndDeleteAll()
    }

    /** One process's worth of storage and view models over the file [name]. */
    private inner class Stack(val name: String) {
        val database: DayflowDatabase = databases.open(name)
        val tasks = TaskRepository(database, clock)
        val categories = CategoryRepository(database, clock)
        val preferences = RoomPlannerPreferences(database)
        val drafts = RoomEditorDraftStore(database)
        private val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        val planner: WeeklyPlannerViewModel = build { WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, categories, preferences, scope) }
        val search: TaskSearchViewModel = build { TaskSearchViewModel(tasks, categories, preferences, scope) }
        val manage: CategoriesViewModel = build { CategoriesViewModel(categories, scope) }

        private fun <T> build(block: () -> T): T = runBlocking(main) { block() }

        fun stop() {
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
            scopes -= scope
            databases.close(database)
        }
    }

    private suspend fun <T> onMain(action: () -> T): T = withContext(main) { action() }

    private suspend fun <T> awaitOn(read: () -> T, predicate: (T) -> Boolean): T = withContext(Dispatchers.Default) {
        withTimeout(8.seconds) {
            var value = onMain(read)
            while (!predicate(value)) {
                delay(10.milliseconds)
                value = onMain(read)
            }
            value
        }
    }

    private suspend fun Stack.loadedPlanner() = awaitOn({ planner.uiState }) {
        it.content is WeekContent.Loaded && it.categories.isNotEmpty() && it.dueOverview !is DueOverviewState.Hidden
    }

    private suspend fun Stack.catalog(): List<Category> = awaitOn({ manage.uiState.categories }) { it != null }!!

    private fun WeeklyPlannerUiState.headers() = plannerRows().filterIsInstance<PlannerRow.Header>()

    private fun WeeklyPlannerUiState.groupOf(id: CategoryId) = (content as WeekContent.Loaded).groups.single { it.category.id == id }

    private suspend fun Stack.create(draft: TaskDraft): Task =
        assertIs<TaskCreated>(tasks.createTask(draft, clock.today(), TaskId.random())).task

    private fun draft(title: String, due: String?, repeat: RepeatRule? = null, notes: String? = null) = TaskDraft(
        title = title,
        categoryId = fitness,
        notes = notes,
        weekStart = thisWeek,
        dueDate = due?.let(LocalDate::parse),
        repeat = repeat?.let(::RepeatSchedule),
    )

    private fun unsavedDraft(category: CategoryId) = EditorDraft(
        targetTaskId = null,
        newTaskId = TaskId.random(),
        editorReturn = EditorReturn.WEEK,
        detailReturn = null,
        listId = null,
        tab = EditorDraftTab.WEEK,
        viewedWeek = thisWeek,
        title = "Half typed",
        category = category,
        notes = "unsaved",
        contentMode = TaskContentMode.NOTES,
        weekStart = thisWeek,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = category,
        initialWeekStart = thisWeek,
        updatedAt = Instant.fromEpochMilliseconds(1_795_000_000_900),
        items = emptyList(),
    )

    /**
     * Renames category [id] to [name], or creates [name] when [id] is null, through the Categories dialog, and returns
     * once the write is visible in the catalog. `startRename` does nothing until the view model's catalog has loaded,
     * so the catalog is awaited first and the open Edit dialog is checked before typing; otherwise a late catalog under
     * load skipped the rename while the dialog-closed wait passed at once.
     */
    private suspend fun Stack.saveCategory(id: CategoryId?, name: String) {
        catalog()
        onMain { if (id == null) manage.startCreate() else manage.startRename(id) }
        awaitOn({ manage.uiState.dialog }) { it is CategoryDialog.Edit && it.id == id }
        onMain { manage.updateName(name); manage.save() }
        awaitOn({ manage.uiState.dialog }) { it == null }
        awaitOn({ manage.uiState.categories }) { c -> c?.any { it.name == name && (id == null || it.id == id) } == true }
    }

    @Test
    fun renameReorderReassignAndRestartKeepEverythingConsistent() = runTest {
        val name = databases.newName()
        var s = Stack(name)
        val run = s.create(draft("Run 5k", due = "2026-12-09"))
        val swim = s.create(draft("Swim", due = "2026-12-08"))
        assertIs<app.dayflow.task.TaskUpdated>(s.tasks.completeTask(swim.id))
        val stretch = s.create(draft("Stretch", due = "2026-12-09", repeat = RepeatRule.DAILY))
        s.drafts.save(unsavedDraft(fitness))
        val seriesId = assertNotNull(stretch.occurrence).seriesId.value
        s.loadedPlanner()

        // Rename, reorder and create through Categories.
        s.saveCategory(fitness, "Gym")
        onMain { s.manage.move(fitness, 0) }
        awaitOn({ s.manage.uiState.categories?.first() }) { it?.id == fitness }
        s.saveCategory(null, "Garden")
        val garden = awaitOn({ s.manage.uiState.categories }) { c -> c?.any { it.name == "Garden" } == true }!!.single { it.name == "Garden" }
        assertEquals(listOf("Gym", "Work Tasks", "Personal Development", "Events", "Shopping", "Random", "Garden"), s.catalog().map { it.name })
        val renamed = s.loadedPlanner().let { awaitOn({ s.planner.uiState }) { st -> st.headers().firstOrNull()?.category?.name == "Gym" } }
        assertEquals(setOf("Run 5k", "Swim", "Stretch"), renamed.groupOf(fitness).tasks.map { it.title }.toSet().intersect(setOf("Run 5k", "Swim", "Stretch")))

        // Collapse Gym and Events, hide completed.
        onMain { s.planner.toggleCategory(fitness); s.planner.toggleCategory(events); s.planner.toggleShowCompleted() }
        awaitOn({ s.planner.uiState }) { !it.showCompleted && it.collapsedCategories == setOf(fitness, events) }

        // Delete Gym with Garden as the replacement: tasks, series and the draft all move.
        onMain { s.manage.requestDelete(fitness) }
        val dialog = awaitOn({ s.manage.uiState.dialog }) { it is CategoryDialog.Delete } as CategoryDialog.Delete
        assertTrue(dialog.usage.tasks >= 3, "tasks of the category: ${dialog.usage}")
        assertEquals(1, dialog.usage.completedTasks)
        assertEquals(1, dialog.usage.series)
        assertEquals(1, dialog.usage.drafts)
        onMain { s.manage.selectReplacement(garden.id); s.manage.confirmDelete() }
        awaitOn({ s.manage.uiState.dialog }) { it == null }
        val after = awaitOn({ s.planner.uiState }) { st -> st.headers().none { it.category.id == fitness } && st.collapsedCategories == setOf(events) }
        assertTrue(after.isExpanded(garden.id), "the new category's group is expanded")
        assertEquals(setOf(events), after.collapsedCategories, "the deleted category's collapse is gone")
        s.stop()

        // Restart: new storage on the same file.
        s = Stack(name)
        s.loadedPlanner()
        // Show completed and the collapsed categories are each observed apart from the week and start at their defaults
        // (shown, all expanded), so the state is read only once both stored choices have applied (the stored collapse
        // set is not empty: Events); an earlier snapshot could still show the completed row, or every header expanded.
        val restarted = awaitOn({ s.planner.uiState }) {
            it.content is WeekContent.Loaded && !it.showCompleted && it.collapsedCategories.isNotEmpty()
        }
        assertEquals(
            listOf("Work Tasks", "Personal Development", "Events", "Shopping", "Random", "Garden"),
            restarted.headers().map { it.category.name },
        )
        val gardenHeader = restarted.headers().single { it.category.id == garden.id }
        assertTrue(gardenHeader.isExpanded, "the replacement is expanded in the fully restored state")
        val eventsHeader = restarted.headers().single { it.category.id == events }
        assertFalse(eventsHeader.isExpanded, "the restored collapse applies in that state")
        assertEquals(setOf(events), restarted.collapsedCategories)
        assertEquals(setOf(events), awaitOn({ s.planner.uiState.collapsedCategories }) { c -> c.isNotEmpty() })
        val gardenTasks = restarted.groupOf(garden.id).tasks
        assertTrue(gardenTasks.any { it.id == run.id } && gardenTasks.any { it.id == swim.id } && gardenTasks.any { it.id == stretch.id })
        val rows = restarted.plannerRows()
        assertNotNull(rows.rowIndexOf(run.id), "an unfinished row shows")
        assertEquals(null, rows.rowIndexOf(swim.id), "the completed row is hidden: Show completed persisted")
        assertEquals(gardenTasks.count { it.isCompleted }, gardenHeader.completedCount, "counts still include the hidden row")
        assertEquals(gardenTasks.size, gardenHeader.totalCount)
        assertEquals(
            "garden",
            s.database.rawRows("SELECT name_key FROM categories WHERE id = '${garden.id.value}'").single().single(),
        )

        // The series generates its new occurrences into the replacement.
        s.tasks.prepareOccurrences(LocalDate.parse("2026-12-09"), LocalDate.parse("2026-12-23"))
        val seriesRows = s.database.rawRows("SELECT category_id FROM tasks WHERE series_id = '$seriesId'").map { it.single() }
        assertTrue(seriesRows.size > 2, "later occurrences exist: $seriesRows")
        assertEquals(setOf(garden.id.value), seriesRows.toSet())
        assertEquals(listOf(garden.id.value), s.database.rawRows("SELECT category_id FROM task_series WHERE id = '$seriesId'").map { it.single() })

        // The draft moved with it.
        val draft = assertNotNull(s.drafts.load())
        assertEquals(garden.id, draft.category)
        assertEquals(garden.id, draft.initialCategory)

        // Search sees the same state; status follows Show completed (off) until chosen, which never writes it.
        onMain { s.search.updateText("stretch") }
        val found = awaitOn({ s.search.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.isNotEmpty() } as SearchResultsState.Loaded
        assertTrue(found.tasks.all { it.categoryId == garden.id && it.title == "Stretch" })
        onMain { s.search.updateText("swim") }
        awaitOn({ s.search.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.isEmpty() }
        onMain { s.search.selectStatus(CompletionFilter.ALL) }
        val swimFound = awaitOn({ s.search.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.isNotEmpty() } as SearchResultsState.Loaded
        assertEquals(listOf(swim.id), swimFound.tasks.map { it.id })
        assertFalse(onMain { s.planner.uiState.showCompleted }, "an explicit status leaves the preference alone")

        onMain { s.search.reset(); s.search.toggleCategory(garden.id) }
        val byCategory = awaitOn({ s.search.uiState.results }) { it is SearchResultsState.Loaded && it.tasks.size >= 3 } as SearchResultsState.Loaded
        assertTrue(byCategory.tasks.all { it.categoryId == garden.id })
        s.stop()

        // The preference is checked where it is persisted, not only in the view model: once the stack and every
        // coroutine it launched are gone, the stored Show completed is still off.
        val reopened = databases.open(name)
        val stored = RoomPlannerPreferences(reopened).observeShowCompleted().first()
        assertEquals(false, stored, "the explicit status never wrote Show completed")
        databases.close(reopened)
    }

    @Test
    fun aRenamedAndReorderedCategoryReadsBackAfterARestartWithEveryTaskInPlace() = runTest {
        val name = databases.newName()
        var s = Stack(name)
        val task = s.create(draft("Run 5k", due = "2026-12-09"))
        s.loadedPlanner()
        s.saveCategory(fitness, "Gym")
        onMain { s.manage.move(fitness, 5) }
        awaitOn({ s.manage.uiState.categories?.last() }) { it?.id == fitness }
        s.stop()

        s = Stack(name)
        val state = s.loadedPlanner()

        assertEquals("Gym", state.headers().last().category.name)
        assertEquals(listOf(task.id), state.groupOf(fitness).tasks.map { it.id })
        assertEquals((0..5).toList(), s.catalog().map { it.position })
        s.stop()
    }
}
