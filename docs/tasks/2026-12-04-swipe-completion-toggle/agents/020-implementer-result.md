Your diagnosis is right, and the fix is in `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\SwipeActionRow.kt`. The main sources compile; the fix is not yet confirmed on the emulator or by any test.

**Why the row gets stranded:**
1. On release, `onDragEnd` runs the swipe action, which synchronously adds the task to `pendingCompletion` and launches `scope.launch { offset.animateTo(0f) }` (line 88).
2. On the next recomposition `enabled` is false, so `LaunchedEffect(enabled)` starts its own `offset.animateTo(0f)` inside the effect's coroutine. The Animatable's mutex lets only one animation run, so one of the two returns is cancelled.
3. When storage confirms, `enabled` turns true and the effect restarts. That cancels its coroutine and the return running in it. The new effect does nothing because the row is enabled.
4. The offset stays where it was. Nothing else returns the row to rest until it is recreated.

Storage confirms in tens of milliseconds and the return takes a few hundred, so the window is easy to hit. That fits the 224 px stuck offset in the evidence. I found no better explanation.

**Exact diff (the only change):**
```diff
     LaunchedEffect(enabled) {
-        if (!enabled) offset.animateTo(0f)
+        // The return runs in [scope], not in this effect: a swipe's action can disable the row (cancelling the
+        // release's own return through the Animatable's mutex) and re-enable it moments later, which restarts the
+        // effect and would cancel a return still running, leaving the row off rest. Only a new drag may cancel it.
+        if (!enabled) scope.launch { offset.animateTo(0f) }
     }
```
`scope` comes from `rememberCoroutineScope()` and is cancelled only when the row leaves composition. A change in `enabled` can no longer cancel a running return. The drag-end return and the disabled return both run in `scope`, and whichever survives the mutex finishes.

**The three behaviours you asked about (checked by reading the code, not run):**
- **A new drag still cancels a running return.** `onHorizontalDrag` still calls `offset.snapTo(...)`, which takes the same mutex and cancels it.
- **The gesture stays off while disabled.** `pointerInput(enabled)` still returns early when `enabled` is false.
- **A cancelled drag still returns.** `onDragCancel` still runs `scope.launch { offset.animateTo(0f) }`. If the row is disabled in the middle of a drag, the gesture block restarts and the disabled return brings it back. That return can now no longer be cut short.

**Commands run (from `apps/mobile`):**
1. `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain`: **BUILD SUCCESSFUL in 10s**, no compiler errors or warnings.
2. The first comment line was 121 characters, so I reflowed it and reran the same command: **BUILD SUCCESSFUL in 8s**. My filter showed only the compile task line, but the build succeeded. An `awk` check found no line over 120 characters.

**Gaps:**
- Host tests and the full build were not run; the test writer runs them next.
- The fix needs the emulator stuck-offset run repeated.
- No automated test covers this. The planner tests drive the ViewModel and include no Compose UI test, so a UI test would be a scope decision for you.

I touched no other files. The Gradle slot is free.
