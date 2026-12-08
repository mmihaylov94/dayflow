Follow-up F001 documentation for W-docs (resumed, APPLY mode). Task docs/tasks/2026-12-07-task-flows, PR #23.
Read follow-ups/F001/prompt.md, plan.md and the implementation results follow-ups/F001/agents/031-, 032-, 033- and
034-*-result.md. Worktree C:/Users/mmiha/Programming/dayflow-task-flows at 62112c5. Edit documentation only; the
code reviewer is reviewing the same snapshot in parallel. Do not commit.

The owner's follow-up turned four P-34 defaults into owner-reported defects, now fixed. Apply:
1. docs/DECISIONS.md
   - D-62: replace "Other dates keep their fixed English formats" and "Mixed formats are P-34". All task dates now
     follow the configuration locale (TaskDateFormat, provided like WeekRangeFormat).
   - Add a new decision after the current highest D number (check it) for locale task dates. Give the forms per label
     with en-US/en-GB/bg-BG examples from 032-result. The reminder time follows the system 12/24-hour setting; History
     completion times stay 24-hour. The app's own words stay English. Deviations from the prototype (no seconds, no
     Bulgarian "ч.", ICU year forms) go in P-34.
   - D-67: amend the split and start rules with the explicit vs inherited reminder rule (031-result): explicit kept as
     entered on splits, and on undated create, add-repeat and restart. Inherited undated moves by D→S on splits. Dated
     reminders on create, add-repeat and restart move with the deadline (coordinator decision: consistent with the
     existing approved behaviour and test). Note that editor validation, repository and test fake share one pure
     function.
   - D-66 (draft scope): add that a draft of an existing task is written while its checklist is loading or failed. Its
     checklist is marked pending, never stored as empty, and restores from storage on load. The Notes/Subtasks switch
     and subtask rows wait for the load (schema v7 `editor_draft.checklist_pending`).
   - Repeat controls (find the D entry for the editor's Repeat UI, likely D-67 or D-64): equal-width fully rounded pills
     with a solid primary fill, weekdays on one row at 411 dp, wrapping at large text.
   - P-34: remove items (1), (20), (21) and (23) as resolved by F001, saying so in one short sentence with the
     decision references, rather than leaving them as pending defaults. Keep the other items' numbers stable (for
     example "(1) resolved in F001, see D-xx"). Add new pending items for the FU3 prototype deviations, and for the
     weekday wrap at large text if it differs from the prototype (the prototype never wraps).
2. docs/V1_SPEC.md: update the AC-TF criteria that mention fixed English dates, the reminder refusal on a relocated
   split, the draft gap while the checklist loads, or the chip appearance, so they state the new behaviour.
3. docs/DATA_MODEL.md: the editor_draft `checklist_pending` column (v7, unreleased in this PR, no new version).
4. docs/ARCHITECTURE.md: TaskDateFormat beside WeekRangeFormat (App provides both; no English fallback in production).
5. docs/DESIGN.md: only the status lines that mention these four items, if any.
Keep the existing style: concise, no history narration beyond the decision references. Report every file and section
changed and anything you could not reconcile with the code.
