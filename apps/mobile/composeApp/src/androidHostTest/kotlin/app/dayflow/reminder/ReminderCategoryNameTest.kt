package app.dayflow.reminder

import app.dayflow.testing.deleteCategoryAsShown
import android.app.Notification
import android.content.Intent
import app.dayflow.data.rawExecute
import app.dayflow.task.CategoryId
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId
import app.dayflow.testing.TestCategories
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * An undated reminder's text is its category's current name, read when the notification is posted (V2 section 3,
 * AC-CS51), and a task whose category is not in the catalog posts a title-only notification.
 */
@RunWith(RobolectricTestRunner::class)
class ReminderCategoryNameTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    private fun alarmIntent(taskId: String, reminderAt: String): Intent =
        Intent(h.context, ReminderAlarmReceiver::class.java)
            .setAction(ReminderAlarmReceiver.ACTION_REMINDER)
            .setData(ReminderAlarms.reminderUri(TaskId(taskId)))
            .putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_AT, reminderAt)

    private fun Notification.text(): String? = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    @Test
    fun anUndatedReminderShowsTheCurrentCategoryNameAfterARename() = runTest {
        val task = h.create("Stretch", reminder = "2026-12-07T09:00", category = TestCategories.FITNESS)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertIs<app.dayflow.task.CategoryWriteResult.Saved>(h.categories.renameCategory(TestCategories.FITNESS.id, "Gym time"))
        h.clock.now = instant("2026-12-07T09:00:00Z")

        h.fire(assertNotNull(h.alarmFor(task.id)))

        val notification = assertNotNull(h.notificationOf(task.id))
        assertEquals("Stretch", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Gym time", notification.text())
    }

    @Test
    fun aBulgarianCategoryNameIsShownAsStored() = runTest {
        val task = h.create("Разходка", reminder = "2026-12-07T09:00", category = TestCategories.FITNESS)
        h.categories.renameCategory(TestCategories.FITNESS.id, "  Спорт и ЗДРАВЕ ")
        h.clock.now = instant("2026-12-07T09:00:00Z")

        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        assertEquals("Спорт и ЗДРАВЕ", assertNotNull(h.notificationOf(task.id)).text())
    }

    @Test
    fun aCategoryDeletedWithAReplacementShowsTheReplacementName() = runTest {
        val task = h.create("Run", reminder = "2026-12-07T09:00", category = TestCategories.FITNESS)
        h.categories.deleteCategoryAsShown(TestCategories.FITNESS.id, TestCategories.EVENTS.id)
        h.clock.now = instant("2026-12-07T09:00:00Z")

        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        assertEquals(TestCategories.EVENTS.name, assertNotNull(h.notificationOf(task.id)).text())
    }

    @Test
    fun anUnknownCategoryPostsTheTitleOnly() = runTest {
        val task = h.create("Mystery", reminder = "2026-12-07T09:00", category = TestCategories.SHOPPING)
        h.database.rawExecute("UPDATE tasks SET category_id = 'no-such-category' WHERE id = '${task.id.value}'")
        h.clock.now = instant("2026-12-07T09:00:00Z")

        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        val notification = assertNotNull(h.notificationOf(task.id))
        assertEquals("Mystery", notification.extras.getString(Notification.EXTRA_TITLE))
        assertNull(notification.text(), "no category text and not the 'Unknown category' placeholder")
    }

    @Test
    fun aDatedReminderKeepsItsPlannedLabelNotTheCategoryName() = runTest {
        val task = h.create("Dated", reminder = "2026-12-07T09:00", due = "2026-12-11", category = TestCategories.FITNESS)
        h.categories.renameCategory(TestCategories.FITNESS.id, "Gym time")
        h.clock.now = instant("2026-12-07T09:00:00Z")

        handleAlarm(h.reconciler, alarmIntent(task.id.value, "2026-12-07T09:00"))

        val text = assertNotNull(h.notificationOf(task.id)).text()
        assertNotNull(text)
        assertEquals(true, text.startsWith("Planned"), "text was $text")
        assertEquals(false, "Gym" in text)
    }

    @Test
    fun theNameIsLookedUpAtPostTimeNotWhenTheAlarmWasScheduled() = runTest {
        val task = h.create("Stretch", reminder = "2026-12-07T09:00", category = TestCategories.FITNESS)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.categories.renameCategory(TestCategories.FITNESS.id, "First rename")
        h.categories.renameCategory(TestCategories.FITNESS.id, "Second rename")
        h.clock.now = instant("2026-12-07T09:00:00Z")

        h.fire(assertNotNull(h.alarmFor(task.id)))

        assertEquals("Second rename", assertNotNull(h.notificationOf(task.id)).text())
        assertEquals(CategoryId("fitness"), h.repository.getTask(task.id)?.categoryId, "the task itself still holds only the id")
    }
}
