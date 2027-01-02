package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.CategoryColorKey
import app.dayflow.planner.CategoryIconKey
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.task.paint
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.deleteCategoryAsShown
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * F001 (F2 and F1) on a device: the Weekly overview's rows (Planned today and Past planned day) show their category name
 * and icon from the live catalog, update on a rename or a reassignment without a restart, read "Unknown category" for an
 * id outside the catalog, and ordinary weekly rows have no such line. The Delete dialog shows its notice when the impact
 * changes while it is open.
 */
@RunWith(AndroidJUnit4::class)
class OverviewCategoryAcceptanceTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val fake = FakeTaskOperations()
    private val categories = FakeCategoryOperations(tasks = fake)
    private val current: WeekStart = currentWeek()
    private val today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())
    private val a = TestCategories.WORK_TASKS
    private val b = TestCategories.FITNESS

    // Planned today in A and in B, a past planned day in B; none of them is in the current week's list.
    private fun plannedTodayA() = testTask("todayA", title = "Today in A", category = a, weekStart = current.previous(), dueDate = today)
    private fun plannedTodayB() = testTask("todayB", title = "Today in B", category = b, weekStart = current.previous(), dueDate = today)
    private fun pastB() = testTask(
        "pastB", title = "Past in B", category = b, weekStart = current.previous(),
        dueDate = today.minus(DatePeriod(days = 3)),
    )
    private fun ordinary() = testTask("ordinary", title = "Ordinary weekly", category = a, weekStart = current)

    private fun start(vararg extra: app.dayflow.task.Task) {
        fake.seed(plannedTodayA(), plannedTodayB(), pastB(), ordinary(), *extra)
        rule.startApp(fake, categories, FakePlannerPreferences())
        rule.waitForIdle()
    }

    private fun expandPastPlanned() {
        rule.onNodeWithContentDescription(PlannerText.overdueHeaderLabel(1)).performClick()
        rule.waitForIdle()
    }

    private fun texts(node: SemanticsNode): List<String> =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }) + node.children.flatMap { texts(it) }

    /** Every text inside the task's category line, from the unmerged tree. */
    private fun categoryLine(id: String): String =
        texts(rule.onNodeWithTag(PlannerTestTags.taskRowCategory(TaskId(id)), useUnmergedTree = true).fetchSemanticsNode()).joinToString(" ")

    /** The icon key the task's category line draws (test-only semantics, F001 repair 1 Minor 3). */
    private fun iconKey(id: String): String =
        rule.onNodeWithTag(PlannerTestTags.taskRowCategoryIcon(TaskId(id)), useUnmergedTree = true)
            .fetchSemanticsNode().config[CategoryIconKey]

    /** The color key the task's category icon is tinted with (post-v2 smoke fixes AC3.4, test-only semantics). */
    private fun colorKey(id: String): String =
        rule.onNodeWithTag(PlannerTestTags.taskRowCategoryIcon(TaskId(id)), useUnmergedTree = true)
            .fetchSemanticsNode().config[CategoryColorKey]

    private fun hasCategoryLine(id: String) =
        rule.onAllNodesWithTag(PlannerTestTags.taskRowCategory(TaskId(id)), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun bothOverviewSectionsShowEachRowsCategoryName() {
        start()
        expandPastPlanned()

        assertEquals(a.name, categoryLine("todayA"))
        assertEquals(b.name, categoryLine("todayB"))
        assertEquals(b.name, categoryLine("pastB"), "the Past planned day section too")
        assertEquals(a.icon.key, iconKey("todayA"))
        assertEquals(b.icon.key, iconKey("todayB"))
        assertEquals(b.icon.key, iconKey("pastB"), "the Past planned day section's icon too")
        captureScreen("overview-category")
    }

    @Test
    fun anOrdinaryWeeklyRowHasNoCategoryLine() {
        start()
        expandPastPlanned()

        rule.onNodeWithTag(PlannerTestTags.taskRowBody(TaskId("ordinary"))).assertExists()
        assertTrue(!hasCategoryLine("ordinary"), "grouped under its category header already")
    }

    @Test
    fun renamingACategoryUpdatesTheOverviewRowsWithoutARestart() {
        start()
        expandPastPlanned()

        runBlocking { categories.renameCategory(b.id, "Gym") }
        rule.waitUntil(5_000) { hasCategoryLine("todayB") && categoryLine("todayB") == "Gym" }
        rule.waitForIdle()

        assertEquals("Gym", categoryLine("todayB"))
        assertEquals("Gym", categoryLine("pastB"))
        assertEquals(a.name, categoryLine("todayA"), "the other category is unchanged")
        assertEquals(b.icon.key, iconKey("todayB"), "a rename keeps the icon")
    }

    @Test
    fun deletingTheCategoryWithAReplacementMakesItsRowsReadTheReplacement() {
        start()
        expandPastPlanned()

        runBlocking { categories.deleteCategoryAsShown(b.id, a.id) }
        rule.waitUntil(5_000) { hasCategoryLine("pastB") && categoryLine("pastB") == a.name }
        rule.waitForIdle()

        assertEquals(a.name, categoryLine("todayB"))
        assertEquals(a.name, categoryLine("pastB"))
        assertEquals(a.name, categoryLine("todayA"))
        assertEquals(a.icon.key, iconKey("todayB"), "the replacement's icon in Planned today")
        assertEquals(a.icon.key, iconKey("pastB"), "the replacement's icon in Past planned day")
    }

    @Test
    fun anIdOutsideTheCatalogReadsUnknownCategory() {
        // Only the id reaches the row; a non-default icon here proves the default comes from the fallback.
        val ghost = Category(CategoryId("ghost"), "Ghost", CategoryIcon.FITNESS, 99)
        start(testTask("orphan", title = "Orphan today", category = ghost, weekStart = current.previous(), dueDate = today))

        assertEquals(PlannerText.UNKNOWN_CATEGORY, categoryLine("orphan"))
        assertEquals(CategoryIcon.DEFAULT.key, iconKey("orphan"), "the default icon for an unknown id")
        captureScreen("overview-unknown-category")
    }

    @Test
    fun theDeleteDialogShowsItsNoticeWhenTheImpactChangesWhileOpen() {
        fake.seed(testTask("a1", category = b, weekStart = current))
        rule.startApp(fake, categories, FakePlannerPreferences())
        rule.waitForIdle()
        rule.onNode(isSelectable() and hasText(PlannerText.PROFILE)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(PlannerText.MENU_CATEGORIES).performClick()
        rule.waitForIdle()
        val rowNode = rule.onNodeWithTag(PlannerTestTags.categoryRow(b.id))
        val action = rowNode.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == PlannerText.DELETE }
        rule.runOnUiThread { action.action() }
        rule.waitForIdle()
        rule.onNode(hasText(PlannerText.deleteCategoryTitle(b.name)) and hasAnyAncestor(isDialog())).assertExists()
        rule.onNodeWithTag(PlannerTestTags.CATEGORY_IMPACT_CHANGED).assertDoesNotExist()

        rule.onFake(fake) { seed(testTask("a2", category = b, weekStart = current)) }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag(PlannerTestTags.CATEGORY_IMPACT_CHANGED).fetchSemanticsNodes().isNotEmpty()
        }

        rule.onNodeWithTag(PlannerTestTags.CATEGORY_IMPACT_CHANGED).assertExists()
        rule.onNode(hasText(PlannerText.CATEGORY_IMPACT_CHANGED) and hasAnyAncestor(isDialog())).assertExists()
        assertTrue(categories.categories.any { it.id == b.id }, "nothing was deleted")
        captureScreen("categories-impact-changed")
    }

    @Test
    fun theCategoryIconsAreTintedWithTheirCategoryColors() {
        categories.setCategories(
            TestCategories.all.map {
                when (it.id) {
                    a.id -> it.copy(colorKey = CategoryColor.BLUE.key)
                    b.id -> it.copy(colorKey = CategoryColor.CORAL.key)
                    else -> it
                }
            },
        )
        start()
        expandPastPlanned()

        assertEquals(CategoryColor.BLUE.key, colorKey("todayA"))
        assertEquals(CategoryColor.CORAL.key, colorKey("todayB"))
        assertEquals(CategoryColor.CORAL.key, colorKey("pastB"), "the Past planned day section too")
    }

    @Test
    fun anEditedCategoryColorUpdatesTheRowsWithoutARestart() {
        start()
        expandPastPlanned()
        assertEquals(CategoryColor.PLUM.key, colorKey("todayB"), "the seeded default")

        runBlocking { categories.updateCategory(b.id, b.name, b.icon, CategoryColor.GREEN.paint) }
        rule.waitUntil(5_000) { hasCategoryLine("todayB") && colorKey("todayB") == CategoryColor.GREEN.key }

        assertEquals(CategoryColor.GREEN.key, colorKey("pastB"))
        assertEquals(CategoryColor.PLUM.key, colorKey("todayA"), "the other category is unchanged")
    }

    @Test
    fun anUnknownColorKeyOrCategoryIsTintedPlum() {
        categories.setCategories(TestCategories.all.map { if (it.id == a.id) it.copy(colorKey = "chartreuse") else it })
        val ghost = Category(CategoryId("ghost"), "Ghost", CategoryIcon.FITNESS, 99, CategoryColor.TEAL.key)
        start(testTask("orphan", title = "Orphan today", category = ghost, weekStart = current.previous(), dueDate = today))

        assertEquals(CategoryColor.PLUM.key, colorKey("todayA"), "an unknown stored key reads as Plum")
        assertEquals(CategoryColor.PLUM.key, colorKey("orphan"), "an id outside the catalog reads as Plum")
    }

    @Test
    fun theWeeklyGroupHeaderIconIsTintedWithItsCategoryColor() {
        // Personal Development has no overview row, so only its group header can draw a violet icon.
        val group = TestCategories.PERSONAL_DEVELOPMENT
        categories.setCategories(TestCategories.all.map { if (it.id == group.id) it.copy(colorKey = CategoryColor.VIOLET.key) else it })
        start(testTask("grouped", title = "Grouped task", category = group, weekStart = current))

        val keys = rule.onAllNodes(
            androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(CategoryColorKey),
            useUnmergedTree = true,
        ).fetchSemanticsNodes().map { it.config[CategoryColorKey] }
        assertTrue(CategoryColor.VIOLET.key in keys, "the Personal Development group header icon is violet: $keys")
    }
}
