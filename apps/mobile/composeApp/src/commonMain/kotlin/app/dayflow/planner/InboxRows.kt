package app.dayflow.planner

import app.dayflow.task.Task

/** One row of the Inbox list. The screen renders [inboxRows] in order. */
sealed interface InboxRow {
    /** A stable list key, unique within the Inbox's rows. */
    val key: String

    /** "Nothing in your Inbox…", shown while the Inbox has no unfinished task. */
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
 * The Inbox's rows from [inbox] (in Inbox order: unfinished with a due date, earliest first, then undated, then
 * completed): the empty line when nothing is unfinished, the unfinished tasks, then "Completed (N)" when any are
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
