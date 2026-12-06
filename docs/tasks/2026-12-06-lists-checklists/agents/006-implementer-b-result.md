I've built my whole slice, and it compiles against implementer A's actual interface. The planner-side changes, `ListsViewModel`/`ListsUiState`, the Overview, List detail, checklist detail, trip (preparing and in progress), Import, the dialogs and the `App`/`MainActivity`/harness wiring are all in. There is no drag reordering: items move with Move up/down, from the row menu and as accessibility actions (allowed by the brief).

**Heads-up for the test writer:** adding `PlannerShortcut.Lists` after History breaks four existing assertions in `commonTest/.../planner/PlannerRowsShortcutsTest.kt`. They need `PlannerShortcut.Lists` / "Lists" appended:
- `theRowAlwaysHasInboxAndHistoryAndHidesReviewAtZero`
- `reviewAppearsBetweenInboxAndHistoryWithItsCount`
- `beforeTheListsLoadInboxHasNoCountAndReviewIsHidden`
- `theStateExtensionUsesTheStatesLists`

**Checks** (run from `apps/mobile`, with no other Gradle client running):
- `.\gradlew.bat :composeApp:compileAndroidMain` passed. The only warning is an existing deprecation in `WeekChooserSheet.kt:58`.
- `.\gradlew.bat :androidApp:compileDebugKotlin` passed.
- `.\gradlew.bat :composeApp:compileAndroidDeviceTest` passed. This covers `AcceptanceSupport.kt` and the commonTest tree as it stood then.
- Host tests, the full `build`, lint and any device or visual check were not run.

**New files** in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/lists/ui/`:
- `ListsUiState.kt`
- `ListsViewModel.kt`
- `ListsRows.kt`
- `ListsText.kt`
- `ListsOverviewScreen.kt` (it also holds `ListsDestination`, the dispatcher `App` calls)
- `ListDetailScreen.kt`
- `TripScreen.kt`
- `ImportTasksScreen.kt`
- `ListDialogs.kt`

**Edited files:**
- `composeApp/src/commonMain/kotlin/app/dayflow/App.kt`
- In `composeApp/src/commonMain/kotlin/app/dayflow/planner/`: `PlannerUiState.kt`, `WeeklyPlannerViewModel.kt`, `PlannerRows.kt`, `PlannerText.kt`, `PlannerIcons.kt`, `WeeklyPlannerScreen.kt`, `WeekChooserSheet.kt`, `CategoryChooserSheet.kt`, `InboxScreen.kt` and `ReviewScreen.kt` (chooser call only in the last two)
- `androidApp/src/main/kotlin/app/dayflow/MainActivity.kt` (the `App` call only)
- `composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/AcceptanceSupport.kt`

**Planner API:**
- `PlannerDestination.Lists`; `PlannerShortcut.Lists` (key `"shortcut-lists"`, after History, checklist icon v3 copied verbatim from the Android Studio bundle)
- `fun openLists()`: guarded like the other navigation.
- `fun openTaskInPlace(id: TaskId)`: opens the editor over the current screen without navigating.
  - Nothing opens if an editor is open, or if the screen changed while the task was being read.
  - A missing task shows `OpenedTaskMissing`; a failed read shows `OpenTaskFailed(id, taskId, inPlace = true)`, whose Retry calls it again.
- `fun showTaskInWeek(week: WeekStart, category: Category, taskId: TaskId)`: the SavedToWeek Show path, which now calls it.
- `WeekChooserSheet(week, isBusy, title, confirmText, currentWeek, onPreviousWeek, onNextWeek, onSelectWeek, onConfirm, onDismiss)`
- `CategoryChooserSheet(onChoose, onDismiss, title = PlannerText.CHOOSE_CATEGORY)`

**`ListsViewModel(lists: ListOperations, clock: Clock, timeZone: () -> TimeZone, coroutineScope = …)`**, state in `uiState: ListsUiState`:
- **Navigation:** `openList(ListId)`, `openImport()`, `back()` (does nothing on the Overview; `App` then returns to the week), `reset()`, `retryLists()`, `retryDetail()`, `retryImportCandidates()`
- **Overview:** `openNewList()`, `updateNewListName(String)`, `selectNewListKind(ListKind)`, `createList()`, `dismissNewList()`, `requestRename(ListSummary)`, `updateRenameName(String)`, `saveRename()`, `dismissRename()`, `requestDeleteList(ListSummary)`, `confirmDeleteList()`, `dismissDeleteList()`
- **Items:** `updateQuickAdd(String)`, `submitQuickAdd()`, `toggleChecked(ListItem)`, `toggleDoneExpanded()`, `moveItem(ListItem, toIndex: Int)`, `requestEditItem(ListItem)`, `updateItemEditTitle(String)`, `saveItemEdit()`, `dismissItemEdit()`, `requestDeleteItem(ListItem)`, `confirmDeleteItem()`, `dismissDeleteItem()`
- **Schedule as task:** `requestSchedule(ListItem)`, `chooseScheduleCategory(Category)`, `moveScheduleToPreviousWeek()`, `moveScheduleToNextWeek()`, `selectScheduleWeek(WeekStart)`, `confirmSchedule()`, `dismissSchedule()`, `acknowledgeOpenTaskRequest(Long)`
- **Import:** `toggleImportSelection(Task)`, `confirmImport()`
- **Trip:** `startTrip()`, `toggleSkipped(TripItem)`, `toggleBought(TripItem)`, `updateExtra(String)`, `submitExtra()`, `removeExtra(TripItem)`, `startShopping()`, `changeItems()`, `requestFinishTrip()`, `confirmFinishTrip()`, `dismissFinishTrip()`
- **Messages:** `onMessageAction(ListsMessage)` runs Retry only; `App` handles Show on `Scheduled` by calling `planner.showTaskInWeek`. `onMessageShown(ListsMessage)`.
- **State fields:** `screen`, `lists`, `detail`, `isDoneExpanded`, `newList`, `rename`, `deleteListConfirm`, `itemEdit`, `deleteItemConfirm`, `finishTripConfirm`, `schedule` (`ChooseCategory` or `ChooseWeek`, each with a `token`), `quickAdd`/`extra` (`TextEntry(text, problem, isSaving)`), `importCandidates`, `importSelection`, `isImporting`, `pending: Set<String>` plus `isPending(...)`, `message`, `openTaskRequest`.
- **Behaviours to test:**
  - `AlreadyScheduled` closes the flow, and sets `openTaskRequest` only if that same flow is still open.
  - `reset()` clears every dialog, the schedule flow, the import selection, the quick-add/extra text and `openTaskRequest`. It returns to the Overview and stops observing the open list (`detail` goes back to Loading); the lists overview stays observed.
- **Pure row builders:** `listDetailRows(items, kind, isDoneExpanded)`, `tripRows(trip)`, `Trip.unboughtCount()`, `importRows(candidates, existingTitles, selection)`.

**Copy I invented [AD]** (all in `ListsText`):
- **Overview:** "Couldn't load your lists." and "More actions for “{name}”".
- **New list dialog:**
  - Labels: "Name", "Kind", "Create", "Creating…".
  - List help: "Keep items across weeks. Check them off or schedule them as tasks."
  - Shopping list help: "Your usual items, reused for every shopping trip."
  - Checklist help: "The same items every time, such as packing."
- **Other dialogs:** "Rename list", "Edit item", "Title" and "Couldn't save. Try again." (a dialog's or field's storage failure; Save tries again).
- **List detail:**
  - "Add item", "No items yet.", "Couldn't load this list." and "This list no longer exists."
  - Row menu: "Edit", "Move up", "Move down".
  - Checkbox names: "Check off “{t}”" / "Uncheck “{t}”".
  - Done heading spoken as "Done, N items".
  - Scheduled label: "Scheduled · {range}" uses the full range, for example "14 – 20 Dec 2026".
- **Schedule as task:** "Scheduling…".
- **Trip:**
  - "Tap an item to skip it this time." and "Nothing to show. Use Change items to choose items."
  - Shopping list wording: "Mark “{t}” not bought" and the "Bought" mark while preparing.
  - Checklist wording: "Mark “{t}” done" / "Mark “{t}” not done", "1 item not done." and the "Done" mark.
  - Preparing: "{t}, skipped for this trip" and "Include “{t}” in this trip".
  - "Remove “{t}”".
- **Import:**
  - "No tasks to add yet.", "Couldn't load your tasks.", "Adding…" and "Add to list" (shown when nothing is selected).
  - Spoken names: "…, already on the list" and group headings like "{range}, N tasks".
- **Snackbars:** "Couldn't add “{t}”.", "Couldn't update “{t}”.", "Couldn't move “{t}”.", "Couldn't delete “{t}”.", "Couldn't remove “{t}”.", "Couldn't schedule “{t}”.", "Couldn't add the tasks.", "Couldn't save the change." and "This list no longer exists."
- **Within the plan's [AD] items:** "Shopping list · 3 items · Trip in progress" also shows "Trip in progress" for Checklists, and "This item no longer exists." is the plan's wording.

**Where I differed from the plan, or chose a default [AD]:**
1. **No drag.** Reordering is Move up/down only, and moves to the neighbour in the same section, so a move is always visible. `ReorderableList.kt` was not created.
2. **Swipe only on List rows.** `SwipeActionRow` always has both directions, and Shopping list and Checklist rows have nothing to do on a left-to-right swipe. Their delete is in the row menu.
3. **New list.** List is preselected, and a newly created list opens straight away.
4. **Dialog failures stay in the dialog.** A storage failure shows inline and Save is the retry; all other writes post a Retry snackbar.
5. **Trip details.** Extras can be removed only while preparing. "Bought (N)" is a plain heading, not collapsible. "Finish trip" is offered only once the trip is in progress, as the plan describes.
6. **Small API changes.**
   - `PlannerMessage.OpenTaskFailed` gained `inPlace: Boolean = false`.
   - `PlannerIcons` also gained `MoreVert` and `Close`, verbatim from the same bundle.
   - `CategoryChooserSheet`'s title has a default value, so its existing callers did not need editing.
7. **Harness.** `AcceptanceSupport` passes `FakeListOperations(tasks = fake)` rather than `FakeListOperations()`, so linked tasks and the planner share one fake.
8. **`showTaskInWeek` doesn't check for an open editor**, exactly like the SavedToWeek Show it replaced.
9. **Line endings.** The scripted edits rewrote some edited files with LF endings. Git's `autocrlf` keeps the diffs clean.

**Open items:** device and visual acceptance for the new screens was not run. That covers 200% text, 360 dp, landscape with the keyboard open on quick-add, dark theme and TalkBack.
