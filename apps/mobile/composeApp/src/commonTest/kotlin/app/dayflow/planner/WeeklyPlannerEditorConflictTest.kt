package app.dayflow.planner

import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.ui.GoalConflict
import app.dayflow.goals.ui.GoalDetailState
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.lists.ListKind
import app.dayflow.lists.ui.ListsOverviewState
import app.dayflow.lists.ui.ListsText
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.EditUnit
import app.dayflow.task.EditorConflict
import app.dayflow.task.Keep
import app.dayflow.task.MergeRule
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.UnitConflict
import app.dayflow.task.UnitRef
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testOutcome
import app.dayflow.testing.testTask
import app.dayflow.testing.today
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/**
 * The editors when another writer changed or deleted what they edit (V3-13): the question and its answers, the kept
 * draft of a deleted task, and what survives process death. The other writer is the fake storage used directly.
 */
class WeeklyPlannerEditorConflictTest {
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val water = testTask("w", title = "Water plants", weekStart = thisWeek, notes = "Back garden")
    private val shopping = testTask("c", title = "Shopping", weekStart = thisWeek)
    private val title = UnitRef(EditUnit.TITLE)

    private fun TestScope.childScope() = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))

    private fun viewModel(scope: CoroutineScope) =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), scope)

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)
    private val WeeklyPlannerViewModel.question get() = assertNotNull(editor.conflict).question
    private fun stored(id: TaskId) = tasks.tasks.single { it.id == id }

    private fun seedShopping() = tasks.seedChecklistTask(shopping, listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs")))

    private suspend fun elsewhere(id: TaskId, change: (TaskDraft) -> TaskDraft) {
        val task = stored(id)
        val rows = tasks.checklistOf(id).map { ChecklistDraftItem(it.id, it.title) }
        val draft = TaskDraft(
            task.title, task.categoryId, task.notes, task.weekStart, task.dueDate, contentMode = task.contentMode, checklist = rows,
            priority = task.priority, reminderAt = task.reminderAt,
        )
        tasks.editTask(id, change(draft), today = clock.today())
    }

    private fun TestScope.editing(task: Task, scope: CoroutineScope = backgroundScope): WeeklyPlannerViewModel {
        if (tasks.tasks.none { it.id == task.id }) tasks.seed(task)
        return viewModel(scope).also {
            runCurrent()
            it.startEditing(stored(task.id))
            runCurrent()
        }
    }

    @Test
    fun theQuestionStartsUnansweredAndSavesOnlyWithEveryAnswer() = runTest {
        val vm = editing(water)
        elsewhere(water.id) { it.copy(title = "Theirs", notes = "Front garden") }
        vm.updateTitle("Mine")
        vm.save()
        runCurrent()

        assertTrue(vm.question.isOpen)
        assertEquals(listOf(title), vm.question.units.map { it.ref }, "the notes are taken from the other writer without asking")
        assertNull(vm.question.keepOf(title))
        assertEquals("Theirs", stored(water.id).title)
        val calls = tasks.editCalls
        vm.saveWithAnswers()
        runCurrent()
        assertEquals(calls, tasks.editCalls, "Save waits for every answer")

        vm.answerConflict(title, Keep.MINE)
        vm.saveWithAnswers()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals("Mine" to "Front garden", stored(water.id).title to stored(water.id).notes)
    }

    @Test
    fun undoBringsBackARowDeletedElsewhereWhileAnUntouchedOneStaysDeleted() = runTest {
        seedShopping()
        val vm = editing(shopping)
        vm.removeSubtask(ChecklistItemId("x1"))
        elsewhere(shopping.id) { it.copy(checklist = emptyList()) }
        runCurrent()
        vm.undoSubtaskRemoval()
        assertTrue(vm.editor.hasUnsavedChanges, "the restored row is a new one")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(listOf("x1"), tasks.checklistOf(shopping.id).map { it.id.value })
    }

    @Test
    fun keepEditingWritesNothingAndTheAnswerReturnsUntilTheFieldChanges() = runTest {
        val vm = editing(water)
        elsewhere(water.id) { it.copy(title = "Theirs") }
        vm.updateTitle("Mine")
        vm.save()
        runCurrent()
        vm.answerConflict(title, Keep.STORED)
        vm.dismissConflict()
        settle()
        assertEquals("Theirs", stored(water.id).title)
        assertEquals("Mine", vm.editor.fields.title)

        vm.save()
        runCurrent()
        assertTrue(vm.question.isOpen, "a plain Save asks again, never applies the answers of a closed question")
        assertEquals(Keep.STORED, vm.question.keepOf(title))

        vm.dismissConflict()
        vm.updateTitle("Mine 2")
        vm.save()
        runCurrent()
        assertNull(vm.question.keepOf(title))
        assertEquals(emptySet(), vm.question.changedAgain)
    }

    @Test
    fun aChangeAfterTheAnswerAsksAgain() = runTest {
        val vm = editing(water)
        elsewhere(water.id) { it.copy(title = "Theirs") }
        vm.updateTitle("Mine")
        vm.save()
        runCurrent()
        vm.answerConflict(title, Keep.MINE)
        elsewhere(water.id) { it.copy(title = "Newer") }
        vm.saveWithAnswers()
        runCurrent()
        assertEquals(setOf(title), vm.question.changedAgain)
        assertFalse(vm.question.isComplete)
        assertEquals("Newer", stored(water.id).title)
    }

    @Test
    fun keepingOnesOwnRepeatConfirmsTheScopeFirst() = runTest {
        val vm = editing(water)
        elsewhere(water.id) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        vm.selectRepeat(RepeatRule.DAILY)
        vm.save()
        runCurrent()
        val repeat = vm.question.units.single().ref
        assertEquals(EditUnit.REPEAT, repeat.unit)
        vm.answerConflict(repeat, Keep.MINE)
        vm.saveWithAnswers()
        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor.scopePrompt)
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(RepeatRule.DAILY, stored(water.id).occurrence?.rule)
    }

    /** The task became a series elsewhere, so it cannot leave its week: asked once, then said beside the week. */
    @Test
    fun keepingTheBacklogForATaskThatNowRepeatsShowsTheWeekError() = runTest {
        val vm = editing(water)
        elsewhere(water.id) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        val before = stored(water.id)
        vm.updateTitle("Mine")
        vm.moveEditorToInbox()
        vm.save()
        settle()
        assertEquals(MergeRule.RepeatNeedsWeek, vm.question.rule)
        assertEquals(listOf(EditUnit.SCHEDULE, EditUnit.REPEAT), vm.question.units.map { it.ref.unit })
        assertFalse(vm.editor.moreExpanded)

        vm.question.units.forEach { vm.answerConflict(it.ref, Keep.MINE) }
        vm.saveWithAnswers()
        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor.scopePrompt)
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        settle()

        assertFalse(vm.question.isOpen)
        assertFalse(vm.editor.isSaving)
        assertEquals(TaskInputError.RepeatNeedsWeek, vm.editor.errorFor(TaskInputField.WEEK))
        assertTrue(vm.editor.moreExpanded)
        assertEquals(TaskInputField.WEEK, vm.editor.focusRequest?.field)
        assertEquals("Mine" to null, vm.editor.fields.title to vm.editor.fields.week)
        assertEquals("Mine" to null, assertNotNull(drafts.stored).let { it.title to it.weekStart })
        assertEquals(before, stored(water.id), "nothing written")
    }

    // The confirmed repeat answer (F001-3); ConfirmedRepeatRetryReproTest covers the accepted retry and the restore

    private val repeat = UnitRef(EditUnit.REPEAT)

    /** The editor of [water], moved to the Backlog and saved after it became weekly elsewhere: schedule and repeat are asked. */
    private suspend fun TestScope.askedForTheBacklog(scope: CoroutineScope = backgroundScope): WeeklyPlannerViewModel {
        val vm = editing(water, scope)
        elsewhere(water.id) { it.copy(repeat = RepeatSchedule(RepeatRule.WEEKLY)) }
        vm.moveEditorToInbox()
        vm.save()
        settle()
        vm.question.units.forEach { vm.answerConflict(it.ref, Keep.MINE) }
        return vm
    }

    private suspend fun TestScope.refusedForTheWeek(scope: CoroutineScope = backgroundScope): WeeklyPlannerViewModel = askedForTheBacklog(scope).also {
        it.saveWithAnswers()
        it.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        settle()
        assertEquals(TaskInputError.RepeatNeedsWeek, it.editor.errorFor(TaskInputField.WEEK))
        assertEquals(Keep.MINE, it.editor.repeatAnswer?.keep)
        assertEquals(it.editor.repeatAnswer, drafts.stored?.repeatAnswer)
    }

    private fun WeeklyPlannerViewModel.pickNextWeek() {
        openEditorWeekPicker()
        selectPickerWeek(thisWeek.next())
        confirmWeekPicker()
    }

    @Test
    fun aScheduleChangedBeforeTheRetryIsAskedAndTheRepeatAnswerStillApplies() = runTest {
        val vm = refusedForTheWeek()
        val task = stored(water.id)
        val moved = TaskDraft(task.title, task.categoryId, task.notes, task.weekStart, thisWeek.date, task.occurrence?.schedule, priority = task.priority)
        tasks.editTask(water.id, moved, today = clock.today())
        val before = stored(water.id)
        assertTrue(before.isRecurring)

        vm.pickNextWeek()
        vm.save()
        settle()
        assertEquals(listOf(EditUnit.SCHEDULE), vm.question.units.map { it.ref.unit })
        assertEquals(before, stored(water.id), "nothing written")
        assertEquals(Keep.MINE, vm.editor.repeatAnswer?.keep)

        vm.answerConflict(UnitRef(EditUnit.SCHEDULE), Keep.MINE)
        vm.saveWithAnswers()
        settle()
        assertNull(vm.uiState.editor)
        assertEquals(thisWeek.next(), stored(water.id).weekStart)
        assertFalse(stored(water.id).isRecurring)
    }

    @Test
    fun theUsersOwnRepeatChangeAsksAgainUntilItIsAnswered() = runTest {
        val vm = refusedForTheWeek()
        val before = stored(water.id)
        vm.pickNextWeek()
        vm.selectRepeat(RepeatRule.DAILY)
        vm.save()
        settle()
        assertEquals(listOf(repeat), vm.question.units.map { it.ref })
        assertEquals(before, stored(water.id), "nothing written")

        // The old answer is gone, also when the question is only closed and the repeat goes back to what it was given for.
        vm.dismissConflict()
        vm.selectRepeat(null)
        vm.save()
        settle()
        assertEquals(listOf(repeat), vm.question.units.map { it.ref })
        assertTrue(vm.question.isOpen)
        assertEquals(before, stored(water.id), "the stored repeat is not taken unseen")

        vm.answerConflict(repeat, Keep.STORED)
        vm.saveWithAnswers()
        settle()
        assertNull(vm.uiState.editor)
        assertTrue(stored(water.id).isRecurring)
        assertEquals(RepeatRule.WEEKLY, stored(water.id).occurrence?.rule)
    }

    @Test
    fun onlyAConfirmedAnswerIsKept() = runTest {
        val vm = askedForTheBacklog()
        vm.dismissConflict()
        settle()
        assertNull(vm.editor.repeatAnswer, "answered, not confirmed")
        assertNull(drafts.stored?.repeatAnswer)
    }

    /** D022-1: the answer was given but not its scope, so the stored repeat is neither replaced nor taken unseen. */
    @Test
    fun aCancelledScopeQuestionAsksAboutTheRepeatAgain() = runTest {
        val vm = askedForTheBacklog()
        val before = stored(water.id)
        vm.saveWithAnswers()
        vm.dismissScopePrompt()
        settle()
        vm.pickNextWeek()
        vm.save()
        settle()
        assertEquals(before, stored(water.id), "nothing written")
        assertTrue(vm.question.isOpen)
        assertEquals(listOf(repeat), vm.question.units.map { it.ref })

        vm.answerConflict(repeat, Keep.MINE)
        vm.saveWithAnswers()
        assertEquals(ScopePrompt(allowThisOccurrence = false), vm.editor.scopePrompt)
        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        settle()
        assertNull(vm.uiState.editor)
        assertEquals(thisWeek.next(), stored(water.id).weekStart)
        assertFalse(stored(water.id).isRecurring)
    }

    @Test
    fun processDeathWhileTheScopeQuestionShowsAsksAboutTheRepeatAgain() = runTest {
        val first = childScope()
        val vm = askedForTheBacklog(first)
        val before = stored(water.id)
        vm.saveWithAnswers()
        assertNotNull(vm.editor.scopePrompt)
        settle()
        first.cancel()

        val restored = viewModel(backgroundScope)
        settle()
        restored.pickNextWeek()
        restored.save()
        settle()
        assertEquals(before, stored(water.id), "nothing written")
        assertTrue(restored.question.isOpen)
        assertEquals(listOf(repeat), restored.question.units.map { it.ref })
    }

    /** D022-2: the restored editor holds the series, so another changed field asks for the scope; one occurrence is no choice. */
    @Test
    fun aRestoredKeptRepeatOffersOnlyThisAndFollowing() = runTest {
        val first = childScope()
        refusedForTheWeek(first)
        first.cancel()

        val restored = viewModel(backgroundScope)
        settle()
        val before = stored(water.id)
        restored.updateTitle("Mine")
        restored.pickNextWeek()
        restored.save()
        assertEquals(ScopePrompt(allowThisOccurrence = false), restored.editor.scopePrompt)
        restored.chooseSaveScope(ChangeScope.THIS_OCCURRENCE)
        settle()
        assertEquals(before, stored(water.id), "nothing written")

        restored.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        settle()
        assertNull(restored.uiState.editor)
        assertEquals("Mine" to thisWeek.next(), stored(water.id).let { it.title to it.weekStart })
        assertFalse(stored(water.id).isRecurring)
    }

    @Test
    fun withOneWriterNothingAsks() = runTest {
        seedShopping()
        val vm = editing(shopping)
        vm.updateTitle("Weekly shop")
        vm.updateSubtask(ChecklistItemId("x1"), "Rye")
        vm.removeSubtask(ChecklistItemId("x2"))
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals(listOf("Rye"), tasks.checklistOf(shopping.id).map { it.title })
    }

    // Process death

    @Test
    fun aRestoredDraftStillKnowsWhatTheUserChanged() = runTest {
        seedShopping()
        val first = childScope()
        val vm = viewModel(first)
        runCurrent()
        vm.startEditing(stored(shopping.id))
        runCurrent()
        vm.updateTitle("Mine")
        settle()
        first.cancel()
        elsewhere(shopping.id) { it.copy(checklist = it.checklist + ChecklistDraftItem(ChecklistItemId("n"), "New"), categoryId = TestCategories.FITNESS.id) }

        val restored = viewModel(backgroundScope)
        settle()
        assertEquals("Shopping", restored.editor.initial.title)
        assertEquals(listOf("Bread", "Eggs"), restored.editor.initial.subtasks.map { it.title })
        restored.save()
        runCurrent()
        assertNull(restored.uiState.editor)
        assertEquals("Mine" to TestCategories.FITNESS.id, stored(shopping.id).let { it.title to it.categoryId })
        assertEquals(listOf("Bread", "Eggs", "New"), tasks.checklistOf(shopping.id).map { it.title })
    }

    /** C-01: the process dies before the checklist loads; the restored editor waits for it and never saves it as empty. */
    @Test
    fun aDraftWrittenBeforeTheChecklistLoadedStaysUnknown() = runTest {
        seedShopping()
        tasks.checklistLoadFailures.add(RuntimeException("disk"))
        val first = childScope()
        val vm = viewModel(first)
        runCurrent()
        vm.startEditing(stored(shopping.id))
        vm.updateTitle("Mine")
        settle()
        first.cancel()
        val draft = assertNotNull(drafts.stored)
        assertTrue(draft.checklistPending)
        assertNull(assertNotNull(draft.baseline).items)

        val restored = viewModel(backgroundScope)
        settle()
        assertEquals(listOf("Bread", "Eggs"), restored.editor.baseline?.items?.map { it.title })
        assertFalse(restored.editor.initial.subtasks.isEmpty())
        restored.save()
        runCurrent()
        assertEquals("Mine", stored(shopping.id).title)
        assertEquals(2, tasks.checklistOf(shopping.id).size)
    }

    @Test
    fun aDraftFromBeforeBaselinesStartsFromTheCurrentTask() = runTest {
        val first = childScope()
        tasks.seed(water)
        val vm = viewModel(first)
        runCurrent()
        vm.startEditing(water)
        vm.updateTitle("Mine")
        settle()
        first.cancel()
        drafts.save(assertNotNull(drafts.stored).copy(baseline = null))
        elsewhere(water.id) { it.copy(title = "Theirs") }
        val restored = viewModel(backgroundScope)
        settle()
        assertEquals("Theirs", restored.editor.initial.title)
        restored.save()
        runCurrent()
        assertEquals("Mine", stored(water.id).title)
    }

    // A deleted task

    @Test
    fun aDeletedTaskOffersTheKeptDraftAsANewTask() = runTest {
        tasks.seedChecklistTask(
            shopping,
            listOf(testChecklistItem("x1", "Bread", checkedAt = clock.now()), testChecklistItem("x2", "Eggs")),
        )
        val vm = editing(shopping)
        vm.updateTitle("Mine")
        vm.selectRepeat(RepeatRule.DAILY)
        tasks.deleteTask(shopping.id)
        vm.save()
        runCurrent()
        assertTrue(vm.editor.showsDeletedPrompt)
        assertEquals(SaveFailure.TASK_MISSING, vm.editor.failure)

        vm.dismissDeletedTask()
        assertFalse(vm.editor.showsDeletedPrompt)
        assertEquals("Mine", vm.editor.fields.title)
        vm.save()
        runCurrent()
        vm.saveAsNewTask()
        settle()

        assertNull(vm.uiState.editor)
        val saved = tasks.tasks.single()
        assertNotEquals(shopping.id, saved.id)
        assertEquals("Mine", saved.title)
        assertNull(saved.occurrence)
        val items = tasks.checklistOf(saved.id)
        assertEquals(listOf("Bread" to false, "Eggs" to false), items.map { it.title to it.isChecked })
        assertTrue(items.none { it.id.value in setOf("x1", "x2") })
        assertNull(drafts.stored)
    }

    @Test
    fun aRestoredDraftOfADeletedTaskIsOfferedAndCanBeDiscarded() = runTest {
        tasks.seed(water)
        val first = childScope()
        val vm = viewModel(first)
        runCurrent()
        vm.startEditing(water)
        vm.updateTitle("Mine")
        settle()
        first.cancel()
        tasks.deleteTask(water.id)

        val restored = viewModel(backgroundScope)
        settle()
        assertTrue(restored.editor.showsDeletedPrompt)
        assertEquals("Mine", restored.editor.fields.title)
        assertNotNull(drafts.stored)
        restored.dismissDeletedTask()
        restored.requestCloseEditor()
        assertTrue(restored.editor.isConfirmingDiscard)
        restored.confirmDiscard()
        settle()
        assertNull(restored.uiState.editor)
        assertNull(drafts.stored)
        assertTrue(tasks.tasks.isEmpty())
    }

    /** The draft moves to the new task's id before the create, so a death right after it never saves twice. */
    @Test
    fun savingAsNewSurvivesProcessDeathWithoutADuplicate() = runTest {
        val first = childScope()
        tasks.seed(water)
        val vm = viewModel(first)
        runCurrent()
        vm.startEditing(water)
        tasks.deleteTask(water.id)
        vm.save()
        runCurrent()
        drafts.clearGate = CompletableDeferred()
        vm.saveAsNewTask()
        settle()
        val saved = tasks.tasks.single()
        assertEquals(saved.id, drafts.stored?.newTaskId, "stored, not yet cleared")
        first.cancel()
        drafts.clearGate = null
        val restored = viewModel(backgroundScope)
        settle()
        assertNull(restored.uiState.editor)
        assertEquals(listOf(saved.id), tasks.tasks.map { it.id })
    }

    /** C-10: no draft write lands after the app's own delete, not even the platform's stop. */
    @Test
    fun theAppsOwnDeleteNeverLeavesADraftBehind() = runTest {
        val vm = editing(water)
        settle()
        val saves = drafts.saveCalls
        vm.updateTitle("Mine")
        tasks.deleteGate = CompletableDeferred()
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        vm.flushDraft()
        settle()
        assertEquals(saves, drafts.saveCalls, "nothing is written while the delete runs")
        tasks.deleteGate?.complete(Unit)
        settle()
        assertNull(vm.uiState.editor)
        assertNull(drafts.stored)
    }

    @Test
    fun aFailedDeleteWritesTheDraftAgain() = runTest {
        val vm = editing(water)
        vm.updateTitle("Mine")
        tasks.deleteFailures.add(RuntimeException("disk"))
        vm.requestDeleteFromEditor()
        vm.confirmEditorDelete()
        settle()
        assertTrue(vm.editor.deleteFailed)
        assertEquals("Mine", drafts.stored?.title)
    }

    // Goals, categories, lists

    @Test
    fun theGoalFormAsksAndKeepsItsTextWhenItsGoalIsGone() = runTest {
        val goals = FakeGoalOperations(tasks = tasks)
        goals.createGoal(GoalDraft("Run", GoalKind.NUMERIC, "50"), GoalId("g"))
        val vm = GoalsViewModel(goals, backgroundScope)
        runCurrent()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.updateName("Mine")
        goals.editGoal(GoalId("g"), GoalDraft("Theirs", GoalKind.NUMERIC, "60"))
        vm.saveForm()
        runCurrent()
        val ref = assertNotNull(vm.uiState.form?.conflict).question.units.single().ref
        assertEquals(EditUnit.NAME, ref.unit)
        assertTrue(vm.back(), "Back closes the question first")
        assertNotNull(vm.uiState.form)
        vm.saveForm()
        runCurrent()
        vm.answerConflict(ref, Keep.MINE)
        vm.saveWithAnswers()
        runCurrent()
        assertNull(vm.uiState.form)
        val saved = assertIs<GoalDetailState.Loaded>(vm.uiState.detail).detail.summary.goal
        assertEquals("Mine" to "60", saved.name to saved.target.format())

        vm.editOpenGoal()
        vm.updateName("Again")
        goals.deleteGoal(GoalId("g"))
        vm.saveForm()
        runCurrent()
        val kept = assertNotNull(vm.uiState.form, "the text is not lost")
        assertEquals("Again" to null, kept.name to kept.goalId)
        assertTrue(kept.isFromDeletedGoal && kept.isChanged)
        vm.saveForm()
        runCurrent()
        val new = goals.stored.single()
        assertEquals("Again", new.name)
        assertTrue(new.id != GoalId("g"), "a new goal, as the old one is deleted")
    }

    @Test
    fun theValuesOfAnOutcomeReadAsWhatTheyAre() {
        val stored = testOutcome("g", "Find a job")
        val mine = stored.copy(status = GoalStatus.PAUSED, plan = "How", targetDate = kotlinx.datetime.LocalDate(2027, 3, 1))
        val units = listOf(EditUnit.STATUS, EditUnit.DESCRIPTION, EditUnit.DATES, EditUnit.PLAN).map { UnitConflict(UnitRef(it), null, null) }
        val rows = goalConflictRows(GoalConflict(EditorConflict(units), mine, stored), EnglishTaskDateFormat)
        val target = EnglishTaskDateFormat.weekdayDayMonth(kotlinx.datetime.LocalDate(2027, 3, 1), withYear = true)
        assertEquals(
            listOf(
                Triple("Status", "Paused", "Active"), Triple("Description", "None", "None"),
                Triple("Dates", "Start date: Not set\nTarget date: $target", "Start date: Not set\nTarget date: Not set"), Triple("Plan", "How", "None"),
            ),
            rows.map { Triple(it.label, it.mine.text, it.stored.text) },
        )
    }

    @Test
    fun theCategoryEditorAsksAndSaysWhenItsCategoryIsGone() = runTest {
        val categories = FakeCategoryOperations()
        val vm = CategoriesViewModel(categories, backgroundScope)
        runCurrent()
        val id = TestCategories.EVENTS.id
        vm.startRename(id)
        vm.updateName("Mine")
        categories.updateCategory(id, "Theirs", null, null)
        vm.save()
        runCurrent()
        val question = assertNotNull(vm.uiState.editor?.conflict).question
        vm.answerConflict(question.units.single().ref, Keep.MINE)
        vm.saveWithAnswers()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals("Mine", vm.uiState.categories?.single { it.id == id }?.name)

        vm.startRename(id)
        vm.updateName("Lost")
        categories.setCategories(TestCategories.all.filter { it.id != id })
        runCurrent()
        assertEquals("This category was deleted on another device. Your changes weren't saved.", vm.uiState.message?.text)
    }

    @Test
    fun theListDialogsAskAndSayWhenTheirSubjectIsGone() = runTest {
        val lists = FakeListOperations(tasks = tasks, clock = clock)
        val list = lists.seedList("Groceries", ListKind.LIST, "Milk")
        val vm = ListsViewModel(lists, clock, { TimeZone.UTC }, FakeCategoryOperations(), backgroundScope)
        runCurrent()
        fun summary() = assertIs<ListsOverviewState.Loaded>(vm.uiState.lists).lists.single()
        vm.requestRename(summary())
        vm.updateRenameName("Mine")
        lists.renameList(list, "Theirs")
        vm.saveRename()
        runCurrent()
        val question = assertNotNull(vm.uiState.rename?.conflict)
        vm.answerConflict(question.units.single().ref, Keep.STORED)
        vm.saveWithAnswers()
        runCurrent()
        assertNull(vm.uiState.rename)
        assertEquals("Theirs", summary().list.name)

        vm.requestRename(summary())
        vm.updateRenameName("Lost")
        lists.deleteList(list)
        vm.saveRename()
        runCurrent()
        val message = assertNotNull(vm.uiState.message)
        assertEquals("This list was deleted on another device. Your changes weren't saved.", ListsText.messageText(message, EnglishWeekRangeFormat))
    }

    // Words

    @Test
    fun valuesReadAsApproved() = runTest {
        val vm = editing(water)
        elsewhere(water.id) { it.copy(dueDate = kotlinx.datetime.LocalDate(2026, 12, 11), reminderAt = LocalDateTime(2026, 12, 10, 9, 0)) }
        vm.setDueToday()
        vm.save()
        runCurrent()
        val conflict = assertNotNull(vm.editor.conflict)
        val format = ConflictFormat(EnglishWeekRangeFormat, EnglishTaskDateFormat, WeekdayNames.English, true, clock.today(), TestCategories.all, emptyList())
        val row = format.rows(conflict, vm.editor.baseline).single()
        assertEquals("Planned day and time", row.label)
        assertTrue(row.mine.text.endsWith(" · No time"), row.mine.text)
        fun text(unit: EditUnit, change: (app.dayflow.task.TaskBaselineFields) -> app.dayflow.task.TaskBaselineFields = { it }): String {
            val side = conflict.mine.copy(fields = change(conflict.mine.fields))
            return format.value(UnitRef(unit), side, conflict.stored)
        }
        assertEquals("None", text(EditUnit.REPEAT))
        assertEquals("Weekly · Mon, Wed", text(EditUnit.REPEAT) {
            it.copy(repeat = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(kotlinx.datetime.DayOfWeek.WEDNESDAY, kotlinx.datetime.DayOfWeek.MONDAY)))
        })
        assertEquals("Every day · ends after 3 occurrences", text(EditUnit.REPEAT) {
            it.copy(repeat = RepeatSchedule(RepeatRule.DAILY), repeatEnd = app.dayflow.task.RepeatEnd.AfterCount(3))
        })
        assertEquals("Notes: Back garden", text(EditUnit.CONTENT))
        assertEquals("No subtasks", text(EditUnit.CONTENT) { it.copy(contentMode = TaskContentMode.CHECKLIST) })
        assertEquals("Backlog · No planned day", text(EditUnit.SCHEDULE) { it.copy(weekStart = null, dueDate = null) })
        assertEquals("Removed", text(EditUnit.SUBTASK))
        assertEquals("This task changed on another device", ConflictText.title(EditorKind.TASK))
    }
}
