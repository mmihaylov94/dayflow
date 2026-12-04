D006 is done: the product slice is in, and the main sources compile and pass the shared-source check. Host tests were not run, as assigned.

**Changed files** (only my five):
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`
  - `completeBySwipe` is replaced by `toggleCompletionBySwipe(task: Task)`. It reads `shownTask(task.id)`, returns if the task isn't shown, and calls `changeCompletion(shown.id, shown.title, !shown.isCompleted)`. There is no new write path.
  - New `private var deferredDeletionRetries: Map<TaskId, String>`.
  - `onMessageAction(DeletionFailed)` clears the message as before, then routes:
    - editor open: ignored
    - task id in `pendingDeletion`: ignored
    - task id in `pendingCompletion`: deferred
    - otherwise: `deleteFromList`
  - `changeCompletion` keeps a local `taskMissing` flag, set on `TaskNotFound`. In `finally`, after removing the id from `pendingCompletion`, it takes out any deferred entry for that id.
    - If the task wasn't found, the deferral is dropped and the `TaskMissing` message stays.
    - Otherwise it sets `DeletionFailed(nextMessageId(), id, deferredTitle)`. Because this runs after the `catch`, it replaces a `CompletionFailed` (C4).
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt`
  - New `swipeRightIcon: ImageVector` parameter, placed after `onSwipeRight` and before `modifier`, plus its import.
  - The hard-coded `PlannerIcons.Check` is now `swipeRightIcon`. It is still decorative, tinted primary and start-aligned.
  - The KDoc gained one sentence. The threshold, gesture detector and strings are unchanged.
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
  - `onCompleteBySwipe` is renamed to `onToggleCompletionBySwipe` in `WeeklyPlannerScreen` and `LoadedBody`.
  - It passes `swipeRightIcon = if (task.isCompleted) PlannerIcons.Reopen else PlannerIcons.Check`.
  - The screen KDoc and the row comment are updated.
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerIcons.kt`
  - New `Reopen` icon with the comment `` `undo`, v13: the swipe-to-reopen reveal. Mirrored in right-to-left layouts. `` and `autoMirror = true`.
  - The header is unchanged. The `Check` comment already said "swipe-to-complete reveal".
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\App.kt`: binds `onToggleCompletionBySwipe = viewModel::toggleCompletionBySwipe`.

**Icon source:** the primary source, not the fallback, so P-12 needs no second-source note.
- I found `images/material/icons/materialicons/undo/baseline_undo_24.xml` by listing `C:\Program Files\Android\Android Studio\plugins\android\lib\android.jar`.
- I extracted it and `icons_metadata.txt` only into `C:\Users\mmiha\AppData\Local\Temp\claude\s\188271643588\scratchpad\undo-extract`.
- The metadata gives `undo` version 13, and the asset has `android:autoMirrored="true"`.
- I compared the path data in the source file with the asset's `pathData` using a script, and they are identical.

**Commands run:**
1. A process listing before Gradle showed only idle Gradle/Kotlin daemons and Android Studio's JVM, so no other build was running.
2. `cd apps/mobile && ./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain` (Git Bash): **BUILD SUCCESSFUL in 14s**. `checkSharedSources` and `compileAndroidMain` both ran, and the output showed no compiler errors or warnings, only Gradle's general deprecation notice.

**Gaps:**
- Host tests, `build`, lint and test-source compilation were NOT RUN.
- `git status` also shows the three test files as modified. Those are D007's, and I did not touch them.

**Deviations and interface notes:** no deviations. One detail for the test writer: the re-offered `DeletionFailed` uses the title from the deferred Retry message, as in plan §6.
