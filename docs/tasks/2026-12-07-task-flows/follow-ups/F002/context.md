# F002 context

Recorded 2026-12-07 by the coordinator, continuing the original conversation (context mode `continued`).

- **Parent:** task `2026-12-07-task-flows`, PR #23 (https://github.com/mmihaylov94/dayflow/pull/23), branch
  `feat/2026-12-07-task-flows`. The PR is open and ready for review, not merged. The F001 head was 93600e8, with
  CI ready ([F001 outcome](../F001/outcomes/001.md)).
- **Dirty files at start:** the 21 F001 publication and readiness audit files (evidence/ci/003 and 004,
  records/000094.json and 000095.json, agents/execution.md, status.md). Both records' evidence hashes were checked
  (MATCH), and the files were committed unchanged as 7a17448, "Record the F001 publication and readiness evidence for
  93600e8", before any F002 change. The main worktree was not touched.
- **Installed runtime:** Kordrun plugin runtime 0.2.0-dev.0 (configuration unchanged since record 1).
- **Previous checkpoint:** F001 finished `completed`; delivery `ready` at 93600e8.
- **Resumable workers in this parent session:** implementer A (a12f1ee1c47c2483a), implementer B (ac5120bd9799d7263),
  implementer C (a42a73eed11845de0), test writer W-test (adb6f797408241751), code reviewer W-review
  (a0d23a474a20c69a1) and docs updater W-docs (a00037416d355843f). All were dispatched with profile evidence in F001.
- **Missing evidence:** none for F001.

## The new finding (G1)

A dated reminder explicitly picked in a "This and following" split is checked against the draft's unmoved deadline.
It is not checked against the deadline the row has after the split's k-week move. This is new: F001's FU1 and R3
fixed the explicit and inherited date rule, not this check. No repair rounds have been spent on G1.

Root cause, from the code at 93600e8:
- `splitPlacement` already returns `reminderBase` = the deadline moved k weeks (Dec 18 in the reproduction), and
  `splitReminder` keeps an explicit date as entered.
- But two earlier checks apply `draftReminderFitsTemplate(draft)`, which measures the reminder from `draft.dueDate`
  (Dec 11): `WeeklyPlannerViewModel.startSave` (the `ReminderError.OUTSIDE_WINDOW` branch) and
  `TaskRepository.requireTemplateInWindow` (called from `requireEditPreconditions`). Both run before the
  placement-based check, so a reminder on Dec 18 (7 days after Dec 11) is refused even though it is 0 days from the
  real deadline.
- The editor's placement-based check reports `OUTSIDE_OCCURRENCE_WINDOW`, the "without a due date" message, even when
  the split is dated.
