F002 on PR #25: design first, read-only. Handoff: follow-ups/F002/plan.md (B1, acceptance and preferred approach) and follow-ups/F002/evidence/001-reproduction.md.

The test writer is now writing and running red tests against unchanged production code, so **do not edit any file yet**. I will send "go" once the red run is recorded.

Inspect `PlannerGestures.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt`, `DateCalendar.kt` and the Material3/compose-ui sources in the Gradle cache (or the scratch copy the reviewer used under `C:\Users\mmiha\AppData\Local\Temp\claude\s\384962020769\scratchpad\m3all`). Then propose a concrete design that guards the whole picker window: strip, top inset, backdrop, handle and content.

**Constraints:**
- `commonMain` must not import Android SDK packages (`checkSharedSources`). Use expect/actual with an `androidMain` actual where needed. Existing examples include `TaskDateFormat.android.kt`.
- On cancel:
  - cancel at once and clear the tint;
  - swallow the rest of the gesture in that window, so nothing receives a release or tap from either finger;
  - the picker stays open with the same period and selection;
  - the next one-finger swipe works.
- Preserve:
  - a one-finger backdrop tap still dismisses;
  - the sheet still drags, and a handle tap still behaves as before;
  - Android Back;
  - the main-window guard and the F001 behaviour.
- No double counting with the existing Compose guard installs.

**Answer:**
1. How you find the window root for ModalBottomSheet (Material3 1.5) and for the DatePickerDialog / Compose Dialog, on API 26 and 36. For example: `LocalView` → `DialogWindowProvider` → `Window`, then wrap `Window.Callback`, or another hook.
2. How events are swallowed. For example, send `ACTION_CANCEL` to the original callback once, then drop events until `ACTION_UP`.
3. Whether the backdrop of the Compose Dialog is inside its window. If it is not, how outside touches reach the window callback.
4. Lifecycle and cleanup: restoring the callback on dispose, and nesting such as a date dialog opened from a sheet.
5. Which existing pieces become redundant and can be removed, for example `GuardedDragHandle` and the inset split, and the risk of removing them now.
6. The files you would change.

Keep the design to the smallest change that meets the acceptance.
