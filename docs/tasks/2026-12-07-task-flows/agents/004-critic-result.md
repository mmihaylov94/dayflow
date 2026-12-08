# Plan critic report (D004): task-flows, plan revisions 001 and 002

I reviewed the plan against the request, the owner's answers in questions/001, DESIGN.md "Current design reference", the prototype source and the code. The plan's file:line claims that I spot-checked are accurate. That covers the split and stop paths, `deleteUnfinishedAfter` (strict `>`), the completion flags and `canMoveToInbox`.

The serious problems are concentrated in two places. The first is the rule for where a new series starts (revision 002 rewrote it after the owner's Q4 answer). The second is the editor draft lifecycle. The UI flows are mostly covered.

## Blocker

**B1. The revised series-start rule loses earlier occurrences of dated Daily and Choose-days series.**
- **Evidence:** Revision 002 §2 says "The series anchor and its `start_date` are S, and its high-water mark is S. The grid never has a date before its anchor." S is the edited row's slot, which is the deadline's weekday whenever that day is selected.
- **Consequence:** Take a Mon/Wed/Fri task with a Friday deadline. In a future week, S is Friday, so Mon and Wed are never generated. That contradicts case (a) ("every slot of W is generated") and DESIGN.md:27. Created on Monday of the current week, the same task loses today's and Wednesday's rows.
- **Prototype:** it keeps these two things separate. `first = t.week` is the lower bound for generation (prototype lines 179-180 and 132), while `anchorDay` only sets the deadline offset and the edited row's slot.
- **Not caught by tests:** every Q4 acceptance criterion (AC-TF28b, AC-TF28c) uses an undated task.
- **Fix:**
  - Use a separate generation floor F, the first selected day on or after E, for `start_date`, the start of the grid and the high-water base.
  - Keep S only for placing the edited row and as the base of `due_offset_days`. `insertOrIgnore` on `(series_id, occurrence_date)` stops S being duplicated.
  - Add dated cases to AC-TF28b and AC-TF33, for example "Mon/Wed/Fri due Fri, next week → 3 rows due Mon/Wed/Fri" and "created Monday → Mon, Wed and Fri all exist".

## Major

**M1. Combined with the today floor, deadline offsets can be negative, so occurrences are overdue from the start.**
- **Example:** a dated Daily due Tuesday, created on Thursday of the same week. S is Thursday (today), so the offset is −2. Every later occurrence falls due two days before its own date. Monday rows are clamped to Monday, so the gap is not even consistent. The edited row keeps its occurrence on Thursday with a Tuesday deadline.
- **Cause:** the prototype computes the offset against `anchorDay`, which is the deadline's weekday when that day is selected (prototype lines 137-140 and 175-176). So the offset is 0 there. The today floor is what turns it negative.
- **Fix:**
  - Compute `due_offset_days` against the deadline's own slot (0 for Daily, or when the deadline's weekday is selected), not against S.
  - When writing each occurrence, never let its deadline fall before its occurrence date.
  - Decide whether the edited row keeps the past deadline the user entered (shown as Overdue) or moves to S. Add an acceptance criterion for this.

**M2. Rewriting the split anchor changes shipped behaviour for existing dated series.**
- **Shipped rule:** "A is the occurrence date D when the due date is unchanged, … else the new due date" (TaskRepository.kt:631-633, 658).
- **Plan:** revision 001 anchors every split at D or the next selected day. For Once per week it never says what counts as a "slot".
- **Consequence:** a dated Weekly series whose deadline moves from Friday to Wednesday under "This and following" would keep Friday occurrence dates with offset −2, instead of moving the grid to Wednesday as v6 does. That contradicts "v6 weekly series keep their meaning exactly" and the claim that existing suites pass unchanged.
- **Week change in the same edit:** the plan ignores a split where the user also changed the Week field. The prototype anchors at `t.week` when the split date is outside the new week (line 173).
- **Fix:**
  - Specify the anchor per rule. Once per week, dated, keeps the v6 rule. Daily and Choose days use the slot rule.
  - Define what happens when the draft's week differs from D's week.
  - List the existing split tests that are expected to change.

**M3. The editor draft can come back after Save, and a new task can then be saved twice.**
- **Race:** a debounced autosave (about 400 ms) still pending after Save or discard clears the draft brings it back. Nothing in the plan cancels or serialises it.
- **Not atomic:** Save and draft clearing are separate steps ("in the same flow", §10). A crash between them leaves a draft for a task that was already created.
- **Consequence:** with `target_task_id = NULL`, restoring that draft and saving creates the task again. Checklist-mode tasks are only protected by accident, because reused item IDs make the insert fail (TaskRepository.kt:245). Notes-mode tasks would duplicate.
- **Fix:**
  - Cancel and join the debounce job before Save, discard or clear, and route every draft write through one mutex or a single-threaded scope.
  - Either clear the draft inside the same Room transaction as the task write (both live in `DayflowDatabase`), or store a pre-generated task ID in the draft and drop the draft when that ID already exists.
  - Add host tests with a test dispatcher for "debounce fires after Save" and "flush on ON_STOP with the editor closed".

**M4. Draft restore is under-specified for return paths and for reminder taps.**
- **Return paths:**
  - The plan stores a single `origin`. Edit-from-details needs both the details target and the details page's own origin.
  - Lists → Open task needs the list context, and the Lists ViewModel is reset when you leave Lists (App.kt:114-116).
  - The prototype persists `editingFrom`, `origin`, `listId` and the `before` baseline, and falls back to `lists` when the list is gone (lines 188 and 900-902).
- **Reminder taps:**
  - `openTaskRequest` can arrive while the draft is still loading asynchronously, so either the details page or the restored editor wins at random.
  - The existing unsaved-editor handling (pendingOpenTask plus the discard confirmation, WeeklyPlannerViewModel.kt:414-423) has to be redefined for details.
- **Fix:**
  - Add the missing return-path columns (or one composite origin) and define the fallbacks.
  - Finish loading the draft before handling `openTaskRequest`.
  - State that a reminder tap for a different task while a draft is open goes through the discard confirmation.

**M5. The work split cannot stay green between slices, and implementer B's share is too large.**
- **Slice 0 breaks the build:** it changes `TaskDraft.repeat` to `RepeatSchedule?`, adds `today` to `createTask` and `editTask`, and reorders `Category`. That breaks compilation of `WeeklyPlannerViewModel.kt` (owned by B), `FakeTaskOperations` and many existing host tests. It also breaks the ordering assertions in CategoryTest, TaskGroupingTest and PlannerRowsTest.
- **No owner for the fallout:** nobody is assigned the call-site and expectation updates, yet §7 requires `android-host-tests` to pass after each slice.
- **B is overloaded:** B owns both slices. That is the ViewModel (about 1,800 lines), PlannerUiState, every screen, the IME-sensitive row editor, the draft logic and the lifecycle hook.
- **Wiring has no owner:** A owns `AndroidTaskStorage.kt`, while B owns `androidApp` and the `App` parameters.
- **Fix:**
  - Slice 0 includes compile-only call-site updates and the directly affected test expectations, done by A.
  - Dispatch B's work as two sequential, separately verified slices. B1 is navigation, picker, Profile and ranges. B2 is details, editor, subtasks and draft, possibly with a fresh instance.
  - Name the owner of the `DayflowApplication` and `App` draft-store wiring, and settle where `isoWeekNumber` lives (planner or `task/`) now.

## Minor

1. **Spoken ranges regress.** The shipped accessible name is "7 to 13 December 2026" (WeekLabels.kt:32-33). The ICU long form uses a dash (plan §5). Since the UI is English-only, replace the interval separator with " to " in `describe`, and keep the existing semantics tests.
2. **The English fallback is overbuilt and risky.** Default parameters `ranges: WeekRangeFormat = EnglishWeekRangeFormat` (§5) let production call sites keep English without anyone noticing, which defeats "throughout the app". Remove the defaults, make the CompositionLocal default fail fast, and keep the English formatter only as a test double.
3. **Robolectric only covers API 36.** `robolectric.properties` sets `sdk=36`, so `AndroidWeekRangeFormatTest` exercises API 36's ICU (thin spaces) only. The regular-space path on older ICU is device-only unless you add `@Config(sdk = [26, 36])`. Record it accordingly.
4. **`CHECK(id = 1)` can't be declared on a Room entity, and AutoMigration won't create it.** Use the fixed key 1, as the plan already allows.
5. **Mixed date formats on one line.** Locale ranges sit next to fixed English day-month dates. In en-US the details line would read "Dec 7–13, 2026 · Due Fri 11 Dec", while the prototype formats every date through `Intl` (for example line 332). Either extend the locale formatting or record this as a P-34 deviation, because acceptance compares screenshots.
6. **"Saved to" is a deviation, not an assumption.** The prototype navigates to the saved week after any save not made from details (lines 253-254), not only after list saves. Keeping "Saved to" with Show is defensible, but record it in P-34 for the owner.
7. **DESIGN.md:27 now contradicts Q4.** It still says Mon/Wed/Fri "creates three … in that week", and the prototype generates every selected day (`first = t.week`). Add an owner-decision note under the reference instead of leaving the two in conflict, so work that starts from the prototype isn't misled.
8. **Keyboard rule is too narrow.** §10 says to open the keyboard "only for EditorTarget.New after category selection". DESIGN.md:18 also requires it for a category's own plus. Also decide whether a restored new-task draft opens the keyboard.
9. **Undated Once per week is inconsistent.** A new series is placed on Monday, but a split puts it at D. That gives inconsistent "Scheduled {day}" labels. Pin one convention.
10. **Verification gaps:**
    - no host tests for the draft races (M3);
    - no device semantics check that the weekday chips report their selected state;
    - no dated Choose-days acceptance criteria (B1, M1);
    - no case for the Q4 relocation when saving from details;
    - `describeRepeatRule(rule, dueDate)` (WeekLabels.kt:94) needs a form without a deadline, and the plan doesn't list it.

## Assumption verdicts

| Assumption | Verdict |
|---|---|
| Reminder taps open details | Reasonable, but it changes shipped behaviour: `openTaskFromReminder` currently opens the editor (WeeklyPlannerViewModel.kt:400-423). Record it under D-64, update WeeklyPlannerOpenTaskTest, and settle the unsaved-editor interaction (M4). |
| Robolectric's ICU supports `DateIntervalFormat` | Likely holds: the android-all jars include `android.icu`, and minSdk 26 is fine. Only the sdk 36 data is exercised (minor 3). Confirm with the first test run. |
| Clear stays refused for occurrences | Acceptable, no change needed (`canClear` is at PlannerUiState.kt:180). Note in the log that the editor will now allow clearing an occurrence's deadline. |
| "Saved to" with Show | Keep it, but log it as a deviation for the owner (minor 6). |
| The new editor doesn't force the keyboard open today | Not checked, low risk. |

The request's carry-in requirement is already met: the coordinator's walk records that the owner's DESIGN.md and prototype were committed unchanged in a6c184b. All nine flows and the acceptance and delivery items have a home in the plan. The gaps are in how the plan specifies recurrence and the draft, not in missing flows.

Files referenced:
- C:/Users/mmiha/Programming/dayflow-task-flows/docs/tasks/2026-12-07-task-flows/agents/002-planner-result.md
- C:/Users/mmiha/Programming/dayflow-task-flows/docs/tasks/2026-12-07-task-flows/agents/003-planner-result.md
- C:/Users/mmiha/Programming/dayflow-task-flows/docs/task-flow-prototype.html
- C:/Users/mmiha/Programming/dayflow-task-flows/docs/DESIGN.md
- C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt
- C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Recurrence.kt
- C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt
- C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/WeekLabels.kt
- C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/androidHostTest/resources/robolectric.properties
