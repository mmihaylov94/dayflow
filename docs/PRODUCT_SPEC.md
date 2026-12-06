# Product specification

Status: agreed product scope, with implementation defaults identified in the [decision log](DECISIONS.md). Updated 2026-12-06 for milestone v1.1.

## Goal

Provide a simple view of the tasks that matter this week, organized by category. Most tasks are weekly rather than tied to a particular day. Categorization is a core feature, not an optional enhancement.

## Initial user and use case

One person using one Android device. They add tasks to a week, review them by category, add context in notes, and mark work complete. They can look at previous or future weeks and move a task by changing its assigned week.

## Confirmed v1 requirements

| ID | Requirement |
| --- | --- |
| FR-01 | Show tasks for a selected week; initially select the current week. |
| FR-02 | Navigate to previous and future weeks. |
| FR-03 | Create, edit and delete tasks. |
| FR-04 | Require a title and one category; allow optional plain-text notes. |
| FR-05 | Group tasks by six hardcoded categories. |
| FR-06 | Mark tasks complete and reopen them. Keep completed tasks visible in their week. |
| FR-07 | Persist tasks locally and support all v1 operations offline. |
| FR-08 | Keep unfinished tasks in their assigned week until the user moves or completes them. |

Categories: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.

## Milestone v1.1: Trial readiness

v1.1 follows v1 (D-32). The owner will start using Dayflow after the whole milestone, so the one-week trial comes after it. Status: implemented. FR-09 to FR-12 have host tests and emulator acceptance in `docs/tasks/2026-12-05-deadlines-recurrence/`. FR-13 to FR-17 have host tests (958 in total, `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md`) and emulator acceptance on Android 8.0 and 16 in `docs/tasks/2026-12-06-trial-readiness/evidence/003-device.md`. Time-zone, time and DST changes and notification-permission denial are host-tested only; spoken TalkBack is not checked. Acceptance criteria are AC-18 to AC-56 in the [V1 specification](V1_SPEC.md#milestone-11-trial-readiness).

| ID | Requirement |
| --- | --- |
| FR-09 | Compact week navigation: one pinned row with previous week, the date range and next week. Tapping the range away from the current week returns to it (D-33). |
| FR-10 | An optional deadline (a local calendar date) on any task, independent of the assigned week, shown as a text label on the row and used for ordering inside a category (D-34). |
| FR-11 | An inline overview on the current week of unfinished tasks due today and overdue, across all assigned weeks; the Due today section can be expanded and collapsed (D-35). |
| FR-12 | Daily and weekly recurrence. Each occurrence is its own task with its own deadline and completion. Edits and deletes can apply to "This occurrence" or "This and following" (D-36). |
| FR-13 | Inbox: a task can be saved without a week, found from a shortcut on the weekly planner and scheduled into a week with the same identity. A due Inbox task appears in the inline overview but in no category count (D-37). |
| FR-14 | Review: an explicit list of unfinished tasks from earlier weeks. The user selects some and moves them to a chosen week. Opening or dismissing it changes nothing (D-38). |
| FR-15 | History: every completed task newest first, grouped by local completion date, read from the task's current completion time (D-39). |
| FR-16 | One optional local reminder per task, separate from the deadline. A tap on its notification opens the task (D-40). |
| FR-17 | Adaptive and themed launcher icon and a native splash screen on the brand colour (D-41). |

## Scope boundary

v1 contains a weekly screen and a task editor. Day prefixes such as `[Tue]` are ordinary title text. They have no scheduling or notification behavior.

Not in v1 (v1.1 adds deadlines, recurring tasks, Inbox, review, history and reminders; see above): daily view, date-specific scheduling beyond deadlines, priorities, projects, user-managed categories, search, automatic rollover, backup/restore, accounts, backend, synchronization, web, MCP, agent execution or iPhone delivery.

Manual backup and restore are deferred to v2, not removed from the roadmap. Local persistence is not a backup: uninstalling the app or losing its local data may lose tasks.

v1.1 keeps the weekly planner as the home screen. It still has no daily planning or Today screen, networking or accounts, no notification actions or snooze, no more than one reminder per task, and no reminder rule other than a time relative to a repeating task's due date.

## Success criteria

The user can use Dayflow for a real week to capture, categorize, review and complete tasks without needing another weekly task list. Tasks survive closing and reopening the app. No account, server or network connection is needed.

## Product principles

- The weekly view remains the main experience as later features arrive.
- Add features when their release is being built; do not make future plans part of v1 acceptance.
- Keep daily planning optional.
- Preserve task data when upgrading the app.
- Treat Worca development experiments separately from user-facing functionality.
