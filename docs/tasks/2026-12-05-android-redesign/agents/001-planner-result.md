**Outcome:** The draft plan is ready. The redesign only changes presentation. `WeeklyPlannerViewModel` already guards every exit, save and delete path, so it needs no changes and all existing ViewModel tests stay valid. One user question is open (Q1). I ran no commands and wrote no files.

## 1. Goal and exclusions

**Goal:** implement the D-31 design described in `docs/DESIGN.md`:
- I2 Damson theme and a centered, pinned week header.
- Original Iris category and task rows on one continuous list panel.
- A compact editor top bar with Back and the title, and a pinned full-width Cancel/Save row.
- Light and dark theme roles applied to the planner, category sheet, editor and dialogs.

All V1_SPEC behavior stays as it is.

**Not included:**
- New features, ViewModel or state changes, schema changes or new dependencies.
- An icon library or a Compose UI-test library.
- Copying alternatives from `docs/design-comparison.html`.
- Changes to the dialog text or behavior (D-30), category-first creation (D-27), expansion and reveal (D-28), focus (D-29) or the discard prompt (D-23).

## 2. Current behavior (what changes)

- **`App.kt`:** uses the default `lightColorScheme()`/`darkColorScheme()`, so there are no Damson colors (line 29).
- **`WeeklyPlannerScreen.kt`:**
  - `WeekHeader` (134–185) uses the surface color, a start-aligned range and an `onSurfaceVariant` relative label.
  - `CategoryHeader` (309–356) is 48 dp high, has an `ExpandMore` icon rotated 180° and no category icon. The name uses `weight(1f, fill=false)`, so counts don't line up.
  - `TaskRow` (358–389) uses the default `Checkbox` colors and shows a "Notes" indicator.
  - The FAB uses the default `primaryContainer` color.
  - There is no panel shape and there are no dividers.
- **`TaskEditorScreen.kt`:** `TopAppBar` holds Cancel as the navigation icon and Save as an action (129–144). The fields use floating labels; the known clipped-label limit is noted in `docs/IMPLEMENTATION_PLAN.md:56`. The trash button is already in the right place (230–239). The discard `AlertDialog` is at 247–255.
- **`PlannerIcons.kt`:** the category icons are filled Material icons (work, school, event, shopping_cart, shuffle, fitness_center), and there is no Back arrow.
- **`SwipeActionRow.kt:133`:** the sliding content is painted in `colorScheme.background`, which would not match the panel surface.
- **`CategoryChooserSheet.kt`:** uses a 24 dp gutter, a 16 dp gap between icon and label, and filled icons.
- **`DeleteConfirmationDialog.kt`:** already has a filled `Button` Delete and a text Cancel. It only needs theme roles, no code change.
- **`androidApp/.../MainActivity.kt:11`:** calls `enableEdgeToEdge()` with automatic bar styles, so the status-bar icons would be dark on the plum header in light theme.
- **Tests:** there are no Compose UI tests and no UI-test dependency (`composeApp/build.gradle.kts:47-55`). `PlannerTextTest` checks exact strings.

## 3. Acceptance criteria

**Confirmed requirements** (from the guide, D-31 and the task prompt):

**Weekly planner**
- **W1:** The plum header (light `#553249`, dark `#412838`) extends behind the status bar, and the status-bar icons are light in both themes.
- **W2:** The control row has Previous at the start, "This week" in the center (24/32 semibold, on-header color) and Next at the end. Below it are the centered range (20/28 medium) and the centered relative label (14/20, secondary header text). The header stays pinned while the list scrolls.
- **W3:** One surface-colored panel with 24 dp rounded top corners runs from below the header to the bottom of the screen. Rows share its background, with 1 dp inset dividers (divider role) between rows.
- **W4 (category row):** From the leading edge: a chevron (pointing right when collapsed, down when expanded), the bare outline category icon (briefcase, leaf, calendar, cart, sparkle, dumbbell), the 18/24 semibold name, then a plain completed/total count (14/20 medium, secondary text, tabular numerals). Counts and plus buttons line up at the trailing edge. Rows are at least 56 dp high, and long names wrap.
- **W5 (task row):**
  - The square checkbox is centered on the chevron column, and the 16/24 regular title wraps. Rows are at least 52 dp high.
  - Completed tasks show a primary-colored checked box and a struck-through title in secondary text.
  - The unchecked box outline uses the control outline role.
- **W6 (FAB):** circular, 56 dp, primary fill with an on-primary icon, 16 dp inside the safe area. The last task can scroll fully above it.
- **W7:** On wide windows, content is centered with a maximum width of 640 dp. In short windows, the header's decorative padding shrinks first.

**Editor**
- **E1 (top bar):** Damson color, at least 48 dp high below the status bar inset, and only Back plus "New task"/"Edit task" (20/28 medium). It grows with large text.
- **E2 (bottom row):** Outlined Cancel and filled Save (primary) split the row evenly, with 16 dp gutters and an 8 dp gap, each at least 48 dp high and pill-shaped. The row sits above the navigation inset or the keyboard, with no doubled gap.
- **E3 (form):** scrolls between the two bars. Order is Title, Category, Notes (optional), Week, then the trash button, start-aligned in the error color, on existing tasks only. Fields have persistent labels, 8 dp corners, 16 dp between fields and 4 dp between label and field. Error text sits directly under its field. The last control and its errors can scroll above the row.
- **E4:** Toolbar Back, system Back and Cancel all call `onRequestClose`. Cancel and Back are disabled while a save or delete is running.

**Shared**
- **T1:** The light and dark roles match the DESIGN.md color table. Text contrast is at least 4.5:1, and large text and essential boundaries are at least 3:1.
- **T2:** The category sheet, dropdown, dialogs and snackbar use the same roles. Dialogs have 28 dp corners. The sheet uses a 16 dp gutter, 8 dp between icon and label, and the outline icons.

**V1_SPEC mapping**
- **AC-17:** covered by E1–E4 and checked on a device (section 6).
- **AC-13:** stays satisfied by the existing labels plus the new "Back" label.
- **AC-14, AC-15, AC-16:** checked as regressions. Their host tests stay unchanged and must pass.
- **AC-04 and AC-11:** host tests stay, plus the on-device validation check under AC-17.

**Implementation choices I've made** (no user decision needed):
- **Theme:** a new `DayflowTheme`. Guide roles map to M3: `primary`/`onPrimary`, `surface` and `background` = Surface, `onSurface`, `onSurfaceVariant` = Secondary text, `outline` = Control outline, `outlineVariant` = Divider, `error`. `surfaceVariant` is the neutral swipe reveal. The `surfaceContainer*` roles equal `surface` unless review finds dialogs or the sheet don't stand out. Header, on-header and secondary header text are extra roles provided through a `CompositionLocal`.
- **Type:** only `titleLarge` is overridden (20/28 medium). The 24/32 and 18/24 semibold styles are named Dayflow styles rather than M3 role overrides, because `AlertDialog` titles use `headlineSmall`.
- **Labels:** E3 uses `OutlinedTextField(labelPosition = TextFieldLabelPosition.Above())` if the pinned Material3 version has it; this needs checking at compile time. If it doesn't, keep the floating labels and log a gap. Don't build hand-made labels that lose field semantics.
- **Dividers:** draw them inside each list item, not as separate `LazyColumn` items. This keeps `rowIndexOf` and `RevealEffect` indices valid.
- **Panel insets:** the panel surface extends behind the navigation bar, but the `LazyColumn` is padded by the bottom and horizontal safe insets. This leaves `ListBottomPadding`/`FabClearance` and the reveal math unchanged.
- **Wide windows:** the panel spans the full width, and only the content is limited to 640 dp.
- **Short windows:** decided with `BoxWithConstraints`; no adaptive library.
- **Back button label:** `PlannerText.BACK = "Back"`.

## 4. Open question

**Q1 (task-row notes indicator).** The current row shows a small "Notes" label under titles that have notes. V1_SPEC allows this ("a small indicator can show that notes exist"), but the guide's task row lists only the checkbox and title.
- **Recommendation:** keep it as secondary 14/20 text under the title.
- **If kept:** existing behavior is preserved and the row is slightly taller than the reference.
- **If removed:** it matches the reference exactly, but the list no longer shows which tasks have notes. This counts as removing behavior, so it needs the user's answer.

Everything else is decided by the guide, D-31, or the choices above. DECISIONS.md proposed defaults (P-13, P-14, P-15) are treated as the current behavior, not as user approval.

## 5. Implementation steps and ownership

I recommend **one implementer**. Every slice depends on the theme file and on `PlannerIcons`, so splitting would mean shared files. A test writer can prepare the theme test in parallel against the interface below, owning only the new test file.

1. **Theme.** New file `composeApp/src/commonMain/kotlin/app/dayflow/theme/DayflowTheme.kt`. This interface is the only thing the test writer needs to wait for:
   ```kotlin
   internal data class DayflowColors(header, onHeader, headerSecondary, primary, onPrimary,
       surface, onSurface, secondaryText, controlOutline, divider, error: Color)
   internal val LightDayflowColors: DayflowColors; internal val DarkDayflowColors: DayflowColors
   internal fun dayflowColorScheme(c: DayflowColors): ColorScheme
   internal val LocalDayflowColors: ProvidableCompositionLocal<DayflowColors>
   internal object DayflowTextStyles { weekAction; categoryName; count /* tnum */ }
   @Composable fun DayflowTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit)
   ```
   `App.kt` then wraps its content in `DayflowTheme`.
2. **Icons** in `PlannerIcons.kt`: replace the six category icons with Material Icons Outlined path data, copied verbatim from Android Studio's bundled `materialiconsoutlined` assets, with source and version comments as P-12 requires:
   - work → briefcase
   - eco → leaf
   - event → calendar
   - shopping_cart → cart
   - auto_awesome → sparkle
   - fitness_center → dumbbell

   Also add `ArrowBack` (auto-mirrored) and update the header comment. Add `PlannerText.BACK`.
3. **Planner** in `WeeklyPlannerScreen.kt`: `WeekHeader` (W1, W2, W7), the panel and `LoadedBody` (W3, insets, width limit, dividers inside items), `CategoryHeader` (W4), `TaskRow` (W5, plus the Q1 outcome) and the FAB (W6). Keep all semantics blocks as they are. In `SwipeActionRow.kt`, paint the content in `colorScheme.surface`.
4. **Editor** in `TaskEditorScreen.kt`: the custom top bar (E1), `bottomBar` (E2), form spacing, label position and field shape (E3), and Back wiring (E4). Remove the duplicate `imePadding` once the bottom bar carries the IME inset.
5. **Sheet and dialogs:** apply T2 in `CategoryChooserSheet.kt`. `DeleteConfirmationDialog.kt` should need no change; confirm it renders with the theme roles.
6. **Android host** in `MainActivity.kt`: `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))`, with the navigation bar left on automatic. Leave `themes.xml` unchanged.
7. **Tests:**
   - New `commonTest/kotlin/app/dayflow/theme/DayflowThemeTest.kt`:
     - Exact hex values for every light and dark role in the DESIGN.md table.
     - The scheme mapping (primary, surface/background, onSurfaceVariant, outline, outlineVariant, error).
     - Contrast, computed in the test only with `Color.luminance()`. At least 4.5:1 for onSurface/surface, secondaryText/surface, onHeader/header, headerSecondary/header and onPrimary/primary. At least 3:1 for controlOutline/surface, primary/surface (checked box) and error/surface, in both themes.
   - Update `PlannerTextTest`: `BACK == "Back"`.
   - Optional: a test that `PlannerIcons.forCategory` returns six distinct 24 dp icons.
   - Don't add test tags. Nothing would use them without a UI-test library, which needs separate justification.
8. **Docs, at delivery, owned by the documentation role:**
   - `docs/DESIGN.md`: the implementation status line.
   - `docs/IMPLEMENTATION_PLAN.md`: the D-31 note and the "Remaining" known limits (clipped label, snackbar clearance, P-13).
   - `docs/DECISIONS.md`: P-12 (outlined set plus arrow_back). Mark D-31 accepted only after visual acceptance.
   - The "pending" wording in `docs/V1_SPEC.md:9` and `CLAUDE.md`.

## 6. Verification

**Builds** (from `apps/mobile`, commands as in the README; on Windows use `gradlew.bat`): run one full `build` per stable snapshot. It includes `checkSharedSources`, `testAndroidHostTest` and lint. Run `testAndroidHostTest` on its own only while iterating, and don't repeat it after `build` on the same snapshot.

**Device check with `dayflow-ui-review`.** Use Pixel_8 as the main device and Medium_Phone_API_36.1 as the second width. Collect light and dark screenshots of:
- a populated week, an empty week, and the cross-year week of 28 Dec 2026 to 3 Jan 2027;
- the new-task editor, and the edit editor with the trash button;
- the editor with the keyboard open, with and without a validation error.

| Item | Checks |
| --- | --- |
| DESIGN 1 | Compare the header against I2. Check row order, outline icons, chevron direction, checkbox, dividers, aligned counts and plus buttons, and the panel corners against original Iris. |
| DESIGN 2 + AC-17 | In both editor modes, the top bar shows only Back and the title, and Cancel and Save split the bottom row. With the keyboard open: scroll to Week and the trash button, put the cursor in Notes, clear Title and tap Save. Title must take focus and scroll into view with its error, and both buttons must stay visible and tappable. Make the form dirty, then use toolbar Back, system Back and Cancel. Each must show "Discard changes?", where Keep editing keeps the edits and Discard closes. A clean form must close immediately. |
| DESIGN 3 | Add through the sheet and through a header plus, move, complete and reopen by checkbox and by swipe, delete through swipe and the trash button, and cancel or confirm. Check save-and-reveal, then repeat under TalkBack using the visible alternatives to swipes. Check the spoken header names, state and counts, the week heading, and the Back, Add, trash and checkbox labels. Check focus after returning from the editor, sheet and dialog. Retry paths stay host-tested only. |
| DESIGN 4 | 360 dp width (via an `adb shell wm size`/density override), 200% font, short landscape, split screen, both themes, and long titles that wrap. Check contrast against the T1 values (host-tested), plus the rendered pressed, focused (hardware-keyboard Tab), disabled ("Saving…") and invalid states. |
| Regression | AC-14, AC-15 and AC-16 on the device, plus an offline restart. |

**Risks:**
- The outlined icon path data must come from the local Android Studio bundle. If it can't be found, stop and report rather than make up paths.
- The `labelPosition` API may not exist in the pinned Material3 version.
- IME and bottom-bar padding could be doubled.
- The panel could show gaps against the navigation bar.
- Dividers could shift reveal indices if they become separate list items.
- TalkBack may not be installed on Medium_Phone_API_36.1.

**Rollback:** UI-only commits with no data or schema impact; reverting the branch restores the current UI.

**Gaps that will stay open:**
- There are no automated UI tests. Rendering and TalkBack are checked by hand.
- DESIGN.md asks for list clearance above a visible snackbar, which the current code doesn't do (known limit). I propose recording it as outstanding rather than widening scope, unless the reviewer flags it.
- P-13: in landscape at 200% text, the pinned header still leaves about three list rows.

Key files:
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerIcons.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\CategoryChooserSheet.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\MainActivity.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\PlannerTextTest.kt`
