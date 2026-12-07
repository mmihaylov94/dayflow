package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Bottom-bar navigation (AC-78 to AC-81): Weekly and Inbox are tabs, the Profile menu opens Review, History and Lists,
 * Back returns to the tab the screen was opened from, and the selected week survives all of it.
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
        assertFalse(vm.uiState.isProfileMenuOpen)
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
    fun theProfileMenuOpensOnBothTabsAndBackClosesItWithoutNavigating() = runTest {
        val vm = vm()
        vm.openProfileMenu()
        assertTrue(vm.uiState.isProfileMenuOpen)

        vm.navigateBack()
        assertFalse(vm.uiState.isProfileMenuOpen)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)

        vm.selectTab(PlannerTab.Inbox)
        vm.openProfileMenu()
        assertTrue(vm.uiState.isProfileMenuOpen)
        vm.dismissProfileMenu()
        assertFalse(vm.uiState.isProfileMenuOpen)
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
    }

    @Test
    fun selectingATabClosesTheProfileMenu() = runTest {
        val vm = vm()
        vm.openProfileMenu()

        vm.selectTab(PlannerTab.Inbox)

        assertFalse(vm.uiState.isProfileMenuOpen)
        assertEquals(PlannerDestination.Inbox, vm.uiState.destination)
    }

    @Test
    fun theProfileMenuDoesNotOpenOverAnEditorOrAnOpenedScreen() = runTest {
        val vm = vm()
        vm.startNewTask(Category.WORK_TASKS)
        vm.openProfileMenu()
        assertFalse(vm.uiState.isProfileMenuOpen, "not over the editor")
        vm.requestCloseEditor()

        vm.openReview()
        vm.openProfileMenu()

        assertFalse(vm.uiState.isProfileMenuOpen, "not on Review")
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
    fun backFromReviewHistoryAndListsReturnsToTheTabTheyWereOpenedFromOnTheSameWeek() = runTest {
        val vm = vm(testTask("i", weekStart = null))
        vm.showNextWeek()
        runCurrent()
        val viewed = vm.uiState.selectedWeek
        val opens = listOf<Pair<PlannerDestination, (WeeklyPlannerViewModel) -> Unit>>(
            PlannerDestination.Review to { it.openReview() },
            PlannerDestination.History to { it.openHistory() },
            PlannerDestination.Lists to { it.openLists() },
        )

        for (tab in PlannerTab.entries) {
            for ((destination, open) in opens) {
                vm.selectTab(tab)
                open(vm)
                assertEquals(destination, vm.uiState.destination)
                assertEquals(tab, vm.uiState.tab, "$destination remembers its origin")

                vm.navigateBack()
                runCurrent()

                assertEquals(tab.destination, vm.uiState.destination, "$destination back to $tab")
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
