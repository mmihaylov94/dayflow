# Evidence 006: emulator acceptance and stuck-row regression on snapshot 4 (37d837e8…)

Run by the coordinator with the dayflow-ui-review skill on 2026-12-04, about 22:15–22:21 local time.
- Device and method: the same as [evidence 004](004-emulator-snapshot2.md), on emulator-5554.
- Build: debug APK from D021, at fingerprint 37d837e8c6f2a3d5d4aa8d66a503ebde6136c788b2159560eca3c709d644398d. The fingerprint was checked again just before `adb install -r`.
- Tasks: disposable "ZZ Swipe A" and "ZZ Swipe B" in Work Tasks for next week, which started empty.
- Device state: airplane mode was on during the run and turned off afterwards. The user's current-week tasks were unchanged: Work Tasks 2/3, Personal Development 0/1, Events 0/1.
- Screenshots are in .dayflow/ui-toggle/ (files 10-* and 11-*).

| Check | Observation | Result |
| --- | --- | --- |
| Stuck-row regression | 24 consecutive right swipes on A, each read 2 s after release with a uiautomator dump. A's title was at rest (x=158) after all 24, and nothing was off rest. On snapshot 2 it was off rest in 3 of 12. | Pass |
| Toggle state after every swipe | The swipes alternated: "Reopen “ZZ Swipe A”" with A below B and "1 of 2 completed", then "Mark “ZZ Swipe A” complete" with A above B and "0 of 2 completed". This held for all 24. | Pass |
| Held reveal on an incomplete task | A checkmark (10-s4-held-check.png) | Pass |
| Held reveal on a completed task | The distinct `undo` icon (11-s4-held-reopen.png) | Pass |
| Offline cold restart after an even number of swipes | A is incomplete and above B, with "0 of 2 completed" | Pass |
| Short right drag of 300 px | No change, and the row is at rest | Pass |
| Right-to-left swipe | The delete dialog opens. Cancel keeps the task at rest. | Pass |
| Cleanup | Both tasks were deleted by swipe and Delete, and the list shows "Work Tasks, no tasks" | Pass |

Automation obstacle: there is no Compose UI-test dependency or setup, as recorded in [agents/021-test-writer-result.md](../agents/021-test-writer-result.md) and IMPLEMENTATION_PLAN.md:53. Adding one would be a new dependency, which AGENTS.md rejects. This repeatable emulator procedure is therefore the regression check.

Not run: the failure and Retry paths, which are host-tested only; TalkBack; large text.
