package app.dayflow.data

import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.task.CategoryId
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The six default categories (V2 section 3): inserted once by the database-created callback, never at an ordinary start,
 * so a default the user deleted stays deleted across every reopen.
 */
@RunWith(RobolectricTestRunner::class)
class CategorySeedTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-13T09:00:00Z"))

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private suspend fun DayflowDatabase.categoryRows() =
        rawRows("SELECT id, name, name_key, icon, ${positionSql("categories")}, color FROM categories ORDER BY position, id")

    private val defaultRows = listOf(
        listOf("work_tasks", "Work Tasks", "work tasks", "work", "0", "plum"),
        listOf("personal_development", "Personal Development", "personal development", "eco", "1", "plum"),
        listOf("fitness", "Fitness", "fitness", "fitness_center", "2", "plum"),
        listOf("events", "Events", "events", "event", "3", "plum"),
        listOf("shopping", "Shopping", "shopping", "shopping_cart", "4", "plum"),
        listOf("random", "Random", "random", "auto_awesome", "5", "plum"),
    )

    @Test
    fun aFreshDatabaseHasTheSixDefaultsInV1OrderWithTheirIconsKeysAndPlum() = runTest {
        val database = databases.open(databases.newName())

        assertEquals(defaultRows, database.categoryRows())
    }

    @Test
    fun theSeededCatalogMatchesTheTestCatalogAndHasNoCollapsedOrPreferenceRows() = runTest {
        val database = databases.open(databases.newName())

        val catalog = CategoryRepository(database, clock).observeCategories().first()

        assertEquals(TestCategories.all, catalog)
        assertEquals(0, database.count("collapsed_categories"))
        assertEquals(0, database.count("app_preferences"))
    }

    @Test
    fun seededRowsCarryAPositiveCreationTimeAndAnEqualUpdateTime() = runTest {
        val database = databases.open(databases.newName())

        val times = database.rawRows("SELECT created_at, updated_at FROM categories")

        assertEquals(6, times.size)
        times.forEach { (created, updated) ->
            assertEquals(created, updated)
            assertTrue(created!!.toLong() > 1_600_000_000_000L, "created_at is epoch milliseconds: $created")
        }
    }

    @Test
    fun reopeningTheFileDoesNotSeedAgainAndKeepsTheRowsExactlyAsStored() = runTest {
        val name = databases.newName()
        val first = databases.open(name)
        val before = first.rawRows("SELECT * FROM categories ORDER BY id")
        databases.close(first)

        val second = databases.open(name)

        assertEquals(before, second.rawRows("SELECT * FROM categories ORDER BY id"))
        assertEquals(6, second.count("categories"))
    }

    @Test
    fun aDefaultDeletedAndTheFileReopenedStaysDeleted() = runTest {
        val name = databases.newName()
        val first = databases.open(name)
        assertIs<DeleteCategoryResult.CategoryDeleted>(CategoryRepository(first, clock).deleteCategoryAsShown(CategoryId("shopping"), null))
        databases.close(first)

        val second = databases.open(name)
        // A repository start, a read and a second reopen must not bring it back either.
        CategoryRepository(second, clock).observeCategories().first()
        databases.close(second)
        val third = databases.open(name)

        assertEquals(
            listOf("work_tasks", "personal_development", "fitness", "events", "random"),
            third.categoryRows().map { it[0] },
        )
        assertEquals(listOf("0", "1", "2", "3", "4"), third.categoryRows().map { it[4] }, "positions stay renumbered")
    }

    @Test
    fun aDeletedDefaultNeverComesBackWhenTasksAreWrittenAfterTheRestart() = runTest {
        val name = databases.newName()
        val first = databases.open(name)
        CategoryRepository(first, clock).deleteCategoryAsShown(CategoryId("events"), null)
        databases.close(first)

        val second = databases.open(name)
        TaskRepository(second, clock).prepareOccurrences(date("2026-12-13"), date("2026-12-20"))
        RoomPlannerPreferences(second).setShowCompleted(false)

        assertEquals(5, second.count("categories"))
        assertEquals(0, second.rawRows("SELECT 1 FROM categories WHERE id = 'events'").size)
    }
}
