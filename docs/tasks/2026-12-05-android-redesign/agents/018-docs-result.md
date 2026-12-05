D018 is applied: six docs changed, prose only, no code or `docs/tasks/` edits. I ran no commands.

**`docs/DESIGN.md` line 5** (known-limit sentence, finding 1)
- New text: "Known limit: on a phone in landscape with the keyboard open, the editor's top bar scrolls with the form and the focused field's label scrolls out of view. At default text size with a standard docked keyboard the field and its error just fit above the pinned actions (checked on a Pixel 8 emulator); at 200% text the error does not fit (confirmed on the emulator), and a taller keyboard may also prevent the fit."

**`docs/IMPLEMENTATION_PLAN.md`**
- **Line 3, step-3 status** (finding 6): added "The D-31 Damson/Iris redesign was implemented on 2026-12-05 with device checks still outstanding." before "A full acceptance-criteria walkthrough…".
- **Line 56, "Remaining" known limit** (finding 1): the clause after "(P-13);" now reads "on a phone in landscape with the keyboard open, the editor's top bar scrolls with the form and the focused field's label scrolls out of view; at default text size with a standard docked keyboard the field and its error just fit above the pinned actions (checked on a Pixel 8 emulator), but at 200% text the error does not fit (confirmed on the emulator), and a taller keyboard may also prevent the fit (P-16)."

**`README.md` line 89** (finding 3): "last verified on 2026-12-05 on Windows 11 with the JDK 21 daemon toolchain (326 host tests, …". The rest of the sentence is unchanged.

**`docs/ARCHITECTURE.md`** (finding 4)
- **Android wiring note, line 57:** now reads "`App(tasks, backHandler)`; it also sets light status-bar icons for the plum header. The manifest…".
- **Source tree:** new line after the `planner` entry: "`app/dayflow/theme: DayflowTheme (Material colour scheme plus header roles via LocalDayflowColors, named text styles)`".
- **Code check:** `MainActivity` calls `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(TRANSPARENT))`, which gives light icons. `DayflowTheme.kt` defines `LocalDayflowColors`, `dayflowColorScheme` and `DayflowTextStyles`.

**`docs/DECISIONS.md`** (finding 5): new row after P-15, phrased like P-13.
- **Decision:** "P-16 | Short-window editor. When less than 220 dp × font scale (minimum 220 dp) remains between the status bar and the keyboard or navigation bar, as on a phone in landscape with the keyboard open, the editor's top bar scrolls with the form, the action row loses its vertical padding but keeps its 48 dp buttons, and the focus scroll targets the field and its error rather than the label. Task decisions T-09, R1-D1 and R2-1."
- **Reason:** "This keeps the pinned Cancel and Save the owner asked for. Limit: at 200% text the error does not fit above the pinned row, and a taller keyboard may also prevent the fit. Showing the whole field group would mean unpinning the actions; the owner may revisit this."
- **Code check:** `TaskEditorScreen.kt` uses `ShortEditorHeight = 220.dp`, scaled by `fontScale.coerceAtLeast(1f)`.

**`docs/V1_SPEC.md` line 9** (finding 6): now ends "The redesign is implemented; some device checks are still outstanding (see the task audit)."

**Finding 2:** I made no edit. No sentence says split screen uses short mode, and the existing "split screen" claims stay as the device evidence supports.

**Open items**
- Neither the D-31 reason column in `DECISIONS.md` nor `docs/DESIGN.md:5` was edited by me. `DESIGN.md:5` already named the outstanding spoken TalkBack walkthrough, Retry on a device and right-to-left layout. I did not re-check the D-31 row from the coordinator's earlier application.
- The 326 host-test count comes from the reviewer's D016 report. I did not check it against test output.
