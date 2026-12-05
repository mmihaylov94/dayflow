# v1 functional specification

This specification makes the [product requirements](PRODUCT_SPEC.md) implementable. Details marked **proposed default** can be changed during review without changing the agreed product scope. The [Milestone 1.1](#milestone-11-trial-readiness) section adds to this specification. Lines marked "Superseded by Milestone 1.1" no longer describe the current app.

## Weekly screen

- Open on the current week on a fresh app launch. Keep the selected week during ordinary navigation to and from the task editor.
- Display an explicit date range including enough year information to distinguish weeks across New Year. At large text sizes the range may wrap only between its two dates, so no date is split. Below it, a relative label names the current, next or last week. *Superseded by Milestone 1.1 (AC-18, D-33): the relative label is removed.*
- Provide previous-week and next-week arrow buttons, labelled "Previous week" and "Next week" for screen readers, and a "This week" button that returns to the current week. *Superseded by Milestone 1.1 (AC-18, D-33): there is no "This week" button; tapping the range away from the current week returns to it.* **Confirmed design target (D-31, header part superseded by D-33):** the centered control row sits above the range; see [DESIGN.md](DESIGN.md#weekly-planner). The redesign is implemented; some device checks are still outstanding (see the task audit).
- **Confirmed (D-13, D-14):** weeks run Monday through Sunday. Determine the current week from the device's local date. A task's assigned week is a calendar date (its Monday), not a timezone-dependent timestamp; changing the timezone or clock never moves a task.
- Group tasks in this order: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.
- **Confirmed (D-28, was P-02):** always show all six category headers. Each shows the category name and a completed/total count for the week ("3/6" means three of six completed), also while collapsed; counts come from stored tasks. Tapping a header collapses or expands it. Without a manual choice, an empty category is collapsed and a category with tasks is expanded, and this follows the contents as they change. Manual choices are kept per week for the app session, through the editor and rotation, and reset on a fresh launch; they are never stored.
- **Proposed default (P-14):** a week without tasks shows one "Nothing planned for this week yet." line; categories have no empty-state rows of their own.
- **Confirmed (D-15):** within each category, show incomplete tasks first, then completed tasks, oldest-created first within each group. Use ID as a stable tie-breaker. The shared ordering is implemented, and the weekly planner screen shows it. *Order inside a category superseded by Milestone 1.1 (AC-22, D-34): unfinished tasks with a deadline first, then unfinished tasks without one, then completed tasks.*
- Each task displays its title and completion control. Distinguish completion with a checked control and text styling, not color alone. Notes are available in the editor; a small indicator can show that notes exist.
- **Confirmed (D-27, supersedes the general Add of D-24):** a plus-only floating button, labelled "Add task" for screen readers, opens a sheet with the six categories in catalog order, each with an icon and name. Choosing one opens the editor with that category in the viewed week; dismissing the sheet (scrim, swipe or Back) creates nothing. Each header also has a plus button, labelled "Add task to {category}", that opens the editor with that category and does not change the header's expansion. Tapping the task body opens its editor; tapping the completion control changes completion only.
- **Confirmed (D-28):** after a save into the viewed week, the task's category expands and the list scrolls so the task is fully visible above the floating button. Saving into another week shows "Saved to {week}." with a Show action, which opens that week, expands the category and reveals the task the same way. The reveal only scrolls: it adds no highlight and does not move screen-reader focus. Collapsing or expanding a header before it happens cancels it.
- **Confirmed (D-30):** swiping a task row from right to left asks to delete it; swiping from left to right toggles completion with no dialog, by the task's latest shown state at release: an incomplete task is completed and a completed task is reopened, as the checkbox does. Only the position at release counts: the row must be dragged past 40% of its width, and speed is ignored, so a short flick or a cancelled drag does nothing. The row always slides back to rest, and a delete request leaves the task listed until storage confirms. While the drag is under way, a trash icon (right), or a checkmark for an incomplete task or a reopen icon for a completed one (left), appears behind the row. Swipes and the checkbox are off while that task has a completion or deletion in progress. **Proposed default (P-15):** the reveal and gesture details.
- A week with no tasks remains usable and offers a clear Add task action.

## Task editor

| Field | Behavior |
| --- | --- |
| Title | Required. Trim outer whitespace; reject an empty or whitespace-only title. |
| Category | Required. Exactly one of the six fixed categories. A new task starts with the category it was created from; a dropdown labelled "Category" lists all six and marks the current one. |
| Notes | Optional plain text, including multiple lines. No formatting, attachments or checklist parsing. |
| Week | Required. Default to the week currently being viewed. Shown compactly as the date range with a "Change" button; Change reveals previous-week and next-week arrows that move the task one week per tap. |

Fields appear in the table's order: title, category, notes, week. *Superseded by Milestone 1.1 (D-34): Due date and Repeat follow Week.* The compact top bar contains only Back and the screen title (New task or Edit task). Cancel and Save share a pinned full-width bottom row and stay reachable above the open keyboard. Back, system Back and Cancel use the same unsaved-changes prompt (D-23, D-31). See the [design guide](DESIGN.md#task-editor).

Confirmed limits (D-11, D-12): title at most 200 and notes at most 10,000 Unicode code points, inclusive, measured by shared validation. The title is counted after trimming; notes are counted as stored. Internal title whitespace, including line breaks, is preserved, and so are notes line breaks. Blank notes are stored as absent. Validation reports all field errors together. A visible symbol can be several code points (a flag counts 2, a family emoji 7).

**Confirmed (D-29):** a failed save brings the first invalid field into view and focuses it, in the order title, category, notes, and keeps everything entered. Each invalid field shows its own error, exposed to screen readers.

**Confirmed (D-27):** every new task starts from a category, through the Add task sheet or a header's plus button, so the editor never opens without one. This supersedes D-24, where the general Add opened the editor with no category and required an explicit selection.

Save validates and persists the whole task before closing. Repeated taps must not create duplicates: the repository creates one new task per create call, so the planner UI prevents duplicate submissions (D-21). On failure, retain entered values and show a retryable error. Cancel does not save. **Confirmed (D-23):** prompt before discarding unsaved changes.

Editing a task retains its ID, creation time and completion state unless the user explicitly changes completion. Moving it to another week removes it from the old week's view and places it in the new one.

**Confirmed (D-30):** the editor of an existing task ends with a red trash button labelled "Delete task"; a new task has none. *Position superseded by Milestone 1.1 (D-34): it is at the end of the form, after Repeat. In v1 it sat directly below the Week field.* It is disabled while a save or delete runs. Confirming deletes the original stored task, whatever the fields now hold, and saves nothing. The editor closes to the viewed week only after storage confirms.

## Completion and deletion

- Completion records a completion timestamp. Reopening clears it.
- Completed tasks remain in their assigned category and week.
- No automatic task movement happens at a day or week boundary.
- **Confirmed (D-16):** deletion physically removes the task from local storage. v1 has no trash or restore screen.
- **Confirmed (D-30):** deleting always asks first, from the editor's trash button or a right-to-left row swipe, with one dialog. It reads exactly "Are you sure you want to delete?", with a Cancel button and a filled Delete button in the app's primary colour. It does not name the task, which supersedes the earlier requirement to name it. Cancel, Back or tapping outside preserves the task, and in the editor every unsaved edit; confirming removes it. v1 has no undo. **Proposed default (P-15 C3):** the list's Retry does nothing while that task's delete is already running; while its completion is running it deletes nothing then and is offered again when the completion finishes, unless the task is gone or a delete of it started meanwhile.
- A failed delete keeps the task and shows an error with Retry, which deletes again without asking again.
- If a storage operation fails, do not show a successful result that was not saved.

## Accessibility and presentation

Use standard Material controls and system theme behavior. Label navigation and completion actions for screen readers. Support large text, readable contrast and long titles without obscuring task controls. The week range and task category must be understandable without color cues. Category headers expose their expanded or collapsed state and speak the count in words, for example "Work Tasks, 3 of 6 completed" or "Fitness, no tasks", without a live region. The week heading speaks the range together with its relative label. *Superseded by AC-18: it speaks the range, then "current week" or the return action.* These are quality requirements, not additional product features.

## Acceptance criteria

| ID | Scenario and expected result |
| --- | --- |
| AC-01 | Fresh launch selects the current local week and shows all six categories. |
| AC-02 | Previous/next controls select adjacent weeks, including year boundaries; current-week control returns correctly. *The "This week" control is superseded by AC-18.* |
| AC-03 | Saving a valid task places it in the selected week and category; restarting retains it. |
| AC-04 | Empty titles, missing categories and over-limit text cannot be saved; entered content remains available to correct. A failed save brings the first invalid field into view and focuses it (D-29). Since D-27 the editor cannot open without a category, so a missing category can only come from a storage rejection. |
| AC-05 | Notes can be absent or multiline and retain their content after editing and reopening. |
| AC-06 | Editing title, category or week updates the same task without creating a duplicate. |
| AC-07 | Completing and reopening persist correctly; completed tasks remain in their week and are visible while their category is expanded. |
| AC-08 | Unfinished tasks remain in an old week after the current week changes. |
| AC-09 | From the editor's trash button and from a right-to-left row swipe, the dialog reads "Are you sure you want to delete?". Canceling (Cancel, Back or tapping outside) preserves the task, and in the editor every unsaved edit. Confirming removes the task, the counts update, and it stays gone after restart. A failed delete keeps the task and offers Retry. In the list, Retry does nothing while that task's delete is already running; while its completion is running, Retry deletes nothing then and is offered again when the completion finishes, unless the task is gone or a delete of it started meanwhile. |
| AC-10 | Create, edit, move, complete, reopen, delete and navigation all work without network access. |
| AC-11 | A failed save keeps the editor contents and provides an error; rapid Save taps produce one task. |
| AC-12 | `[Mon]` in a title remains plain text and does not change task placement or trigger a reminder. |
| AC-13 | Large text and screen-reader labels allow navigating weeks and completing a task. |
| AC-14 | Every week shows six headers with correct completed/total counts, also when collapsed. Empty categories start collapsed and populated ones expanded; manual choices hold per week through the editor, rotation and week changes, and a fresh launch restores the defaults. |
| AC-15 | "Add task" opens the category sheet; choosing a category opens the editor with it in the viewed week, and dismissing creates nothing. A header's plus opens the editor with that category without toggling it. After a save into the viewed week, or Show after saving to another week, the task's category is expanded and the task is fully visible. |
| AC-16 | Releasing a row dragged right to left past 40% of its width opens the delete dialog, the row returns to rest and the task stays listed until deleting succeeds. Dragging left to right past 40% toggles completion with no dialog, by the task's latest shown state: an incomplete task is completed and a completed task is reopened. Its checkbox, position within its category and the header count update once storage confirms. During that drag a checkmark (incomplete) or a reopen icon (completed) shows at the left. A failed swipe completion or reopen keeps the task unchanged and offers Retry. A shorter drag, even a fast flick, does nothing. Vertical scrolling, tapping a row and tapping the checkbox still work. |
| AC-17 | In both editor modes the compact header contains only Back and the screen title. Cancel and Save share the full bottom action row and remain reachable with the keyboard open. Verify the form scrolls clear of the row and all three exit paths protect unsaved changes. |

## Milestone 1.1: Trial readiness

Status: **implemented** (first part of milestone v1.1, D-32 to D-36). The final host run passed (598 tests, 0 failures, lint without errors). On 2026-12-05 emulator acceptance (Android 16 emulator) passed the scenarios recorded in the task audit (`docs/tasks/2026-12-05-deadlines-recurrence/evidence/emulator-acceptance.md`): upgrade in place from a v1 install, cross-week deadline, Saturday series, editing one occurrence, stopping a series, header and overview at 200% text, the editor with the keyboard open, offline restart and a time-zone change. `HeaderSemanticsAcceptanceTest` passed 3 of 3 on the emulator. **Not checked:** spoken TalkBack. The seven UI choices in P-21 are implementation defaults pending owner review. AC-01 and AC-03 to AC-17 stay valid. The exact AC-09 dialog text stays for tasks that do not repeat. Agent choices are in P-17 to P-22.

**Header (D-33).** One pinned row: Previous week, the date range, Next week. There is no "This week" text and no relative label. The arrows move exactly one week. Away from the current week, tapping the range returns to the current local week and a return icon shows inside the same target. On the current week the range has no tap action.

**Deadline (D-34).** Each task may have a due date: a local calendar date, independent of its assigned week. The editor order is Title, Category, Notes, Week, Due date, Repeat, then Delete at the end of the form (U-3). The Due date row offers Today, Tomorrow, Pick date and Clear; a week-only task is saved with the same taps as before. Rows show "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec". Inside a category the order is unfinished with a deadline (earliest first), unfinished without one, then completed; ties go by creation time, then ID.

**Due overview (D-35).** The current week's list starts with "Due today" (only when unfinished tasks are due today; up to 3 shown, "Show all N" expands inline) and a collapsed "Overdue (N)" row. Empty sections are hidden, and other weeks show none. Deadlines are read across all assigned weeks, so a task assigned to next week and due today appears in the overview and in next week's category, and does not change this week's counts. When the overview appears or grows while the list is at the top, the list stays at the top so the overview is visible; a list the user has scrolled keeps its position.

**Recurrence (D-36).** Repeat offers None, Daily and Weekly. Each occurrence is its own task, placed in the week containing its due date. Edits and deletes that could affect later occurrences offer "This occurrence" and "This and following". A split series is a chain of pieces; "This and following" reaches every later piece (see the [data model](DATA_MODEL.md#task-series)).

| ID | Scenario and expected result |
| --- | --- |
| AC-18 | The header is one row: Previous, range, Next, with no "This week" text and no relative label. The arrows move one week, including 28 Dec 2026 – 3 Jan 2027. On another week, tapping the range selects the current week and the return icon shows. On the current week the range has no click action. At 200% text the range breaks only after the dash. Every target is at least 48 dp. The spoken name is the range plus "current week", or "Return to current week" when away. Supersedes the AC-02 "This week" control and the relative-label part of the spoken heading. |
| AC-19 | A v1 database with tasks (incomplete, completed, notes absent and present) upgrades to v2 with every field unchanged and no due date or series. Nothing is wiped. |
| AC-20 | The editor has a Due date row (Today, Tomorrow, Pick date, Clear). Save stores the local date. A week-only task saves with the same taps as before. Changing the week keeps the due date and the reverse. |
| AC-21 | Dated rows show "Due today", "Due {EEE d MMM}" (year added when it differs from today's) or "Overdue · {d MMM}". A completed task never shows "Overdue"; a past due date shows the plain label (C-4). |
| AC-22 | Order inside a category: unfinished with a deadline (earliest first), unfinished without one, then completed in creation order. Ties go by `createdAt`, then ID. Category order and counts are unchanged. Supersedes D-15 inside a category. |
| AC-23 | Current week: "Due today" appears only with at least one unfinished task due today and shows at most 3 rows, then "Show all N" expands inline. "Overdue (N)" starts collapsed. Both are hidden when empty and absent on other weeks. |
| AC-24 | A task assigned to next week and due today appears in the overview and in next week's category; this week's counts are unchanged. Completing it from the overview updates both after one storage call. Editing from the overview returns to the browsed week. Saving such an edit without changing the week closes quietly. "Saved to…" appears only for a new task, or when the week changed to one other than the browsed week. |
| AC-25 | Local midnight, resume and a time-zone change recompute today, the overview, labels and the return icon, and run generation. A view on the old current week follows to the new one only when no editor, dialog or sheet is open. No task's week or deadline changes. |
| AC-26 | Repeat offers None, Daily and Weekly. Without a due date, choosing one asks for the first due date; cancelling leaves Repeat at None. The rule shows in words before Save ("Repeats every Saturday", "Repeats daily"). |
| AC-27 | Occurrences are separate tasks with their own deadline and completion, placed in the week of their due date. Completing a Saturday occurrence on Sunday leaves exactly one occurrence on the next Saturday. A weekly series anchored Sat 26 Dec 2026, prepared with today = 27 Dec 2026, puts one occurrence in the week of 28 Dec 2026, due 2 Jan 2027. A series across 28 Mar 2027 keeps one occurrence per Saturday. |
| AC-28 | Editing an occurrence's title, category, notes, due date or repeat asks for the scope. "This occurrence" changes only that row. "This and following" changes it and later unfinished occurrences, including individually changed ones and those in later pieces of a split chain (U-2); earlier ones and completed ones are untouched. A week-only change asks nothing. A Repeat change offers only "This and following". Changing the due date from Saturday to Sunday with "This and following" leaves exactly one row for this occurrence, and every later generated occurrence is a Sunday. |
| AC-29 | Deleting an occurrence (editor or swipe) offers both scopes and the confirm button names the scope. Stopping a series (Repeat None, "This and following") keeps this occurrence and all earlier and completed ones. Reopening the kept occurrence shows Repeat None and saving it asks no scope question. |
| AC-30 | Repeated browsing, relaunch, a retried save and completion toggles never create a second row for the same series and date, and an early-completed occurrence is not duplicated by a rename-only split. Generation stops at the horizon. After an absence only missed occurrences in the last 7 days are created (U-1). If generation fails, the week and the due list still load and the next trigger retries. |
| AC-31 | All new flows work offline and survive a restart. |

Not part of this part of the milestone: Inbox, unfinished-task review, completion history and one reminder per task (follow-ups); notifications; recurrence rules other than daily and weekly.

## Release boundary

v1 is ready when the acceptance criteria pass on Android, local persistence is verified on a device or emulator, and the user has reviewed the weekly workflow. No backend, web or AI feature is needed to meet this boundary. Milestone 1.1 is complete only after its follow-ups are delivered, and the owner's one-week trial follows the milestone. This part's emulator acceptance is recorded above; owner review of the P-21 defaults and a spoken TalkBack check remain.
