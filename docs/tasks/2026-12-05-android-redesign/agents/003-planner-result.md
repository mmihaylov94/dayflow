**Outcome:** Plan revision 002 is below, written as a delta against plan 001. It applies critique dispositions CR-1 to CR-10 and decisions T-01 and T-03, plus the system-Back note. An implementer can work from 001 plus this delta. I re-read only the critique and `decisions.md`; no other files changed since 001. No questions remain.

One critique gap is now confirmed: `requestCloseEditor` already ignores requests while a save or delete runs (`WeeklyPlannerViewModel.kt:252-255`). So leaving system Back enabled during a save is safe, and the existing behavior stays.

## Changes to section 3 (acceptance criteria)

- **W5 (T-01):** Keep the notes indicator, restyled as 14/20 secondary text directly under the title. It only appears when `task.notes != null`, as today.
- **W6 (CR-1, T-03):** The last task must scroll fully above both the FAB and any visible snackbar. A save-and-reveal must also leave the task fully above both.
- **W3 (CR-5):** A header-colored backdrop sits behind the panel, so its 24 dp rounded corners show against the plum in both themes. The loading body, the failure body and the empty-week line all sit on the panel.
- **W3 dividers (CR-6):** Each lazy item is one row plus a 1 dp divider drawn below it in the same item, never inside the sliding content. The divider uses the divider role, is inset 16 dp at both ends, is decorative, and is omitted after the last row. Header and empty-week rows get the same divider. Keeping one item per row keeps the indices from `rowIndexOf` valid.
- **W7 (CR-2):** The week header background is full width. Its control row, range and label are centered in a column of at most 640 dp.
- **E3 (CR-7):**
  - Use `labelPosition = TextFieldLabelPosition.Above()` on Title, Category (the dropdown field) and Notes.
  - Do not move fields to `TextFieldState`: that changes the ViewModel callbacks and is out of scope.
  - If the `value: String` overload doesn't accept `labelPosition`, keep the floating labels and report "persistent labels" as an unmet DESIGN item. The PR then stays in draft.
- **E4 (system-Back note):** Toolbar Back and bottom Cancel are disabled while a save or delete runs. System Back keeps its current wiring, `backHandler(true, onRequestClose)`, and the ViewModel ignores it while busy.
- **E5 (new, CR-2):** The editor's form column and bottom action row are centered with a maximum width of 640 dp. The top-bar background is full width. As my own implementation choice, the top-bar content (Back and title) uses the same 640 dp column, so Back lines up with the form's start edge.
- **T1 (CR-3) explicit roles:** Proposed values are below. They are implementation defaults derived from the palette; if a value fails its contrast threshold, the implementer adjusts it.

  | Role | Light | Dark |
  | --- | --- | --- |
  | inverseSurface | `#231E22` (onSurface) | `#F8EEF3` (onSurface) |
  | inverseOnSurface | `#FFFFFF` (surface) | `#201C20` (surface) |
  | inversePrimary | `#EEB7D3` (dark primary) | `#673952` (light primary) |
  | errorContainer / onErrorContainer | `#FFDAD6` / `#410002` | `#93000A` / `#FFDAD6` |
  | surfaceVariant (neutral swipe reveal) | `#F0E9ED` | `#362F34` |

  The `surfaceContainer*` roles still equal `surface`.
- **T3 (new, CR-10):** No new animations. The chevron switches between ChevronRight and ExpandMore without animating. The existing swipe-return and reveal-scroll motion stays as it is.

## Changes to section 5 (steps and ownership)

- **Ownership (CR-9):** The work is serialized and one agent at a time is active.
  1. The implementer owns every product file from 001 (steps 1–6) and adds `PlannerText.BACK`. It does not write `DayflowThemeTest` and does not edit `PlannerTextTest`. Existing tests must keep passing.
  2. Once the implementer is done, the test writer owns the new `commonTest/kotlin/app/dayflow/theme/DayflowThemeTest.kt` and edits to `PlannerTextTest.kt`. It types the hex values from DESIGN.md itself rather than copying the implementer's code, and tests against the integrated code.
- **Step 1 (theme), CR-3 and CR-5:**
  - `dayflowColorScheme` sets every role in the T1 table above, plus the roles listed in 001.
  - Light and dark `DayflowColors` keep the 11 fields from 001. The new roles are derived inside `dayflowColorScheme`, either as constants or from the fields, so the test-writer interface from 001 is unchanged apart from these extra roles being checked through `ColorScheme`.
  - The planner uses `Scaffold(containerColor = LocalDayflowColors.current.header)`, or an equivalent header-colored backdrop, with the panel `Surface` drawn over it.
- **Step 3 (planner), CR-1:**
  - In `WeeklyPlannerScreen`, measure the `SnackbarHost` height with `Modifier.onSizeChanged`. Count it only while `snackbarHostState.currentSnackbarData != null`.
  - Pass that height to `LoadedBody`. The `LazyColumn` bottom content padding becomes `ListBottomPadding + snackbarHeight`.
  - `RevealEffect` calls `revealItem` with `FabClearance + snackbarHeight` in pixels, read through `rememberUpdatedState` so that height changes don't restart the reveal.
  - Apply the navigation-bar inset as `Modifier` padding on the list, not `contentPadding`, so `viewportEndOffset` stays at the top of the navigation bar.
  - No ViewModel change is expected. If one turns out to be needed, the implementer stops and reports it, as T-03 requires.
- **Step 3, CR-6 and CR-2:** Place dividers as described under W3 dividers above, and cap the header row as described under W7.
- **Step 4 (editor), CR-2, CR-7 and E4:** Apply the E5 width cap to the form and the bottom row, use the label position on all three fields, keep `backHandler` unchanged, and set toolbar Back and bottom Cancel to `enabled = editable`.
- **Step 7 (tests):** Done by the test writer, per CR-9.
  - **`DayflowThemeTest`** checks:
    - The DESIGN.md hex values for light and dark.
    - The mapping in 001, plus `inverseSurface = onSurface` and `inverseOnSurface = surface`.
    - That `inversePrimary` equals the other theme's primary.
    - That errorContainer, onErrorContainer and surfaceVariant are set and differ from the M3 baseline.
    - Contrast, from 001 plus:
      - at least 4.5:1 for inverseOnSurface on inverseSurface, onErrorContainer on errorContainer, and onSurfaceVariant on surfaceVariant;
      - at least 3:1 for inversePrimary on inverseSurface, and for error and primary on surfaceVariant;
      - in both themes.
  - **`PlannerTextTest`:** add `BACK == "Back"`. Keep `NOTES_INDICATOR == "Notes"` covered, since it is retained under T-01.
- **Step 8 (docs):**
  - Remove snackbar clearance from the known limits.
  - Mark the clipped floating label as resolved only if Above labels land.
  - Record "Retry not exercised on a device" as outstanding acceptance.
  - P-13 (the pinned header leaving about three rows in landscape at 200% text) stays as a known limit.

## Changes to section 6 (verification)

| Item | Revised or added checks |
| --- | --- |
| DESIGN 2 + AC-17 (CR-8, reordered) | In both modes:<br>1. Make the form dirty and clear Title.<br>2. Focus Notes so the keyboard opens.<br>3. Scroll to Week and, on edit, the trash button.<br>4. Tap Save. Title must take focus and scroll into view with its error, and Cancel and Save must stay visible and tappable.<br>5. Test exits one at a time: toolbar Back, then system Back, then Cancel. Each shows "Discard changes?", where Keep editing keeps the edits and Discard closes. A clean form closes immediately.<br><br>Inset screenshots: no blank band between the action row and the keyboard, and the row sits flush above the navigation bar with the keyboard closed. |
| Snackbar clearance (CR-1, new) | Save a task to another week. With "Saved to {week}" visible, scroll to the end: the last task must be fully above both the snackbar and the FAB. Tap Show: the task is revealed fully above the FAB. Optionally, while a snackbar is visible, save into the viewed week and confirm the reveal clears the snackbar. |
| 3-button navigation (CR-8, new) | One pass on Pixel_8 with 3-button navigation: the panel surface extends behind the navigation bar, the list ends above it, the FAB sits 16 dp inside it, and the editor footer sits above it. |
| Width cap (CR-2, new, part of DESIGN 4) | In short landscape (about 914 dp on Pixel_8) and in a wide split-screen window: the header controls, list content, editor form and action row are centered within 640 dp, while the header and editor top-bar backgrounds span the full width. |
| Panel corners (CR-5) | The rounded panel corners are visible against the plum in both themes, including on the loading and failure bodies. |
| Dividers (CR-6) | While a row is swiped in either direction, its divider stays put and remains visible beside the reveal. |
| DESIGN 3 Retry (CR-4) | Not exercised on a device: there is no fault-injection hook and none is added. Recorded as outstanding acceptance, so the PR stays in draft unless the user waives it. |
| Reduced motion (CR-10) | Nothing new to check, since no animations are added. |
| Builds | Unchanged: one full `build` per stable snapshot, after the test writer finishes. |

## Revised gaps and risks

**Removed:** snackbar clearance (now in scope, CR-1).

**Added:**
- Retry rendering and interaction are not checked on a device (outstanding acceptance, CR-4).
- If the `labelPosition` fallback is triggered, it is an unmet DESIGN item that keeps the PR in draft.
- The snackbar host's measured height includes its own padding. Because the Scaffold puts the snackbar directly on top of the FAB, `FabClearance + host height` should be enough clearance, but only the CR-1 device check can confirm it.
- The surfaceVariant and error-container values are proposals, enforced only by the contrast tests.

**Unchanged:** no automated UI tests; P-13; TalkBack may not be installed on Medium_Phone_API_36.1; the outline icon paths must come from the local Android Studio bundle, and the implementer stops if they aren't there.

Key references:
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-android-redesign\agents\002-critic-result.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-android-redesign\decisions.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt` (lines 252–270, the busy guard)
