package app.dayflow.acceptance

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.testTask
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Proves the harness hosts App(fake) in AcceptanceHostActivity and the support helpers work on a device. */
@RunWith(AndroidJUnit4::class)
class HarnessSmokeTest {
    @get:Rule
    val rule = createAndroidComposeRule<AcceptanceHostActivity>()

    @Test
    fun showsSeededTaskFromFake() {
        val week = currentWeek()
        val fake = FakeTaskOperations().apply { seed(testTask("smoke", title = "Harness smoke task", weekStart = week)) }

        rule.startApp(fake)

        assertEquals(36, logTargetSdk(), "test APK targetSdk")
        val row = rule.onNodeWithText("Harness smoke task")
        row.assertCompletelyVisible(
            minTopPx = rule.activity.statusBarBottomPx(),
            maxBottomPx = rule.activity.imeTopPx(),
            name = "smoke-row",
        )
        assertEquals(listOf(week), rule.onFake(fake) { observedWeeks.toList() })
        captureScreen("smoke-planner")
    }
}
