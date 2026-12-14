# Dayflow v2 · Weekly planning and goals

Planned on 2026-12-12. Section 1 (Scheduling and ordering) is implemented on the feature branch (D-76 to D-90, P-37, P-38, schema v10), pending owner review of the agent defaults listed in P-37 and P-38; verification: see the task audit 2026-12-12-2026-12-12-v2-scheduling. Section 2 (Task actions and subtasks) is implemented on the feature branch (D-91 to D-98, P-39, P-40, schema v11), pending owner review of the P-39 agent defaults; verification: see the task audit 2026-12-12-v2-task-actions. Host tests, device acceptance classes and an emulator walkthrough are recorded there; spoken TalkBack was not run. Section 3 (Categories, search and visibility) is implemented (D-99 to D-108, P-41, P-42, schema v12), pending owner review of the P-42 agent defaults; verification: see the task audit 2026-12-13-v2-categories-search. Section 4 (Goals) is implemented and integrated with section 3 (D-109 to D-114, P-43, P-44, schema v13); the P-43 agent defaults were accepted by the owner on 2026-12-14; verification: see the task audit 2026-12-13-v2-goals-integration. Host tests, an in-place v12 to v13 upgrade, an emulator walkthrough and all 25 device acceptance classes are recorded there, and for follow-up F001 `GoalsAcceptanceTest` passed 9 of 9 on the emulator and the full device suite passed 25 of 25 classes (320 tests) on emulator-5556 on 2026-12-14; spoken TalkBack was not run, and Bulgarian search is host-tested only. Section 5 (Manual backup and restore) is implemented and integrated with sections 3 and 4 (D-130 to D-149, P-50 to P-54, no schema change; final format version 2), the P-50 to P-54 defaults and limits accepted by the owner on 2026-12-14 (F001); verification: see the task audit 2026-12-14-v2-backup-integration (host tests pass; an emulator walkthrough; the 25 existing device classes passed 320 of 320 after reruns on an idle host, with one pre-existing DateCalendar test intermittent (see P-54), and `BackupRestoreAcceptanceTest` 4 of 4); spoken TalkBack was not run. The numbers below refer to the owner's 17 requests. The **Scope** paragraphs are confirmed. **Defaults** are recommendations for implementation, including edge cases the owner did not specify. Use the [five Claude prompts](V2_TASKS.md) in order.

Keep the weekly planner as home, offline on Android. Preserve [v1.1 behavior](V1_SPEC.md) except where explicitly changed below. No separate Today screen, second deadline, accounts, sync or projects. Design each change in the [prototype](task-flow-prototype.html) before implementing it. Keep the existing design until that step.

## 1. Scheduling and ordering

**Scope (#1, #2, #5, #6, #9, #17).** Replace Due date with one optional Planned day and an optional time on that day. Rename Inbox to Backlog. Use High, Medium (default) and Low. Sort by planned date then priority. Hide Today and Tomorrow in create and edit when the selected week is outside the current week. Daily and weekly repeats can end on a date or after a number of occurrences.

**Defaults**

- Reuse existing dates unchanged, including Backlog dates, draft dates and recurring occurrences. Existing tasks start at Medium with no time. Keep assigned days inside their week. A weekless task stays in Backlog even with a day. Clearing the day clears its time. Store wall-clock time at minute precision. A reminder remains separate and optional. Adding a time alone sends no notification.
- Apply Backlog and planned terminology to navigation, details, editor, empty states, accessibility labels and notification copy. Keep internal identifiers where safe. Use “Planned today” and “Past planned day” in the overview. Passing a time today does not move a task to yesterday's group.
- Sort within each category or overview group and in Backlog by day ascending (undated last), then High to Low, then time ascending (untimed last), then a stable ID. A High task at 17:00 precedes a Medium task at 09:00 on the same day. Keep History newest completion first and preserve manual list order.
- Recompute shortcuts when the editor week changes. In the current week show only valid shortcuts (no Tomorrow on Sunday). Allow both for weekless tasks. Keep the calendar available.
- Offer Never (existing series default), Until date (inclusive local day), or After N occurrences (positive integer including the first). Apply to Daily, Once per week and Choose days, dated or undated. The end date limits the rule, never the task's planned day. Count scheduled slots, not completions, generated rows or weeks. Reject an end before the first slot. Editing one occurrence cannot change the rule. For “This and following” preserve the remaining limit unless the user sets a new one, counted from the split. Preserve history and reconcile future reminders.

**Acceptance.** Upgrade a populated schema 9 database and recover a draft. Verify times and ordering after restart, week changes, Sunday, Backlog and reminder independence. Test N=1 and Mon/Wed/Fri with N=4 ending next Monday. Delete Wednesday and verify no fifth slot appears. Test an inclusive end, split, repeated generation and navigation beyond the end without duplicates or stray reminders.

## 2. Task actions and subtasks

**Status.** Implemented on the feature branch (D-91 to D-98); the Defaults below that the implementation settled differently or added to are recorded in P-39 and are pending owner review. The line "This revises D-53 and AC-TF25/26 where they conflict" is applied in D-91 (the AC-TF26 reopen clause is withdrawn as an agent default, Q1).

**Scope (#10, #11, #13, #14, #15).** Long-press a task or subtask for Clone and Delete. Subtasks also offer Convert to task. Reorder subtasks. Completing a task with unfinished subtasks asks whether to complete them too. Either answer completes the parent. Fully collapse the current-day overview and support the same swipes and holds there as on regular task rows.

**Defaults**

- Use the same actions for task rows across Weekly, Backlog and the overview, including past planned days. Keep a header and count when collapsed, with zero task rows. Reuse existing swipe directions, delete confirmations, series scope and linked-list behavior. Provide accessible equivalents for gestures.
- Long-press the row for its menu. Hold and drag a dedicated handle in the editor to reorder, with Move up/down alternatives. Keep taps, scrolling, text selection, week swipes and subtask swipes distinct. Preserve IDs, checked state, template source, removal Undo, draft recovery and Cancel behavior.
- Clone into an unsaved, open copy with new IDs. Copy content, category, week, planned day/time, priority and unchecked copies of subtasks. Omit series membership, reminders, completion, list links and goal links. A cloned subtask starts unchecked beside its source.
- Convert opens a new task with the subtask title and parent category, week and priority. Default to open and unplanned. Remove the source only on successful Save, atomically with creation. Cancel or failure leaves it intact. Use the saved details view for conversion so unsaved editor changes cannot be lost. Do not silently complete the parent on removal.
- Ask “Complete open subtasks too?” with “Complete all”, “Keep subtasks open” and Cancel. Route all manual paths through this decision, including linked List items. Cancel changes nothing. Both completion choices update History, linked items and reminders once. Keep-open must survive reload, edits to unrelated fields and checking remaining items without rewriting completion time. Reopen reverses only checks caused by completion. Keep last-check auto-completion and explicit uncheck-to-reopen for ordinary cases. This revises D-53 and AC-TF25/26 where they conflict.

**Acceptance.** Exercise both choices and Cancel from swipe, checkbox, overview and linked List. Reopen after restart. Test a recurring clone, failed and cancelled conversion, drag vs menu vs swipe, reorder followed by removal/Undo and process death, collapsed overview and accessible actions.

## 3. Categories, search and visibility

**Status:** implemented on the feature branch (D-99 to D-108, schema v12, P-41; acceptance AC-CS1 to AC-CS55 in [V1_SPEC](V1_SPEC.md)). Verification is recorded in the task audit 2026-12-13-v2-categories-search. The agent defaults are listed in P-42 for owner review.

**Scope (#4, #7, #12, #16).** Enable category management, task search and filters. Persist Show completed and category expansion across closing and reopening the app.

**Defaults**

- Enable Profile → Categories. Seed the six existing categories in their existing order with stable IDs. Support create, rename, reorder and delete. Reject blank or duplicate names and deletion of the last category. Require a replacement before deleting a referenced category. Reassign tasks, series and drafts atomically, preserving history and links. Use the same catalog everywhere, including list scheduling and filtering.
- Search across all weeks and Backlog from either planner tab. Match title, notes and subtask text case-insensitively. Return one result per task with its week or Backlog label. Combine category, priority, completion, week/Backlog and planned-day range filters. Include an undated choice and Clear all. Search stored occurrences without expanding an infinite series. Open normal details and refresh results on return.
- Show completed defaults on. Share it across Weekly and Backlog. Start search with that preference but allow explicit status filters to override it locally. Keep History complete and the overview unfinished-only. Store collapsed categories by stable ID across weeks, separately from the overview. Hiding tasks never changes stored progress.

**Acceptance.** Rename, reorder and reassign a populated category containing a repeat and a draft. Verify restart, new occurrences, selection and counts. Check combined filters, empty results, duplicate text matches, reset, hidden completed tasks and History. Force-stop and relaunch with a collapsed category and completed tasks hidden.

## 4. Goals

**Status.** Implemented and integrated with section 3 (D-109 to D-114, schema v13, P-44; acceptance AC-GO1 to AC-GO19 in [V1_SPEC](V1_SPEC.md)). Verified by host tests and on an Android 16 emulator (in-place v12 to v13 upgrade, walkthrough, all 25 device acceptance classes, again 25 of 25 with 320 tests on the final follow-up F001 build on 2026-12-14; task audit 2026-12-13-v2-goals-integration); spoken TalkBack was not run, and Bulgarian search is host-tested only. The Defaults below that the implementation settled or added to are recorded in P-43 and were accepted by the owner on 2026-12-14, with discard protection for the goal form added (P-43 item 19, delivered in follow-up F001, which also shows link-sheet failures inside the sheet and keeps the Edit goal bar inside the navigation insets). Linking from Goals uses section 3's task search in its own link sheet (D-113), and a "This and following" edit carries a deleted occurrence's goal to the row regenerated on the same date (D-114).
**Scope (#8).** A dedicated Goals screen with measurable progress and task linking.

**Defaults**

- Enter through Profile → Goals to retain the three tabs. Create, edit and delete named goals. Choose either a numeric target with unit and manually updated current value, or a target number of completed linked tasks. Show current, target, progress bar and linked tasks. Require a positive target and nonnegative current value. Cap the bar at 100% while showing actual totals.
- Link or unlink existing tasks from Goals using the task search, or choose a goal in the task editor. Start with one optional goal per task and many tasks per goal. Count distinct completed linked tasks, including individually linked occurrences. Do not implicitly link an entire series. Manual metrics never change on task completion. Deleting a goal only removes its links.

**Acceptance.** With a target of three, complete two linked tasks and verify 2/3. Reopen, unlink, relink and delete a task and verify totals after each change and restart. Include a completed parent with open subtasks. Verify a manual distance goal stays unchanged and deleting it preserves its tasks.

## 5. Manual backup and restore

**Scope (#3).** Export and restore Dayflow data manually, offline.

**Status.** Implemented and integrated with sections 3 and 4 (D-130 to D-149, P-50 to P-54, [BACKUP_FORMAT](BACKUP_FORMAT.md) final version 2; acceptance AC-BR1 to AC-BR22 in [V1_SPEC](V1_SPEC.md)). The format holds all 15 tables, including categories, collapsed categories, goals and the Show completed preference, and restores are safe against writes that started before them (D-147). The owner accepted P-50 to P-54 on 2026-12-14 (F001). Device acceptance: an emulator walkthrough covered the round trip, denied permission and old alarm removal; the 25 existing device classes passed 320 of 320 after reruns on an idle host (one pre-existing DateCalendar test is intermittent, see P-54) and `BackupRestoreAcceptanceTest` passed 4 of 4. Spoken TalkBack, cloud document providers and Bulgarian typing on a device were not performed.

**Defaults**

- Add Profile → Backup and restore using the Android file picker. Export a consistent, versioned snapshot. Include tasks and completion history, categories and order, series and exceptions, reminders and delivery state, lists, templates, subtasks, links, goals, recoverable drafts and visibility preferences. Exclude device permissions and OS alarm handles. Explain file sensitivity and whether it is encrypted.
- Validate format, supported version, integrity and relationships before writing. Preview counts and require explicit confirmation to replace local data. No merge. Keep current data intact on cancellation, invalid input or interrupted writes. Rebuild derived state and reconcile alarms after commit without duplicate deliveries. Distinguish a successful restore with unavailable notifications from a failed import.

**Acceptance.** Round-trip a populated installation into a clean one and an existing one. Compare IDs, values, order, relationships, repeat limits, settings and history after relaunch. Test cancelled, truncated, unsupported, corrupt and dangling-link files, simulated write failure, old alarm removal and denied notification permission. Keep a fixture for future format compatibility tests.
