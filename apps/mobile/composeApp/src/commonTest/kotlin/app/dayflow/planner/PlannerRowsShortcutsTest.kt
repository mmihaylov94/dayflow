package app.dayflow.planner

import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/** The shortcut row above the weekly list and the reminder bell (AC-34, AC-39, AC-43, AC-46, AC-57). */
class PlannerRowsShortcutsTest {

    private val thisWeek = week("2026-12-07")
    private val lastWeek = thisWeek.previous()
    private val done = Instant.parse("2026-12-08T10:00:00Z")

    private fun inboxOf(vararg tasks: app.dayflow.task.Task) = TaskListState.Loaded(tasks.toList())

    @Test
    fun theRowAlwaysHasInboxHistoryAndListsAndHidesReviewAtZero() {
        val shortcuts = plannerShortcuts(inboxOf(), TaskListState.Loaded(emptyList()))

        assertEquals(listOf(PlannerShortcut.Inbox(0), PlannerShortcut.History, PlannerShortcut.Lists), shortcuts)
        assertEquals(listOf("Inbox 0", "History", "Lists"), shortcuts.map(PlannerText::shortcutText))
    }

    @Test
    fun reviewAppearsBetweenInboxAndHistoryWithItsCountAndListsStaysLast() {
        val review = TaskListState.Loaded(listOf(testTask("a", weekStart = lastWeek), testTask("b", weekStart = lastWeek)))

        val shortcuts = plannerShortcuts(inboxOf(testTask("i", weekStart = null)), review)

        assertEquals(
            listOf(PlannerShortcut.Inbox(1), PlannerShortcut.Review(2), PlannerShortcut.History, PlannerShortcut.Lists),
            shortcuts,
        )
        assertEquals(listOf("Inbox 1", "Review 2", "History", "Lists"), shortcuts.map(PlannerText::shortcutText))
        assertEquals(listOf("Inbox, 1 task", "Review, 2 tasks", "History", "Lists"), shortcuts.map(PlannerText::shortcutLabel))
    }

    @Test
    fun inboxCountsOnlyUnfinishedTasks() {
        val inbox = inboxOf(
            testTask("open1", weekStart = null),
            testTask("open2", weekStart = null),
            testTask("done", weekStart = null, completedAt = done),
        )

        assertEquals(PlannerShortcut.Inbox(2), plannerShortcuts(inbox, TaskListState.Loaded(emptyList())).first())
    }

    @Test
    fun beforeTheListsLoadInboxHasNoCountAndReviewIsHiddenButListsIsAlwaysThere() {
        for (state in listOf(TaskListState.Loading, TaskListState.Failed)) {
            val shortcuts = plannerShortcuts(state, state)

            assertEquals(listOf(PlannerShortcut.Inbox(null), PlannerShortcut.History, PlannerShortcut.Lists), shortcuts)
            assertEquals("Inbox", PlannerText.shortcutText(shortcuts.first()))
        }
    }

    @Test
    fun shortcutKeysAreDistinct() {
        val shortcuts = plannerShortcuts(inboxOf(), TaskListState.Loaded(listOf(testTask("a", weekStart = lastWeek))))

        assertEquals(shortcuts.size, shortcuts.map { it.key }.toSet().size)
    }

    @Test
    fun theStateExtensionUsesTheStatesLists() {
        val state = WeeklyPlannerUiState(
            selectedWeek = thisWeek,
            currentWeek = thisWeek,
            content = WeekContent.Loading(thisWeek),
            pendingCompletion = emptySet(),
            editor = null,
            message = null,
            isCategoryChooserOpen = false,
            expansionChoices = emptyMap(),
            pendingReveal = null,
            inbox = inboxOf(testTask("i", weekStart = null)),
            review = TaskListState.Loaded(listOf(testTask("r", weekStart = lastWeek))),
        )

        assertEquals(
            listOf(PlannerShortcut.Inbox(1), PlannerShortcut.Review(1), PlannerShortcut.History, PlannerShortcut.Lists),
            state.shortcuts(),
        )
    }

    // The bell

    private val now = LocalDateTime.parse("2026-12-09T09:00")

    @Test
    fun anUnfinishedTaskWithAFutureReminderShowsTheBell() {
        assertTrue(testTask("a", weekStart = thisWeek, reminderAt = LocalDateTime.parse("2026-12-09T09:01")).hasUpcomingReminder(now))
        assertTrue(testTask("a", weekStart = null, reminderAt = LocalDateTime.parse("2026-12-20T00:00")).hasUpcomingReminder(now))
    }

    @Test
    fun noBellWithoutAReminderOnceItHasPassedOrWhenFinished() {
        assertFalse(testTask("a", weekStart = thisWeek).hasUpcomingReminder(now))
        assertFalse(testTask("a", weekStart = thisWeek, reminderAt = now).hasUpcomingReminder(now), "at the minute is no longer upcoming")
        assertFalse(testTask("a", weekStart = thisWeek, reminderAt = LocalDateTime.parse("2026-12-09T08:59")).hasUpcomingReminder(now))
        assertFalse(
            testTask("a", weekStart = thisWeek, completedAt = done, reminderAt = LocalDateTime.parse("2026-12-20T09:00"))
                .hasUpcomingReminder(now),
        )
    }

    // R1-9: the bell is judged against the ViewModel's injected clock and time zone

    @Test
    fun theBellUsesTheViewModelsClockAndTimeZone() = runTest {
        val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
        val soon = testTask("soon", weekStart = null, reminderAt = LocalDateTime.parse("2026-12-09T09:01"))
        val passed = testTask("passed", weekStart = null, reminderAt = LocalDateTime.parse("2026-12-09T08:59"))
        val utcTasks = FakeTaskOperations(clock).apply { seed(soon, passed) }
        val utc = WeeklyPlannerViewModel(utcTasks, clock, { TimeZone.UTC }, backgroundScope)
        runCurrent()

        assertEquals(LocalDateTime.parse("2026-12-09T09:00"), utc.uiState.reminderNow)
        assertTrue(utc.uiState.showsReminderBell(soon))
        assertFalse(utc.uiState.showsReminderBell(passed))

        // Same instant in Tokyo is 18:00 local, so neither reminder is upcoming there.
        val tokyoTasks = FakeTaskOperations(clock).apply { seed(soon, passed) }
        val tokyo = WeeklyPlannerViewModel(tokyoTasks, clock, { TimeZone.of("Asia/Tokyo") }, backgroundScope)
        runCurrent()

        assertEquals(LocalDateTime.parse("2026-12-09T18:00"), tokyo.uiState.reminderNow)
        assertFalse(tokyo.uiState.showsReminderBell(soon))

        // A later emission refreshes it from the same injected clock.
        clock.now = Instant.parse("2026-12-09T09:05:00Z")
        utcTasks.seed(testTask("other", weekStart = null))
        runCurrent()
        assertEquals(LocalDateTime.parse("2026-12-09T09:05"), utc.uiState.reminderNow)
        assertFalse(utc.uiState.showsReminderBell(soon))
    }
}
