package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.lists.ListId
import app.dayflow.task.Category
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.Occurrence
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.SeriesId
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskId
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/**
 * Gaps left by the slice B2 tests (plan revisions 001 section 3 and 003 section E): the saved subtasks after Save and
 * Cancel (AC-TF21), both content drafts across a mode switch (AC-TF22), ticks and manual completion as the details page
 * and History show them (AC-TF24, AC-TF25), the details page's occurrence line and repeat descriptions (AC-TF27b,
 * AC-TF28) and the restore of every `editor_return` (AC-TF23b).
 */
class WeeklyPlannerTaskFlowsGapsTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private var tasks = FakeTaskOperations(clock)
    private val ticked = Instant.parse("2026-12-08T10:00:00Z")

    private fun TestScope.vm(drafts: FakeEditorDraftStore = FakeEditorDraftStore()): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, drafts, FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    private val WeeklyPlannerViewModel.detail get() = assertNotNull(uiState.detail)

    private fun checklistTask(id: String, items: List<app.dayflow.task.ChecklistItem>, completedAt: Instant? = null): app.dayflow.task.Task {
        val task = testTask(id, weekStart = thisWeek, completedAt = completedAt)
        tasks.seedChecklistTask(task, items)
        return task.copy(contentMode = TaskContentMode.CHECKLIST)
    }

    private fun WeeklyPlannerViewModel.addSubtask(text: String) = updateSubtask(editor.trailingSubtaskId, text)

    // AC-TF21: Save and Cancel

    @Test
    fun saveStoresTrimmedNonBlankRowsInOrderKeepsRetainedIdsAndFlagsAndDropsClearedRows() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(
                testChecklistItem("x1", "Bread", checkedAt = ticked),
                testChecklistItem("x2", "Eggs", position = 1, checkedAt = ticked, checkedByCompletion = true),
                testChecklistItem("x3", "Milk", position = 2),
            ),
        )
        vm.startEditing(task)
        runCurrent()

        vm.updateSubtask(ChecklistItemId("x1"), "  Sourdough  ")
        vm.updateSubtask(ChecklistItemId("x3"), "   ") // whitespace only: dropped like a cleared row
        vm.addSubtask("  Butter ")
        vm.save()
        runCurrent()

        val items = tasks.checklistOf(task.id)
        assertEquals(listOf("Sourdough", "Eggs", "Butter"), items.map { it.title })
        assertEquals(listOf(0, 1, 2), items.map { it.position })
        assertEquals(listOf(ChecklistItemId("x1"), ChecklistItemId("x2")), items.take(2).map { it.id }, "retained ids")
        assertEquals(ticked, items[0].checkedAt)
        assertEquals(ticked, items[1].checkedAt)
        assertTrue(items[1].checkedByCompletion, "the completion flag survives a save")
        assertFalse(items[0].checkedByCompletion)
        assertNull(items[2].checkedAt)
        assertTrue(items.none { it.id == ChecklistItemId("x3") }, "the cleared row is deleted")
    }

    @Test
    fun cancelAndBackLeaveTheStoredTaskAndItemsExactlyAsTheyWere() = runTest {
        val vm = vm()
        val task = checklistTask(
            "c",
            listOf(
                testChecklistItem("x1", "Bread", checkedAt = ticked, checkedByCompletion = true),
                testChecklistItem("x2", "Eggs", position = 1),
            ),
        )
        val storedTasks = tasks.tasks
        val storedItems = tasks.checklistOf(task.id)

        listOf(true, false).forEach { viaCancelButton ->
            vm.startEditing(task)
            runCurrent()
            vm.updateTitle("Renamed")
            vm.updateSubtask(ChecklistItemId("x1"), "Changed")
            vm.updateSubtask(ChecklistItemId("x2"), "")
            vm.addSubtask("Extra")
            vm.selectContentMode(TaskContentMode.NOTES)
            vm.updateNotes("Words")

            if (viaCancelButton) vm.requestCloseEditor() else vm.navigateBack()
            vm.confirmDiscard()
            runCurrent()

            assertNull(vm.uiState.editor)
            assertEquals(storedTasks, tasks.tasks, "the task is byte-identical")
            assertEquals(storedItems, tasks.checklistOf(task.id), "the items are byte-identical")
            assertEquals(0, tasks.editCalls)
        }
    }

    // AC-TF22: both drafts survive a mode switch

    @Test
    fun switchingModesKeepsTheNotesAndTheSubtasksOfANewTask() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.updateNotes("Remember the visa")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Passport")
        vm.addSubtask("Charger")

        vm.selectContentMode(TaskContentMode.NOTES)
        assertEquals("Remember the visa", vm.editor.fields.notes)
        assertEquals(listOf("Passport", "Charger"), vm.editor.fields.subtasks.map { it.title }, "the hidden rows stay")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        assertEquals(listOf("Passport", "Charger"), vm.editor.fields.subtasks.map { it.title })
        assertEquals("Remember the visa", vm.editor.fields.notes)
        assertEquals(0, tasks.createCalls, "switching writes nothing")
    }

    @Test
    fun savingWithBothDraftsAsksAndKeepEditingKeepsBothThenConfirmingSavesTheChosenMode() = runTest {
        val vm = vm()
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        vm.updateTitle("Pack")
        vm.updateNotes("Remember the visa")
        vm.selectContentMode(TaskContentMode.CHECKLIST)
        vm.addSubtask("Passport")
        vm.addSubtask("Charger")
        vm.selectContentMode(TaskContentMode.NOTES)

        vm.save()
        assertEquals(ContentRemovalPrompt.Checklist(checked = 0, total = 2), vm.editor.contentRemovalPrompt)
        vm.dismissContentRemoval()
        assertEquals("Remember the visa", vm.editor.fields.notes)
        assertEquals(2, vm.editor.fields.subtasks.size)
        assertEquals(0, tasks.createCalls)

        vm.save()
        vm.confirmContentRemoval()
        runCurrent()

        val stored = tasks.tasks.single()
        assertEquals(TaskContentMode.NOTES, stored.contentMode)
        assertEquals("Remember the visa", stored.notes)
        assertEquals(emptyList(), tasks.checklistOf(stored.id), "the hidden subtasks are not saved")
    }

    @Test
    fun aStoredChecklistComesBackWhenSwitchingBackFromNotesBeforeSaving() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs", position = 1)))
        vm.startEditing(task)
        runCurrent()

        vm.selectContentMode(TaskContentMode.NOTES)
        vm.updateNotes("Scratch")
        vm.selectContentMode(TaskContentMode.CHECKLIST)

        assertEquals(listOf("Bread", "Eggs"), vm.editor.fields.subtasks.map { it.title })
        assertTrue(vm.editor.isItemChecked(ChecklistItemId("x1")))
        assertEquals("Scratch", vm.editor.fields.notes)
    }

    // AC-TF24 and AC-TF25: ticks and manual completion as the details page and History show them

    @Test
    fun theLastTickOnTheDetailsPageCompletesTheTaskAndHistoryListsItUntilAnUntick() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()

        vm.setChecklistItemChecked(ChecklistItemId("x2"), true)
        runCurrent()
        assertNotNull(vm.detail.task?.completedAt)
        assertTrue(vm.detail.items.all { it.checkedAt != null })
        assertTrue(vm.detail.items.last().checkedByCompletion, "the completing tick is flagged")
        vm.closeDetail()
        vm.selectTab(PlannerTab.Profile)
        vm.openHistory()
        runCurrent()
        assertEquals(listOf(task.id), assertIs<HistoryState.Loaded>(vm.uiState.history).entries.map { it.task.id })

        vm.navigateBack()
        vm.openTask(tasks.tasks.single())
        runCurrent()
        vm.setChecklistItemChecked(ChecklistItemId("x1"), false)
        runCurrent()
        assertNull(vm.detail.task?.completedAt, "unticking any item reopens")
        vm.closeDetail()
        vm.openHistory()
        runCurrent()
        assertEquals(emptyList(), assertIs<HistoryState.Loaded>(vm.uiState.history).entries)
    }

    @Test
    fun manualCompleteTicksTheOutstandingItemsOnTheDetailsPageAndReopenUnticksExactlyThose() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread", checkedAt = ticked), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()

        vm.setCompleted(task, true)
        runCurrent()
        // D-91: one item is open, so the planner asks first and nothing is written yet.
        assertEquals(SubtaskChoicePrompt(task.id, task.title, open = 1, total = 2), vm.uiState.subtaskChoice)
        assertNull(tasks.tasks.single().completedAt)
        vm.chooseOpenSubtasks(OpenSubtaskChoice.COMPLETE_ALL)
        runCurrent()
        assertNull(vm.uiState.subtaskChoice)
        assertEquals(listOf(OpenSubtaskChoice.COMPLETE_ALL), tasks.completeChoices.filterNotNull())
        assertTrue(vm.detail.items.all { it.checkedAt != null })
        assertEquals(listOf(false, true), vm.detail.items.map { it.checkedByCompletion })

        vm.setCompleted(tasks.tasks.single(), false)
        runCurrent()
        assertEquals(listOf(true, false), vm.detail.items.map { it.checkedAt != null }, "only the flagged item is unticked")
        assertNull(vm.detail.task?.completedAt)
    }

    @Test
    fun aManualReopenAfterTheLastTickLeavesTheLastItemActionableAndEarlierTicksStay() = runTest {
        val vm = vm()
        val task = checklistTask("c", listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        vm.setChecklistItemChecked(ChecklistItemId("x1"), true)
        runCurrent()
        vm.setChecklistItemChecked(ChecklistItemId("x2"), true)
        runCurrent()
        assertNotNull(vm.detail.task?.completedAt)

        vm.setCompleted(tasks.tasks.single(), false)
        runCurrent()

        assertEquals(listOf(true, false), vm.detail.items.map { it.checkedAt != null })
        vm.setChecklistItemChecked(ChecklistItemId("x2"), true)
        runCurrent()
        assertNotNull(vm.detail.task?.completedAt, "the last item can be ticked again")
    }

    // AC-TF28 and AC-TF27b: the details page's recurrence line

    private fun occurrence(rule: RepeatRule, day: String, weekdays: Set<DayOfWeek> = emptySet()) =
        Occurrence(SeriesId("s"), LocalDate.parse(day), rule, seriesUntil = null, weekdays = weekdays)

    private val names = WeekdayNames.English

    private fun line(task: app.dayflow.task.Task): String {
        val occurrence = checkNotNull(task.occurrence)
        return PlannerText.repeatLine(describeRepeat(occurrence.schedule, task.dueDate, names), occurrenceDay(task, names))
    }

    @Test
    fun anUndatedChooseDaysOccurrenceReadsWeeklyDaysAndThisOccurrence() {
        val wednesday = testTask(
            "o",
            weekStart = thisWeek,
            occurrence = occurrence(RepeatRule.WEEKDAYS, "2026-12-09", setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)),
        )

        assertEquals("Weekly · Mon, Wed, Fri · This occurrence: Wed", line(wednesday))
        assertNull(wednesday.dueDate)
    }

    @Test
    fun theOccurrenceLineForDailyDatedChooseDaysAndOncePerWeek() {
        val daily = testTask("d", weekStart = thisWeek, occurrence = occurrence(RepeatRule.DAILY, "2026-12-10"))
        val dated = testTask(
            "w",
            weekStart = thisWeek,
            dueDate = LocalDate.parse("2026-12-11"),
            occurrence = occurrence(RepeatRule.WEEKDAYS, "2026-12-11", setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY)),
        )
        val once = testTask("o", weekStart = thisWeek, occurrence = occurrence(RepeatRule.WEEKLY, "2026-12-07"))
        val onceDated = testTask("od", weekStart = thisWeek, dueDate = LocalDate.parse("2026-12-11"), occurrence = occurrence(RepeatRule.WEEKLY, "2026-12-11"))

        assertEquals("Every day · This occurrence: Thu", line(daily))
        assertEquals("Weekly · Mon, Fri · This occurrence: Fri", line(dated))
        assertEquals("Once per week", line(once), "Once per week names no occurrence day and needs no deadline")
        assertEquals("Weekly · Fri", line(onceDated))
        assertNull(occurrenceDay(testTask("plain", weekStart = thisWeek), names), "a task outside a series has none")
    }

    @Test
    fun theRepeatDescriptionsNeedNoDeadlineForAnyScheduleAndSortTheChosenDays() {
        val chosen = RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.SUNDAY, DayOfWeek.TUESDAY))

        assertEquals("Weekly · Tue, Sun", describeRepeat(chosen, null, names))
        assertEquals("Weekly · Tue, Sun", describeRepeat(chosen, LocalDate.parse("2026-12-13"), names), "a deadline does not change a chosen-days text")
        assertEquals("Every day", describeRepeat(RepeatSchedule(RepeatRule.DAILY), LocalDate.parse("2026-12-13"), names))
        assertEquals("Choose at least one weekday.", PlannerText.inputErrorMessage(app.dayflow.task.TaskInputError.NoWeekdays, EnglishWeekRangeFormat, EnglishTaskDateFormat))
    }

    // AC-TF23b: every editor_return value restores its place

    private val editTarget = testTask("w", title = "Water plants", weekStart = thisWeek, notes = "Back garden")

    private fun draftFor(editorReturn: EditorReturn, tab: EditorDraftTab, detailReturn: EditorReturn? = null, listId: ListId? = null) = EditorDraft(
        targetTaskId = editTarget.id,
        newTaskId = null,
        editorReturn = editorReturn,
        detailReturn = detailReturn,
        listId = listId,
        tab = tab,
        viewedWeek = thisWeek.next(),
        title = "Water",
        category = TestCategories.FITNESS.id,
        notes = "",
        contentMode = TaskContentMode.NOTES,
        weekStart = thisWeek,
        dueDate = null,
        repeatRule = null,
        weekdays = emptySet(),
        reminderAt = null,
        moreExpanded = false,
        initialCategory = TestCategories.FITNESS.id,
        initialWeekStart = thisWeek,
        updatedAt = Instant.parse("2026-12-09T08:00:00Z"),
        items = emptyList(),
    )

    private fun TestScope.settle() {
        runCurrent()
        advanceTimeBy(DRAFT_DEBOUNCE.inWholeMilliseconds + 1)
        runCurrent()
    }

    @Test
    fun everyEditorReturnRestoresItsDestinationTheViewedWeekAndAnEditorToDiscard() = runTest {
        val cases = listOf(
            Triple(EditorReturn.WEEK, EditorDraftTab.WEEK, PlannerDestination.Week),
            Triple(EditorReturn.INBOX, EditorDraftTab.INBOX, PlannerDestination.Inbox),
            Triple(EditorReturn.PROFILE, EditorDraftTab.PROFILE, PlannerDestination.Profile),
            Triple(EditorReturn.REVIEW, EditorDraftTab.PROFILE, PlannerDestination.Review),
            Triple(EditorReturn.HISTORY, EditorDraftTab.PROFILE, PlannerDestination.History),
            Triple(EditorReturn.LISTS, EditorDraftTab.PROFILE, PlannerDestination.Lists),
            Triple(EditorReturn.LIST_DETAIL, EditorDraftTab.PROFILE, PlannerDestination.Lists),
            Triple(EditorReturn.GOALS, EditorDraftTab.PROFILE, PlannerDestination.Goals),
        )
        assertEquals(EditorReturn.entries.toSet() - EditorReturn.DETAIL, cases.map { it.first }.toSet(), "every non-detail value is covered")

        cases.forEach { (editorReturn, tab, destination) ->
            tasks = FakeTaskOperations(clock)
            tasks.seed(editTarget)
            val drafts = FakeEditorDraftStore(draftFor(editorReturn, tab, listId = ListId("trip").takeIf { editorReturn == EditorReturn.LIST_DETAIL }))
            val model = vm(drafts)
            settle()

            assertEquals(destination, model.uiState.destination, "$editorReturn")
            assertEquals(EditorTarget.Existing(editTarget.id), model.editor.target, "$editorReturn")
            assertNull(model.uiState.detail, "$editorReturn is not from the details page")
            assertEquals(thisWeek.next(), model.uiState.selectedWeek, "$editorReturn restores the viewed week")
            assertEquals(editorReturn == EditorReturn.LIST_DETAIL, model.uiState.listOpenRequest != null, "$editorReturn")
            assertFalse(model.editor.fromDetail)

            model.requestCloseEditor()
            model.confirmDiscard()
            settle()
            assertNull(model.uiState.editor, "$editorReturn")
            assertEquals(destination, model.uiState.destination, "$editorReturn: Cancel returns to where it was")
            assertNull(drafts.stored, "$editorReturn: discard clears the draft")
        }
    }

    @Test
    fun aDetailsDraftRestoresThePageOverEachOfItsOrigins() = runTest {
        listOf(
            Triple(EditorReturn.WEEK, EditorDraftTab.WEEK, PlannerDestination.Week),
            Triple(EditorReturn.INBOX, EditorDraftTab.INBOX, PlannerDestination.Inbox),
            Triple(EditorReturn.REVIEW, EditorDraftTab.PROFILE, PlannerDestination.Review),
            Triple(EditorReturn.HISTORY, EditorDraftTab.PROFILE, PlannerDestination.History),
            Triple(EditorReturn.LISTS, EditorDraftTab.PROFILE, PlannerDestination.Lists),
        ).forEach { (origin, tab, destination) ->
            tasks = FakeTaskOperations(clock)
            tasks.seed(editTarget)
            val model = vm(FakeEditorDraftStore(draftFor(EditorReturn.DETAIL, tab, detailReturn = origin)))
            settle()

            assertEquals(destination, model.uiState.destination, "details opened from $origin")
            assertEquals(editTarget.id, model.detail.taskId)
            assertTrue(model.editor.fromDetail)

            model.requestCloseEditor()
            model.confirmDiscard()
            assertEquals(editTarget.id, model.detail.taskId, "Cancel returns to the details page")
            model.closeDetail()
            assertEquals(destination, model.uiState.destination, "Back from the page returns to $origin")
            assertNull(model.uiState.detail)
        }
    }

    @Test
    fun aDeletedListLeavesTheListsOverviewWithTheRestoredEditorOnTop() = runTest {
        val drafts = FakeEditorDraftStore(draftFor(EditorReturn.LIST_DETAIL, EditorDraftTab.PROFILE, listId = ListId("deleted")))
        tasks.seed(editTarget)
        val model = vm(drafts)
        runCurrent()

        assertEquals(PlannerDestination.Lists, model.uiState.destination)
        val request = assertNotNull(model.uiState.listOpenRequest)
        assertEquals(ListId("deleted"), request.listId)
        // The Lists screen answers a request for a list that no longer exists by staying on its overview and
        // acknowledging it (App.kt); the planner only has to hand the request over once.
        model.acknowledgeListOpenRequest(request.id)
        assertNull(model.uiState.listOpenRequest)
        assertNotNull(model.uiState.editor)
        assertEquals(PlannerDestination.Lists, model.uiState.destination)
    }

    @Test
    fun aNewTaskReturnRestoresWithNoTargetAndItsOwnTask() = runTest {
        val drafts = FakeEditorDraftStore(
            draftFor(EditorReturn.INBOX, EditorDraftTab.INBOX).copy(targetTaskId = null, newTaskId = TaskId("fresh"), weekStart = null, initialWeekStart = null),
        )
        val model = vm(drafts)
        settle()

        assertEquals(EditorTarget.New, model.editor.target)
        assertEquals(PlannerDestination.Inbox, model.uiState.destination)
        assertNull(model.editor.fields.week, "an Inbox draft keeps no week")
        assertEquals(TaskId("fresh"), model.editor.newTaskId)
    }
}
