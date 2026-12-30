package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.FakeEditorDraftStore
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
        return WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }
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

    /** After a logout and a new sign-in the ViewModel is still the one that was left on Profile, on another week. */
    @Test
    fun aPlannerThatWasFilledAgainStartsOnWeeklyInTheCurrentWeek() = runTest {
        val vm = vm(testTask("w", title = "Water plants", weekStart = thisWeek))
        vm.showWeek(thisWeek.next())
        vm.selectTab(PlannerTab.Profile)
        vm.openLists()
        runCurrent()
        vm.showPlannerStart()
        runCurrent()
        assertEquals(PlannerDestination.Week to PlannerTab.Week, vm.uiState.destination to vm.uiState.tab)
        assertEquals(thisWeek, vm.uiState.selectedWeek)
        assertNull(vm.uiState.detail)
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
        vm.startNewTask(TestCategories.WORK_TASKS.id)
        assertEquals(thisWeek.next(), vm.editor.fields.week, "Weekly: the displayed week")
        vm.requestCloseEditor()

        vm.selectTab(PlannerTab.Inbox)
        vm.startNewTask(TestCategories.WORK_TASKS.id)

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
        vm.startNewTask(TestCategories.WORK_TASKS.id)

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
                // Tapping the active Weekly tab on another week returns to the current week (AC-TF49), so only tap a
                // list tab that is not already showing; the viewed week must come through Profile and Back unchanged.
                if (vm.uiState.destination != listTab.destination) vm.selectTab(listTab)
                assertEquals(viewed, vm.uiState.selectedWeek, "$listTab shows the viewed week before Profile opens")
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
        vm.startNewTask(TestCategories.WORK_TASKS.id)

        vm.selectTab(PlannerTab.Inbox)
        vm.openReview()
        vm.navigateBack()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNotNull(vm.uiState.editor)
    }

    @Test
    fun aPickedWeekSurvivesInboxWeeklyProfileListsHistoryReviewAndEveryBack() = runTest {
        val vm = vm(testTask("i", weekStart = null))
        vm.openWeekPicker()
        vm.selectPickerWeek(week("2027-01-04"))
        vm.confirmWeekPicker()
        runCurrent()
        val viewed = week("2027-01-04")
        val observedBefore = tasks.observedWeeks.size

        vm.selectTab(PlannerTab.Inbox)
        vm.selectTab(PlannerTab.Week)
        vm.selectTab(PlannerTab.Profile)
        vm.openLists()
        vm.navigateBack()
        vm.openHistory()
        vm.navigateBack()
        vm.openReview()
        vm.navigateBack()
        runCurrent()
        assertEquals(PlannerDestination.Profile, vm.uiState.destination)
        assertEquals(viewed, vm.uiState.selectedWeek)

        vm.navigateBack()
        runCurrent()
        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertEquals(viewed, vm.uiState.selectedWeek)
        assertTrue(
            tasks.observedWeeks.drop(observedBefore).all { it == viewed },
            "no other week was observed on the way: ${tasks.observedWeeks.drop(observedBefore)}",
        )
        vm.openWeekPicker()
        assertEquals(viewed, assertNotNull(vm.uiState.weekPicker).selected, "the picker still opens on the viewed week")
    }

    @Test
    fun theWeekPickerClosesWhenAnotherTabOrPageIsOpenedAndDoesNotReopenOnReturn() = runTest {
        val vm = vm()
        vm.openWeekPicker()

        vm.selectTab(PlannerTab.Profile)
        vm.openLists()
        vm.navigateBack()
        vm.navigateBack()

        assertEquals(PlannerDestination.Week, vm.uiState.destination)
        assertNull(vm.uiState.weekPicker)
    }

    @Test
    fun backWithThePickerOpenOnlyClosesItEvenAfterTheInboxTab() = runTest {
        val vm = vm()
        vm.selectTab(PlannerTab.Inbox)
        vm.selectTab(PlannerTab.Week)
        vm.openWeekPicker()

        vm.navigateBack()
        assertNull(vm.uiState.weekPicker)
        assertEquals(PlannerDestination.Week, vm.uiState.destination)

        vm.navigateBack()
        assertEquals(PlannerDestination.Week, vm.uiState.destination, "a second Back on Weekly does nothing")
    }

    @Test
    fun theProfilePageHasNoDestinationOrStateForCategoriesProfileSettingsOrLogOut() = runTest {
        val vm = vm()
        val before = vm.uiState

        vm.selectTab(PlannerTab.Profile)

        // Only the enabled rows lead anywhere; the disabled rows have no destination to reach. Search and Categories
        // are V2 section 3 destinations; Goals joined them in V2 section 4 and Backup in v2 section 5.
        assertEquals(
            setOf("Week", "Inbox", "Profile", "Review", "History", "Lists", "Search", "Categories", "Goals", "Backup"),
            PlannerDestination.entries.map { it.name }.toSet(),
        )
        assertEquals(
            before.copy(destination = PlannerDestination.Profile, tab = PlannerTab.Profile, reminderNow = vm.uiState.reminderNow),
            vm.uiState,
            "opening Profile changes only the destination and the tab",
        )
    }

    @Test
    fun theDisabledProfileRowsAndTheNameFallbackHaveTheirLabels() {
        assertEquals("Dayflow user", PlannerText.PROFILE_NAME_FALLBACK)
        assertEquals("Categories", PlannerText.MENU_CATEGORIES)
        assertEquals("Profile settings", PlannerText.MENU_PROFILE_SETTINGS)
        assertEquals("Log out", PlannerText.LOG_OUT)
        val labels = listOf(
            PlannerText.MENU_LISTS,
            PlannerText.MENU_HISTORY,
            PlannerText.MENU_REVIEW,
            PlannerText.MENU_GOALS,
            PlannerText.MENU_CATEGORIES,
            PlannerText.MENU_PROFILE_SETTINGS,
            PlannerText.LOG_OUT,
        )
        assertEquals(labels.size, labels.toSet().size, "every row has its own label")
    }
}
