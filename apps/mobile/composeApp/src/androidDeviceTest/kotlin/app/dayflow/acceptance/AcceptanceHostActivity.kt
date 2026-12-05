package app.dayflow.acceptance

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

/**
 * Test-only host for `App(fake)`. It applies MainActivity's window setup; the test sets the content (see `startApp`).
 * Differences from production, which limit what the tests prove (end states, not production timing):
 * - There is no DayflowApplication and no night launch theme.
 * - The test rule sets the content after the activity has resumed, not in `onCreate`.
 * - The fake returns at once, so in-flight states (saving, deleting) never show.
 * - Compose runs effects and animations on a test clock, while the keyboard animates in real time, so the timing
 *   between an editor scroll and the keyboard opening or closing is not the production timing.
 */
class AcceptanceHostActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
    }
}
