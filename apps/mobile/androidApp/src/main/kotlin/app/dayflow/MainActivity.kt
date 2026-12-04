package app.dayflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val tasks = (application as DayflowApplication).taskRepository
        setContent { App(tasks = tasks, backHandler = { enabled, onBack -> BackHandler(enabled, onBack) }) }
    }
}
