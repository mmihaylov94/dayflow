Steps 4–5 are implemented. Main sources and `:androidApp` compile and `checkSharedSources` passes. No test task ran, as instructed, and nothing has been seen on a device yet. That includes the AC-17 check that the pinned Cancel/Save row still holds with the keyboard open and the new editor rows.

## Changed paths (D009)
In `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`:
- `planner\WeeklyPlannerViewModel.kt`
- `planner\PlannerUiState.kt`
- `planner\PlannerRows.kt`
- `planner\WeeklyPlannerScreen.kt`
- `planner\TaskEditorScreen.kt`
- `planner\DeleteConfirmationDialog.kt`
- `planner\PlannerText.kt`
- `planner\WeekLabels.kt`
- `planner\PlannerIcons.kt`: adds `Today`, the Material `today` icon v17, copied verbatim from the local Android Studio bundle.
- `App.kt`

Plus `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\MainActivity.kt`. No Gradle or config changes.

## ViewModel public API (for tests)
The constructor is unchanged: `WeeklyPlannerViewModel(tasks, clock, timeZone: () -> TimeZone, coroutineScope)`.

**New actions:**
```kotlin
fun onDateMayHaveChanged()
fun retryDueOverview()
fun toggleDueTodayExpanded()
fun toggleOverdueExpanded()
fun setDueToday()
fun setDueTomorrow()
fun openDuePicker()
fun pickDate(date: LocalDate)
fun dismissDatePicker()
fun clearDueDate()                                   // ignored while repeat != null
fun selectRepeat(rule: RepeatRule?)                  // no due date -> datePicker = RepeatStart(rule)
fun chooseSaveScope(scope: ChangeScope)              // THIS_OCCURRENCE ignored when !allowThisOccurrence
fun dismissScopePrompt()
fun confirmDelete(scope: ChangeScope = ChangeScope.THIS_OCCURRENCE)        // was confirmDelete()
fun confirmEditorDelete(scope: ChangeScope = ChangeScope.THIS_OCCURRENCE)  // was confirmEditorDelete()
```

**State changes (all new fields have defaults, so existing constructors still compile):**
```kotlin
// WeeklyPlannerUiState, appended:
val today: LocalDate = currentWeek.date
val dueOverview: DueOverviewState = DueOverviewState.Hidden
val isDueTodayExpanded: Boolean = false
val isOverdueExpanded: Boolean = false

sealed interface DueOverviewState {
    data object Hidden
    data class Loaded(val dueToday: List<Task>, val overdue: List<Task>)
    data object Failed
}

// TaskEditorState, appended:
val occurrence: Occurrence? = null
val isRecurring: Boolean = false
val datePicker: DatePickerPurpose? = null
val scopePrompt: ScopePrompt? = null
val deleteScope: ChangeScope = ChangeScope.THIS_OCCURRENCE

sealed interface DatePickerPurpose {
    data object Due
    data class RepeatStart(val rule: RepeatRule)
}
data class ScopePrompt(val allowThisOccurrence: Boolean)

// PlannerMessage.DeletionFailed gains: val scope: ChangeScope = ChangeScope.THIS_OCCURRENCE
```

**Rows:**
- New `PlannerRow` types:
  - `DueTodayHeader(count)`
  - `DueItem(task, section: DueSection)`, keyed `due-<id>` or `overdue-<id>`
  - `ShowAllDue(count)`
  - `OverdueHeader(count, isExpanded)`
  - `DueFailed`
- Supporting declarations: `enum DueSection { TODAY, OVERDUE }`, `const val DUE_TODAY_PREVIEW = 3`, and the pure builder `dueOverviewRows(overview, isDueTodayExpanded, isOverdueExpanded)`.
- `WeeklyPlannerUiState.plannerRows()` puts these first only when the selected week is the current week. `plannerRows(content, choices)` and `rowIndexOf` are unchanged.

**Pure helpers:** `describeWeekHeader(selected, current)`, `formatEditorDate(date)`, `describeRepeatRule(rule, dueDate)`, `datePickerMillis(date)`, `dateFromPickerMillis(millis)`.

**`App`:** `App(tasks, backHandler, dateChangeEffect: PlatformDateChangeEffect = {})`, with `typealias PlatformDateChangeEffect = @Composable (onChange: () -> Unit) -> Unit`.

## Behaviour notes for test writing
- **Generation calls.** `prepareOccurrences(today, generationThrough(...))` runs:
  - at start-up;
  - on every week selection, including re-selecting the same week;
  - on every date check;
  - after a save whose saved task `isRecurring` (F-3).
  
  Failures are swallowed (F-4).
- **Midnight timer.** It starts in `init` (`viewModelScope`, `delay(durationUntilNextLocalMidnight(...))`, then `onDateMayHaveChanged()`). Every date check restarts it. With `backgroundScope` it doesn't block `runTest`. But advancing virtual time past midnight fires it, which records an extra prepare call even when the clock hasn't changed.
- **Date change.** When the date changes, the due overview goes back to `Hidden` and is observed again, and both expansion flags reset. A view on the old current week follows to the new one only when no editor, delete dialog or category sheet is open.
- **"Saved to…" (F-8).** It shows only when the saved week isn't the browsed week and the task is new or its week changed. Otherwise the editor closes quietly. A save into the browsed week reveals the task as before.
- **Delete scope.** A non-recurring task always deletes with `THIS_OCCURRENCE`, whatever scope is passed, so `deleteScopes` records `THIS_OCCURRENCE` for it.
- **Overview tasks.** Tasks in the overview count as "shown" for the swipe toggle and for clearing pending deletes, so an editor delete started from the overview is cleared when either list drops the task.

## Obsolete symbols
- **Removed now (no test referenced them):** `PlannerText.THIS_WEEK`, `PlannerText.CURRENT_WEEK_LABEL`.
- **Kept until J2b (tests still reference them):**
  - `describeWeekHeading` and `relativeWeekLabel` (WeekLabelsTest); these keep `PlannerText.CURRENT_WEEK`, `NEXT_WEEK` and `LAST_WEEK` alive;
  - `DayflowTextStyles.weekAction` (DayflowThemeTest);
  - the `headerSecondary` palette colour (DayflowThemeTest), which is now unused in the UI.
  
  Removing the colour also needs a docs change.
- **Device-harness impact:** the "This week" text button is gone. The header range is now a heading named `"{range}, current week"`, or a button `"{range}, Return to current week"` away from it. "Due today" appears both as the section heading and as each row's label. PlannerIconsTest could add `PlannerIcons.Today`.

## Unresolved UX decisions (for owner review)
These have no design target, so I used existing components and theme colours.
1. **Overview look:**
   - "Due today" is styled like a category header showing the name and count, without the toggle or plus.
   - Overview rows reuse the task row without swipe, so items under "Due today" repeat the label "Due today".
   - "Show all N" is a text button. Once expanded there is no "Show fewer" control; only a date change collapses it.
   - "Overdue (N)" looks like a category toggle with a chevron.
   - The overview sits above the "Nothing planned…" line.
   - Nothing shows while the overview loads.
2. **Due date row:** filter chips for Today, Tomorrow and Pick date, plus a Clear text button. The value shows as "Fri 11 Dec 2026" or "None".
3. **Repeat row:** None, Daily and Weekly chips, with the rule in plain words in secondary text below.
4. **Date picker:** Material 3 `DatePickerDialog` with OK and Cancel, titled "Choose a due date" or "Choose the first due date".
5. **Scope dialogs:** stacked full-width buttons.
   - Save asks "This task repeats. Which occurrences should change?" with "This occurrence" (filled) and "This and following" (outlined). When only "This and following" applies, it says "Changing the repeat changes this and the following occurrences."
   - Delete keeps the existing question, with "Delete this occurrence" and "Delete this and following".
6. **Header:** away from the current week, the range and a 20 dp `today` icon form one pill-shaped 48 dp button. The header's bottom padding went from 16 to 12 dp. DESIGN.md's "This week" 24/32 type style no longer applies.
7. **Due label colour:** overdue labels use the error colour plus the word "Overdue". Other due labels use secondary text, and "Due today" has no extra emphasis.

## Checks
- **Command:** `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin --console=plain`, run from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`.
- **Result:** final run exit 0, BUILD SUCCESSFUL in 10s, with no `e:` or `w:` lines. An earlier full run had `compileAndroidMain` and `:androidApp:compileDebugKotlin` both executed and clean.
- **Log:** `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d009-compile.log`
- **NOT RUN:** all test tasks (commonTest, androidHostTest, androidDeviceTest compile and run), `build`/lint, and any emulator or visual check.

## Next action
The test writer adapts the existing tests to the API above, writes the ViewModel and harness tests, and runs the suites at J2b. After that I remove the remaining obsolete symbols, and the docs and emulator acceptance follow at J3. `TaskStoragePersistenceTest.kt` shows as modified in the tree; that change is the test writer's, not mine.
