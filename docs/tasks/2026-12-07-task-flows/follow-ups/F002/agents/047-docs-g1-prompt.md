F002 docs (APPLY mode) on PR #23; you updated the docs in F001. Worktree:
C:/Users/mmiha/Programming/dayflow-task-flows, branch `feat/2026-12-07-task-flows`. Do not commit.

Read: follow-ups/F002/prompt.md, context.md and plan.md under docs/tasks/2026-12-07-task-flows/, the implementer
result follow-ups/F002/agents/044-implementer-a-g1-result.md, and the code (`task/Reminder.kt`
`splitsRecurringSeries`, `WeeklyPlannerViewModel.startSave`, `TaskRepository.requireTemplateInWindow`).

Change: in a "This and following" split, an explicit reminder is measured only from the deadline the row has after
the split (moved k weeks), or from S when undated, and never from the draft's unmoved deadline. Example: a dated
Daily Fri 11 Dec 2026 occurrence changed to Tue/Thu moves to Tue 15 Dec with deadline Fri 18 Dec. Explicit reminders
Fri 18 Dec 09:00 and Thu 24 Dec 09:00 save; Fri 11 Dec and Fri 25 Dec are refused with nothing written. A dated
refusal shows the due-date message, an undated one the "day it is scheduled" message.

Files you own (only where they state the old base or need the case recorded):
- `docs/DECISIONS.md`: D-67's reminder sentence, and D-48/D-68 or P-34 only if they say a split's reminder is
  measured from the entered due date.
- `docs/V1_SPEC.md`: the reminder-window sentence near "A draft more than 6 days from its due date is rejected
  inline", a new AC-TF44 (H) for this case, and the Status line (follow-up F002 adds AC-TF44).
- `docs/DATA_MODEL.md`: only if needed (it already says "measured from the moved deadline").

Keep the existing style and keep it concise. Do not claim device results the coordinator has not recorded: write
"checked on a Pixel_8 emulator" only for the Dec 18 case, which the coordinator records in
follow-ups/F002/evidence/002-device-verification.md. Report the exact passages changed.
