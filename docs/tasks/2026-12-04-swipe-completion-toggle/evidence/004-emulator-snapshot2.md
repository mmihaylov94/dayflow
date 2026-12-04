# Evidence 004: emulator acceptance on snapshot 2 (7c789897…)

Run by the coordinator with the dayflow-ui-review skill on 2026-12-04, about 22:03–22:12 local time.
- Device: emulator-5554, AVD Pixel_8, Android 16, 1080x2400, gesture navigation.
- Build: debug APK from D015, built at fingerprint 7c7898973062855ded8cc6d11ef2add56eee9cf68e0942395a23c9943bec435c, installed with `adb -s emulator-5554 install -r`.
- Only disposable tasks "ZZ Swipe A" and "ZZ Swipe B" were used, in Work Tasks for next week (7–13 Dec 2026), which started empty (0/0).
- The user's existing current-week tasks were unchanged at the end: Work Tasks 2/3, Personal Development 0/1, Events 0/1.
- Screenshots are in .dayflow/ui-toggle/, which is ignored. Airplane mode was on from the start until cleanup.

Snapshot 3 (369593a5…) differs from snapshot 2 only by a ViewModel KDoc comment and one new host test (manifest comparison in evidence/003-content.json). Carrying this evidence over to snapshot 3 needs the reviewer to confirm that delta.

| Step (plan 003 §9) | Observation | Result |
| --- | --- | --- |
| 1–2. Create A, then B | "Work Tasks, 0 of 2 completed"; A above B | Pass |
| 3. Hold a right drag on A past 40% | A checkmark (primary colour) shows at the left on surfaceVariant (02-drag1-held.png) | Pass |
| 3. Release | A is checked ("Reopen “ZZ Swipe A”", checked=true) and moved below B. Header "1 of 2 completed" (03-after-swipe1.png) | Pass |
| 4. Hold a right drag on completed A | A distinct curved-arrow `undo` icon shows at the left (04-drag2-held.png) | Pass |
| 4. Release | A is unchecked and back above B. Header "0 of 2 completed" (05-after-swipe2.png) | Pass |
| 5. Airplane mode on, force-stop, COLD launch, go to next week | A is unchecked and above B; "0 of 2 completed" (06-after-restart.png) | Pass |
| 6. Short right drag of 300 px (about 28%) | No change, and the row is at rest | Pass |
| 6. Right-to-left swipe past 40% | "Are you sure you want to delete?" with Cancel and Delete (08-rtl-dialog.png). Cancel leaves the task | Pass |
| 7. Delete both test tasks by right-to-left swipe and Delete | "Work Tasks, no tasks" | Pass |
| Row returns to rest after a toggle swipe | **Intermittent defect.** In 3 of 12 toggle swipes the row stayed off rest after release: +6 px, +19 px and +224 px. At +224 px the reveal (surfaceVariant and checkmark) stays visible beside the row (07-stuck-offset.png). It was still stuck 7 s later, until the app restarted. The completion state, order and counts were correct each time. | **FAIL (UI)** |

## Stuck-offset defect: diagnosis from source (coordinator; not independently confirmed)

`SwipeActionRow.kt` (introduced in c0c4997, so already on PR #11 and unchanged in this mechanism by this task):
- `onDragEnd` launches `offset.animateTo(0f)` in the composable's `scope` (line 88).
- The swipe action marks the task pending, so the screen passes `enabled = false`.
- `LaunchedEffect(enabled)` then starts its own `animateTo(0f)` (lines 64-66). Animatable's mutex cancels the first animation.
- When storage confirms, `enabled` becomes true. The `LaunchedEffect` restarts, which cancels its coroutine in the middle of the animation.
- The offset is left wherever it was. Nothing animates it back until the row is recreated.

PR #11's original swipe-to-complete had the same window. This task makes it reachable in both directions and repeatedly.

The likely fix is small, in SwipeActionRow.kt only. One option is to run the disabled-return animation in `scope`, which a key change does not cancel. Another is to animate to rest whenever the row is not being dragged. A fix still needs a regression check and a repeat of this emulator run.

## Not run

- Failure and Retry paths, deferred deletion Retry: these cannot be induced on a device and are host-tested only.
- TalkBack, large text, dark theme: the visuals changed only by the new icon.
- Device state was restored: airplane mode off. Rotation and night mode were not changed.
