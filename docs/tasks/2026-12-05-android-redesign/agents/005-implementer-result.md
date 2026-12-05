I've implemented D004 within my file ownership, apart from two gaps. Persistent labels did not land, and Personal Development still has the old icon because the leaf icon isn't in the local Android Studio bundle. The app builds, all 305 existing host tests pass, and I made no ViewModel, test, build or doc changes.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\theme\DayflowTheme.kt` (new)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerIcons.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerText.kt` (adds `BACK = "Back"`)
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\CategoryChooserSheet.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\MainActivity.kt`
- `DeleteConfirmationDialog.kt` is unchanged. On the device it showed the theme colours and 28 dp corners.

The theme interface matches plan 001 step 1. `DayflowColors` has the 11 fields; the other names (`LightDayflowColors`, `DarkDayflowColors`, `dayflowColorScheme`, `LocalDayflowColors`, `DayflowTextStyles`, `DayflowTheme`) are as planned. `dayflowColorScheme` sets every role in the 002 table using the proposed values. It picks dark or light from the surface colour, so the 11-field interface stays the same.

**Checks** (from `apps/mobile`)
- `./gradlew :composeApp:testAndroidHostTest :composeApp:checkSharedSources :androidApp:assembleDebug` (D005, one invocation, `ANDROID_SERIAL` unset): BUILD SUCCESSFUL. It finished in 3 s because the tasks were up to date from my D004 runs on the same content: 305 tests, 0 failures, 0 errors, 0 skipped.
- During D004 I ran `:androidApp:assembleDebug` twice and `:composeApp:checkSharedSources :composeApp:testAndroidHostTest` once, all successful. A forced recompile (`:composeApp:compileAndroidMain :androidApp:compileDebugKotlin --rerun`) printed no Kotlin warnings or errors.
- The full `build` and lint did not run; that is for the verification wave.

**Deviations from plans 001 + 002**
1. **Personal Development icon (blocker):** the local Android Studio 2026.2.2 bundle has no `eco` icon in any style. I stopped rather than make up path data and kept the existing filled `school` icon, marked as interim in a source comment. Outlined icons in the bundle that look like a leaf are `spa` v12 (tagged "leaf"), `park` v10, `grass` v7, `yard` v9 and `local_florist` v12. Choosing one is a design decision, so it needs the user.
2. **Briefcase:** the bundle's outlined `work` is a solid briefcase, identical to the filled one. I used `work_outline` v12 from the outlined set, which is the hollow briefcase.
3. **Labels (CR-7 fallback triggered):** in the pinned Material3 1.5.0, `labelPosition` exists only on the `TextFieldState` version of `OutlinedTextField`. The `value: String` version and `OutlinedTextFieldDefaults.DecorationBox` don't take it. As agreed, I kept floating labels and did not migrate fields. This means "persistent labels" and "4 dp between label and field" are unmet DESIGN items, and the PR should stay in draft. The Week label is real text and now has a 4 dp gap.
4. **Values I chose where the plan gave none:**
   - **Header padding:** 4/16 dp normally, 0/4 dp when the window is shorter than 480 dp.
   - **List:** 8 dp top padding.
   - **Task title:** starts at 56 dp, with the checkbox centred on the 28 dp chevron column.
   - **Action row:** 12 dp vertical padding.
   - **Cancel border:** set explicitly to the control outline colour, because Material3 1.5's default outlined-button border is the faint divider colour.

**Snackbar clearance:** implemented without ViewModel changes, as CR-1 describes. Nothing was checked on the device yet; the CR-1 check is still open.
- The snackbar host's height is measured and counted only while a snackbar is showing.
- The list's bottom padding grows by that height.
- The reveal uses the button clearance plus the snackbar height. It reads the latest height without restarting the reveal.
- The navigation-bar inset is applied as layout padding, not list padding.

**Other gaps**
- I couldn't check the keyboard state on the emulator: Gboard there only shows a floating toolbar, not a full keyboard. The form no longer adds its own keyboard padding; the bottom row carries the keyboard and navigation insets instead, so the layout above it should not get a double gap. It needs the UI review.
- Not run: 3-button navigation, 200% text, 360 dp width, TalkBack, and Retry on a device (still outstanding acceptance per CR-4).
- In landscape the header still takes about 130 dp (known limit P-13).

**Icon sources** — all from `C:\Program Files\Android\Android Studio\plugins\android\lib\android.jar` (Android Studio 2026.2.2, build AI-262.10968.63.2622.17032966), at `images/material/icons/materialiconsoutlined/<name>/outline_<name>_24.xml`. Versions come from `images/material/icons/icons_metadata.txt`:
- `work_outline` v12
- `event` v19
- `shopping_cart` v18
- `auto_awesome` v14 (three paths)
- `fitness_center` v12
- `arrow_back` v17 (mirrors in right-to-left)

A script confirmed every path string matches the XML exactly. The chevrons, add, check, delete and undo icons are the existing filled-set strings; the outlined chevrons have the same shape.

**Self-check screenshots** in `c:\Users\mmiha\Programming\Dayflow\.dayflow\redesign-evidence\impl\` (the folder is gitignored):
- `01-planner-light.png`
- `02-edit-light.png`
- `03-edit-keyboard-light.png` (floating toolbar only)
- `04-edit-error-light.png`
- `05-discard-light.png` (toolbar Back on a changed form shows the discard prompt)
- `06-planner-dark.png`
- `07-sheet-dark.png`
- `08-planner-landscape-dark.png` (640 dp cap)
- `09-edit-landscape-dark.png` (640 dp cap)

To take these I briefly changed three emulator settings and set them back: the soft-keyboard-with-hardware-keyboard option, rotation, and night mode. The app's data was not cleared and the app was not uninstalled. One test task, "Review the budget", was cleared and then discarded, so nothing was saved.
