# Code review D018: task-flows at c8db9f3

**Verdict:** I found one major data-safety defect and several minor ones. I did not confirm any check results: I had no shell, so I could not run git or Gradle. Every pass or fail figure in the brief is still what the writers reported. I reviewed the files directly in `C:/Users/mmiha/Programming/dayflow-task-flows`, not a git diff. All paths below are under `apps/mobile/composeApp/src/` unless shown in full.

## Major

**M1. A "This and following" edit of an occurrence that was moved to a later week permanently deletes the unfinished occurrences in between.**
- **Where:** `commonMain/kotlin/app/dayflow/data/TaskRepository.kt`, `planSplit` lines 837–844 and `split` lines 773–781.
- **The code:**
  ```kotlin
  val floor = firstSlotOnOrAfter(schedule, if (week < occurrenceWeek) week.date else maxOf(date, week.date))
  val placementUnchanged = schedule == stored.occurrence?.schedule && week == stored.weekStart && due == stored.dueDate
  ```
  `split` then calls `deleteUnfinishedAfter(old, D)`, which deletes by `occurrence_date > D`. The new piece generates only from `max(F, P) − 1`.
- **Scenario (normal entry points):**
  1. A Daily series has an unfinished Wed 2 Dec row.
  2. Review "Move to…" moves that row to the week of 7 Dec. Its occurrence date stays 2 Dec.
  3. With today Mon 7 Dec, the user opens it (details, then Edit task), renames it and picks "This and following".
  4. Result: F = Mon 7 and the row stays on D = Wed 2. The old series ends Tue 1, and the unfinished rows for Thu 3 to Sun 6 are deleted. That includes any of them the user had also moved into this week.
  5. Nothing regenerates those four days, because the new grid starts at Mon 7. They are lost for good.
- **Compared with v6:** v6 anchored at D and regenerated from D + 1, so those rows survived.
- **The same path without a rename:** a schedule change on such a row has the same effect.
- **Why the tests miss it:** the existing test `renamingADailyOccurrenceWithAMovedDueDateLosesNoOccurrence` (`TaskSeriesChainTest.kt:394`) moves Sun 13 to Tue 15, so there are no days in between to lose.
- **What it breaks:**
  - the "never lose occurrences" data-safety requirement;
  - plan revision 002's rule that missed occurrences between D and today are regenerated;
  - the premise on which decision 003 accepted deviation 4 ("prevents a rename from losing an occurrence").
  - Plan revision 003 section B does accept skipped slots when W′ is later than D's week, but its reason is "the user moved the series forward". Here the user changed nothing about the week in this save.
- **Fix direction:**
  - When the week was not changed in this save (`placementUnchanged`, or `week == stored.weekStart`), compute F from D rather than from `max(D, W′.monday)`, or keep the v6 range starting at D.
  - Add a test with a gap of at least one day, including rows moved there by Review.
  - Raise the explicit week-change case with the coordinator or owner too: it also deletes rows the user had moved.

## Minor

**m1. A restored edit draft can delete every checklist item.**
- **Where:** `WeeklyPlannerViewModel.kt` lines 1937, 2221–2252 and 1981.
- **How:**
  - `openEditor` schedules a draft write at once.
  - `currentDraft()` has no `isChecklistLoaded` guard, so if the checklist fails to load, or the process dies before it loads, the draft is stored with `items = []`.
  - After a restart, the restored editor keeps its own rows (`if (editor.isRestored) editor.fields`). The checklist now loads, Save is unblocked, and `saveChecklist` deletes every stored item.
- **What it breaks:** this contradicts the KDoc at lines 1961–1962 ("a draft without the stored items can never delete them") and AC-TF21.
- **Likelihood:** low; it needs a storage read failure or a kill inside the load window.
- **Fix direction:** skip draft writes while an existing checklist task has not loaded, or mark the items as not loaded in the draft.

**m2. The ViewModel's reminder pre-check and the repository's split placement disagree, which produces a save failure that Retry can never fix.**
- **Where:** `WeeklyPlannerViewModel.kt:1150–1168` against `TaskRepository.kt:837–850`.
- **How they differ:** the ViewModel ignores `placementUnchanged` (where S = D), the earlier-week floor (W′.monday) and `weekShift`.
- **Example:**
  1. Take an undated Daily row for Mon 30 Nov that was moved to the week of 7 Dec.
  2. Change only its reminder to Fri 11 Dec 09:00 and save with "This and following".
  3. The repository measures from D = 30 Nov, an offset of +11 days, and throws `IllegalArgumentException`. The ViewModel measures from Mon 7, an offset of +4, and lets the save through.
  4. The save fails with STORAGE_ERROR, and its Retry banner always fails again.
- **Fix direction:** share one pure placement helper between the repository and the ViewModel.

**m3. The details page describes Once per week from the row's deadline, not the series' weekday.**
- **Where:** `WeekLabels.kt:91`.
- **Effect:** after a "This occurrence" deadline move it reports the wrong day ("Weekly · Wed" for a Friday series).
- **What it breaks:** AC-TF27b and plan section A both say "Once per week". The writer reported this as B2 deviation 1, but the wrong-day case is new.

**m4. A dropped stale draft can cancel a fresh editor's pending write.**
- **Where:** `WeeklyPlannerViewModel.kt:2281–2282` and `2204–2218`.
- **How:** when a stale draft is dropped during start-up restore, `clearStoredDraft()` cancels the pending write of an editor the user opened meanwhile and resets `lastWrittenDraft`. That editor's draft is not saved until its next change.
- **Likelihood:** low.

**m5. Editor tests mostly use an entry point production no longer reaches.**
- About 130 commonTest calls go through `startEditing` (`WeeklyPlannerViewModel.kt:719`).
- Production reaches the editor only through details (`fromDetail = true`), which takes a different `onSaved` branch (lines 2070–2087). Most editor, recurrence and reminder ViewModel tests therefore check a close path users never see.
- `startEditing` and `showCurrentWeek` (line 535) are dead production API.
- **Fix direction:** open editors in tests through `openTask` then `editFromDetail`, and remove both functions or make them internal.

**m6. Daily-create parity is no longer tested.** `TaskOperationsParityTest` series "H" was switched from DAILY to WEEKLY because the fake cannot model first-week generation (A1 report).

## Nits
- **Header button** (`WeeklyPlannerScreen.kt:299–311`): "choose week" is spoken twice, once in the content description and once in the click label. The node is both heading and button, and the plan's "dialog semantics" were not applied.
- **Weekday chips** (`TaskEditorScreen.kt:1101–1107`): `FilterChip` already exposes selected; adding Role.Checkbox and `toggleableState` may double the announcement. Check during the deferred TalkBack pass.
- **Week picker rows** (`WeekPickerDialog.kt:207–216`): the click is declared twice, by `selectable` and again in `clearAndSetSemantics`.
- **Crash between commit and clear on an edit:** the editor reopens with the pre-save fields, for example the week before a relocation, marked as restored. Saving again could move the task back. The window is tiny.

## Additions to the known items
- **D1, likely cause (unconfirmed):** Compose `TextButton` and `FilterChip` are not focusable in touch mode, so `requestFocus()` silently does nothing. `bringIntoView()` still runs, so the control becomes visible but stays unfocused.
  - The same applies to Due date (`TaskEditorScreen.kt:1017`) and Reminder (lines 1162 and 1169), plus the existing Try again button (`ChecklistEditorSection.kt:88`).
  - Fix direction: give the targets `focusProperties { canFocus = true }` (or `focusable()`) and check the result of `requestFocus()`.
- **F1, cause:** the same-month form "Dec 7–13, 2026" has no space after the dash.
  - `rangeForDisplay` (`WeekRangeText.kt:65–81`) turns every other space into a no-break space, so the only break point is after a dash between digits.
  - The platform line breaker did not take it, so the text broke mid-token instead.
  - Fix direction: insert U+200B after the dash in the display form only, leaving `format()` unchanged.

## Focus areas checked and found sound
- **Migration 6→7:**
  - It only adds columns and tables, and the post-migrate step runs in the migration transaction.
  - `due_offset_days = 0` gives parity, because every v6 series was dated.
  - There is no `tasks` rebuild and no destructive fallback.
  - The draft tables use a fixed key of 1 and store ids only.
- **Series start:**
  - `seriesStart` and `planNewSeries` keep F, S, k and the offset separate.
  - F through Sunday is generated in the same transaction.
  - Restart is raised to P, and catch-up can never generate before the anchor.
  - `generatedDueDate` is clamped to Sunday and never earlier than the occurrence.
- **Same-week split:** Monday and Wednesday are preserved, and the weekShift fix from decision 003 is applied with the deadline and reminder.
- **Draft store and lifecycle:**
  - The store uses a mutex and immediate transactions.
  - The ViewModel keeps a single `draftJob`, cancelled and joined before the task write, and clears only after success.
  - A flush during a save is overtaken by the post-save clear.
  - The pre-generated `newTaskId` is reused for retries, and restore drops the draft when that id already exists or the target is missing.
  - Reminder taps await `draftReady`.
- **Completion:**
  - The repository logic is unchanged, and saving rows never completes a task.
  - Added items reopen a completed task, including on the split, restart and add-repeat paths.
  - Ticks on the details page persist immediately.
- **Navigation:** the Back order, `listTab` and the viewed week behave as planned, and details close first.
- **Profile:** the disabled rows expose `disabled()` with no click action.
- **Offline and shared code:** the manifest still has no network permission, and commonMain has no `android.*`, `java.*` or `dalvik.*` imports.
- **Preserved behaviour:**
  - Move conflicts are unchanged, and Clear is still refused for occurrences.
  - The due overview and Overdue logic are unchanged.
  - "Scheduled" is hidden for Once per week.

## Not reviewed or only skimmed
- `EditorScope.kt` and `TemplatePickerSheet.kt`.
- The BottomBar, Inbox, Review, History and Lists text diffs.
- Unused strings in `PlannerText`.
- `7.json` compared with the entities.
- The fidelity of `FakeTaskOperations` and `FakeEditorDraftStore`.
- New DAO queries other than the delete and adopt queries.
- Any androidMain reminder changes.
- Test files, which I only spot-checked.
