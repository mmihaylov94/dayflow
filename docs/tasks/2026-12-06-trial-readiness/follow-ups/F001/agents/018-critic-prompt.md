Assignment: D018, dayflow-plan-critic, logical worker W-critic, resume (runtime afea90ea73dc26b90), follow-up F001, phase targeted critique (one round).

Context: PR #19 owner review found that a late inexact reminder is dropped when the task is edited or moved after its reminder time (the C-5 rule `task.updatedAt <= reminder instant` in `ReminderReconciler.isDeliverable`, which you have not seen in code; review 001 called it R1-4). The owner wants it delivered exactly once, while keeping suppression for deleted, completed, and reopened-after-the-reminder-time tasks, and for obsolete callbacks after a reminder was removed or changed.

Read `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/plan.md`, especially S-F1-1: a nullable `reopened_at` column in schema v4 through `AutoMigration(3,4)`, set by every path that clears a completion. Then read the code it touches: `androidMain/.../reminder/ReminderReconciler.kt`, `commonMain/.../data/TaskRepository.kt`, `TaskDao.kt`, `TaskEntity.kt`, `DayflowDatabase.kt`, and the existing migration tests.

Scope: critique only S-F1-1 and the F1-2 fix design. Check:
- Is a schema change needed, or does existing state (the scheduled record, the delivered mark, `completed_at`, the check that runs after completion) already make the reopen case safe deterministically?
- Is every completion-clearing path covered: reopen from the week view, Inbox, History, swipe, editor, the review move, and series operations?
- Are there copy or split paths that must reset or carry the field?
- What are the migration risks, given that v3 is unreleased but installed on test emulators?
- Can the F1-2 rule cancel a notification that should stay, or miss one?

Don't re-review anything else.

Ownership: READ ONLY. Checks: none. Budget: about 20 tool calls.

Return: prioritized findings, each with evidence (file:line) and a concrete recommendation, plus a one-line verdict on S-F1-1: keep, change (to what) or drop.
