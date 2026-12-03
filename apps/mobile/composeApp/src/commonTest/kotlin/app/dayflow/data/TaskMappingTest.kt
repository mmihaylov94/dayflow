package app.dayflow.data

import app.dayflow.task.Category
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

class TaskMappingTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-09"))

    private fun entity(
        categoryId: String = Category.PERSONAL_DEVELOPMENT.id,
        notes: String? = null,
        completedAt: Long? = null,
    ) = TaskEntity(
        id = "1b4e28ba-2fa1-41d2-883f-0016d3cca427",
        title = "Read a chapter",
        categoryId = categoryId,
        notes = notes,
        weekStart = "2026-12-07",
        createdAt = 1_796_634_000_123L,
        updatedAt = 1_796_637_600_456L,
        completedAt = completedAt,
    )

    private fun Task.toEntity() = TaskEntity(
        id = id.value,
        title = title,
        categoryId = categoryId,
        notes = notes,
        weekStart = weekStart.toStorage(),
        createdAt = createdAt.toStorage(),
        updatedAt = updatedAt.toStorage(),
        completedAt = completedAt?.toStorage(),
    )

    // Read side only: the stored column is resolved by catalog ID, never by enum name or ordinal. The write side
    // (the raw `category_id` the repository stores) is pinned in TaskRepositoryTest.
    @Test
    fun entityStoresCategoryIdNotNameOrOrdinal() {
        mapOf(
            "work_tasks" to Category.WORK_TASKS,
            "personal_development" to Category.PERSONAL_DEVELOPMENT,
            "events" to Category.EVENTS,
            "shopping" to Category.SHOPPING,
            "random" to Category.RANDOM,
            "fitness" to Category.FITNESS,
        ).forEach { (storedId, category) ->
            assertEquals(category, entity(categoryId = storedId).toTask().category)
        }
        listOf("PERSONAL_DEVELOPMENT", "Personal Development", "1").forEach { notAnId ->
            assertFailsWith<IllegalStateException> { entity(categoryId = notAnId).toTask() }
        }
    }

    @Test
    fun entityStoresWeekStartAsIsoMondayText() {
        assertEquals("2026-12-07", week.toStorage())
        assertEquals(week, entity().toTask().weekStart)
    }

    @Test
    fun entityStoresInstantsAsEpochMillis() {
        assertEquals(1_796_634_000_123L, Instant.fromEpochMilliseconds(1_796_634_000_123L).toStorage())
        val task = entity(completedAt = 1_796_640_000_789L).toTask()
        assertEquals(Instant.fromEpochMilliseconds(1_796_634_000_123L), task.createdAt)
        assertEquals(Instant.fromEpochMilliseconds(1_796_637_600_456L), task.updatedAt)
        assertEquals(Instant.fromEpochMilliseconds(1_796_640_000_789L), task.completedAt)
    }

    @Test
    fun roundTripPreservesAllFields() {
        listOf(
            entity(notes = null, completedAt = null),
            entity(notes = "Line one\nLine two\n\n  indented", completedAt = null),
            entity(notes = "Done notes", completedAt = 1_796_640_000_789L),
            entity(notes = null, completedAt = 1_796_640_000_789L),
        ).forEach { stored ->
            val task = stored.toTask()
            assertEquals(stored, task.toEntity())
            assertEquals(TaskId(stored.id), task.id)
            assertEquals(stored.title, task.title)
            assertEquals(stored.notes, task.notes)
        }
    }

    @Test
    fun unknownStoredCategoryIdFailsLoudly() {
        val error = assertFailsWith<IllegalStateException> { entity(categoryId = "groceries").toTask() }
        val message = error.message.orEmpty()
        assertTrue("1b4e28ba-2fa1-41d2-883f-0016d3cca427" in message, message)
        assertTrue("groceries" in message, message)
    }

    @Test
    fun nowForStorageTruncatesToMilliseconds() {
        val clock = TestClock(Instant.fromEpochSeconds(1_796_634_000L, 123_456_789))
        val now = clock.nowForStorage()
        assertEquals(Instant.fromEpochSeconds(1_796_634_000L, 123_000_000), now)
        assertEquals(now, Instant.fromEpochMilliseconds(now.toStorage()))
    }
}
