## Repair round 1 re-review: verdict

The repairs fix what each finding reported, and the scenarios you listed still behave as before. One new minor issue comes from the M1 repair (below). F1 and N2 should stay open on verification only. I had no shell, so every test count and device result here is as the writers reported it, not something I ran.

## Each finding

| ID | Status | Evidence |
|---|---|---|
| **M1** | Closed for the reported scenarios | `splitPlacement` (`Recurrence.kt` 176–235) starts from D when the week is unchanged. `TaskSplitMovedRowTest.kt` checks every date from 30 Nov to 13 Dec (lines 94, 119, 139). The old code started from Mon 7 and dropped Thu 3 to Sun 6, so these tests would fail without the fix. The Friday → Tue/Thu week shift still relocates (`relocates` applies when `week == occurrenceWeek`), and 024's third test exercises it. Writers report no existing expectation changed. |
| **m1** | Closed | `currentDraft()` returns null for an existing task until its checklist loads (`WeeklyPlannerViewModel.kt` 2255). Both open paths (1821 and 2401) reset the flag, and the first load schedules a write (1995). A restored draft keeps its own rows (1990). Two tests exist, for a pending load and a failed load. |
| **m2** | Closed | The ViewModel check (1142–1177) and the repository's `planSplit` call the same function with the same stored and draft values. Both move the reminder by `weekShift` weeks and measure it from `reminderBase`. Only remaining gap: the ViewModel uses the stored week and deadline from when the editor opened, while the repository reads them fresh. If they diverge, storage still refuses the save safely. Three tests exist; the first two would fail on the old check. |
| **m3** | Closed as the disposition asked | `describeTaskRepeat` (`WeekLabels.kt` 100–104) names a dated series by its occurrence weekday. |
| **m4** | Closed | `dropStaleDraft()` (2235–2245) cancels no pending write and keeps `lastWrittenDraft`. Restore does nothing while an editor is open (2317). Three tests are reported. |
| **m5** | Closed (partial disposition) | `startEditing` (718) and `showCurrentWeek` (534) are now `internal`. The new tests exist in `WeeklyPlannerTaskDetailTest.kt` (lines 231, 252, 272), and the plain and week-moving saves were already covered (114, 130). I did not read the test bodies. |
| **D1** | Closed (device result writer-reported) | `touchFocusTarget` (`TaskEditorScreen.kt` 146–147) is on the Week Change button (940), Pick date (1026), the first weekday chip (1111), Set reminder and Change (1171, 1178) and Try again (`ChecklistEditorSection.kt` 100). `EditorFocusAcceptanceTest` passed 10/10 on emulator-5554. |
| **F1** | Fixed in code; acceptance still open | U+200B goes in the display form only (`WeekRangeText.kt` 86), and the other text forms are unchanged. Writer B did not do the 360 dp / 200% text check on screen. Also, whether the line-breaker host test would fail without the fix depends on the host's line breaker, which I could not run. |
| **F2** | Closed; trade-off acceptable | Rows are borderless fields with a leading marker, at least 48 dp, one keyed loop, Next to advance (`ChecklistEditorSection.kt` 154–279). `SubtaskImeAcceptanceTest` passed 4/4. |
| **N1** | Closed | The semantics block now comes before `clickable` (`WeeklyPlannerScreen.kt` 304–313), the click has no label, and the name is unchanged. `HeaderSemanticsAcceptanceTest` passed 4/4 on device. |
| **N2** | Fixed in code; one check not run | Same reordering in `WeekPickerDialog.kt` 209–218; role, selected state and name are unchanged. `WeekPickerSemanticsAcceptanceTest` was not run on a device after this change. |

Accepted or deferred, as before: M1-b (recorded as P-34), m6 and N4 are accepted; N3 is deferred to the TalkBack pass.

## The three trade-offs

- **m1 (title edit not drafted while the checklist loads or failed):** acceptable. Save is already blocked until the load finishes (`WeeklyPlannerViewModel.kt` 756). Any earlier stored draft stays intact, and a successful Try again writes the draft with the title edit.
- **m3 (undated-series limitation):** acceptable to record, but the reason given is wrong. The series table does say whether a series is dated: `task_series.due_offset_days` (`TaskSeriesEntity.kt` 55) is null for an undated series (`TaskRepository.kt` 306, 345). The task model just doesn't pass that on. Passing a "dated" flag through would fix this case. It would also fix the reverse case: a dated series row whose deadline was removed for "This occurrence" now reads "Once per week".
- **F2 (deprecated `BasicTextField(String)` with a narrow suppression):** acceptable. The suppression covers only that one call and has a comment. The risk is that a future Compose version removes the overload.

## New issues from the repairs

1. **Minor (found by reading the code, untested).** Take a row moved by Review and save it with "This and following" and a new deadline. The row moves onto the deadline date, and its original occurrence comes back in the past week. The cause:
   - Because the row's week differs from its occurrence's week, `slot` becomes the deadline (`Recurrence.kt`, the `deadline >= floor && isSlot` branch), while the floor is now D.
   - Generation then starts at D (`TaskRepository.kt` 781), and D is now empty, so a new D is created.

   **Example:** a Daily Wed 2 row moved to the week of 7 Dec, with its deadline changed from Wed 9 to Thu 10. Wed 2 reappears as an unfinished row in Review, and the moved row takes over this week's Thu 10. Before the repair, generation started at Mon 7, so this didn't happen (but Thu 3 to Sun 6 were lost).

   The Choose days version, where the moved row takes over this week's Tue 8, is asserted as intended in `TaskSplitMovedRowTest.kt` 145–163. That test's passing result (Tue 1 and Thu 3 generated in the past week) supports this reading. No test covers the Daily case where D itself comes back.

   **Fix direction:** when the week is unchanged and the row was moved, keep the row on D and store the new deadline on it. Otherwise, have the owner decide and add a test.
2. **Minor, for the owner (already raised in 024).** In a split that moves the row a week, a reminder picked for a day in the new week is moved forward a week again and refused with the "within 6 days" error. The editor and the repository agree on this, but the message may confuse users.
3. **Nit.** The checklist observer now schedules a draft write on every update (1995). That cancels any pending write, including a pending ON_STOP flush, which then waits another 400 ms. The window is small.
4. **Nit.** A subtask row with an error loses its red divider while focused, because the focus tint replaces it. The error text stays.
5. **Risk.** If an editor is open when restore finishes, the stored draft is kept. If the user cancels that editor before its first write, the clear deletes the previous session's draft. The window is only the start-up database read.

## What I could not verify

- **Checks:** all writer-reported: 1625 host tests, `checkSharedSources`, and the device runs, which were on emulator-5554 only, with nothing on Android 8.0. I don't know the exact HEAD state.
- **Device checks not done:** `WeekPickerSemanticsAcceptanceTest` after N2, the F1 visual check at 360 dp / 200%, and the TalkBack pass. The TalkBack pass includes whether the "Add subtask" placeholder is read as a separate item.
- **Unread test bodies:** I read the bodies of the M1 tests only. For D1, m1, m2, m4 and m5 I relied on test names and the writers' descriptions.
- **Possible side effect of D1:** making these buttons focusable may move focus to them on tap, which would close the keyboard.

Files reviewed (all under `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/`):
- `commonMain/kotlin/app/dayflow/task/Recurrence.kt`
- `commonMain/kotlin/app/dayflow/data/TaskRepository.kt`
- `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerViewModel.kt`
- `commonMain/kotlin/app/dayflow/planner/WeekRangeText.kt`
- `commonMain/kotlin/app/dayflow/planner/WeeklyPlannerScreen.kt`
- `commonMain/kotlin/app/dayflow/planner/WeekPickerDialog.kt`
- `commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt`
- `commonMain/kotlin/app/dayflow/planner/ChecklistEditorSection.kt`
- `commonMain/kotlin/app/dayflow/planner/WeekLabels.kt`
- `androidHostTest/kotlin/app/dayflow/data/TaskSplitMovedRowTest.kt`
