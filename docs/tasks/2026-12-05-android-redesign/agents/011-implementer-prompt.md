Repair round 1 for the Dayflow redesign (same task, same ownership as D004). Product files only. Do not edit tests; the test writer owns `commonTest` in parallel.

Dispositions are in `docs/tasks/2026-12-05-android-redesign/decisions.md` under "Review and device dispositions". Device evidence is in `evidence/002-ui-review.md`. Reviewer findings are in `agents/009-reviewer-result.md`.

1. **R-1:** in `WeeklyPlannerScreen.kt` (~145-146), replace the `WindowInsets.safeDrawing` list padding with `WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)`, or an equivalent that excludes the IME. Keep the panel extending behind the navigation bar, and keep `viewportEndOffset` at the top of the navigation bar.
2. **R-2 / T-09:** fix short landscape with the keyboard open in `TaskEditorScreen.kt`.
   - **Defect on device:** Pixel_8 at 914×411 dp, keyboard about 263 dp. The form viewport between the top bar and the pinned row is about 4 px, so the focused Title is invisible (screens 62 and 63).
   - **Decided behaviour:**
     - Only when the editor is short (window height minus IME inset below a threshold you derive), the compact top bar (Back and title) moves into the scrolling content and scrolls away.
     - Cancel and Save stay pinned above the keyboard, and the action row's vertical padding drops from 12 to 4 dp.
     - A header-coloured strip still covers the status bar, so content never draws under it.
     - In all other states, including portrait with the keyboard open, split screen and 200% font, the top bar stays pinned exactly as now.
   - **Constraints:** shared code only (no `android.*`). No ViewModel change. Keep focus, bring-into-view (D-29), validation and the Back, Cancel and system-Back wiring unchanged. Toolbar Back must stay reachable by scrolling up, and must not be duplicated in the semantics tree.
   - **Threshold:** the Title label, field and supporting or error text must fit in the remaining viewport. Report the chosen threshold and the budget arithmetic.
3. **R-4:** fix the `FieldTarget` comment (it now covers label, field and supporting text) and the broken line wrap in the `LabeledField` KDoc.
4. **R-5:** add `Modifier.semantics { heading() }` to the editor title text in both placements.

**Checks:** run focused compile and lint checks as you see fit, but do not run the full `build`: the test writer runs it after both of you finish. Then install the debug build on `emulator-5554` with `adb install -r` only. Never uninstall or clear data. Do not change device settings, and do not touch the emulator config.

**Report:** changed files with line ranges, the threshold and its rationale, the checks you ran and their results, and any deviation.
