Assignment: D020, dayflow-implementer, W-implementer, resume, phase repair round 3 (user-authorized; decisions.md K10, clarifications.md Q1)
Defect: evidence docs/tasks/2026-12-04-swipe-completion-toggle/evidence/004-emulator-snapshot2.md, section "Stuck-offset defect". After a toggle swipe the row sometimes stays off rest, by as much as 224 px with the reveal visible, until it is recreated.
Coordinator diagnosis: on release, `onDragEnd` runs `scope.launch { offset.animateTo(0f) }`. The action makes the task pending, so `enabled` becomes false, and `LaunchedEffect(enabled)` starts its own `animateTo(0f)`, which cancels the first through Animatable's mutex. When storage confirms, `enabled` becomes true and the effect restarts, cancelling that animation midway.
Goal: verify this diagnosis against `SwipeActionRow.kt`, or report a better one. Then make the smallest fix, so that no `enabled` change can strand the row off rest. For example, launch the disabled-return in `scope`, which a key change does not cancel. Also confirm:
- a new drag still cancels a running return
- the gesture stays off while disabled
- a cancelled drag still returns
Add a short comment explaining why.
Ownership: `SwipeActionRow.kt` only.
Checks: run `:composeApp:checkSharedSources :composeApp:compileAndroidMain`. No host tests; the test writer runs the full build next.
Return: whether the diagnosis is confirmed, the exact diff, and the commands you ran with their outcomes.
