Read-only draft for D037. The old strings below come from the files as they stand now. A few edits made after my D028 apply changed them, for example the R-14 wording in PRODUCT_SPEC. Everything marked PENDING is for the coordinator to fill in after the checks.

## docs/DECISIONS.md

**D-35 row.**
old: `and "Show all N" expands inline) and a separate collapsed "Overdue (N)".`
new: `and "Show all N" expands inline and becomes "Show fewer", which restores the preview; the toggle is hidden with three or fewer; Due today rows omit the repeated "Due today" subtitle, which category rows keep) and a separate collapsed "Overdue (N)".`

**P-21 row, five edits.**

1. Heading.
old: `UI choices without a design target, **implementation defaults pending owner review, not approved design** (C-12).`
new: `UI choices without a design target. **Owner-approved on 2026-12-06 (prompt 002):** (a) the Due today overview can be expanded and collapsed: "Show all N" expands it and becomes "Show fewer", which restores the three-row preview, and the toggle is hidden with three or fewer tasks; (b) no "Due today" subtitle on rows inside the Due today overview (the heading and count stay; category rows keep "Due today" and Overdue rows keep their dated labels); (c) Monday is the first calendar column in both picker flows (deadline and first repeat date), while month and weekday names, the selected-date headline and the date-entry format follow the device locale. **All other items are implementation defaults pending owner review, not approved design** (C-12).`

2. Item (1).
old: `its rows reuse the task row without swipe and repeat the "Due today" label; "Show all N" is a text button with no "Show fewer" (only a date change collapses it); "Overdue (N)"`
new: `its rows reuse the task row without swipe (approved (b): no "Due today" subtitle); "Show all N" is a text button that becomes "Show fewer" (approved (a)), and a date change also collapses it; "Overdue (N)"`

3. Item (4).
old: `it follows the device locale (en-US: Sunday-first, "Dec 5, 2026") while the app uses Monday weeks.`
new: `the calendar starts on Monday (approved (c)), implemented by giving the picker the device locale with the Unicode keyword `fw=mon`; names, headline and entry format stay the device locale's (en-US: "Dec 5, 2026", month-first entry). The dialog form, buttons and titles remain a pending default.`

4. Reason column.
old: `All were seen working on the emulator; none is an approved target.`
new: `Items (a) to (c) above are approved. The remaining items were seen working on the emulator and are not approved targets. Emulator evidence for (a) to (c): PENDING. **Known limit (K-6):** Monday-first is verified only on Android 16 (emulator-5554); API 26–33 behaviour of `fw=mon` is not device-verified, and there is no custom calendar fallback.`

5. Counts: none.

**P-22 row, two edits.**

1. old: `Completed rows are adopted into the new piece only when after its anchor, on its grid, within its bounds and not colliding with an existing row on that date. |`
new: `Invariant I-1: within a chain, no chain position after a piece's high-water mark lies in the ranges of two active pieces, so generation can never produce two unfinished rows at one chain position. `clearChainFrom(chain, position, keepSeries, keepRow)` enforces it for split, stop, delete-following and re-enable. Every other active piece reaching the position is ended (if it starts at or after it) or cut back to position − 1 day (if it starts before it), and its unfinished rows from the position are deleted. Completed rows are never deleted. Re-enable keeps the row's own series, so a preserved completed occurrence keeps its rule, id, completion time and edits; the row itself moves to a new piece (K-1). The cleared range is regenerated with no catch-up floor, in (max(anchor, position − 1 day), max(anchor, G*)] where G* is the greatest high-water mark of the cleared pieces, through one helper shared with split (K-2). Adoption is bounded by the position: completed rows dated on or after it, after the anchor, on the new grid and within its bounds, one per date, found by a single chain query used by both split and re-enable. **Agent UX default pending owner review (K-4):** when a task whose own series has ended is saved with a repeat while another active piece of the chain covers its position (`Occurrence.chainActiveAfter`), the editor asks the "This and following" confirmation. |`

2. old: `Covered by 40 host tests in `TaskSeriesChainTest`. **Known follow-up (R-14):** on re-enable, limit adoption to rows at or after the chain position; today earlier completed rows are relinked, with no visible effect. |`
new: `Covered by host tests in `TaskSeriesChainTest` and `RecurrenceReviewRegressionTest` (count PENDING). R-14 is fixed: re-enable no longer relinks earlier completed rows. |`

## docs/DATA_MODEL.md

1. Line 43.
old: `(series ID, occurrence date, rule, series end and whether the chain continues)`
new: `(series ID, occurrence date, rule, series end, whether the chain continues and `chainActiveAfter`: another active piece of the chain starts on or before the row's chain position and has no end or ends on or after it)`

2. Chains paragraph, appended after `inactive pieces are ignored.`:
` Invariant I-1: within a chain, no chain position after a piece's high-water mark lies in the ranges of two active pieces, so generation never produces two unfinished rows at one chain position. Split, stop, delete-following and re-enable first clear the chain from the position (`clearChainFrom`): another active piece reaching the position is ended (starting at or after it) or cut back to position − 1 day (starting before it), and its unfinished rows from the position are deleted. Completed rows are never deleted.`

3. Split row. old: `Completed rows move into the new piece only when after its anchor, on its grid, within its bounds and not colliding with an existing row on that date |`
new: `Completed rows dated on or after the position move into the new piece only when after its anchor, on its grid and within its bounds, one per date (a single position-bounded chain query). The cleared range is regenerated through the same helper as re-enable |`

4. Re-enable row, replace the whole text after the first cell.
old: `Same as a split from that position: the new piece inherits the chain, starts at the chain position and generates after the later of its anchor and position − 1 day. Completed rows of the chain after the anchor and on the new grid move into it, one per date. A moved row can sit beside a completed old row on its new date; that is accepted behaviour (R-6). Limiting the relink to rows at or after the position is a recorded follow-up (R-14) |`
new: `The row's own series is kept as it was (its rule, completed rows and edits are history), and the row moves to a new piece that inherits the chain, starts at the chain position P and has no end. Other active pieces are cleared from P (`clearChainFrom`). Generation then fills (max(anchor, P − 1 day), max(anchor, G*)] with no catch-up floor, where G* is the greatest high-water mark of the cleared pieces, and sets the high-water mark to that bound. Completed rows dated on or after P, after the anchor and on the new grid move into the new piece, one per date; earlier completed rows are not relinked (R-14 fixed). A moved row can sit beside a completed old row on its new date; that is accepted behaviour (R-6) |`

## docs/ARCHITECTURE.md

1. Status line.
old: `with spoken TalkBack not checked. The verified toolchain versions`
new: `with spoken TalkBack not checked. The prompt 002 changes (recurrence repair, collapsible Due today overview, Monday-first date picker) are implemented; their emulator evidence and CI are PENDING. The verified toolchain versions`

2. Overview bullet.
old: `up to `DUE_TODAY_PREVIEW = 3` `DueItem`s, `ShowAllDue`, `OverdueHeader`, `DueFailed`.`
new: `up to `DUE_TODAY_PREVIEW = 3` `DueItem`s (all of them when expanded), `DueTodayToggle(count, isExpanded)` (only with more than three due today; "Show all N" or "Show fewer"), `OverdueHeader`, `DueFailed`. `PlannerRow.showsDueLabel()` is true for `TaskItem` and Overdue `DueItem`s and false for Due today `DueItem`s. `observeDue` resets `isDueTodayExpanded` when three or fewer tasks are due today, and "Show fewer" scrolls the toggle into view if it is not fully visible.`

3. Scope helper.
old: `(`saveScopeChoice`: none, both, or "This and following" only)`
new: `(`saveScopeChoice`: none, both, or "This and following" only; it also asks "This and following" when a task whose own series ended is saved with a repeat and `Occurrence.chainActiveAfter` is true)`

4. New bullet after the Platform date-change hook bullet:
`- **Picker calendar locale.** `rememberMondayFirstCalendarLocale()` is an `expect` composable in `commonMain` (`CalendarLocale.kt`) whose Android `actual` takes the configuration's primary locale and applies the pure `mondayFirstLocale(base)`, which adds the Unicode keyword `fw=mon` and returns `base` unchanged if the locale cannot be rebuilt. The shared `DueDatePickerDialog` (used for the deadline and the first repeat date) builds its `DatePickerState` with that locale, saved through a saver keyed on the locale. Material takes the first grid column from `WeekFields.of(locale)`; names, headline and date-entry pattern follow the device locale. No custom calendar.`

## docs/DESIGN.md

1. Status paragraph.
old: `The overview, the Due date and Repeat rows, the date picker, the scope dialogs, the header's pill shape and padding, and the due-label colour are **implementation defaults pending owner review** (P-21), not approved targets.`
new: `**Owner-approved on 2026-12-06 (P-21):** the collapsible Due today overview ("Show all N" / "Show fewer"), no "Due today" subtitle on Due today overview rows, and a Monday-first calendar in both picker flows. Emulator evidence for these three is PENDING. Monday-first is verified only on Android 16 (emulator-5554); API 26–33 is not device-verified. The rest of the overview (look, position, loading and failure), the Due date and Repeat rows, the picker's dialog form and titles, the scope dialogs, the header's pill shape and padding, and the due-label colour remain **implementation defaults pending owner review** (P-21), not approved targets.`

2. Overview row.
old: `up to three task rows with checkboxes and no swipe, and a text "Show all N" that expands inline.`
new: `up to three task rows with checkboxes and no swipe and without the repeated "Due today" subtitle (the heading says it, and the title uses the freed width). With more than three tasks, a text "Show all N" expands the section inline and becomes "Show fewer", which restores the three-row preview; with three or fewer the toggle is hidden. After "Show fewer" the toggle is scrolled into view if it was not fully visible. Category rows keep "Due today" and Overdue rows keep their dated labels.`

3. Task row.
old: `A task with a deadline shows a text due label under the title: "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec" (P-21).`
new: `A task with a deadline shows a text due label under the title: "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec" (P-21). Rows inside the Due today overview omit it.`

4. Editor row.
old: `Pick date chips (a Material date picker)`
new: `Pick date chips (a Material date picker whose first calendar column is Monday in both flows, with the device locale's month and weekday names, headline and date-entry format; approved 2026-12-06)`

5. Check 5.
old: `Done on the emulator on 2026-12-05 (see the status above). Owner review of the P-21 defaults and a spoken TalkBack pass remain.`
new: `Done on the emulator on 2026-12-05 (see the status above). For prompt 002, also check the collapsed and expanded overview (including 10 or more due tasks or 200% text) and both pickers under en-US and en-GB: Monday first, US entry month-first, UK entry day-first, and the same date after save and reopen. Emulator evidence: PENDING. Owner review of the remaining P-21 defaults and a spoken TalkBack pass remain.`

## docs/V1_SPEC.md

1. Status.
old: `**Not checked:** spoken TalkBack. The seven UI choices in P-21 are implementation defaults pending owner review.`
new: `**Not checked:** spoken TalkBack. The prompt 002 round (recurrence repair, collapsible Due today overview, Monday-first picker; AC-23, AC-30, AC-32, AC-33) is implemented; its emulator evidence and CI are PENDING. Monday-first is verified only on Android 16 (emulator-5554), and API 26–33 is not device-verified. Of the seven UI choices in P-21, the overview collapse, the missing "Due today" subtitle on overview rows and the Monday-first calendar were approved by the owner on 2026-12-06; the rest are implementation defaults pending owner review.`

2. Overview paragraph.
old: `up to 3 shown, "Show all N" expands inline)`
new: `up to 3 shown without a "Due today" subtitle; with more than three, "Show all N" expands inline and becomes "Show fewer", and the toggle is hidden with three or fewer)`

3. AC-23.
old: `shows at most 3 rows, then "Show all N" expands inline. "Overdue (N)" starts collapsed. Both are hidden when empty and absent on other weeks. |`
new: `shows at most 3 rows, then "Show all N" expands inline to all N and the action becomes "Show fewer", which restores the three-row preview without leaving the screen. With three or fewer tasks the toggle is hidden. Completing a task while expanded updates the count and removes the toggle when three remain. Rows inside "Due today" show no "Due today" subtitle and keep an actionable checkbox and title; category rows keep "Due today" and Overdue rows keep their dated labels. "Overdue (N)" starts collapsed. Both sections are hidden when empty and absent on other weeks. |`

4. AC-30. Append to the row text, before the closing ` |`:
` Starting a daily series on Dec 5, completing Dec 8, changing Dec 6 and following to weekly, then setting the preserved Dec 8 occurrence to daily leaves one occurrence per scheduled date, also after repeated generation and a database reopen.`

5. New rows after AC-31:
`| AC-32 | The date picker of the Due date row and the picker for a repeat's first date both start the calendar week on Monday. Month and weekday names, the selected-date headline and the date-entry format follow the device locale: under en-US the entry format stays month-first and under en-GB day-first. Selecting a date, saving and reopening keeps the same calendar date. |`
`| AC-33 | Restarting a stopped series keeps completed history. Completing Dec 8 in a daily series, stopping on Dec 10 and restarting from the Dec 10 occurrence as weekly with Dec 1 as its first due date leaves the completed Dec 8 occurrence with its original rule (Daily in the editor), id, completion time and individual edits. |`

## docs/IMPLEMENTATION_PLAN.md

1. old: `; also the history-relink refinement R-14. The one-week trial`
new: `. The one-week trial`

2. After the `**Not verified.**` bullet, add:
`- **Prompt 002 round (implemented).** Recurrence: duplicate future occurrences after a split followed by a re-enable are prevented (invariant I-1, `clearChainFrom`, floor-free regeneration of the cleared range), and a restart keeps completed history (R-14 fixed). UX: collapsible Due today overview with "Show fewer", no repeated "Due today" subtitle in overview rows, Monday-first calendar in both picker flows. Verification for this round: host tests PENDING [count, failures, lint]; emulator evidence for the collapsed and expanded overview and the en-US and en-GB pickers PENDING; CI on the final PR head PENDING. Known limit: Monday-first is verified only on Android 16 (emulator-5554); API 26–33 is not device-verified.`

3. In the existing **Not verified.** bullet, replace `The seven UI choices (P-21) are implementation defaults pending owner review.` with `Apart from the three items the owner approved on 2026-12-06, the P-21 UI choices are implementation defaults pending owner review, and the K-4 re-enable confirmation (P-22) is an agent default pending owner review.`

## docs/PRODUCT_SPEC.md

1. Delete this sentence from the follow-ups paragraph:
` Also recorded: when a repeat is re-enabled on an occurrence of an ended series, completed rows dated between the new anchor and the chain position could stay in their old series instead of being relinked (R-14; no visible effect today).`

2. FR-11.
old: `unfinished tasks due today and overdue, across all assigned weeks (D-35). |`
new: `unfinished tasks due today and overdue, across all assigned weeks; the Due today section can be expanded and collapsed (D-35). |`

## docs/ROADMAP.md

No change. It never listed R-14, and its v1.1 row stays accurate.

## README.md

Only the count changes.
old: `(598 host tests across 39 suites, 0 failures, 0 skipped; lint 0 errors with the two expected warnings, OldTargetApi and MissingApplicationIcon; verified on the milestone v1.1 snapshot, together with `assembleAndroidDeviceTest`).`
new: `(598 host tests across 39 suites, 0 failures, 0 skipped, on the milestone v1.1 snapshot before prompt 002; lint 0 errors with the two expected warnings, OldTargetApi and MissingApplicationIcon; verified together with `assembleAndroidDeviceTest`. The result for the final PR head is PENDING: [PENDING: host tests, suites, failures, skipped, lint results]).`

## Facts I could not confirm

- **Counts and results:** host test counts, the lint result, emulator evidence and CI for this round are all PENDING placeholders. I invented none.
- **P-21 item mapping:** this assumes the owner's Due today collapse and subtitle choices belong in item (1), and Monday-first in item (4). Items (2), (3), (5), (6), (7) are untouched. The picker's dialog form and titles stay pending.
- **K-1 wording:** "re-enable keeps the row's own series" follows the K-1 text and the D033 table. In the D033 table the row itself moves to a new series N. I worded it so the old series keeps its rule and completed rows. Please check this against `TaskRepository.kt` (`restart`), which I did not re-read.
- **Device tests:** I did not check whether a device harness test was added for the overview toggle or subtitle, so I made no README or device-test list change.
- **API 26–33:** the `-u-fw-mon` behaviour there rests on the source reading in D034, not on any run.
