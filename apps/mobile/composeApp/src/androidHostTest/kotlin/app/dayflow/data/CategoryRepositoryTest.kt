package app.dayflow.data

import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryWriteResult
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Create, rename and move on the real [CategoryRepository] (V2 section 3); delete is in [CategoryDeleteReassignTest]. */
@RunWith(RobolectricTestRunner::class)
class CategoryRepositoryTest {

    private val databases = TestDatabases()
    private val clock = TestClock(Instant.parse("2026-12-13T09:00:00Z"))
    private val name = databases.newName()
    private var database = databases.open(name)
    private var categories = CategoryRepository(database, clock)

    @AfterTest
    fun tearDown() {
        databases.closeAndDeleteAll()
    }

    private fun reopen() {
        databases.close(database)
        database = databases.open(name)
        categories = CategoryRepository(database, clock)
    }

    private suspend fun catalog(): List<Category> = categories.observeCategories().first()

    private suspend fun names() = catalog().map { it.name }

    private suspend fun rows() = database.rawRows("SELECT * FROM categories ORDER BY position, id")

    private suspend fun create(name: String, id: CategoryId = CategoryId.random()): CategoryWriteResult = categories.createCategory(id, name)

    @Test
    fun aCreatedCategoryIsTrimmedGetsTheDefaultIconAndLandsLast() = runTest {
        val id = CategoryId.random()

        val saved = assertIs<CategoryWriteResult.Saved>(create("  Garden  ", id))

        assertEquals(Category(id, "Garden", CategoryIcon.DEFAULT, 6), saved.category)
        assertEquals(TestCategories.all + saved.category, catalog())
        assertEquals(saved.category, categories.getCategory(id))
        assertEquals(
            listOf(id.value, "Garden", "garden", "label", "6"),
            database.rawRows("SELECT id, name, name_key, icon, position FROM categories WHERE id = '${id.value}'").single(),
        )
    }

    @Test
    fun aCreatedCategoryAndItsPositionSurviveReopening() = runTest {
        val id = CategoryId.random()
        create("Garden", id)
        create("Pets")

        reopen()

        assertEquals(TestCategories.all.map { it.name } + listOf("Garden", "Pets"), names())
        assertEquals(CategoryId("random") to CategoryId("work_tasks"), catalog()[5].id to catalog()[0].id)
        assertEquals(id, catalog()[6].id)
    }

    @Test
    fun aBlankNameIsRefusedAndNothingIsWritten() = runTest {
        val before = rows()

        assertEquals(CategoryWriteResult.NameBlank, create(""))
        assertEquals(CategoryWriteResult.NameBlank, create("  \t  "))
        assertEquals(CategoryWriteResult.NameBlank, categories.renameCategory(CategoryId("fitness"), " "))

        assertEquals(before, rows())
    }

    @Test
    fun aNameOfFortyCodePointsIsSavedAndFortyOneIsRefused() = runTest {
        assertIs<CategoryWriteResult.Saved>(create("x".repeat(40)))
        val before = rows()

        assertEquals(CategoryWriteResult.NameTooLong(codePoints = 41, max = 40), create("y".repeat(41)))
        assertEquals(CategoryWriteResult.NameTooLong(codePoints = 41, max = 40), categories.renameCategory(CategoryId("fitness"), "y".repeat(41)))

        assertEquals(before, rows())
    }

    @Test
    fun surrogatePairsCountAsOneCodePointEach() = runTest {
        val emoji = "😀"

        assertIs<CategoryWriteResult.Saved>(create(emoji.repeat(40)))
        assertEquals(CategoryWriteResult.NameTooLong(41, 40), create(emoji.repeat(41)))
    }

    @Test
    fun aDuplicateEnglishNameIsRefusedWhateverItsCaseOrSurroundingSpaces() = runTest {
        val before = rows()

        assertEquals(CategoryWriteResult.NameDuplicate("Fitness"), create("fitness"))
        assertEquals(CategoryWriteResult.NameDuplicate("Fitness"), create("  FITNESS "))
        assertEquals(CategoryWriteResult.NameDuplicate("Work Tasks"), categories.renameCategory(CategoryId("random"), "work TASKS"))

        assertEquals(before, rows())
    }

    @Test
    fun aDuplicateBulgarianNameIsRefusedWhateverItsCase() = runTest {
        assertIs<CategoryWriteResult.Saved>(create("Работа"))
        val before = rows()

        assertEquals(CategoryWriteResult.NameDuplicate("Работа"), create("РАБОТА"))
        assertEquals(CategoryWriteResult.NameDuplicate("Работа"), create(" работа "))
        assertEquals(CategoryWriteResult.NameDuplicate("Работа"), categories.renameCategory(CategoryId("random"), "РаБоТа"))

        assertEquals(before, rows())
    }

    @Test
    fun theDuplicateNameIsReportedAsTheExistingCategoryStoresIt() = runTest {
        create("Работа")

        val result = assertIs<CategoryWriteResult.NameDuplicate>(create("работа"))

        assertEquals("Работа", result.existingName)
    }

    @Test
    fun aCaseOnlyRenameOfTheSameCategoryIsAllowedAndKeepsItsPosition() = runTest {
        clock.advanceBy(5.minutes)

        val saved = assertIs<CategoryWriteResult.Saved>(categories.renameCategory(CategoryId("fitness"), "FITNESS"))

        assertEquals(Category(CategoryId("fitness"), "FITNESS", CategoryIcon.FITNESS, 2), saved.category)
        assertEquals(
            listOf("FITNESS", "fitness", "2"),
            database.rawRows("SELECT name, name_key, position FROM categories WHERE id = 'fitness'").single(),
        )
    }

    @Test
    fun renameKeepsTheIdIconPositionAndCreationTimeAndMovesTheUpdateTime() = runTest {
        val before = database.rawRows("SELECT id, icon, position, created_at, updated_at FROM categories WHERE id = 'events'").single()
        clock.advanceBy(5.minutes)

        assertIs<CategoryWriteResult.Saved>(categories.renameCategory(CategoryId("events"), "  Parties "))

        val after = database.rawRows("SELECT id, icon, position, created_at, updated_at, name FROM categories WHERE id = 'events'").single()
        assertEquals(before.take(4), after.take(4))
        assertEquals((clock.now.toEpochMilliseconds()).toString(), after[4])
        assertEquals("Parties", after[5])
        assertEquals("Parties", categories.getCategory(CategoryId("events"))?.name)
    }

    @Test
    fun aRetriedRenameToTheSameNameIsUnchangedAndWritesNothing() = runTest {
        assertIs<CategoryWriteResult.Saved>(categories.renameCategory(CategoryId("events"), "Parties"))
        val before = rows()
        clock.advanceBy(5.minutes)

        val result = assertIs<CategoryWriteResult.Unchanged>(categories.renameCategory(CategoryId("events"), " Parties "))

        assertEquals("Parties", result.category.name)
        assertEquals(before, rows(), "not even updated_at moved")
    }

    @Test
    fun aRetriedCreateWithTheSameIdIsUnchangedNotADuplicate() = runTest {
        val id = CategoryId.random()
        val saved = assertIs<CategoryWriteResult.Saved>(create("Garden", id))
        val before = rows()

        val retry = assertIs<CategoryWriteResult.Unchanged>(create("Garden", id))

        assertEquals(saved.category, retry.category)
        assertEquals(before, rows())
        assertEquals(7, catalog().size)
    }

    @Test
    fun renamingAnUnknownCategoryIsNotFound() = runTest {
        assertEquals(CategoryWriteResult.NotFound, categories.renameCategory(CategoryId("missing"), "Anything"))
    }

    @Test
    fun movingToAnotherIndexRenumbersEveryPositionFromZero() = runTest {
        val moved = assertIs<CategoryWriteResult.Saved>(categories.moveCategory(CategoryId("random"), 0))

        assertEquals(0, moved.category.position)
        assertEquals(
            listOf("random", "work_tasks", "personal_development", "fitness", "events", "shopping"),
            catalog().map { it.id.value },
        )
        assertEquals((0..5).toList(), catalog().map { it.position })
    }

    @Test
    fun movingTowardTheEndShiftsTheOthersUp() = runTest {
        categories.moveCategory(CategoryId("work_tasks"), 5)

        assertEquals(
            listOf("personal_development", "fitness", "events", "shopping", "random", "work_tasks"),
            catalog().map { it.id.value },
        )
        assertEquals((0..5).toList(), rows().map { it[4].orEmpty().toInt() })
    }

    @Test
    fun movingToItsOwnIndexIsUnchangedAndWritesNothing() = runTest {
        val before = rows()
        clock.advanceBy(5.minutes)

        assertIs<CategoryWriteResult.Unchanged>(categories.moveCategory(CategoryId("fitness"), 2))

        assertEquals(before, rows())
    }

    @Test
    fun movingAnUnknownCategoryIsNotFoundAndAnOutOfRangeIndexIsRejected() = runTest {
        val before = rows()

        assertEquals(CategoryWriteResult.NotFound, categories.moveCategory(CategoryId("missing"), 1))
        assertFailsWith<IllegalArgumentException> { categories.moveCategory(CategoryId("fitness"), 6) }
        assertFailsWith<IllegalArgumentException> { categories.moveCategory(CategoryId("fitness"), -1) }

        assertEquals(before, rows())
    }

    @Test
    fun theOrderAndNamesPersistAcrossReopening() = runTest {
        categories.moveCategory(CategoryId("random"), 1)
        categories.renameCategory(CategoryId("fitness"), "Gym")
        val created = CategoryId.random()
        create("Garden", created)
        categories.moveCategory(created, 0)
        val expected = catalog()

        reopen()

        assertEquals(expected, catalog())
        assertEquals(
            listOf(created.value, "work_tasks", "random", "personal_development", "fitness", "events", "shopping"),
            catalog().map { it.id.value },
        )
        assertEquals((0..6).toList(), catalog().map { it.position })
    }

    @Test
    fun theUniqueNameKeyIndexIsTheBackstopForADuplicateThatBypassesTheCheck() = runTest {
        // The repository maps a violation of the unique index (e.g. a concurrent writer) to NameDuplicate; here the raw
        // insert proves the index exists and rejects a second row with the same key.
        val failure = runCatching {
            database.rawExecute(
                "INSERT INTO categories (id, name, name_key, icon, position, created_at, updated_at) " +
                    "VALUES ('x', 'fitness', 'fitness', 'label', 9, 1, 1)",
            )
        }

        assertEquals(true, failure.isFailure)
        assertEquals(6, database.count("categories"))
    }

    @Test
    fun theObservedCatalogEmitsTheNewOrderAfterAMoveAndRename() = runTest {
        val first = catalog()
        categories.renameCategory(CategoryId("shopping"), "Groceries")
        categories.moveCategory(CategoryId("shopping"), 0)

        val after = awaitMatching(categories.observeCategories()) { it.first().name == "Groceries" }

        assertEquals(first.size, after.size)
        assertNull(after.firstOrNull { it.name == "Shopping" })
    }
}
