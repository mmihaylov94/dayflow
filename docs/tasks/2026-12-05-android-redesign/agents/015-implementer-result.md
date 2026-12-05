I've applied D015 and the D016 addendum in `TaskEditorScreen.kt` only, and both checks pass. On paper, the field and its error should now just fit in short landscape at default text size; it hasn't been checked on a device, since that needs a rotation change.

**Changed line ranges** (`c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`)
- **Threshold scaled by text size (R2-1):** comment at 92–98; the threshold is computed at 175 as 220 dp × fontScale, never less than 220 dp.
- **Short-mode wiring:**
  - The short-mode comment is at 163–167.
  - Title, Category and Notes pass "show the label on focus" only when the editor is not short, at 241–247, 269–275 and 280–285.
  - `CategoryDropdown` takes the same flag at 503.
- **Action row:** vertical padding is 0 dp in short mode (12 dp otherwise) at 415, with the comment at 393–397. The buttons keep their 48 dp height and 8 dp gap.
- **What scrolls into view (R1-D1):** `LabeledField` at 443–472.
  - Outside short mode, the label, field and error are all brought into view, as before.
  - In short mode, only the field and its supporting or error text are brought into view.
  - The wrapper around the field is always present; switching modes only changes which part is the scroll target, so the field keeps its focus.
  - D-29 focus is unchanged.
- **Tidy-up:** I shortened two lines over 120 characters, including the title counter at about 255. No behaviour changed.

**New budget at default text size** (Pixel_8, 411 dp tall, docked keyboard)
- The device re-check measured about 70 dp of form with 4 dp action-row padding.
- Removing the padding frees 2 × 4 = 8 dp, so the form gets about 78 dp.
- Field 56 dp + supporting text 4 + 16 dp = 76 dp, so the field and "Enter a title." fit with about 2 dp to spare. The label scrolls out of view, which R1-D1 allows.

**Threshold check at 200% text (D016)**
- The threshold becomes 220 × 2 = 440 dp.
- **Pixel 8 portrait with the keyboard** (from screenshot 13 at 2.625 px/dp): window 914 dp − status bar about 50 dp − keyboard about 336 dp ≈ 528 dp. That is above 440, so it stays pinned with about 88 dp of margin. My figure is lower than the brief's ~580 dp but reaches the same answer. The keyboard height shouldn't change with app text size.
- **Short landscape at 200%:** about 119 dp is left, so it goes short as expected. The field and error grow to roughly 110 dp or more, so they won't fully fit in the form at 200%. This should be recorded as a known limit.

**Checks**
- `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug` from `apps/mobile`: BUILD SUCCESSFUL, with no Kotlin warnings in the planner or theme code. I ran it twice; the second run followed the line-wrap fixes.
- Not run, as instructed: host tests and the full build.
- Installed on emulator-5554 with `adb install -r`. No device settings were changed and no data was cleared.
- Portrait sanity screenshot, keyboard closed, editor unchanged: `c:\Users\mmiha\Programming\Dayflow\.dayflow\redesign-evidence\impl\14-edit-light-r2.png`.

**Gaps**
- The short-landscape keyboard state needs the UI review's re-check to confirm the ~2 dp margin and the error line being fully visible.
- The 200% landscape case is the known limit above.
