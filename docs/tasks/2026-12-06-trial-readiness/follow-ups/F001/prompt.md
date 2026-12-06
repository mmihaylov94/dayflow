/kordrun:follow-up docs/tasks/2026-12-06-trial-readiness

Fix the two reminder findings from the review of Dayflow PR #19. Use its existing branch, feat/2026-12-06-trial-readiness, and update the same PR.

1. A delayed reminder must survive unrelated edits. Set a reminder for 10:00 with exact alarms disabled. At 10:01, while the alarm is pending, edit the task’s notes. When the alarm arrives, it must deliver exactly once. Cover moving the task to another week during that window too. Preserve suppression for deleted or completed tasks, tasks reopened after the reminder time, and obsolete alarm callbacks after a reminder was removed or changed.

2. Rescheduling must dismiss the old notification. Let a reminder fire and leave its notification visible. Open Dayflow from the launcher and change the reminder to tomorrow. The old notification must disappear, tomorrow’s alarm must stay scheduled and deliver exactly once, and other tasks’ notifications must remain visible.

For each finding, demonstrate the failure with a deterministic regression test, apply the fix, and verify the same test passes. Have an independent reviewer check both fixes. Record the results in the follow-up audit and distinguish host-test results from device observations.

Return PR #19 to draft before publishing. Mark it ready for review once Android checks and both Linux and Windows workflow tooling checks pass on the final head. Leave it unmerged.
