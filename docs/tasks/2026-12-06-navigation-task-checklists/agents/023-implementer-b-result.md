## D023 result (W-impl-b, repair round 1)

**Outcome:** I fixed review findings 4 and 5 inside my view-model and UI files. No commands were run, as assigned: Gradle and tests are NOT RUN, so none of this has been compiled yet.

**Changed files** (under `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\`):
- **`WeeklyPlannerViewModel.kt`**
  - Line 29: new `TaskInputField` import.
  - Lines 704–713, `setChecklistItemChecked`: a failed tick only posts its message if the same editor is still open.
  - Around lines 880–910, `save`/`attemptSave`: the docs and the checklist-loading guard (finding 4).
  - Lines 1001, 1012, 1325, 1587 and 1774–1786: every place the editor closes now goes through one helper.
  - Lines 1825–1832: the new helper, `WeeklyPlannerUiState.withEditorClosed()`. It closes the editor and also removes any `ChecklistTickFailed` message.
- **`ChecklistEditorSection.kt`**
  - Lines 75–104: new `ChecklistLoadFailedRow(saveBlocked, enabled, target, onRetry)`.
  - Lines 130–138: `ChecklistEditorSection` no longer takes `onRetryLoad` and draws nothing for a load failure.
- **`TaskEditorScreen.kt`**
  - Lines 358–366: the load-failure row now sits under the Notes | Checklist choice in both modes.
  - The `onRetryLoad` argument is removed from the `ChecklistEditorSection` call.
- **`PlannerText.kt`**, line 122: the new string.

`App.kt` did not need a change. When the planner's message becomes null, the snackbar effect keyed on the message id is cancelled, which removes the visible snackbar.

**New string:** `CHECKLIST_SAVE_BLOCKED = "Try again before saving."`

**Finding 4 behaviour:**
- If the checklist fails to load, "Couldn't load the checklist." and Try again show under the mode choice in both Notes and Checklist mode.
- Save is still blocked. After a load failure, Save sets `showValidation = true`, which adds the new string as an announced error line. It also sends a focus request for `TaskInputField.CHECKLIST`, which lands on Try again.
- While the checklist is still loading (not failed), Save waits silently as before.

**Finding 5 behaviour, per close path:** each path closes the editor through `withEditorClosed()`, which removes a `ChecklistTickFailed` message.
- **Save:** every branch of `onSaved`. When Save posts its own "Saved to…" message, that message replaces the tick message.
- **Discard:** `confirmDiscard`.
- **Back or Cancel with no changes:** `requestCloseEditor`.
- **Delete:** `deleteFromEditor`, on success or when the task is already gone.
- **Reminder tap:** `showInEditor` closes the current editor first.
- **Late failure:** if a tick fails after its editor has closed or been replaced, no message is posted.
- Other messages (Saved, Moved, Deleted and so on) are kept.

**Cases for the test writer:**
1. Checklist task, load fails, switch to Notes, tap Save: nothing is saved, `showValidation` is true, the focus request is for CHECKLIST, and `checklistLoadFailed` stays true.
2. The same in Checklist mode.
3. Try again after a failure: `checklistLoadFailed` becomes false and the checklist loads again. Save then works.
4. Save while still loading (not failed): no write and no focus request.
5. A tick fails while the editor is open: `ChecklistTickFailed` is posted. Then close the editor by each path (save, discard, Back with no changes, delete, opening a task from a reminder): the message is null afterwards. After a save that posts a Saved message, that message is the current one.
6. A tick fails after the editor closed (hold the failure until after the close): no message is posted.
7. A message other than `ChecklistTickFailed` (for example a deletion failure) survives `requestCloseEditor`.

**Gap to flag:** the focus request depends on Try again being on screen. If the checklist reloaded in the one frame between Save and the focus effect, the CHECKLIST target would not be attached in Notes mode. That is not realistic, because reloading needs a tap on Try again. I left the shared focus effect unchanged.

**Proposed checks (NOT RUN):** from `apps/mobile`, `./gradlew :composeApp:compileAndroidMain :androidApp:compileDebugKotlin :composeApp:checkSharedSources --console=plain`, then the planner host tests once the test writer has added them.
