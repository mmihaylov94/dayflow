package app.dayflow.acceptance

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.os.LocaleList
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
 * - A test can run the activity in another locale than the device's through [forcedLocaleTag] (see [ForcedLocaleRule]).
 *   That changes the activity's configuration, as a phone set to that locale would, but not the system locale itself.
 * - A test can run the activity as on a narrower screen and a larger font through [forcedDisplay] (see
 *   [ForcedDisplayRule]): the configuration's density and font scale change, not the emulator's pixels or settings.
 */
class AcceptanceHostActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        val tag = forcedLocaleTag
        val display = forcedDisplay
        if (tag == null && display == null) {
            super.attachBaseContext(newBase)
        } else {
            val configuration = Configuration(newBase.resources.configuration).apply {
                if (tag != null) setLocales(LocaleList.forLanguageTags(tag))
                if (display != null) {
                    // The window is full width, so its pixel width over the wanted dp width gives the density.
                    val widthPx = newBase.resources.displayMetrics.widthPixels
                    densityDpi = Math.round(widthPx * 160f / display.widthDp)
                    fontScale = display.fontScale
                }
            }
            super.attachBaseContext(newBase.createConfigurationContext(configuration))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
    }

    companion object {
        /**
         * The BCP 47 tag the next launched activity runs in, or null for the device locale. It is read in
         * [attachBaseContext], before the activity has its intent, so a static is the simplest hook. Set only through
         * [ForcedLocaleRule], which clears it after each test.
         */
        @Volatile
        internal var forcedLocaleTag: String? = null

        /** The display the next launched activity pretends to have, or null for the device's; see [ForcedDisplayRule]. */
        @Volatile
        internal var forcedDisplay: ForcedDisplay? = null
    }
}
