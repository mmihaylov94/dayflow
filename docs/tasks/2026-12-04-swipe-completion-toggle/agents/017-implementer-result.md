I've updated the `deferredDeletionRetries` KDoc in `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt` (lines 63–67). No code changed.

Before:
```kotlin
    /**
     * Deletion Retries (task id to title) tapped while that task's completion was pending. Each is offered again as a
     * new message when the completion finishes, unless the task turned out to be gone.
     */
```

After:
```kotlin
    /**
     * Deletion Retries (task id to title) tapped while that task's completion was pending. Each is offered again as a
     * new message when the completion finishes, unless the task turned out to be gone or is being deleted (see
     * [isBeingDeleted]); then it is dropped.
     */
```

**Checks:** none were run, as instructed (no Gradle). The test writer runs the full build next.
