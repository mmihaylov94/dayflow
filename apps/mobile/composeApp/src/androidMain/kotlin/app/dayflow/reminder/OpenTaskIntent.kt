package app.dayflow.reminder

import app.dayflow.task.TaskId

/** The scheme of the open-task link a reminder notification carries: `dayflow://task/{id}`. */
const val OPEN_TASK_SCHEME = "dayflow"

/** The open-task link for [taskId]. */
fun openTaskUri(taskId: TaskId): String = "$OPEN_TASK_SCHEME://task/${taskId.value}"

private val OPEN_TASK_LINK = Regex("""^$OPEN_TASK_SCHEME://task/([A-Za-z0-9-]+)$""")

/**
 * The task a launch intent asks to open (C-6), or null. [data] is the intent's data string. In `onCreate` it is read
 * only for a fresh launch ([savedStateIsNull]) that did not come from Recents ([launchedFromHistory] false), so a
 * recreated activity or a relaunch from Recents never opens it again; `onNewIntent` passes `true` and `false`. Anything
 * other than `dayflow://task/{id}` is ignored.
 */
fun openTaskIdFrom(data: String?, savedStateIsNull: Boolean, launchedFromHistory: Boolean): TaskId? {
    if (!savedStateIsNull || launchedFromHistory || data == null) return null
    return OPEN_TASK_LINK.matchEntire(data)?.groupValues?.get(1)?.let(::TaskId)
}
