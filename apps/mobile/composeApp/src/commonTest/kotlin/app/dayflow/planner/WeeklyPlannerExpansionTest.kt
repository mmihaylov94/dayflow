package app.dayflow.planner

import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputRejected
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Collapsible categories: defaults, live defaults, recorded choices, counts, expand on save or Show and the pending
 * reveal (plan 002 criteria 3.2–3.6 and 3.8–3.10, as amended by plan 003 item 1 / A-13 and item 2).
 *
 * "Shown" expansion is read from the row model the screen renders; "recorded" is the user's per-week choice.
 */
class WeeklyPlannerExpansionTest {

    /** Wednesday 9 December 2026; the week of Monday 7 December. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val nextWeek = thisWeek.next()
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.newViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), backgroundScope).also { runCurrent() }

    private fun WeeklyPlannerViewModel.header(category: Category): PlannerRow.Header =
        uiState.plannerRows().filterIsInstance<PlannerRow.Header>().single { it.category == category }

    private fun WeeklyPlannerViewModel.isShownExpanded(category: Category): Boolean {
        val shown = header(category).isExpanded
        assertEquals(shown, uiState.isExpanded(category), "row model and toggle disagree for $category")
        return shown
    }

    private fun WeeklyPlannerViewModel.recorded(category: Category): Boolean? = uiState.recordedExpansion(category)

    private fun WeeklyPlannerViewModel.rowIndexOf(id: TaskId): Int? = uiState.plannerRows().rowIndexOf(id)

    private fun WeeklyPlannerViewModel.counts(category: Category): Pair<Int, Int> =
        header(category).let { it.completedCount to it.totalCount }

    /** Creates a task through the editor, [weeksAhead] weeks after the viewed week, and returns the stored task. */
    private fun TestScope.create(
        vm: WeeklyPlannerViewModel,
        title: String,
        category: Category,
        weeksAhead: Int = 0,
    ): Task {
        vm.startNewTask(category)
        vm.updateTitle(title)
        repeat(weeksAhead) { vm.moveEditorToNextWeek() }
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor, "save of $title should succeed")
        return tasks.tasks.last()
    }

    /** Edits [task] through the editor and returns the stored result. */
    private fun TestScope.edit(vm: WeeklyPlannerViewModel, task: Task, change: WeeklyPlannerViewModel.() -> Unit): Task {
        vm.startEditing(task)
        vm.change()
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor, "edit of ${task.title} should succeed")
        return tasks.tasks.single { it.id == task.id }
    }

    // 3.2 Defaults

    @Test
    fun withoutChoicesEmptyCategoriesAreCollapsedAndPopulatedOnesExpanded() = runTest {
        tasks.seed(
            testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek),
            testTask("f", category = Category.FITNESS, weekStart = thisWeek),
        )
        val vm = newViewModel()

        for (category in Category.entries) {
            val populated = category == Category.WORK_TASKS || category == Category.FITNESS
            assertEquals(populated, vm.isShownExpanded(category), "$category")
            assertNull(vm.recorded(category))
        }
        assertTrue(vm.uiState.expansionChoices.isEmpty())

        vm.showNextWeek()
        runCurrent()
        Category.entries.forEach { assertFalse(vm.isShownExpanded(it), "$it in an empty week") }
    }

    // 3.3 Live defaults

    @Test
    fun taskAddedFromOutsideExpandsCategoryWithoutRecordingChoice() = runTest {
        val vm = newViewModel()
        assertFalse(vm.isShownExpanded(Category.SHOPPING))

        tasks.seed(testTask("s", category = Category.SHOPPING, weekStart = thisWeek))
        runCurrent()

        assertTrue(vm.isShownExpanded(Category.SHOPPING))
        assertNull(vm.recorded(Category.SHOPPING))
        assertTrue(vm.uiState.expansionChoices.isEmpty())
    }

    @Test
    fun lastTaskMovingToAnotherWeekCollapsesCategoryWithoutChoice() = runTest {
        val task = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(task)
        val vm = newViewModel()
        assertTrue(vm.isShownExpanded(Category.WORK_TASKS))

        edit(vm, task) { moveEditorToNextWeek() }

        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        assertNull(vm.recorded(Category.WORK_TASKS))
        assertEquals(0 to 0, vm.counts(Category.WORK_TASKS))
        assertTrue(vm.uiState.expansionChoices.isEmpty())
    }

    @Test
    fun lastTaskMovingToAnotherCategoryCollapsesOldAndExpandsNew() = runTest {
        val task = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(task)
        val vm = newViewModel()

        val moved = edit(vm, task) { selectCategory(Category.EVENTS) }

        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        assertNull(vm.recorded(Category.WORK_TASKS))
        assertTrue(vm.isShownExpanded(Category.EVENTS))
        assertNull(vm.recorded(Category.EVENTS))
        assertTrue(vm.uiState.expansionChoices.isEmpty())
        assertEquals(moved.id, assertNotNull(vm.uiState.pendingReveal).taskId)
    }

    // Plan 003 item 1 (PC-1, A-13): save or Show clears the destination's choice instead of recording "expanded"

    @Test
    fun saveIntoUntouchedEmptyCategoryThenMovingItsOnlyTaskAwayCollapsesIt() = runTest {
        val vm = newViewModel()
        assertFalse(vm.isShownExpanded(Category.FITNESS))

        val created = create(vm, "Run 5k", Category.FITNESS)
        assertTrue(vm.isShownExpanded(Category.FITNESS))
        assertNull(vm.recorded(Category.FITNESS), "a save must not record a choice (A-13)")

        edit(vm, created) { moveEditorToNextWeek() }

        assertFalse(vm.isShownExpanded(Category.FITNESS), "an emptied category without a choice collapses (U-06)")
        assertNull(vm.recorded(Category.FITNESS))
        assertTrue(vm.uiState.expansionChoices.isEmpty())
    }

    @Test
    fun saveIntoManuallyCollapsedCategoryExpandsItAndRevealsTheTask() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        assertEquals(false, vm.recorded(Category.WORK_TASKS))

        val created = create(vm, "Plan sprint", Category.WORK_TASKS)

        assertTrue(vm.isShownExpanded(Category.WORK_TASKS))
        assertNull(vm.recorded(Category.WORK_TASKS))
        val reveal = assertNotNull(vm.uiState.pendingReveal)
        assertEquals(created.id, reveal.taskId)
        val index = assertNotNull(vm.rowIndexOf(created.id))
        assertEquals(PlannerRow.TaskItem(created), vm.uiState.plannerRows()[index])
    }

    // 3.4 Recorded choices hold across emissions

    @Test
    fun manualCollapseSurvivesCompletionReopenOtherSavesAndSeeding() = runTest {
        val a = testTask("a", category = Category.WORK_TASKS, weekStart = thisWeek)
        val b = testTask("b", category = Category.WORK_TASKS, weekStart = thisWeek)
        val shopping = testTask("s", title = "Buy milk", category = Category.SHOPPING, weekStart = thisWeek)
        tasks.seed(a, b, shopping)
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))

        vm.setCompleted(a, true)
        runCurrent()
        assertEquals(1 to 2, vm.counts(Category.WORK_TASKS), "the completion emission arrived")
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS), "after completing")

        vm.setCompleted(a, false)
        runCurrent()
        assertEquals(0 to 2, vm.counts(Category.WORK_TASKS))
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS), "after reopening")

        create(vm, "Call venue", Category.EVENTS)
        assertTrue(vm.isShownExpanded(Category.EVENTS))
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS), "after a create in another category")

        edit(vm, shopping) { updateTitle("Buy oat milk") }
        assertEquals("Buy oat milk", vm.shownTasks().single { it.id == shopping.id }.title)
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS), "after an edit in another category")

        tasks.seed(testTask("c", category = Category.WORK_TASKS, weekStart = thisWeek))
        runCurrent()
        assertEquals(0 to 3, vm.counts(Category.WORK_TASKS))
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS), "after a task is seeded into it")

        assertEquals(false, vm.recorded(Category.WORK_TASKS))
        assertNull(vm.rowIndexOf(a.id), "tasks of a collapsed category have no row")
    }

    @Test
    fun manuallyExpandedEmptyCategoryStaysExpandedWithOnlyItsHeader() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()

        vm.toggleCategory(Category.EVENTS)

        assertTrue(vm.isShownExpanded(Category.EVENTS))
        assertEquals(true, vm.recorded(Category.EVENTS))
        val rows = vm.uiState.plannerRows()
        val eventsIndex = rows.indexOf(vm.header(Category.EVENTS))
        assertEquals(vm.header(Category.SHOPPING), rows[eventsIndex + 1], "no task or placeholder rows under it")

        // A task arrives from outside and then moves to another week: the manual choice still holds.
        val event = testTask("e", category = Category.EVENTS, weekStart = thisWeek)
        tasks.seed(event)
        runCurrent()
        assertNotNull(vm.rowIndexOf(event.id))
        edit(vm, event) { moveEditorToNextWeek() }

        assertTrue(vm.isShownExpanded(Category.EVENTS))
        assertEquals(true, vm.recorded(Category.EVENTS))
        assertEquals(0 to 0, vm.counts(Category.EVENTS))
    }

    @Test
    fun toggleRecordsTheOppositeOfWhatIsShownEvenWhenItMatchesTheDefault() = runTest {
        val work = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(work)
        val vm = newViewModel()

        vm.toggleCategory(Category.WORK_TASKS)
        assertEquals(false, vm.recorded(Category.WORK_TASKS))
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        vm.toggleCategory(Category.WORK_TASKS)
        assertEquals(true, vm.recorded(Category.WORK_TASKS))
        assertTrue(vm.isShownExpanded(Category.WORK_TASKS))

        // Re-expanding was a manual choice, so emptying the category does not collapse it.
        edit(vm, work) { selectCategory(Category.RANDOM) }
        assertTrue(vm.isShownExpanded(Category.WORK_TASKS))
        assertEquals(true, vm.recorded(Category.WORK_TASKS))
    }

    // 3.5 Choices survive the editor and week round-trips, per week, for the ViewModel's lifetime

    @Test
    fun choicesSurviveOpeningAndClosingTheEditorAndChooser() = runTest {
        val work = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(work)
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        vm.toggleCategory(Category.EVENTS)
        val choices = vm.uiState.expansionChoices

        vm.openCategoryChooser()
        vm.dismissCategoryChooser()
        vm.openCategoryChooser()
        vm.chooseCategory(Category.SHOPPING)
        vm.requestCloseEditor()
        vm.startEditing(work)
        vm.updateTitle("Changed")
        vm.requestCloseEditor()
        vm.confirmDiscard()
        runCurrent()

        assertEquals(choices, vm.uiState.expansionChoices)
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        assertTrue(vm.isShownExpanded(Category.EVENTS))
    }

    @Test
    fun choicesAreKeptPerWeekAcrossNavigation() = runTest {
        tasks.seed(
            testTask("w1", category = Category.WORK_TASKS, weekStart = thisWeek),
            testTask("w2", category = Category.WORK_TASKS, weekStart = nextWeek),
        )
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)

        vm.showNextWeek()
        runCurrent()
        assertTrue(vm.isShownExpanded(Category.WORK_TASKS), "next week's WORK follows its own default")
        assertNull(vm.recorded(Category.WORK_TASKS))
        vm.toggleCategory(Category.EVENTS)

        vm.showPreviousWeek()
        runCurrent()
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        assertFalse(vm.isShownExpanded(Category.EVENTS), "next week's choice does not leak into this week")

        vm.showNextWeek()
        runCurrent()
        assertTrue(vm.isShownExpanded(Category.WORK_TASKS))
        assertTrue(vm.isShownExpanded(Category.EVENTS))

        repeat(3) { vm.showNextWeek() }
        vm.showCurrentWeek()
        runCurrent()
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        assertEquals(
            mapOf(thisWeek to mapOf(Category.WORK_TASKS to false), nextWeek to mapOf(Category.EVENTS to true)),
            vm.uiState.expansionChoices,
        )
    }

    @Test
    fun newViewModelStartsWithDefaultsOnly() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val first = newViewModel()
        first.toggleCategory(Category.WORK_TASKS)
        first.toggleCategory(Category.EVENTS)

        val second = newViewModel()

        assertTrue(second.uiState.expansionChoices.isEmpty())
        assertTrue(second.isShownExpanded(Category.WORK_TASKS))
        assertFalse(second.isShownExpanded(Category.EVENTS))
        assertNull(second.uiState.pendingReveal)
    }

    // 3.6 Counts

    @Test
    fun headersShowCountsFromStorageIncludingEmptyAndCollapsed() = runTest {
        tasks.seed(
            testTask("a", category = Category.WORK_TASKS, weekStart = thisWeek),
            testTask("b", category = Category.WORK_TASKS, weekStart = thisWeek, completedAt = Instant.parse("2026-12-08T10:00:00Z")),
            testTask("c", category = Category.WORK_TASKS, weekStart = thisWeek),
        )
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)

        assertEquals(1 to 3, vm.counts(Category.WORK_TASKS))
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
        Category.entries.drop(1).forEach { assertEquals(0 to 0, vm.counts(it), "$it") }
    }

    @Test
    fun countsChangeOnlyWhenStorageEmits() = runTest {
        val a = testTask("a", title = "Buy milk", category = Category.SHOPPING, weekStart = thisWeek)
        tasks.seed(a, testTask("b", category = Category.SHOPPING, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(Category.SHOPPING)
        val gate = CompletableDeferred<Unit>().also { tasks.changeGate = it }

        vm.setCompleted(a, true)
        runCurrent()
        assertEquals(setOf(a.id), vm.uiState.pendingCompletion)
        assertEquals(0 to 2, vm.counts(Category.SHOPPING), "a stalled completion leaves the count alone")

        gate.complete(Unit)
        runCurrent()
        assertEquals(1 to 2, vm.counts(Category.SHOPPING))
        assertFalse(vm.isShownExpanded(Category.SHOPPING))

        tasks.changeGate = null
        tasks.changeFailures += IllegalStateException("disk full")
        vm.setCompleted(vm.shownTasks().single { it.id == a.id }, false)
        runCurrent()
        assertIs<PlannerMessage.CompletionFailed>(vm.uiState.message)
        assertEquals(1 to 2, vm.counts(Category.SHOPPING), "a failed reopen leaves the count alone")
    }

    // 3.8 Saving into the viewed week

    @Test
    fun unchangedEditIntoViewedWeekExpandsCategoryAndRevealsTask() = runTest {
        val task = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(task)
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)

        edit(vm, task) { }

        assertEquals(1, tasks.editCalls)
        assertEquals(task, tasks.tasks.single(), "nothing was written")
        assertTrue(vm.isShownExpanded(Category.WORK_TASKS))
        assertNull(vm.recorded(Category.WORK_TASKS))
        assertEquals(task.id, assertNotNull(vm.uiState.pendingReveal).taskId)
        assertNotNull(vm.rowIndexOf(task.id))
    }

    @Test
    fun editMovingTaskToCollapsedCategoryInSameWeekExpandsItAndRevealsTask() = runTest {
        val work = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(work, testTask("s", category = Category.SHOPPING, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(Category.SHOPPING)
        assertFalse(vm.isShownExpanded(Category.SHOPPING))

        edit(vm, work) { selectCategory(Category.SHOPPING) }

        assertTrue(vm.isShownExpanded(Category.SHOPPING))
        assertNull(vm.recorded(Category.SHOPPING))
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS), "the emptied old category follows the default")
        assertEquals(work.id, assertNotNull(vm.uiState.pendingReveal).taskId)
        val index = assertNotNull(vm.rowIndexOf(work.id))
        val rows = vm.uiState.plannerRows()
        assertTrue(rows.indexOf(vm.header(Category.SHOPPING)) < index, "the task row sits under its new header")
        assertTrue(index < rows.indexOf(vm.header(Category.RANDOM)))
    }

    @Test
    fun failedSaveSetsNoRevealAndKeepsChoices() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        val choices = vm.uiState.expansionChoices

        tasks.saveFailures += IllegalStateException("disk full")
        vm.startNewTask(Category.WORK_TASKS)
        vm.updateTitle("Plan sprint")
        vm.save()
        runCurrent()
        assertEquals(SaveFailure.STORAGE_ERROR, assertNotNull(vm.uiState.editor).failure)

        tasks.scriptedRejections += TaskInputRejected(listOf(TaskInputError.TitleTooLong(250, 200)))
        vm.save()
        runCurrent()
        assertNotNull(vm.uiState.editor)

        assertNull(vm.uiState.pendingReveal)
        assertEquals(choices, vm.uiState.expansionChoices)
        assertFalse(vm.isShownExpanded(Category.WORK_TASKS))
    }

    // 3.9 Saving to another week, and Show

    @Test
    fun saveToAnotherWeekLeavesViewedWeekAloneAndOffersShowForTheTask() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.toggleCategory(Category.WORK_TASKS)
        vm.toggleCategory(Category.FITNESS)
        val choices = vm.uiState.expansionChoices

        val created = create(vm, "Run 5k", Category.FITNESS, weeksAhead = 1)

        assertEquals(nextWeek, created.weekStart)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertEquals(choices, vm.uiState.expansionChoices)
        assertNull(vm.uiState.pendingReveal)
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(nextWeek, message.week)
        assertEquals(created.id, message.taskId)
        assertEquals(Category.FITNESS, message.category)
        assertEquals("Saved to 14–20 Dec 2026.", PlannerText.messageText(message, EnglishWeekRangeFormat))
        assertEquals("Show", PlannerText.messageAction(message))
    }

    @Test
    fun editMovedToAnotherWeekAndCategoryCarriesTheSavedCategory() = runTest {
        val task = testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek)
        tasks.seed(task)
        val vm = newViewModel()

        edit(vm, task) {
            selectCategory(Category.PERSONAL_DEVELOPMENT)
            moveEditorToNextWeek()
        }

        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        assertEquals(task.id, message.taskId)
        assertEquals(Category.PERSONAL_DEVELOPMENT, message.category)
        assertEquals(nextWeek, message.week)
    }

    @Test
    fun showSelectsTheWeekClearsTheChoiceThereAndRevealsOnceLoaded() = runTest {
        tasks.seed(testTask("f", category = Category.FITNESS, weekStart = nextWeek))
        val vm = newViewModel()
        vm.showNextWeek()
        runCurrent()
        vm.toggleCategory(Category.FITNESS) // collapse the populated category there
        vm.toggleCategory(Category.EVENTS)
        vm.showPreviousWeek()
        runCurrent()
        vm.toggleCategory(Category.RANDOM)
        val thisWeekChoices = vm.uiState.expansionChoices[thisWeek]

        val created = create(vm, "Swim", Category.FITNESS, weeksAhead = 1)
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        val gate = tasks.gateWeek(nextWeek)

        vm.onMessageAction(message)

        assertNull(vm.uiState.message)
        assertEquals(nextWeek, vm.uiState.selectedWeek)
        assertNull(vm.recorded(Category.FITNESS), "Show clears the destination's choice (A-13)")
        assertEquals(true, vm.recorded(Category.EVENTS), "other choices in that week stay")
        assertEquals(thisWeekChoices, vm.uiState.expansionChoices[thisWeek])
        val reveal = assertNotNull(vm.uiState.pendingReveal)
        assertEquals(created.id, reveal.taskId)

        runCurrent()
        assertIs<WeekContent.Loading>(vm.uiState.content)
        assertNull(vm.rowIndexOf(created.id), "no row index before the week loads")
        assertEquals(reveal, vm.uiState.pendingReveal, "the reveal waits for the content")

        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.isShownExpanded(Category.FITNESS))
        val index = assertNotNull(vm.rowIndexOf(created.id))
        assertEquals(PlannerRow.TaskItem(created), vm.uiState.plannerRows()[index])
        assertEquals(reveal, vm.uiState.pendingReveal)
    }

    @Test
    fun showForTheAlreadySelectedWeekStillExpandsAndReveals() = runTest {
        tasks.seed(testTask("f", category = Category.FITNESS, weekStart = nextWeek))
        val vm = newViewModel()
        val created = create(vm, "Swim", Category.FITNESS, weeksAhead = 1)
        val message = assertIs<PlannerMessage.SavedToWeek>(vm.uiState.message)
        vm.showNextWeek()
        runCurrent()
        vm.toggleCategory(Category.FITNESS)
        assertFalse(vm.isShownExpanded(Category.FITNESS))

        vm.onMessageAction(message)
        runCurrent()

        assertEquals(nextWeek, vm.uiState.selectedWeek)
        assertTrue(vm.isShownExpanded(Category.FITNESS))
        assertNull(vm.recorded(Category.FITNESS))
        assertEquals(created.id, assertNotNull(vm.uiState.pendingReveal).taskId)
        assertNotNull(vm.rowIndexOf(created.id))
    }

    // 3.10 Pending reveal lifecycle

    @Test
    fun revealIsClearedOnlyByAcknowledgingTheCurrentId() = runTest {
        val vm = newViewModel()
        val first = create(vm, "First", Category.WORK_TASKS)
        val firstReveal = assertNotNull(vm.uiState.pendingReveal)
        assertEquals(first.id, firstReveal.taskId)

        val second = create(vm, "Second", Category.SHOPPING)
        val secondReveal = assertNotNull(vm.uiState.pendingReveal)
        assertEquals(second.id, secondReveal.taskId, "a newer reveal replaces the older one")
        assertNotEquals(firstReveal.id, secondReveal.id)

        vm.acknowledgeReveal(firstReveal.id)
        assertEquals(secondReveal, vm.uiState.pendingReveal, "a stale id is ignored")

        vm.acknowledgeReveal(secondReveal.id)
        assertNull(vm.uiState.pendingReveal)
        vm.acknowledgeReveal(secondReveal.id)
        assertNull(vm.uiState.pendingReveal)
    }

    @Test
    fun revealSurvivesLaterEmissionsUntilHandled() = runTest {
        tasks.seed(testTask("s", category = Category.SHOPPING, weekStart = thisWeek))
        val vm = newViewModel()
        val created = create(vm, "Plan sprint", Category.WORK_TASKS)
        val reveal = assertNotNull(vm.uiState.pendingReveal)

        tasks.seed(testTask("e", category = Category.EVENTS, weekStart = thisWeek))
        runCurrent()
        vm.setCompleted(vm.shownTasks().single { it.id.value == "s" }, true)
        runCurrent()

        assertEquals(reveal, vm.uiState.pendingReveal)
        assertNotNull(vm.rowIndexOf(created.id))
    }

    @Test
    fun selectingAnotherWeekDropsThePendingReveal() = runTest {
        val vm = newViewModel()
        create(vm, "Plan sprint", Category.WORK_TASKS)
        assertNotNull(vm.uiState.pendingReveal)

        vm.showNextWeek()
        assertNull(vm.uiState.pendingReveal)

        vm.showPreviousWeek()
        runCurrent()
        assertNull(vm.uiState.pendingReveal, "returning to the week does not bring it back")
    }

    @Test
    fun reselectingTheViewedWeekKeepsThePendingReveal() = runTest {
        val vm = newViewModel()
        create(vm, "Plan sprint", Category.WORK_TASKS)
        val reveal = assertNotNull(vm.uiState.pendingReveal)

        vm.showCurrentWeek()
        vm.showWeek(thisWeek)
        runCurrent()

        assertEquals(reveal, vm.uiState.pendingReveal)
    }

    // CR-5: a manual toggle means the user has taken over, so a pending reveal must not fire later

    @Test
    fun togglingAnyCategoryDropsThePendingReveal() = runTest {
        val vm = newViewModel()
        val created = create(vm, "Plan sprint", Category.WORK_TASKS)
        assertEquals(created.id, assertNotNull(vm.uiState.pendingReveal).taskId)

        vm.toggleCategory(Category.WORK_TASKS) // the revealed task's own category: collapse it
        assertNull(vm.uiState.pendingReveal)
        assertEquals(false, vm.recorded(Category.WORK_TASKS))
        assertNull(vm.rowIndexOf(created.id))

        vm.toggleCategory(Category.WORK_TASKS) // expanding it again does not bring the reveal back
        assertNull(vm.uiState.pendingReveal)
        assertNotNull(vm.rowIndexOf(created.id))

        val other = create(vm, "Buy milk", Category.SHOPPING)
        assertEquals(other.id, assertNotNull(vm.uiState.pendingReveal).taskId)
        val before = vm.uiState

        vm.toggleCategory(Category.FITNESS) // an unrelated category
        val after = vm.uiState

        assertNull(after.pendingReveal)
        assertEquals(mapOf(Category.WORK_TASKS to true, Category.FITNESS to true), after.expansionChoices[thisWeek])
        assertEquals(before.copy(expansionChoices = after.expansionChoices, pendingReveal = null), after)
    }

    @Test
    fun togglingWithoutPendingRevealOnlyRecordsTheChoice() = runTest {
        tasks.seed(testTask("w", category = Category.WORK_TASKS, weekStart = thisWeek))
        val vm = newViewModel()
        assertNull(vm.uiState.pendingReveal)
        val before = vm.uiState

        vm.toggleCategory(Category.WORK_TASKS)
        val after = vm.uiState

        assertNull(after.pendingReveal)
        assertEquals(mapOf(thisWeek to mapOf(Category.WORK_TASKS to false)), after.expansionChoices)
        assertEquals(before.copy(expansionChoices = after.expansionChoices), after)
    }
}
