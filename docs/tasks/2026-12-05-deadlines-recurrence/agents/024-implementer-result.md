R-12 and R-13 are done and the compile-only check passed. No tests were run, and the schema did not change.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`

**R-12: chain position replaces the occurrence date in two places**
- **Re-enabling a repeat** on a task that already had a series: P is now taken from the stored series via `positionOf`, the later of D and that series' start.
  - The new series starts at P (it used to start at the anchor).
  - Its high-water mark is max(A, P − 1 day).
  - Without an old series, both are still the anchor.
  - R-9 adoption is unchanged (R-14 is deferred).
- **Split:** the lower bound is now max(A, P − 1 day), where P is the old series' position for D. The new piece's start reuses the same P.
- **Effect on existing tests:** where P equals D, behaviour is as before.
  - One new difference: re-enabling with the due date moved *later* (A > D) now stores start = P (< A) where it used to store the anchor. That follows R-12 as written.
  - This changes the stored `start_date` in that case, so a test asserting start = anchor there would need updating.

**R-13: staying at the top when returning from the editor**
- `KeepAtTopEffect` no longer keeps a `remember`ed key, so returning to the screen no longer resets the comparison.
- After each composition, if the list is at the top and its first row differs from the first row of the list's last layout, it calls `listState.requestScrollToItem(0)`.
- The hoisted `listState` keeps that last layout while the editor is open (confirmed in the Compose foundation 1.13.0 source). So an overview that appeared during editing, or in the same frame the editor closes, is caught when the screen returns.
- It does nothing before the first layout, so the very first layout is unaffected.
- A scrolled list is left alone.
- It does not fight `revealItem`: the reveal measures a frame later, and while it is scrolling the list is no longer at the top.

**Check**
- Command, from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`: `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin --console=plain`
- Result: exit 0, BUILD SUCCESSFUL, no Kotlin errors or warnings. I re-ran it after the last comment rewrap, so it covers the final content.
- Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d024-compile.log`
- 2.json identity hash is still `00082b7445d88d81d02f0982c07b7168`.

**Not run:** host tests (including D025's N4 regressions), device tests, test-source compilation, lint, and any device work. R-13 still needs to be confirmed on the emulator.
