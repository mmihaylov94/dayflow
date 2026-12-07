## D013 result (W-impl-b, UI part 2)

**Outcome:** UI part 2 is done and the main code compiles. All three goal items are in place: the checklist editor, the deadline-conflict flow (editor, Inbox Schedule, Review bulk) and the grandfathered-row notice. Nothing has been tested at runtime or on a device yet.

**Changed files** (under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\`):
- `App.kt`
- `planner/PlannerUiState.kt`
- `planner/WeeklyPlannerViewModel.kt`
- `planner/TaskEditorScreen.kt`
- `planner/PlannerText.kt`
- `planner/WeekLabels.kt` (`formatShortDate`)
- `planner/EditorScope.kt`
- `planner/InboxScreen.kt`
- `planner/ReviewScreen.kt`

**New files:**
- `planner/ChecklistEditorSection.kt`
- `planner/DeadlineConflictDialog.kt`

**Checks run:**
- Before building I confirmed no Gradle client was running in this checkout (only idle daemons).
- From `apps/mobile`: `./gradlew :composeApp:compileAndroidMain :androidApp:compileDebugKotlin :composeApp:checkSharedSources --console=plain` → BUILD SUCCESSFUL in 36s. The only warning is the existing `rememberModalBottomSheetState` deprecation in `WeekChooserSheet.kt`.
- Host tests, emulator and TalkBack: NOT RUN, as assigned.

**J2 part 2 names (for the test writer):**
- **VM, mode switch and checklist:** `selectContentMode(mode)`, `selectTemplate(listId: ListId?)`, `toggleTemplateItem(id: ListItemId)`, `selectAllTemplateItems()`, `clearTemplateItems()`, `updateNewChecklistItem(text)`, `addChecklistItem()`, `renameChecklistItem(id, title)`, `removeChecklistItem(id)`, `addFromTemplate(itemId: ListItemId)`, `setChecklistItemChecked(id: ChecklistItemId, checked)`, `retryChecklist()`.
- **VM, U-2 prompt:** `confirmContentRemoval()`, `dismissContentRemoval()`.
- **VM, conflicts:** `chooseConflictDate()`, `pickConflictDate(date)`, `dismissConflictDatePicker()`, `useSameWeekdayForConflicts()`, `clearConflictDeadlines()`, `cancelConflict()`.
- **State:**
  - `WeeklyPlannerUiState.checklistTemplates`
  - `WeekChooserState.conflict: MoveConflict?`, `isPickingDate`, `deadlines: Map<TaskId, DeadlineChoice>`
  - `MoveConflict(tasks, isBulk)` with `canClear` and `hasReminder`
  - `EditorFields.contentMode`, `checklist`, `template: TemplateDraft?`, `oneOffItems`, `willAttach`
  - `TemplateDraft`, `TemplateChoice`
  - `TaskEditorState.storedChecklist`, `isChecklistLoaded`, `pendingTicks`, `newItemText`, `newItemError`, `contentRemovalPrompt`, `checklistLoadFailed`, `deadlineConflict`, `showsAllCheckedNotice`, `showsReopenNotice`, `toDraft()`, `checklistItemError(index)`
  - `ContentRemovalPrompt.Notes` / `.Checklist(checked, total)`
  - `DeadlineConflictNotice(due, week, isGrandfathered)`
  - `PlannerMessage.ChecklistTickFailed`
- **Helpers:** `sameWeekdayIn(date, week)`, `boundedPickerStart(due, week, today)`.
- **Shape changes that break existing tests:**
  - `setDueToday` / `setDueTomorrow` do nothing outside the task's week.
  - Save is blocked until a stored checklist has loaded.
  - `PlannerMessage.MoveFailed` gained `deadlines`.

**Copy and layout defaults I chose (for P-33):**
- **Save on a deleted task:** I kept the existing banner, "This task no longer exists, so it can't be saved.", instead of the spec's "This task no longer exists." That is a one-line change in `PlannerText.SAVE_TASK_MISSING` if the shorter text is wanted.
- **Clear for repeating tasks:** in the editor's conflict notice, Clear stays disabled for a repeating task, following the existing approved design, rather than being hidden as the spec says. In the move dialogs it is hidden as specified.
- **Conflict fix in the editor:** the existing Pick date chip doubles as the fix action and gets focus when Save is blocked.
- **Notices and summary:** the I3/I5 notices are surfaceVariant cards. "Will attach (N)" is one comma-separated line in Save order. Rename happens in inline title fields.
- **Dialogs:** buttons are stacked and full width.
- **Load failure:** shows "Couldn't load the checklist." with Try again.
- **Failed tick:** the snackbar reads "Couldn't update “{title}”." with Retry.

**Requests to other owners:**
- **Test writer:** cover the new names and the shape changes listed above.
- **Implementer A:** `toDraft()` sends notes as null in Checklist mode and an empty checklist in Notes mode. The repository should store that without touching the other mode's content. Grandfathered rows rely on `validateTaskDraft(draft, stored)` skipping an unchanged stored mismatch.

**Next action:** coordinator integration, then host tests on the integrated content and a UI review against DESIGN.md.
