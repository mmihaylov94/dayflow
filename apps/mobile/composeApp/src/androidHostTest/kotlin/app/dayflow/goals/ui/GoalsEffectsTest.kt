package app.dayflow.goals.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.dayflow.data.GoalFormDraft
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.planner.PlannerDestination
import app.dayflow.planner.PlannerTab
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalFormDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import org.junit.Rule
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A kept goal form opens with the planner, which then treats it as an open one (OG11). */
@RunWith(RobolectricTestRunner::class)
class GoalsEffectsTest {
    @get:Rule(order = 0)
    val activityIsDeclared = object : ExternalResource() {
        override fun before() {
            val app = ApplicationProvider.getApplicationContext<Application>()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createEmptyComposeRule()

    @Test
    fun aKeptFormOpensOnGoals() {
        val clock = TestClock(Instant.parse("2027-01-05T09:00:00Z"))
        val tasks = FakeTaskOperations(clock)
        val goals = FakeGoalOperations(clock, tasks)
        goals.seed(testOutcome("g", "Find a job"))
        val initial = GoalDraft("Find a job", GoalKind.OUTCOME)
        val kept = GoalFormDraft("one", GoalId("g"), GoalId("g"), initial.copy(plan = "Ask around"), initial, goals.stored.single())
        lateinit var planner: WeeklyPlannerViewModel
        lateinit var vm: GoalsViewModel
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                planner = WeeklyPlannerViewModel(
                    tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), goals = goals,
                )
                vm = GoalsViewModel(goals, formDrafts = FakeGoalFormDraftStore(kept), formAccount = { "one" })
                activity.setContent { GoalsEffects(vm, planner) }
            }
            rule.waitForIdle()
            assertEquals(PlannerDestination.Goals to PlannerTab.Profile, planner.uiState.destination to planner.uiState.tab)
            assertEquals("Ask around", assertNotNull(vm.uiState.form).plan)
            assertEquals(GoalId("g"), vm.uiState.openGoalId)
            assertTrue(planner.hasGoalFormBehind)
            rule.runOnIdle {
                vm.requestCloseForm()
                vm.confirmDiscard()
            }
            rule.waitForIdle()
            assertFalse(planner.hasGoalFormBehind)
        }
    }
}
