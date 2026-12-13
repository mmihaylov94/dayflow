package app.dayflow.data

import app.dayflow.task.CategoryId
import app.dayflow.testing.TestCategories
import app.dayflow.task.Category
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate

class TaskMappingTest {

    private val week = WeekStart.containing(LocalDate.parse("2026-12-09"))

    private fun entity(
        categoryId: String = TestCategories.PERSONAL_DEVELOPMENT.id.value,
        notes: String? = null,
        completedAt: Long? = null,
    ) = TaskEntity(
        id = "1b4e28ba-2fa1-41d2-883f-0016d3cca427",
        title = "Read a chapter",
        titleKey = "read a chapter",
        categoryId = categoryId,
        notes = notes,
        notesKey = notes?.lowercase(),
        weekStart = "2026-12-07",
        createdAt = 1_796_634_000_123L,
        updatedAt = 1_796_637_600_456L,
        completedAt = completedAt,
    )

    private fun Task.toEntity() = TaskEntity(
        id = id.value,
        title = title,
        titleKey = title.lowercase(),
        categoryId = categoryId.value,
        notes = notes,
        notesKey = notes?.lowercase(),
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
            "work_tasks" to TestCategories.WORK_TASKS,
            "personal_development" to TestCategories.PERSONAL_DEVELOPMENT,
            "events" to TestCategories.EVENTS,
            "shopping" to TestCategories.SHOPPING,
            "random" to TestCategories.RANDOM,
            "fitness" to TestCategories.FITNESS,
        ).forEach { (storedId, category) ->
            assertEquals(category.id, entity(categoryId = storedId).toTask().categoryId)
        }
        // V2 section 3: an id not in the catalog is kept as stored (the UI shows "Unknown category"), never rejected.
        listOf("PERSONAL_DEVELOPMENT", "Personal Development", "1").forEach { notAnId ->
            assertEquals(CategoryId(notAnId), entity(categoryId = notAnId).toTask().categoryId)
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
    fun unknownStoredCategoryIdIsKeptForTheUnknownCategoryFallback() {
        assertEquals(CategoryId("groceries"), entity(categoryId = "groceries").toTask().categoryId)
    }

    @Test
    fun nowForStorageTruncatesToMilliseconds() {
        val clock = TestClock(Instant.fromEpochSeconds(1_796_634_000L, 123_456_789))
        val now = clock.nowForStorage()
        assertEquals(Instant.fromEpochSeconds(1_796_634_000L, 123_000_000), now)
        assertEquals(now, Instant.fromEpochMilliseconds(now.toStorage()))
    }
    // Schedules (schema v7): weekdays are ascending ISO day numbers; a malformed value fails loudly, as an unknown rule does.

    @Test
    fun weekdaysAreStoredAsAscendingIsoNumbersAndReadBack() {
        val days = setOf(DayOfWeek.FRIDAY, DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)
        assertEquals("1,3,5", days.toWeekdaysStorage())
        assertEquals(null, emptySet<DayOfWeek>().toWeekdaysStorage())
        assertEquals(days, weekdaysFromStorage("1,3,5", "test"))
        assertEquals(emptySet(), weekdaysFromStorage(null, "test"))
    }

    @Test
    fun aSeriesRowReadsItsWeekdaysIntoTheOccurrence() {
        val row = entity().copy(seriesId = "s1", occurrenceDate = "2026-12-09")
        val task = row.toTask(repeatRule = "weekdays", seriesWeekdays = "1,3,5")
        assertEquals(RepeatSchedule(RepeatRule.WEEKDAYS, setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)), task.occurrence?.schedule)
        assertEquals(RepeatSchedule(RepeatRule.DAILY), row.toTask(repeatRule = "daily").occurrence?.schedule)
    }

    @Test
    fun malformedWeekdaysFailLoudly() {
        listOf("", "0", "8", "1,,3", "3,1", "1,1", "mon", " 1").forEach { value ->
            assertFailsWith<IllegalStateException>(value) { weekdaysFromStorage(value, "Series s1") }
        }
        val row = entity().copy(seriesId = "s1", occurrenceDate = "2026-12-09")
        assertFailsWith<IllegalStateException> { row.toTask(repeatRule = "weekdays", seriesWeekdays = "5,1") }
    }
}
