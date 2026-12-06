Assignment: D055, dayflow-implementer, W-impl2, resume, FIX (prompt 003, review finding R3-1, comment only)
Goal: make two KDoc comments claim no more than was measured. The reviewer (agents/053-reviewer-result.md, finding 1) says that only API 26, 32 and 36 were measured.

Edits:
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt`, `DueDatePickerDialog` KDoc (around line 775):
  - old: "in every locale and on every supported API level"
  - new: "in every locale on API 26 and later (verified on API 26, 32 and 36)"
- `apps/mobile/composeApp/src/androidMain/kotlin/app/dayflow/planner/CalendarLocale.android.kt`, `mondayFirstLocale` KDoc:
  - Replace "API 33 and later honour `fw`." with words that say API 36 honours `fw`, and that `rg` is set on every level so that API 33–35 do not depend on an unmeasured `fw`.
  - Keep the rest of the KDoc.

Ownership: those two files only, comments only, with no code change.
Check: none. The test writer runs the compile check next. Do not run Gradle.
Return: the exact new comment text for both files.
