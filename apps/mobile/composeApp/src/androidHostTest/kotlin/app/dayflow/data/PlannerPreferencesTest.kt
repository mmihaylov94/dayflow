package app.dayflow.data

import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.task.CategoryId
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.RepeatRule
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [RoomPlannerPreferences] on a real file (V2 section 3): Show completed and the collapsed categories. */
@RunWith(RobolectricTestRunner::class)
class PlannerPreferencesTest {

    private val harness = RepositoryHarness()
    private val database get() = harness.database
    private var preferences = RoomPlannerPreferences(harness.database)
    private val categories get() = CategoryRepository(database, harness.clock)
    private val fitness = CategoryId("fitness")
    private val events = CategoryId("events")

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    private fun reopen() {
        harness.reopen()
        preferences = RoomPlannerPreferences(harness.database)
    }

    private suspend fun showCompleted() = preferences.observeShowCompleted().first()

    private suspend fun collapsed() = preferences.observeCollapsedCategories().first()

    @Test
    fun showCompletedDefaultsToTrueAndAFreshFileHoldsNoPreferenceRow() = runTest {
        assertEquals(true, showCompleted())
        assertEquals(emptySet(), collapsed())
        assertEquals(0, database.count("app_preferences"))
        assertEquals(0, database.count("collapsed_categories"))
    }

    @Test
    fun showCompletedOffPersistsAcrossReopening() = runTest {
        preferences.setShowCompleted(false)
        assertEquals(false, showCompleted())

        reopen()

        assertEquals(false, showCompleted())
        assertEquals(listOf(listOf<String?>("show_completed", "false")), database.rawRows("SELECT key, value FROM app_preferences"))
    }

    @Test
    fun showCompletedBackOnPersistsAndKeepsASingleRow() = runTest {
        preferences.setShowCompleted(false)
        preferences.setShowCompleted(true)
        preferences.setShowCompleted(true)

        reopen()

        assertEquals(true, showCompleted())
        assertEquals(1, database.count("app_preferences"))
    }

    @Test
    fun theObservedShowCompletedFollowsEachChange() = runTest {
        preferences.setShowCompleted(false)
        awaitMatching(preferences.observeShowCompleted()) { !it }

        preferences.setShowCompleted(true)

        assertEquals(true, awaitMatching(preferences.observeShowCompleted()) { it })
    }

    @Test
    fun aCollapsedCategoryPersistsAcrossReopeningAndOthersStayExpanded() = runTest {
        preferences.setCategoryCollapsed(fitness, true)
        preferences.setCategoryCollapsed(events, true)

        reopen()

        assertEquals(setOf(fitness, events), collapsed())
    }

    @Test
    fun collapsingIsIndependentOfTheWeekThePlannerShows() = runTest {
        preferences.setCategoryCollapsed(fitness, true)

        // Moving through weeks reads and generates tasks, but the collapse is stored per category only.
        harness.create(harness.draft(title = "Run", categoryId = "fitness", due = "2026-12-08", repeat = RepeatRule.WEEKLY))
        harness.prepare("2026-12-07", "2027-01-31")
        harness.weekTasks(weekOf("2026-12-14"))
        harness.weekTasks(weekOf("2027-01-04"))

        assertEquals(setOf(fitness), collapsed())
        assertEquals(listOf("category_id"), database.rawRows("SELECT name FROM pragma_table_info('collapsed_categories')").map { it.single() })
    }

    @Test
    fun expandingRemovesTheCollapseAndCollapsingTwiceWritesOneRow() = runTest {
        preferences.setCategoryCollapsed(fitness, true)
        preferences.setCategoryCollapsed(fitness, true)
        assertEquals(1, database.count("collapsed_categories"))

        preferences.setCategoryCollapsed(fitness, false)
        preferences.setCategoryCollapsed(fitness, false)

        assertEquals(emptySet(), collapsed())
        assertEquals(0, database.count("collapsed_categories"))
    }

    @Test
    fun anUnknownCategoryIdIsIgnoredAndWritesNothing() = runTest {
        preferences.setCategoryCollapsed(CategoryId("no-such-category"), true)

        assertEquals(emptySet(), collapsed())
        assertEquals(0, database.count("collapsed_categories"))
    }

    @Test
    fun aStoredRowOfAnUnknownCategoryDoesNotBreakReadingAndStaysIgnorableByTheCaller() = runTest {
        // A stray row (for example from an older build) is returned as an id; callers intersect with the catalog.
        database.rawExecute("INSERT INTO collapsed_categories (category_id) VALUES ('stray')")
        preferences.setCategoryCollapsed(fitness, true)

        val stored = collapsed()
        val catalog = categories.observeCategories().first().map { it.id }.toSet()

        assertEquals(setOf(fitness), stored intersect catalog)
    }

    @Test
    fun renamingAndReorderingKeepTheCollapse() = runTest {
        preferences.setCategoryCollapsed(fitness, true)

        categories.renameCategory(fitness, "Gym")
        categories.moveCategory(fitness, 0)
        reopen()

        assertEquals(setOf(fitness), collapsed())
    }

    @Test
    fun deletingACategoryRemovesItsCollapseAndKeepsTheOthers() = runTest {
        preferences.setCategoryCollapsed(fitness, true)
        preferences.setCategoryCollapsed(events, true)

        assertIs<DeleteCategoryResult.CategoryDeleted>(categories.deleteCategoryAsShown(fitness, null))
        reopen()

        assertEquals(setOf(events), collapsed())
    }

    @Test
    fun aRecreatedCategoryWithTheSameNameStartsExpanded() = runTest {
        preferences.setCategoryCollapsed(fitness, true)
        categories.deleteCategoryAsShown(fitness, null)

        categories.createCategory(CategoryId.random(), "Fitness")

        assertEquals(emptySet(), collapsed())
    }

    @Test
    fun aNewCategoryStartsExpanded() = runTest {
        categories.createCategory(CategoryId("fresh-id"), "Garden")

        assertEquals(emptySet(), collapsed())
    }

    @Test
    fun togglingPreferencesWritesNoTaskSeriesListOrChecklistRow() = runTest {
        harness.create(harness.draft(title = "Run", categoryId = "fitness", due = "2026-12-08", repeat = RepeatRule.DAILY))
        harness.create(harness.draft(title = "Kit", categoryId = "fitness").withChecklist("Shoes", "Towel"))
        val lists = ListRepository(database, harness.clock)
        val list = assertIs<app.dayflow.lists.ListCreated>(lists.createList("Ideas", app.dayflow.lists.ListKind.LIST)).list
        lists.addItem(list.id, "Yoga")
        val tables = listOf("tasks", "task_series", "lists", "list_items", "task_checklist_items", "series_checklist_items", "categories")
        suspend fun snapshot() = tables.associateWith { database.rawRows("SELECT * FROM $it ORDER BY rowid") }
        val before = snapshot()
        harness.clock.advanceBy(kotlin.time.Duration.parse("2h"))

        preferences.setShowCompleted(false)
        preferences.setShowCompleted(true)
        preferences.setCategoryCollapsed(fitness, true)
        preferences.setCategoryCollapsed(fitness, false)
        preferences.setCategoryCollapsed(events, true)

        assertEquals(before, snapshot())
    }
}
