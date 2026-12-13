package app.dayflow.reminder

import app.dayflow.testing.TestCategories
import app.dayflow.data.ListRepository
import app.dayflow.data.awaitMatching
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemUpdated
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListKind
import app.dayflow.task.Category
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.ReconcileReason
import app.dayflow.task.Task
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import app.dayflow.task.WeekStart
import app.dayflow.testing.today
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A task completed or reopened through its checklist drives the same reminder state as the planner's checkbox (AC-91,
 * AC-92): the last tick cancels the alarm and any showing notification and adds one History entry; an untick reopens the
 * task and schedules a still-future reminder again, and a reopened task whose reminder has passed never fires.
 * Real repository, real reconciler, Robolectric alarms and notifications.
 */
@RunWith(RobolectricTestRunner::class)
class ChecklistCompletionReminderTest {

    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))
    private val week = WeekStart.containing(LocalDate.parse("2026-12-07"))

    @AfterTest
    fun tearDown() = h.close()

    private suspend fun checklistTask(reminder: String?, vararg titles: String): Task = assertIs<TaskCreated>(
        h.repository.createTask(
            TaskDraft(
                title = "Pack for the trip",
                categoryId = TestCategories.RANDOM.id,
                notes = null,
                weekStart = week,
                reminderAt = reminder?.let(LocalDateTime::parse),
                contentMode = TaskContentMode.CHECKLIST,
                checklist = titles.map { ChecklistDraftItem(ChecklistItemId.random(), it) },
            ),
            h.clock.today(h.zone),
            TaskId.random(),
        ),
    ).task

    private suspend fun items(id: TaskId): List<ChecklistItem> = checkNotNull(awaitMatching(h.repository.observeTaskChecklist(id)) { true }).items

    private suspend fun tick(id: TaskId, title: String, checked: Boolean = true) =
        h.repository.setChecklistItemChecked(items(id).single { it.title == title }.id, checked)

    private suspend fun reconcile() = h.reconciler.reconcile(ReconcileReason.DataChanged)

    private suspend fun history(): List<TaskId> = awaitMatching(h.repository.observeCompleted()) { true }.map { it.id }

    @Test
    fun theLastTickCancelsTheAlarmAndTheRecordAndAddsOneHistoryEntry() = runTest {
        val task = checklistTask("2026-12-08T09:30", "Passport", "Charger")
        reconcile()
        assertNotNull(h.alarmFor(task.id))

        tick(task.id, "Passport")
        reconcile()
        assertNotNull(h.alarmFor(task.id), "an incomplete checklist keeps its reminder")

        h.clock.now = instant("2026-12-07T08:05:00Z")
        tick(task.id, "Charger")
        reconcile()
        reconcile()

        assertNull(h.alarmFor(task.id))
        assertEquals(emptyMap(), h.store.scheduled())
        assertEquals(listOf(task.id), history())
        assertEquals(0, h.posts.get())
    }

    @Test
    fun theLastTickCancelsAShowingNotification() = runTest {
        val task = checklistTask("2026-12-07T09:00", "Passport")
        reconcile()
        h.clock.now = instant("2026-12-07T09:00:00Z")
        h.fire(assertNotNull(h.alarmFor(task.id)))
        assertNotNull(h.notificationOf(task.id))

        tick(task.id, "Passport")
        reconcile()

        assertNull(h.notificationOf(task.id))
        assertEquals(listOf(task.id), history())
    }

    @Test
    fun untickingReopensTheTaskAndScheduleTheStillFutureReminderAgain() = runTest {
        val task = checklistTask("2026-12-08T09:30", "Passport", "Charger")
        tick(task.id, "Passport")
        tick(task.id, "Charger")
        reconcile()
        assertNull(h.alarmFor(task.id))

        h.clock.now = instant("2026-12-07T08:10:00Z")
        tick(task.id, "Charger", checked = false)
        reconcile()

        assertNull(h.repository.getTask(task.id)?.completedAt)
        assertEquals(emptyList(), history())
        val alarm = assertNotNull(h.alarmFor(task.id))
        assertEquals(instant("2026-12-08T09:30:00Z").toEpochMilliseconds(), alarm.triggerAtTime)
        assertEquals(1, h.reminderAlarms().size)
    }

    @Test
    fun aReopenedChecklistTaskWhoseReminderHasPassedNeverFires() = runTest {
        val task = checklistTask("2026-12-07T09:00", "Passport")
        reconcile()
        tick(task.id, "Passport")
        reconcile()
        assertNull(h.alarmFor(task.id))

        h.clock.now = instant("2026-12-07T09:30:00Z")
        tick(task.id, "Passport", checked = false)
        reconcile()
        h.reconciler.reconcile(ReconcileReason.Boot)

        assertNull(h.alarmFor(task.id), "its time passed while it was done")
        assertEquals(0, h.posts.get())
        assertEquals(emptyMap(), h.store.scheduled())
    }

    @Test
    fun aTaskWithNoReminderNeverSchedulesAnythingWhateverItsTicks() = runTest {
        val task = checklistTask(null, "Passport")

        tick(task.id, "Passport")
        reconcile()
        tick(task.id, "Passport", checked = false)
        reconcile()

        assertEquals(emptyList(), h.reminderAlarms())
        assertEquals(emptyMap(), h.store.scheduled())
    }

    @Test
    fun addingAnItemToACompletedTaskKeepsItsReminderOff() = runTest {
        val task = checklistTask("2026-12-08T09:30", "Passport")
        tick(task.id, "Passport")
        reconcile()
        assertNull(h.alarmFor(task.id))
        val stored = checkNotNull(h.repository.getTask(task.id))
        val existing = items(task.id).map { ChecklistDraftItem(it.id, it.title) }

        assertIs<TaskUpdated>(
            h.repository.editTask(
                task.id,
                TaskDraft(
                    stored.title, stored.categoryId, null, stored.weekStart, null, null, stored.reminderAt,
                    TaskContentMode.CHECKLIST, existing + ChecklistDraftItem(ChecklistItemId.random(), "Adapter"),
                ),
                today = h.clock.today(h.zone),
            ),
        )
        reconcile()

        // D-91 withdraws I5: the task stays completed, so its reminder does not come back.
        assertEquals(stored.completedAt, h.repository.getTask(task.id)?.completedAt)
        assertNull(h.alarmFor(task.id))
    }

    @Test
    fun checkingTheLinkedListItemDrivesTheReminderLikeTheChecklist() = runTest {
        val lists = ListRepository(h.database, h.clock)
        val list = assertIs<ListCreated>(lists.createList("Trip", ListKind.LIST)).list
        val item = assertIs<ItemAdded>(lists.addItem(list.id, "Pack for the trip")).item
        val scheduled = assertIs<ItemScheduled>(lists.scheduleItem(item.id, TestCategories.RANDOM.id, week)).task
        assertIs<TaskUpdated>(
            h.repository.editTask(
                scheduled.id,
                TaskDraft(
                    scheduled.title, scheduled.categoryId, null, scheduled.weekStart, null, null,
                    LocalDateTime.parse("2026-12-08T09:30"), TaskContentMode.CHECKLIST,
                    listOf("Passport", "Charger").map { ChecklistDraftItem(ChecklistItemId.random(), it) },
                ),
                today = h.clock.today(h.zone),
            ),
        )
        tick(scheduled.id, "Passport")
        reconcile()
        assertNotNull(h.alarmFor(scheduled.id))

        h.clock.now = instant("2026-12-07T08:20:00Z")
        assertIs<ItemUpdated>(lists.setItemChecked(item.id, true, OpenSubtaskChoice.COMPLETE_ALL))
        reconcile()

        assertNull(h.alarmFor(scheduled.id))
        assertEquals(emptyMap(), h.store.scheduled())
        assertEquals(listOf(scheduled.id), history(), "one History entry")
        assertEquals(listOf(true, true), items(scheduled.id).map { it.isChecked }, "U-1: the outstanding item was ticked")

        h.clock.now = instant("2026-12-07T08:30:00Z")
        assertIs<ItemUpdated>(lists.setItemChecked(item.id, false))
        reconcile()

        assertNotNull(h.alarmFor(scheduled.id), "the reopened task's future reminder is scheduled again")
        assertEquals(emptyList(), history())
        assertEquals(listOf(true, false), items(scheduled.id).map { it.isChecked }, "only the item the completion ticked was unticked")
    }
}
