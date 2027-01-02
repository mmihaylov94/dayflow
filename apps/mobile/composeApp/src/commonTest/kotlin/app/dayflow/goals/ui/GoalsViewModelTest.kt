package app.dayflow.goals.ui

import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalInputError
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testGoal
import app.dayflow.testing.testOutcome
import app.dayflow.testing.testTask
import app.dayflow.task.ChangeScope
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/**
 * [GoalsViewModel] against [FakeGoalOperations] (V2 section 4): list, form, details, links (with the move confirmation,
 * D-113) and deletion. The link sheet's search is a [app.dayflow.planner.TaskSearchViewModel]; see GoalLinkSearchTest.
 */
class GoalsViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val tasks = FakeTaskOperations(clock)
    private val goals = FakeGoalOperations(clock, tasks)
    private val done = Instant.parse("2026-12-08T10:00:00Z")

    private fun TestScope.newViewModel(): GoalsViewModel = GoalsViewModel(goals, backgroundScope).also { runCurrent() }

    private val GoalsViewModel.list get() = assertIs<GoalListState.Loaded>(uiState.goals).goals
    private val GoalsViewModel.detail get() = assertIs<GoalDetailState.Loaded>(uiState.detail).detail

    @Test
    fun theListShowsEveryGoalWithItsActualTotals() = runTest {
        goals.seed(testGoal("g1", name = "Finish work tasks", target = "3"), testGoal("g2", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        tasks.seed(
            testTask("a", weekStart = thisWeek, completedAt = done, goalId = GoalId("g1")),
            testTask("b", weekStart = thisWeek, completedAt = done, goalId = GoalId("g1")),
            testTask("c", weekStart = thisWeek, goalId = GoalId("g1")),
        )

        val vm = newViewModel()

        assertEquals(
            listOf("2 / 3 tasks completed", "12.5 / 50 km"),
            vm.list.map { GoalsText.progressText(it) },
        )
    }

    @Test
    fun anEmptyListAndAFailedListWithRetry() = runTest {
        goals.failObserve = IllegalStateException("down")
        val vm = newViewModel()
        assertEquals(GoalListState.Failed, vm.uiState.goals)

        goals.failObserve = null
        vm.retryGoals()
        runCurrent()

        assertEquals(emptyList(), vm.list)
    }

    @Test
    fun anInvalidFormShowsItsErrorsOnlyAfterSaveAndStoresNothing() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateTarget("0")
        assertEquals(emptyList(), assertNotNull(vm.uiState.form).errors, "no errors before the first Save")

        vm.saveForm()
        runCurrent()

        val form = assertNotNull(vm.uiState.form)
        assertEquals(listOf(GoalInputError.NameBlank, GoalInputError.TargetNotPositive), form.errors)
        assertEquals(0, goals.createCalls)

        vm.updateName("Run")
        vm.updateTarget("50")
        vm.updateCurrent("-1")
        assertEquals(listOf<GoalInputError>(GoalInputError.CurrentNegative), assertNotNull(vm.uiState.form).errors)
    }

    @Test
    fun creatingAGoalStoresItAndOpensItsDetails() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Finish work tasks")
        vm.selectKind(GoalKind.LINKED_TASKS)
        vm.updateTarget("3")

        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        val goal = goals.stored.single()
        assertEquals("Finish work tasks" to GoalKind.LINKED_TASKS, goal.name to goal.kind)
        assertEquals(goal.id, vm.uiState.openGoalId)
        assertEquals(0, vm.detail.linkedTasks.size)
    }

    @Test
    fun aFailedSaveKeepsTheFormAndARetryUsesTheSameId() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Run")
        vm.updateTarget("50")
        goals.failNext.add(IllegalStateException("disk"))

        vm.saveForm()
        runCurrent()
        assertTrue(assertNotNull(vm.uiState.form).failed)
        val id = assertNotNull(vm.uiState.form).newGoalId

        vm.saveForm()
        runCurrent()

        assertEquals(listOf(id), goals.stored.map { it.id })
    }

    @Test
    fun editingAGoalPrefillsTheStoredValuesAndSaves() = runTest {
        goals.seed(testGoal("g", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.editOpenGoal()
        val form = assertNotNull(vm.uiState.form)
        assertEquals(listOf("Run", "50", "km", "12.5"), listOf(form.name, form.targetText, form.unit, form.currentText))
        vm.updateCurrent("20")
        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        assertEquals("20 / 50 km", GoalsText.progressText(vm.detail.summary))
    }

    /** The form has no fields for an outcome's details yet, so saving its name must not lose them. */
    @Test
    fun savingAnOutcomeKeepsWhatTheFormDoesNotShow() = runTest {
        val outcome = testOutcome("g", "Find a job", GoalStatus.PAUSED, "Why\n", "How", LocalDate(2027, 1, 4), LocalDate(2027, 3, 1))
        goals.seed(outcome)
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.editOpenGoal()
        assertFalse(assertNotNull(vm.uiState.form).isChanged)
        vm.updateName("Find a better job")
        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        val saved = goals.stored.single()
        assertEquals(outcome.copy(name = "Find a better job", updatedAt = saved.updatedAt), saved)
        assertEquals("No tasks yet", GoalsText.progressText(vm.detail.summary))
    }

    @Test
    fun aTappedTaskWithNoGoalLinksAtOnceTheSheetStaysOpenAndUnlinkKeepsTheTask() = runTest {
        goals.seed(testGoal("g", target = "3"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek, completedAt = done), testTask("b", title = "Backlog", weekStart = null))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.openPicker()
        assertEquals(GoalPickerState(GoalId("g")), vm.uiState.picker, "the sheet opens on the hint, nothing asked")
        vm.requestLink(tasks.tasks.single { it.title == "Brief" })
        runCurrent()

        assertEquals("1 / 3 tasks completed", GoalsText.progressText(vm.detail.summary))
        assertEquals(listOf<Pair<GoalId?, TaskId>>(GoalId("g") to TaskId("a")), goals.linkCalls)
        assertNull(assertNotNull(vm.uiState.picker, "the sheet stays open").replaceConfirmation)

        vm.dismissPicker()
        vm.unlink(vm.detail.linkedTasks.single())
        runCurrent()

        assertEquals("0 / 3 tasks completed", GoalsText.progressText(vm.detail.summary))
        assertTrue(assertNotNull(tasks.tasks.single { it.title == "Brief" }).isCompleted, "the task itself is unchanged")
    }

    @Test
    fun aRequestWithoutTheSheetOrForATaskAlreadyOnThisGoalChangesNothing() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", weekStart = thisWeek, goalId = GoalId("g")), testTask("b", weekStart = thisWeek))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.requestLink(tasks.tasks.single { it.id == TaskId("b") })
        runCurrent()
        assertEquals(emptyList(), goals.linkCalls, "no sheet, no link")

        vm.openPicker()
        vm.requestLink(tasks.tasks.single { it.id == TaskId("a") })
        runCurrent()

        assertEquals(emptyList(), goals.linkCalls, "already linked here: a no-op")
        assertNull(assertNotNull(vm.uiState.picker).replaceConfirmation)
    }

    @Test
    fun aTaskOnAnotherGoalAsksFirstAndMoveRelinksItWhileCancelKeepsItsGoal() = runTest {
        goals.seed(testGoal("g", name = "Fitness"), testGoal("o", name = "Read"))
        tasks.seed(testTask("a", title = "Run", weekStart = thisWeek, goalId = GoalId("o")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.openPicker()

        vm.requestLink(tasks.tasks.single())
        runCurrent()
        val asked = assertNotNull(assertNotNull(vm.uiState.picker).replaceConfirmation)
        assertEquals(TaskId("a"), asked.id)
        assertEquals(emptyList(), goals.linkCalls, "nothing changes before Move")
        assertEquals("Read", vm.goalName(GoalId("o")))
        assertEquals("Move “Run” to Fitness?", GoalsText.replaceTitle(asked.title, vm.goalName(GoalId("g"))))

        vm.dismissReplace()
        runCurrent()
        assertNull(assertNotNull(vm.uiState.picker, "Cancel returns to the sheet").replaceConfirmation)
        assertEquals(GoalId("o"), tasks.tasks.single().goalId)

        vm.requestLink(tasks.tasks.single())
        vm.confirmReplace()
        runCurrent()

        assertEquals(GoalId("g"), tasks.tasks.single().goalId)
        assertEquals(listOf<Pair<GoalId?, TaskId>>(GoalId("g") to TaskId("a")), goals.linkCalls)
        val picker = assertNotNull(vm.uiState.picker, "the sheet stays open after Move")
        assertNull(picker.replaceConfirmation)
        assertEquals(1, vm.detail.linkedTasks.size)
        assertEquals(0, vm.list.single { it.goal.id == GoalId("o") }.linkedCount, "removed from the other goal")
    }

    @Test
    fun aDuplicateLinkTapWhileTheFirstIsPendingIsIgnored() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", weekStart = thisWeek))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.openPicker()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        val task = tasks.tasks.single()

        vm.requestLink(task)
        vm.requestLink(task)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, goals.linkCalls.size)
        assertTrue(vm.uiState.pendingLinks.isEmpty())
    }

    private fun TestScope.openSheet(goal: String = "g"): GoalsViewModel = newViewModel().also { vm ->
        vm.openGoal(GoalId(goal))
        runCurrent()
        vm.openPicker()
    }

    private fun task(id: String) = tasks.tasks.single { it.id == TaskId(id) }

    private val GoalsViewModel.notice get() = assertNotNull(uiState.picker).notice

    @Test
    fun aFailedLinkShowsInTheSheetNotTheSnackbarAndRetryLinksOnce() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek))
        val vm = openSheet()
        goals.failNext.add(IllegalStateException("disk"))

        vm.requestLink(task("a"))
        runCurrent()

        val failed = assertIs<GoalsMessage.WriteFailed>(vm.notice)
        assertEquals("Couldn't link “Brief”.", GoalsText.messageText(failed))
        assertNull(vm.uiState.message, "nothing goes to the snackbar behind the sheet")
        assertTrue(vm.uiState.pendingLinks.isEmpty())

        vm.retrySheetWrite(task("a"))
        vm.retrySheetWrite(task("a"))
        runCurrent()

        assertEquals(GoalId("g"), task("a").goalId)
        assertEquals(2, goals.linkCalls.size, "the failed write and exactly one retry")
        assertNull(vm.notice, "Retry is single-shot")
    }

    @Test
    fun aRepeatedFailureShowsTheNoticeAgainAndDismissWritesNothing() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek))
        val vm = openSheet()
        goals.failNext.add(IllegalStateException("disk"))
        goals.failNext.add(IllegalStateException("disk again"))

        vm.requestLink(task("a"))
        runCurrent()
        val first = assertIs<GoalsMessage.WriteFailed>(vm.notice)
        vm.retrySheetWrite(task("a"))
        runCurrent()
        val second = assertIs<GoalsMessage.WriteFailed>(vm.notice, "the retry failed too")
        assertTrue(second.id != first.id, "a new notice, announced again")

        vm.dismissSheetNotice()
        runCurrent()

        assertNull(vm.notice)
        assertNull(task("a").goalId)
        assertEquals(2, goals.linkCalls.size, "Dismiss writes nothing")
    }

    @Test
    fun aRetryAfterTheTaskWasLinkedElsewhereAsksTheMoveQuestionInsteadOfMovingIt() = runTest {
        goals.seed(testGoal("g", name = "Fitness"), testGoal("o", name = "Read"))
        tasks.seed(testTask("a", title = "Run", weekStart = thisWeek))
        val vm = openSheet()
        goals.failNext.add(IllegalStateException("disk"))
        vm.requestLink(task("a"))
        runCurrent()
        goals.linkTask(GoalId("o"), TaskId("a"))
        runCurrent()
        val writes = goals.linkCalls.size

        vm.retrySheetWrite(task("a"))
        runCurrent()

        assertEquals(TaskId("a"), assertNotNull(vm.uiState.picker).replaceConfirmation?.id, "the existing move question")
        assertEquals(GoalId("o"), task("a").goalId, "not moved silently")
        assertEquals(writes, goals.linkCalls.size)
    }

    @Test
    fun aRetryOfAConfirmedMoveRepeatsItWhileTheTaskIsStillOnThatGoal() = runTest {
        goals.seed(testGoal("g"), testGoal("o"))
        tasks.seed(testTask("a", weekStart = thisWeek, goalId = GoalId("o")))
        val vm = openSheet()
        vm.requestLink(task("a"))
        goals.failNext.add(IllegalStateException("disk"))
        vm.confirmReplace()
        runCurrent()
        assertIs<GoalsMessage.WriteFailed>(vm.notice)
        val writes = goals.linkCalls.size

        vm.retrySheetWrite(task("a"))
        runCurrent()

        assertNull(assertNotNull(vm.uiState.picker).replaceConfirmation, "already confirmed: not asked again")
        assertEquals(GoalId("g"), task("a").goalId)
        assertEquals(writes + 1, goals.linkCalls.size, "exactly one more write")
    }

    @Test
    fun aMissingTaskShowsInTheSheetAndAStaleRetryIsDropped() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek), testTask("b", title = "Plan", weekStart = thisWeek))
        val vm = openSheet()
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        vm.requestLink(task("a"))
        runCurrent()
        tasks.deleteTask(TaskId("a"), ChangeScope.THIS_OCCURRENCE)
        gate.complete(Unit)
        runCurrent()
        goals.gate = null

        val missing = assertIs<GoalsMessage.LinkTargetMissing>(vm.notice)
        assertEquals("That task or goal no longer exists.", GoalsText.messageText(missing))
        assertNull(vm.uiState.message)

        goals.failNext.add(IllegalStateException("disk"))
        vm.requestLink(task("b"))
        runCurrent()
        assertIs<GoalsMessage.WriteFailed>(vm.notice, "the latest outcome replaces the older one")
        val writes = goals.linkCalls.size
        vm.retrySheetWrite(null)
        runCurrent()
        assertNull(vm.notice)
        assertEquals(writes, goals.linkCalls.size, "a task no longer listed is not retried")
    }

    @Test
    fun aNewTapOnTheTaskSupersedesItsNoticeSoTheOldRetryCannotRun() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", weekStart = thisWeek))
        val vm = openSheet()
        goals.failNext.add(IllegalStateException("disk"))
        vm.requestLink(task("a"))
        runCurrent()

        vm.requestLink(task("a"))
        runCurrent()
        assertNull(vm.notice)
        vm.retrySheetWrite(task("a"))
        runCurrent()

        assertEquals(2, goals.linkCalls.size, "the failed tap and the new tap; no retry")
        assertEquals(GoalId("g"), task("a").goalId)
    }

    @Test
    fun aFailedLinkAfterTheSheetClosedGoesToTheSnackbarWithoutRetry() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek))
        val vm = openSheet()
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        goals.failNext.add(IllegalStateException("disk"))
        vm.requestLink(task("a"))
        runCurrent()
        vm.dismissPicker()
        gate.complete(Unit)
        runCurrent()

        val message = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertNull(GoalsText.messageAction(message), "only the sheet can re-check a link")
        vm.onMessageAction(message)
        runCurrent()
        assertEquals(1, goals.linkCalls.size)
    }

    /**
     * Links task "a" in goal "g"'s sheet with the write held, then moves to goal "o"'s sheet; [meanwhile] runs before
     * the held write fails.
     */
    private suspend fun TestScope.linkThenMoveToAnotherGoalsSheet(meanwhile: suspend () -> Unit = {}): GoalsViewModel {
        val vm = openSheet("g")
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        vm.requestLink(task("a"))
        runCurrent()
        goals.gate = null
        vm.dismissPicker()
        vm.closeGoal()
        vm.openGoal(GoalId("o"))
        runCurrent()
        vm.openPicker()
        meanwhile()
        runCurrent()
        goals.failNext.add(IllegalStateException("disk"))
        gate.complete(Unit)
        runCurrent()
        return vm
    }

    @Test
    fun aFailedLinkForAnotherGoalShowsInTheOpenSheetNamingItsGoalWithDismissOnly() = runTest {
        goals.seed(testGoal("g", name = "Fitness"), testGoal("o", name = "Reading"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek))
        val vm = linkThenMoveToAnotherGoalsSheet()

        val notice = assertIs<GoalsMessage.LinkFailedElsewhere>(vm.notice, "shown in the open sheet, not the hidden snackbar")
        assertEquals("Couldn't link “Brief” to Fitness.", GoalsText.messageText(notice))
        assertNull(vm.uiState.message)
        assertFalse(assertNotNull(vm.uiState.picker).noticeRetryable(task("a")), "no Retry")
        assertNull(GoalsText.messageAction(notice))
        assertEquals(1, goals.linkCalls.size)

        vm.retrySheetWrite(task("a"))
        runCurrent()
        assertEquals(1, goals.linkCalls.size, "nothing can retry it")
        assertNotNull(vm.notice, "only Dismiss closes it")
        vm.dismissSheetNotice()
        runCurrent()
        assertNull(vm.notice)
        assertEquals(1, goals.linkCalls.size, "Dismiss writes nothing")
        assertNull(task("a").goalId)

        // Retry is offered only when it can act: this sheet's goal, the task listed and not already linked here.
        val failed = GoalsMessage.WriteFailed(1, GoalWrite.Link(GoalId("g"), TaskId("a"), "Brief"))
        assertFalse(GoalPickerState(GoalId("o"), notice = failed).noticeRetryable(task("a")), "another goal's link")
        assertTrue(GoalPickerState(GoalId("g"), notice = failed).noticeRetryable(task("a")))
        assertFalse(GoalPickerState(GoalId("g"), notice = failed).noticeRetryable(null), "the task is not listed")
        assertFalse(
            GoalPickerState(GoalId("g"), notice = failed).noticeRetryable(task("a").copy(goalId = GoalId("g"))),
            "already linked here",
        )
    }

    @Test
    fun aFailedLinkForADeletedGoalNamesItByTheNameTheWriteCaptured() = runTest {
        goals.seed(testGoal("g", name = "Fitness"), testGoal("o", name = "Reading"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek))
        val vm = linkThenMoveToAnotherGoalsSheet(meanwhile = { goals.deleteGoal(GoalId("g")) })

        assertNull(vm.goalName(GoalId("g")), "the goal is gone")
        val notice = assertIs<GoalsMessage.LinkFailedElsewhere>(vm.notice)
        assertEquals("Couldn't link “Brief” to Fitness.", GoalsText.messageText(notice))
        assertEquals("Couldn't link “Brief” to this goal.", GoalsText.linkFailedTo("Brief", null), "no name known at all")
    }

    @Test
    fun anUnlinkFailureOffersNoRetryOnceItsGoalsDetailsAreClosed() = runTest {
        goals.seed(testGoal("g"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek, goalId = GoalId("g")), testTask("b", title = "Plan", weekStart = thisWeek, goalId = GoalId("g")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        // Failed while the details are open: Retry, until the details close; then shown again without it.
        goals.failNext.add(IllegalStateException("disk"))
        vm.unlink(task("a"))
        runCurrent()
        val open = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals(GoalsText.RETRY, GoalsText.messageAction(open))
        vm.closeGoal()
        val closed = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertTrue(closed.id != open.id, "a new message replaces the one with Retry")
        assertNull(GoalsText.messageAction(closed))
        assertEquals("Couldn't unlink “Brief”.", GoalsText.messageText(closed))
        vm.onMessageAction(open)
        vm.onMessageAction(closed)
        runCurrent()
        assertEquals(1, goals.linkCalls.size, "neither the old nor the new message retries")

        // Failed only after the details closed (a slow write): no Retry from the start.
        vm.openGoal(GoalId("g"))
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        goals.failNext.add(IllegalStateException("disk"))
        vm.unlink(task("b"))
        runCurrent()
        vm.closeGoal()
        gate.complete(Unit)
        runCurrent()
        val late = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals(TaskId("b"), (late.write as GoalWrite.Unlink).taskId)
        assertNull(GoalsText.messageAction(late))
        assertEquals(GoalId("g"), task("b").goalId)
    }

    @Test
    fun aSnackbarUnlinkRetryRunsOnlyWhileTheGoalStillListsTheTask() = runTest {
        goals.seed(testGoal("g"), testGoal("o"))
        tasks.seed(testTask("a", title = "Brief", weekStart = thisWeek, goalId = GoalId("g")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        goals.failNext.add(IllegalStateException("disk"))
        goals.failNext.add(IllegalStateException("disk"))

        vm.unlink(task("a"))
        runCurrent()
        val first = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals(GoalsText.RETRY, GoalsText.messageAction(first))
        vm.onMessageAction(first)
        runCurrent()
        val second = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message, "retried while still linked; failed again")

        goals.linkTask(GoalId("o"), TaskId("a"))
        runCurrent()
        val writes = goals.linkCalls.size
        vm.onMessageAction(second)
        runCurrent()
        assertEquals(writes, goals.linkCalls.size, "linked elsewhere since: not unlinked")
        assertEquals(GoalId("o"), task("a").goalId)
    }

    @Test
    fun deletingAGoalAsksFirstThenKeepsItsTasks() = runTest {
        goals.seed(testGoal("g", name = "Finish work tasks"))
        tasks.seed(testTask("a", weekStart = thisWeek, completedAt = done, goalId = GoalId("g")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        vm.requestDelete()
        assertEquals("Delete “Finish work tasks”?", GoalsText.deleteTitle(assertNotNull(vm.uiState.deleteConfirmation).name))
        assertEquals(0, goals.deleteCalls, "nothing is deleted before the confirmation")
        vm.dismissDelete()
        assertNull(vm.uiState.deleteConfirmation)
        assertEquals(1, goals.stored.size)

        vm.requestDelete()
        vm.confirmDelete()
        runCurrent()

        assertEquals(emptyList(), goals.stored)
        assertNull(vm.uiState.openGoalId, "the list shows again")
        assertIs<GoalsMessage.GoalDeleted>(vm.uiState.message)
        val task = tasks.tasks.single()
        assertTrue(task.isCompleted)
        assertNull(task.goalId)
    }

    @Test
    fun backClosesTheMoveConfirmationThenTheSheetThenTheDeleteConfirmationThenTheFormThenTheDetails() = runTest {
        goals.seed(testGoal("g"), testGoal("o"))
        tasks.seed(testTask("a", weekStart = thisWeek, goalId = GoalId("o")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.requestDelete()
        vm.openPicker()
        vm.requestLink(tasks.tasks.single())

        assertTrue(vm.back())
        assertNull(assertNotNull(vm.uiState.picker).replaceConfirmation, "the move confirmation first")
        assertTrue(vm.back())
        assertNull(vm.uiState.picker)
        assertNotNull(vm.uiState.deleteConfirmation)
        assertTrue(vm.back())
        assertNull(vm.uiState.deleteConfirmation)
        assertNotNull(vm.uiState.form)
        assertTrue(vm.back())
        assertNull(vm.uiState.form)
        assertNotNull(vm.uiState.openGoalId)
        assertTrue(vm.back())
        assertNull(vm.uiState.openGoalId)
        assertFalse(vm.back(), "the caller leaves Goals")
        assertEquals(emptyList(), goals.linkCalls)
    }

    // Unsaved-change protection (F001 G3)

    private val GoalsViewModel.form get() = assertNotNull(uiState.form)

    private fun GoalsViewModel.values() = form.let { listOf(it.name, it.kind.name, it.targetText, it.unit, it.currentText) }

    @Test
    fun anUnchangedFormOrOneChangedBackClosesAtOnceAndFocusReturnsToItsButton() = runTest {
        goals.seed(testGoal("g", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        val vm = newViewModel()

        vm.startNewGoal()
        vm.requestCloseForm()
        assertNull(vm.uiState.form, "an untouched New goal closes at once")
        assertTrue(vm.uiState.focusFormOpener, "focus goes back to New goal")
        vm.formOpenerFocused()
        assertFalse(vm.uiState.focusFormOpener)

        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.updateName("Run more")
        vm.updateName("Run")
        vm.selectKind(GoalKind.LINKED_TASKS)
        vm.selectKind(GoalKind.NUMERIC)
        vm.updateTarget("")
        vm.updateTarget("50")
        assertFalse(vm.form.isChanged, "every value is back to what the form opened with")
        assertTrue(vm.back())
        assertNull(vm.uiState.form, "Back closes it at once")
        assertTrue(vm.uiState.focusFormOpener, "focus goes back to Edit goal")
        assertEquals(0, goals.createCalls)
    }

    @Test
    fun theComparisonIsByExactStrings() = runTest {
        goals.seed(testGoal("g", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()

        vm.updateTarget("50.0")
        assertTrue(vm.form.isChanged, "the same number typed differently still counts as a change")
        vm.updateTarget("50")
        vm.updateUnit("km ")
        assertTrue(vm.form.isChanged)
    }

    @Test
    fun aChangedFormAsksAndKeepEditingKeepsEveryValueWithFocusOnName() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Run")
        vm.updateTarget("50")
        vm.updateUnit("km")
        val typed = vm.values()

        vm.requestCloseForm()
        assertTrue(vm.form.confirmingDiscard, "Cancel or a tap outside asks first")
        assertEquals(typed, vm.values())
        vm.requestCloseForm()
        assertTrue(vm.form.confirmingDiscard, "asking again changes nothing")

        vm.keepEditing()
        assertFalse(vm.form.confirmingDiscard)
        assertEquals(typed, vm.values(), "Keep editing keeps every value")
        assertEquals(GoalFormFocus.NAME, vm.form.focus)
        vm.formFocusHandled()
        assertNull(vm.form.focus)

        assertTrue(vm.back())
        assertTrue(vm.form.confirmingDiscard, "Back asks too")
        assertTrue(vm.back())
        assertFalse(vm.form.confirmingDiscard, "Back on the question acts as Keep editing")
        assertEquals(typed, vm.values())
        assertFalse(vm.uiState.focusFormOpener)
        assertEquals(0, goals.createCalls, "nothing is saved")
    }

    @Test
    fun discardClosesTheFormAndSavesNothing() = runTest {
        goals.seed(testGoal("g", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.updateCurrent("20")

        vm.confirmDiscard()
        assertNotNull(vm.uiState.form, "Discard does nothing before the question shows")
        vm.requestCloseForm()
        vm.confirmDiscard()
        runCurrent()

        assertNull(vm.uiState.form)
        assertTrue(vm.uiState.focusFormOpener, "focus goes back to Edit goal")
        assertEquals("12.5 / 50 km", GoalsText.progressText(vm.detail.summary), "the stored goal is unchanged")
        assertEquals("12.5", goals.stored.single().current.format())
    }

    @Test
    fun whileSavingNothingClosesOrChangesTheForm() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Run")
        vm.updateTarget("50")
        val gate = CompletableDeferred<Unit>()
        goals.gate = gate

        vm.saveForm()
        runCurrent()
        assertTrue(vm.form.isSaving)
        vm.requestCloseForm()
        assertTrue(vm.back(), "Back is used up while saving")
        vm.updateName("Walk")
        vm.selectKind(GoalKind.LINKED_TASKS)
        vm.saveForm()
        assertFalse(vm.form.confirmingDiscard, "no question while saving")
        assertEquals(listOf("Run", "NUMERIC", "50", "", ""), vm.values())

        gate.complete(Unit)
        runCurrent()

        assertNull(vm.uiState.form)
        assertEquals(1, goals.createCalls, "one write")
        assertEquals("Run", goals.stored.single().name)
        assertEquals(goals.stored.single().id, vm.uiState.openGoalId, "a created goal opens its details")
        assertTrue(vm.uiState.focusFormOpener, "focus goes to the new goal's Edit goal (AC6.8)")
    }

    @Test
    fun aFailedSaveKeepsTheValuesMovesFocusToSaveAndClosingStillAsks() = runTest {
        val vm = newViewModel()
        vm.startNewGoal()
        vm.updateName("Run")
        vm.updateTarget("50")
        goals.failNext.add(IllegalStateException("disk"))

        vm.saveForm()
        runCurrent()

        assertTrue(vm.form.failed)
        assertFalse(vm.form.isSaving)
        assertEquals(listOf("Run", "NUMERIC", "50", "", ""), vm.values())
        assertEquals(GoalFormFocus.SAVE, vm.form.focus)
        vm.formFocusHandled()

        vm.requestCloseForm()
        assertTrue(vm.form.confirmingDiscard, "the values still differ, so closing asks")
        vm.keepEditing()
        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        assertEquals("Run", goals.stored.single().name)
    }

    // Post-v2 smoke fixes: the full-screen editor's Delete goal (AC6.6 to AC6.9)

    private fun TestScope.editingSavedGoal(): GoalsViewModel {
        goals.seed(testGoal("g", name = "Finish work tasks", target = "3"))
        tasks.seed(testTask("a", weekStart = thisWeek, completedAt = done, goalId = GoalId("g")))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.updateName("Renamed but not saved")
        return vm
    }

    @Test
    fun deletingFromEditGoalNamesTheSavedGoalAndClosesTheEditorAndTheDetails() = runTest {
        val vm = editingSavedGoal()

        vm.requestDelete()
        val confirmation = assertNotNull(vm.uiState.deleteConfirmation)
        assertEquals(GoalDeleteConfirmation(GoalId("g"), "Finish work tasks"), confirmation, "the saved goal, not the edited name")
        assertFalse(vm.form.confirmingDiscard, "no discard question with the delete one")
        vm.confirmDelete()
        runCurrent()

        assertEquals(1, goals.deleteCalls)
        assertEquals(emptyList(), goals.stored)
        assertNull(vm.uiState.form, "the editor closes")
        assertNull(vm.uiState.deleteConfirmation)
        assertNull(vm.uiState.openGoalId, "the list shows")
        assertEquals(GoalDetailState.Loading, vm.uiState.detail, "the details are cleared")
        assertIs<GoalsMessage.GoalDeleted>(vm.uiState.message)
        assertEquals("Goal deleted.", GoalsText.messageText(assertNotNull(vm.uiState.message)))
        assertTrue(vm.uiState.focusFormOpener, "focus goes to New goal")
        val task = tasks.tasks.single()
        assertTrue(task.isCompleted, "the linked task stays")
        assertNull(task.goalId, "only its link goes")
        assertFalse(vm.back(), "nothing is left open over the list")
    }

    @Test
    fun deleteIsOnlyOfferedForASavedGoalAndNotWhileSavingAskingOrDeleting() = runTest {
        val vm = editingSavedGoal()
        vm.requestCloseForm()
        assertTrue(vm.form.confirmingDiscard)
        vm.requestDelete()
        assertNull(vm.uiState.deleteConfirmation, "not over the discard question")
        vm.keepEditing()

        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        vm.saveForm()
        runCurrent()
        assertTrue(vm.form.isSaving)
        vm.requestDelete()
        assertNull(vm.uiState.deleteConfirmation, "not while saving")
        gate.complete(Unit)
        runCurrent()
        goals.gate = null
        assertNull(vm.uiState.form)

        // R2 m5: with the saved goal's details still loaded underneath, the open Create goal form decides: no delete,
        // rather than falling back to the loaded details' goal.
        assertEquals(GoalId("g"), vm.uiState.openGoalId)
        assertEquals(GoalId("g"), vm.detail.summary.goal.id, "the details are loaded")
        vm.startNewGoal()
        assertNull(vm.form.goalId)
        vm.requestDelete()
        assertNull(vm.uiState.deleteConfirmation, "Create goal has no delete")
        assertEquals(0, goals.deleteCalls)
    }

    @Test
    fun aSnackbarRetryOfAFailedDeleteWaitsWhileTheFormSavesAndItsMessageStays() = runTest {
        // R2 M2: the editor's controls are off while it saves, but the snackbar is not; its Retry must not delete then.
        val vm = editingSavedGoal()
        goals.failNext.add(IllegalStateException("disk"))
        vm.requestDelete()
        vm.confirmDelete()
        runCurrent()
        val failed = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals(1, goals.deleteCalls)

        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        vm.saveForm()
        runCurrent()
        assertTrue(vm.form.isSaving)

        vm.onMessageAction(failed)
        runCurrent()

        assertEquals(1, goals.deleteCalls, "no delete while the form saves")
        assertFalse(vm.uiState.isDeleting)
        val kept = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message, "the failure and its Retry stay offered")
        assertEquals(failed.write, kept.write)
        assertTrue(kept.retryable)
        assertEquals(GoalsText.RETRY, GoalsText.messageAction(kept))
        assertTrue(kept.id != failed.id, "shown again as a new snackbar")

        gate.complete(Unit)
        runCurrent()
        goals.gate = null
        assertNull(vm.uiState.form, "the save finished undisturbed")
        assertEquals("Renamed but not saved", goals.stored.single().name)

        // Once the save is done, the kept Retry deletes.
        vm.onMessageAction(kept)
        runCurrent()
        assertEquals(2, goals.deleteCalls)
        assertEquals(emptyList(), goals.stored)
        assertIs<GoalsMessage.GoalDeleted>(vm.uiState.message)
    }

    @Test
    fun whileTheDeleteQuestionShowsOrItsDeleteRunsTheEditorNeitherClosesNorSavesAndDuplicatesAreIgnored() = runTest {
        val vm = editingSavedGoal()
        vm.requestDelete()

        vm.requestCloseForm()
        vm.saveForm()
        assertFalse(vm.form.confirmingDiscard, "a discard question never stacks on the delete one")
        assertFalse(vm.form.isSaving)
        vm.requestDelete()
        assertEquals("Finish work tasks", assertNotNull(vm.uiState.deleteConfirmation).name)

        val gate = CompletableDeferred<Unit>()
        goals.gate = gate
        vm.confirmDelete()
        runCurrent()
        assertTrue(vm.uiState.isDeleting)
        vm.confirmDelete()
        vm.dismissDelete()
        vm.requestCloseForm()
        vm.updateName("Typed while deleting")
        assertTrue(vm.back(), "Back is used up while the delete runs")
        assertNotNull(vm.uiState.deleteConfirmation, "the question stays while its delete runs")
        assertEquals("Renamed but not saved", vm.form.name)
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, goals.deleteCalls, "one write")
        assertNull(vm.uiState.form)
        assertNull(vm.uiState.openGoalId)
    }

    @Test
    fun cancellingTheDeleteKeepsEveryEditAndBackThenAsksAboutThem() = runTest {
        val vm = editingSavedGoal()
        vm.requestDelete()

        assertTrue(vm.back(), "Back closes the delete question first")
        assertNull(vm.uiState.deleteConfirmation)
        assertEquals("Renamed but not saved", vm.form.name, "the edits stay")
        vm.requestDelete()
        vm.dismissDelete()
        assertEquals("Renamed but not saved", vm.form.name)
        assertEquals(0, goals.deleteCalls)

        assertTrue(vm.back())
        assertTrue(vm.form.confirmingDiscard, "then the discard question")
        assertTrue(vm.back())
        assertFalse(vm.form.confirmingDiscard)
        vm.requestCloseForm()
        vm.confirmDiscard()
        assertNull(vm.uiState.form)
        assertNotNull(vm.uiState.openGoalId, "then the details")
        assertTrue(vm.uiState.focusFormOpener, "focus goes back to Edit goal")
    }

    @Test
    fun aFailedDeleteKeepsTheEditorWithItsEditsAndRetryThenClosesEverything() = runTest {
        val vm = editingSavedGoal()
        goals.failNext.add(IllegalStateException("disk"))

        vm.requestDelete()
        vm.confirmDelete()
        runCurrent()

        val failed = assertIs<GoalsMessage.WriteFailed>(vm.uiState.message)
        assertEquals(GoalWrite.Delete(GoalId("g"), "Finish work tasks"), failed.write)
        assertEquals("Couldn't delete “Finish work tasks”.", GoalsText.messageText(failed))
        assertEquals(GoalsText.RETRY, GoalsText.messageAction(failed))
        assertNull(vm.uiState.deleteConfirmation)
        assertFalse(vm.uiState.isDeleting)
        assertEquals("Renamed but not saved", vm.form.name, "the edits stay")
        assertEquals(1, goals.stored.size)

        vm.onMessageAction(failed)
        runCurrent()

        assertEquals(2, goals.deleteCalls)
        assertEquals(emptyList(), goals.stored)
        assertNull(vm.uiState.form, "Retry's success closes the editor too")
        assertNull(vm.uiState.openGoalId, "and the details")
        assertIs<GoalsMessage.GoalDeleted>(vm.uiState.message)
        assertNull(tasks.tasks.single().goalId)
    }

    @Test
    fun savingAnEditReturnsToTheDetailsWithFocusOnEditGoal() = runTest {
        goals.seed(testGoal("g", name = "Run", kind = GoalKind.NUMERIC, target = "50", current = "12.5", unit = "km"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()
        vm.editOpenGoal()
        vm.updateCurrent("20")

        vm.saveForm()
        runCurrent()

        assertNull(vm.uiState.form)
        assertEquals(GoalId("g"), vm.uiState.openGoalId, "the details show again")
        assertTrue(vm.uiState.focusFormOpener, "focus goes back to Edit goal")
        assertEquals("20", goals.stored.single().current.format())
    }

    @Test
    fun aGoalDeletedElsewhereShowsAsMissing() = runTest {
        goals.seed(testGoal("g"))
        val vm = newViewModel()
        vm.openGoal(GoalId("g"))
        runCurrent()

        goals.deleteGoal(GoalId("g"))
        runCurrent()

        assertEquals(GoalDetailState.Missing, vm.uiState.detail)
    }
}
