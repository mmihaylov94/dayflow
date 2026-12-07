# 005: Re-review dispositions and repair round 2

Date: 2026-12-07. Coordinator decision. Input: `agents/025-code-reviewer-rereview-result.md` on HEAD 85ff4ac. This is the last repair round the workflow allows.

Closed: M1, m1, m2, m3 (as disposed), m4, m5 (partial, as disposed), D1, F2 and N1. **F1 and N2 are fixed in code, with on-device acceptance still pending:** the 360 dp / 200% view for F1, and `WeekPickerSemanticsAcceptanceTest` for N2. Both go to the final device pass.

| ID | Finding | Disposition | Owner |
|---|---|---|---|
| R1 | A row moved by Review and saved with "This and following" and a new deadline jumps to the deadline date, and generation from D recreates D in the past week. For example, Daily Wed 2 moved to the week of 7 Dec, deadline 9 → 10: Wed 2 reappears unfinished and the row takes Thu 10. | **Fix.** When this save keeps the row's week and that week differs from D's week (a moved row), S = D if D is a slot of the new schedule, else F. k = 0, and the row keeps the user's deadline as entered. This applies whether or not the deadline changed. Add tests for Daily, and for Choose days with D a slot, dated and undated. The Choose days expectation in `TaskSplitMovedRowTest` (row takes Tue 8) becomes: the row stays on D when D is a slot. Report the change old → new. | A |
| R2 | A dated series row whose deadline was removed with "This occurrence" reads "Once per week". An undated series row given a deadline reads "Weekly · {day}". | **Accept** as a P-34 limitation. The task model does not carry whether a series is dated. Both lines name the right day or rule, and a fix would change the model across owners in the last round. | — |
| R3 | A split that moves the row a week moves a reminder picked in the new week forward again, and the editor refuses it with "within 6 days". | **Record** for owner review (P-34). The editor and the repository agree. | — |
| R4 | The checklist observer schedules a draft write on every update, which delays a pending stop flush by 400 ms. | **Fix.** Schedule the write only on the first load of the editor's checklist. | C |
| R5 | A subtask row with an error loses its red divider while focused. | **Fix.** The error colour wins over the focus tint. | C |
| R6 | An editor opened during the start-up read and cancelled before its first write clears the previous session's draft. | **Accept.** The window is the start-up database read only. | — |
| R7 | The D1 targets became focusable, so tapping one might move focus and close the keyboard. | **Verify** in the final device pass (Week Change, Pick date, a weekday chip, Set reminder, all tapped with the keyboard open). If it is a regression, it is fixed before delivery. | coordinator |
