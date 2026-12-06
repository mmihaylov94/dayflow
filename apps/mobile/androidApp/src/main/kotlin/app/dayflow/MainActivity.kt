package app.dayflow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    /** The shared planner's date check while its content is composed; null otherwise. */
    private var onDateMayHaveChanged: (() -> Unit)? = null

    /** Time, date and time-zone changes from the system, registered not exported while the activity is started. */
    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onDateMayHaveChanged?.invoke()
        }
    }

    /** Hands the planner's date check to this activity for resume and system date, time and time-zone changes. */
    private val dateChangeEffect: PlatformDateChangeEffect = { onChange ->
        DisposableEffect(onChange) {
            onDateMayHaveChanged = onChange
            onDispose { if (onDateMayHaveChanged === onChange) onDateMayHaveChanged = null }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Both screens draw the plum Damson header behind the status bar, so its icons are light in both themes; the
        // navigation bar follows the system theme over the content surface.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val tasks = (application as DayflowApplication).taskRepository
        setContent {
            App(
                tasks = tasks,
                backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                dateChangeEffect = dateChangeEffect,
            )
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(this, dateChangeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** The date may have changed while the app was in the background (AC-25). */
    override fun onResume() {
        super.onResume()
        onDateMayHaveChanged?.invoke()
    }

    override fun onStop() {
        unregisterReceiver(dateChangeReceiver)
        super.onStop()
    }
}
