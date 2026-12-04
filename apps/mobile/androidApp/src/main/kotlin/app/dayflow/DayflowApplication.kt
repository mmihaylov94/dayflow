package app.dayflow

import android.app.Application
import app.dayflow.data.TaskRepository
import app.dayflow.data.createTaskRepository

/**
 * Holds the process-wide [TaskRepository]. `MainActivity` passes it to the shared UI. It is built lazily; the planner's
 * first week observation, at launch, opens the database.
 */
class DayflowApplication : Application() {
    val taskRepository: TaskRepository by lazy { createTaskRepository(this) }
}
