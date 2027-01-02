# Product specification

Status: agreed product scope, with implementation defaults identified in the [decision log](DECISIONS.md). Updated 2026-12-06 for milestone v1.1. Since v2 section 1 (D-76 to D-90) the product has a Planned day (with an optional time) in place of the deadline, a Backlog in place of the Inbox, and a priority; where this specification says deadline or Inbox, read [V2_SPEC](V2_SPEC.md) section 1. Since v2 section 2 (D-91 to D-98) tasks and subtasks also have Clone, Delete and Convert actions; see [V2_SPEC](V2_SPEC.md) section 2. Since v2 section 3 (D-99 to D-108) categories are user-managed and tasks can be searched and filtered; see [V2_SPEC](V2_SPEC.md) section 3. Since v2 section 4 (D-109 to D-114) Profile also has Goals: numeric or completed-task targets with progress and per-task links made through task search; see [V2_SPEC](V2_SPEC.md) section 4.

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
| FR-05 | Group tasks by user-managed categories (v2 §3, D-99 to D-102): six defaults are seeded once; create, edit (name, icon and one of eight colors, D-152), reorder and delete with reassignment from Profile → Categories. |
| FR-06 | Mark tasks complete and reopen them. Keep completed tasks visible in their week. |
| FR-07 | Persist tasks locally and support all v1 operations offline. |
| FR-08 | Keep unfinished tasks in their assigned week until the user moves or completes them. |

Default categories: Work Tasks, Personal Development, Fitness, Events, Shopping, Random (seed order, D-63, D-100). Since v2 section 3 the catalog is stored and managed by the user. Search (all weeks and the Backlog, with filters) and a stored Show completed toggle are described in D-104 to D-106.

## Milestone v1.1: Trial readiness

v1.1 follows v1 (D-32). The owner will start using Dayflow after the whole milestone, so the one-week trial comes after it. Status: implemented. FR-09 to FR-12 have host tests and emulator acceptance in [2026-12-05-deadlines-recurrence](https://github.com/mmihaylov94/dayflow/tree/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-05-deadlines-recurrence). FR-13 to FR-17 have host tests (958 in total, [2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md](https://github.com/mmihaylov94/dayflow/blob/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md)) and emulator acceptance on Android 8.0 and 16 in [2026-12-06-trial-readiness/evidence/003-device.md](https://github.com/mmihaylov94/dayflow/blob/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-06-trial-readiness/evidence/003-device.md). Time-zone, time and DST changes and notification-permission denial are host-tested only; [TalkBack walkthrough passed on 2026-12-11](ANDROID_UI_VERIFICATION.md#talkback-walkthrough). Acceptance criteria are AC-18 to AC-56 in the [V1 specification](V1_SPEC.md#milestone-11-trial-readiness). Lists (FR-18 to FR-21) are an owner-approved addition to this milestone (D-42 to D-48); they are implemented, and their criteria are AC-57 to AC-77 ([V1 specification](V1_SPEC.md#lists-part-ac-57-to-ac-77)). Their verification is recorded in the task audit, not here. Navigation and task checklists (FR-22, FR-23, with changes to FR-10, FR-13, FR-18, FR-20 and FR-21) followed as a second owner-approved pre-trial change (D-49 to D-58); their criteria are AC-78 to AC-109, and verification is recorded in the task audit, not here.

| ID | Requirement |
| --- | --- |
| FR-09 | Compact week navigation: one pinned row with previous week, the date range and next week. Tapping the range away from the current week returns to it (D-33). |
| FR-10 | An optional deadline (a local calendar date) on any task; a task with a week has its deadline inside that week (D-55). It is shown on the row and used for ordering inside a category (D-34, D-56). |
| FR-11 | An inline overview on the current week of unfinished tasks due today and overdue, across all assigned weeks; the Due today section can be expanded and collapsed (D-35). |
| FR-12 | Daily and weekly recurrence. Each occurrence is its own task with its own deadline and completion. Edits and deletes can apply to "This occurrence" or "This and following" (D-36). |
| FR-13 | Inbox: a task can be saved without a week, found from the Inbox tab and scheduled into a week with the same identity. A due Inbox task appears in the inline overview but in no category count (D-37). |
| FR-14 | Review: an explicit list of unfinished tasks from earlier weeks. The user selects some and moves them to a chosen week. Opening or dismissing it changes nothing (D-38). |
| FR-15 | History: every completed task newest first, grouped by local completion date, read from the task's current completion time (D-39). |
| FR-16 | One optional local reminder per task, separate from the deadline. A tap on its notification opens the task (D-40). |
| FR-17 | Adaptive and themed launcher icon and a native splash screen on the brand colour (D-41). |
| FR-18 | Lists, reached from the Profile menu. Create, rename and delete lists of two fixed kinds (List and Checklist; D-51); add, edit, remove and reorder items. Items are independent of the Inbox and the planner; only an explicit scheduling action creates a task (D-42). |
| FR-19 | Persistent lists (kind List): check items off directly; "Schedule as task" (category, then week) creates exactly one linked task, scheduling again opens it, and completing or reopening it shows on the item. Deleting either side never deletes the other (D-45, D-46). |
| FR-20 | Checklist templates (kind Checklist): a reusable set of items with no check-off, scheduling or trips, used when creating or editing a task (FR-23). Editing or deleting a template never changes tasks that used it (D-51). |
| FR-21 | Import: explicitly select tasks, unfinished or completed, and copy their titles into a list. Duplicates are skipped and the original tasks are unchanged (D-47). The report counts tasks added, already on the list, repeated in the selection and no longer existing (D-57). |
| FR-22 | Navigation: a bottom bar on Weekly and Inbox (Inbox, Weekly, a disabled third item) and a Profile menu (Lists, Completion history, Review unfinished tasks, and disabled Categories and Profile settings). The week header names the current, next or previous week. Selecting a tab never changes the selected week (D-49, D-50). |
| FR-23 | Task checklists: a task holds notes or its own checklist, optionally attached from a Checklist template. Items tick off per task. Ticking the last item completes the task. Completing a task with open items asks whether to complete them too: "Complete all" checks them, "Keep subtasks open" leaves them open, and both complete the task (D-52 to D-54, revised by D-91). |

## Scope boundary

v1 contains a weekly screen and a task editor. Day prefixes such as `[Tue]` are ordinary title text. They have no scheduling or notification behavior.

Not in v1 (v1.1 adds deadlines, recurring tasks, Inbox, review, history, reminders and Lists; see above): daily view, date-specific scheduling beyond deadlines, priorities, projects, user-managed categories, search, automatic rollover, backup/restore, accounts, backend, synchronization, web, MCP, agent execution or iPhone delivery.

Manual backup and restore are delivered in v2 section 5 (Profile → Backup and restore, [BACKUP_FORMAT](BACKUP_FORMAT.md); acceptance AC-BR1 to AC-BR22 in [V1_SPEC](V1_SPEC.md)). Local persistence is not a backup: uninstalling the app or losing its local data may lose tasks.

v1.1 keeps the weekly planner as the home screen. It still has no daily planning or Today screen, networking or accounts, no notification actions or snooze, no more than one reminder per task, and no reminder rule other than a time relative to a repeating task's due date. Lists have no sharing, prices, budgeting, pantry inventory or automatic shopping schedules, no trips (removed, D-51), no item notes or quantities, no moving items between lists and no change of a list's kind. Categories and Profile settings are disabled menu entries only; there is no category management, account or settings screen.

## Planned v2

[Version 2](V2_SPEC.md) defines all 17 owner requests and their acceptance scenarios (D-75). It replaces the deadline with a single planned day and optional time, retains Weekly as home and renames Inbox to Backlog. The v1 and v1.1 requirements above describe the baseline. See the [implementation sequence](V2_TASKS.md).

## Planned v3 — Accounts and synchronization

On first use, users must connect to the internet and create a Dayflow account or sign in to an existing one. Sign in with Google must support both paths. There is no guest mode. Preserve existing local data during the upgrade (D-159); a planner from before accounts stays usable without signing in until its data is moved (D-209; replaced in 3.1.0 by D-225).

After sign-in, users can reopen the planner, read their data and make changes offline, including during a backend outage. Sync pending changes automatically when connectivity returns. See the [roadmap](ROADMAP.md) for later releases.

Existing local data is preserved during the migration to Dayflow accounts, and one account can be used on multiple devices (D-164). The planner keeps reading and writing the local database, so normal planning never depends on the network; synchronization never relies only on device clocks or silent last-write-wins and never loses data silently, and some data (such as Show completed, collapsed categories and editor drafts) stays on the device (D-165). The everyday installation keeps the v2 behavior until the backend and migration are ready (D-166). The requirements and acceptance criteria are in the [v3 specification](V3_SPEC.md); the mechanisms are in [AUTHENTICATION](AUTHENTICATION.md) and [SYNC_PROTOCOL](SYNC_PROTOCOL.md). V3-04 implements email accounts on the backend. V3-05 implements backend Google sign-in, linking, deletion and recovery. V3-06 adds the [backend planner model](DATA_MODEL.md#backend-planner-v3-06). V3-07 to V3-09 add the server sync and migration upload endpoints. V3-11 to V3-14 add the Android storage for sync, safe editing and sign-in in the dev app. Android synchronization, migration and the connected everyday app remain planned.

## Version 3.1

In 3.1.0, [V3_1_SPEC](V3_1_SPEC.md) adds outcome goals and the category color and icon dialogs, and changes the account rules above: the planner opens only for a signed-in person, also on a device that already held a planner (this replaces D-209's exception), and synchronization runs by itself, with nothing to set up or start.

## Success criteria

The user can use Dayflow for a real week to capture, categorize, review and complete tasks without needing another weekly task list. Tasks survive closing and reopening the app. Through v2, no account, server or network connection is needed.

## Product principles

- The weekly view remains the main experience as later features arrive.
- Add features when their release is being built; do not make future plans part of v1 acceptance.
- Keep daily planning optional.
- Preserve task data when upgrading the app.
