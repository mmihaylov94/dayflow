F001 targeted closure for W-review (resumed). Read-only. Your D035 findings and the coordinator's dispositions are in
follow-ups/F001/decisions/001-review-dispositions.md. The repairs are on feat/2026-12-07-task-flows in
C:/Users/mmiha/Programming/dayflow-task-flows:
- a61bcc3 (R3, W-impl-A): `hasExplicitDate` in task/Recurrence.kt. The time is always as entered; the date is explicit
  only if it differs from the stored reminder's date. Comment-only edits in TaskRepository/ViewModel. Tests in
  SeriesStartTest, TaskSplitReminderTest, WeeklyPlannerEditorMoreTest. Result: agents/038-implementer-a-r3-result.md.
- a3bb235 (R1, W-impl-C): 7.json restored from 0496a0d (hash cb7f832b…); version 8 with AutoMigration 7→8 adding
  checklist_pending; 8.json hash 91c3c18e…; TaskMigrationV8Test; version expectations 7→8 in older migration tests.
  Result: agents/037-implementer-c-v8-result.md.
- 45cd28f (R4/R5, W-impl-B): KDoc fix; ChoicePillRow measured columns with ChoiceColumnsTest. Result:
  agents/039-implementer-b-nits-result.md.
Reported checks: host suite 1684 (A) and 1688 (B, on a branch with C's commit), 0 failures; checkSharedSources and
assembleAndroidDeviceTest pass. The coordinator runs the configured checks and device checks on 45cd28f next.

Check only that R1, R3, R4 and R5 are correctly fixed, with no regression in the touched code. Look especially at:
R3 for dated inherited dates on splits and start paths, the explicit case with no stored reminder, and the template
choice when only the time changed. R1 for the migration tests really exercising the published v7 hash. Return
closed / not closed per item with file:line evidence, and any new issue.
