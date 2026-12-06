Assignment: D002, dayflow-planner, W-planner, resume, plan (finalize)

Goal and done condition: Produce plan revision 002 (final) from your draft 001 and the owner's answers. Return the complete final plan text (I will save it as plans/002-final.md, so it must stand alone; repeat unchanged sections rather than referencing 001). Remove the open-question section and replace every "(Qn)" dependency with the answered behaviour. Keep [AD] markers on remaining agent defaults.

State: unchanged; branch feat/2026-12-06-lists-checklists, no code changes. Snapshot WRITING.

Delta since your last assignment — owner answers (clarifications.md, 2026-12-06):
- Q1: three fixed kinds: List, Shopping list, Checklist (your A).
- Q2: every checklist item is usual and starts selected (your A).
- Q3: Category sheet, then week chooser; task created directly with the item's title only (your A).
- Q4: nothing cascades; D-30 task dialog unchanged; deleted task leaves the item unlinked with its last shown state; item/list dialogs say the task stays (your A).
- Q5: **differs from your recommendation**: import candidates are ALL tasks, unfinished and completed (Inbox and all weeks), deduplicated: identical trimmed titles collapse to one item and titles already on the list are skipped and counted. Update observeImportCandidates, the Import screen grouping/labels (how completed tasks appear, e.g. a completed marker [AD]), AC-71 and its tests.
- Q6: checklist locked during an active trip; extras only (your A).
- Resolved gap: `FakeTaskOperations` lives in commonTest package `app.dayflow.testing`; `composeApp/build.gradle.kts:29` adds the commonTest "test" tree to androidDeviceTest, so a `FakeListOperations` in commonTest is visible to `AcceptanceSupport.kt`.
- Resolved gap: README commands (run from apps/mobile): `.\gradlew.bat build` (lint, release assemble, shared-code check, host tests, device-test APK compile); `.\gradlew.bat :composeApp:testAndroidHostTest [--tests 'app.dayflow.data.*']`; `.\gradlew.bat :androidApp:installDebug`.
- Coordinator note: decision IDs D-42 onward are free in docs/DECISIONS.md; record the scope change and Q1–Q6 answers there in the doc step.

Ownership: READ ONLY. Checks: NO COMMANDS.
Return: outcome; the complete final plan text; any remaining gaps (no new owner questions unless a blocker).
