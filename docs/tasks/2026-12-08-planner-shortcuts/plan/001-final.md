# Final plan 001 (finalized by reference)

The plan is the planner's draft [agents/001-planner-result.md](../agents/001-planner-result.md), finalized without a
planner revision because both answers in [questions/001.md](../questions/001.md) selected the planner's
recommended defaults:

- Q1 = C: `DueDatePickerDialog` becomes a Dayflow month calendar (Monday-first, `WeekRangeFormat.monthTitle`,
  arrows and `periodSwipe` limited to the bounding week's months, unbounded for the reminder date, no typed-date
  mode). AC-TF52 applies as written; `MondayFirstDatePickerAcceptanceTest` is replaced; API 26 and the D-69
  locale checks (en-US, en-GB, bg-BG) apply again.
- Q2 = (a): the delete dialog is unchanged; the slot difference is recorded as an implementation default (P-34 note).

Schema v8 to v9 (additive `editor_draft_removed_items`) is part of the plan. Critique follows (plan-critic, once).
