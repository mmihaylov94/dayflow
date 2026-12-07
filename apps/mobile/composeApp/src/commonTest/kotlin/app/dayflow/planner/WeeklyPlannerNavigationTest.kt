package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Bottom-bar navigation (AC-TF9, AC-TF10): Inbox, Weekly and Profile are tabs, the Profile page opens Review, History
 * and Lists, Back from those returns to Profile and Back from Profile to the last of Weekly and Inbox, and the selected
 * week survives all of it.
 */
class WeeklyPlannerNavigationTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.vm(vararg seeded: app.dayflow.task.Task): WeeklyPlannerViewModel {
        tasks.seed(*seeded)
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, backgroundScope).also { runCurrent() }
    }

    private val WeeklyPlannerViewModel.editor get() = assertNotNull(uiState.editor)

    @Test
    fun aFreshLaunchShowsWeeklyWithItsTabSelected() = runTest {
        val vm = vm()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(PlannerTab.Week, vm.uiState.tab)
        assertEquals(PlannerTab.Week, vm.uiState.listTab)
        assertNull(vm.uiState.weekPicker)
    }

    @Test
    fun theBarOrderIsInboxWeeklyProfile() {
        assertEquals(listOf(PlannerTab.Inbox, PlannerTab.Week, PlannerTab.Profile), PlannerTab.entries)
        assertEquals(
            listOf(PlannerDestination.Inbox, PlannerDestination.Week, PlannerDestination.Profile),
            PlannerTab.entries.map { it.destination },
        )
    }

    @Test
    fun theBarSwitchesBetweenWeeklyAndInboxAndKeepsTheSelectedWeek() = runTest {
        val vm = vm(testTask("i", weekStart = null))
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek

        vm.selectTab(PlannerTab.Inbox)
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertEquals(PlannerTab.Inbox, vm.uiState.tab)
        assertEquals(viewed, vm.uiState.selectedWeek, "the week is not reset by the Inbox tab")

        vm.selectTab(PlannerTab.Week)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(viewed, vm.uiState.selectedWeek)
    }

    @Test
    fun addTaskFromTheInboxIsUnassignedAndFromWeeklyUsesTheDisplayedWeek() = runTest {
        val vm = vm()
        vm.showNextWeek()
        runCurrent()
        vm.startNewTask(Category.WORK_TASKS)
        assertEquals(thisWeek.next(), vm.editor.fields.week, "Weekly: the displayed week")
        vm.requestCloseEditor()

        vm.selectTab(PlannerTab.Inbox)
        vm.startNewTask(Category.WORK_TASKS)

        assertNull(vm.editor.fields.week, "Inbox: no week")
    }

    @Test
    fun theProfileTabShowsTheProfilePageAndKeepsTheSelectedWeek() = runTest {
        val vm = vm()
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek

        vm.selectTab(PlannerTab.Profile)

        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
        assertEquals(PlannerTab.Profile, vm.uiState.tab)
        assertEquals(PlannerTab.Week, vm.uiState.listTab, "Back returns to Weekly")
        assertEquals(viewed, vm.uiState.selectedWeek)
    }

    @Test
    fun backFromProfileReturnsToTheLastOfWeeklyAndInbox() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Profile)
        vm.navigateBack()
        assertEquals(PlannerDestination.Week, vm.uiState.destination)

        vm.selectTab(PlannerTab.Inbox)
        vm.selectTab(PlannerTab.Profile)
        assertEquals(PlannerTab.Inbox, vm.uiState.listTab)
        vm.navigateBack()

        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
        assertEquals(PlannerTab.Inbox, vm.uiState.tab)
    }

    @Test
    fun theProfileTabIsIgnoredOverAnEditor() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)

        vm.selectTab(PlannerTab.Profile)

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNotNull(vm.uiState.editor)
    }

    @Test
    fun reviewIsAlwaysEnabledAndOpensItsEmptyStateWithNothingUnfinished() = runTest {
        val vm = vm(testTask("now", weekStart = thisWeek))

        vm.openReview()

        assertEquals(PlannerDestination.Review, vm.uiState.destination)
        assertEquals(emptyList(), vm.uiState.review.loadedTasks)
        assertTrue(vm.uiState.review is TaskListState.Loaded)
        assertEquals(0, tasks.createCalls + tasks.editCalls + tasks.moveCalls, "opening writes nothing")
    }

    @Test
    fun backFromReviewHistoryAndListsReturnsToProfileThenToTheListTabOnTheSameWeek() = runTest {
        val vm = vm(testTask("i", weekStart = null))
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek
        val opens = listOf<Pair<PlannerDestination, (WeeklyPlannerViewModel) -> Unit>>(
            PlannerDestination.Review to { it.openReview() },
            PlannerDestination.History to { it.openHistory() },
            PlannerDestination.Lists to { it.openLists() },
        )

        for (listTab in listOf(PlannerTab.Week, PlannerTab.Inbox)) {
            for ((destination, open) in opens) {
                vm.selectTab(listTab)
                vm.selectTab(PlannerTab.Profile)
                open(vm)
                assertEquals(destination, vm.uiState.destination)
                assertEquals(PlannerTab.Profile, vm.uiState.tab, "$destination belongs to the Profile tab")

                vm.navigateBack()
                runCurrent()
                assertEquals(PlannerDestination.Profile, vm.uiState.destination, "$destination back to Profile")

                vm.navigateBack()
                runCurrent()
                assertEquals(listTab.destination, vm.uiState.destination, "Profile back to $listTab")
                assertEquals(viewed, vm.uiState.selectedWeek, "the week is unchanged")
            }
        }
    }

    @Test
    fun backFromTheInboxTabGoesToWeeklyAndBackOnWeeklyDoesNothing() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Inbox)

        vm.navigateBack()
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(PlannerTab.Week, vm.uiState.tab)

        vm.navigateBack()
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
    }

    @Test
    fun navigationIsIgnoredWhileTheEditorIsOpen() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)

        vm.selectTab(PlannerTab.Inbox)
        vm.openReview()
        vm.navigateBack()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNotNull(vm.uiState.editor)
    }
}
