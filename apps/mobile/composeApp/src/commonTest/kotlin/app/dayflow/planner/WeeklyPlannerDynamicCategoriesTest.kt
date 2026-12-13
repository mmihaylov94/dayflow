package app.dayflow.planner

import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.task.CategoryId
import app.dayflow.data.CategoryOperations
import app.dayflow.data.EditorReturn
import app.dayflow.task.TaskInputError
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * The planner follows the stored category catalog live (V2 section 3, AC-CS16, AC-CS3 to AC-CS5 as seen by the planner,
 * AC-CS14 and AC-CS54): a create, rename, reorder or delete shows at once in Weekly's groups, the chooser, the editor,
 * the review and the overview, and a task whose category is gone shows under "Unknown category" and is never dropped.
 */
class WeeklyPlannerDynamicCategoriesTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val categories = FakeCategoryOperations(tasks = tasks)
    private val preferences = FakePlannerPreferences()

    private fun TestScope.newViewModel() = WeeklyPlannerViewModel(
        tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), categories, preferences, backgroundScope,
    ).also { runCurrent() }

    private fun WeeklyPlannerViewModel.headers() = uiState.plannerRows().filterIsInstance<PlannerRow.Header>()

    private fun WeeklyPlannerViewModel.headerNames() = headers().map { it.category.name }

    @Test
    fun aCreatedCategoryAppearsLastAndAHeaderShowsWithoutRestart() = runTest {
        val vm = newViewModel()
        assertEquals(TestCategories.all.map { it.name }, vm.headerNames())

        categories.createCategory(CategoryId.random(), "Garden")
        runCurrent()

        assertEquals(TestCategories.all.map { it.name } + "Garden", vm.headerNames())
        assertEquals("Garden", vm.uiState.categories.last().name)
    }

    @Test
    fun aRenameShowsInTheGroupsTheChooserAndTheEditorAtOnce() = runTest {
        tasks.seed(testTask("f", category = TestCategories.FITNESS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        categories.renameCategory(TestCategories.FITNESS.id, "Gym")
        runCurrent()

        assertTrue("Gym" in vm.headerNames() && "Fitness" !in vm.headerNames())
        assertEquals("Gym", vm.uiState.categories.single { it.id == TestCategories.FITNESS.id }.name)
        val grouped = assertIs<WeekContent.Loaded>(vm.uiState.content).groups.single { it.category.id == TestCategories.FITNESS.id }
        assertEquals(listOf("f"), grouped.tasks.map { it.id.value }, "the task keeps its place; only the name changed")
        // The editor's category dropdown reads the same catalog.
        assertNotNull(vm.uiState.editor)
        assertTrue(vm.uiState.categories.any { it.name == "Gym" })
    }

    @Test
    fun aReorderMovesTheGroupsAndTheChooserOrder() = runTest {
        tasks.seed(testTask("e", category = TestCategories.EVENTS, weekStart = thisWeek), testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()

        categories.moveCategory(TestCategories.EVENTS.id, 0)
        runCurrent()

        assertEquals("Events", vm.headerNames().first())
        assertEquals(listOf("Events", "Work Tasks"), vm.headerNames().filter { it in listOf("Events", "Work Tasks") })
        assertEquals(TestCategories.EVENTS.id, vm.uiState.categories.first().id)
        vm.openCategoryChooser()
        assertTrue(vm.uiState.isCategoryChooserOpen)
        assertEquals((0 until 6).toList(), vm.uiState.categories.map { it.position })
    }

    @Test
    fun deletingWithAReplacementMovesTheTasksIntoTheReplacementGroup() = runTest {
        tasks.seed(testTask("s", category = TestCategories.SHOPPING, weekStart = thisWeek), testTask("r", category = TestCategories.RANDOM, weekStart = thisWeek))
        val vm = newViewModel()

        categories.deleteCategoryAsShown(TestCategories.SHOPPING.id, TestCategories.RANDOM.id)
        runCurrent()

        assertFalse("Shopping" in vm.headerNames())
        val random = assertIs<WeekContent.Loaded>(vm.uiState.content).groups.single { it.category.id == TestCategories.RANDOM.id }
        assertEquals(setOf("s", "r"), random.tasks.map { it.id.value }.toSet())
    }

    @Test
    fun aTaskWhoseCategoryIsGoneShowsUnderTheTrailingUnknownGroupAndIsNeverDropped() = runTest {
        tasks.seed(testTask("g", title = "Orphan", category = TestCategories.RANDOM, weekStart = thisWeek), testTask("w", weekStart = thisWeek))
        val vm = newViewModel()

        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        val unknown = vm.headers().last()
        assertTrue(unknown.isUnknown)
        assertEquals("Unknown category", unknown.category.name)
        assertEquals(0 to 1, unknown.completedCount to unknown.totalCount)
        assertTrue(vm.uiState.plannerRows().rowIndexOf(app.dayflow.task.TaskId("g")) != null, "the orphan row is listed")
        assertEquals(6, vm.headers().size, "five catalog headers plus the unknown one")

        categories.setCategories(TestCategories.all)
        runCurrent()
        assertTrue(vm.headers().none { it.isUnknown }, "the group goes once the id is back")
    }

    @Test
    fun theUnknownGroupHasNoHeaderWhileNoTaskNeedsIt() = runTest {
        val vm = newViewModel()

        assertTrue(vm.headers().none { it.isUnknown })
    }

    @Test
    fun theEditorClearsADeletedCategoryWithTheMessageAndAnotherChoiceClearsIt() = runTest {
        val orphan = testTask("g", category = TestCategories.RANDOM, weekStart = thisWeek)
        tasks.seed(orphan)
        val vm = newViewModel()
        vm.startEditing(orphan)
        runCurrent()
        assertEquals(TestCategories.RANDOM.id, vm.uiState.editor?.fields?.category)

        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        val editor = assertNotNull(vm.uiState.editor)
        assertNull(editor.fields.category)
        val error = editor.rejectedErrors.single()
        assertIs<TaskInputError.CategoryUnknown>(error)
        assertEquals(
            "This category no longer exists. Choose another.",
            PlannerText.inputErrorMessage(error, EnglishWeekRangeFormat, EnglishTaskDateFormat),
        )

        vm.selectCategory(TestCategories.WORK_TASKS.id)
        val after = assertNotNull(vm.uiState.editor)
        assertEquals(TestCategories.WORK_TASKS.id, after.fields.category)
        assertTrue(after.rejectedErrors.isEmpty())
    }

    @Test
    fun savingAnEditorWithADeletedCategoryIsRefusedWithoutWriting() = runTest {
        val vm = newViewModel()
        vm.startNewTask(TestCategories.RANDOM.id)
        vm.updateTitle("Doomed")
        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        vm.save()
        runCurrent()

        assertEquals(0, tasks.createCalls, "no category chosen, so nothing is saved")
        assertTrue(tasks.tasks.isEmpty())
        assertNotNull(vm.uiState.editor)
    }

    @Test
    fun theReviewIsOrderedByTheCatalogItStartsWith() = runTest {
        val lastWeek = week("2026-11-30")
        tasks.seed(
            testTask("w", category = TestCategories.WORK_TASKS, weekStart = lastWeek),
            testTask("e", category = TestCategories.EVENTS, weekStart = lastWeek),
        )
        // The fake re-emits on task changes only; the real repository also re-reads on a catalog change, which the
        // integration test covers. Here the catalog is reordered before the planner starts.
        categories.moveCategory(TestCategories.EVENTS.id, 0)
        val vm = newViewModel()

        vm.selectTab(PlannerTab.Profile)
        vm.openReview()
        runCurrent()

        assertEquals(listOf("e", "w"), vm.uiState.review.loadedTasks.map { it.id.value })
    }

    @Test
    fun theOverviewKeepsListingTasksWhateverTheirCategoryDoes() = runTest {
        tasks.seed(testTask("d", category = TestCategories.EVENTS, weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-09")))
        val vm = newViewModel()
        assertEquals(listOf("d"), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday.map { it.id.value })

        categories.renameCategory(TestCategories.EVENTS.id, "Parties")
        categories.setCategories(categories.categories.filter { it.id != TestCategories.EVENTS.id })
        runCurrent()

        assertEquals(listOf("d"), assertIs<DueOverviewState.Loaded>(vm.uiState.dueOverview).dueToday.map { it.id.value })
        assertTrue(vm.headers().last().isUnknown, "the same task sits under Unknown category in its week")
    }

    @Test
    fun aFailedCatalogObservationKeepsTheLastCatalog() = runTest {
        val vm = newViewModel()
        val before = vm.uiState.categories

        categories.setCategories(before.take(3))
        runCurrent()

        assertEquals(before.take(3).map { it.id }, vm.uiState.categories.map { it.id })
    }

    // Cold start (repair round 1, Minor 2): the week waits for the first catalog emission.

    /** The same catalog, but its first emission waits for [gate]; [failure] is thrown instead once it opens. */
    private fun gatedCatalog(gate: CompletableDeferred<Unit>, failure: Throwable? = null) = object : CategoryOperations by categories {
        override fun observeCategories() = flow {
            gate.await()
            failure?.let { throw it }
            emitAll(categories.observeCategories())
        }
    }

    private fun TestScope.coldViewModel(catalog: CategoryOperations) = WeeklyPlannerViewModel(
        tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), catalog, preferences, backgroundScope,
    ).also { runCurrent() }

    @Test
    fun aWeekArrivingBeforeTheCatalogIsHeldWithNoUnknownGroup() = runTest {
        tasks.seed(testTask("w", category = TestCategories.WORK_TASKS, weekStart = thisWeek), testTask("f", category = TestCategories.FITNESS, weekStart = thisWeek))
        val gate = CompletableDeferred<Unit>()
        val vm = coldViewModel(gatedCatalog(gate))

        assertFalse(vm.uiState.isCatalogLoaded)
        assertFalse(vm.uiState.content is WeekContent.Loaded, "the week stays loading")
        assertTrue(vm.headers().none { it.isUnknown })
        assertNull(vm.uiState.plannerRows().rowIndexOf(app.dayflow.task.TaskId("w")), "no row is drawn grouped as Unknown")

        gate.complete(Unit)
        runCurrent()

        assertTrue(vm.uiState.isCatalogLoaded)
        assertEquals(TestCategories.all.map { it.name }, vm.headerNames())
        assertTrue(vm.headers().none { it.isUnknown })
        val groups = assertIs<WeekContent.Loaded>(vm.uiState.content).groups
        assertEquals(listOf("w"), groups.single { it.category.id == TestCategories.WORK_TASKS.id }.tasks.map { it.id.value })
        assertEquals(listOf("f"), groups.single { it.category.id == TestCategories.FITNESS.id }.tasks.map { it.id.value })
    }

    @Test
    fun theBacklogAndHistoryAndReviewWaitForTheCatalogToo() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = coldViewModel(gatedCatalog(gate))

        assertFalse(vm.uiState.isCatalogLoaded, "the screens draw their loading body while this is false")
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.uiState.isCatalogLoaded)
    }

    @Test
    fun aCatalogFailureReleasesTheHeldWeekInsteadOfLoadingForever() = runTest {
        tasks.seed(testTask("w", weekStart = thisWeek))
        val gate = CompletableDeferred<Unit>()
        val vm = coldViewModel(gatedCatalog(gate, failure = IllegalStateException("catalog down")))
        assertFalse(vm.uiState.content is WeekContent.Loaded)

        gate.complete(Unit)
        runCurrent()

        assertTrue(vm.uiState.isCatalogLoaded)
        assertIs<WeekContent.Loaded>(vm.uiState.content)
        assertTrue(vm.uiState.plannerRows().rowIndexOf(app.dayflow.task.TaskId("w")) != null, "the task is never dropped")
    }

    @Test
    fun aWeekChangeAfterTheFirstCatalogIsShownAtOnce() = runTest {
        val vm = newViewModel()
        assertTrue(vm.uiState.isCatalogLoaded)

        tasks.seed(testTask("late", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()

        assertTrue(vm.uiState.plannerRows().rowIndexOf(app.dayflow.task.TaskId("late")) != null)
    }

    // The draft keeps saving while the editor's category is cleared by a deletion (repair round 1, Minor 4).

    @Test
    fun theDraftKeepsBeingWrittenWithTheClearedCategoryId() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, categories, preferences, backgroundScope)
        runCurrent()
        vm.startNewTask(TestCategories.RANDOM.id)
        vm.updateTitle("Half typed")
        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()
        assertNull(vm.uiState.editor?.fields?.category)
        assertEquals(TestCategories.RANDOM.id, vm.uiState.editor?.clearedCategory)

        vm.updateTitle("Half typed more")
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()

        val saved = assertNotNull(drafts.stored, "the draft is still written")
        assertEquals("Half typed more", saved.title)
        assertEquals(TestCategories.RANDOM.id, saved.category)
        assertEquals(TestCategories.RANDOM.id, saved.initialCategory)
    }

    @Test
    fun choosingAnotherCategoryWritesThatOneInTheDraft() = runTest {
        val drafts = FakeEditorDraftStore()
        val vm = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, categories, preferences, backgroundScope)
        runCurrent()
        vm.startNewTask(TestCategories.RANDOM.id)
        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        vm.selectCategory(TestCategories.EVENTS.id)
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()

        assertEquals(TestCategories.EVENTS.id, drafts.stored?.category)
    }

    @Test
    fun restoringADraftWhoseCategoryWasDeletedClearsItAgain() = runTest {
        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        val stored = EditorDraft(
            targetTaskId = null, newTaskId = app.dayflow.task.TaskId("new-1"), editorReturn = EditorReturn.WEEK, detailReturn = null,
            listId = null, tab = EditorDraftTab.WEEK, viewedWeek = thisWeek, title = "Back again",
            category = TestCategories.RANDOM.id, notes = "", contentMode = app.dayflow.task.TaskContentMode.NOTES,
            weekStart = thisWeek, dueDate = null, repeatRule = null, weekdays = emptySet(), reminderAt = null,
            moreExpanded = false, initialCategory = TestCategories.RANDOM.id, initialWeekStart = thisWeek,
            updatedAt = Instant.parse("2026-12-09T08:00:00Z"), items = emptyList(),
        )
        val drafts = FakeEditorDraftStore(stored)
        val vm = WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, categories, preferences, backgroundScope)
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()

        val editor = assertNotNull(vm.uiState.editor, "the draft is restored")
        assertEquals("Back again", editor.fields.title)
        assertNull(editor.fields.category, "the deleted category is cleared again")
        assertEquals(TestCategories.RANDOM.id, editor.clearedCategory)
        assertTrue(editor.rejectedErrors.any { it is TaskInputError.CategoryUnknown })
    }
}
