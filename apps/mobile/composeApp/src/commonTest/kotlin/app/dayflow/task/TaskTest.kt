package app.dayflow.task

import app.dayflow.testing.TestCategories
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.datetime.LocalDate

class TaskTest {

    private val created = Instant.parse("2026-12-07T09:00:00Z")

    private fun task(category: Category = TestCategories.EVENTS, completedAt: Instant? = null) = Task(
        id = TaskId("00000000-0000-4000-8000-000000000001"),
        title = "Concert",
        categoryId = category.id,
        notes = null,
        weekStart = WeekStart.containing(LocalDate.parse("2026-12-07")),
        createdAt = created,
        updatedAt = created,
        completedAt = completedAt,
    )

    @Test
    fun isCompletedIsDerivedFromCompletedAt() {
        assertFalse(task(completedAt = null).isCompleted)
        assertTrue(task(completedAt = Instant.parse("2026-12-08T10:00:00Z")).isCompleted)
    }

    @Test
    fun categoryIdExposesCatalogId() {
        assertEquals("personal_development", task(category = TestCategories.PERSONAL_DEVELOPMENT).categoryId.value)
        TestCategories.all.forEach { category -> assertEquals(category.id, task(category = category).categoryId) }
    }

    @Test
    fun randomTaskIdIsCanonicalLowercaseUuid() {
        val value = TaskId.random().value
        assertEquals(36, value.length)
        assertEquals(value.lowercase(), value)
        assertEquals(value, Uuid.parse(value).toString())
        assertEquals(value, TaskId(value).toString())
    }

    @Test
    fun randomTaskIdsDiffer() {
        val ids = List(100) { TaskId.random() }
        assertEquals(ids.size, ids.toSet().size)
        assertNotEquals(TaskId.random(), TaskId.random())
    }
}
