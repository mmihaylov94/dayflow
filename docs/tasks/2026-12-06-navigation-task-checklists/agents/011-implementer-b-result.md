UI part 1 is in place and the module compiles. My D008 run had made no edits before the rate-limit stop, so all of this was written in the D011 resume. Nothing I edited is outside my ownership. The test source sets will not compile against these changes until the test writer updates them (the J2 renames are listed below).

**Checks** (from `apps/mobile`):
- `./gradlew :composeApp:compileAndroidMain :androidApp:compileDebugKotlin :composeApp:checkSharedSources --console=plain`: BUILD SUCCESSFUL.
- `./gradlew :composeApp:compileAndroidMain --rerun`: BUILD SUCCESSFUL. The only warning is the existing deprecation in `WeekChooserSheet.kt`.
- **Possible overlap:** I waited for Implementer A's builds before starting. Even so, a Dataflow Gradle client may still have been running during my runs: a process count showed 1 and Kotlin reported "multiple daemon sessions". If those results matter, rerun the compile once the checkout is quiet.
- **NOT RUN:** host tests (not assigned), compiling the test source sets, device and visual checks.

**J2 names for the test writer:**
- **State:** `WeeklyPlannerUiState.tab: PlannerTab` and `isProfileMenuOpen`. `enum PlannerTab(destination) { Week, Inbox }`. `destination` stays. While Review, History or Lists shows, `tab` holds the tab it was opened from.
- **View model:**
  - `selectTab(PlannerTab)` replaces `openInbox()`. `navigateBack()` replaces `returnToWeek()`: it closes the menu first, then returns to the originating tab, Inbox goes to Weekly, and on Weekly it does nothing.
  - New: `openProfileMenu()` and `dismissProfileMenu()`. `openLists()`, `openHistory()` and `openReview()` keep their names.
  - **Show guard:** `showTaskInWeek` and the Show branches of `onMessageAction` (SavedToWeek, SavedToInbox, MovedTasks) do nothing while `editor != null`.
  - Opening any editor sets `message = null` and closes the menu. `App` also dismisses a visible Lists snackbar.
- **Pure functions:**
  - Header: `relativeWeek(selected, current): RelativeWeek?` with `RelativeWeek { CURRENT, NEXT, PREVIOUS }`. `describeWeekHeader` now reads range, then label, then "Return to current week"; for example "7 to 13 December 2026, Current week". `PlannerText.relativeWeekLabel` returns the label.
  - Rows: `compactDueLabel(task, RowDateStyle, today, WeekdayNames): CompactDueLabel(text, spoken)?` and `compactDetail(task, today): CompactDetail?`. `RowDateStyle` is `WEEKDAY`, `DATE` or `NONE`. `PlannerRow.dateStyle()` replaces `showsDueLabel()`.
  - Weekday names: `WeekdayNames(short, full)` with `WeekdayNames.English`. The Android actual is `rememberWeekdayNames()`, and `weekdayNames(Locale)` is internal in androidMain.
- **Lists:** `ListsMessage.Imported(id, added, alreadyOnList, repeatedInSelection, missing)`.
- **Removed:** `PlannerShortcut`, `plannerShortcuts`, `shortcuts()`, `PlannerText.shortcutText`, `shortcutLabel`, `REVIEW`, `HISTORY`, `LISTS` and `CURRENT_WEEK_SUFFIX`, and `PlannerIcons.History` and `Checklist` (no longer used).
- **Device test names:** "Profile", "Unavailable", "Inbox", "Weekly", and the five menu texts.

**Stale-state messages:** importing into a deleted list and adding an item to a deleted list already showed "This list no longer exists." and kept the input, so I made no change there.

**Layout and copy defaults I chose (for P-33 / owner review):**
- The Inbox header has the Profile button and the "Inbox" title, with no Back arrow. System Back goes to Weekly.
- The disabled bar item has no visible label, only its "Unavailable" name.
- Menu entries are text only, with no icons.
- The relative label uses `bodyMedium` in `headerSecondary`.
- The Profile button pushes the range about 24 dp off centre.
- Weekdays follow the device locale; month names stay English.
- The year is also added to the grandfathered "7 Dec" form when it differs from this year.
- The second line combines "Overdue · Notes".
- An empty checklist shows "Checklist · 0/0".
- Spoken forms: "Due Friday 11 December" and "Checklist, 1 of 3 items checked".
- An import that adds nothing says "No items were added."
- The longer import message still uses the short snackbar duration.

**Requests to other owners:**
- **Test writer:** update the tests that use the removed or renamed names: `PlannerRowsShortcutsTest` (delete), `PlannerTextTest`, `PlannerIconsTest`, `WeekHeaderLabelsTest`, `PlannerRowsDueTest`, `ListsViewModelTest`, `HeaderSemanticsAcceptanceTest`, and any test that calls `returnToWeek` or `openInbox`, such as `WeeklyPlanner*Test` and `WorkedExampleIntegrationTest`.
- **Documentation phase:** DESIGN.md still describes the shortcut row and says there is no relative label.

**Next action:** the coordinator resumes me for part 2.

**Files** (under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\`):
- New:
  - `commonMain\kotlin\app\dayflow\planner\WeekdayNames.kt`
  - `androidMain\kotlin\app\dayflow\planner\WeekdayNames.android.kt`
  - `commonMain\kotlin\app\dayflow\planner\CompactDueLabel.kt`
  - `commonMain\kotlin\app\dayflow\planner\BottomBar.kt`
  - `commonMain\kotlin\app\dayflow\planner\ProfileMenu.kt`
- Changed:
  - `commonMain\kotlin\app\dayflow\App.kt`
  - In `commonMain\kotlin\app\dayflow\planner\`: `PlannerUiState.kt`, `WeeklyPlannerViewModel.kt`, `WeeklyPlannerScreen.kt`, `InboxScreen.kt`, `ListScreen.kt`, `ReviewScreen.kt`, `PlannerRows.kt`, `WeekLabels.kt`, `PlannerText.kt`, `PlannerIcons.kt`
  - In `commonMain\kotlin\app\dayflow\lists\ui\`: `ListsUiState.kt`, `ListsViewModel.kt`, `ListsText.kt`
