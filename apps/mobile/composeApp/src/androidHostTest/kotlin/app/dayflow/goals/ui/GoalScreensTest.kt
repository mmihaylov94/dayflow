package app.dayflow.goals.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerText
import app.dayflow.planner.TaskSearchUiState
import app.dayflow.planner.TaskSearchViewModel
import app.dayflow.task.Task
import app.dayflow.task.TaskId
import app.dayflow.task.TaskPriority
import app.dayflow.task.WeekStart
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeGoalFormDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import app.dayflow.testing.testGoal
import app.dayflow.testing.testOutcome
import app.dayflow.testing.testTask
import app.dayflow.theme.DayflowTheme
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** The goals overview, details and editor on a small phone, with real text sizes (OG2 to OG9). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoalScreensTest {
    @get:Rule(order = 0)
    val activityIsDeclared = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createEmptyComposeRule()

    private val tasks = FakeTaskOperations()
    private val goals = FakeGoalOperations(tasks = tasks)
    private val drafts = FakeGoalFormDraftStore()
    private val done = Instant.parse("2027-01-04T10:00:00Z")
    private val week = WeekStart.containing(LocalDate(2027, 1, 4))
    private val job = testOutcome(
        "g", "Find a job", description = "Work I like", plan = "1. Write the CV\n2. Ask around",
        startDate = LocalDate(2027, 1, 4), targetDate = LocalDate(2027, 1, 20),
    )
    private val long = (1..1_000).joinToString("\n") { "Line %04d".format(it) }.take(10_000)

    private lateinit var vm: GoalsViewModel
    private var scenario: ActivityScenario<ComponentActivity>? = null
    private var today by mutableStateOf(LocalDate(2027, 1, 8))
    private var isDark by mutableStateOf(false)
    private val calls = mutableListOf<String>()

    @AfterTest
    fun close() {
        scenario?.close()
    }

    private fun seedTasks() = tasks.seed(
        testTask("cv", "Write the CV", weekStart = week, completedAt = done, goalId = job.id),
        testTask("ask", "Ask around", weekStart = week, goalId = job.id, priority = TaskPriority.HIGH),
        testTask("read", "Read offers", weekStart = null, goalId = job.id),
    )

    private fun show(fontScale: Float = 1f, open: GoalId? = null) {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(fontScale)
        scenario = ActivityScenario.launch(ComponentActivity::class.java)
        setContent()
        if (open != null) rule.runOnIdle { vm.openGoal(open) }
        rule.waitForIdle()
    }

    /** The screen with a ViewModel that does not outlive the activity, as after the end of the process. */
    private fun setContent() {
        scenario!!.onActivity { activity ->
            activity.setContent {
                DayflowTheme(isDark) {
                    val viewModel = remember {
                        GoalsViewModel(goals, formDrafts = drafts, formAccount = { "one" }, findTask = tasks::getTask).also { vm = it }
                    }
                    val search = remember { TaskSearchViewModel(FakeTaskSearch(tasks), FakeCategoryOperations(), FakePlannerPreferences()) }
                    CompositionLocalProvider(LocalTaskDateFormat provides EnglishTaskDateFormat, LocalWeekRangeFormat provides EnglishWeekRangeFormat) { GoalsDestination(
                        viewModel, remember { SnackbarHostState() }, { _, _ -> }, rememberLazyListState(), TaskSearchUiState(),
                        GoalLinkSearchActions.of(search), rememberLazyListState(), week, today,
                        onExit = {},
                        onOpenTask = { calls += "open ${it.value}" },
                        onCreateTask = { calls += "create ${it.value}" },
                        onSetCompleted = { task, isDone -> calls += "complete ${task.id.value} $isDone" },
                    ) }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun text(text: String) = rule.onNodeWithText(text)
    private fun button(text: String) = rule.onNode(hasText(text) and hasClickAction())
    private fun named(name: String) = rule.onNodeWithContentDescription(name)
    private fun field(label: String) = rule.onNode(hasText(label) and hasSetTextAction())
    private fun list() = rule.onNode(hasScrollToIndexAction())
    private fun detail(text: String) = text(text).also { list().performScrollToNode(hasText(text)) }.assertIsDisplayed()
    private fun isGone(text: String) = assertEquals(0, rule.onAllNodes(hasText(text)).fetchSemanticsNodes().size, text)

    /** What can be tapped takes at least 48 dp each way; what is cut off at an edge of the scrolled part is not measured. */
    private fun assertTouchable() {
        val page = rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().maxBy { it.size.width }.boundsInRoot.deflate(13f)
        val shown = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter {
            it.boundsInRoot.height == it.size.height.toFloat() && it.boundsInRoot.top >= page.top && it.boundsInRoot.bottom <= page.bottom
        }
        assertTrue(shown.isNotEmpty())
        shown.forEach {
            val name = it.config.getOrNull(SemanticsProperties.Text) ?: it.config.getOrNull(SemanticsProperties.ContentDescription)
            assertTrue(it.touchBoundsInRoot.height >= 48f && it.touchBoundsInRoot.width >= 48f, "$name ${it.touchBoundsInRoot}")
        }
    }

    private fun tops(vararg names: String) = names.map { rule.onNode(hasContentDescription(it, substring = true)).fetchSemanticsNode().boundsInRoot.top }

    @Test
    fun theOverviewReadsAsOneList() {
        goals.seed(
            testOutcome("old", "Learn to swim", GoalStatus.ACHIEVED, targetDate = LocalDate(2027, 1, 2)), job,
            testGoal("f", "Fitness"), testOutcome("p", "Move house", GoalStatus.PAUSED, targetDate = LocalDate(2027, 1, 2)),
        )
        seedTasks()
        for (dark in listOf(false, true)) {
            isDark = dark
            if (scenario == null) show() else rule.waitForIdle()
            named("Find a job, Active, Target 20 Jan 2027, 12 days left, 1 of 3 tasks completed, 33%").assertIsDisplayed()
            named("Fitness, 0 / 3 tasks completed").assertExists()
            named("Move house, Paused, Target 2 Jan 2027, No tasks yet").assertExists()
        }
        list().performScrollToNode(hasText("Achieved") and isHeading())
        val tops = tops("Find a job", "Fitness", "Move house", "Learn to swim")
        assertEquals(tops.sorted(), tops, "achieved goals are last")
        assertTouchable()
        named("Fitness, 0 / 3 tasks completed").performClick()
        text("Completed linked tasks").assertIsDisplayed()
    }

    @Test
    fun theTimeFollowsTheDay() {
        goals.seed(job.copy(targetDate = LocalDate(2027, 1, 9)))
        show(open = job.id)
        text("1 day left").assertIsDisplayed()
        for ((day, time) in listOf(9 to "Due today", 10 to "Overdue by 1 day")) {
            today = LocalDate(2027, 1, day)
            text(time).assertIsDisplayed()
        }
    }

    @Test
    fun theDetailsShowTheGoalAndItsTasks() {
        goals.seed(job)
        seedTasks()
        show(open = job.id)
        for (shown in listOf("Find a job", "Active", "12 days left", "Started", "20 Jan 2027", "Work I like", "1. Write the CV\n2. Ask around")) detail(shown)
        detail("To do")
        detail("Read offers")
        detail("Completed")
        list().performScrollToNode(hasContentDescription("Unlink Write the CV"))
        val tops = listOf("Ask around", "Read offers", "Write the CV").map { text(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
        text("Ask around").performClick()
        named(PlannerText.completionLabel("Ask around", false)).performClick()
        named(PlannerText.completionLabel("Write the CV", true)).performClick()
        named("Unlink Write the CV").performClick()
        rule.waitForIdle()
        assertEquals(listOf("open ask", "complete ask true", "complete cv false"), calls)
        assertNull(tasks.tasks.first { it.id.value == "cv" }.goalId)
        detail("0 of 2 tasks completed")
        button("Create task").also { list().performScrollToNode(hasText("Create task")) }.performClick()
        assertEquals("create g", calls.last())
        assertTouchable()
    }

    @Test
    fun theStatusButtonsFollowTheStatus() {
        goals.seed(job)
        show(open = job.id)
        fun tap(text: String) {
            list().performScrollToNode(hasText(text))
            button(text).performClick()
            rule.waitForIdle()
        }
        tap("Pause")
        isGone("12 days left")
        tap("Resume")
        tap("Mark as achieved")
        isGone("Pause")
        assertEquals(GoalStatus.ACHIEVED, goals.stored.single().status)
        tap("Reopen goal")
        assertEquals(GoalStatus.ACTIVE, goals.stored.single().status)
    }

    @Test
    fun aGoalWithoutTasksShowsNoPercentage() {
        goals.seed(testOutcome("g", "Find a job"))
        show(open = job.id)
        detail("No tasks yet")
        detail("Create task")
        detail("Link task")
        for (absent in listOf("0%", "Started", "Target date", "Plan", "Description")) isGone(absent)
    }

    @Test
    fun longTextsFoldAtDoubleTextSize() {
        goals.seed(job.copy(description = long, plan = long))
        seedTasks()
        show(fontScale = 2f, open = job.id)
        list().performScrollToNode(hasContentDescription("Show more, Description"))
        named("Show more, Description").performClick()
        list().performScrollToNode(hasContentDescription("Show less, Description"))
        named("Show less, Description").performClick()
        rule.waitForIdle()
        named("Show more, Description").assertExists()
        list().performScrollToNode(hasContentDescription("Show more, Plan"))
        list().performScrollToNode(hasContentDescription("Unlink Write the CV"))
        assertTouchable()
        rule.onNodeWithText("Edit goal").assertIsDisplayed()
    }

    @Test
    fun anOutcomeIsCreatedInTheEditor() {
        show()
        named("New goal").performClick()
        val types = rule.onAllNodes(isSelectable()).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].first().text }
        assertEquals(listOf("Numeric target", "Completed tasks", "Outcome"), types)
        rule.onNode(hasText("Numeric target") and isSelectable()).assertIsSelected()
        rule.onNode(hasText("Outcome") and isSelectable()).performScrollTo().performClick()
        for (number in listOf("Target", "Unit (optional)", "Current value")) isGone(number)
        button("Create").performClick()
        text("Enter a title.").assertExists()
        field("Title").performTextInput("Find a job")
        named("Set start date").performScrollTo().performClick()
        rule.onNode(hasText("Use date") and hasAnyAncestor(isDialog())).performClick()
        text("8 Jan 2027").performScrollTo().assertIsDisplayed()
        named("Change start date").assertExists()
        named("Clear start date").performClick()
        named("Set start date").assertExists()
        assertTouchable()
        button("Create").performClick()
        rule.waitForIdle()
        assertEquals("Find a job" to null, goals.stored.single().let { it.name to it.startDate })
        text("Edit goal").assertIsDisplayed()
    }

    @Test
    fun theDatesSayWhatIsWrong() {
        goals.seed(job.copy(startDate = LocalDate(2027, 2, 1)))
        show(open = job.id)
        rule.runOnIdle { vm.editOpenGoal() }
        button("Save").performClick()
        text("The start date can't be after the target date.").assertExists()
        isGone("Type")
    }

    @Test
    fun theFormSurvivesTheProcessAtDoubleTextSize() {
        goals.seed(job)
        seedTasks()
        show(fontScale = 2f, open = job.id)
        rule.runOnIdle { vm.editOpenGoal() }
        field("Description").performScrollTo().performTextReplacement(long)
        field("Plan").performScrollTo().performTextReplacement(long)
        rule.runOnIdle { vm.flushForm() }
        rule.waitForIdle()
        scenario!!.recreate()
        setContent()
        rule.waitUntil { vm.restoredForm != null }
        rule.runOnIdle { vm.openRestoredForm() }
        rule.waitForIdle()
        assertEquals(List(2) { long }, assertNotNull(vm.uiState.form).let { listOf(it.description, it.plan) })
        named("Unlink Ask around").performScrollTo().performClick()
        rule.onNodeWithTag(GoalsScreenTestTags.EDITOR).assertExists()
        isGone("Ask around")
        assertTouchable()
    }

    @Test
    fun aDeletedGoalOffersItsTextAsANewOne() {
        goals.seed(job)
        show(open = job.id)
        rule.runOnIdle { vm.editOpenGoal() }
        kotlinx.coroutines.runBlocking { goals.deleteGoal(job.id) }
        button("Save").performClick()
        rule.waitForIdle()
        text(GoalsText.FROM_DELETED_GOAL).assertIsDisplayed()
        button("Create").performClick()
        rule.waitForIdle()
        assertEquals("Find a job" to job.plan, goals.stored.single().let { it.name to it.plan })
        text("Edit goal").assertIsDisplayed()
    }

    @Test
    fun progressIsOneSentence() {
        goals.seed(job)
        seedTasks()
        show(open = job.id)
        list().performScrollToNode(hasText("1 of 3 tasks completed"))
        rule.onNode(hasText("1 of 3 tasks completed") and hasText("33%")).assertIsDisplayed()
        rule.onNode(hasText("Tasks") and isHeading()).assertExists()
        val boxes = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        list().performScrollToNode(boxes)
        assertEquals(GoalKind.OUTCOME, goals.stored.single().kind)
    }
}
