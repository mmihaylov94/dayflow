package app.dayflow.sync.ui

import app.dayflow.data.DataEpochCounter
import app.dayflow.data.requireCurrent
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.TaskDraft
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

/** What a choice does to the pages. An entry leaves only when the resolver closed it. */
class ConflictsViewModelTest {
    private val tasks = FakeTaskOperations()
    private val epoch = MutableStateFlow(1L)
    private val deleted = ConflictSamples.deleted
    private val resolver = FakeConflictResolver(deleted, ConflictSamples.schedule, ConflictSamples.copy, ConflictSamples.changed, ConflictSamples.completion)

    private fun TestScope.opened(entry: ConflictDetails? = null) = ConflictsViewModel(resolver, tasks, epoch, backgroundScope).also {
        runCurrent()
        if (entry == null) it.open() else it.openEntry(entry.id)
    }

    private fun TestScope.choose(vm: ConflictsViewModel, details: ConflictDetails, action: ConflictAction) {
        vm.choose(details, action)
        runCurrent()
    }

    private val ConflictsViewModel.alert get() = uiState.note?.alert

    @Test
    fun aChoicePassesTheShownVersionAndReturnsToTheListWithAMessage() = runTest {
        val vm = opened(ConflictSamples.schedule)
        choose(vm, ConflictSamples.schedule, ConflictAction.KEEP_MINE)
        assertEquals(Triple<ConflictAction, Int?, OpenSubtaskChoice?>(ConflictAction.KEEP_MINE, 1, null), resolver.asked.single())
        assertNull(vm.uiState.openEntry)
        assertTrue(vm.uiState.isOpen)
        val message = assertNotNull(vm.uiState.message)
        assertEquals("Kept your version", message.text)
        vm.onMessageShown(message)
        assertNull(vm.uiState.message)
    }

    @Test
    fun discardAsksFirstAndSaysHowMuchElseGoes() = runTest {
        resolver.also = 2
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.DISCARD)
        assertEquals(ConflictsQuestion.Discard(deleted.id, 1, 2), vm.uiState.question)
        assertEquals(emptyList(), resolver.asked)
        vm.back()
        assertNull(vm.uiState.question)
        assertNotNull(vm.uiState.openEntry, "Back closes only the question")

        choose(vm, deleted, ConflictAction.DISCARD)
        vm.confirm()
        runCurrent()
        assertEquals(listOf(deleted.id), resolver.closed)
        assertEquals("Task discarded", vm.uiState.message?.text)
    }

    @Test
    fun deletingACopyAsksTheUsualQuestion() = runTest {
        val vm = opened(ConflictSamples.copy)
        choose(vm, ConflictSamples.copy, ConflictAction.DELETE_COPY)
        assertIs<ConflictsQuestion.DeleteCopy>(vm.uiState.question)
        vm.confirm()
        runCurrent()
        assertEquals(ConflictAction.DELETE_COPY, resolver.asked.single().first)
    }

    @Test
    fun aChangeMeanwhileShowsTheNewValuesAndClosesAnOldQuestion() = runTest {
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.DISCARD)
        resolver.change(deleted.id)
        runCurrent()
        assertNull(vm.uiState.question)
        assertEquals(ConflictsAlert.ChangedAgain, vm.alert)
        assertEquals(2, vm.uiState.openEntry?.version)
        // The page still held the old values when the user tapped.
        choose(vm, deleted, ConflictAction.RESTORE)
        assertEquals(ConflictsAlert.ChangedAgain, vm.alert)
        assertEquals(emptyList(), resolver.closed)
    }

    @Test
    fun whateverStopsAChoiceKeepsTheEntryAndSaysWhy() = runTest {
        val vm = opened(deleted)
        val stopped = listOf(
            ResolveOutcome.Busy to ConflictsAlert.Busy, ResolveOutcome.RowMissing to ConflictsAlert.RowMissing,
            ResolveOutcome.Refused("T1") to ConflictsAlert.Refused("T1"), ResolveOutcome.ChangedMeanwhile to ConflictsAlert.ChangedAgain,
        )
        stopped.forEach { (outcome, alert) ->
            resolver.answer = { _, _ -> outcome }
            choose(vm, deleted, ConflictAction.RESTORE)
            assertEquals(alert, vm.alert)
            assertEquals(deleted, vm.uiState.openEntry)
            assertFalse(vm.uiState.isWorking)
        }
        resolver.answer = { _, _ -> error("disk full") }
        choose(vm, deleted, ConflictAction.RESTORE)
        assertEquals(ConflictsAlert.Failed, vm.alert)
        assertEquals(deleted, vm.uiState.openEntry)
        assertNull(vm.uiState.message)
    }

    @Test
    fun aSecondTapWaitsForTheFirst() = runTest {
        val gate = CompletableDeferred<Unit>()
        resolver.answer = { _, _ -> gate.await(); ResolveOutcome.Done }
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        choose(vm, deleted, ConflictAction.RESTORE)
        vm.back()
        assertNotNull(vm.uiState.openEntry)
        assertEquals(1, resolver.asked.size)
        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.openEntry)
    }

    @Test
    fun aGroupedCompletionAsksAboutOpenSubtasksAgain() = runTest {
        resolver.answer = { _, choice -> if (choice == null) ResolveOutcome.NeedsSubtaskChoice(1, 2) else ResolveOutcome.Done }
        val entry = ConflictSamples.completion
        val vm = opened(entry)
        choose(vm, entry, ConflictAction.APPLY_AGAIN)
        assertEquals(ConflictsQuestion.OpenSubtasks(entry.id, 1, ConflictAction.APPLY_AGAIN, 1, 2), vm.uiState.question)
        vm.answerOpenSubtasks(OpenSubtaskChoice.KEEP_OPEN)
        runCurrent()
        assertEquals(Triple<ConflictAction, Int?, OpenSubtaskChoice?>(ConflictAction.APPLY_AGAIN, 1, OpenSubtaskChoice.KEEP_OPEN), resolver.asked.last())
        assertEquals("Task completed", vm.uiState.message?.text)
    }

    @Test
    fun aNoticeIsChosenOnTheListAndDismissSaysNothing() = runTest {
        val vm = opened()
        choose(vm, ConflictSamples.changed, ConflictAction.DISMISS)
        assertEquals(emptyList(), vm.uiState.notices)
        assertNull(vm.uiState.message)
        assertTrue(vm.uiState.isOpen)
    }

    private val gone = ConflictSamples.movedTask

    private fun ConflictsViewModel.dismiss(notice: ConflictDetails) = choose(notice, ConflictAction.DISMISS)

    /** The next notice moves under the finger, and nobody has read it yet. */
    @Test
    fun moreTapsOnANoticeNeverReachTheNextOne() = runTest {
        resolver.entries.value = listOf(ConflictSamples.changed, gone)
        val saving = CompletableDeferred<Unit>()
        resolver.answer = { _, _ -> saving.await(); ResolveOutcome.Done }
        val vm = opened()
        vm.dismiss(ConflictSamples.changed)
        runCurrent()
        vm.dismiss(gone)
        saving.complete(Unit)
        runCurrent()
        assertEquals(listOf(gone), vm.uiState.notices)
        // However long the finger goes on, each tap comes soon after the one before.
        repeat(5) {
            vm.dismiss(gone)
            advanceTimeBy(400)
            runCurrent()
        }
        assertEquals(1, resolver.asked.size)
        advanceTimeBy(200)
        choose(vm, gone, ConflictAction.DISMISS)
        assertEquals(emptyList(), vm.uiState.notices)
        assertEquals(2, vm.uiState.closed, "each closed notice leads back to the top")
    }

    @Test
    fun aNoticeThatASyncMovedUnderTheFingerIsNotChosen() = runTest {
        resolver.entries.value = listOf(gone)
        val vm = opened()
        resolver.entries.value = listOf(ConflictSamples.schedule, ConflictSamples.changed, gone)
        runCurrent()
        choose(vm, ConflictSamples.changed, ConflictAction.DELETE_AGAIN)
        assertEquals(emptyList(), resolver.asked)
        assertEquals(0, vm.uiState.closed)
        advanceTimeBy(501)
        // A change that moves nothing takes no tap away.
        resolver.change(gone.id)
        runCurrent()
        choose(vm, ConflictSamples.changed, ConflictAction.DELETE_AGAIN)
        assertEquals(listOf(ConflictSamples.changed.id), resolver.closed)
    }

    private val task = testTask("t1", title = "Water plants", weekStart = WeekStart.containing(LocalDate(2027, 1, 4)))
    private val editor = ResolveOutcome.OpenEditor("deleted", "t1", TaskDraft("Mine", null, null, null))

    @Test
    fun anEditorOpensWithTheStoredValuesItsDraftWasMadeFor() = runTest {
        tasks.seedChecklistTask(task, listOf(testChecklistItem("x1", "Bread")))
        resolver.answer = { _, _ -> editor }
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        val request = assertNotNull(vm.uiState.editorRequest)
        assertEquals(editor, request.outcome)
        assertEquals("t1", request.task?.id?.value)
        assertEquals(listOf("Bread"), request.checklist?.items?.map { it.title })
        vm.onEditorOpened(request)
        assertNull(vm.uiState.editorRequest)
        assertEquals(deleted, vm.uiState.openEntry, "the editor's save closes it, not this")

        resolver.close(deleted.id)
        runCurrent()
        assertNull(vm.uiState.openEntryId)
    }

    @Test
    fun anEditorWhoseTaskKeepsChangingIsNotOpened() = runTest {
        tasks.seed(task)
        var round = 0
        resolver.answer = { _, _ -> editor.copy(draft = editor.draft.copy(title = "Mine ${++round}")) }
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        assertNull(vm.uiState.editorRequest)
        assertEquals(ConflictsAlert.ChangedAgain, vm.alert)
        assertNotNull(vm.uiState.openEntry)
    }

    @Test
    fun leavingThePagesTakesBackAChoiceThatStillNeedsAnswers() = runTest {
        val gate = CompletableDeferred<Unit>()
        resolver.answer = { _, _ -> gate.await(); editor.copy(taskId = null) }
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        vm.leave()
        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.editorRequest)
        assertFalse(vm.uiState.isOpen || vm.uiState.isWorking)
    }

    @Test
    fun backGoesFromTheEntryToTheListAndOut() = runTest {
        val vm = opened(deleted)
        vm.back()
        assertTrue(vm.uiState.isOpen && vm.uiState.openEntry == null)
        vm.back()
        assertFalse(vm.uiState.isOpen)
        vm.openEntry("closed long ago")
        assertTrue(vm.uiState.isOpen && vm.uiState.openEntryId == null)
    }

    @Test
    fun replacedDataClosesThePages() = runTest {
        val vm = opened(deleted)
        choose(vm, deleted, ConflictAction.DISCARD)
        epoch.value = 2
        runCurrent()
        assertFalse(vm.uiState.isOpen)
        assertNull(vm.uiState.question)
    }

    // A reset or repair of the same account

    private val counter = DataEpochCounter()

    private fun TestScope.openedOnCounter(entry: ConflictDetails) =
        ConflictsViewModel(resolver, tasks, counter.value, backgroundScope).also {
            runCurrent()
            it.openEntry(entry.id)
        }

    /** The database's part of a choice, which [replacements] reach first, one for each try. */
    private fun refusedBy(vararg replacements: () -> Unit) {
        val left = replacements.toMutableList()
        resolver.answer = { _, _ ->
            left.removeFirstOrNull()?.invoke()
            counter.requireCurrent()
            ResolveOutcome.Done
        }
    }

    @Test
    fun aResetKeepsThePageAndItsQuestion() = runTest {
        val vm = openedOnCounter(deleted)
        choose(vm, deleted, ConflictAction.DISCARD)
        counter.advance(keepsViews = true)
        runCurrent()
        assertEquals(deleted, vm.uiState.openEntry)
        assertNotNull(vm.uiState.question)
        refusedBy()
        vm.confirm()
        runCurrent()
        assertEquals(listOf(deleted.id), resolver.closed, "chosen for the data that is there now")

        counter.advance()
        runCurrent()
        assertFalse(vm.uiState.isOpen, "other data still closes everything")
    }

    @Test
    fun aChoiceThatAResetRefusedIsRepeatedWithTheVersionTheUserSaw() = runTest {
        refusedBy({ counter.advance(keepsViews = true) })
        val vm = openedOnCounter(ConflictSamples.schedule)
        choose(vm, ConflictSamples.schedule, ConflictAction.KEEP_MINE)
        assertEquals(List(2) { Triple<ConflictAction, Int?, OpenSubtaskChoice?>(ConflictAction.KEEP_MINE, 1, null) }, resolver.asked)
        assertEquals("Kept your version", vm.uiState.message?.text)
        assertEquals(listOf(ConflictSamples.schedule.id), resolver.closed)
    }

    @Test
    fun aRepeatedChoiceAboutAChangedRowHasToBeMadeAgain() = runTest {
        refusedBy({ resolver.change(deleted.id); counter.advance(keepsViews = true) })
        val vm = openedOnCounter(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        assertEquals(ConflictsAlert.ChangedAgain, vm.alert)
        assertEquals(2, vm.uiState.openEntry?.version)
        assertEquals(emptyList(), resolver.closed)
    }

    @Test
    fun aChoiceThatIsRefusedTwiceSaysThatItFailed() = runTest {
        refusedBy({ counter.advance(keepsViews = true) }, { counter.advance(keepsViews = true) })
        val vm = openedOnCounter(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        assertEquals(ConflictsAlert.Failed, vm.alert)
        assertFalse(vm.uiState.isWorking)
        assertEquals(emptyList(), resolver.closed)
    }

    @Test
    fun aChoiceAboutReplacedDataIsNotRepeated() = runTest {
        refusedBy({ counter.advance() })
        val vm = openedOnCounter(deleted)
        choose(vm, deleted, ConflictAction.RESTORE)
        assertEquals(1, resolver.asked.size)
        assertFalse(vm.uiState.isOpen || vm.uiState.isWorking)
    }

    @Test
    fun aFailedLoadCanBeTriedAgain() = runTest {
        resolver.observeFailure = IllegalStateException()
        val vm = opened()
        assertTrue(vm.uiState.hasFailed)
        resolver.observeFailure = null
        vm.retry()
        runCurrent()
        assertFalse(vm.uiState.hasFailed)
        assertEquals(4, vm.uiState.conflicts.size)
    }

    @Test
    fun countsKeepNoticesOutOfTheBadge() = runTest {
        assertEquals(ConflictCounts(conflicts = 4, notices = 1), resolver.counts().first())
        assertEquals(ConflictCounts(0, 0), FakeConflictResolver().counts().first())
    }
}
