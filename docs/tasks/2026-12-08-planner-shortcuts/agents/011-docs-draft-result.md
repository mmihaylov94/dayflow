<!-- Saved by the coordinator verbatim from the agent's completion notification. -->
The patch below is untested: nothing was edited or built, and the device tests weren't run. I checked the production code only by grep and by reading `PlannerGestures.kt`, `PlannerText.kt`, `EditorDraftEntities.kt`, `TaskEditorScreen.kt` and `9.json`. Everything else comes from `008-implementer-result.md` and the final plan. Every edit is an exact old/new text block, or "insert after this line" where a line is too long to quote in full.

## docs/V1_SPEC.md

**Edit 1.** Heading (line 256).
- old: `### Task flows part (AC-TF1 to AC-TF44)`
- new: `### Task flows part (AC-TF1 to AC-TF61)`

**Edit 2.** Status line (line 258). Replace the opening of the paragraph.
- old: `Status: **implemented** (D-59 to D-69, P-34, P-35; schema v8, v7 as published;`
- new: `Status: **implemented** (D-59 to D-73, P-34 to P-36; schema v9, v7 and v8 as published; the planner, picker and subtask shortcuts add AC-TF45 to AC-TF61 (D-70 to D-73, implemented from the approved prototype; verification is recorded in the task audit \`docs/tasks/2026-12-08-planner-shortcuts/\`, and spoken TalkBack, API 26 and the locale device checks are not claimed for them);`

**Edit 3.** Insert after the AC-TF44 row (line 313), before `## Release boundary`. Check types are the planned coverage; results are in the task audit.

```
| AC-TF45 (H, D) | Week swipe (D-70). A drag that starts on the date header (arrows and range button included), a category heading, the Due today heading or open panel space (empty-week text, empty area, loading or failure body) changes the week at release when \|dx\| ≥ 64 dp and \|dx\| ≥ 1.5·\|dy\|: left shows the next week, right the previous one. One gesture moves exactly one week. |
| AC-TF46 (H, D) | These drags change nothing: shorter than 64 dp; vertical or diagonal (the list still scrolls); an L-shaped drag that ends mostly vertical; a cancelled drag; a drag whose down lands within max(18 dp, the system gesture inset) of the window's left or right edge. |
| AC-TF47 (D) | A drag that crosses touch slop on the header, in any direction, never opens the picker or steps a week through a chevron. A horizontal drag on a category heading never toggles it. |
| AC-TF48 (D) | A drag that starts on a task row belongs to the row (40% of its width completes, reopens or asks to delete, as before) and never changes the week, also while the row has a write pending. A drag on an overview row, the category plus, show-all/show-fewer, the Overdue header or the due-failure row never changes the week. |
| AC-TF49 (H, D) | Tapping the active Weekly tab on another week shows the current week; its accessible name is then "Weekly, return to current week". On the current week the tap does nothing, and with an editor, details page or dialog open it is ignored. Returning from Inbox or Profile keeps the viewed week (AC-TF9). |
| AC-TF50 (D, M) | Every week change (arrow, swipe, tab, picker) is announced politely as the range (a polite live region; spoken TalkBack not checked). |
| AC-TF51 (D) | In the week picker (Browse and editor) a swipe of ≥ 64 dp on the month area moves the displayed month (left next, right previous). The selected week does not change; only "Show week" or "Use week" applies it. |
| AC-TF52 (H, D) | In the date calendar one swipe or one arrow tap moves exactly one month and keeps the selected date. When bounded to a week, arrows and swipes reach only the month or months that week touches (both when it spans two; December and January for 28 Dec 2026 to 3 Jan 2027); beyond them the arrow is disabled and a swipe does nothing. The reminder calendar is unbounded. |
| AC-TF53 (D) | In the compact choosers (Inbox Schedule, Review Move, Lists Schedule) a swipe of ≥ 64 dp on the week row moves the chosen week by exactly one; nothing applies until Move or Schedule. Swipes are ignored while a move is running. |
| AC-TF54 (H) | While any picker, sheet or dialog is open, the planner behind it never changes week. |
| AC-TF55 (H, D) | Subtask swipe (D-72). On the details page a right swipe of ≥ 72 dp (with \|dx\| ≥ 1.5·\|dy\| at release) toggles the row through `setChecklistItemChecked`, the same path as a tap, and shows a "Check" or "Reopen" hint while dragging. Left, short, vertical and cancelled drags do nothing, and a row with a pending tick ignores swipe and tap. Storage decides the parent's state (checking the last unchecked subtask completes the task, reopening one reopens it). The announcement is "{title} checked" or "{title} unchecked", plus ". Task completed" or ". Task reopened" when the parent changed. |
| AC-TF56 (H, D) | Every subtask row except the trailing "Add subtask" field has a 48 dp trash button named "Remove subtask {title}" ("Remove subtask {n}" when the title is blank). |
| AC-TF57 (H, D) | Removal (D-73) changes only the editor's subtask list, and only once the checklist has loaded. A "Subtask removed" bar with Undo shows while the removal list is not empty, the mode is Subtasks and the checklist has loaded; it is driven by state, not a timer, and announced politely. Afterwards focus moves, one frame later, to the next row's trash button, else the previous row's, else Undo. |
| AC-TF58 (H, D) | Undo restores the latest removal at its original index (limited to the current row count) with the same ID, title and template source; repeated Undo restores earlier removals in reverse order; focus goes to the restored row's trash button and "{title or Subtask n} restored" is announced. Removing then undoing back to the opened state lets Cancel close the editor without asking. |
| AC-TF59 (H) | The removal list is part of the recoverable draft (schema v9) and survives process death: after restore Undo restores position, ID and template source. The checked state returns only while the stored item still exists (read from the stored checklist); otherwise the row comes back as a new unchecked item. Save commits the removals (recurring tasks keep the scope prompt); Discard leaves the saved checklist unchanged; every way of closing the editor clears the list; a failed save keeps removals and rows; a draft whose checklist is still loading stores no removals. |
| AC-TF60 (H, D) | The trailing field still turns typed text into a row and keeps focus, caret and IME composition. Next on a subtask row moves to the next row's text field, never to a trash button; Next on the last subtask row goes to the trailing field; the trailing field keeps the default next focus. |
| AC-TF61 (H, D) | Date calendar (D-71). Due, conflict and reminder dates use a Dayflow month calendar in the existing dialog: title "Choose a due date" or "Choose the reminder date", the selected date as the locale's full date, the locale month title between the previous-month and next-month arrows, Monday-first weekday headings and day buttons at least 48 dp high with the locale's digits, each named by its spoken full date with role Button and a selected state. Days outside the bound are disabled. Buttons: Cancel and "Use date" (due, conflict) or "Next" (reminder date). Back or an outside tap cancels. The selection and displayed month survive rotation. There is no typed-date mode. The time picker keeps "OK". |
```

**Edit 4.** Release boundary (line 317).
- old: `The task flows (AC-TF1 to AC-TF44) are a third owner-requested change, implemented from the interactive prototype; verification recorded so far is in the task audit.`
- new: `The task flows (AC-TF1 to AC-TF44) are a third owner-requested change, implemented from the interactive prototype, and the planner shortcuts (AC-TF45 to AC-TF61) are a fourth; verification recorded so far is in the task audits.`

## docs/DECISIONS.md

**Edit 1.** Date (line 3).
- old: `Updated 2026-12-07.`
- new: `Updated 2026-12-08.`

**Edit 2.** Insert after the D-69 row, which ends `Differences from the prototype are P-34 (26). |`.

```
| D-70 | Week swipes. On Weekly a horizontal drag of at least 64 dp (and \|dx\| ≥ 1.5·\|dy\| at release) that starts on the date header, a category heading, the Due today heading or open panel space moves one week (left next, right previous). Decided at release, one period at most, with no fling. Task rows keep their own swipe (also while pending); overview rows, the category plus, show-all/show-fewer, the Overdue header and the due-failure row block it. A drag that starts within max(18 dp, system gesture inset) of the window's edge is ignored, and picker, sheet and dialog layers never move the week behind them. A header drag never opens the picker or steps a chevron. Tapping the active Weekly tab on another week returns to the current week (name "Weekly, return to current week"); week changes are announced politely. Nothing changes for Inbox, Review, History or Lists rows, and `SwipeActionRow` is unchanged. | Owner-approved prototype (task `docs/tasks/2026-12-08-planner-shortcuts/`). Implemented; slop, edge zone and Undo position are P-34 (29) to (34). |
| D-71 | Picker swipes and the Dayflow date calendar. A swipe of at least 64 dp moves the week picker's displayed month (selection unchanged) and the compact choosers' week by one. Material3's `DatePicker` is replaced, for due, conflict and reminder dates, by a Dayflow month calendar inside the existing dialog: Monday-first, locale month title and digits, one month per arrow or swipe, bounded to the months the week touches when a deadline bound applies, no typed-date entry, confirm "Use date" (due, conflict) or "Next" (reminder date). `rememberMondayFirstCalendarLocale` and `CalendarLocale` are removed. | Owner answer Q1 (2026-12-08, custom calendar) and the approved prototype. Implemented. |
| D-72 | Subtask swipe. On the details page a right swipe of at least 72 dp toggles a subtask through the tap path, with a Check or Reopen hint; a pending tick disables swipe and tap, and the result is announced. | Owner-approved prototype. Implemented. |
| D-73 | Editor subtask removal. Each subtask row except the trailing field has a trash button. Removal shows a state-driven "Subtask removed" bar with Undo, which restores removals in reverse order at their original indexes. The removal list is part of the recoverable draft (D-66; table `editor_draft_removed_items`, schema v9), cleared on Save, Discard and every close, and stores nothing while the checklist is loading. Next on a subtask row skips the trash buttons. | Owner request, approved prototype and the coordinator's note that Undo after draft recovery needs a table. Implemented; P-36. |
```

**Edit 3.** P-34. Append items after item (28).
- old: `is left to the owner (D-67). All new copy. |`
- new: `is left to the owner (D-67). Planner shortcuts (D-70 to D-73): (29) The delete dialog keeps its words as body text where the prototype puts them in the title (owner answer Q2, left as is). (30) The gesture slop is the platform touch slop, not the prototype's 9 px. (31) The Undo bar is state-driven (no timeout) and sits above the pinned Cancel/Save row. (32) The week picker keeps Latin day digits; the date calendar uses the locale's digits. (33) The edge zone is max(18 dp, system gesture inset) in window coordinates and applies only to windows that span the screen (not the date-calendar dialog). (34) Blank non-trailing subtask rows also get a trash button ("Remove subtask {n}"), and the trash and Undo buttons are focusable in touch mode, so they join Tab and D-pad traversal (Next skips them). All new copy. |`
- Also change the row's last cell: `Spoken TalkBack is deferred by the owner. |` is non-unique, so leave it.

**Edit 4.** Insert after the P-35 row, which ends `an upgrade from an installed v6 build passed on Android 8.0 (API 26), and a v6 build to the F001 build kept its data on a Pixel_8 emulator (API 36). |`.

```
| P-36 | Schema v9 and migration (D-73). New table `editor_draft_removed_items` (`item_id` TEXT PK, `stack_position` INTEGER NOT NULL, `original_index` INTEGER NOT NULL, `title` TEXT NOT NULL, `source_list_id` and `source_item_id` TEXT NULL; no foreign keys, as P-17) for the draft's removed subtasks. The upgrade is `AutoMigration(from = 8, to = 9)`, which only creates that table; `8.json` is unchanged. Destructive fallback stays off. Identity hash of `9.json`: `2349f6d8d649e8f7389039ee28f276d4`. The newer-version stamp for the downgrade tests is now 10. | Non-destructive upgrade, following P-17 and P-35. Once a device is on v9, an older APK cannot open its database. Migration test results: see the task audit `docs/tasks/2026-12-08-planner-shortcuts/`. |
```

## docs/DESIGN.md

**Edit 1.** Swipe row (line 170). Append to the end of the row.
- old: `Keep vertical scrolling and system edge Back available. |`
- new: `Keep vertical scrolling and system edge Back available. Task rows keep this swipe at any distance, also while a write is pending; it never changes the week (D-70). |`

**Edit 2.** Insert two rows after the Swipe row (line 170).

```
| Week, month and subtask swipes | A horizontal drag of at least 64 dp on the Weekly header, a category heading, the Due today heading or open panel space shows the next week (left) or previous week (right), once per gesture, decided at release; shorter, vertical, L-shaped, cancelled and edge-started drags do nothing, and a header drag never opens the picker. The same distance moves the week picker's month and the compact choosers' week; the Dayflow date calendar moves one month and stops at the bound. On details a right swipe of at least 72 dp toggles a subtask with a "Check" or "Reopen" hint. Every swipe has a tap path (arrows, the week range button, the checkbox). Week changes and subtask results are announced politely (D-70 to D-72). |
| Remove a subtask | Each subtask row except the trailing "Add subtask" has a 48 dp trash button. A "Subtask removed" bar with Undo sits above Cancel/Save while removals remain; focus moves to the next row's trash button, else the previous row's, else Undo, and Undo restores the latest removal in place and announces "{title} restored" (D-73). |
```

**Edit 3.** "Current design reference" (line 14). Insert two bullets after the Profile bullet.

```
- Weekly responds to a horizontal drag of at least 64 dp on the header, category headings, the Due today heading and open panel space with one week (left next, right previous); task rows keep their swipe, and the Weekly tab returns to the current week when another week is shown (D-70). Picker months and chooser weeks swipe the same way (D-71). On details, a 72 dp right swipe ticks a subtask (D-72).
- Due, conflict and reminder dates use the Dayflow date calendar, not Material3's picker: the selected date in full, the locale month title between arrows, Monday-first headings, 48 dp day buttons with the locale's digits, disabled days outside the deadline week, arrows and swipes that stop at the months the week touches, and "Use date" or "Next" with Cancel. There is no typed-date entry (D-71). In the editor each subtask row has a trash button, with an Undo bar kept in the recoverable draft (D-73).
```

**Edit 4.** Append a verification item after item 9 (line 197). It lists checks to run; none are claimed.
```
10. Planner shortcuts (D-70 to D-73): week swipes on the header, a category heading and open space, with short, vertical, L-shaped, cancelled and edge-started drags; a row swipe against a week swipe; the Weekly tab on another week; month and chooser swipes; the date calendar for a week spanning a year end, in en-US, en-GB and bg-BG; the 72 dp subtask swipe completing and reopening a task; trash, Undo twice and IME Next; removal then force-stop, Undo, then Save and Discard. Results are in the task audit `docs/tasks/2026-12-08-planner-shortcuts/`; spoken TalkBack, API 26 and locale device checks are not claimed.
```

## docs/DATA_MODEL.md

**Edit 1.** Status (line 3).
- old: `Status: implemented local schema v8 (Room), updated 2026-12-07;`
- new: `Status: implemented local schema v9 (Room), updated 2026-12-08;`
- old: `v8 adds \`editor_draft.checklist_pending\` (D-66, P-35). It lives`
- new: `v8 adds \`editor_draft.checklist_pending\` (D-66, P-35); v9 adds \`editor_draft_removed_items\` (D-73, P-36). It lives`

**Edit 2.** Insert a table row after the `editor_draft_items` row (line 112).
```
| `editor_draft_removed_items` | `item_id` TEXT PK; `stack_position` INTEGER NOT NULL (0 = oldest, the highest is the latest removal, which Undo restores first); `original_index` INTEGER NOT NULL; `title` TEXT NOT NULL; `source_list_id`, `source_item_id` TEXT NULL | The editor's removed subtasks (added in v9), written in the same transaction as the draft. The checked state is not stored: it is read from the stored checklist on restore, and a row whose stored item is gone returns unchecked. A draft with `checklist_pending` stores no removed rows. Cleared with the draft |
```

**Edit 3.** Line 114.
- old: `Every \`save\` and \`clear\` holds one mutex and runs as one immediate write transaction.`
- new: `Every \`save\` and \`clear\` holds one mutex and runs as one immediate write transaction that covers all three draft tables.`

**Edit 4.** Migration policy (line 166).
- old: `The current schema is version 8.`
- new: `The current schema is version 9.`
- old: `(\`1.json\` to \`8.json\`)`
- new: `(\`1.json\` to \`9.json\`)`
- old: `v8 \`91c3c18ef7812ce81128d6f24ad0c9dc\`. The build`
- new: `v8 \`91c3c18ef7812ce81128d6f24ad0c9dc\`, v9 \`2349f6d8d649e8f7389039ee28f276d4\`. The build`

**Edit 5.** Line 171.
- old: `(the host tests now stamp 9)`
- new: `(the host tests stamped 9 until v9, now 10)`

**Edit 6.** Insert after the 7 to 8 bullet (line 173).
```
- **8 to 9 (implemented).** `AutoMigration(from = 8, to = 9)` (P-36) only creates `editor_draft_removed_items`; `8.json` is unchanged, every earlier table keeps every row and a stored v8 draft loads with no removals. `TaskMigrationV9Test` covers the upgrade, and the earlier migration tests assert version 9 and use 10 as the newer-file stamp. Test and device results: see the task audit `docs/tasks/2026-12-08-planner-shortcuts/`. Once a device is on v9, an older APK cannot open its database.
```

## docs/ARCHITECTURE.md

**Edit 1.** Replace the whole of line 85, the bullet that starts `- **Picker calendar locale.**`. It describes `rememberMondayFirstCalendarLocale` and "No custom calendar", which are now false.
```
- **Date calendar (D-71).** `DueDatePickerDialog` (`DateCalendar.kt`) keeps Material3's `DatePickerDialog` only as a dialog container; its content is the Dayflow `DateCalendar`. The pure helpers `browsableMonths`, `canStepMonth`, `stepMonth`, `calendarMonthCells` (always Monday-first) and `isSelectableDay` decide the bounds and the grid, and arrows and swipes share `canStepMonth`. Headings come from `rememberWeekdayNames().short`, the month title from `WeekRangeFormat.monthTitle`, day names from `TaskDateFormat.fullDate` and day digits from `TaskDateFormat.dayOfMonth` (a default method; the Android ICU implementation uses the locale's digits). The selected date and month are `rememberSaveable` ISO strings and are never part of the draft. `CalendarLocale.kt`, its Android `actual` and `datePickerMillis` are removed. The device test is `DateCalendarAcceptanceTest`.
```

**Edit 2.** Insert after the "Editor draft (D-66)" bullet (line 93).
```
- **Gestures and subtask removal (D-70 to D-73).** `planner/PlannerGestures.kt` holds the pure rules (`classifyDrag`, `periodSwipeStep`, `subtaskSwipeToggles`, `startsInEdgeZone`) and the modifiers `periodSwipe`, `blocksPeriodSwipe` and `subtaskSwipe`. They use the platform touch slop and `WindowInsets.systemGestures`, and need no `android.*`. `SwipeActionRow` is unchanged. `swipeToWeek` and the `selectTab` return-to-current rule are in the ViewModel. The editor's removals are `TaskEditorState.removedSubtasks` (`RemovedSubtask`, `task/TaskChecklist.kt`); `EditorDraft.removedItems` and `EditorDraftRemovedItemEntity` persist them (schema v9). The draft's `init` rejects removals on a pending draft. `PlannerTestTags` is public so every test source set can use it.
```

## docs/ROADMAP.md

- Line 8: `(D-32, D-37 to D-69)` becomes `(D-32, D-37 to D-73)`. After `API 32 and en-GB on Android 16)` add `; a fourth change (D-70 to D-73, schema v9): week, month and subtask swipes, the Dayflow date calendar and removable editor subtasks with Undo (task audit \`docs/tasks/2026-12-08-planner-shortcuts/\`)`.
- Line 8: `(D-59 to D-69, schema v8)` becomes `(D-59 to D-69, schema v8)` unchanged (historical).
- Line 16: `(schema v8, D-59 to D-69).` becomes `(schema v8, D-59 to D-69), then the planner, picker and subtask shortcuts (schema v9, D-70 to D-73).`

I decided to change it because v1.1 enumerates the task flows with schema numbers, so a v9 change would leave the roadmap stale.

## README.md

- Line 5: add the new sentence after the first occurrence of `API 26 and 32 were not run for it.` Its anchor is the end of the F001 sentence, directly before `Its layout defaults (P-34) are pending owner review.`
  - old: `API 26 and 32 were not run for it. Its layout defaults (P-34) are pending owner review.`
  - new: `API 26 and 32 were not run for it. A fourth change, the planner, picker and subtask shortcuts (D-70 to D-73, schema v9, from the approved prototype), is implemented: week, month and subtask swipes, a Dayflow date calendar in place of the Material3 date picker, and removable editor subtasks with Undo kept in the draft (verification: task audit \`docs/tasks/2026-12-08-planner-shortcuts/\`; spoken TalkBack, API 26 and locale device checks are not claimed). Its layout defaults (P-34) are pending owner review.`
- Line 27: `Implemented local schema v8 and storage rules` becomes `Implemented local schema v9 and storage rules`.
- Line 154: `The schema is version 8; upgrading is non-destructive, and an older APK cannot open a v8 database.` becomes `The schema is version 9; upgrading is non-destructive, and an older APK cannot open a v9 database.`
- Line 182 (device classes):
  - old: `\`MondayFirstDatePickerAcceptanceTest\` (the date picker's calendar starts on Monday in both flows under en-US and en-GB, and the due-date picker is bounded to the task's week)`
  - new: `\`DateCalendarAcceptanceTest\` (replaces \`MondayFirstDatePickerAcceptanceTest\`: the Dayflow date calendar is Monday-first, bounded to the task's week, and has "Use date" and "Next")`
  - old: `\`SubtaskImeAcceptanceTest\`, \`WeekdayChipSemanticsAcceptanceTest\``
  - new: `\`PlannerShortcutsAcceptanceTest\` (week, month and subtask swipes, the Weekly tab, subtask removal and Undo), \`SubtaskImeAcceptanceTest\`, \`WeekdayChipSemanticsAcceptanceTest\``
- Line 185 ("Verified"). Prefix the history so it stays accurate.
  - old: `\`MondayFirstDatePickerAcceptanceTest\` (4 tests) passed on API 26, 32 and 36 on 2026-12-06; CI does not run it.`
  - new: `\`MondayFirstDatePickerAcceptanceTest\` (4 tests, since replaced by \`DateCalendarAcceptanceTest\`) passed on API 26, 32 and 36 on 2026-12-06; CI does not run it.`
  - The `MondayFirstDatePickerAcceptanceTest` (5) mention on 2026-12-07 stays as history. Results for the two new classes belong in the task audit.

## AGENTS.md (line 11)

- old: `D-37 to D-69)`
- new: `D-37 to D-73)`
- old: `repeats that need a week but not a deadline. Do not add`
- new: `repeats that need a week but not a deadline. A fourth (D-70 to D-73, schema v9, from the approved prototype) adds week, month and subtask swipe shortcuts, a Dayflow date calendar in place of the Material3 date picker, and removable editor subtasks with Undo kept in the recoverable draft. Do not add`

## CLAUDE.md (line 5)

- Insert after `the draft while the checklist loads) was checked on a Pixel_8 emulator (API 36).`:
  `A fourth change, the planner shortcuts (D-70 to D-73, schema v9: week, month and subtask swipes, a Dayflow date calendar replacing the Material3 date picker, removable editor subtasks with Undo in the draft), is implemented; its verification is recorded in the task audit, and spoken TalkBack, API 26 and the locale device checks are not claimed.`
- Change `(D-59 to D-69, schema v8, designed in the interactive prototype)` to `(D-59 to D-69, schema v8 at that point, designed in the interactive prototype)`.

## Files I decided not to change

- `docs/PRODUCT_SPEC.md`: a grep for swipe, picker and subtask found nothing, so it does not list these interactions.
- `docs/IMPLEMENTATION_PLAN.md`: it mentions the old date picker only as a historical step. The brief did not list it.
- `docs/V1_SPEC.md` line 82 (the Monday-first picker AC) and AC-TF6: they describe the week picker, or the old behaviour. The new AC-TF61 and D-71 supersede them for dates. I did not rewrite historical rows.
- `docs/DESIGN.md` line 189 (the `MondayFirstDatePickerAcceptanceTest` history) and lines 29, 49, 82, 108 and 110 (older "date picker" wording): history, left as is.
- `docs/DECISIONS.md` line 95 (P-21 and the old DatePicker defaults): history. D-71 supersedes it, and `ARCHITECTURE.md` carries the current statement.

## Open points for the coordinator

- **Migration test stamp.** I could not confirm by grep that the migration tests use 10 as the newer-version stamp. `008-implementer-result.md` says the tests need 10. Please confirm before applying P-36 and `DATA_MODEL.md` Edit 5.
- **Test-class names.** `TaskMigrationV9Test`, `DateCalendarAcceptanceTest` and `PlannerShortcutsAcceptanceTest` are referenced from the plan. The two device-test files exist. I did not check `TaskMigrationV9Test`, because the implementer's result listed only existing test files.
- **Check-type tags.** The (H, D, M) tags on AC-TF45 to AC-TF61 follow the plan's coverage. Adjust them once the task audit records what actually ran.

The proposed edits touch `README.md`, `AGENTS.md`, `CLAUDE.md`, `docs/V1_SPEC.md`, `docs/DECISIONS.md`, `docs/DESIGN.md`, `docs/DATA_MODEL.md`, `docs/ARCHITECTURE.md` and `docs/ROADMAP.md` under `c:\Users\mmiha\Programming\Dayflow`.
