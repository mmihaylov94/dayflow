Both repair changes for D012 are in, and the main sources still compile and pass the shared-source check. Host tests were not run, as assigned.

**R3, `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`**
- In `changeCompletion`'s `finally`, the deferred entry is still always removed. The re-offer condition is now:
  ```kotlin
  // Not offered again if the task is gone or another delete of it started meanwhile (the editor's).
  if (!taskMissing && id !in uiState.pendingDeletion) {
  ```
- The `changeCompletion` KDoc now says the deferred Retry is also dropped while the task's delete is pending.

**R4, `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt`**
- The KDoc sentence now says "a decorative trash icon shows at the end for a left drag and [swipeRightIcon] at the start for a right drag."
- The alignment code is unchanged.

**Commands run:**
- `cd apps/mobile && ./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain` (Git Bash): **BUILD SUCCESSFUL in 12s**. Both tasks ran, and the compiler printed no errors or warnings.

**Gaps:**
- Host tests, `build`, lint and test-source compilation were NOT RUN.
- No test covers the new `pendingDeletion` drop unless D013 adds one.

I touched no other files. The Gradle slot is free.
