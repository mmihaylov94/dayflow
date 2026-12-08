F001 finishing pass for W-test. The task worktree C:/Users/mmiha/Programming/dayflow-task-flows is now at f1813a5:
928cbbd (your regressions), then a95d8c7 (W-impl-B: FU3 locale task dates, TaskDateFormat, FU4 RepeatPills), then
9b4893a (W-impl-A: FU1 splitReminder/startReminder) and f1813a5 (W-impl-C: FU2 pending-checklist drafts, schema v7
checklist_pending). Results: follow-ups/F001/agents/031-, 032- and 033-*-result.md. You are the only Gradle runner in
this worktree. Do not commit.

Add only what is missing, in test files:
1. FU2: while an existing task's checklist is loading or failed, `selectContentMode` is ignored (mode unchanged, no
   draft change). After a successful load it works again. Put it in WeeklyPlannerDraftTest or WeeklyPlannerEditorTest.
2. FU2: a pending draft restored while the checklist load fails again stays pending. The title is kept, Save stays
   held, and a later successful retry restores the stored items (IDs, order, checked states).
3. FU1: a ViewModel-level test that adding a repeat to an undated one-off with an unchanged reminder, which needs k > 0,
   is checked after the move, as storage does (W-impl-A's noted side effect). Skip it if no k > 0 case is reachable
   through the editor, and say why.
4. FU3: one ViewModel- or label-level check that formatting is display-only: the same stored task gives different
   due/reminder text under two TaskDateFormat instances, and the stored values and the draft are unchanged.

Then run the full `./gradlew.bat :composeApp:testAndroidHostTest` once from apps/mobile and report total/failed with
the names of any failures, plus the files changed. Keep assertions strict.
