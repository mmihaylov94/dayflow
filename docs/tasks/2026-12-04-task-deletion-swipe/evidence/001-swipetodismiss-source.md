# Evidence 001: resolved SwipeToDismissBox behavior

Coordinator inspection, 2026-12-04, to settle critic finding 1 (agents/004-critic-result.md).

Source: `org.jetbrains.compose.material3:material3:1.13.0` sources jar from the local Gradle cache
(`.../d427acb7f67ecb521c7210ea9cac8519253210c3/material3-1.13.0-sources.jar`), file
`commonMain/androidx/compose/material3/SwipeToDismissBox.kt`, extracted to the session scratchpad (not committed).

Observed:
- Anchors are `Settled at 0f`, `StartToEnd at width`, `EndToStart at -width` (lines 340-349).
- `onDismiss` is invoked from `LaunchedEffect(state.settledValue, ...)` only when `settledValue != Settled` (lines 363-367), i.e. after the row has settled at the full-width (off-screen) anchor.
- The non-deprecated state constructor/remember take only `positionalThreshold`; the variants with `confirmValueChange` are `@Deprecated(ConfirmValueChangeDeprecated)` (lines 88-98, 266-273).
- Fling uses `AnchoredDraggableDefaults.flingBehavior(state, positionalThreshold)` (lines 323-328); the deprecated path uses a fixed `DismissVelocityThreshold = 125.dp` (line 405-406). No velocity parameter is exposed on the non-deprecated path.

Conclusion: with the non-deprecated API the row necessarily slides fully off-screen before any callback, contradicting "keep the task visible" / T-01, and velocity cannot be ignored, risking short flicks triggering actions. Critic finding 1 is confirmed.
