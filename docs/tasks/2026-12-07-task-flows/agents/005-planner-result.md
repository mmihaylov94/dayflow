# Plan revision 003: delta against revisions 001 and 002

This revision carries the critique dispositions (`decisions/001-critique-dispositions.md`, all findings accepted) into the plan. Implementers receive revisions 001 and 002 with the replacements below applied. Where this text conflicts with an earlier revision, this text wins.

The two biggest fixes replace revision 002's single anchor S:
- The series-start rule now separates three dates: a generation floor, the edited row's slot, and a deadline-offset base. That fixes the lost dated occurrences (B1) and the negative deadline offsets (M1).
- The editor draft now has a full lifecycle: serialised writes, a pre-generated task ID and a stored return context. That fixes the post-Save resurrection and double-create race (M3) and the restore and reminder-tap gaps (M4).

The work split is redone so every slice stays green (M5).

One new code citation was read for this revision: `WeeklyPlannerViewModel.kt:395-424` (`openTaskFromReminder`). The other citations come from earlier reads or from the critic.

---

## A. Section 4: replace revision 002's "Series start" bullet with this rule (B1, M1, Q4)

> **Series start.** This applies to Daily and Choose-days (WEEKDAYS) series when they are created, when a repeat is added to a task that never had a series, and on restart or re-enable. Once per week is covered separately below.
>
> - **Inputs.**
>   - W is the draft's assigned week and T is today. `createTask` and `editTask` receive `today` (slice 0).
>   - P is the chain position, for restart or re-enable only: `old.positionOf(previous.occurrenceDate)`.
>   - "Slot" means every day for Daily, or a selected weekday for WEEKDAYS.
> - **E, the earliest allowed date:** `max(W.monday, T)`, raised to P for restart or re-enable.
> - **F, the generation floor:** the first slot on or after E.
>   - F is the series' `anchor_date` and `start_date`, the start of its grid, and the base of its high-water mark.
>   - The new series is stored with `generated_through = F − 1 day`. Generation therefore produces F and every later slot.
>   - Inside the create, add or restart transaction, generate F through `max(F, end of week(F))` (`GenerationRange` with lower bound `max(F, P) − 1`). The assigned week is then complete before the editor closes.
>   - The edited row already sits on its own slot, and `insertOrIgnore` on `(series_id, occurrence_date)` skips that date.
> - **k, the relocation:** the number of whole weeks from W to week(F).
>   - k = 0 when a slot is left in W.
>   - k > 0 when none is left. That happens for Mon/Wed/Fri chosen on Saturday, or when W lies entirely before today (case c, a P-34 default).
>   - When k > 0, the edited row's week becomes week(F), and its deadline and reminder move forward by k weeks.
>   - When k = 0, nothing about the edited row's week, deadline or reminder changes.
> - **S, the edited row's slot.**
>   - Take the deadline after the k-week shift. If it is a slot on or after F, S is that day. Otherwise, and for an undated draft, S = F.
>   - The edited row moves to `(new series, S)`.
>   - S only places the edited row. It never limits generation.
> - **Deadline offset `due_offset_days`** (null when undated).
>   - The base B is the deadline's own slot: the deadline itself for Daily, or for WEEKDAYS when the deadline's weekday is selected. Otherwise B is the latest selected day before the deadline in that week. If no selected day comes before the deadline, B is the first selected day.
>   - The stored offset is `max(0, deadline − B)`. It is 0 for Daily, and 0 whenever the deadline's weekday is selected.
>   - Each generated occurrence gets the deadline `min(occurrence + offset, Sunday of the occurrence's week)`. A generated deadline therefore never falls before its occurrence date and never leaves its week.
> - **The edited row keeps the deadline the user entered** when k = 0, even when it is earlier than S. It then shows as Overdue. User input is never silently rewritten. This is a P-34 default, covered by AC-TF28e.
> - **Reminder template:** offset from the deadline when the series is dated, otherwise from the occurrence date, as in revision 001. The base is computed from S and the edited row's deadline (or S when undated), within the existing ±6-day window.
> - **Pure helper:** `seriesStart(schedule, week, today, deadline, position): SeriesStart(floor = F, slot = S, weekShift = k, dueOffset)` in `task/Recurrence.kt`. It is used by `createTask`, the add-repeat branch of `editStored`, and `restart`.
>
> **Once per week (WEEKLY)** is not affected by Q4. Its convention is as follows.
> - Occurrence dates are `anchor + 7n`.
> - The anchor is the deadline when the series is dated (v6, offset 0), or W.monday for a new undated series.
> - Restart or re-enable keeps v6 for dated series (anchor = deadline). Undated, the anchor is the edited row's current occurrence date D when it has one, else W.monday.
> - Once-per-week rows never show "Scheduled {day}". The prototype only labels weekday slots (prototype line 260). Details shows "Once per week".
> - Daily and WEEKDAYS rows show "Scheduled {weekday of occurrence_date}".

## B. Section 4: replace revision 002's "Splits" bullet with this (M2)

> **Split ("This and following") anchor, per rule.** The today floor never applies to splits. Every step of `split` other than choosing the anchor is unchanged (`TaskRepository.kt:642-683`):
> - the old piece ends the day before D;
> - its unfinished rows after D are deleted (strict `>`);
> - `clearChainFrom`, `adoptFromChain` and the K-2 regeneration run as before.
>
> That is why Monday and Wednesday survive.
>
> - **Once per week, dated before or after:** the v6 rule. A = D when the deadline is unchanged, otherwise the new deadline (`TaskRepository.kt:631-633,658`), with offset 0. When the edit removes the deadline, A = D and the offset is null. When it adds a deadline to an undated series, A = the new deadline.
> - **Daily and WEEKDAYS, or any split that changes the rule to one of them:**
>   - F = the first slot of the new schedule on or after `max(D, W'.monday)`, where W' is the draft's week.
>   - S is chosen as in the series-start rule with k = 0. When W' is week(D), S = D if D is a slot of the new schedule, otherwise S = F.
>   - The offset base is as in section A.
>   - The new piece's `start_date` stays P (R-7), and generation is bounded below by `max(F, P) − 1`.
> - **The draft's week differs from D's week:** use W' (the prototype anchors at `t.week` when the split date is outside the new week, line 173).
>   - If W' is later than week(D), slots between D and W' are not generated. The user moved the series forward.
>   - If W' is earlier, the edited row may sit before P, which v6 already tolerates when the anchor is a new deadline. No row is generated before P, so preserved occurrences are untouched.
> - **A week-only change** still saves the row alone (v6 `changesSeries`).
>
> **Existing split tests expected to change:**
> - None for WEEKLY splits.
> - Daily splits where the deadline changes now generate from F rather than from the new deadline. Any assertion about the occurrences between D and the new deadline in `TaskSeriesOperationsTest`, `TaskSeriesChainTest`, `TaskSplitContentUnitTest` or `RecurrenceReviewRegressionTest` changes.
> - Tests that create a dated Daily series and expect nothing before the deadline also change (likely `TaskOccurrenceGenerationTest`, `WeeklyPlannerGenerationTest`, `TaskSeriesReminderTest`).
> - **Assumption:** the exact list is confirmed by the first `android-host-tests` run after A's slice 1. A changes only those expectations, and records each one in its result.

## C. Section 4: draft tables, replacing revision 001's `editor_draft` column list (M3, M4, minor 4)

> `editor_draft` (one row with **fixed primary key `id = 1`**, `INTEGER NOT NULL`, written with REPLACE; no CHECK constraint) has these columns:
> - `target_task_id TEXT NULL`: set for an edit.
> - `new_task_id TEXT NULL`: the ID pre-generated when a new-task editor opens.
> - `editor_return TEXT NOT NULL`: one of `week`, `inbox`, `profile`, `review`, `history`, `lists`, `list_detail` or `detail`.
> - `detail_return TEXT NULL`: the details page's own origin, when `editor_return = detail`.
> - `list_id TEXT NULL`.
> - `tab TEXT NOT NULL`: `week`, `inbox` or `profile`.
> - `viewed_week TEXT NOT NULL`.
> - `title`, `category_id`, `notes`, `content_mode`, `week_start NULL`, `due_date NULL`, `repeat_rule NULL`, `weekdays NULL`, `reminder_at NULL`.
> - `more_expanded INTEGER NOT NULL`.
> - `initial_category_id`, `initial_week_start NULL`: the baseline for discard detection on a new task.
> - `updated_at INTEGER NOT NULL`.
>
> `editor_draft_items` is unchanged from revision 001. All values are stable string IDs.

## D. New section 4a: draft lifecycle (M3, M4, minor 8)

> 1. **Serialised writes.**
>    - `RoomEditorDraftStore` runs every `save` and `clear` under one `Mutex`, as a single transaction that writes the row and all items.
>    - The ViewModel owns one `draftJob`. Each draft change cancels it and starts a new one: `delay(400 ms)`, then `save`.
>    - `flushDraft()` (from ON_STOP) cancels and joins `draftJob`, then saves immediately, but only while an editor is open and changed since the last write. With no editor it does nothing.
> 2. **Save, discard and clear.**
>    - Each first cancels and joins `draftJob`.
>    - Save then writes the task. On success it clears the draft. On failure the draft stays.
>    - Discard and close clear the draft. The editor is closed in the UI immediately, and the clear completes in `viewModelScope`.
>    - A debounced write can no longer land after a clear, because every write goes through `draftJob` and the mutex.
> 3. **No double create.**
>    - The new-task editor gets a fresh `TaskId` when it opens. The ID is stored in `new_task_id` and passed to `createTask(draft, today, id)` (slice 0 contract).
>    - When a draft is restored, if `new_task_id` already exists in the database (a crash between Save and clear), the draft is dropped.
>    - `createTask` with an existing ID fails on the primary-key insert and is reported as a storage failure. Restore makes that path unreachable.
> 4. **Restore.**
>    - The ViewModel's `init` starts `loadDraft()` and completes `draftReady: CompletableDeferred<Unit>`.
>    - The draft is dropped when its `target_task_id` is missing or its `new_task_id` exists.
>    - Otherwise the ViewModel restores the tab, the viewed week and the return context, then opens the editor. An edit takes its `initial` values from the stored task. A new task takes its baseline from the `initial_*` columns.
>    - **Fallbacks:**
>      - `list_detail` whose list is gone → `lists`.
>      - `detail` whose details task is gone → `detail_return`, or else `tab`.
>      - Any unknown value → `week`.
>    - Restoring `lists` or `list_detail` asks the Lists ViewModel to open `list_id`. **Assumption:** it exposes an open-list action; B2 confirms or adds one.
> 5. **Reminder taps** now open **details** (D-64), replacing the editor path at `WeeklyPlannerViewModel.kt:414-423`.
>    - `openTaskFromReminder` awaits `draftReady` first.
>    - No editor open → show the task's week or the Inbox and open its details, with details origin set to that tab.
>    - An editor already on that task, or busy → ignored.
>    - An editor with unsaved changes on another task, including a restored draft → "Discard changes?". Discard clears the draft, then opens details. Keep editing does nothing.
>    - A clean editor on another task → close it and open details.
>    - Details already open on another task → replaced.
>    - `WeeklyPlannerOpenTaskTest` is updated.
> 6. **Keyboard.**
>    - Title gets focus and the keyboard opens for every new-task entry: FAB → category, a category's own plus, and a restored new-task draft.
>    - Edit from details and a restored edit draft open with no focus and the keyboard closed.

## E. Section 3: acceptance criteria changes

AC-TF28 stays as amended in revision 002 (clock Monday 7 Dec 2026, undated, three rows). **Replace AC-TF28b and AC-TF28c with:**

- **AC-TF28b (H), undated, Q4:**
  - Clock Thu 10 Dec: Mon/Wed/Fri in the current week gives one row this week, Fri 11 (the edited task). No 7 or 9 Dec row ever appears, including after `prepareOccurrences`, recreating the repository, or browsing back. The week of 14 Dec gets Mon, Wed and Fri.
  - Daily created Thu 10 Dec gives Thu–Sun (four rows).
  - Clock Sat 12 Dec: Mon/Wed/Fri moves the edited row to Mon 14 Dec with the message "Saved to {Dec 14–20, 2026}" and Show.
  - The same task assigned to the week of 14 Dec, created Thu 10 Dec, gives all three rows.
- **AC-TF28c (H), dated Choose days:**
  - Clock Mon 7 Dec, Mon/Wed/Fri due Fri 11: rows Mon 7 (due 7), Wed 9 (due 9) and Fri 11, the edited row (due 11). Next week the same pattern, each row due on its own day.
  - Week of 14 Dec, created Mon 7 Dec, due Fri 18: Mon 14, Wed 16 and Fri 18, each due on its own day.
  - Clock Thu 10 Dec, due Fri 11: only Fri 11 this week.
  - Clock Sat 12 Dec, due Fri 11: the edited row moves to Fri 18, due Fri 18, with its reminder +7 days. Mon 14 and Wed 16 are generated, and the message reads "Saved to {Dec 14–20, 2026}".
  - Deadline weekday not selected: Mon/Wed/Fri due Sun 13, clock Mon 7. The offset is +2 (base Fri), so Mon is due Wed, Wed is due Fri, and Fri is due Sun (clamped within the week). No generated deadline falls before its occurrence date.
- **AC-TF28d (H), restart and re-enable:** re-enabling Mon/Wed/Fri on a stopped Wednesday occurrence with the clock on Monday of that week sets F to Wednesday or later. There is no Monday row in the new piece and no duplicate. Adding a repeat to a task in a week entirely before today moves it to the first slot from today on, with its deadline and reminder shifted by whole weeks (P-34 case c).
- **AC-TF28e (H, P-34), kept past deadline:** clock Thu 10 Dec, a Daily task due Tue 8 created in the current week. The edited row is on Thu 10 and keeps its Tue 8 deadline, so it is Overdue. Generated Fri, Sat and Sun are each due on their own day. With Mon/Wed/Fri due Tue 8, the edited row is on Fri 11, due Tue 8 (Overdue). Next week's rows are due Tue 15, Thu 17 and Sat 19 (base Mon, offset +1).
- **AC-TF30a (H), split per rule:**
  - A dated WEEKLY split that moves the deadline from Fri to Wed re-anchors the grid on Wed, exactly as v6 does. Existing WEEKLY split tests pass unchanged.
  - A WEEKDAYS split on Friday that also changes the Week field to the following week anchors at that week's first new slot. It generates nothing between D and that week, and Monday and Wednesday stay.
- **AC-TF33:** replace with "Daily, dated or undated: every day from F, so all seven for a future week and today through Sunday in the current week, each due on its own day when dated. Once per week, dated: v6 parity. Once per week, undated: one row per week on the anchor weekday, with no 'Scheduled' label."
- **AC-TF23a (H, test dispatcher), draft races:**
  - A debounced write pending at Save never re-creates the draft after Save.
  - The same holds after discard.
  - `flushDraft()` with no editor writes nothing.
  - A crash simulated between task write and clear (task present, draft present) drops the draft on restore. A Notes-mode new task is never created twice.
  - Concurrent `save` and `clear` calls are serialised.
- **AC-TF23b (H), restore context:** each `editor_return` value is restored. Edit-from-details returns to details, then Back returns to `detail_return`. `list_detail` with a deleted list falls back to the Lists overview. A missing target drops the draft.
- **AC-TF23c (H), reminder tap with a draft:** a request that arrives before the draft has loaded is handled after the restore. A tap for another task while a dirty or restored editor is open shows "Discard changes?", and Discard opens that task's details.
- **AC-TF14a (D, M), keyboard:** the keyboard opens and Title has focus after FAB → category, after a category's plus, and when a new-task draft is restored. A restored edit draft has no focus.
- **AC-TF15a (H), relocation from details:** saving from details when Q4 moves the row to the next week returns to that row's updated details, showing the new week, and offers "Saved to {range}" with Show.
- **AC-TF27a (D), weekday chips:** each chip exposes toggleable or selected state and a weekday name in the semantics tree.
- **AC-TF27b (H), repeat descriptions:** `describeRepeat(schedule, deadline?)` returns "Every day", "Once per week" or "Weekly · Mon, Wed, Fri" using locale weekday names, and works without a deadline. It replaces `describeRepeatRule(rule, dueDate)` (`WeekLabels.kt:94`).

## F. Section 5 (ranges): changes (minors 1–3)

- **`describe`:** take the ICU long-form interval (`"yMMMMd"`) and replace the interval separator, with any surrounding spaces, by " to ". en-GB gives "7 to 13 December 2026", en-US "December 7 to 13, 2026". The existing English semantics expectations (`WeekLabelsTest`, `WeekHeaderLabelsTest`, `HeaderSemanticsAcceptanceTest`) stay valid for en-GB.
- **No English fallback in production.**
  - Remove every default `ranges` parameter.
  - `LocalWeekRangeFormat` uses `staticCompositionLocalOf { error("WeekRangeFormat not provided") }`.
  - `EnglishWeekRangeFormat` moves to `commonTest/.../testing/` as a test double.
  - `App.kt` provides the Android formatter, and device tests get it through `App`.
- **Robolectric API coverage:** `AndroidWeekRangeFormatTest` uses `@Config(sdk = [26, 36])` if the API 26 android-all artifact resolves in this setup. Otherwise only sdk 36 runs on the host, and the old-ICU regular-space path is recorded as device-only (Dayflow_API_26 and Dayflow_API_32).

## G. Section 6 (work split): replace with (M5)

| Slice | Owner | Contents | Checks before handoff |
|---|---|---|---|
| **0: contracts** | A | Contracts: `RepeatSchedule`, `TaskDraft.repeat`, `Occurrence.weekdays`, `TaskOperations.createTask(draft, today, id)` and `editTask(id, draft, scope, today)`, `TaskInputField` WEEK/WEEKDAYS/REMINDER, the `EditorDraftStore` interface and `EditorDraft`, the `WeekRangeFormat` interface, the `Category` reorder, `isoWeekNumber` in **`task/WeekStart.kt`** with a test. **Compile-only call-site updates:** `WeeklyPlannerViewModel` and `PlannerUiState.toDraft` (wrap `RepeatRule` in `RepeatSchedule`, pass `uiState.today` and a pre-generated ID; no behaviour change), `FakeTaskOperations`, `AndroidTaskStorage`. **Directly affected test expectations:** category order (`CategoryTest`, `TaskGroupingTest`, `PlannerRowsTest`, `CompactRowAcceptanceTest`) and test call sites of the changed signatures. | `android-host-tests` green, `android-shared-check`. **Freeze F0:** contracts frozen after the coordinator reviews this slice; later changes go through the coordinator. |
| **A1: storage and domain** | A | Schema v7 and migration with test fixtures; `seriesStart` and the split rules; generation; repository; `RoomEditorDraftStore`. Wiring: A owns **`DayflowApplication.kt`** and **`AndroidTaskStorage.kt`** (construct and expose the draft store). A touches no `planner/` file in this slice. | `android-host-tests`, `android-shared-check`, then `android-build` once at the end of the slice (schema export and consistency). Record the changed split and generation expectations (section B). |
| **B1: navigation, picker, Profile, ranges** (in parallel with A1) | B | Header; `WeekPickerDialog` (uses `isoWeekNumber`); `BottomBar`; `ProfileScreen` and deleting `ProfileMenu`; `WeekRangeFormat` Android actual and all range call sites; navigation and picker state in `PlannerUiState` and the ViewModel; `InboxScreen`; `App.kt` (formatter provider, Profile destination). | `android-host-tests`, `android-shared-check`, `android-assemble-debug`. |
| **B2: details, editor, subtasks, draft, recurrence UI** (after A1 and B1 join) | B, or a fresh implementer instance | `TaskDetailScreen`; editor More section and pinned row; inline subtasks; template sheet; Repeat field with chips; draft lifecycle (section D); reminder tap → details; **`App.kt` and `MainActivity.kt`** wiring (draft store parameter, ON_STOP `flushDraft`). | `android-host-tests`, `android-shared-check`, `android-assemble-debug`, then `android-build` on the joined snapshot. |
| **Tests** | Test writer | After F0: commonTest domain tests (`SeriesStartTest`, `IsoWeekNumberTest`). After A1: repository, migration and race-store tests. After B1: picker, navigation and Profile tests. After B2: editor, draft (AC-TF23a–c), details and device tests. | `android-host-tests`; device tests per section 7. |

Only one agent writes a given file at a time. `WeeklyPlannerViewModel.kt` and `PlannerUiState.kt` are written by A only in slice 0, by B1, then by B2.

## H. Section 8 (documentation) and P-34: changes (minors 5–7)

- **DESIGN.md:** add an owner-decision note under "Current design reference", without editing the owner's text. "Q4 (2026-12-07): a Daily or Choose-days repeat created, restarted or re-enabled in the current week starts on the first selected day from today on. The prototype's 'three in that week' holds for a future week."
- **D-64** also records that reminder taps open details, and that the editor now allows clearing an occurrence's deadline while move conflicts still refuse Clear for occurrences (`PlannerUiState.kt:180`).
- **P-34** lists the deviations and defaults pending owner review, each visible in the screenshot comparison:
  1. Mixed date formats: locale ranges next to fixed English day-month dates (e.g. en-US "Dec 7–13, 2026 · Due Fri 11 Dec").
  2. "Saved to {range}" with Show instead of the prototype's auto-navigation after saves not made from details.
  3. Case (c): a repeat whose week lies entirely before today moves forward.
  4. The edited row keeps a user-entered deadline earlier than its slot.
  5. The details progress meter.
  6. The picker visuals.

  The Profile name, draft scope and dash spacing are owner decisions (Q1–Q3), not P-34.

## I. Section 7 (verification): additions (minor 10)

- Host: AC-TF23a–c, AC-TF28b–e, AC-TF30a, AC-TF27b.
- Device harness: AC-TF27a (chip semantics) and AC-TF14a.
- Manual:
  - draft restore through each return path (Weekly, Inbox, details, Lists list detail) after `am kill` and after force-stop;
  - a reminder notification tapped while a dirty editor is open on another task;
  - a dated Mon/Wed/Fri series assigned to next week.

## J. Section 10 (risks): replace revision 002's added row with

> | **Series-start and split regressions** | The generation floor F, the row slot S and the offset base B are kept separate in one pure helper with fixed-clock tests, dated and undated (AC-TF28b–e). WEEKLY keeps v6 rules, so existing WEEKLY tests stay unchanged. Changed Daily expectations are listed explicitly by A1. Splits never use the today floor, and the until-before-D and delete-after-D steps are unchanged, so earlier occurrences survive. |
> | **Draft resurrection or duplicate create** | One debounce job, cancelled and joined before Save, discard and clear. A store mutex. A pre-generated task ID, with the draft dropped when that ID already exists. Race tests with a test dispatcher (AC-TF23a). |
