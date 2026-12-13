package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.reminder.NotificationAccess
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Occurrence
import app.dayflow.task.RepeatRule
import app.dayflow.task.SeriesId
import app.dayflow.task.Task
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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone

/** The editor's reminder on the planner's side (AC-46, AC-48): set, change, remove, errors, notices and the permission ask. */
class WeeklyPlannerReminderTest {

    /** Wednesday 9 December 2026, 09:00 UTC. */
    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val thisWeek = week("2026-12-07")
    private val tasks = FakeTaskOperations(clock)
    private var zone: TimeZone = TimeZone.UTC

    private fun TestScope.loadedViewModel(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { zone }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    private val WeeklyPlannerViewModel.editor: TaskEditorState get() = assertNotNull(uiState.editor)

    private fun WeeklyPlannerViewModel.chooseReminder(date: String, hour: Int, minute: Int, second: Int = 0) {
        openReminderPicker()
        pickDate(LocalDate.parse(date))
        pickReminderTime(LocalTime(hour, minute, second))
    }

    private fun WeeklyPlannerViewModel.newTask(title: String = "Call the bank") {
        startNewTask(TestCategories.WORK_TASKS.id)
        updateTitle(title)
    }

    private fun at(text: String) = LocalDateTime.parse(text)

    // Set, change, remove

    @Test
    fun theReminderIsChosenInTwoStepsAtMinutePrecisionAndSavedWithTheTask() = runTest {
        val vm = loadedViewModel()
        vm.newTask()
        assertNull(vm.editor.fields.reminderAt)

        vm.openReminderPicker()
        assertEquals(DatePickerPurpose.Reminder, vm.editor.datePicker)
        vm.pickDate(LocalDate.parse("2026-12-11"))
        assertNull(vm.editor.datePicker)
        assertEquals(LocalDate.parse("2026-12-11"), vm.editor.reminderTimeDate)
        assertNull(vm.editor.fields.reminderAt, "nothing is set until a time is confirmed")
        assertNull(vm.editor.fields.dueDate, "the reminder's date is not a due date")

        vm.pickReminderTime(LocalTime(9, 30, 59))

        assertEquals(at("2026-12-11T09:30"), vm.editor.fields.reminderAt)
        assertNull(vm.editor.reminderTimeDate)
        assertNull(vm.editor.reminderError)
        assertTrue(vm.editor.hasUnsavedChanges)

        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals(at("2026-12-11T09:30"), tasks.savedDrafts.single().reminderAt)
        assertEquals(at("2026-12-11T09:30"), tasks.tasks.single().reminderAt)
    }

    @Test
    fun cancellingEitherPickerLeavesTheReminderAsItWas() = runTest {
        val task = testTask("a", weekStart = thisWeek, reminderAt = at("2026-12-12T08:00"))
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)

        vm.openReminderPicker()
        vm.dismissDatePicker()
        assertEquals(at("2026-12-12T08:00"), vm.editor.fields.reminderAt)
        assertNull(vm.editor.datePicker)

        vm.openReminderPicker()
        vm.pickDate(LocalDate.parse("2026-12-20"))
        vm.dismissReminderTimePicker()

        assertEquals(at("2026-12-12T08:00"), vm.editor.fields.reminderAt)
        assertNull(vm.editor.reminderTimeDate)
        assertFalse(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun changingAReminderStoresTheNewTimeAndRemovingItClearsIt() = runTest {
        val task = testTask("a", weekStart = thisWeek, reminderAt = at("2026-12-12T08:00"))
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        assertEquals(at("2026-12-12T08:00"), vm.editor.fields.reminderAt)

        vm.chooseReminder("2026-12-13", 17, 45)
        vm.save()
        runCurrent()
        assertEquals(at("2026-12-13T17:45"), tasks.tasks.single().reminderAt)

        vm.startEditing(tasks.tasks.single())
        vm.removeReminder()
        assertNull(vm.editor.fields.reminderAt)
        assertNull(vm.editor.reminderError)
        vm.save()
        runCurrent()

        assertNull(tasks.tasks.single().reminderAt)
        assertNull(tasks.savedDrafts.last().reminderAt)
    }

    @Test
    fun savingOtherChangesKeepsTheTasksReminder() = runTest {
        val task = testTask("a", weekStart = thisWeek, reminderAt = at("2026-12-12T08:00"))
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)

        vm.updateTitle("Renamed")
        vm.save()
        runCurrent()

        assertEquals(at("2026-12-12T08:00"), tasks.savedDrafts.single().reminderAt)
        assertEquals(at("2026-12-12T08:00"), tasks.tasks.single().reminderAt)
        assertEquals("Renamed", tasks.tasks.single().title)
    }

    @Test
    fun theReminderIsIndependentOfTheDueDateAndTheWeek() = runTest {
        val vm = loadedViewModel()
        vm.newTask()
        vm.setDueToday()

        vm.chooseReminder("2026-12-10", 8, 0)

        assertEquals(LocalDate.parse("2026-12-09"), vm.editor.fields.dueDate)
        assertEquals(thisWeek, vm.editor.fields.week)
        vm.setDueTomorrow()
        assertEquals(at("2026-12-10T08:00"), vm.editor.fields.reminderAt)
        vm.clearDueDate()
        assertEquals(at("2026-12-10T08:00"), vm.editor.fields.reminderAt)
    }

    @Test
    fun anInboxTaskCanHaveAReminder() = runTest {
        val vm = loadedViewModel()
        vm.selectTab(PlannerTab.Inbox)
        vm.newTask("Pay rent")

        vm.chooseReminder("2026-12-28", 10, 0)
        vm.save()
        runCurrent()

        val stored = tasks.tasks.single()
        assertNull(stored.weekStart)
        assertEquals(at("2026-12-28T10:00"), stored.reminderAt)
    }

    @Test
    fun theReminderValueFollowsTheTwelveOrTwentyFourHourSetting() {
        val dates = EnglishTaskDateFormat
        assertEquals("11/12/2026, 21:05", formatReminder(at("2026-12-11T21:05"), dates, is24Hour = true))
        assertEquals("11/12/2026, 09:00", formatReminder(at("2026-12-11T09:00"), dates, is24Hour = true))
        assertEquals("11/12/2026, 9:05 pm", formatReminder(at("2026-12-11T21:05"), dates, is24Hour = false))
        assertEquals("11/12/2026, 9:00 am", formatReminder(at("2026-12-11T09:00"), dates, is24Hour = false))
        assertEquals(
            "11/12/2026, 21:05 (passed)",
            PlannerText.reminderValue(formatReminder(at("2026-12-11T21:05"), dates, is24Hour = true), true),
        )
    }

    // AC-46: the past-time error keeps everything entered

    @Test
    fun aPastTimeShowsTheErrorAtOnceKeepsItAndSaveRefusesIt() = runTest {
        val vm = loadedViewModel()
        vm.newTask("Call the bank")
        vm.updateNotes("Ask about fees")

        vm.chooseReminder("2026-12-09", 9, 0) // exactly now is not in the future

        assertEquals(ReminderError.PAST, vm.editor.reminderError)
        assertEquals("Choose a time in the future.", PlannerText.reminderErrorMessage(ReminderError.PAST))
        assertEquals(at("2026-12-09T09:00"), vm.editor.fields.reminderAt, "the value is kept")

        vm.save()
        runCurrent()

        assertEquals(0, tasks.createCalls)
        assertTrue(tasks.tasks.isEmpty())
        assertEquals(ReminderError.PAST, vm.editor.reminderError)
        assertEquals("Call the bank", vm.editor.fields.title)
        assertEquals("Ask about fees", vm.editor.fields.notes)
        assertFalse(vm.editor.isSaving)
        assertTrue(vm.editor.hasUnsavedChanges)
    }

    @Test
    fun aPastReminderIsReportedTogetherWithTheFieldErrors() = runTest {
        val vm = loadedViewModel()
        vm.newTask("")
        vm.chooseReminder("2026-12-08", 9, 0)

        vm.save()

        assertEquals(0, tasks.createCalls)
        assertEquals(ReminderError.PAST, vm.editor.reminderError)
        assertTrue(vm.editor.errors.isNotEmpty(), "the empty title is reported too")
        assertEquals(app.dayflow.task.TaskInputField.TITLE, vm.editor.focusRequest?.field)
    }

    @Test
    fun aFutureMinuteIsAcceptedAndPickingItClearsTheError() = runTest {
        val vm = loadedViewModel()
        vm.newTask()
        vm.chooseReminder("2026-12-09", 8, 0)
        assertEquals(ReminderError.PAST, vm.editor.reminderError)

        vm.chooseReminder("2026-12-09", 9, 1)

        assertNull(vm.editor.reminderError)
        vm.save()
        runCurrent()
        assertEquals(at("2026-12-09T09:01"), tasks.tasks.single().reminderAt)
    }

    @Test
    fun removingAPastReminderClearsItsError() = runTest {
        val vm = loadedViewModel()
        vm.newTask()
        vm.chooseReminder("2026-12-01", 8, 0)

        vm.removeReminder()

        assertNull(vm.editor.reminderError)
        vm.save()
        runCurrent()
        assertNull(tasks.tasks.single().reminderAt)
    }

    @Test
    fun pastIsJudgedInTheDeviceTimeZone() = runTest {
        zone = TimeZone.of("Europe/Sofia") // 09:00Z is 11:00 there
        val vm = loadedViewModel()
        vm.newTask()

        vm.chooseReminder("2026-12-09", 10, 30)
        assertEquals(ReminderError.PAST, vm.editor.reminderError)

        vm.chooseReminder("2026-12-09", 11, 1)
        assertNull(vm.editor.reminderError)
    }

    @Test
    fun anUnchangedReminderThatAlreadyPassedDoesNotBlockSaving() = runTest {
        val task = testTask("a", weekStart = thisWeek, reminderAt = at("2026-12-08T10:00"))
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        assertTrue(vm.editor.isReminderPassed)

        vm.updateTitle("Renamed")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.editor)
        assertEquals("Renamed", tasks.tasks.single().title)
        assertEquals(at("2026-12-08T10:00"), tasks.tasks.single().reminderAt)
    }

    @Test
    fun changingAPassedReminderToAnotherPastTimeIsRefusedAndNoLongerShowsPassed() = runTest {
        val task = testTask("a", weekStart = thisWeek, reminderAt = at("2026-12-08T10:00"))
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)

        vm.chooseReminder("2026-12-07", 8, 0)

        assertFalse(vm.editor.isReminderPassed)
        assertEquals(ReminderError.PAST, vm.editor.reminderError)
        vm.save()
        assertEquals(0, tasks.editCalls)
    }

    // AC-46: the repeating-series window

    @Test
    fun aRepeatingTasksReminderMoreThanSixDaysFromItsDueDateIsRefusedAndKeptUntilFixed() = runTest {
        val vm = loadedViewModel()
        vm.newTask("Water plants")
        vm.setDueToday()
        vm.selectRepeat(RepeatRule.DAILY)
        vm.chooseReminder("2026-12-16", 9, 0)

        vm.save()
        runCurrent()

        assertEquals(ReminderError.OUTSIDE_WINDOW, vm.editor.reminderError)
        assertEquals(
            "For a repeating task, choose a reminder within 6 days of the planned day.",
            PlannerText.reminderErrorMessage(ReminderError.OUTSIDE_WINDOW),
        )
        assertEquals(0, tasks.createCalls, "nothing is written")
        assertEquals("Water plants", vm.editor.fields.title)
        assertEquals(at("2026-12-16T09:00"), vm.editor.fields.reminderAt)
        assertFalse(vm.editor.isSaving)

        vm.openDuePicker()
        vm.pickDate(LocalDate.parse("2026-12-13"))

        assertNull(vm.editor.reminderError, "a new due date puts the reminder back in range")
        vm.save()
        runCurrent()
        assertEquals(at("2026-12-16T09:00"), tasks.tasks.single().reminderAt)
        assertEquals(RepeatRule.DAILY, tasks.tasks.single().occurrence?.rule)
    }

    @Test
    fun aReminderSixDaysFromTheDueDateOfARepeatingTaskIsAccepted() = runTest {
        val vm = loadedViewModel()
        vm.newTask("Water plants")
        vm.setDueTomorrow() // 10 Dec
        vm.selectRepeat(RepeatRule.WEEKLY)
        vm.chooseReminder("2026-12-16", 9, 0)
        vm.save()
        runCurrent()

        assertEquals(1, tasks.createCalls)
        assertNull(vm.uiState.editor)

        val farther = loadedViewModel()
        farther.newTask("Other")
        farther.setDueTomorrow()
        farther.selectRepeat(RepeatRule.WEEKLY)
        farther.chooseReminder("2026-12-17", 9, 0)
        farther.save()
        assertEquals(ReminderError.OUTSIDE_WINDOW, farther.editor.reminderError)
    }

    @Test
    fun changingAnOccurrencesReminderAsksTheScopeAndOnlyThisAndFollowingChecksTheWindow() = runTest {
        val occurrence = Occurrence(SeriesId("s"), LocalDate.parse("2026-12-10"), RepeatRule.WEEKLY, null)
        val task: Task = testTask(
            "a",
            weekStart = thisWeek,
            dueDate = LocalDate.parse("2026-12-10"),
            occurrence = occurrence,
            reminderAt = at("2026-12-10T08:00"),
        )
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.startEditing(task)
        vm.chooseReminder("2026-12-20", 8, 0)

        vm.save()
        assertEquals(ScopePrompt(allowThisOccurrence = true), vm.editor.scopePrompt)

        vm.chooseSaveScope(ChangeScope.THIS_AND_FOLLOWING)
        runCurrent()
        assertEquals(ReminderError.OUTSIDE_WINDOW, vm.editor.reminderError)
        assertEquals(0, tasks.editCalls)

        vm.save()
        vm.chooseSaveScope(ChangeScope.THIS_OCCURRENCE)
        runCurrent()

        assertEquals(listOf(ChangeScope.THIS_OCCURRENCE), tasks.editScopes)
        assertNull(vm.uiState.editor)
        assertEquals(at("2026-12-20T08:00"), tasks.tasks.single().reminderAt)
    }

    // AC-48: notices

    @Test
    fun noticesAppearOnlyWhileAReminderIsSet() {
        assertEquals(emptyList(), reminderNotices(null, NotificationAccess.Denied, exactTiming = false))
        assertEquals(emptyList(), reminderNotices(at("2026-12-11T09:00"), NotificationAccess.Allowed, exactTiming = true))
    }

    @Test
    fun notificationsOffAndNoExactTimingAreSeparateNotices() {
        val reminder = at("2026-12-11T09:00")

        assertEquals(listOf(ReminderNotice.NOTIFICATIONS_OFF), reminderNotices(reminder, NotificationAccess.Denied, true))
        assertEquals(listOf(ReminderNotice.MAY_ARRIVE_LATE), reminderNotices(reminder, NotificationAccess.Allowed, false))
        assertEquals(
            listOf(ReminderNotice.NOTIFICATIONS_OFF, ReminderNotice.MAY_ARRIVE_LATE),
            reminderNotices(reminder, NotificationAccess.Denied, false),
        )
    }

    @Test
    fun neverAskedIsNotARefusal() {
        assertEquals(emptyList(), reminderNotices(at("2026-12-11T09:00"), NotificationAccess.NotRequested, exactTiming = true))
        assertEquals(
            listOf(ReminderNotice.MAY_ARRIVE_LATE),
            reminderNotices(at("2026-12-11T09:00"), NotificationAccess.NotRequested, exactTiming = false),
        )
    }

    // AC-48: the permission request

    @Test
    fun confirmingAFutureTimeAsksForPermissionOnceWhenNeverAsked() = runTest {
        val vm = loadedViewModel()
        vm.onNotificationAccessChanged(NotificationAccess.NotRequested)
        vm.newTask()
        vm.openReminderPicker()
        vm.pickDate(LocalDate.parse("2026-12-11"))
        assertNull(vm.uiState.notificationRequest, "choosing a date alone asks nothing")

        vm.pickReminderTime(LocalTime(9, 0))

        val request = assertNotNull(vm.uiState.notificationRequest)
        vm.acknowledgeNotificationRequest(request.id)
        assertNull(vm.uiState.notificationRequest)
    }

    @Test
    fun theRequestHappensOnceEvenWhenAccessStaysNotRequested() = runTest {
        val vm = loadedViewModel()
        vm.onNotificationAccessChanged(NotificationAccess.NotRequested)
        vm.newTask()
        vm.chooseReminder("2026-12-11", 9, 0)
        val first = assertNotNull(vm.uiState.notificationRequest)
        vm.acknowledgeNotificationRequest(first.id)

        vm.chooseReminder("2026-12-12", 9, 0) // the platform never reported a decision
        vm.removeReminder()
        vm.chooseReminder("2026-12-13", 9, 0)
        vm.save()
        runCurrent()

        assertNull(vm.uiState.notificationRequest, "no second request, no loop")
    }

    @Test
    fun aStaleAcknowledgementDoesNotClearANewerRequest() = runTest {
        val vm = loadedViewModel()
        vm.onNotificationAccessChanged(NotificationAccess.NotRequested)
        vm.newTask()
        vm.chooseReminder("2026-12-11", 9, 0)
        val request = assertNotNull(vm.uiState.notificationRequest)

        vm.acknowledgeNotificationRequest(request.id + 1)

        assertEquals(request, vm.uiState.notificationRequest)
    }

    @Test
    fun noRequestWhenAllowedOrDeniedOrForAPastTimeOrWithoutAReminder() = runTest {
        for (access in listOf(NotificationAccess.Allowed, NotificationAccess.Denied)) {
            val vm = loadedViewModel()
            vm.onNotificationAccessChanged(access)
            vm.newTask()
            vm.chooseReminder("2026-12-11", 9, 0)
            assertNull(vm.uiState.notificationRequest, access.name)
        }

        val vm = loadedViewModel()
        vm.onNotificationAccessChanged(NotificationAccess.NotRequested)
        vm.newTask()
        vm.chooseReminder("2026-12-08", 9, 0)
        assertNull(vm.uiState.notificationRequest, "a refused past time asks nothing")
        vm.removeReminder()
        vm.save()
        runCurrent()
        assertNull(vm.uiState.notificationRequest, "a task without a reminder asks nothing")

        vm.newTask("Second")
        vm.chooseReminder("2026-12-11", 9, 0)
        assertNotNull(vm.uiState.notificationRequest, "the first confirmed future time asks, since nothing was asked before")
    }

    @Test
    fun openingATaskThatHasAReminderAsksNothing() = runTest {
        val task = testTask("a", weekStart = thisWeek, reminderAt = at("2026-12-12T08:00"))
        tasks.seed(task)
        val vm = loadedViewModel()
        vm.onNotificationAccessChanged(NotificationAccess.NotRequested)

        vm.startEditing(task)
        vm.updateTitle("x")
        vm.save()
        runCurrent()

        assertNull(vm.uiState.notificationRequest)
    }
}
