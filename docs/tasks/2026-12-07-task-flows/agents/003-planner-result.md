# Plan revision 002: delta against revision 001

Source: the owner's answers in `docs/tasks/2026-12-07-task-flows/questions/001.md`. Only the items below change; everything else in revision 001 (`agents/002-planner-result.md`) stands. No files were re-read for this delta.

The owner confirmed my defaults for Q1, Q2 and Q3. Q4 went the other way: a new Daily or Choose-days series skips days already before today. That changes the series-start rule, one domain contract, three ACs and the decisions list. Splits are not affected.

## 1. Section 9 (clarification questions): replace the whole section with

> **9. Decided by the owner (questions/001.md, 2026-12-07)**
> 1. **Profile name:** the card shows "Dayflow user" with the generic avatar. Nothing is stored and there is no settings screen.
> 2. **Draft recovery:** Room tables `editor_draft` and `editor_draft_items` in schema v7. The draft survives system kill, force-stop and swipe-away, and is silently restored into the editor on the next launch if its target task still exists.
> 3. **Range punctuation:** spaces (U+0020, U+2009, U+202F) around the dash are removed for same-month ranges only ("Dec 7–13, 2026", "7–13 Dec 2026"). Cross-month and cross-year ranges keep the platform spacing.
> 4. **First week of a Daily or Choose-days series: only today onward.** See section 4, "Series start".
>
> No open questions remain. One rule is an implementation default awaiting owner review (P-34): what happens when the assigned week lies entirely before today (section 4, case c).

## 2. Section 4: replace the "Anchor of a new series" bullet with

> - **Series start (Q4).** This applies when a series is created: on create, when a repeat is added to a task that never had a series (`editStored` `previous == null`), and on restart or re-enable (`restart`). Splits do not use it (see below).
>   - Definitions:
>     - W is the draft's assigned week and T is today.
>     - P is the row's chain position. It applies only to restart or re-enable, where it is `old.positionOf(previous.occurrenceDate)`.
>     - The earliest allowed date E is `max(W.monday, T)`, raised to P for restart or re-enable.
>   - **Daily and WEEKDAYS:**
>     - The edited row's slot S is the deadline's weekday if that day is a slot and on or after E. Otherwise S is the first slot on or after E.
>     - The series anchor and its `start_date` are S, and its high-water mark is S. The grid never has a date before its anchor (`Recurrence.kt:21-31`), so the days skipped before S are never generated, not even by catch-up.
>     - Case (a): W is in the future. Then E = W.monday and every slot of W is generated.
>     - Case (b): W is the current week. Then E = T and only slots from today on are generated. A series created on Thursday for Mon/Wed/Fri starts on Friday. Daily always has today as a slot, so the row never moves.
>     - Case (c): W lies entirely before today (P-34 default). E = T, so S is the first slot from today on.
>     - When no slot is left in W (for example Mon/Wed/Fri chosen on Saturday, or case c), S falls in a later week. The edited row moves to that week, and its deadline and reminder shift by the same whole number of weeks, so the deadline stays inside the row's week. The ViewModel's existing `weekChanged` path then shows "Saved to {range}" with Show (`WeeklyPlannerViewModel.kt:1782-1785`).
>     - If S stays in W, the row keeps its deadline as entered. `due_offset_days` = deadline − S, clamped per occurrence as in revision 001.
>   - **Once per week:** not affected by Q4. Dated, the anchor is the deadline, as in v6. Undated, the anchor is W.monday. A Once-per-week row is never moved by the series-start rule.
>   - **Restart or re-enable:** raising E to P means the restarted piece never anchors before the stopped row's chain position, so it cannot collide with an old-series row on an earlier slot.
>   - **Contract change (slice 0):** `TaskOperations.createTask(draft, today: LocalDate)` and `editTask(id, draft, scope, today: LocalDate)`. The ViewModel passes `uiState.today` after `syncToday()`, the same way `prepareOccurrences(today, through)` already gets it. `FakeTaskOperations` is updated by implementer A. The pure helper `seriesStart(schedule, week, today, preferred, position?)` lives in `task/Recurrence.kt` and is host-tested.
> - **Splits ("This and following") are unchanged by Q4.**
>   - The new piece anchors at D, the split occurrence's date, when D is a slot of the new schedule. Otherwise it anchors at the first new slot after D.
>   - The edited row is never moved earlier than D. It can only land on a date before today if the user is editing an occurrence that is itself in the past.
>   - The old piece still ends the day before D and loses only its unfinished rows after D. Monday and Wednesday stay, finished or not.
>   - Missed occurrences the old piece had already generated between D and today are regenerated on the new grid (the existing GenerationRange/K-2 behaviour). Applying the today floor here would silently drop them.

## 3. Section 3 (acceptance criteria): changes

- **AC-TF28: replace the first sentence with:** "With the test clock fixed at Monday 7 Dec 2026 09:00 local, the undated Mon/Wed/Fri task assigned to that week produces exactly three rows (Mon 7, Wed 9, Fri 11), each with `due_date` null and distinct `occurrence_date`." The rest of the AC is unchanged. The device check for AC-TF28 also needs a device date of Monday 7 Dec 2026 or a later week (see section 4 of this delta).
- **New AC-TF28b (H):**
  - Clock Thursday 10 Dec 2026: creating an undated Mon/Wed/Fri task in the current week stores one row, the edited task, on Fri 11 Dec. No row for 7 or 9 Dec ever exists, even after `prepareOccurrences`, recreating the repository, or browsing back to that week. Next week gets Mon 14, Wed 16 and Fri 18.
  - Daily created on Thursday 10 Dec gives exactly four rows that week (Thu to Sun).
  - Clock Saturday 12 Dec: Mon/Wed/Fri in the current week moves the edited row to Mon 14 Dec in the week of 14 Dec, shifts any deadline and reminder by +7 days, and the message reads "Saved to {Dec 14–20, 2026}" with Show.
  - The same task assigned to the week of 14 Dec, created on Thursday 10 Dec, gives all three rows.
- **New AC-TF28c (H):**
  - Re-enabling Mon/Wed/Fri on a stopped Wednesday occurrence while the clock is Monday of that week anchors at Wednesday or later, never Monday, and creates no duplicate.
  - Adding a repeat to a task in a week entirely before today moves it to the first slot from today on (P-34 default).
- **AC-TF30: append:** "The Friday split behaves the same when the clock is Friday or a later day. The split never applies the today floor and never moves the edited row earlier than its own occurrence date."
- **AC-TF33: replace** "Daily, undated: seven undated rows per assigned week (subject to Q4)" **with** "Daily, undated: seven undated rows for a future assigned week, and only today through Sunday for the current week (AC-TF28b). Every later week has seven."

## 4. Section 7 (verification): change

Under the Pixel_8 manual list, replace "More expanded with Weekly → Choose days Mon/Wed/Fri and no deadline · the three occurrences" with:

> "More expanded with Weekly → Choose days Mon/Wed/Fri and no deadline, assigned to **next week** (three occurrences regardless of the device's weekday), plus the same task in the **current week**, checking that only days from today on appear. Record the device date. The Thursday and Saturday cases are host-tested (AC-TF28b); setting the emulator date (`adb root` and `date`) is optional."

## 5. Section 8 (documentation): changes

- **D-60** also records the "Dayflow user" fallback name (owner decision).
- **D-62** records same-month dash spacing (owner decision).
- **D-66** records that the draft survives kill and force-stop (owner decision).
- **D-67** adds: "A new, added, restarted or re-enabled Daily or Choose-days series starts on the first selected day from today on in the current week. Splits keep their occurrence date (owner decision Q4)."
- **P-34** covers the remaining implementation defaults pending owner review: the details progress meter, the picker visuals, and the case (c) relocation of a repeat whose week lies entirely before today. It no longer covers the fallback name.
- DATA_MODEL and V1_SPEC describe the series-start rule above.

## 6. Section 10 (risks): add one row

> | **Today floor dropping or duplicating occurrences** | The floor applies only when a series is created, restarted or re-enabled, through one pure helper with fixed-clock tests (AC-TF28b/c). The anchor is the first generated date, so catch-up cannot backfill skipped days. Restart is raised to the chain position P. Splits keep the existing regeneration, so missed occurrences are never silently dropped. |

## 7. Section 6 (work split): change

- **Slice 0** adds the `today` parameter on `createTask` and `editTask`, plus the `seriesStart` helper signature.
- **The test writer** adds `SeriesStartTest` (commonTest) and the fixed-clock cases in `TaskWeekdaySeriesTest` (androidHostTest).
