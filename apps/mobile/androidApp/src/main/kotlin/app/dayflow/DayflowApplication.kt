package app.dayflow

import android.app.Application
import app.dayflow.data.TaskRepository
import app.dayflow.data.createTaskRepository

/**
 * Holds the process-wide [TaskRepository]. Future screens obtain the repository here. It is built lazily, so
 * nothing opens the database until the first access.
 */
class DayflowApplication : Application() {
    val taskRepository: TaskRepository by lazy { createTaskRepository(this) }
}
