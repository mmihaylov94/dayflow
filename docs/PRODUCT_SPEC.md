# Product specification

Status: agreed product scope, with implementation defaults identified in the [decision log](DECISIONS.md). Updated 2026-12-02.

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

## Scope boundary

v1 contains a weekly screen and a task editor. Day prefixes such as `[Tue]` are ordinary title text. They have no scheduling or notification behavior.

Not in v1: inbox, daily view, date-specific scheduling, reminders, recurring tasks, priorities, projects, user-managed categories, search, separate completion history, automatic rollover, backup/restore, accounts, backend, synchronization, web, MCP, agent execution or iPhone delivery.

Manual backup and restore are deferred to v2, not removed from the roadmap. Local persistence is not a backup: uninstalling the app or losing its local data may lose tasks.

## Success criteria

The user can use Dayflow for a real week to capture, categorize, review and complete tasks without needing another weekly task list. Tasks survive closing and reopening the app. No account, server or network connection is needed.

## Product principles

- The weekly view remains the main experience as later features arrive.
- Add features when their release is being built; do not make future plans part of v1 acceptance.
- Keep daily planning optional.
- Preserve task data when upgrading the app.
- Treat Worca development experiments separately from user-facing functionality.
