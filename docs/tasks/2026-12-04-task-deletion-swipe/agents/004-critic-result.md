# D003 plan critique: task deletion and swipe actions

**Verdict: ready with corrections.** Finding 1 must be settled in the plan before implementation starts. Findings 2–4 are small changes to the agreed interface, each with a test, and should go into the contract before the test writer starts in parallel. Finding 5 is a docs gap. Nothing violates scope or architecture: no new dependency, persistence stays behind `TaskOperations`, and every API proposed lives in shared Compose code.

## Findings

**1. Blocker: the swipe row will very likely break two of the user's requirements.**
- **Where:** D002 §3 "Swipe row" (`agents/002-planner-result.md:72-77`), risks 1–2 (`:134-135`), and the fallback in D001 risk 1 (`agents/001-planner-result.md:232`). File: `WeeklyPlannerScreen.kt`.
- **Evidence:** the user requires "Keep the task visible until deletion succeeds" and "A short or abandoned drag snaps back without triggering either action" (`prompts/001.md:12,14`). The Q1 answer says "the task stays fully visible" (`clarifications.md:10`). The plan asks for the non-deprecated `SwipeToDismissBox` API and also says the row "must never settle off-screen" (`:77`). It leaves any conflict between those two for the emulator to find.
- **Upstream behaviour (not checked against the resolved jar):**
  - `onDismiss` runs only after the fling has settled at the dismissed position, which is the full row width, i.e. off-screen. The only way to refuse a dismissal (`confirmValueChange`) is deprecated.
  - The fling decides by a fixed internal speed threshold of about 125 dp/s, so a fast short flick dismisses.
  - The fallback has the same trap. In Foundation 1.8+, the `AnchoredDraggableState` constructor that accepts a speed threshold is deprecated. The non-deprecated `AnchoredDraggableDefaults.flingBehavior` has no speed parameter.
- **Consequence:** the row slides fully off-screen and comes back. A quick short left-to-right flick completes the task without a dialog. Both would only show up on the emulator, after review, forcing rework and a second review of `WeeklyPlannerScreen.kt`.
- **Smallest fix:** decide now.
  - Build the row as a small composable on `Modifier.draggable(Orientation.Horizontal)` with an `Animatable` offset clamped to ±width.
  - In `onDragStopped`, ignore speed. If |offset| ≥ 40% of the width, call `requestDelete` or `completeBySwipe` for that direction. Then always animate back to 0.
  - Draw the reveal from the sign of the offset: trash in the error colour, or a checkmark in the primary colour, on `surfaceVariant`.
  - All of these are non-deprecated Foundation APIs in shared code, with no new dependency.
  - Alternatively, make "confirm the API in the IDE from the sources jar" the implementer's first step, with this design as the pre-agreed outcome.
  - Update C2/P-15 to match. T-01 records the behaviour the user chose, not the component, so switching does not contradict their answer.

**2. Should-fix: a delete retry can run at the same time as a save.**
- **Where:** D002 §2 `retryEditorDelete` (`:39`) and "While `isDeleting`" (`:53`). File: `WeeklyPlannerViewModel.kt`.
- **Evidence:** the guard is only `deleteFailed && !isDeleting`. After a delete failure, Save is still enabled (`editable = !(isSaving || isDeleting)`). `save()` never clears `deleteFailed` (`WeeklyPlannerViewModel.kt:169-177`), so the delete banner's Retry stays tappable while a save runs.
- **Consequence:** `editTask` and `deleteTask` run concurrently.
  - If the save finishes first and the delete then fails, `updateEditor` runs on a null editor and the error disappears silently. That violates "report the error".
  - If the save moved the task to another week, "Saved to…" appears for a task that is then deleted.
- **Fix:** add `!isSaving` to the `retryEditorDelete` guard, and set `deleteFailed = false` when a save starts. Test: a delete fails, a save is held at the gate, then `retryEditorDelete` leaves `deleteCalls` at 1.

**3. Should-fix: the list Retry snackbar can delete the task that is open in the editor.**
- **Where:** D002 §2 "List delete throws" (`:50`). File: `WeeklyPlannerViewModel.kt`.
- **Evidence:**
  - The snackbar effect runs at App level, and both screens share one `SnackbarHostState` (`App.kt:37-51`, `:57`). A Long-duration Retry snackbar therefore stays visible and tappable inside the editor.
  - A failure removes the ID from `pendingDeletion`, so `startEditing` on that task is allowed again.
  - `onMessageAction(DeletionFailed)` has no editor guard, unlike `requestDelete` (`:40`).
- **Consequence:** the task is deleted under an open editor with unsaved edits. The next Save shows "This task no longer exists", so those edits can't be saved.
- **Fix:** make `onMessageAction(DeletionFailed)` do nothing when the editor is open on that task (the editor's trash stays as the retry path). Otherwise send it through the same guarded path as `confirmDelete`, which skips IDs already pending. Add a host test.

**4. Should-fix: the checkbox stays enabled while a list delete is pending.**
- **Where:** C6 (`agents/001-planner-result.md:69`) and D002 §3 (`:74`). Files: `WeeklyPlannerScreen.kt:232,339` and `WeeklyPlannerViewModel.kt:296-313`.
- **Evidence:** `isPending` only reflects `pendingCompletion`. C6 turns off the row tap and swipes, but not the checkbox. `changeCompletion` has no `pendingDeletion` guard.
- **Consequence:** a completion write runs alongside the delete. If the delete wins, a "“X” no longer exists." snackbar follows a successful deletion.
- **Fix:** pass `isPending = id in pendingCompletion || id in pendingDeletion` to the row, covering both the checkbox and the gestures. Make `changeCompletion` do nothing for IDs in `pendingDeletion`. Add a host test.

**5. Should-fix (docs): two status lines that will become false are missing from the docs list.**
- **Evidence:** `docs/ARCHITECTURE.md:3` says "Task deletion UI is not implemented yet." `docs/IMPLEMENTATION_PLAN.md:3` lists "Task deletion UI" as remaining. D002 §7 lists only ARCHITECTURE:50, 54 and IMPLEMENTATION_PLAN step 3.
- **Fix:** add both lines. Optionally refresh the host-test count in `README.md:86` if the build is re-verified.

**6. Optional: the shared dialog can't be `private`.**
- **Evidence:** D002 `:67` calls it "one private composable, used by both screens". A private top-level function in Kotlin is visible only in its own file, and the two screens are separate files.
- **Fix:** make it `internal` in one of the files the implementer already owns, to avoid duplicating it or adding a file outside the ownership table.

**7. Optional: the disabled trash button still looks fully red.**
- **Evidence:** `Icon(tint = error)` overrides the button's disabled content colour, so the icon looks active while saving or deleting.
- **Fix:** use `IconButton(colors = IconButtonDefaults.iconButtonColors(contentColor = colorScheme.error))` with the icon's default tint, so the disabled state dims automatically.

**8. Optional: risk 5 understates the edge problem.**
- **Evidence:** with gesture navigation, Back works from both screen edges. The weekly screen has no Back handler (only the editor registers one, `TaskEditorScreen.kt:93`), so an edge swipe in either direction leaves the app.
- **Fix:** name both edges in the known limit and in the PR report. Emulator step 7 already covers edges. Accepting the limit is reasonable, because Android caps gesture exclusion.

## Requirement coverage, C3/C4 and parallel work

- **Coverage:** every bullet in `prompts/001.md` maps to a requirement in R1–R13 plus a host test or emulator step. The one gap is that the gesture-to-callback wiring is checked on the emulator only, because there is deliberately no UI-test dependency. That is an acceptable limit as long as it is reported.
- **C3 (retry without asking again): acceptable.** The user already confirmed once and asked for retry. It depends on the guards in findings 2 and 3.
- **C4 (`TaskNotFound` counts as success): acceptable.** The user's intent is met, and it also gives a way out of the editor's "task no longer exists" state.
- **Parallel work:** one implementer plus one test writer stays within the AGENTS.md limits and is justified by the pinned interface. The guard changes from findings 2–4 need to be in the interface before the test writer starts.

## Risks 1 and 2: not verified

I could not check them against the resolved artifacts. The local Gradle cache holds only compressed sources jars, which read-only file tools can't open, and no extracted `SwipeToDismissBox` source:
- `C:\Users\mmiha\.gradle\caches\modules-2\files-2.1\org.jetbrains.compose.material3\material3\1.13.0\d427acb7f67ecb521c7210ea9cac8519253210c3\material3-1.13.0-sources.jar`
- `C:\Users\mmiha\.gradle\caches\modules-2\files-2.1\androidx.compose.material3\material3-android\1.5.0\b6f51a2e6b2bd9dfcff83ea6ee089eb7af8ec6d3\material3-android-1.5.0-sources.jar`
- `C:\Users\mmiha\.gradle\caches\modules-2\files-2.1\androidx.compose.foundation\foundation\1.13.0\961592d0c601558d98a8349a790d353851b7c621\foundation-1.13.0-sources.jar`

Going by upstream Material3 1.4+ and Foundation 1.8+, both risks are likely to happen, as described in finding 1. Opening `SwipeToDismissBox` from one of these jars in the IDE confirms it in minutes.

## What I inspected

The prompt, clarifications, decisions, the D001 and D002 planner results, AGENTS.md, V1_SPEC.md, DECISIONS.md, README.md, ARCHITECTURE.md, IMPLEMENTATION_PLAN.md, `libs.versions.toml` and `composeApp/build.gradle.kts`. Under `apps/mobile/composeApp/src`: `App.kt`, `TaskOperations.kt`, `TaskRepository.kt`, `TaskResults.kt`, the planner ViewModel, UI state, text and rows, both screens, `FakeTaskOperations.kt`, `WeeklyPlannerCompletionTest.kt` and `WeeklyPlannerRepositoryIntegrationTest.kt`. I did not read `PlannerIcons.kt`, `PlannerTextTest.kt`, DATA_MODEL.md beyond line 45, or CLAUDE.md beyond what was shown to me. No commands were run.
