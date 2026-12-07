Slice B1 is finished and all three checks plus the device-test compile pass. I compiled the device tests but did not run them, as the brief says. No commit, push or branch switch, and no frozen contract changed.

## Check results (in `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile`)
| Check | Result |
|---|---|
| `./gradlew.bat :composeApp:testAndroidHostTest` | BUILD SUCCESSFUL: 1436 tests, 0 failures, 0 skipped. New classes: `WeeklyPlannerWeekPickerTest` 12, `AndroidWeekRangeFormatTest` 7, `WeeklyPlannerNavigationTest` 11, `WeekLabelsTest` 9, `WeekHeaderLabelsTest` 11 |
| `./gradlew.bat :composeApp:checkSharedSources` | BUILD SUCCESSFUL (forced re-run with `--rerun`) |
| `./gradlew.bat :androidApp:assembleDebug` | BUILD SUCCESSFUL, run again after a final unused-import removal |
| `./gradlew.bat :composeApp:assembleAndroidDeviceTest` | BUILD SUCCESSFUL; the two rewritten device tests compile |

The last edit was removing one unused import from `WeeklyPlannerScreen.kt`. I rebuilt `assembleDebug` after it but did not re-run the host tests.

## Formatter outputs verified (`AndroidWeekRangeFormatTest`, Robolectric sdk 36 ICU)
| | en-US | en-GB |
|---|---|---|
| Same month (exact) | `Dec 7–13, 2026` | `7–13 Dec 2026` |
| Cross-month* | `Sep 28 – Oct 4, 2026` | `28 Sept – 4 Oct 2026` |
| Cross-year* | `Dec 28, 2026 – Jan 3, 2027` | `28 Dec 2026 – 3 Jan 2027` |
| Spoken | `December 7 to 13, 2026`, `September 28 to October 4, 2026` | `7 to 13 December 2026`, `28 December 2026 to 3 January 2027` |
| Month title | `December 2026` | `January 2027` |

\* For these rows, thin, narrow and no-break spaces were turned into regular spaces before comparing.

The tests also check three more things:
- **Display form:** it can only wrap at the dash. Same month gives `7–13\u00A0Dec\u00A02026`.
- **Spoken form:** it never contains a dash.
- **Time zones:** dates do not shift when the default zone is `Pacific/Kiritimati` or `Pacific/Pago_Pago`.

These outputs come from the Robolectric ICU at sdk 36 only, not from a device, and not at API 26.

## Changed files (relative to `apps/mobile/composeApp/src/`)
**New**
- `androidMain/kotlin/app/dayflow/planner/WeekRangeFormat.android.kt`: the Android version of the range formatter. It uses ICU interval formats "yMMMd" and "yMMMMd", and "yMMMM" for the month title. It runs in GMT, rebuilds when the locale changes, and locks each ICU call.
- `commonMain/kotlin/app/dayflow/planner/WeekRangeText.kt`: the shared range formatter provider, plus pure text helpers (find the dash, join it, speak it, keep dates on one line).
- `commonMain/kotlin/app/dayflow/planner/WeekPickerDialog.kt`: the week picker, plus `weekPickerRows(month)` for its grid.
- `commonMain/kotlin/app/dayflow/planner/ProfileScreen.kt`: the Profile page.
- `commonTest/kotlin/app/dayflow/testing/EnglishWeekRangeFormat.kt`: the English test double (en-GB shapes).
- `commonTest/kotlin/app/dayflow/planner/WeeklyPlannerWeekPickerTest.kt`: picker grid and picker state.
- `androidHostTest/kotlin/app/dayflow/planner/AndroidWeekRangeFormatTest.kt`: the outputs above.

**Deleted**
- `commonMain/.../planner/ProfileMenu.kt` (unstaged deletion; the index is untouched).

**Modified, main code**
- `App.kt`: provides the formatter and draws the Profile page. It wires the picker and passes the formatter to snackbar text.
- `PlannerUiState.kt`:
  - Profile added to the tabs and destinations; Review, History and Lists belong to the Profile tab.
  - New fields `listTab` (where Back from Profile goes) and `weekPicker` (picker state with `WeekPickerPurpose.Browse`).
  - The Profile menu flag is removed.
- `WeeklyPlannerViewModel.kt`:
  - Picker actions added; the Profile menu actions are removed.
  - Back closes the picker first. From Review, History or Lists it goes to Profile, and from Profile to the last of Weekly and Inbox.
  - Changing tabs closes the picker; the picker counts as "something open" for date-change handling.
- `WeeklyPlannerScreen.kt`:
  - The range is fully rounded and clickable on every week, with click label "Choose week". It has no Today icon or profile slot.
  - The picker opens with "Show week".
- `InboxScreen.kt`: Profile button removed.
- `BottomBar.kt`: three enabled tabs.
- `ListScreen.kt`: new panel-shape parameter.
- `PlannerIcons.kt`: Today and Unavailable removed; seven Profile icons added (LogOut mirrors in right-to-left layouts).
- `PlannerText.kt`: new strings and labels. Message functions now take the range formatter.
- `WeekLabels.kt`: the English range functions are gone. New `describeWeekHeader(selected, current, ranges)`.
- Range call sites switched to the provided formatter:
  - `WeekChooserSheet.kt`, `ReviewScreen.kt`, `DeadlineConflictDialog.kt`;
  - `lists/ui/ListsText.kt`, `ListDetailScreen.kt`, `ImportTasksScreen.kt`;
  - `TaskEditorScreen.kt` and `ChecklistEditorSection.kt`, where the compiler forced the change.

**Modified, tests**
- Twelve common tests only pass `EnglishWeekRangeFormat` to message functions: `ListsRowsTest`, `ListsViewModelTest`, `PlannerTextTest`, and the Completion, Editor, Expansion, Inbox, Lists, OpenTask, Review, ValidationFocus and WeekNavigation planner tests.
- The two device tests `androidDeviceTest/.../acceptance/HeaderSemanticsAcceptanceTest.kt` and `NavigationSemanticsAcceptanceTest.kt` are rewritten for the new header and Profile page.

## Intentionally changed expectations (old → new, with the reason)
1. **`PlannerTextTest`, `WeeklyPlannerExpansionTest`:** "Saved to 14 – 20 Dec 2026." → "Saved to 14–20 Dec 2026.". The old English formatter is gone, and the double follows production: no spaces around a same-month dash.
2. **`WeeklyPlannerWeekNavigationTest`:** "4 – 10 Jan 2027" → "4–10 Jan 2027". Same reason.
3. **`WeekHeaderLabelsTest`:**
   - The other-week suffix ", Return to current week" → ", choose week".
   - The current week "…, Current week" → "…, Current week, choose week".
   - The count of names ending in the suffix went from 6 to 7.
   - Reason: the range is now a picker button on every week.
4. **`WeekLabelsTest`:** rewritten. Tests of the removed English formatter are replaced by tests of the text helpers and the test double's shapes.
5. **`PlannerIconsTest`:** the Today checks are replaced by the new icons, plus a check that LogOut mirrors. Reason: the Today icon was removed.
6. **`WeeklyPlannerNavigationTest`:** the Profile menu and Unavailable tests are replaced by bar-order, Profile tab, Back-order and over-editor tests. Reason: the menu was removed.
7. **`WeeklyPlannerListsTest`:**
   - `openingListsRecordsTheDestinationAndBackReturnsToTheSameWeek`: Back now lands on Profile with the same week. I added a second Back that lands on Weekly with the same week, so the test is stronger.
   - `theEditorDoesNotOpenIfTheUserLeftListsWhileTheTaskWasRead`: the destination after Back is Profile instead of Week. The no-editor assertion is unchanged.
8. **`WeeklyPlannerReviewTest.openingSelectingClearingAndGoingBackWriteAndGenerateNothing`:** the destination after Back is Profile instead of Week. The no-writes and same-week assertions are unchanged.
9. **Device `HeaderSemanticsAcceptanceTest`:**
   - The current week was a heading with no click action; it is now a button with click label "Choose week".
   - The "Return to current week" behaviour is replaced by picker tests: open on the viewed week, Next week then Show week, and Cancel keeps the week.
   - Names are computed with the platform formatter in the activity's locale.
10. **Device `NavigationSemanticsAcceptanceTest`:**
    - The disabled "Unavailable" item → a selectable Profile tab.
    - The menu → the Profile page, with Log out disabled.
    - Back from Review → Profile, then the tab Profile was opened from, then Weekly.

## Deviations, with reasons
- **The picker is a bottom sheet** despite the name `WeekPickerDialog`, matching the prototype.
- **Profile uses a square panel**, matching the prototype.
- **Edits outside the listed call sites:** `TaskEditorScreen.kt` and `ChecklistEditorSection.kt` needed the formatter because the message functions now take it. I also touched `ListDetailScreen.kt` and `DeadlineConflictDialog.kt`. These are range-text changes only.
- **The Today and Unavailable icons and their strings are removed**, because nothing uses them now.
- **The Inbox header has no Profile button.** Profile is now a tab.
- **`showCurrentWeek` is kept** in the ViewModel. The UI no longer calls it, but existing tests use it.
- **The test double says "Sep" where real en-GB ICU says "Sept".** Common tests do not depend on platform month abbreviations, so I left the double simple.
- **Line endings:** this worktree's working copy is LF throughout, including files I did not touch, so I did not convert anything to CRLF.

## Notes for B2 (reusing the picker in the editor)
- **Picker purpose:** add `WeekPickerPurpose.Editor`, or keep the picker state in the editor, and add the new case to `confirmWeekPicker()`'s `when`. Today Browse calls `showWeek`.
- **Blocked over the editor:** `openWeekPicker()` currently refuses to open while the editor, delete confirmation or category chooser is open. Either relax that guard for the Editor purpose or add a separate open action.
- **Use week:** call `WeekPickerDialog(..., confirmText = PlannerText.USE_WEEK, ...)`. Put a Move to Inbox action in `extraContent` when the task can move to the Inbox.
- **Opening week:** open on the task's assigned week, or the current week for an Inbox task, with `month = selected.date.yearMonth`.
- **Reusable as-is:** the dialog takes no ViewModel and every action is a callback. The row helper and the row accessible name already work for either purpose.
