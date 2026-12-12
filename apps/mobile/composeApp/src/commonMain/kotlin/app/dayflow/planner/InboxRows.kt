package app.dayflow.planner

import app.dayflow.task.Task

/** One row of the Backlog list. The screen renders [inboxRows] in order. */
sealed interface InboxRow {
    /** A stable list key, unique within the Backlog's rows. */
    val key: String

    /** "Nothing in your Backlog…", shown while the Backlog has no unfinished task. */
    data object Empty : InboxRow {
        override val key: String get() = "inbox-empty"
    }

    /** A task with no week: unfinished ones carry Schedule, completed ones only reopen. */
    data class Item(val task: Task) : InboxRow {
        override val key: String get() = "inbox-${task.id.value}"
    }

    /** The "Completed (N)" toggle; the section starts collapsed. */
    data class CompletedHeader(val count: Int, val isExpanded: Boolean) : InboxRow {
        override val key: String get() = "inbox-completed"
    }
}

/**
 * The Backlog's rows from [inbox] (in Backlog order: unfinished before completed, each by planned day, priority, time
 * and id, V2 B19): the empty line when nothing is unfinished, the unfinished tasks, then "Completed (N)" when any are
 * completed, with those tasks only while [isCompletedExpanded].
 */
fun inboxRows(inbox: List<Task>, isCompletedExpanded: Boolean): List<InboxRow> = buildList {
    val (completed, unfinished) = inbox.partition { it.isCompleted }
    if (unfinished.isEmpty()) add(InboxRow.Empty)
    unfinished.forEach { add(InboxRow.Item(it)) }
    if (completed.isNotEmpty()) {
        add(InboxRow.CompletedHeader(completed.size, isCompletedExpanded))
        if (isCompletedExpanded) completed.forEach { add(InboxRow.Item(it)) }
    }
}
