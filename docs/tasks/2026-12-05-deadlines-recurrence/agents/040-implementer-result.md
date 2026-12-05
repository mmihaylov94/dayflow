I fixed V-2. After "Show fewer", the list now brings back the "Due today" heading, the three preview rows and the toggle together, instead of putting the toggle at the top. The focused check passed. The scroll itself still needs checking on the emulator.

**File changed:** `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt` only.

**Behaviour:**
- Tapping "Show fewer" still waits a frame, then calls a new helper, `revealCollapsedDueToday(currentRows, "due-toggle", clearance)`.
- If the toggle is already fully visible above the add button and any snackbar, nothing scrolls.
- Otherwise it scrolls the "Due today" heading to the top and checks again once the list has settled. If the toggle is now fully visible, the section fits, and the heading, the three rows and the toggle all show.
- If the toggle is still not fully visible (for example at very large text in a short window), it scrolls the toggle to the top, as before.
- I couldn't measure whether the section fits before scrolling, because the rows above the screen haven't been laid out yet. So in that "doesn't fit" case there are two scroll animations in a row.
- If no "Due today" heading row exists, it falls back to the previous scroll to the toggle.
- I moved `revealItem`'s visibility test into a shared private helper, `isFullyVisible(key, clearancePx)`. `revealItem` behaves the same for its other callers, and the `"due-toggle"` key is unchanged.

**Check:** I first confirmed with `./gradlew --status` that the only Gradle daemon was idle. Then, from `apps/mobile`, I ran `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain`. It exited with code 0 (BUILD SUCCESSFUL in 55s), with no errors or warnings. Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d040-check.log`.

Planner tests were not run, since they belong to the verification wave.

**Still open from D034:**
- When I ran D034's check, the host tests failed to compile at `RecurrenceReviewRegressionTest.kt:137`. That file belongs to the test writer, so the planner host tests are still unconfirmed from my side.
- Still to check on the emulator: the en-US and en-GB date-entry patterns, the picker across rotation, and how this scroll looks at 200% text or with 10 or more tasks due today.
