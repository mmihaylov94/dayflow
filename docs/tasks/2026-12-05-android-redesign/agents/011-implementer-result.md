I've applied R-1, R-2/T-09, R-4 and R-5 in product files, and the debug build is installed. One gap remains: in short landscape with the keyboard open, the Title field now shows, but its label, field and error still can't all fit at once. The short-landscape mode hasn't been run on a device, because that needs a rotation change I'm not allowed to make.

**Changed files** (current line numbers)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
  - Imports at 17–22.
  - R-1 at 148–152: the list area is now padded by the system bars plus the display cutout (bottom and sides), not the keyboard.
  - The panel still extends behind the navigation bar, and the list still ends at its top edge.
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
  - Imports at 2–82.
  - The short-editor threshold constant and its arithmetic at 92–97.
  - R-4 `FieldTarget` comment at 102–103.
  - Short-editor layout at 162–329.
  - `EditorTopBar` at 346–377, with the R-5 heading at 373.
  - `EditorActions` at 379–426, with 4 dp padding when short.
  - R-4 `LabeledField` comment fixed at 428–433.

**How short mode works**
- **Trigger:** the editor counts as short when window height minus the status bar and minus the keyboard (or navigation bar, if taller) is under 220 dp. The check only reacts when that true/false result flips, so the keyboard animation doesn't recompose the screen every frame.
- **When short:**
  - A plum strip covers the status bar, so content never draws under it.
  - Back and the title become the first item of the scrolling form, so scrolling up reaches Back.
  - Cancel and Save stay pinned above the keyboard, with 4 dp vertical padding.
- **Otherwise:** the layout is exactly as before.
- **Unchanged:** there is only one top bar in either mode, so no duplicate in the accessibility tree. Focus, bring-into-view, validation, Back, Cancel and system Back are untouched, and the ViewModel is not changed.
- **R-5:** the title is a heading in both positions, since both use the same top bar.

**Why 220 dp:** it is what the pinned layout needs at default text size.
- Top bar: 48 dp.
- Action row: 72 dp (12 + 48 + 12).
- Title group: 100 dp (label 20, gap 4, field 56, supporting text 4 + 16).

Portrait with the keyboard, split screen and 200% font all stay above 220 dp, so they keep the pinned bar. For example, Pixel 8 portrait with the keyboard leaves roughly 580 dp.

**Remaining gap in short landscape with the keyboard:** on Pixel_8 at 411 dp tall, the space between the status bar and the keyboard is 411 − 29 − 263 = 119 dp. Moving the top bar out and tightening the action row leaves 119 − 56 = 63 dp of form. That holds the 56 dp field, so the focused Title is visible instead of the old 4 px. It cannot show the label, field and error (100 dp) at the same time, so bring-into-view shows only part of the group. Fitting all of it would take giving up the pinned Cancel/Save or the status-bar strip. That is outside T-09, so it needs a decision from you or the user.

**Checks**
- `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug` from `apps/mobile`: BUILD SUCCESSFUL, with no Kotlin warnings in the planner or theme code.
- Not run: host tests (the test writer is editing `commonTest` in parallel), lint and the full `build`.
- Installed on emulator-5554 with `adb install -r`. No data was cleared and no device settings were changed.
- Portrait check with the docked keyboard (`c:\Users\mmiha\Programming\Dayflow\.dayflow\redesign-evidence\impl\13-edit-keyboard-portrait-light.png`): the top bar stays pinned, Cancel and Save sit flush above the keyboard, and the labels show above the fields.

**Deviations**
- The coordinator's suggested approach for R-1 is used as given.
- I also re-wrapped two lines that went over 120 characters after re-indenting the form; the code is unchanged.
