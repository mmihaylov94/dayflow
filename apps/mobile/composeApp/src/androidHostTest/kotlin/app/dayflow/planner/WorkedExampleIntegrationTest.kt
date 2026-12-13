package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.FakeEditorDraftStore
import android.app.Notification
import app.dayflow.reminder.ReminderAlarmReceiver
import app.dayflow.reminder.ReminderAlarms
import app.dayflow.reminder.ReminderHarness
import app.dayflow.reminder.ReminderNotifications
import app.dayflow.reminder.handleAlarm
import app.dayflow.reminder.instant
import app.dayflow.reminder.openTaskIdFrom
import app.dayflow.task.Category
import app.dayflow.task.ReconcileReason
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The trial-readiness worked example, end to end: the planner's ViewModel on the real repository (file-backed Room),
 * the real reconciler with Robolectric's AlarmManager and NotificationManager, and one fixed clock that the test moves.
 *
 * Capture in the Inbox with notes and a deadline, schedule it into last week, give it a reminder three minutes ahead,
 * move it to this week in the review, let its alarm fire, tap the notification, complete the task and read it in the
 * History. A single-threaded dispatcher stands in for the main thread, as in [WeeklyPlannerRepositoryIntegrationTest].
 */
@RunWith(RobolectricTestRunner::class)
class WorkedExampleIntegrationTest {

    /** Wednesday 9 December 2026, 09:00 UTC. */
    private val start = instant("2026-12-09T09:00:00Z")
    private val h = ReminderHarness(start)
    private val thisWeek = WeekStart.containing(LocalDate.parse("2026-12-07"))
    private val lastWeek = thisWeek.previous()
    private val main = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + main)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        h.close()
    }

    private suspend fun <T> WeeklyPlannerViewModel.onMain(action: WeeklyPlannerViewModel.() -> T): T =
        withContext(main) { action() }

    private suspend fun WeeklyPlannerViewModel.awaitState(predicate: (WeeklyPlannerUiState) -> Boolean): WeeklyPlannerUiState =
        withContext(Dispatchers.Default) {
            withTimeout(10.seconds) {
                var state = onMain { uiState }
                while (!predicate(state)) {
                    delay(10.milliseconds)
                    state = onMain { uiState }
                }
                state
            }
        }

    private fun WeeklyPlannerUiState.weekTask(id: TaskId): Task? =
        (content as? WeekContent.Loaded)?.groups?.firstNotNullOfOrNull { g -> g.tasks.firstOrNull { it.id == id } }

    private fun reminderIntent(id: TaskId, reminderAt: String) =
        android.content.Intent(h.context, ReminderAlarmReceiver::class.java)
            .setAction(ReminderAlarmReceiver.ACTION_REMINDER)
            .setData(ReminderAlarms.reminderUri(id))
            .putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT, reminderAt)

    @Test
    fun captureScheduleRemindMoveFireOpenCompleteAndFindInHistory() = runTest {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val vm = withContext(main) { WeeklyPlannerViewModel(h.repository, h.clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), scope) }
        vm.awaitState { it.content is WeekContent.Loaded && it.inbox is TaskListState.Loaded && it.review is TaskListState.Loaded }

        // 1. Capture in the Inbox with notes and a deadline.
        vm.onMain {
            selectTab(PlannerTab.Inbox)
            startNewTask(TestCategories.PERSONAL_DEVELOPMENT.id)
            updateTitle("Renew passport")
            updateNotes("Bring two photos")
            openDuePicker()
            pickDate(LocalDate.parse("2026-12-02"))
            save()
        }
        val captured = vm.awaitState { it.editor == null && it.inbox.loadedTasks.size == 1 }.inbox.loadedTasks.single()
        val id = captured.id
        assertNull(captured.weekStart)
        assertEquals("Bring two photos", captured.notes)
        assertEquals(LocalDate.parse("2026-12-02"), captured.dueDate)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertTrue(h.reminderAlarms().isEmpty(), "no reminder yet")

        // 2. Schedule it into last week from the Inbox.
        h.clock.advanceBy(30.seconds)
        vm.onMain {
            openScheduleChooser(captured)
            moveChooserToPreviousWeek()
            confirmMove()
        }
        val scheduled = vm.awaitState { it.message is PlannerMessage.MovedTasks && it.review.loadedTasks.size == 1 }
        assertEquals(1, assertIs<PlannerMessage.MovedTasks>(scheduled.message).count)
        val inReview = scheduled.review.loadedTasks.single()
        assertEquals(id, inReview.id)
        assertEquals(lastWeek, inReview.weekStart)
        assertEquals("Bring two photos", inReview.notes)
        assertEquals(LocalDate.parse("2026-12-02"), inReview.dueDate)
        assertTrue(scheduled.inbox.loadedTasks.isEmpty())

        // 3. Give it a reminder about three minutes ahead, from the review's task.
        h.clock.advanceBy(30.seconds) // 09:01
        vm.onMain {
            openReview()
            startEditing(inReview)
            openReminderPicker()
            pickDate(LocalDate.parse("2026-12-09"))
            pickReminderTime(LocalTime(9, 4))
        }
        assertEquals(LocalDateTime.parse("2026-12-09T09:04"), vm.onMain { uiState.editor?.fields?.reminderAt })
        vm.onMain { save() }
        val reminded = vm.awaitState { it.editor == null && it.review.loadedTasks.singleOrNull()?.reminderAt != null }
        assertEquals(id, reminded.review.loadedTasks.single().id)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        val alarmBeforeMove = assertNotNull(h.alarmFor(id))
        assertEquals(instant("2026-12-09T09:04:00Z").toEpochMilliseconds(), alarmBeforeMove.triggerAtTime)

        // 4. Move it to this week in the review. Its deadline (Wed 2 Dec) is outside this week, so the user clears it; the
        // task keeps its ID, notes and reminder (clearing a deadline leaves the reminder alone).
        h.clock.advanceBy(1.minutes) // 09:02
        vm.onMain {
            toggleReviewSelection(reminded.review.loadedTasks.single())
            openMoveChooser()
            confirmMove()
        }
        vm.awaitState { it.weekChooser?.conflict != null }
        vm.onMain { clearConflictDeadlines() }
        val moved = vm.awaitState { it.message is PlannerMessage.MovedTasks && it.review.loadedTasks.isEmpty() }
        assertEquals(thisWeek, assertIs<PlannerMessage.MovedTasks>(moved.message).week)
        val inWeek = assertNotNull(vm.awaitState { it.weekTask(id) != null }.weekTask(id))
        assertEquals(id, inWeek.id)
        assertEquals(thisWeek, inWeek.weekStart)
        assertEquals("Bring two photos", inWeek.notes)
        assertNull(inWeek.dueDate)
        assertEquals(LocalDateTime.parse("2026-12-09T09:04"), inWeek.reminderAt)
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        // 5. The alarm is scheduled for the right instant, exactly once.
        val alarm = assertNotNull(h.alarmFor(id))
        assertEquals(1, h.reminderAlarms().size)
        assertEquals(instant("2026-12-09T09:04:00Z").toEpochMilliseconds(), alarm.triggerAtTime)
        assertEquals(mapOf(id to LocalDateTime.parse("2026-12-09T09:04")), h.store.scheduled())
        assertEquals(0, h.posts.get())

        // 6. The alarm fires: one notification, tagged with the task ID.
        h.clock.now = instant("2026-12-09T09:04:00Z")
        h.fire(alarm)
        assertEquals(1, h.posts.get())
        val notification: Notification = assertNotNull(h.notificationOf(id))
        assertEquals(setOf(id), h.notifications.showingTaskIds())
        assertEquals("Renew passport", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Personal Development", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(), "no deadline left, so the text is the category")
        assertEquals(ReminderNotifications.CHANNEL_ID, notification.channelId)
        assertEquals(emptyMap(), h.store.scheduled())
        assertEquals(mapOf(id to LocalDateTime.parse("2026-12-09T09:04")), h.store.delivered())

        // 7. Tapping the notification opens the task's details page through the open-task path (D-64), and Edit task
        // opens its editor.
        val link = shadowOf(notification.contentIntent).savedIntent.dataString
        val opened = assertNotNull(openTaskIdFrom(link, savedStateIsNull = true, launchedFromHistory = false))
        assertEquals(id, opened)
        vm.onMain { openTaskFromReminder(opened) }
        val viewing = vm.awaitState { it.detail?.task != null }
        assertEquals(id, viewing.detail?.taskId)
        assertEquals(PlannerDestination.Week, viewing.destination)
        assertEquals(thisWeek, viewing.selectedWeek)
        assertEquals("Bring two photos", viewing.detail?.task?.notes)
        vm.onMain { editFromDetail() }
        val editing = vm.awaitState { it.editor != null }
        assertEquals(EditorTarget.Existing(id), editing.editor?.target)
        assertEquals("Bring two photos", editing.editor?.fields?.notes)
        assertEquals(LocalDateTime.parse("2026-12-09T09:04"), editing.editor?.fields?.reminderAt)
        assertEquals(false, editing.editor?.hasUnsavedChanges)

        // 8. Complete it.
        h.clock.advanceBy(1.minutes) // 09:05
        vm.onMain {
            requestCloseEditor()
            closeDetail()
            setCompleted(checkNotNull(uiState.weekTask(id)), true)
        }
        vm.awaitState { it.weekTask(id)?.isCompleted == true && it.pendingCompletion.isEmpty() }
        h.reconciler.reconcile(ReconcileReason.DataChanged)

        // 9. Nothing is left to fire: the record is empty, the notification is gone and a stale alarm posts nothing.
        assertEquals(emptyMap(), h.store.scheduled())
        assertEquals(emptyMap(), h.store.delivered())
        assertTrue(h.reminderAlarms().isEmpty())
        assertNull(h.notificationOf(id))
        handleAlarm(h.reconciler, reminderIntent(id, "2026-12-09T09:04"))
        h.reconciler.reconcile(ReconcileReason.Boot)
        assertEquals(1, h.posts.get(), "no second notification")
        assertNull(h.notificationOf(id))

        // 10. The History lists it under Today with its completion time.
        vm.onMain { openHistory() }
        val history = vm.awaitState { (it.history as? HistoryState.Loaded)?.entries?.size == 1 }
        val entry = assertIs<HistoryState.Loaded>(history.history).entries.single()
        assertEquals(id, entry.task.id)
        assertEquals(LocalDateTime.parse("2026-12-09T09:05"), entry.completedAt)
        val rows = historyRows(listOf(entry))
        assertEquals("Today", formatHistoryDate(assertIs<HistoryRow.DateHeader>(rows.first()).date, history.today, EnglishTaskDateFormat))
        assertEquals("Personal Development · 09:05", entry.detailText(TestCategories.all))
    }
}
