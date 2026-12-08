Both comment fixes are in, and `:composeApp:compileAndroidMain` passed. No code changed and I ran no device tests.

**Changed lines**
- **`PlannerGestures.kt` 278–284**, the "Not covered" list in the `ShortcutGestureGuard` KDoc. It is now a bulleted list:
  - the scrims;
  - a sheet's top inset strip;
  - new: the full-width strip beside a sheet's drag handle. The KDoc says Material3 centres the handle in a full-width box and only the 32 × 48 dp handle is guarded. So a second finger in that strip does not cancel a swipe, and nothing there is tappable. Making the slot full width would widen Material3's tap, tooltip and focus bounds, so that is left for owner review.
- **`PlannerGestures.kt` 286–292**: "consumed before anything else sees it" now reads "consumed in its Initial pass". A new sentence says that ancestors of a guarded node see that pass first, so a long-held second finger on the drag handle can still show Material3's "Drag handle" tooltip (cosmetic).
- **`WeekPickerDialog.kt` 109–110** and **`WeekChooserSheet.kt` 68–69**: the sheet comments now end "Not covered: the scrim, a top inset strip and the full-width strip beside the drag handle (only the handle itself is guarded; nothing there is tappable)."

**Command:** from `apps/mobile`, `./gradlew.bat :composeApp:compileAndroidMain -q`. This is the nearest Android compile task; `compileKotlinAndroid` doesn't exist in this project. It exited 0 with no errors. I kept the three files' Windows (CRLF) line endings.

Files:
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerGestures.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekPickerDialog.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeekChooserSheet.kt

Nothing is committed.
