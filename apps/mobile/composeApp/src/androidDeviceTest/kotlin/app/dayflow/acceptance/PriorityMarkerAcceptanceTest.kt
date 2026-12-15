package app.dayflow.acceptance

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.planner.PriorityGlyphKey
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestCategories
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import kotlin.time.Clock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Weekly row's priority marker on a device (post-v2 smoke fixes AC2.1 to AC2.6): High and Low rows draw a glyph
 * node (tag `priorityMarker`, carrying the test-only glyph key of the priority) that is spoken once as "High priority"
 * or "Low priority"; a Medium row draws nothing, so it has no marker node at all. High and Low glyphs differ.
 *
 * The marker is merged into the row body, so it is searched in the unmerged tree below the row body's tag.
 */
@RunWith(AndroidJUnit4::class)
class PriorityMarkerAcceptanceTest {
    @get:Rule(order = 0)
    val display = ForcedDisplayRule()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    private val week = currentWeek()

    private fun row(id: String, priority: TaskPriority) =
        testTask(id, title = "$id task", category = TestCategories.WORK_TASKS, weekStart = week, priority = priority)

    private fun start() {
        val fake = FakeTaskOperations().apply {
            seed(row("high", TaskPriority.HIGH), row("medium", TaskPriority.MEDIUM), row("low", TaskPriority.LOW))
        }
        rule.startApp(fake)
        rule.waitForIdle()
    }

    private fun markers(id: String) = rule.onAllNodes(
        hasTestTag(PlannerTestTags.PRIORITY_MARKER) and hasAnyAncestor(hasTestTag(PlannerTestTags.taskRowBody(TaskId(id)))),
        useUnmergedTree = true,
    )

    @Test
    fun aHighRowHasOneHighGlyphAndALowRowOneLowGlyphSpokenByTheirLabels() {
        start()

        listOf("high" to (TaskPriority.HIGH to PlannerText.HIGH_PRIORITY_LABEL), "low" to (TaskPriority.LOW to PlannerText.LOW_PRIORITY_LABEL))
            .forEach { (id, expected) ->
                val (priority, label) = expected
                val nodes = markers(id).fetchSemanticsNodes()
                assertEquals(1, nodes.size, "$id row has exactly one marker")
                val config = nodes.single().config
                assertEquals(priority.id, config[PriorityGlyphKey], "$id row's glyph")
                assertEquals(listOf(label), config.getOrNull(SemanticsProperties.ContentDescription), "$id row's spoken label")
            }
        captureScreen("priority-markers")
    }

    @Test
    fun aMediumRowHasNoMarkerNode() {
        start()

        assertEquals(0, markers("medium").fetchSemanticsNodes().size)
        rule.onNodeWithTag(PlannerTestTags.taskRowBody(TaskId("medium"))).assertExists()
    }

    @Test
    fun theHighAndLowGlyphsDifferAndMediumDrawsNoMarker() {
        start()

        val keys = rule.onAllNodesWithTag(PlannerTestTags.PRIORITY_MARKER, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[PriorityGlyphKey] }
        assertEquals(setOf("high", "low"), keys.toSet(), "markers: $keys")
        assertEquals(2, keys.size, "one marker per High and Low row, none for Medium")
    }

    @Test
    fun theRowReadsItsPriorityOnceInTheMergedNode() {
        start()

        listOf("high" to PlannerText.HIGH_PRIORITY_LABEL, "low" to PlannerText.LOW_PRIORITY_LABEL).forEach { (id, label) ->
            val config = rule.onNodeWithTag(PlannerTestTags.taskRowBody(TaskId(id))).fetchSemanticsNode().config
            val spoken = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
                config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            assertEquals(1, spoken.count { it.contains(label, ignoreCase = true) }, "$id row speaks \"$label\" once: $spoken")
        }
        val medium = rule.onNodeWithTag(PlannerTestTags.taskRowBody(TaskId("medium"))).fetchSemanticsNode().config
        val mediumSpoken = medium.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            medium.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue(mediumSpoken.none { it.contains("priority", ignoreCase = true) }, "a Medium row speaks no priority: $mediumSpoken")
    }

    // Repair round 1 (R2 test gap 6): AC2.4, AC2.5 on long, completed and overview rows and at 200% font.

    private val today = Clock.System.todayIn(TimeZone.currentSystemDefault())

    private val longTitle = "A very long task title that wraps over several lines so the priority marker must stay beside the first line"

    private fun assertMarkerBesideTheFirstLine(id: String) {
        val body = rule.onNodeWithTag(PlannerTestTags.taskRowBody(TaskId(id))).fetchSemanticsNode().boundsInWindow
        val marker = markers(id).fetchSemanticsNodes().single().boundsInWindow
        val windowWidth = rule.activity.window.decorView.width.toFloat()
        val density = rule.activity.resources.displayMetrics.density
        assertTrue(marker.width > 0f && marker.height > 0f, "the marker is laid out: $marker")
        assertTrue(marker.left >= body.left && marker.right <= body.right + 0.5f, "the marker is inside the row body: $marker in $body")
        assertTrue(marker.right <= windowWidth, "the marker is inside the window: $marker")
        assertTrue(marker.top < body.top + 48f * density, "the marker sits on the first title line: $marker in $body")
    }

    @Test
    fun aLongWrappedTitleKeepsItsMarkerBesideTheFirstLine() {
        val fake = FakeTaskOperations().apply {
            seed(testTask("long", title = longTitle, category = TestCategories.WORK_TASKS, weekStart = week, priority = TaskPriority.HIGH))
        }
        rule.startApp(fake)
        rule.waitForIdle()

        assertEquals(1, markers("long").fetchSemanticsNodes().size)
        assertMarkerBesideTheFirstLine("long")
        captureScreen("priority-marker-long-title")
    }

    @Test
    @ForcedDisplay(widthDp = 360, fontScale = 2f)
    fun at200PercentAndNarrowWidthTheMarkersStayInsideTheirRows() {
        val fake = FakeTaskOperations().apply {
            seed(
                testTask("long", title = longTitle, category = TestCategories.WORK_TASKS, weekStart = week, priority = TaskPriority.HIGH),
                testTask("low", title = "Low", category = TestCategories.WORK_TASKS, weekStart = week, priority = TaskPriority.LOW),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()
        assertEquals(2f, rule.activity.resources.configuration.fontScale, "the font scale is forced")

        assertMarkerBesideTheFirstLine("long")
        assertMarkerBesideTheFirstLine("low")
        assertEquals(PlannerText.HIGH_PRIORITY_LABEL, markers("long").fetchSemanticsNodes().single().config[SemanticsProperties.ContentDescription].single())
        captureScreen("priority-marker-200pct")
    }

    @Test
    fun aCompletedRowKeepsItsMarker() {
        val fake = FakeTaskOperations().apply {
            seed(
                testTask(
                    "done", title = "Done high", category = TestCategories.WORK_TASKS, weekStart = week,
                    priority = TaskPriority.HIGH, completedAt = Clock.System.now(),
                ),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()

        assertEquals(TaskPriority.HIGH.id, markers("done").fetchSemanticsNodes().single().config[PriorityGlyphKey])
        assertMarkerBesideTheFirstLine("done")
    }

    @Test
    fun plannedTodayAndPastPlannedDayRowsKeepTheirMarkers() {
        val fake = FakeTaskOperations().apply {
            seed(
                testTask(
                    "today", title = "Today high", category = TestCategories.WORK_TASKS, weekStart = week.previous(),
                    dueDate = today, priority = TaskPriority.HIGH,
                ),
                testTask(
                    "past", title = "Past low", category = TestCategories.WORK_TASKS, weekStart = week.previous(),
                    dueDate = today.minus(DatePeriod(days = 3)), priority = TaskPriority.LOW,
                ),
            )
        }
        rule.startApp(fake)
        rule.waitForIdle()
        rule.onNodeWithContentDescription(PlannerText.overdueHeaderLabel(1)).performClick()
        rule.waitForIdle()

        assertEquals(TaskPriority.HIGH.id, markers("today").fetchSemanticsNodes().single().config[PriorityGlyphKey], "Planned today")
        assertEquals(TaskPriority.LOW.id, markers("past").fetchSemanticsNodes().single().config[PriorityGlyphKey], "Past planned day")
        assertMarkerBesideTheFirstLine("today")
        assertMarkerBesideTheFirstLine("past")
    }
}
