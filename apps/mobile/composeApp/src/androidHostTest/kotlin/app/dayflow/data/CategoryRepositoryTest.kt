package app.dayflow.data

import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryPaint
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.SortKeys
import app.dayflow.task.paint
import app.dayflow.testing.TestCategories
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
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

    private suspend fun rows() = database.rawRows("SELECT * FROM categories ORDER BY sort_key, id")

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
            database.rawRows("SELECT id, name, name_key, icon, ${positionSql("categories")} FROM categories WHERE id = '${id.value}'").single(),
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
            database.rawRows("SELECT name, name_key, ${positionSql("categories")} FROM categories WHERE id = 'fitness'").single(),
        )
    }

    @Test
    fun renameKeepsTheIdIconPositionAndCreationTimeAndMovesTheUpdateTime() = runTest {
        val before = database.rawRows("SELECT id, icon, sort_key, created_at, updated_at FROM categories WHERE id = 'events'").single()
        clock.advanceBy(5.minutes)

        assertIs<CategoryWriteResult.Saved>(categories.renameCategory(CategoryId("events"), "  Parties "))

        val after = database.rawRows("SELECT id, icon, sort_key, created_at, updated_at, name FROM categories WHERE id = 'events'").single()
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
        assertEquals((0..5).toList(), catalog().map { it.position })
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
                "INSERT INTO categories (id, name, name_key, icon, sort_key, created_at, updated_at) " +
                    "VALUES ('x', 'fitness', 'fitness', 'label', 'z', 1, 1)",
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

    // Post-v2 smoke fixes: icon and color (AC3.1, AC3.2, AC3.3, AC3.10).

    private suspend fun stored(id: CategoryId) =
        database.rawRows("SELECT name, name_key, icon, color, ${positionSql("categories")}, updated_at FROM categories WHERE id = '${id.value}'").single()

    @Test
    fun aCreatedCategoryStoresTheChosenIconAndColorAndDefaultsToLabelAndPlum() = runTest {
        val chosen = CategoryId.random()
        val saved = assertIs<CategoryWriteResult.Saved>(categories.createCategory(chosen, "Garden", CategoryIcon.ECO, CategoryColor.GREEN.paint))
        assertEquals(Category(chosen, "Garden", CategoryIcon.ECO, 6, "green"), saved.category)
        assertEquals(listOf("Garden", "garden", "eco", "green", "6"), stored(chosen).take(5))

        val plain = CategoryId.random()
        create("Pets", plain)
        assertEquals(listOf("label", "plum"), stored(plain).subList(2, 4))
    }

    @Test
    fun anIconOnlyAndAColorOnlyEditSaveAtomicallyOnASeededCategory() = runTest {
        val fitness = TestCategories.FITNESS.id
        clock.advanceBy(5.minutes)
        val icon = assertIs<CategoryWriteResult.Saved>(categories.updateCategory(fitness, "Fitness", CategoryIcon.SPARKLE, CategoryColor.PLUM.paint))
        assertEquals(TestCategories.FITNESS.copy(icon = CategoryIcon.SPARKLE, iconKey = CategoryIcon.SPARKLE.key), icon.category)
        val color = assertIs<CategoryWriteResult.Saved>(categories.updateCategory(fitness, "Fitness", CategoryIcon.SPARKLE, CategoryColor.AMBER.paint))
        assertEquals(TestCategories.FITNESS.copy(icon = CategoryIcon.SPARKLE, iconKey = CategoryIcon.SPARKLE.key, colorKey = "amber"), color.category)
        val all = assertIs<CategoryWriteResult.Saved>(categories.updateCategory(fitness, " Gym ", CategoryIcon.WORK, CategoryColor.VIOLET.paint))
        assertEquals(Category(fitness, "Gym", CategoryIcon.WORK, 2, "violet"), all.category)
        assertEquals(listOf("Gym", "gym", "work", "violet", "2"), stored(fitness).take(5), "id and position stay")

        reopen()
        assertEquals(Category(fitness, "Gym", CategoryIcon.WORK, 2, "violet"), categories.getCategory(fitness))
    }

    @Test
    fun anUnchangedEditWritesNothingAndAnInvalidOneIsRefusedWithoutWriting() = runTest {
        val events = TestCategories.EVENTS.id
        val before = rows()
        clock.advanceBy(5.minutes)

        assertIs<CategoryWriteResult.Unchanged>(categories.updateCategory(events, "Events", CategoryIcon.EVENT, CategoryColor.PLUM.paint))
        assertIs<CategoryWriteResult.Unchanged>(categories.updateCategory(events, " Events ", CategoryIcon.EVENT, null))
        assertEquals(CategoryWriteResult.NameBlank, categories.updateCategory(events, " ", CategoryIcon.LABEL, CategoryColor.BLUE.paint))
        assertEquals(
            CategoryWriteResult.NameDuplicate("Work Tasks"),
            categories.updateCategory(events, "WORK tasks", CategoryIcon.LABEL, CategoryColor.BLUE.paint),
        )
        assertEquals(CategoryWriteResult.NotFound, categories.updateCategory(CategoryId("missing"), "X", CategoryIcon.LABEL, CategoryColor.BLUE.paint))
        assertEquals(before, rows(), "nothing was written, not even updated_at")
    }

    /**
     * V2.1 (D-188, D-189): a create and an edit with keys added in V2.1 store them as is, and they survive reopening and
     * a backup round trip (Room, export, encode, decode, validate, restore into a clean database).
     */
    @Test
    fun keysAddedInV21AreStoredAndSurviveReopeningAndABackupRoundTrip() = runTest {
        val cooking = CategoryId("v21-cooking")
        val events = TestCategories.EVENTS.id
        assertIs<CategoryWriteResult.Saved>(categories.createCategory(cooking, "Cooking", CategoryIcon.SOUP_KITCHEN, CategoryColor.MOCHA.paint))
        assertIs<CategoryWriteResult.Saved>(categories.updateCategory(events, "Events", CategoryIcon.CELEBRATION, CategoryColor.TERRACOTTA.paint))
        assertEquals(listOf("Cooking", "cooking", "soup_kitchen", "mocha"), stored(cooking).take(4))
        assertEquals(listOf("Events", "events", "celebration", "terracotta"), stored(events).take(4))

        reopen()
        val reopened = catalog().associateBy { it.id }
        assertEquals(CategoryIcon.SOUP_KITCHEN to CategoryColor.MOCHA.paint, reopened.getValue(cooking).let { it.knownIcon to it.paint })
        assertEquals(CategoryIcon.CELEBRATION to CategoryColor.TERRACOTTA.paint, reopened.getValue(events).let { it.knownIcon to it.paint })

        val snapshot = RoomBackupStore(database).readSnapshot()
        val bytes = app.dayflow.backup.BackupCodec.encode(snapshot, app.dayflow.backup.v4FixtureMetadata, app.dayflow.backup.Sha256BackupDigest)
        val decoded = assertIs<app.dayflow.backup.BackupDecodeResult.Decoded>(
            app.dayflow.backup.BackupCodec.decode(bytes, app.dayflow.backup.Sha256BackupDigest),
        )
        assertIs<app.dayflow.backup.BackupValidation.Valid>(app.dayflow.backup.validateBackup(decoded.snapshot))
        val restoredDatabase = databases.open(databases.newName()).also { it.disableCapture() }
        RoomBackupStore(restoredDatabase).replaceAll(decoded.snapshot, 1L)
        val restored = CategoryRepository(restoredDatabase, clock).observeCategories().first().associateBy { it.id }
        assertEquals(Triple("Cooking", "soup_kitchen", "mocha"), restored.getValue(cooking).let { Triple(it.name, it.iconKey, it.colorKey) })
        assertEquals(Triple("Events", "celebration", "terracotta"), restored.getValue(events).let { Triple(it.name, it.iconKey, it.colorKey) })
    }

    /** D-220: a custom color is stored as its code, a preset by its name, and both survive a restart. */
    @Test
    fun aCustomColorIsStoredAsItsCode() = runTest {
        val garden = CategoryId.random()
        val events = TestCategories.EVENTS.id
        val saved = assertIs<CategoryWriteResult.Saved>(categories.createCategory(garden, "Garden", CategoryIcon.ECO, CategoryPaint.Custom(0xFFD400)))
        assertEquals(Category(garden, "Garden", CategoryIcon.ECO, 6, "#FFD400"), saved.category)
        assertIs<CategoryWriteResult.Saved>(categories.updateCategory(events, "Events", null, CategoryPaint.Custom(0x00000A)))
        assertIs<CategoryWriteResult.Unchanged>(categories.updateCategory(events, "Events", null, CategoryPaint.Custom(0x00000A)))
        categories.updateCategory(events, "Parties", null, null)

        reopen()
        assertEquals("#FFD400" to "#00000A", stored(garden)[3] to stored(events)[3])
        assertEquals(CategoryPaint.Custom(0x00000A), assertNotNull(categories.getCategory(events)).paint)
        categories.updateCategory(events, "Parties", null, CategoryColor.RED.paint)
        assertEquals("red", stored(events)[3])
    }

    /** AC3.10: an unknown stored key stays on a name-only, icon-only or rename write, and a picked color replaces it. */
    @Test
    fun anUnknownStoredColorKeyIsKeptUntilAColorIsPicked() = runTest {
        val shopping = TestCategories.SHOPPING.id
        database.writeFixture {
            backupDao().deleteCategories()
            backupDao().insertCategories(
                TestCategories.all.map {
                    CategoryEntity(it.id.value, it.name, app.dayflow.task.categoryNameKey(it.name), it.icon.key, SortKeys.initial(6)[it.position], 1, 1,
                        color = if (it.id == shopping) "magenta" else "plum")
                },
            )
        }
        val loaded = assertNotNull(categories.getCategory(shopping))
        assertEquals("magenta" to CategoryColor.PLUM.paint, loaded.colorKey to loaded.paint)

        categories.updateCategory(shopping, "Groceries", CategoryIcon.LABEL, null)
        assertEquals(listOf("Groceries", "groceries", "label", "magenta"), stored(shopping).take(4))
        categories.renameCategory(shopping, "Market")
        assertEquals(listOf("Market", "market", "label", "magenta"), stored(shopping).take(4))
        assertIs<CategoryWriteResult.Unchanged>(categories.updateCategory(shopping, "Market", CategoryIcon.LABEL, null))

        categories.updateCategory(shopping, "Market", CategoryIcon.LABEL, CategoryColor.TEAL.paint)
        assertEquals("teal", stored(shopping)[3])
    }

    /**
     * Repair R1 M1: an unknown stored icon key is kept like an unknown color key. It renders as Label, an untouched save
     * is Unchanged and writes nothing, a name-only or color-only edit (no icon) keeps it, and a picked icon replaces it.
     */
    @Test
    fun anUnknownStoredIconKeyIsKeptUntilAnIconIsPicked() = runTest {
        val shopping = TestCategories.SHOPPING.id
        database.writeFixture {
            backupDao().deleteCategories()
            backupDao().insertCategories(
                TestCategories.all.map {
                    CategoryEntity(it.id.value, it.name, app.dayflow.task.categoryNameKey(it.name),
                        if (it.id == shopping) "sparkles" else it.icon.key, SortKeys.initial(6)[it.position], 1, 1, color = "plum")
                },
            )
        }
        val loaded = assertNotNull(categories.getCategory(shopping))
        assertEquals(Triple("sparkles", CategoryIcon.LABEL, null), Triple(loaded.iconKey, loaded.icon, loaded.knownIcon))
        val before = rows()
        clock.advanceBy(5.minutes)

        assertIs<CategoryWriteResult.Unchanged>(categories.updateCategory(shopping, "Shopping", null, null))
        assertEquals(before, rows(), "an untouched save writes nothing, not even updated_at")

        categories.updateCategory(shopping, "Groceries", null, null)
        assertEquals(listOf("Groceries", "groceries", "sparkles", "plum"), stored(shopping).take(4))
        categories.updateCategory(shopping, "Groceries", null, CategoryColor.CORAL.paint)
        assertEquals(listOf("Groceries", "groceries", "sparkles", "coral"), stored(shopping).take(4))
        categories.renameCategory(shopping, "Market")
        assertEquals("sparkles", stored(shopping)[2])

        categories.updateCategory(shopping, "Market", CategoryIcon.SHOPPING, null)
        assertEquals(listOf("shopping_cart", "coral"), stored(shopping).subList(2, 4))
        assertEquals(CategoryIcon.SHOPPING, assertNotNull(categories.getCategory(shopping)).knownIcon)
    }
}
