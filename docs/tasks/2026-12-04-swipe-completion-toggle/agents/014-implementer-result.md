The re-offer in `changeCompletion` now also skips a task whose editor delete is still in flight. The main sources compile and pass the shared-source check; host tests were not run, as assigned.

**Change, `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt` only:**
- **New private helper** `isBeingDeleted(id: TaskId): Boolean`, placed just above `shownTask`. It returns true when `id in uiState.pendingDeletion`, or when an editor is open on `EditorTarget.Existing(id)` with `isDeleting` set. Its KDoc explains that an editor delete still waiting for storage shows only as `isDeleting`, and the task joins `pendingDeletion` once storage confirms.
- **`changeCompletion`'s `finally`:** the condition is now `if (!taskMissing && !isBeingDeleted(id))`. The deferred entry is still always removed first, and the inline comment is unchanged because it already describes this case.
- **`changeCompletion` KDoc:** the deferred Retry is dropped if the task was not found or is being deleted (see `[isBeingDeleted]`).

I read `deferredDeletionRetryIsNotOfferedAgainWhenTheTasksDeleteStartedMeanwhile` without editing it. Tracing it against the new code:
1. The Retry is deferred while the completion is pending.
2. The test opens the editor and starts its delete. The task is not yet in `pendingDeletion`, only in `isDeleting`.
3. When the completion's `finally` runs, `isBeingDeleted` is true, so no message appears and the deferral is cleared.
4. After the delete gate opens, the editor closes, the task is no longer listed, and no message appears.

That matches the test's assertions, but I have not run it.

**Commands run:**
- `cd apps/mobile && ./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain` (Git Bash): **BUILD SUCCESSFUL in 9s**. Both tasks ran, and the compiler printed no errors or warnings.

**Gaps:** host tests, `build`, lint and test-source compilation were NOT RUN. The test writer runs the host tests next.

I touched no other files. The Gradle slot is free.
