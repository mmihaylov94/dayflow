F002 docs (D035), APPLY mode. This resumes your earlier docs work on this task.

F002 fixes the two-finger gap that F001 left in the pickers. The owner's request is in `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F002/prompt.md`. The final behaviour is in `follow-ups/F002/agents/033-implementer-repair1-result.md` and the code `apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/WindowGestureGuard.android.kt`, `commonMain/.../WindowGestureGuard.kt` and `PlannerGestures.kt`. Read the code; do not rely on this summary alone.

Final behaviour:
- Each picker (week picker sheet, compact destination-week chooser sheet, date calendar dialog) is its own window. `InstallWindowGestureGuard(guard)` wraps that dialog window's `Window.Callback`.
- Any second finger (`ACTION_POINTER_DOWN`) anywhere in the picker window cancels the whole window gesture. This covers the blank strip beside the drag handle, the handle, the content, the sheet's insets and the backdrop (scrim), including outside the date box, because the date window is full width and touch-modal. The cancel happens before or after a swipe is claimed, or with no swipe at all. The swipe cue clears at once, and both fingers are ignored until every finger lifts. In either release order the picker stays open with the same period and selection, and nothing steps, taps or dismisses. The next one-finger swipe works.
- One-finger behaviour is unchanged: a backdrop tap dismisses, the handle drags and taps as before, and Back works.
- The main window keeps F001 behaviour and has no window hook.
- The Compose `ShortcutGestureGuard` installations (`GuardedDragHandle`, content columns, the date dialog modifier) remain. They are what Compose test injection exercises.

Edit only:
- `docs/V1_SPEC.md`: update AC-TF63. Remove the "Not covered" list for the pickers and state the picker-window rule. Keep the main-window text. Add "follow-up F002" next to F001.
- `docs/DECISIONS.md`:
  - D-74: replace the "not the scrims, a sheet's top inset strip or the full-width strip…" sentence with the window hook and the rule, and note the owner's F002 instruction.
  - P-34 (35): mark it resolved by F002, citing the evidence path `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F002/` (reproduction, red/green device tests). Keep its number so the references stay valid.
  - P-34 (36): add that in picker windows any multi-finger use is cancelled, whatever the first finger rests on (for example a resting finger and a tap on a week row), as an implementation default pending owner review.
  - Keep the verification column truthful. The final device results are still being produced, so write "device verification: see the task audit" rather than claiming specific runs.
- `docs/ARCHITECTURE.md`: replace the "scrims… not covered" part of the gesture-guard paragraph with `InstallWindowGestureGuard` (`expect` in commonMain, the Android `actual` wraps the dialog window found through `DialogWindowProvider`), its event rule (cancel plus synthesised `ACTION_CANCEL` plus swallow until the final up; a new down resets; restore on dispose), and why the Compose guards remain.
- `docs/DESIGN.md`: only if its gesture rows mention the uncovered areas or picker multi-finger behaviour.
- README and CLAUDE: only if they state the old limitation. CLAUDE.md's planner-shortcuts sentence may mention F002 briefly if it lists follow-ups; keep it short.
- Do not edit task audit files.

Write plain, concise prose in the existing style. Return the files changed, a short summary of each edit, and anything you left unchanged on purpose.
