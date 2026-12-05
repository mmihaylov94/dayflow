package app.dayflow

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Both screens draw the plum Damson header behind the status bar, so its icons are light in both themes; the
        // navigation bar follows the system theme over the content surface.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val tasks = (application as DayflowApplication).taskRepository
        setContent { App(tasks = tasks, backHandler = { enabled, onBack -> BackHandler(enabled, onBack) }) }
    }
}
