Everything below is a read-only proposal. I edited nothing. Old strings are copied from the worktree files as read, so each should match once. "OLD" and "NEW" blocks are exact text.

**Open items to settle before applying** (details are in the inconsistencies section):
- `017-test-writer-b2-result.md` records a focus defect: a refused Save opens More but does not focus Week or the weekday chips. The patches below mark AC-TF17's focus part as a known open defect. Drop that sentence if it is fixed before you apply.
- Device walk 1 recorded F1 (the header range wraps inside the year at 360 dp and 200% text) and F2 (subtask rows still render as full outlined fields). The current code still shows F2 (`OutlinedTextField` at `ChecklistEditorSection.kt:188`). The patches point to the audit for their outcome and do not claim a fix.

---

## 1. `docs/DESIGN.md` (owner prose in "Current design reference" untouched)

**Edit 1.1: add the owner-decision note and status before the baseline section.**

OLD:
```
## Android implementation baseline

The sections below describe the shipped baseline,
```
NEW:
```
### Owner decisions and implementation status (2026-12-07)

The owner's answers during the task-flows work refine the reference above without changing its text.

- **Q1.** The Profile card shows "Dayflow user" with a generic avatar. Nothing is stored and there is no settings screen.
- **Q2.** The editor draft survives system kill and force-stop (local storage, D-66).
- **Q3.** Same-month week ranges have no spaces around the dash ("Dec 7–13, 2026"). Cross-month and cross-year ranges keep the platform spacing (D-62).
- **Q4 (2026-12-07):** a Daily or Choose-days repeat created, restarted or re-enabled in the current week starts on the first selected day from today on. The prototype's 'three in that week' holds for a future week.

**Task flows implementation status.** Implemented in `commonMain` and `androidMain` (D-59 to D-68, schema v7; task audit `docs/tasks/2026-12-07-task-flows/`). Checked so far: host tests, and one en-US walk on an Android 16 emulator at 411 dp, with a dark 360 dp, 200% text pass (screenshots and notes in the audit's `evidence/`). That pass recorded two findings, F1 (header range wrapping) and F2 (subtask row density); their outcome is in the audit. **Not checked:** spoken TalkBack (deferred by the owner), API 26 and 32, en-GB on a device, the template sheet, a reminder tap and the Saturday relocation on a device. Layout choices that differ from the prototype are implementation defaults pending owner review (P-34). Where the baseline sections below conflict with the reference above, the reference governs; rows marked "Superseded" record the old layout.

## Android implementation baseline

The sections below describe the shipped baseline,
```

**Edit 1.2: Navigation, Checklists and deadlines status paragraph.**

OLD: `Spoken TalkBack is deferred. Where this guide still describes the shortcut row, trips or three list kinds, this paragraph and the Navigation section take precedence.`

NEW: `Spoken TalkBack is deferred. Where this guide still describes the shortcut row, trips or three list kinds, this paragraph and the Navigation section take precedence, except where the task flows (D-59 to D-68) supersede them.`

**Edit 1.3: week header row.**

OLD: `| Week header · I2 Damson (compact, D-33) | A full-width plum surface extends`

NEW: `| Week header · I2 Damson (compact, D-33) | *Superseded by the task flows (D-60, D-61): no Profile button, no return pill or icon; the range and caption are one button that opens the week picker on every week.* A full-width plum surface extends`

**Edit 1.4: bottom bar row.**

OLD: `| Bottom bar (D-49, P-33) | A Material 3 navigation bar on Weekly and Inbox only,`

NEW: `| Bottom bar (D-49, P-33) | *Superseded by D-60: the bar is Inbox, Weekly and Profile, all enabled, and Profile is a page.* A Material 3 navigation bar on Weekly and Inbox only,`

**Edit 1.5: task row opens details.**

OLD: `The checkbox toggles completion and the task body opens the editor.`

NEW: `The checkbox toggles completion and the task body opens the task details (D-64; it opened the editor in the baseline).`

**Edit 1.6: range tap.**

OLD: `Tapping the range from any other week returns to it.`

NEW: `Tapping the range opens the week picker on every week (D-61; the baseline returned to the current week).`

**Edit 1.7: category order.**

OLD: `Keep the six categories in catalog order: Work Tasks, Personal Development, Events, Shopping, Random and Fitness. Use the corresponding outline briefcase, leaf, calendar, cart, sparkle and dumbbell from the original Iris row reference.`

NEW: `Keep the six categories in this order: Work Tasks, Personal Development, Fitness, Events, Shopping, Random (D-63; the baseline put Fitness last). Use the corresponding outline briefcase, leaf, dumbbell, calendar, cart and sparkle from the original Iris row reference.`

**Edit 1.8: editor form row.**

OLD: `| Scrollable form | Use the Iris content surface.`

NEW: `| Scrollable form | *Superseded by the task flows (D-65, D-67): only Title, Category and Notes/Subtasks show by default. More holds Week (opened through the week picker), Due date, Repeat and Reminder, and Delete is a text button inside More. A repeat takes no first-date picker.* Use the Iris content surface.`

**Edit 1.9: Navigation section status.**

OLD: `Status: implemented; the placement is a P-33 default pending owner review.`

NEW: `Status: **superseded by the task flows (D-60, D-61, D-64).** The Profile button and menu, the disabled "Unavailable" slot and the Back targets below are replaced by the Profile tab and page in the reference above. Back from Lists, History and Review goes to Profile, Back from Profile returns to the last tab, and a notification tap opens the task's details. The "Selected week" row still applies. The rest of this section records the baseline.`

**Edit 1.10: Inbox row.**

OLD: `with the Profile button at the start and the bottom bar below.`

NEW: `with the bottom bar below (the Profile button was removed, D-60).`

**Edit 1.11: checklist editor block.**

OLD: `**Checklist mode and deadline conflicts (D-52 to D-55, P-33).** Notes | Checklist is a segmented choice in the Notes slot.`

NEW: `**Checklist mode and deadline conflicts (D-52 to D-55, P-33).** *The checklist editor in the list below is superseded by D-65: inline subtask rows with one trailing empty row, templates copied on create only, no "Will attach" list and ticks on the details page. The deadline-conflict text still applies, except that a repeat has no first-date picker.* Notes | Checklist is a segmented choice in the Notes slot.`

**Edit 1.12: Lists Back target.**

OLD: `and from the overview to the tab the Profile menu was opened from, on the same week.`

NEW: `and from the overview to Profile (D-60; the baseline returned to the tab the Profile menu was opened from), on the same week.`

**Edit 1.13: Delete row.**

OLD: `| Delete | The editor trash and a right-to-left row swipe open the same dialog:`

NEW: `| Delete | The editor's "Delete task" text button inside More (D-65; a trash icon in the baseline) and a right-to-left row swipe open the same dialog:`

**Edit 1.14: accessibility sentence.**

OLD: `Read the date range with "current week", or with the return action away from the current week.`

NEW: `Read the date range with its relative caption (when shown) and "choose week" (D-61).`

**Edit 1.15: verification item 9.**

OLD:
```
Device verification: see the task audit; spoken TalkBack remains deferred.

The [v1 acceptance criteria]
```
NEW:
```
Device verification: see the task audit; spoken TalkBack remains deferred.

9. Task flows (D-59 to D-68): compare each changed flow with the prototype's phone canvas at a matching width, in en-US and en-GB. Check the week picker (December 2026 weeks 49–53, January 2027), Profile and its Back paths, the keyboard rules, inline subtasks with real IME composition, details, More, Choose days, the Friday change, draft restore after `am kill` and force-stop, and a reminder tap over an editor. Include 360 dp, 200% text, dark theme and the keyboard open. Recorded in the task audit: one en-US walk on an Android 16 emulator. Not yet run: API 26 and 32, en-GB on a device and spoken TalkBack (deferred).

The [v1 acceptance criteria]
```

---

## 2. `docs/V1_SPEC.md`

**Edit 2.1: category order.**

OLD: `- Group tasks in this order: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.`

NEW: `- Group tasks in this order: Work Tasks, Personal Development, Fitness, Events, Shopping, Random. *Changed by the task flows (D-63, AC-TF12); it was Events, Shopping, Random, Fitness.*`

**Edit 2.2: task body opens details.**

OLD: `Tapping the task body opens its editor; tapping the completion control changes completion only.`

NEW: `Tapping the task body opens its details page (D-64, AC-TF15; it opened the editor before the task flows); tapping the completion control changes completion only.`

**Edit 2.3: Week field row.**

OLD: `Change reveals previous-week and next-week arrows that move the task one week per tap. |`

NEW: `Change reveals previous-week and next-week arrows that move the task one week per tap. *Superseded by the task flows (D-61, D-65, AC-TF6, AC-TF16): Week is in More and opens the week picker.* |`

**Edit 2.4: delete button.**

OLD: `the editor of an existing task ends with a red trash button labelled "Delete task"; a new task has none.`

NEW: `the editor of an existing task ends with a red trash button labelled "Delete task"; a new task has none. *Since D-65 it is an error-coloured text button inside More.*`

**Edits 2.5 to 2.16: mark superseded acceptance criteria (prefix inserts).**

| # | OLD | NEW |
|---|---|---|
| 2.5 | `\| AC-18 \| *The relative-label removal` | `\| AC-18 \| *Superseded by AC-TF1 and AC-TF2 (D-61): the range opens the week picker on every week; the return icon and the Profile button are gone.* *The relative-label removal` |
| 2.6 | `\| AC-26 \| Repeat offers None, Daily and Weekly.` | `\| AC-26 \| *Superseded by AC-TF27 and AC-TF28 (D-67): a repeat needs a week, has an optional deadline, offers Once per week or Choose days and asks for no first due date.* Repeat offers None, Daily and Weekly.` |
| 2.7 | `\| AC-32 \| On Android 8.0 (API 26) and later,` | `\| AC-32 \| *The repeat's first-date picker is removed (D-67); the Due date picker is unchanged.* On Android 8.0 (API 26) and later,` |
| 2.8 | `\| AC-33 \| Restarting a stopped series` | `\| AC-33 \| *The "first due date" wording is superseded by D-67: a restart takes its week and optional deadline from the editor.* Restarting a stopped series` |
| 2.9 | `\| AC-78 (D-01, AC-01) \| A cold launch` | `\| AC-78 (D-01, AC-01) \| *The disabled third slot is superseded by AC-TF9 (D-60).* A cold launch` |
| 2.10 | `\| AC-80 \| The Profile icon ("Profile") on Weekly and Inbox opens exactly:` | `\| AC-80 \| *Superseded by AC-TF9 to AC-TF11 (D-60): Profile is a tab and a page.* The Profile icon ("Profile") on Weekly and Inbox opens exactly:` |
| 2.11 | `\| AC-81 \| Back from Lists, History or Review returns to the tab they were opened from` | `\| AC-81 \| *Superseded by AC-TF10 (D-60): they return to Profile.* Back from Lists, History or Review returns to the tab they were opened from` |
| 2.12 | `\| AC-83 (amends AC-18) \| "Current week"` | `\| AC-83 (amends AC-18) \| *The tap-to-return and accessible-name parts are superseded by AC-TF1 and AC-TF2 (D-61).* "Current week"` |
| 2.13 | `\| AC-87 \| Notes \\| Checklist sits in the Notes slot.` | `\| AC-87 \| *The template, "Will attach" and toggle parts are superseded by AC-TF18 and AC-TF19 (D-65).* Notes \\| Checklist sits in the Notes slot.` |
| 2.14 | `\| AC-90 \| Ticks in an existing task's editor are stored without Save` | `\| AC-90 \| *Superseded by AC-TF15 (D-65): ticks are made on the details page; the editor has none.* Ticks in an existing task's editor are stored without Save` |
| 2.15 | `\| AC-96 \| For a task with a week, the due-date and first-repeat pickers allow only that week.` | `\| AC-96 \| *The first-repeat picker is removed (D-67).* For a task with a week, the due-date and first-repeat pickers allow only that week.` |
| 2.16 | `\| AC-106 (device) \| At 360 dp, 200% text, dark mode, and landscape with the keyboard open: Weekly, Inbox, the Profile menu,` | `\| AC-106 (device) \| *The Profile menu is now the Profile page (D-60).* At 360 dp, 200% text, dark mode, and landscape with the keyboard open: Weekly, Inbox, the Profile menu,` |

In the table cells above, `\|` is a literal pipe in the file's table syntax. In 2.13 the existing text has `Notes \| Checklist`, so write it with the backslash exactly as in the file. If the apply tool treats the cell text as raw text, drop the backslash I used to show table pipes in the OLD and NEW columns, but keep the file's own `\|` inside "Notes \| Checklist".

**Edit 2.17: new subsection before "Release boundary".**

OLD:
```
Device-test results (AC-78, AC-80, AC-102, AC-106, AC-108): see the task audit.

## Release boundary
```
NEW:
```
Device-test results (AC-78, AC-80, AC-102, AC-106, AC-108): see the task audit.

### Task flows part (AC-TF1 to AC-TF37)

Status: **implemented** (D-59 to D-68, P-34; schema v7), an owner-requested change designed in the [interactive prototype](task-flow-prototype.html) and [DESIGN.md](DESIGN.md#current-design-reference). Check types: H host test, D device acceptance test (`androidDeviceTest`, run manually, not by CI), M manual device check. Results are in the task audit `docs/tasks/2026-12-07-task-flows/`: host tests cover the H items, the D classes ran on an emulator, and one en-US walk on an Android 16 emulator covered the header, picker, Profile, keyboard rules, subtask typing, details, More, Choose days, the Friday change and draft restore after `am kill` and force-stop. **Not run:** spoken TalkBack (deferred by the owner), API 26 and 32 and en-GB on a device (AC-TF4, a device upgrade from v6), and on a device the template sheet, a reminder tap, the Saturday relocation and Inbox creation. **Known open at the freeze:** two `EditorFocusAcceptanceTest` tests fail because a refused Save opens More but does not move focus to Week or the weekday chips (AC-TF17, D part). **Pending owner review:** the P-34 defaults. AC-01 and AC-03 to AC-17 stay valid. Not included: the prototype's desktop rail, device frame, sample data and simulated permissions, a Today screen, accounts, networking and category management.

| ID | Scenario and expected result |
| --- | --- |
| AC-TF1 (H, M) | On every week the range and its relative caption are one fully rounded button (click label "Choose week") that opens the week picker. The header has no calendar icon, return icon or Profile button. The chevrons step exactly one week, including 28 Dec 2026 to 4 Jan 2027. |
| AC-TF2 (H) | "Current week", "Next week" and "Previous week" show only for 0, +1 and −1 weeks, also across 2026 to 2027. The accessible name is "{spoken range}[, {caption}], choose week". |
| AC-TF3 (H, Robolectric SDK 36) | en-US gives "Dec 7–13, 2026" and en-GB "7–13 Dec 2026": no spaces around the dash, same-month ranges only (D-62). Cross-month en-US reads "Sep 28 – Oct 4, 2026"; cross-year reads "Dec 28, 2026 – Jan 3, 2027" (en-GB "28 Dec 2026 – 3 Jan 2027"). Platform spacing and abbreviations are kept (the host ICU writes en-GB cross-month as "28 Sept – 4 Oct 2026"). The spoken form is "December 7 to 13, 2026" or "7 to 13 December 2026" and has no dash. The display form can break only after the dash. A default time zone of Pacific/Kiritimati or Pacific/Pago_Pago moves no date. |
| AC-TF4 (M) | Header, editor Week field, Review headings, chooser sheet and snackbars ("Saved to…", "Moved…") show the locale range under en-US and en-GB on API 26 and 36. |
| AC-TF5 (H) | ISO week numbers are correct: December 2026 rows are weeks 49–53; week 53 (28 Dec 2026 to 3 Jan 2027) shows 1–3 Jan muted; January 2027 starts with the week-53 row and week 1 begins 4 Jan; Next week from week 53 is 4 Jan 2027. 2020 has 53 weeks and 2021 has 52. |
| AC-TF6 (H) | The picker is a Monday-first month calendar. It opens on the viewed week (Browse) or the assigned week (editor; the current week for an Inbox task). Month arrows change only the displayed month. This week and Next week select. Tapping any day of a row, including adjacent-month days, selects that row's Monday. "Show week" navigates; "Use week" updates only the draft. Cancel or Back keeps the original week. |
| AC-TF7 (D) | Each picker row is one node with role Button, a selected state and a name with the week number and range ("Week 53, December 28, 2026 to January 3, 2027"). Muted dates are not separate targets. |
| AC-TF8 (H) | The editor picker offers Move to Inbox only when the task can move. Inbox Schedule, Review Move and list scheduling keep `WeekChooserSheet` with its arrows. |
| AC-TF9 (H) | The bar is Inbox, Weekly, Profile, all enabled. Profile is a page with the bar and no FAB. The viewed week is unchanged after Weekly, Profile, Lists, Back, Back, and likewise for History and Review. |
| AC-TF10 (H) | Back from Lists, History or Review returns to Profile. Back from Profile returns to the last of Weekly and Inbox. Back from Inbox returns to Weekly. An open picker closes first. |
| AC-TF11 (D, M) | Profile shows an avatar and "Dayflow user" (Q1), enabled Lists, Completion history and Review rows with chevrons, and Categories, Profile settings and Log out disabled in appearance and semantics with no click action. Log out sits at the bottom. No `INTERNET` permission is added. |
| AC-TF12 (H) | Category order is Work Tasks, Personal Development, Fitness, Events, Shopping, Random in Weekly, the category sheet and the editor dropdown. All six stored IDs round-trip unchanged. |
| AC-TF13 (H) | The FAB opens the category sheet. A category's plus opens the editor directly. Weekly creation defaults to the viewed week; Inbox creation has no week. |
| AC-TF14 (M), AC-TF14a (D, M) | Title is focused and the keyboard opens after FAB then category, after a category's plus, and when a new-task draft is restored. Edit task from details, and a restored edit draft, open with nothing focused and the keyboard closed. |
| AC-TF15 (H), AC-TF15a (H) | A row tap opens details from Weekly, the due overview, Inbox, History and Lists "Open task". Details show notes, or "Subtasks n of m" with progress and tappable items; a tick persists at once. Saving from details returns to the updated details. Back returns to the origin and its week. When the save moves the row to another week, details show the new week and "Saved to {range}" offers Show. |
| AC-TF16 (H, M) | A new or edit editor shows Title, Category and Notes/Subtasks with More collapsed. More holds Week, Due date, Repeat, Reminder and, for an existing task, "Delete task". Cancel and Save are one full-width pinned row that stays visible with the keyboard open at 360 dp and 200% text. |
| AC-TF17 (H, D) | A Save that fails on week, weekdays, due date or reminder while More is collapsed expands More and requests focus on that control. Validation order: title, category, repeat needs a week, at least one weekday, deadline within the week, reminder in the future, reminder window. *The focus request on non-text controls is a known open defect (see Status).* |
| AC-TF18 (H) | Only a new task offers "Use a checklist template". All or selected items are copied into rows with new IDs and more rows can be typed. Later template edits or deletion never change the task. |
| AC-TF19 (H) | An existing subtask task shows its rows with no template control, "Will attach" or plus button. |
| AC-TF20 (D, M) | The first nonblank character in the trailing row appends exactly one empty row. Focus and caret stay in the typed row and IME composition is not interrupted. Next moves to the following row. Clearing a row adds none. |
| AC-TF21 (H) | Save stores trimmed nonblank rows in order. Retained IDs keep `checkedAt` and `checkedByCompletion`. A cleared row is deleted. Cancel or Discard leaves the stored task and items unchanged. |
| AC-TF22 (H) | Switching Notes and Subtasks keeps both drafts. Saving with content in the hidden mode asks "Remove the notes?" or "Remove the checklist?" first (D-54). |
| AC-TF23 (H, M) | Typing autosaves the draft (400 ms debounce, written at once on app stop). After `am kill` in the background and after force-stop, relaunch reopens the editor with the same fields, rows, More state, target task, return context and viewed week. A draft whose task was deleted is dropped. Save and Discard clear it. |
| AC-TF23a (H, test dispatcher) | A debounced write pending at Save or Discard never recreates the draft. `flushDraft()` with no editor writes nothing. A crash between the task write and the clear (task and draft both present) drops the draft on restore, and a new task is never created twice. Concurrent `save` and `clear` calls are serialised. |
| AC-TF23b (H) | Every `editor_return` value restores its destination and viewed week. Edit-from-details returns to details, then Back returns to its origin. A deleted list falls back to the Lists overview; a missing target drops the draft. |
| AC-TF23c (H) | A reminder tap that arrives before the draft has loaded is handled after the restore. A tap for another task while an editor has unsaved changes, or a restored editor, asks "Discard changes?"; Discard opens that task's details. |
| AC-TF24 (H) | Ticking the last subtask on the details page completes the task: History lists it, the linked List item is checked and the reminder is cancelled. Unticking any item reopens it. |
| AC-TF25 (H) | Manual completion ticks the outstanding items, flagged. Manual reopen unticks exactly those. When the last tick completed the task, a manual reopen makes that last item actionable again and keeps earlier ticks. |
| AC-TF26 (H) | Removing rows so every remaining row is checked never completes the task. Saving an unchecked row into a completed task reopens it. |
| AC-TF27 (H), AC-TF27a (D), AC-TF27b (H) | A repeat without a week is rejected (field WEEK). Choose days with no day is rejected (WEEKDAYS). A repeat with no deadline saves. Each weekday chip is toggleable, with the full weekday name and a selected state. `describeRepeat(schedule, deadline?)` gives "Every day", "Once per week" or "Weekly · Mon, Wed, Fri" with locale weekday names and works without a deadline. |
| AC-TF28 (H, M) | Clock Mon 7 Dec 2026: an undated Mon/Wed/Fri task in that week has exactly three rows (Mon 7, Wed 9, Fri 11) with no deadline and distinct occurrence dates. Each completes independently with its own checklist copy. None shows in the due overview, Overdue or Inbox. Rows read "Scheduled Mon", and details read "Weekly · Mon, Wed, Fri · This occurrence: Mon". |
| AC-TF28b (H) | Undated, Q4. Clock Thu 10 Dec: Mon/Wed/Fri in the current week gives one row, Fri 11 (the edited task), and no 7 or 9 Dec row ever appears, including after `prepareOccurrences`, a repository restart or browsing back; the week of 14 Dec gets Mon, Wed and Fri. Daily created Thu 10 Dec gives Thu to Sun. Clock Sat 12 Dec: Mon/Wed/Fri moves the edited row to Mon 14 Dec with "Saved to {Dec 14–20, 2026}" and Show. The same task assigned to the week of 14 Dec gives all three rows. |
| AC-TF28c (H) | Dated Choose days. Clock Mon 7 Dec, Mon/Wed/Fri due Fri 11: rows Mon 7 (due 7), Wed 9 (due 9) and Fri 11 (due 11); each later week's rows are due on their own day. Clock Sat 12 Dec, due Fri 11: the edited row moves to Fri 18, due Fri 18 with its reminder +7 days, and Mon 14 and Wed 16 are generated. With the deadline on an unselected day (Mon/Wed/Fri, due Sun 13, clock Mon 7) the offset is +2 from Friday, so later rows are due Wed, Fri and Sun of their own week; no generated deadline falls before its occurrence or leaves its week. |
| AC-TF28d (H) | Restart and re-enable. Re-enabling Mon/Wed/Fri on a stopped Wednesday with the clock on Monday of that week starts on Wednesday or later, with no Monday row and no duplicate. Adding a repeat to a task whose week is entirely before today moves it to the first slot from today on, with deadline and reminder shifted by whole weeks (P-34). |
| AC-TF28e (H, P-34) | The edited row keeps a user-entered deadline earlier than its slot. Clock Thu 10 Dec, Daily due Tue 8: the row is on Thu 10, due Tue 8 (Overdue); generated Fri to Sun are each due on their own day. Mon/Wed/Fri due Tue 8: the row is on Fri 11, due Tue 8; next week's rows are due Tue 15, Thu 17 and Sat 19. |
| AC-TF29 (H) | Revisiting a week, calling `prepareOccurrences` again, restarting the repository and browsing two weeks ahead add exactly one row per slot per week and never duplicate `(series_id, occurrence_date)`. |
| AC-TF30 (H), AC-TF30a (H) | With Mon/Wed/Fri, Monday completed and Wednesday unfinished, changing Friday to Tue/Thu or renaming it with "This and following" leaves Monday and Wednesday unchanged. The old series ends Thursday, the new piece starts at Friday's chain position and there is no second Friday. When no new slot is left in the draft's week (Friday to Tue/Thu), the row moves to Tue 15 Dec with its week, deadline and reminder moved by whole weeks; earlier rows are untouched. Stopping on Friday keeps Monday and Wednesday, and Friday stays the last occurrence. The today floor never applies to a split. A dated Once-per-week split that moves the deadline from Fri to Wed re-anchors on Wed as in v6. A Friday split that changes the week to the following week generates nothing between Friday and that week. |
| AC-TF31 (H) | "This occurrence" edits change only that row. A rule change offers only "This and following". |
| AC-TF32 (H) | Re-enabling a repeat on a stopped occurrence does not relink completed history before its chain position and does not duplicate rows. |
| AC-TF33 (H) | Daily, dated or undated: every day from F, so seven for a future week and today through Sunday in the current week, each due on its own day when dated. Once per week, dated: rows 7 days apart with the deadline on the anchor weekday, as in v6. Once per week, undated: one undated row per week on the anchor weekday, with no "Scheduled" label. |
| AC-TF34 (H) | A dated series keeps its reminder offset from the deadline (±6 days). An undated series with a reminder gives each occurrence the same offset from its occurrence date (±6 days, checked against the row's slot at write time) and the reconciler schedules each row. |
| AC-TF35 (H) | A v6 database migrates to v7 with every row and column of `tasks`, `task_series`, `task_checklist_items`, `series_checklist_items`, `lists` and `list_items` preserved. Every series gets `due_offset_days = 0` and `weekdays` NULL, the draft tables are empty, and generation after migration matches v6. The full 1 to 7 chain validates against the exported schemas. A device upgrade from an installed v6 build is not yet run. |
| AC-TF36 (H) | The existing behaviour in AC-18 to AC-109 not marked superseded still passes: due overview, Overdue, compact weekday labels, week-bounded deadlines, Monday-first pickers, swipes, delete confirmations, Retry, Show feedback, Inbox scheduling, deadline conflicts with reminder shifts, grouped History, linked List completion and selective import. |
| AC-TF37 (M) | The flows above are walked through their normal entry points on a device, with screenshots compared against the prototype at a matching width (partly done, see Status). |
| AC-TF38 | No `INTERNET` permission is added and every new flow works offline. |

## Release boundary
```

**Edit 2.18: release boundary.**

OLD: `Remaining: owner review of the P-21, P-26, P-31 and P-33 defaults and of task decisions C-1 and C-4, and a spoken TalkBack check (deferred).`

NEW: `The task flows (AC-TF1 to AC-TF38) are a third owner-requested change, implemented from the interactive prototype; verification is recorded in the task audit. Remaining: owner review of the P-21, P-26, P-31, P-33 and P-34 defaults and of task decisions C-1 and C-4, device checks on API 26 and 32 and en-GB for the task flows, and a spoken TalkBack check (deferred).`

---

## 3. `docs/DECISIONS.md`

**Edit 3.1: new decision rows after D-58.**

OLD: `Owner prompt 001. Supersedes the Show limitation in P-31 (11). Implemented. |`

NEW:
```
Owner prompt 001. Supersedes the Show limitation in P-31 (11). Implemented. |
| D-59 | Design source. The interactive prototype `docs/task-flow-prototype.html` is the design reference for Android: layout, copy, control states, navigation and interactions come from its phone canvas. Design changes are made there first, reviewed by the owner, then written into DESIGN.md and implemented in native Compose. The prototype's desktop rail, device frame, sample data, storage simulation and reset button are design-tool only. DESIGN.md's "Current design reference" governs changed flows; its baseline sections govern the rest. | Owner request 2026-12-07 (task `docs/tasks/2026-12-07-task-flows/`). Layout choices that differ from the prototype are P-34. |
| D-60 | Navigation and Profile. The bottom bar is Inbox, Weekly and Profile, all enabled. Profile is a full page (the bar, no FAB): a card with an avatar and "Dayflow user" (nothing stored, no settings screen), enabled outlined rows Lists, Completion history and Review unfinished tasks, then Categories and Profile settings disabled visually and semantically, and a disabled Log out pinned at the bottom. Back from Lists, History and Review goes to Profile; Back from Profile returns to the last of Weekly and Inbox; Inbox Back goes to Weekly. The viewed week survives all of it. The Profile menu, the disabled third slot and the header Profile button are removed. | Owner request and answer Q1 (2026-12-07). Supersedes D-49 in part. Implemented. |
| D-61 | Week picker. On every week the range and its relative caption are one fully rounded button that opens a Monday-first month calendar with ISO week numbers, month arrows, This week and Next week. Each Monday to Sunday row, including adjacent-month days, is one target. Browse ends with "Show week", the editor with "Use week" plus Move to Inbox when the task can move; Cancel or Back keeps the original. The return icon and return-to-current action are removed, the accessible name is "{range}[, {caption}], choose week", and the editor's inline week arrows are gone. The Inbox Schedule, Review Move and list-scheduling chooser sheets are unchanged. | Owner request. Amends D-33 and supersedes the tap-to-return of D-50. Implemented; the picker is a bottom sheet (P-34). |
| D-62 | Locale week ranges. Every week range (header, editor Week, Review, chooser, snackbars, picker, details, Lists) comes from the platform ICU interval formatter in the device locale: en-US "Dec 7–13, 2026", en-GB "7–13 Dec 2026". `App` provides one `WeekRangeFormat` and there is no English fallback in production. Same-month ranges have no spaces around the dash; cross-month and cross-year ranges keep the platform spacing. The spoken form uses "to" and the display form breaks only after the dash. Other dates keep their fixed English formats. | Owner request and answer Q3 (2026-12-07). Implemented; host-tested on the Robolectric ICU (SDK 36) only, device checks on API 26 and 32 pending. Mixed formats are P-34. |
| D-63 | Category display order: Work Tasks, Personal Development, Fitness, Events, Shopping, Random, in Weekly, the category sheet, the editor and details. Stored IDs are unchanged and the enum ordinal is not persisted. | Owner request. Replaces the earlier order (Fitness last). Implemented. |
| D-64 | Task details. A row tap from Weekly, the due overview, Inbox, History or Lists "Open task" opens a compact details page: category, title, "{range} · Due {date}" or "Inbox", the recurrence line, the reminder, and notes or "Subtasks n of m" with a progress meter and tappable items. A tick persists at once and completes or reopens through the normal path (D-53); a completed task shows "Task completed". The full-width Edit task button opens the editor with nothing focused and the keyboard closed. Saving returns to the updated details, and when the save moves the row to another week the details show it with "Saved to {range}" and Show. Back returns to the origin and its week. A reminder tap opens the details, not the editor; over an editor with unsaved changes or a restored draft it asks "Discard changes?". A new-task editor focuses Title and opens the keyboard (FAB then category, a category's plus, a restored new-task draft). The editor lets an occurrence's deadline be cleared (D-67), while move conflicts still refuse Clear for occurrences. | Owner request. Reminder-tap routing and the discard prompt are coordinator decisions (critique finding M4). Supersedes the editor opening of P-28. Implemented. |
| D-65 | Editor. The top bar has Back and the title only. Title, Category and Notes/Subtasks show by default; More (collapsed) holds Week, Due date, Repeat, Reminder and, for an existing task, a "Delete task" text button; Cancel and Save are one pinned full-width row above the keyboard. A refused Save expands More and requests focus on the first invalid control. Subtasks are compact inline rows with one trailing empty row and no plus or Remove button: the first nonblank character appends the next row without moving the caret, Next moves to the next row, and clearing a row removes it on Save. Only a new task offers "Use a checklist template" (all or selected items, copied with new IDs, task-only rows allowed); an existing task shows its rows directly with no template picker or "Will attach" list, and ticks happen only on the details page. Notes and Subtasks keep both drafts and ask before a destructive save (D-54). Completion rules (D-53) are unchanged. | Owner request. Supersedes the checklist-editor parts of D-52 and P-33. Implemented. |
| D-66 | Recoverable editor draft. Typing autosaves to the local database (tables `editor_draft` and `editor_draft_items`, schema v7), debounced 400 ms and written at once when the app stops. It survives system kill and force-stop, and the next launch restores the editor with its return context (tab, viewed week, origin, details origin, list). Save, Discard and Cancel clear it, and a Save never leaves one behind: one write job is cancelled and joined before Save, discard and clear, and the store serialises writes. A new-task draft holds a pre-generated task ID and is dropped on restore when that task already exists; a draft is also dropped when its target task is gone. A missing list or details task falls back to the Lists overview or the details origin. A draft is separate from the stored task, so discarding never alters it. | Owner answer Q2 (2026-12-07); coordinator dispositions of critique findings M3 and M4. Implemented, host-tested, and restored after `am kill` and force-stop on an emulator. |
| D-67 | Recurrence. A repeat needs an assigned week and can have no deadline, which may be cleared while a repeat is set. Repeat offers Daily and Weekly, with Once per week or Choose days (any nonempty weekday set, stored as ISO day numbers; schema v7). Occurrence identity is the series and date, independent of the deadline. An undated occurrence stays out of the due overview, Overdue and Inbox, and its row reads "Scheduled {weekday}" (Daily and Choose days; not Once per week). A dated series stores a deadline offset, and each generated deadline is the occurrence plus that offset, clamped to its week. **Series start (Q4):** a Daily or Choose-days series created, added to a task that never had one, restarted or re-enabled starts at F, the first selected day on or after max(week Monday, today), raised to the chain position for a restart. Nothing earlier is ever generated; the assigned week is generated in the same transaction. When no slot is left in the week the edited row moves forward by whole weeks with its deadline and reminder. The edited row keeps a user-entered deadline earlier than its slot (P-34). Once per week keeps the v6 anchor rules. **Splits** never use the today floor. When a split leaves no slot in the draft's week (Friday to Tue/Thu), the row moves to the new slot's week with its deadline and reminder, exactly as on create; earlier rows (Monday, Wednesday) are untouched. A split that changes neither schedule, week nor deadline keeps the row on its date. | Owner request and answer Q4 (2026-12-07; the planner's recommendation was all days of the week). Coordinator task decision 003 on the slice A1 deviations: accepted a repeat without a week as a precondition that validation also reports, the write-time undated reminder window, the earlier-week split floor, the unchanged-split rule, the restart and split upper bounds and adoption of a completed row on the anchor; **rejected** keeping a split row's old week, which became the week shift above. Implemented, host-tested. |
| D-68 | Reminders on repeats. A dated series keeps its offset from the deadline. An undated series takes the offset from each occurrence date, with the same window of −6 to +6 days, which the repository checks at write time against the row's slot; generated occurrences copy it. | Owner request. Amends P-25. Implemented, host-tested (reminder reconciler included); notification denial and DST stay host-tested only. |
```

**Edit 3.2: mark superseded rows.**

| OLD | NEW |
|---|---|
| `\| D-49 \| Navigation. A bottom bar on Weekly and Inbox only:` | `\| D-49 \| **Superseded in part by D-60 (third slot, Profile menu, Back targets); the selected-week rule stands.** Navigation. A bottom bar on Weekly and Inbox only:` |
| `\| D-50 \| Relative week label.` | `\| D-50 \| **Tap-to-return and the accessible name's return action are superseded by D-61.** Relative week label.` |
| `\| D-52 \| Task checklists. A task holds either notes or its own checklist` | `\| D-52 \| **The editor's template, "Will attach" and tick behaviour is superseded by D-65; storage rules stand.** Task checklists. A task holds either notes or its own checklist` |
| `\| P-28 \| Notification tap (critique C-6).` | `\| P-28 \| **A tap now opens the task's details page, not its editor (D-64).** Notification tap (critique C-6).` |
| `\| P-33 \| Navigation, checklist and deadline UI defaults,` | `\| P-33 \| **The Profile menu, the disabled bar slot, the header Profile icon and the checklist editor layout are superseded by D-60 and D-65.** Navigation, checklist and deadline UI defaults,` |

**Edit 3.3: P-34 after P-33.**

OLD: `Chosen from existing components and theme colours, listed for owner review. Implemented in code. Device verification: see the task audit. Spoken TalkBack is deferred by the owner. |`

NEW:
```
Chosen from existing components and theme colours, listed for owner review. Implemented in code. Device verification: see the task audit. Spoken TalkBack is deferred by the owner. |
| P-34 | Task-flow defaults and deviations from the prototype, **pending owner review; none is an approved design.** The Profile name, draft scope, dash spacing and Q4 are owner decisions (D-60, D-66, D-62, D-67), not listed here. (1) Mixed date formats: locale week ranges sit next to fixed English dates, for example en-US "Dec 7–13, 2026 · Due Fri 11 Dec". (2) "Saved to {range}" with Show after saves not made from details, instead of the prototype's automatic navigation. (3) A repeat whose week lies entirely before today moves to the first slot from today on, with its deadline and reminder shifted by whole weeks. (4) The edited row keeps a user-entered deadline earlier than its slot and shows Overdue. (5) The details progress meter. (6) The picker visuals: a bottom sheet rather than a dialog. (7) The Profile page uses a square panel; the Inbox header has no Profile button. (8) Once per week with a deadline reads "Weekly · Fri" on the details page; the prototype says "Once per week". (9) Editor rows have no checkbox; a checked stored subtask shows a check icon and ticking is on the details page only. (10) A refused Save opens More when any error is inside More, with focus on the first error in form order. (11) Template copies get new IDs but keep their source list and item IDs. (12) A details page is marked "no longer exists" only when a save returns TaskNotFound; a reminder tap closes any open details page, with its tick-failure message, before opening the new one. (13) Subtask ticks stay enabled on a completed task; storage decides whether it reopens. (14) The template sheet's dropdown has no "None" entry, and Cancel adds nothing. (15) Split and restart edges accepted from slice A1: the earlier-week split floor, the unchanged-split rule, the restart and split upper bounds and adoption of a completed row on the anchor (D-67). (16) The Week field puts "Change" next to the range instead of right-aligned, and "Dayflow user" is drawn in a muted colour; the prototype uses full-contrast text. All new copy. | Chosen from existing components and theme colours, and listed from the implementer and slice reports and the first device walk for owner review. Implemented in code. Device verification: see the task audit. Spoken TalkBack is deferred by the owner. |
```

---

## 4. `docs/DATA_MODEL.md`

**Edit 4.1: status line.**

OLD: `Status: implemented local schema v6 (Room), updated 2026-12-07;`

NEW: `Status: implemented local schema v7 (Room), updated 2026-12-07;`

OLD: `v6 adds task checklists, week-bounded deadlines and the Lists kind change (D-49 to D-58, P-32). It lives in`

NEW: `v6 adds task checklists, week-bounded deadlines and the Lists kind change (D-49 to D-58, P-32); v7 adds Choose days, undated repeats and the recoverable editor draft (D-66 to D-68). It lives in`

**Edit 4.2: series columns.**

OLD: `| `repeat_rule` | TEXT NOT NULL | Stable ID `daily` or `weekly`, never an ordinal |`

NEW: `| `repeat_rule` | TEXT NOT NULL | Stable ID `daily`, `weekly` (Once per week) or `weekdays` (Choose days, v7), never an ordinal |`

OLD: `| `anchor_date` | TEXT NOT NULL | First due date on the grid; fixes the weekday of a weekly series |`

NEW: `| `anchor_date` | TEXT NOT NULL | First date on the grid: the series start F for Daily and Choose days (v7), the deadline for a dated Once per week series, or the week's Monday for an undated one; fixes the weekday of a Once per week series |`

OLD: `each generated occurrence's reminder is its due date plus this many days, −6..+6.`

NEW: `each generated occurrence's reminder is its due date (its occurrence date when the series is undated, v7) plus this many days, −6..+6.`

OLD: `| `reminder_time` | TEXT NULL | Template time of day, `HH:mm`. Both template columns are set or both are NULL |`

NEW:
```
| `reminder_time` | TEXT NULL | Template time of day, `HH:mm`. Both template columns are set or both are NULL |
| `weekdays` | TEXT NULL | Choose days (v7): ascending ISO day numbers joined by commas, for example `1,3,5` (standard numbers, not enum ordinals). Set only when `repeat_rule` is `weekdays`; a malformed value or a rule and weekdays that disagree fails loudly |
| `due_offset_days` | INTEGER NULL | v7: a generated occurrence's deadline is `min(occurrence_date + offset, Sunday of its week)`. NULL means an undated series. The v6 to v7 migration sets 0 on every existing series, so v6 series generate as before |
```

**Edit 4.3: generation.**

OLD: `Occurrence n is the anchor plus n days (daily) or 7n days (weekly), computed only on local dates, so time zones, daylight saving and New Year do not change it. Each new row copies the series template, sets `week_start` to the Monday containing the date, `due_date = occurrence_date = d`, and is incomplete.`

NEW: `Occurrence n is the anchor plus n days (daily) or 7n days (weekly); Choose days takes every date on or after the anchor whose ISO weekday is selected (v7). All of it is computed only on local dates, so time zones, daylight saving and New Year do not change it. Each new row copies the series template, sets `week_start` to the Monday containing the date, `occurrence_date = d`, `due_date = min(d + due_offset_days, Sunday of d's week)` (NULL for an undated series; with offset 0, as for every v6 series, `due_date = d`), and is incomplete.`

**Edit 4.4: operations table.**

OLD: `| Create with repeat | Inserts the series (`anchor = start = generated_through = due date`, its own chain) and its first row; no further generation |`

NEW: `| Create with repeat | Inserts the series in its own chain and its first row. Once per week: `anchor = start = generated_through` = the deadline when dated (v6), else the week's Monday, with no further generation. Daily and Choose days (v7): see the series start rule below; the first week is generated in the same transaction |`

OLD: `The cleared range is regenerated through the same helper as re-enable |`

NEW: `The cleared range is regenerated through the same helper as re-enable. For Daily and Choose days (v7) the split anchor follows the series start rule below, without the today floor |`

OLD: `Preconditions (`IllegalArgumentException`, before any write): a repeat without a due date, and "This occurrence" with a changed repeat on a recurring task.`

NEW: `Preconditions (`IllegalArgumentException`, before any write): a repeat without a week (v7; the deadline is optional), and "This occurrence" with a changed repeat on a recurring task. Validation reports the missing week to the editor first.`

**Edit 4.5: new subsection before the checklists.**

OLD: `## Task checklists (schema v6)`

NEW:
```
## Series start and undated repeats (schema v7)

D-67, owner answer Q4. A slot is every day (Daily) or a selected weekday (Choose days). `seriesStart` (`task/Recurrence.kt`) is pure and is used by create, adding a repeat to a task that never had a series, and restart or re-enable. It is not used for Once per week.

- **Floor F.** E is `max(the draft week's Monday, today)`, raised to the chain position P for a restart or re-enable. F is the first slot on or after E. It is the series' `anchor_date` and `start_date` and the start of generation: nothing before F is generated, not even by catch-up. The creating transaction generates F through the end of F's week and sets the high-water mark to that bound.
- **Relocation k.** k is the whole weeks from the draft's week to F's week. At 0 the edited row's week, deadline and reminder are unchanged. Above 0 (no slot left in the week, or a week entirely before today) the row's week becomes F's week and its deadline and reminder move forward k weeks.
- **Edited row S.** S is the (shifted) deadline when it is a slot on or after F, otherwise F. The row's `occurrence_date` is S. S places the row only and never limits generation. A user-entered deadline earlier than S is kept (shown Overdue, P-34).
- **Offset.** `due_offset_days` is NULL when undated, else `max(0, deadline − B)`. B is the deadline's own slot, otherwise the latest selected day before it in its week, otherwise the week's first slot.
- **Once per week** keeps v6: dated, the anchor is the deadline with offset 0; undated, the anchor is the week's Monday, or on restart the row's current occurrence date.
- **Splits** never use the today floor. Daily and Choose days anchor at the first slot of the new schedule on or after `max(D, the draft week's Monday)` (the draft week's Monday when that week is earlier than D's), and generation never starts before the chain position. The old piece still ends the day before D and loses only its unfinished rows after D. When the new schedule has no slot left in the draft's week, the row moves by whole weeks as above. A split that changes neither schedule, week nor deadline keeps the row on D.
- **Undated rows** have a NULL `due_date`, so the due overview, Overdue and Inbox queries never include them. Their reminder is measured from the occurrence date within the same ±6 days, checked at write time against S.

## Task checklists (schema v6)
```

**Edit 4.6: editor draft section before Lists.**

OLD: `## Lists (schema v5)`

NEW:
```
## Editor draft (schema v7)

Storage: `app.dayflow.data.EditorDraftEntities.kt`, `EditorDraftDao` and `RoomEditorDraftStore`, behind the `EditorDraftStore` interface (`load`, `save`, `clear`). One draft exists at a time. It holds only stable string IDs and plain values, with no foreign keys and nothing a task query reads. A task is written only by Save.

| Table | Columns | Rules |
| --- | --- | --- |
| `editor_draft` | `id` INTEGER NOT NULL PK, always 1, written with REPLACE; `target_task_id` TEXT NULL (an edit); `new_task_id` TEXT NULL (the ID pre-generated when a new-task editor opens); `editor_return` TEXT NOT NULL (`week`, `inbox`, `profile`, `review`, `history`, `lists`, `list_detail` or `detail`); `detail_return` TEXT NULL; `list_id` TEXT NULL; `tab` TEXT NOT NULL (`week`, `inbox` or `profile`); `viewed_week` TEXT NOT NULL; `title`, `category_id`, `notes`, `content_mode`; `week_start`, `due_date`, `repeat_rule`, `weekdays`, `reminder_at` (all NULL when unset); `more_expanded` INTEGER NOT NULL; `initial_category_id`, `initial_week_start` TEXT (the baseline for discard detection on a new task); `updated_at` INTEGER NOT NULL | Unknown return or tab IDs load as `week`; any other unreadable value loads as no draft. The editor keeps `repeat_rule` and `weekdays` separately because Choose days with no day selected is a valid editor state |
| `editor_draft_items` | `item_id` TEXT PK; `position` INTEGER; `title` TEXT; `source_list_id`, `source_item_id` TEXT NULL | The subtask rows, written with the draft row in one transaction |

Every `save` and `clear` holds one mutex and runs as one immediate write transaction. On restore the draft is dropped when its `target_task_id` no longer exists or its `new_task_id` already does (a crash between the task write and the clear).

## Lists (schema v5)
```

**Edit 4.7: category table.**

OLD:
```
| events | Events |
| shopping | Shopping |
| random | Random |
| fitness | Fitness |

The catalog is implemented as
```
NEW:
```
| fitness | Fitness |
| events | Events |
| shopping | Shopping |
| random | Random |

The catalog and its display order (D-63) are implemented as
```
Also check that the context line reads: `...with `id` as the persisted key.`

**Edit 4.8: migration policy.**

OLD: `- The current schema is version 6. The exported JSON of each version is committed under `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/` (`1.json` to `6.json`);`

NEW: `- The current schema is version 7. The exported JSON of each version is committed under `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/` (`1.json` to `7.json`);`

OLD: `v6 `e3c346fb5832de2c6709d622c19d0339`. The build regenerates them`

NEW: `v6 `e3c346fb5832de2c6709d622c19d0339`, v7 `cb7f832b266f6dc6d5ce32689c7187e6`. The build regenerates them`

OLD: `A file stamped with a newer version (7) fails with Room's missing-migration error. Once a device is on v6,`

NEW: `A file stamped with a newer version fails with Room's missing-migration error (the host tests now stamp 8). Once a device is on v6,`

OLD: `- Every schema change bumps the database version and adds a Room `Migration` with a migration test.`

NEW:
```
- **6 to 7 (implemented).** Room's generated `AutoMigration(6, 7, spec = Migration6To7Spec::class)` adds the nullable `task_series.weekdays` and `task_series.due_offset_days` and creates `editor_draft` and `editor_draft_items`; `tasks` is untouched. The spec's `onPostMigrate` runs `UPDATE task_series SET due_offset_days = 0` on the migration's connection, so a failure leaves the file at v6 and every v6 series stays dated with offset 0 and generates as before. `weekdays` is NULL and the draft tables start empty. `TaskMigrationV7Test` builds a real v6 file from `6.json` (a notes task, a completed checklist task with user and completion ticks, an Inbox task, a daily and a weekly series with reminder templates, a split chain, a stopped series with completed history and a list-linked task) and checks every row and column, `user_version` 7, the new columns, empty draft tables and v6-identical generation. The earlier migration tests now assert version 7, so they cover the 1 to 7 chain. An in-place upgrade on a device from an installed v6 build is not yet run. Once a device is on v7, an older APK cannot open its database.
- Every schema change bumps the database version and adds a Room `Migration` with a migration test.
```

---

## 5. `docs/ARCHITECTURE.md`

| # | OLD | NEW |
|---|---|---|
| 5.1 | `` `createTask(draft)` `` (inside `\| `createTask(draft)` \| `TaskCreated`, `TaskInputRejected` \|`) | `` `createTask(draft, today, id)` `` |
| 5.2 | `` `editTask(id, draft, scope)` `` (inside the editTask row) | `` `editTask(id, draft, scope, today)` `` |
| 5.3 | `returns a `DayflowStorage(tasks, lists)`, so `TaskRepository` and `ListRepository` share it.` | `returns a `DayflowStorage(tasks, lists, drafts)`, so `TaskRepository`, `ListRepository` and `RoomEditorDraftStore` share one database.` |
| 5.4 | `exposes `taskRepository` and `listRepository`;` | `exposes `taskRepository`, `listRepository` and `editorDraftStore`;` |
| 5.5 | `` `AutoMigration(4, 5)` and `AutoMigration(5, 6, spec = Migration5To6Spec::class)` (the spec relabels the `shopping` list kind), so `` | `` `AutoMigration(4, 5)`, `AutoMigration(5, 6, spec = Migration5To6Spec::class)` (the spec relabels the `shopping` list kind) and `AutoMigration(6, 7, spec = Migration6To7Spec::class)` (the spec sets `due_offset_days = 0` on existing series), so `` |
| 5.6 | `Process death is not covered: a fresh process opens on the current week.` | `Process death is not covered for screen state: a fresh process opens on the current week. The one exception is an open editor, restored from the stored draft (see Editor draft below).` |

**Edit 5.7: navigation bullet.**

OLD: `` - **Navigation (D-49).** `PlannerTab` (Week, Inbox) and `PlannerDestination` (Week, Inbox, Review, History, Lists) are in `WeeklyPlannerUiState` with `isProfileMenuOpen`; the tab is not kept across process death (D-25). `selectTab` never changes `selectedWeek`. `navigateBack` closes the menu first, then returns Review, History and Lists to the originating tab and Inbox to Weekly; it is ignored while an editor is open. `PlannerBottomBar` and `ProfileMenuButton` are shared Compose. ``

NEW: `` - **Navigation (D-49, D-60 to D-61).** `PlannerTab` (Week, Inbox, Profile) and `PlannerDestination` (Week, Inbox, Profile, Review, History, Lists) are in `WeeklyPlannerUiState` with `listTab` (the tab Back from Profile returns to) and `weekPicker` (`WeekPickerPurpose.Browse`); the tab is not kept across process death (D-25). `selectTab` never changes `selectedWeek`. `navigateBack` closes the picker first, then returns Review, History and Lists to Profile, Profile to the last tab and Inbox to Weekly; it is ignored while an editor is open. `PlannerBottomBar`, `ProfileScreen` and `WeekPickerDialog` (a bottom sheet; the editor reuses it with "Use week" and Move to Inbox) are shared Compose. The Profile menu and `ProfileMenuButton` are removed. A row tap opens `TaskDetailScreen` (D-64), drawn over the destination like the editor. ``

**Edit 5.8: editor bullet.**

OLD: `` `EditorFields` carries `contentMode`, the checklist draft and a template draft; `TaskEditorState` tracks stored items and `pendingTicks` (ticks are immediate writes through `setChecklistItemChecked`). `ContentRemovalPrompt` drives the U-2 dialog. ``

NEW: `` `EditorFields` carries `contentMode`, `subtasks` (`ChecklistDraftItem` rows with one trailing empty row, emitted from one keyed loop so appending a row keeps the typing field's state) and the chosen `weekdays`. Ticks are made on `TaskDetailScreen` through `setChecklistItemChecked`, and `TemplatePickerSheet` copies template items into rows on create only (D-65). `ContentRemovalPrompt` drives the U-2 dialog. ``

**Edit 5.9: platform slots bullet.**

OLD: `` `App(tasks, lists, backHandler, dateChangeEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`. ``

NEW: `` `App(tasks, lists, drafts, backHandler, dateChangeEffect, stopEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`; `stopEffect` is a `PlatformStopEffect` slot (see Editor draft). ``

**Edit 5.10: new bullets before "Back".**

OLD: `` - **Back.** System Back reaches shared code through the `PlatformBackHandler` composable slot of `App()`; ``

NEW:
```
- **Week ranges (D-62).** `WeekRangeFormat` (`planner/WeekRangeFormat.kt`: `format`, `formatForDisplay`, `describe`, `monthTitle`) is an interface. `LocalWeekRangeFormat` (`WeekRangeText.kt`) has no default, so a screen composed without it fails loudly, and `rememberWeekRangeFormat()` is an `expect` composable with an Android `actual` (`WeekRangeFormat.android.kt`) on `android.icu.text.DateIntervalFormat` ("yMMMd" for display, "yMMMMd" spoken, "yMMMM" for the month title). It is rebuilt when the locale changes, runs in GMT so no date shifts, and locks each ICU call. `App` provides it once and the snackbar text uses the same instance; non-composable text functions take it as a required parameter. Pure text helpers in `WeekRangeText.kt` join the dash for same-month ranges (Q3), speak it as "to" and allow a line break only after it. The English formatter is a test double in `commonTest/.../testing/`. `isoWeekNumber` (`task/WeekStart.kt`) serves the picker.
- **Editor draft (D-66).** `EditorDraftStore` (`data/EditorDraftStore.kt`) and its model `EditorDraft` are in `commonMain`; `RoomEditorDraftStore` runs every `save` and `clear` under one mutex as one transaction (see the [data model](DATA_MODEL.md#editor-draft-schema-v7)). The ViewModel owns one `draftJob`: each change cancels it and starts a new `DRAFT_DEBOUNCE` (400 ms) write; Save, discard and clear first cancel and join it; `flushDraft()` writes at once while an editor is open and changed. `MainActivity` supplies `stopEffect`, which calls `flushDraft()` when the activity stops. `init` starts `loadDraft()`, which completes `draftReady`; `openTaskFromReminder` awaits it, so a reminder tap that arrives at launch is handled after the restore. `newTaskId` is generated when a new-task editor opens and passed to `createTask`, so a retry or restored draft never creates a second task.
- **Back.** System Back reaches shared code through the `PlatformBackHandler` composable slot of `App()`;
```

| # | OLD | NEW |
|---|---|---|
| 5.11 | `takes both repositories from `DayflowApplication` and calls `App(tasks, lists, backHandler, dateChangeEffect)`;` | `takes both repositories and the editor draft store from `DayflowApplication`, calls `App` and flushes the draft when the activity stops;` |
| 5.12 | `the reminder runtime, TimeFormat.android and WeekdayNames.android` | `the reminder runtime, TimeFormat.android, WeekdayNames.android and WeekRangeFormat.android` |
| 5.13 | `app/dayflow/planner: weekly screen, row model, category sheet, task editor,` | `app/dayflow/planner: weekly screen, row model, category sheet, week picker, Profile page, task details, task editor,` |

---

## 6. `README.md`

| # | OLD | NEW |
|---|---|---|
| 6.1 | `Its layout defaults (P-33) are pending owner review.` | `Its layout defaults (P-33) are pending owner review. A third owner-requested change, the task flows (D-59 to D-68, schema v7, designed in the [interactive prototype](docs/task-flow-prototype.html)), is implemented: the bar is Inbox, Weekly and Profile with a Profile page, the date range opens a week picker on every week with locale ranges, a row tap opens task details, the editor has a collapsed More section and inline subtasks (templates on create only), typing is saved as a recoverable draft, and repeats can be Daily, Once per week or Choose days with no deadline. It is host-tested and was walked on one Android 16 emulator in en-US (task audit `docs/tasks/2026-12-07-task-flows/`); API 26 and 32, en-GB on a device and spoken TalkBack are still pending, and its layout defaults (P-34) are pending owner review.` |
| 6.2 | `\| [Android design and UX](docs/DESIGN.md) \| Approved visual target and design acceptance; redesign implemented, outstanding device checks in the task audit \|` | `\| [Android design and UX](docs/DESIGN.md) \| Design reference, approved flows, implementation baseline and design acceptance; task-flow status and outstanding checks in the task audit \|\n\| [Interactive prototype](docs/task-flow-prototype.html) \| The design source for Android flows, copy and states; open it in a browser (D-59) \|` |
| 6.3 | `\| Implemented local schema v6 and storage rules \|` | `\| Implemented local schema v7 and storage rules \|` |
| 6.4 | `Use the arrow buttons to change weeks and "This week" to return.` | `Use the arrow buttons to change weeks, or tap the date range to open the week picker (a Monday-first month calendar with ISO week numbers; each row is one week).` |
| 6.5 | `Tap a task to edit its title, category, notes or week (tap "Change", then the arrows), and tap its checkbox to complete or reopen it.` | `Tap a task to open its details (notes, or subtasks you can tick), then "Edit task" to change its title, category and notes or subtasks and, under More, its week, due date, repeat and reminder; tap its checkbox to complete or reopen it. What you type in the editor is saved as a draft that comes back if the app is killed.` |
| 6.6 | `To delete a task, tap the red trash button under the week in its editor, or swipe` | `To delete a task, tap "Delete task" under More in its editor, or swipe` |
| 6.7 | `and **Weekly**; its right-hand item is disabled. The Profile icon at the top left opens a menu with **Lists**,` | `and **Weekly**. **Profile** is a page (a "Dayflow user" card) with **Lists**,` |
| 6.8 | `Categories and Profile settings are disabled.` | `Categories, Profile settings and Log out are disabled.` |
| 6.9 | `In the editor, choose Notes or Checklist; a checklist can start from a Checklist template made under Lists, and ticking its last item completes the task.` | `In the editor, choose Notes or Subtasks; a new task can start its subtasks from a Checklist template made under Lists (the items are copied), and ticking the last subtask on the details page completes the task. A repeating task needs a week and can have no deadline: Daily, or Weekly as Once per week or on chosen days (Choose days). A Daily or Choose-days repeat created in the current week starts on the first chosen day from today on.` |
| 6.10 | `The schema is version 6; upgrading is non-destructive, and an older APK cannot open a v6 database.` | `The schema is version 7; upgrading is non-destructive, and an older APK cannot open a v7 database.` |
| 6.11 | `` `HeaderSemanticsAcceptanceTest` (the compact header's semantics) `` | `` `HeaderSemanticsAcceptanceTest` (the compact header's semantics and the week picker) `` |
| 6.12 | `(the disabled bar slot and Profile menu entries, and Review enabled when empty)` | `(the Profile tab and page, with Categories, Profile settings and Log out disabled, and Review enabled when empty)` |
| 6.13 | `and `HarnessSmokeTest`.` | ``, `HarnessSmokeTest` and, for the task flows, `SubtaskImeAcceptanceTest`, `WeekdayChipSemanticsAcceptanceTest`, `TaskDetailSemanticsAcceptanceTest` and `EditorFocusAcceptanceTest`.`` |
| 6.14 | `In the Category case Gboard was open when Save was tapped, but it closes when focus moves to the read-only Category field.` | the same text followed by ` The task-flow classes and their results are recorded in the task audit `docs/tasks/2026-12-07-task-flows/`; CI does not run them.` |

---

## 7. `AGENTS.md`

**Edit 7.1: design source (Source of truth).**

OLD: `It defines the approved visual target, with implementation defaults identified separately. Check its implementation status:`

NEW: `Its "Current design reference" and the interactive prototype [docs/task-flow-prototype.html](docs/task-flow-prototype.html) are the design source for Android (D-59): use the prototype's phone canvas for layout, copy, states and interactions, and design changes there first. The rest of the guide is the earlier baseline and the implementation defaults, identified separately. Check its implementation status:`

**Edit 7.2: scope.**

OLD: `plus milestone v1.1 ([roadmap](docs/ROADMAP.md), D-32, D-37 to D-58), which adds`

NEW: `plus milestone v1.1 ([roadmap](docs/ROADMAP.md), D-32, D-37 to D-68), which adds`

OLD: `A second owner-approved pre-trial change (D-49 to D-58) adds a bottom bar (Inbox, Weekly, a disabled third slot), a Profile menu whose Categories and Profile settings entries are disabled (no account screens), a relative week label, per-task checklists, week-bounded deadlines and compact rows.`

NEW: `A second owner-approved pre-trial change (D-49 to D-58) added a bottom bar, a relative week label, per-task checklists, week-bounded deadlines and compact rows. A third (D-59 to D-68, schema v7, designed in the interactive prototype) makes the bar Inbox, Weekly and Profile, with a Profile page whose Categories, Profile settings and Log out are disabled (no account screens); opens a month week picker from the date range on every week; adds task details; restructures the editor (More, inline subtasks, templates on create only); keeps a recoverable editor draft in local storage; and adds Daily, Once per week and Choose days repeats that need a week but not a deadline.`

**Edit 7.3: architecture bullet after the reminder bullet.**

OLD: `- Introduce only abstractions and dependencies needed for the current behavior.`

NEW:
```
- Format week ranges only through `WeekRangeFormat` (an Android ICU implementation supplied once by `App`, with no English fallback in production), and keep the recoverable editor draft behind `EditorDraftStore` (D-62, D-66).
- Introduce only abstractions and dependencies needed for the current behavior.
```

---

## 8. `CLAUDE.md` (consistent with AGENTS.md)

**Edit 8.1: scope paragraph.**

OLD: `and a second one (D-49 to D-58, schema v6) added a bottom bar with a Profile menu, a relative week label, per-task checklists, week-bounded deadlines and compact rows. Verification is in the task audits; the Lists layout (P-31) and the navigation and checklist layout (P-33) are implementation defaults pending owner review.`

NEW: `a second one (D-49 to D-58, schema v6) added a bottom bar, a relative week label, per-task checklists, week-bounded deadlines and compact rows, and a third, the task flows (D-59 to D-68, schema v7, designed in the interactive prototype), made the bar Inbox, Weekly and Profile with a Profile page and added a month week picker, task details, the restructured editor (More, inline subtasks), a recoverable editor draft, and Choose days and undated repeats. Verification is in the task audits; the Lists layout (P-31), the navigation and checklist layout (P-33) and the task-flow layout (P-34) are implementation defaults pending owner review. For the task flows, API 26 and 32 and en-GB device checks and spoken TalkBack are still outstanding.`

**Edit 8.2: design guide paragraph.**

OLD: `The approved redesign is implemented (device acceptance and outstanding checks are recorded in the task audit); the exploratory comparison is not the final layout.`

NEW: `The interactive [prototype](docs/task-flow-prototype.html) is the design source for the flows in its "Current design reference" (D-59); design changes start there. The approved redesign is implemented (device acceptance and outstanding checks are recorded in the task audit); the exploratory comparison is not the final layout.`

---

## 9. `docs/ROADMAP.md`

| # | OLD | NEW |
|---|---|---|
| 9.1 | `Implemented (D-32, D-37 to D-58): compact one-row week header;` | `Implemented (D-32, D-37 to D-68): compact one-row week header;` |
| 9.2 | `a bottom bar (Inbox, Weekly, a disabled third slot) with a Profile menu, a relative week label,` | `a bottom bar, a relative week label,` |
| 9.3 | `week-bounded deadlines and compact rows. Trips were removed.` | `week-bounded deadlines and compact rows. Trips were removed. A third change (D-59 to D-68, schema v7), designed in the interactive prototype: Inbox, Weekly and Profile tabs with a Profile page, a week picker on every week with locale ranges, task details, an editor with More and inline subtasks, a recoverable editor draft, and Choose days and undated repeats (task audit `docs/tasks/2026-12-07-task-flows/`; API 26 and 32 and en-GB device checks pending).` |
| 9.4 | `the navigation and checklist defaults (P-33), and the grandfathering` | `the navigation and checklist defaults (P-33), the task-flow defaults (P-34), and the grandfathering` |
| 9.5 | `v1.1 was delivered in four parts:` | `v1.1 was delivered in five parts:` |
| 9.6 | `Then navigation, task checklists and week-bounded deadlines (schema v6, D-49 to D-58).` | `Then navigation, task checklists and week-bounded deadlines (schema v6, D-49 to D-58), and the task flows from the interactive prototype (schema v7, D-59 to D-68).` |

---

## 10. Optional extra: `docs/PRODUCT_SPEC.md` line 26

OLD: `Categories: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.`

NEW: `Categories: Work Tasks, Personal Development, Fitness, Events, Shopping, Random (display order, D-63).`

---

## Files with no change

- **`docs/IMPLEMENTATION_PLAN.md`:** it has no section for Lists or navigation and lists no item this change supersedes (its section 3b covers v1.1 verification only). The task audit holds the verification. If you want a pointer, add a one-line "3c. Task flows" status that links the audit, but nothing is wrong without it.
- **`docs/CI.md`, `docs/CLAUDE_WORKFLOW.md`, `docs/WORKFLOW_*.md`, `docs/AGENT_AUDIT.md`:** these are workflow documents and the change touches no tooling.
- **`docs/DESIGN.md` owner text:** lines 3–30 are untouched. Only the baseline rows are marked and one new block is inserted before the baseline heading.

## Inconsistencies found between docs, plans and code

1. **Open focus defect (017).** `016-implementer-c-result.md` says Week, Weekdays and Reminder have focus targets, but `EditorFocusAcceptanceTest` has two failing tests: More expands and the error shows, yet focus stays on Title. The cause is unverified. The Due date and Reminder buttons are probably affected too, and they are not covered by tests. D-65, AC-TF17 and the status paragraph carry the caveat. Remove it if the defect is fixed.
2. **F1 (header wrap) comes from the Q3 rule.** `joinRangeDash` removes the spaces around the dash for same-month ranges. `rangeForDisplay` then has no space after the dash to break at, so at 360 dp with 200% text the range can break inside "2026". That contradicts the KDoc and AC-TF3's "breaks only after the dash". I wrote AC-TF3 as the intended behaviour and did not claim the narrow-width pass. This is still open at the freeze.
3. **F2 (subtask row density).** DESIGN.md says "compact inline inputs", but `ChecklistEditorSection.kt:188` still uses `OutlinedTextField`, about 56 dp per row. The docs describe the target, and the status paragraph points to the audit.
4. **AC-TF3 en-GB cross-month text.** The plan's AC says "28 Sep – 4 Oct 2026". The B1 report shows the Robolectric ICU gives "28 Sept – 4 Oct 2026" (the test normalises only spaces). The spec text uses the code's value.
5. **`generated_through` at create.** Plan revision 003 says it is stored as F − 1 and then generated. The code stores `range.upper` (the end of F's week) after generating in the same transaction. DATA_MODEL follows the code.
6. **Split floor.** Plan revision 003 section B gives F = first slot on or after `max(D, W'.monday)`. A1 (accepted in decision 003, item 3) uses the draft week's Monday when that week is earlier than D's. DATA_MODEL and D-67 follow A1.
7. **Once per week label.** The plan says details show "Once per week". B2 shows "Weekly · Fri" when a deadline exists (P-34 item 8).
8. **D-64 and the deadline-clear note.** Plan section H puts the "clearing an occurrence's deadline" note in D-64. I put it there as written and cross-referenced D-67, where it logically belongs. Move it if you prefer.
9. **No schema-v7 migration P-entry.** Earlier schemas each have one (P-17, P-23, P-29, P-30, P-32). The plan lists none for v7, so I put the migration in DATA_MODEL only. You could add a P-35 mirroring P-32 with the identity hash `cb7f832b266f6dc6d5ce32689c7187e6`.
10. **Stale text now fixed.** README's "'This week' to return" and "Tap … Change, then the arrows" were already out of date, and DECISIONS P-28 said a tap opens the editor. The category order also appeared in DATA_MODEL's catalog table and PRODUCT_SPEC line 26. The patches above cover these.
11. **Test counts vary across reports** (1557 at B2, 1600 in 017). I left counts out of the docs. The README `build` verification sentence is also unchanged, because I found no recorded final build on the joined snapshot or CI result for the PR head.
