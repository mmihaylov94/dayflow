package app.dayflow.planner

import app.dayflow.task.CategoryId
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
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
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Category management beyond [CategoriesViewModelTest] (V2 section 3, AC-CS3 to AC-CS13): validation messages, English and
 * Bulgarian duplicates, the last category, a required replacement and the failure paths that keep a dialog open.
 */
class CategoriesManagementViewModelTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)
    private val drafts = FakeEditorDraftStore()
    private val categories = FakeCategoryOperations(tasks = tasks, drafts = drafts)
    private val thisWeek = week("2026-12-07")

    private fun TestScope.newViewModel() = CategoriesViewModel(categories, backgroundScope).also { runCurrent() }

    private fun CategoriesViewModel.edit(): CategoryEditorState = assertNotNull(uiState.editor, "the editor is open")

    /** Cancel on the editor, confirming "Discard changes?" when it asks. */
    private fun CategoriesViewModel.cancelEditor() {
        requestCloseEditor()
        confirmDiscard()
    }

    private fun CategoriesViewModel.delete() = assertIs<CategoryDialog.Delete>(uiState.dialog)

    private fun CategoriesViewModel.create(name: String) {
        startCreate()
        updateName(name)
        save()
    }

    @Test
    fun theMessagesAreTheSpecifiedWords() {
        assertEquals("Enter a name.", categoryNameErrorText(CategoryNameError.Blank))
        assertEquals("Use 40 characters or fewer.", categoryNameErrorText(CategoryNameError.TooLong))
        assertEquals("Couldn't save. Try again.", categoryNameErrorText(CategoryNameError.SaveFailed))
        assertEquals("A category named “Работа” already exists.", categoryNameErrorText(CategoryNameError.Duplicate("Работа")))
        assertEquals("Couldn't delete. Try again.", PlannerText.CATEGORY_DELETE_FAILED)
    }

    @Test
    fun whitespaceOnlyIsBlankOnCreateAndOnRenameAndWritesNothing() = runTest {
        val vm = newViewModel()
        vm.create("    ")
        runCurrent()
        assertEquals(CategoryNameError.Blank, vm.edit().error)

        vm.cancelEditor()
        vm.startRename(TestCategories.EVENTS.id)
        vm.updateName("\t ")
        vm.save()
        runCurrent()

        assertEquals(CategoryNameError.Blank, vm.edit().error)
        assertTrue(categories.writes.isEmpty())
    }

    @Test
    fun typingClearsASaveTimeErrorAndFortyCharactersSaveWhileFortyOneAreTooLong() = runTest {
        val vm = newViewModel()
        vm.startCreate()
        vm.save()
        assertEquals(CategoryNameError.Blank, vm.edit().error)

        vm.updateName("x".repeat(41))
        assertNull(vm.edit().error, "typing clears the Save-time error")
        assertEquals(CategoryNameError.TooLong, vm.edit().liveError())
        vm.save()
        assertEquals(CategoryNameError.TooLong, vm.edit().error)
        assertTrue(categories.writes.isEmpty(), "too long is refused locally")

        vm.updateName("y".repeat(40))
        assertNull(vm.edit().liveError())
        vm.save()
        runCurrent()
        assertNull(vm.uiState.editor)
        assertEquals("y".repeat(40), categories.categories.last().name)
    }

    @Test
    fun theNameIsTrimmedBeforeItIsStored() = runTest {
        val vm = newViewModel()

        vm.create("   Garden  ")
        runCurrent()

        assertEquals("Garden", categories.categories.last().name)
    }

    @Test
    fun anEnglishDuplicateIsRefusedWhateverItsCaseAndKeepsTheDialogOpen() = runTest {
        val vm = newViewModel()
        vm.create("  fitness ")
        runCurrent()

        assertEquals(CategoryNameError.Duplicate("Fitness"), vm.edit().error)
        assertEquals("fitness", vm.edit().name.trim(), "the typed name stays for correction")
        assertEquals(6, categories.categories.size)
        assertFalse(vm.edit().isSaving)
    }

    @Test
    fun aBulgarianDuplicateIsRefusedWhateverItsCase() = runTest {
        val vm = newViewModel()
        vm.create("Работа")
        runCurrent()
        assertNull(vm.uiState.editor)

        vm.create("РАБОТА")
        runCurrent()

        assertEquals(CategoryNameError.Duplicate("Работа"), vm.edit().error)
        vm.cancelEditor()
        vm.startRename(TestCategories.RANDOM.id)
        vm.updateName("работа")
        vm.save()
        runCurrent()
        assertEquals(CategoryNameError.Duplicate("Работа"), vm.edit().error, "rename collides too")
    }

    @Test
    fun aCaseOnlyRenameOfTheSameCategoryIsSaved() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.FITNESS.id)
        vm.updateName("FITNESS")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("FITNESS", categories.categories.single { it.id == TestCategories.FITNESS.id }.name)
        assertEquals("Saved FITNESS", vm.uiState.announcement?.text)
    }

    @Test
    fun renamingToTheSameNameClosesWithoutAnAnnouncement() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.FITNESS.id)
        assertEquals("Fitness", vm.edit().name, "the editor starts with the current name")

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertNull(vm.uiState.announcement)
    }

    @Test
    fun aSecondSaveWhileTheFirstRunsIsIgnored() = runTest {
        val gate = CompletableDeferred<Unit>()
        categories.writeGate = gate
        val vm = newViewModel()
        vm.create("Garden")
        runCurrent()
        assertTrue(vm.edit().isSaving)

        vm.save()
        vm.updateName("Other")
        vm.requestCloseEditor()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, categories.writes.size)
        assertEquals("Garden", categories.categories.last().name)
    }

    @Test
    fun aFailedSaveCanBeRetriedFromTheSameEditor() = runTest {
        val vm = newViewModel()
        categories.writeFailures += IllegalStateException("disk")
        vm.create("Garden")
        runCurrent()
        assertEquals(CategoryNameError.SaveFailed, vm.edit().error)
        assertEquals("Garden", vm.edit().name)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("Garden", categories.categories.last().name)
    }

    @Test
    fun theLastCategoryIsRefusedAndNothingIsWritten() = runTest {
        categories.setCategories(listOf(TestCategories.SHOPPING))
        val vm = newViewModel()

        vm.requestDelete(TestCategories.SHOPPING.id)
        runCurrent()

        assertEquals(CategoryDialog.LastCategory, vm.uiState.dialog)
        vm.dismissDialog()
        assertNull(vm.uiState.dialog)
        assertTrue(categories.writes.isEmpty())
        assertEquals(1, categories.categories.size)
    }

    @Test
    fun aUsedCategoryListsItsUsageIncludingADraftAndWaitsForAReplacement() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()

        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()

        val dialog = vm.delete()
        assertTrue(dialog.usage.isUsed)
        assertNull(dialog.replacement)
        vm.confirmDelete()
        runCurrent()
        assertEquals(dialog, vm.delete(), "no replacement chosen: nothing happens")
        assertTrue(categories.writes.none { it.contains("delete") })
        assertEquals(6, categories.categories.size)
    }

    @Test
    fun theReplacementIsChosenOnceAndTheMoveAndDeleteIsOneCall() = runTest {
        tasks.seed(
            testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek),
            testTask("b", category = TestCategories.EVENTS, weekStart = null),
        )
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        vm.selectReplacement(TestCategories.SHOPPING.id)

        vm.confirmDelete()
        vm.confirmDelete()
        runCurrent()

        assertEquals(1, categories.writes.count { it.contains("delete", ignoreCase = true) }, "a double tap is one call")
        assertTrue(tasks.tasks.all { it.categoryId == TestCategories.SHOPPING.id }, "the last choice counted")
        assertNull(vm.uiState.dialog)
        assertTrue(categories.categories.none { it.id == TestCategories.EVENTS.id })
    }

    @Test
    fun aFailedDeleteKeepsTheDialogWithTheFailureAndRetrySucceeds() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        categories.writeFailures += IllegalStateException("disk")

        vm.confirmDelete()
        runCurrent()

        val failed = vm.delete()
        assertTrue(failed.failed, "\"Couldn't delete. Try again.\" shows")
        assertFalse(failed.isDeleting)
        assertEquals(TestCategories.FITNESS.id, failed.replacement, "the choice is kept for the retry")
        assertEquals(6, categories.categories.size)
        assertEquals(TestCategories.EVENTS.id, tasks.tasks.single().categoryId)

        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertEquals(TestCategories.FITNESS.id, tasks.tasks.single().categoryId)
    }

    @Test
    fun theDialogCannotBeDismissedWhileDeleting() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = newViewModel()
        vm.requestDelete(TestCategories.RANDOM.id)
        runCurrent()
        categories.writeGate = gate

        vm.confirmDelete()
        runCurrent()
        vm.dismissDialog()
        assertTrue(vm.delete().isDeleting)

        gate.complete(Unit)
        runCurrent()
        assertNull(vm.uiState.dialog)
    }

    @Test
    fun aCategoryDeletedElsewhereClosesItsEditorWithAMessage() = runTest {
        val vm = newViewModel()
        vm.startRename(TestCategories.RANDOM.id)

        categories.setCategories(TestCategories.all.filter { it != TestCategories.RANDOM })
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("This category no longer exists.", vm.uiState.message?.text)
    }

    @Test
    fun aMoveFailureShowsAMessageAndAMoveInFlightIsNotRepeated() = runTest {
        val vm = newViewModel()
        categories.writeFailures += IllegalStateException("disk")
        vm.move(TestCategories.RANDOM.id, 0)
        runCurrent()
        assertEquals("Couldn't move. Try again.", vm.uiState.message?.text)
        assertEquals(TestCategories.WORK_TASKS.id, categories.categories.first().id)

        val gate = CompletableDeferred<Unit>()
        categories.writeGate = gate
        vm.move(TestCategories.RANDOM.id, 0)
        vm.move(TestCategories.FITNESS.id, 0)
        runCurrent()
        assertTrue(vm.uiState.isMoving)
        gate.complete(Unit)
        runCurrent()

        assertFalse(vm.uiState.isMoving)
        assertEquals(TestCategories.RANDOM.id, categories.categories.first().id, "only the first move ran")
    }

    @Test
    fun theOrderShownIsTheStoredOrderAfterEveryMove() = runTest {
        val vm = newViewModel()

        vm.move(TestCategories.WORK_TASKS.id, 5)
        runCurrent()
        vm.move(TestCategories.RANDOM.id, 0)
        runCurrent()

        assertEquals(categories.categories, vm.uiState.categories)
        assertEquals(CategoryId("random"), vm.uiState.categories?.first()?.id)
        assertEquals((0..5).toList(), vm.uiState.categories?.map { it.position })
    }

    @Test
    fun aLoadFailureOffersRetry() = runTest {
        categories.failObserve = IllegalStateException("disk")
        val vm = newViewModel()
        assertTrue(vm.uiState.loadFailed)
        assertNull(vm.uiState.categories)

        categories.failObserve = null
        vm.retry()
        runCurrent()

        assertFalse(vm.uiState.loadFailed)
        assertNotNull(vm.uiState.categories)
        assertEquals(6, vm.uiState.categories?.size)
    }

    // Repair round 1: Minor 3 (failed move) and Minor 5 (impact counts refresh while the delete dialog is open).

    @Test
    fun aFailedMoveCountsTheFailureAndLeavesTheStoredOrder() = runTest {
        val vm = newViewModel()
        val order = categories.categories.map { it.id }
        assertEquals(0, vm.uiState.moveFailures)

        categories.writeFailures += IllegalStateException("disk")
        vm.move(TestCategories.RANDOM.id, 0)
        runCurrent()
        assertEquals(1, vm.uiState.moveFailures)
        assertEquals(order, categories.categories.map { it.id })
        assertEquals(order, vm.uiState.categories?.map { it.id }, "the screen's list is the stored order")

        categories.writeFailures += IllegalStateException("disk again")
        vm.move(TestCategories.EVENTS.id, 0)
        runCurrent()
        assertEquals(2, vm.uiState.moveFailures, "every failure counts, so the screen drops each optimistic drop")
    }

    @Test
    fun aSavedMoveIsNotCountedAsAFailure() = runTest {
        val vm = newViewModel()

        vm.move(TestCategories.RANDOM.id, 0)
        runCurrent()

        assertEquals(0, vm.uiState.moveFailures)
        assertEquals(TestCategories.RANDOM.id, categories.categories.first().id)
    }

    @Test
    fun theCountsRefreshOnACatalogEmissionWhileTheDeleteDialogIsOpen() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        assertEquals(1, vm.delete().usage.tasks)

        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        // F001: the usage observer sees task writes directly, before any catalog emission.
        assertEquals(2, vm.delete().usage.tasks)
        categories.renameCategory(TestCategories.RANDOM.id, "Misc")
        runCurrent()

        assertEquals(2, vm.delete().usage.tasks)
    }

    @Test
    fun aTaskChangeInThatCategoryRefreshesTheCountsThroughTheUsageObserver() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        assertEquals(1 to 0, vm.delete().usage.let { it.tasks to it.completedTasks })

        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertEquals(2, vm.delete().usage.tasks)

        tasks.completeTask(app.dayflow.task.TaskId("a"), null)
        runCurrent()
        assertEquals(2 to 1, vm.delete().usage.let { it.tasks to it.completedTasks })
    }

    @Test
    fun aChosenReplacementSurvivesARefreshAndTheDialogStaysOpen() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)

        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()

        val dialog = vm.delete()
        assertEquals(2, dialog.usage.tasks)
        assertEquals(TestCategories.FITNESS.id, dialog.replacement)
        assertFalse(dialog.isDeleting)
    }

    @Test
    fun aTaskChangeRefreshesTheCountsWithoutAnySearchAndShowsTheNotice() = runTest {
        // F001 replaced the capped search watch (and its documented P-42 limit) with the repository's usage observer.
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        assertFalse(vm.delete().impactChanged)

        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()

        assertEquals(2, vm.delete().usage.tasks)
        assertTrue(vm.delete().impactChanged)
    }

    @Test
    fun aTaskChangeInAnotherCategoryChangesNothingAndClosingStopsTheWatching() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        val before = vm.delete()

        tasks.seed(testTask("other", category = TestCategories.FITNESS, weekStart = thisWeek))
        runCurrent()
        assertEquals(before, vm.delete())

        vm.dismissDialog()
        runCurrent()
        assertWatchStopped(probe, vm)
    }

    // Repair round 2, N3: every path that closes or replaces the Delete dialog stops the usage watching.

    /** Counts usage reads (one-off and observed) and live usage collections, and can stall or force results. */
    private inner class Probe {
        var reads = 0
        var activeWatches = 0
        val readGates = ArrayDeque<CompletableDeferred<Unit>>()
        var forcedDelete: app.dayflow.task.DeleteCategoryResult? = null

        val ops = object : app.dayflow.data.CategoryOperations by categories {
            override suspend fun categoryUsage(id: CategoryId): app.dayflow.task.CategoryUsage? {
                reads++
                val gate = readGates.removeFirstOrNull()
                val value = categories.categoryUsage(id)
                gate?.await()
                return value
            }

            override fun observeCategoryUsage(id: CategoryId) =
                kotlinx.coroutines.flow.flow<app.dayflow.task.CategoryUsage?> {
                    activeWatches++
                    try {
                        emitAll(categories.observeCategoryUsage(id).onEach { reads++ })
                    } finally {
                        activeWatches--
                    }
                }

            override suspend fun deleteCategory(id: CategoryId, confirmed: app.dayflow.task.CategoryUsage, replacement: CategoryId?) =
                forcedDelete ?: categories.deleteCategory(id, confirmed, replacement)
        }
    }

    private fun TestScope.openDeleteWithProbe(probe: Probe, category: app.dayflow.task.Category = TestCategories.EVENTS): CategoriesViewModel {
        tasks.seed(testTask("a", category = category, weekStart = thisWeek))
        val vm = CategoriesViewModel(probe.ops, backgroundScope).also { runCurrent() }
        vm.requestDelete(category.id)
        runCurrent()
        vm.delete()
        assertEquals(1, probe.activeWatches, "the dialog watches its category")
        return vm
    }

    private fun TestScope.assertWatchStopped(probe: Probe, vm: CategoriesViewModel) {
        val readsBefore = probe.reads
        tasks.seed(testTask("later-${probe.reads}", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertEquals(0, probe.activeWatches, "no usage collection is left running")
        assertEquals(readsBefore, probe.reads, "a task change in the watched category triggers no usage read")
        assertNull((vm.uiState.dialog as? CategoryDialog.Delete))
    }

    @Test
    fun dismissingTheDialogStopsReadingUsage() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)

        vm.dismissDialog()
        runCurrent()

        assertWatchStopped(probe, vm)
    }

    @Test
    fun theLastCategoryAnswerStopsReadingUsage() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        vm.selectReplacement(TestCategories.FITNESS.id)
        probe.forcedDelete = app.dayflow.task.DeleteCategoryResult.LastCategory

        vm.confirmDelete()
        runCurrent()

        assertIs<CategoryDialog.LastCategory>(vm.uiState.dialog)
        assertWatchStopped(probe, vm)
    }

    @Test
    fun theNotFoundAnswerStopsReadingUsage() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        vm.selectReplacement(TestCategories.FITNESS.id)
        probe.forcedDelete = app.dayflow.task.DeleteCategoryResult.NotFound

        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertWatchStopped(probe, vm)
    }

    @Test
    fun aSuccessfulDeleteStopsReadingUsage() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        vm.selectReplacement(TestCategories.FITNESS.id)

        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertEquals(0, probe.activeWatches)
        val reads = probe.reads
        tasks.seed(testTask("after", category = TestCategories.FITNESS, weekStart = thisWeek))
        runCurrent()
        assertEquals(reads, probe.reads)
    }

    @Test
    fun theCategoryLeavingTheCatalogStopsReadingUsage() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)

        categories.setCategories(categories.categories.filter { it.id != TestCategories.EVENTS.id })
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertEquals(0, probe.activeWatches)
        val reads = probe.reads
        tasks.seed(testTask("x", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertEquals(reads, probe.reads)
    }

    @Test
    fun startingACreateOrARenameStopsReadingUsage() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        vm.startCreate()
        runCurrent()
        assertEquals(0, probe.activeWatches)

        vm.cancelEditor()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        assertEquals(1, probe.activeWatches)
        vm.startRename(TestCategories.RANDOM.id)
        runCurrent()
        assertEquals(0, probe.activeWatches)
        val reads = probe.reads
        tasks.seed(testTask("y", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertEquals(reads, probe.reads)
    }

    @Test
    fun successiveChangesLandInOrderAndTheLatestStays() = runTest {
        // F001: one ordered usage collection replaced the separate re-reads, so an older count cannot overtake a newer one.
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        assertEquals(1, vm.delete().usage.tasks)
        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertEquals(2, vm.delete().usage.tasks)
        tasks.seed(testTask("c", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()

        assertEquals(3, vm.delete().usage.tasks, "the newest count has landed")
    }

    // F001: a confirm sends the shown usage; a stale one keeps the dialog open with the new impact and the notice.

    @Test
    fun aStaleConfirmKeepsTheDialogOpenWithTheNewImpactUntilTheNextTap() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        // The observer does not see this write in time; the delete's own recount does.
        tasks.holdEmissions = true
        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))

        vm.confirmDelete()
        runCurrent()

        val dialog = vm.delete()
        assertEquals(1, categories.confirmedUsages.single().tasks, "the shown usage was sent as confirmed")
        assertEquals(2, dialog.usage.tasks)
        assertTrue(dialog.impactChanged)
        assertFalse(dialog.isDeleting)
        assertEquals(TestCategories.FITNESS.id, dialog.replacement, "a still-valid replacement is kept")
        assertTrue(categories.categories.any { it.id == TestCategories.EVENTS.id }, "nothing was deleted")

        vm.confirmDelete()
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertTrue(categories.categories.none { it.id == TestCategories.EVENTS.id })
    }

    @Test
    fun aCategoryThatBecomesUnusedNeedsNoReplacementAndOneThatBecomesUsedNeedsOne() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)

        tasks.deleteTask(app.dayflow.task.TaskId("a"), app.dayflow.task.ChangeScope.THIS_OCCURRENCE)
        runCurrent()
        assertFalse(vm.delete().usage.isUsed)
        assertNull(vm.delete().replacement)
        assertTrue(vm.delete().impactChanged)

        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertTrue(vm.delete().usage.isUsed)
        assertNull(vm.delete().replacement, "a replacement must be chosen again")
        vm.confirmDelete()
        runCurrent()
        assertTrue(categories.confirmedUsages.isEmpty(), "Move and delete waits for a replacement")
    }

    // F001 (D024): the live observer, the in-flight delete and the renewed confirmation.

    private fun draftIn(category: CategoryId) = app.dayflow.data.EditorDraft(
        targetTaskId = null, newTaskId = app.dayflow.task.TaskId("new-1"), editorReturn = app.dayflow.data.EditorReturn.WEEK,
        detailReturn = null, listId = null, tab = app.dayflow.data.EditorDraftTab.WEEK, viewedWeek = thisWeek, title = "Typing",
        category = category, notes = "", contentMode = app.dayflow.task.TaskContentMode.NOTES, weekStart = thisWeek,
        dueDate = null, repeatRule = null, weekdays = emptySet(), reminderAt = null, moreExpanded = false,
        initialCategory = category, initialWeekStart = thisWeek, updatedAt = Instant.parse("2026-12-09T08:00:00Z"), items = emptyList(),
    )

    @Test
    fun aDraftOnlyChangeDrivesTheLiveRefreshAndSetsTheNotice() = runTest {
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        assertFalse(vm.delete().usage.isUsed)
        assertFalse(vm.delete().impactChanged)

        drafts.save(draftIn(TestCategories.EVENTS.id))
        runCurrent()

        assertEquals(1, vm.delete().usage.drafts)
        assertTrue(vm.delete().impactChanged)
        assertTrue(vm.delete().usage.isUsed)

        drafts.clear()
        runCurrent()
        assertEquals(0, vm.delete().usage.drafts, "removing the draft is seen too")
    }

    @Test
    fun aRefreshWhileDeletingIsIgnoredAndTheDeleteAnswerDecides() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        val shown = vm.delete().usage
        val gate = CompletableDeferred<Unit>()
        categories.writeGate = gate

        vm.confirmDelete()
        runCurrent()
        assertTrue(vm.delete().isDeleting)
        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()

        assertEquals(shown, vm.delete().usage, "the live update is ignored while the delete runs")
        assertFalse(vm.delete().impactChanged)

        gate.complete(Unit)
        runCurrent()

        val dialog = vm.delete()
        assertFalse(dialog.isDeleting)
        assertEquals(2, dialog.usage.tasks, "the delete's own recount decides")
        assertTrue(dialog.impactChanged)
        assertTrue(categories.categories.any { it.id == TestCategories.EVENTS.id }, "nothing was deleted")
        assertEquals(listOf(shown), categories.confirmedUsages)
    }

    @Test
    fun aRenewedConfirmationSendsTheNewUsageAsConfirmed() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        tasks.holdEmissions = true
        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        vm.confirmDelete()
        runCurrent()
        assertTrue(vm.delete().impactChanged)

        vm.confirmDelete()
        runCurrent()

        assertEquals(listOf(1, 2), categories.confirmedUsages.map { it.tasks }, "the second tap confirms what the dialog then showed")
        assertNull(vm.uiState.dialog)
    }

    @Test
    fun anEmissionAfterTheDialogClosedNeverReopensIt() = runTest {
        val probe = Probe()
        val vm = openDeleteWithProbe(probe)
        vm.selectReplacement(TestCategories.FITNESS.id)
        vm.confirmDelete()
        runCurrent()
        assertNull(vm.uiState.dialog)

        tasks.seed(testTask("z", category = TestCategories.EVENTS, weekStart = thisWeek))
        drafts.save(draftIn(TestCategories.EVENTS.id))
        runCurrent()

        assertNull(vm.uiState.dialog)
        assertEquals(0, probe.activeWatches)
    }

    // F001 repair 1, Minor 1: an emission that arrives while the delete is in flight is applied after its answer.

    @Test
    fun aChangeObservedDuringAFailedDeleteShowsAfterTheFailureWithTheNotice() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val vm = newViewModel()
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        val gate = CompletableDeferred<Unit>()
        categories.writeGate = gate

        vm.confirmDelete()
        runCurrent()
        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))
        runCurrent()
        assertEquals(1, vm.delete().usage.tasks, "not applied while the delete is in flight")
        categories.writeFailures += IllegalStateException("disk")
        gate.complete(Unit)
        runCurrent()

        val dialog = vm.delete()
        assertEquals(2, dialog.usage.tasks)
        assertTrue(dialog.impactChanged)
        assertTrue(dialog.failed, "the failure still shows")
        assertFalse(dialog.isDeleting)
        assertEquals(TestCategories.FITNESS.id, dialog.replacement)
    }

    @Test
    fun anImpactChangedAnswerOlderThanAnInFlightEmissionShowsTheEmission() = runTest {
        tasks.seed(testTask("a", category = TestCategories.EVENTS, weekStart = thisWeek))
        val answerGate = CompletableDeferred<Unit>()
        val ops = object : app.dayflow.data.CategoryOperations by categories {
            override suspend fun deleteCategory(id: CategoryId, confirmed: app.dayflow.task.CategoryUsage, replacement: CategoryId?) =
                categories.deleteCategory(id, confirmed, replacement).also { answerGate.await() }
        }
        val vm = CategoriesViewModel(ops, backgroundScope).also { runCurrent() }
        vm.requestDelete(TestCategories.EVENTS.id)
        runCurrent()
        vm.selectReplacement(TestCategories.FITNESS.id)
        // The delete's recount sees two tasks; the observer does not see "b" yet.
        tasks.holdEmissions = true
        tasks.seed(testTask("b", category = TestCategories.EVENTS, weekStart = thisWeek))

        vm.confirmDelete()
        runCurrent()
        // After the recount and before the answer lands, a third task commits and the observer sees it.
        tasks.seed(testTask("c", category = TestCategories.EVENTS, weekStart = thisWeek))
        tasks.holdEmissions = false
        runCurrent()
        assertTrue(vm.delete().isDeleting)
        answerGate.complete(Unit)
        runCurrent()

        val dialog = vm.delete()
        assertEquals(3, dialog.usage.tasks, "the newer emission wins over the answer's recount of 2")
        assertTrue(dialog.impactChanged)
        assertFalse(dialog.isDeleting)
        assertTrue(categories.categories.any { it.id == TestCategories.EVENTS.id }, "nothing was deleted")
    }
}
