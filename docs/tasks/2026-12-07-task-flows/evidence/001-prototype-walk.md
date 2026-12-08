# Prototype walk before planning

Recorded by the coordinator on 2026-12-07, before the planner was dispatched.

## Method

- Source read in full: `docs/task-flow-prototype.html` (owner file, committed unchanged in a6c184b).
- Interactive walk: the Claude in Chrome extension timed out injecting into the page, so the walk used headless Microsoft Edge driven through the DevTools protocol by [prototype/cdp-walk.mjs](prototype/cdp-walk.mjs). The page was served from `docs/` on a loopback HTTP server. Viewport 412 × 915 CSS px (Pixel 8 width), mobile emulation, device scale 2, so the prototype rendered its full-screen phone layout without the desktop rail or device frame. Local storage was cleared first (seed data).
- Locales: en-US (full walk) and en-GB (same walk; three screenshots kept).
- Clicks were issued through DOM `click()` on `data-act` controls and typing through `input` events. This exercises the prototype's logic and rendering, not touch gestures or a real IME.

## Screens captured

`prototype/en-US/` (log: `walk-log.txt`): 01 Weekly current week · 02 week picker (Dec 2026, ISO weeks 49–53, the whole row selected) · 03 picker after month forward with a row picked · 04 Weekly after Cancel (week unchanged) · 05 Next week caption · 06 distant week (no caption) · 07 Profile · 08 Weekly after Profile (distant week preserved) · 09 Inbox · 10 back to current week through the picker · 11 category picker (order Work Tasks, Personal Development, Fitness, Events, Shopping, Random) · 12 new editor (Title focused) · 13 Subtasks with one typed row and the appended empty row (2 inputs, focus kept on "Subtask 1") · 14 template sheet (all items preselected, "Use 4 items") · 15 template applied · 16 More expanded · 17 Weekly → Choose days Mon/Wed/Fri, no due date · 18 saved: three Fitness occurrences "Scheduled Mon/Wed/Fri · Checklist · 0/5", not in Due today · 19 Thursday shop details · 20 every item checked → "Task completed" · 21 Edit task from details (no focused input) · 22 editor Week picker ("Use week") · 23 after Cancel/More/Save the edit returned to details.

`prototype/en-GB/`: 01, 02, 19. Range formatting in Chromium's `Intl.DateTimeFormat.formatRange`: en-US "Dec 7 – 13, 2026", en-GB "7 – 13 Dec 2026" (thin spaces around the en dash in both).

## Observations relevant to planning

- Profile has a Back arrow and the bottom bar; Back returns to the last tab. Profile rows: Lists, Completion history, Review unfinished tasks (enabled, chevron), Categories, Profile settings (disabled), Log out pinned at the bottom (disabled). The prototype name is preview data.
- Weekly header: chevrons and one fully rounded range button on every week; caption only for the current, next and previous weeks.
- Week picker (browse and editor): selected-week line, This week / Next week, month arrows, "Wk" column, adjacent-month dates muted, Cancel and Show week / Use week. Editor picker adds "Move to Inbox" for non-repeating tasks outside a series. Move (Inbox/Review) and list scheduling keep the arrow chooser.
- Editor validation order: title, category, repeat needs a week, at least one weekday, deadline within the week, reminder in the future, repeating reminder within six days of the deadline. A failure inside More expands it and focuses the control.
- Rows for weekday occurrences show "Scheduled Mon" in the metadata line; details show "Weekly · Mon, Wed, Fri · This occurrence: Mon".
- Completed task in the editor with a new unchecked row shows "Adding items reopens this task."; all remaining rows checked on an open task shows "Every remaining item is checked. You can complete this task after saving."
- Saving from details returns to details; saving from a list returns to the task's week (or Inbox) with "Saved to {range}" and Show.

Not exercised: swipes, the reminder clock, real keyboard/IME composition, draft recovery after reload, the Friday "This and following" change. Those are covered by the source reading and are Android acceptance items.
